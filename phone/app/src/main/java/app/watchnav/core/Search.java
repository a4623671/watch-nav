package app.watchnav.core;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Place search by name: Photon (komoot), OpenStreetMap data, no key. */
public final class Search {
    private final Web web;

    public Search(Web web) {
        this.web = web;
    }

    /** at = where you are {lat, lon}, or null; closer places come first. */
    public List<Place> find(String words, double[] at) throws IOException, JSONException {
        List<Place> l = ask(words, at);
        // 臺 and 台 are the same word, but the search takes them as different
        if (l.isEmpty() && words.contains("臺")) l = ask(words.replace('臺', '台'), at);
        else if (l.isEmpty() && words.contains("台")) l = ask(words.replace('台', '臺'), at);
        return l;
    }

    private List<Place> ask(String words, double[] at) throws IOException, JSONException {
        String url = "https://photon.komoot.io/api/?limit=10&q=" + URLEncoder.encode(words.trim(), "UTF-8");
        if (at != null) url += String.format(Locale.ROOT, "&lat=%.2f&lon=%.2f", at[0], at[1]); // about 1 km is enough
        Web.Reply r = web.ask(url, null, null);
        if (r.status != 200) throw new IOException("search " + r.status);
        return read(r.text());
    }

    static List<Place> read(String text) throws JSONException {
        List<Place> out = new ArrayList<>();
        JSONArray list = new JSONObject(text).getJSONArray("features");
        for (int i = 0; i < list.length(); i++) {
            JSONObject p = list.getJSONObject(i).getJSONObject("properties");
            JSONArray c = list.getJSONObject(i).getJSONObject("geometry").getJSONArray("coordinates");
            String street = (p.optString("street") + " " + p.optString("housenumber")).trim();
            String name = p.optString("name", street);
            if (name.isEmpty()) name = street;
            if (name.isEmpty()) continue;
            StringBuilder area = new StringBuilder();
            for (String k : new String[] {"city", "district", "state", "country"}) {
                String v = p.optString(k);
                if (!v.isEmpty() && area.indexOf(v) < 0 && !v.equals(name) && area.length() < 6) area.append(area.length() > 0 ? " " : "").append(v);
            }
            Place place = new Place(name, area.toString(), c.getDouble(1), c.getDouble(0));
            boolean twice = false;
            for (Place o : out) twice |= o.name.equals(name) && Place.metres(o.lat, o.lon, place.lat, place.lon) < 600;
            if (!twice && Place.valid(place.lat, place.lon)) out.add(place);
        }
        return out;
    }
}
