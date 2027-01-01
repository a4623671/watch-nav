package app.watchnav.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class ServerTest {
    private static final String TOKEN = "abcdefghijklmnopqrstuvwxyz012345";
    private final FakeWeb web = new FakeWeb();
    private final Book book = new Book(new Book.Shelf() {
        @Override
        public String load() {
            return null;
        }

        @Override
        public void save(String text) {
        }
    });
    private String key = "";
    private boolean wanted;
    private double[] at = {43.0672, 141.3508, 8, 300};
    private LocalServer server;
    private Voice voice;

    @Before
    public void start() throws Exception {
        voice = new Voice(web, new Search(web));
        PhoneApi.Gps gps = new PhoneApi.Gps() {
            @Override
            public void want(boolean on) {
                wanted = on;
            }

            @Override
            public double[] last() {
                return at;
            }
        };
        server = new LocalServer(new PhoneApi(book, new Routes(web), new MapStore(web, Files.createTempDirectory("m").toFile()), voice, gps, () -> key, TOKEN::equals));
        server.start(0);
    }

    @After
    public void stop() {
        server.stop();
    }

    private String raw(String request) throws Exception {
        try (Socket s = new Socket("127.0.0.1", server.port())) {
            s.setSoTimeout(5000);
            OutputStream out = s.getOutputStream();
            out.write(request.getBytes(StandardCharsets.UTF_8));
            out.flush();
            s.shutdownOutput();
            InputStream in = s.getInputStream();
            return new String(Web.readAll(in), StandardCharsets.UTF_8);
        }
    }

    private String ask(String path, String body, String... more) throws Exception {
        String extra = String.join("", more);
        int n = body == null ? 0 : body.getBytes(StandardCharsets.UTF_8).length;
        return raw((body == null ? "GET " : "POST ") + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + server.port() + "\r\nX-Watch: " + TOKEN + "\r\n" + extra
            + (body == null ? "" : "Content-Length: " + n + "\r\n") + "\r\n" + (body == null ? "" : body));
    }

    private static JSONObject json(String reply) throws Exception {
        assertTrue(reply, reply.startsWith("HTTP/1.1 200"));
        return new JSONObject(reply.substring(reply.indexOf("\r\n\r\n") + 4));
    }

    @Test
    public void positionOnlyWhenTheWatchAsksForIt() throws Exception {
        assertFalse(json(ask("/sync?gps=0", null)).has("gps"));
        assertFalse(wanted);
        JSONObject gps = json(ask("/sync?gps=1", null)).getJSONObject("gps");
        assertTrue(wanted);
        assertEquals(43.0672, gps.getDouble("lat"), 1e-9);
        assertEquals(300, gps.getInt("age"));
        at = null;
        assertFalse(json(ask("/sync?gps=1", null)).has("gps"));
    }

    @Test
    public void strangersAreTurnedAway() throws Exception {
        String host = "Host: 127.0.0.1:" + server.port() + "\r\n";
        assertTrue(raw("GET /sync?gps=1 HTTP/1.1\r\n" + host + "\r\n").startsWith("HTTP/1.1 403"));
        assertTrue(raw("GET /sync?gps=1 HTTP/1.1\r\n" + host + "X-Watch: zzzzzzzzzzzzzzzzzzzzzzzz\r\n\r\n").startsWith("HTTP/1.1 403"));
        assertTrue("a web page", ask("/sync?gps=1", null, "Origin: https://evil.example\r\n").startsWith("HTTP/1.1 403"));
        assertTrue("a page behind a fake name", raw("GET /sync HTTP/1.1\r\nHost: evil.example\r\nX-Watch: " + TOKEN + "\r\n\r\n").startsWith("HTTP/1.1 403"));
        assertFalse(wanted);
    }

    @Test
    public void nonsenseDoesNotStopTheServer() throws Exception {
        raw("hello\r\n\r\n");
        raw("GET /map?k=../../etc HTTP/1.1\r\n");
        assertTrue(ask("/map?k=a_b", null).startsWith("HTTP/1.1 400"));
        assertTrue(ask("/map?k=99999999_1", null).startsWith("HTTP/1.1 400"));
        assertTrue(ask("/route", "{broken").startsWith("HTTP/1.1 400"));
        assertTrue(ask("/nothing", null).startsWith("HTTP/1.1 404"));
        assertEquals("NET", json(ask("/map?k=1_1", null)).getString("err"));
        assertNotNull(json(ask("/places", null)).getJSONArray("places"));
    }

    @Test
    public void chunkedBodiesWorkToo() throws Exception {
        String body = "{\"id\":\"1\",\"seq\":0,\"total\":1,\"data\":\"AAAA\"}";
        String head = "POST /voice HTTP/1.1\r\nHost: localhost:" + server.port() + "\r\nX-Watch: " + TOKEN + "\r\nTransfer-Encoding: chunked\r\n\r\n";
        assertTrue(json(raw(head + Integer.toHexString(body.length()) + "\r\n" + body + "\r\n0\r\n\r\n")).getBoolean("ok"));
    }

    /** What the watch's recorder writes, made from 20 ms packets. */
    static byte[] recording(int packets) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(b);
        for (int i = 0; i < packets; i++) {
            byte[] p = new byte[60];
            Arrays.fill(p, (byte) i);
            p[0] = 0x48;
            d.writeInt(p.length);
            d.writeInt(12345);
            d.write(p);
        }
        return b.toByteArray();
    }

    private JSONObject speak(byte[] bytes) throws Exception {
        int total = (bytes.length + 3071) / 3072;
        for (int i = 0; i < total; i++) {
            String data = Base64.getEncoder().encodeToString(Arrays.copyOfRange(bytes, i * 3072, Math.min(bytes.length, (i + 1) * 3072)));
            assertTrue(json(ask("/voice", "{\"id\":\"7\",\"seq\":" + i + ",\"total\":" + total + ",\"data\":\"" + data + "\"}")).getBoolean("ok"));
        }
        return json(ask("/voice/find", "{\"id\":\"7\",\"at\":[43.0672,141.3508]}"));
    }

    private static String gemini(String text) throws Exception {
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":" + JSONObject.quote(text) + "}]}}]}";
    }

    @Test
    public void spokenPlaceGivesThreeToChooseFrom() throws Exception {
        key = "test-key";
        web.on("https://generativelanguage.googleapis.com/", gemini("{\"heard\":\"札幌車站\",\"names\":[\"札幌駅\"]}"));
        String place = "{\"geometry\":{\"coordinates\":[%s]},\"properties\":{\"name\":\"%s\",\"city\":\"札幌市\"}}";
        web.on("https://photon.komoot.io/", "{\"features\":[" + String.format(place, "141.3508,43.0686", "札幌") + "," + String.format(place, "141.36,43.07", "さっぽろ")
            + "," + String.format(place, "141.37,43.08", "札幌駅前") + "," + String.format(place, "141.38,43.09", "四番目") + "]}");
        JSONObject r = speak(recording(100));
        assertEquals("札幌車站", r.getString("heard"));
        assertEquals(3, r.getJSONArray("matches").length());
        assertEquals(156, r.getJSONArray("matches").getJSONObject(0).getInt("m"), 3);
        assertEquals("the key travels in a header", "test-key", web.headers.get(0).get("x-goog-api-key"));
        for (String url : web.asked) assertFalse(url.contains("test-key"));
        assertFalse("the position does not go to Gemini", web.sent.get(0).contains("43.06"));
    }

    @Test
    public void voiceProblemsHaveTheirOwnCodes() throws Exception {
        assertEquals("NO_KEY", speak(recording(50)).getString("code"));
        key = "k";
        assertEquals("NET", speak(recording(50)).getString("code"));
        assertEquals("QUIET", speak(new byte[700]).getString("code"));
        web.on("https://generativelanguage.googleapis.com/", 400, "{\"error\":{\"details\":[{\"reason\":\"API_KEY_INVALID\"}]}}".getBytes(), null);
        assertEquals("BAD_KEY", speak(recording(50)).getString("code"));
        assertEquals("BAD_KEY", voice.test("k"));
        web.on("https://generativelanguage.googleapis.com/", 429, new byte[0], null);
        assertEquals("QUOTA", speak(recording(50)).getString("code"));
        web.on("https://generativelanguage.googleapis.com/", gemini("{\"heard\":\"\",\"names\":[]}"));
        assertEquals("QUIET", speak(recording(50)).getString("code"));
        assertNull(voice.test("k"));
        web.on("https://generativelanguage.googleapis.com/", gemini("{\"heard\":\"哪裡\",\"names\":[]}"));
        web.on("https://photon.komoot.io/", "{\"features\":[]}");
        assertEquals(0, speak(recording(50)).getJSONArray("matches").length());
    }

    @Test
    public void routeAlsoMarksThePlaceAsUsed() throws Exception {
        book.send(new Place("時計台", "", 43.066, 141.353));
        web.on("https://routing.openstreetmap.de/", "{\"code\":\"Ok\",\"routes\":[{\"distance\":5,\"duration\":4,\"legs\":[{\"steps\":[{\"geometry\":{\"coordinates\":[[141.35,43.07],[141.353,43.066]]},\"maneuver\":{\"type\":\"depart\"}}]}]}]}");
        JSONObject r = json(ask("/route", "{\"from\":[43.07,141.35],\"to\":[43.066,141.353],\"name\":\"時計台\"}"));
        assertEquals(2, r.getJSONArray("pts").length());
        assertNull(book.fresh());
        web.on("https://routing.openstreetmap.de/", 400, "{\"code\":\"NoRoute\"}".getBytes(), null);
        assertEquals("NONE", json(ask("/route", "{\"from\":[43.07,141.35],\"to\":[43.066,141.353],\"name\":\"時計台\"}")).getString("err"));
    }

    @Test
    public void oggHasTheRightShape() throws Exception {
        byte[] ogg = Opus.toOgg(recording(120));
        assertEquals("OggS", new String(ogg, 0, 4, StandardCharsets.US_ASCII));
        assertNull(Opus.toOgg(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}));
    }
}
