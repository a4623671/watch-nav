package app.watchnav.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

/** All places here are public landmarks. */
public class PlacesTest {
    private static SharedPlace read(String text, FakeWeb web) throws Exception {
        return SharedPlace.read(text, web);
    }

    @Test
    public void googleMapsShareWithASpot() throws Exception {
        FakeWeb web = new FakeWeb().moved("https://maps.app.goo.gl/abc", "https://www.google.com/maps/place/x/@43.06,141.35,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d43.0625!4d141.3536!16s");
        SharedPlace s = read("札幌市時計台\n北海道札幌市中央区北1条西2丁目\nhttps://maps.app.goo.gl/abc?g_st=ac", web);
        assertEquals("札幌市時計台", s.place.name);
        assertEquals(43.0625, s.place.lat, 1e-9);
        assertEquals(141.3536, s.place.lon, 1e-9);
        assertEquals(1, web.asked.size());
    }

    @Test
    public void googleMapsShareWithoutASpotBecomesASearch() throws Exception {
        FakeWeb web = new FakeWeb().moved("https://maps.app.goo.gl/abc", "https://www.google.com/maps/place/Name/data=!4m2!3m1!1s0x0:0x0")
            .on("https://www.google.com/", "<html>");
        SharedPlace s = read("大通公園\nhttps://maps.app.goo.gl/abc", web);
        assertNull(s.place);
        assertEquals("大通公園", s.words);
    }

    @Test
    public void droppedPinUsesTheAddressItself() throws Exception {
        FakeWeb web = new FakeWeb().moved("https://maps.app.goo.gl/abc", "https://www.google.com/maps/search/43.055,+141.340?entry=tts")
            .on("https://www.google.com/", "<html>");
        assertEquals(43.055, read("https://maps.app.goo.gl/abc", web).place.lat, 1e-9);
        FakeWeb q = new FakeWeb().moved("https://maps.app.goo.gl/q", "https://maps.google.com?q=43.055,141.34&ftid=0x0").on("https://maps.google.com", "x");
        assertEquals(141.34, read("https://maps.app.goo.gl/q", q).place.lon, 1e-9);
    }

    @Test
    public void onlyGoogleLinksAreOpened() throws Exception {
        for (String url : new String[] {"https://evil.example/maps", "https://maps.app.goo.gl.evil.example/x", "https://google.com@evil.example/", "http://127.0.0.1:18466/sync"}) {
            FakeWeb web = new FakeWeb();
            SharedPlace s = read("某地\n" + url, web);
            assertEquals(url, 0, web.asked.size());
            assertEquals("某地", s.words);
        }
        FakeWeb web = new FakeWeb().moved("https://maps.app.goo.gl/abc", "https://evil.example/");
        read("某地\nhttps://maps.app.goo.gl/abc", web);
        assertEquals("a redirect elsewhere is not followed", 1, web.asked.size());
    }

    @Test
    public void otherWaysToShareASpot() throws Exception {
        FakeWeb none = new FakeWeb();
        assertEquals(43.0625, read("43.0625, 141.3536", none).place.lat, 1e-9);
        assertEquals("札幌駅", read("札幌駅", none).words);
        assertEquals("", read(null, none).words);
    }

    @Test
    public void searchReadsNamesAndAreasAndDropsDoubles() throws Exception {
        String f = "{\"geometry\":{\"coordinates\":[141.3508,43.0686],\"type\":\"Point\"},\"properties\":{\"name\":\"札幌\",\"city\":\"札幌市\",\"state\":\"北海道\",\"country\":\"日本\"}}";
        String g = "{\"geometry\":{\"coordinates\":[121.517,25.0478]},\"properties\":{\"street\":\"忠孝西路\",\"housenumber\":\"3\",\"city\":\"臺北市\",\"country\":\"臺灣\"}}";
        FakeWeb web = new FakeWeb().on("https://photon.komoot.io/", "{\"features\":[" + f + "," + f + "," + g + "]}");
        List<Place> l = new Search(web).find("札幌 駅", new double[] {43.123456, 141.987654});
        assertEquals(2, l.size());
        assertEquals("札幌市 北海道", l.get(0).area);
        assertEquals("忠孝西路 3", l.get(1).name);
        assertTrue(web.asked.get(0), web.asked.get(0).endsWith("&lat=43.12&lon=141.99"));
    }

    @Test
    public void bothWaysToWriteTaiAreTried() throws Exception {
        FakeWeb web = new FakeWeb().on("https://photon.komoot.io/", "{\"features\":[]}")
            .on("https://photon.komoot.io/api/?limit=10&q=%E5%8F%B0%E5%8C%97", "{\"features\":[{\"geometry\":{\"coordinates\":[121.5,25.0]},\"properties\":{\"name\":\"台北101\"}}]}");
        assertEquals("台北101", new Search(web).find("臺北101", null).get(0).name);
        assertEquals(2, web.asked.size());
    }

