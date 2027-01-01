package app.watchnav.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Spoken place: recording to words (Gemini), words to real places (Search). */
public final class Voice {
    public static final String MODEL = "gemini-3.5-flash-lite";
    private static final String HOST = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final String TASK = String.join("\n",
        "錄音裡的人用語音說出要去的地點，可能說中文、日文或英文。",
        "heard：照原樣寫下聽到的地點，中文用繁體。聽不到人聲就留空字串。",
        "names：這個地點在地圖上最可能的名稱，最多 3 個，最可能的放前面。",
        "地點在日本就寫當地的日文寫法（例如「札幌車站」寫「札幌駅」），在台灣寫繁體中文。",
        "可以補上城市讓搜尋更準，但不要編造沒聽到的地點，也不要回答別的問題。");

    private final Web web;
    private final Search search;
    private String id = "";
    private byte[][] parts = new byte[0][];

    /** What went wrong, as a code the watch knows. */
    public static final class Problem extends Exception {
        private static final long serialVersionUID = 1;
        public final String code;

        Problem(String code) {
            super(code);
            this.code = code;
        }
    }

    public Voice(Web web, Search search) {
        this.web = web;
        this.search = search;
    }

    /** One piece of a recording; a new id starts over. */
    public synchronized boolean part(String id, int seq, int total, String data) {
        if (id.isEmpty() || total < 1 || total > 40 || seq < 0 || seq >= total) return false;
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (!id.equals(this.id) || parts.length != total) {
            this.id = id;
            parts = new byte[total][];
        }
        parts[seq] = bytes;
        return true;
    }

    private synchronized byte[] take(String id) throws Problem {
        if (!id.equals(this.id)) throw new Problem("OTHER");
        int n = 0;
        for (byte[] p : parts) {
            if (p == null) throw new Problem("OTHER");
            n += p.length;
        }
        byte[] all = new byte[n];
        int at = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, all, at, p.length);
            at += p.length;
        }
        this.id = "";
        parts = new byte[0][];
        return all;
    }

    /** { heard, matches: [{ name, area, lat, lon, m }] } with at most three matches. */
    public JSONObject find(String id, String key, double[] at) throws Problem, JSONException {
        byte[] recording = take(id);
        if (key.isEmpty()) throw new Problem("NO_KEY");
        byte[] ogg = Opus.toOgg(recording);
        if (ogg == null) throw new Problem("QUIET");
        JSONObject said = listen(key, ogg);
        String heard = said.optString("heard").trim();
        if (heard.isEmpty()) throw new Problem("QUIET");

        List<String> words = new ArrayList<>();
        JSONArray names = said.optJSONArray("names");
        for (int i = 0; names != null && i < names.length() && i < 3; i++) {
            String n = names.optString(i).trim();
            if (!n.isEmpty() && !words.contains(n)) words.add(n);
        }
        if (!words.contains(heard)) words.add(heard);

        // the best of each wording first, then the rest
        List<List<Place>> found = new ArrayList<>();
        boolean reached = false;
        long until = System.currentTimeMillis() + 10000; // the watch does not wait for ever
        for (String w : words) {
            if (System.currentTimeMillis() > until) break;
            try {
                found.add(search.find(w, at));
                reached = true;
            } catch (IOException | JSONException e) {
                // another wording may still work
            }
        }
        if (!reached) throw new Problem("NET");
        List<Place> best = new ArrayList<>();
        for (int rank = 0; rank < 10 && best.size() < 3; rank++) {
            for (List<Place> one : found) {
                if (rank >= one.size() || best.size() >= 3) continue;
                Place p = one.get(rank);
                boolean have = false;
                for (Place b : best) have |= b.name.equals(p.name) && Place.metres(b.lat, b.lon, p.lat, p.lon) < 300;
                if (!have) best.add(p);
            }
        }
        JSONArray matches = new JSONArray();
        for (Place p : best) {
            matches.put(p.json().put("m", at == null ? JSONObject.NULL : Math.round(Place.metres(at[0], at[1], p.lat, p.lon))));
        }
        return new JSONObject().put("heard", heard).put("matches", matches);
    }

    private JSONObject listen(String key, byte[] ogg) throws Problem, JSONException {
        JSONObject text = new JSONObject().put("type", "STRING");
        JSONObject ask = new JSONObject()
            .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", TASK))))
            .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                .put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "audio/ogg").put("data", Base64.getEncoder().encodeToString(ogg))))
                .put(new JSONObject().put("text", "寫下錄音裡的地點。")))))
            .put("generationConfig", new JSONObject().put("maxOutputTokens", 1024).put("responseMimeType", "application/json")
                .put("responseSchema", new JSONObject().put("type", "OBJECT")
                    .put("properties", new JSONObject().put("heard", text).put("names", new JSONObject().put("type", "ARRAY").put("items", text)))
                    .put("required", new JSONArray().put("heard").put("names"))));
        String reply = gemini(key, ask);
        try {
            return new JSONObject(reply);
        } catch (JSONException e) {
            throw new Problem("OTHER");
        }
    }

    /** For the "test key" button: null = works, otherwise the problem. */
    public String test(String key) {
        try {
            gemini(key, new JSONObject().put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("text", "只回答 OK"))))));
            return null;
        } catch (Problem p) {
            return p.code;
        } catch (JSONException e) {
            return "OTHER";
        }
    }

    private String gemini(String key, JSONObject ask) throws Problem {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("x-goog-api-key", key); // never in the address
        Web.Reply r;
        try {
            r = web.ask(HOST + MODEL + ":generateContent", headers, ask.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new Problem("NET");
        }
        String body = r.text();
        if (r.status != 200) {
            if (r.status == 401 || r.status == 403 || body.contains("API_KEY_INVALID")) throw new Problem("BAD_KEY");
            throw new Problem(r.status == 429 ? "QUOTA" : "OTHER");
        }
        try {
            JSONArray parts = new JSONObject(body).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                if (!parts.getJSONObject(i).optBoolean("thought")) out.append(parts.getJSONObject(i).optString("text"));
            }
            return out.toString();
        } catch (JSONException e) {
            throw new Problem("OTHER");
        }
    }

    public static String cleanKey(String typed) {
        return typed == null ? "" : typed.replaceAll("\\s+", "");
    }
}