    @Test
    public void bookOrderAndMemory() throws Exception {
        String[] kept = new String[1];
        Book.Shelf shelf = new Book.Shelf() {
            @Override
            public String load() {
                return kept[0];
            }

            @Override
            public void save(String text) {
                kept[0] = text;
            }
        };
        Book b = new Book(shelf);
        Place clock = new Place("時計台", "札幌", 43.0625, 141.3536);
        Place park = new Place("大通公園", "札幌", 43.06, 141.35);
        b.keep(park, "公園");
        int rev = b.rev();
        b.send(clock);
        assertTrue(b.rev() != rev);
        assertEquals("時計台", b.list().getJSONObject(0).getString("name"));
        assertTrue(b.list().getJSONObject(0).getBoolean("fresh"));
        assertEquals("公園", b.list().getJSONObject(1).getString("name"));
        b.used(clock);
        assertEquals("常用地點", b.list().getJSONObject(0).getString("note"));
        assertEquals("最近去過", b.list().getJSONObject(1).getString("note"));
        for (int i = 0; i < 9; i++) b.used(new Place("p" + i, "", 10 + i, 10));
        Book again = new Book(shelf);
        assertEquals(5, again.list().length());
        again.forget(park);
        assertFalse(again.isSaved(park));
        kept[0] = "{broken";
        assertEquals(0, new Book(shelf).list().length());
    }

    private static String osrm(double... lonLat) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < lonLat.length; i += 2) b.append(i > 0 ? "," : "").append("[").append(lonLat[i]).append(",").append(lonLat[i + 1]).append("]");
        return "{\"code\":\"Ok\",\"routes\":[{\"distance\":700.4,\"duration\":504,\"geometry\":{\"coordinates\":[" + b + "]}}]}";
    }

    private static String turns(JSONObject route) throws Exception {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < route.getJSONArray("steps").length(); i++) {
            JSONObject s = route.getJSONArray("steps").getJSONObject(i);
            b.append(s.getString("k")).append(s.getInt("i")).append(s.getString("name")).append(" ");
        }
        return b.toString().trim();
    }

    @Test
    public void routeFromOsrm() throws Exception {
        // south 440 m, then east 240 m
        FakeWeb web = new FakeWeb().on("https://routing.openstreetmap.de/routed-foot/", osrm(141.35, 43.07, 141.35, 43.07, 141.35, 43.068, 141.35, 43.066, 141.352, 43.066, 141.353, 43.066));
        JSONObject r = new Routes(web).find(43.07, 141.35, 43.066, 141.353);
        assertEquals(5, r.getJSONArray("pts").length());
        assertEquals("L2 END4", turns(r));
        assertEquals(700, r.getInt("dist"));
        assertTrue(web.asked.get(0), web.asked.get(0).contains("/141.350000,43.070000;141.353000,43.066000?"));
        assertNull(Routes.read("{\"code\":\"NoRoute\"}"));
    }

    @Test
    public void kerbsAndCrossingsAreNotTurns() throws Exception {
        double m = 1 / 111320.0; // a metre north; east is a little more
        double e = m / Math.cos(Math.toRadians(43));
        // a 6 m step to the side on a straight pavement, then a corner cut in two
        JSONObject r = Routes.read(osrm(141, 43, 141, 43 + 100 * m, 141 + 6 * e, 43 + 101 * m, 141 + 6 * e, 43 + 200 * m, 141 + 14 * e, 43 + 208 * m, 141 + 120 * e, 43 + 208 * m));
        String t = turns(r);
        assertTrue(t, t.matches("R[34] END5"));
        // across a slip road and back to the same direction: no turn
        assertEquals("END4", turns(Routes.read(osrm(141, 43, 141, 43 + 100 * m, 141 + 12 * e, 43 + 112 * m, 141 + 2 * e, 43 + 126 * m, 141 + 2 * e, 43 + 300 * m))));
        // a gentle bend is not a turn, a sharp one and a way back are
        assertEquals("END2", turns(Routes.read(osrm(141, 43, 141, 43 + 100 * m, 141 + 40 * e, 43 + 200 * m))));
        assertEquals("HR1 END2", turns(Routes.read(osrm(141, 43, 141, 43 + 100 * m, 141 + 70 * e, 43 + 10 * m))));
        assertEquals("U1 END2", turns(Routes.read(osrm(141, 43, 141, 43 + 100 * m, 141 + 3 * e, 43 + 10 * m))));
    }
}
