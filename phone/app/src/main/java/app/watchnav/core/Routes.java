package app.watchnav.core;

import java.io.IOException;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Walking routes from the FOSSGIS server (OpenStreetMap data, OSRM). */
public final class Routes {
    private static final String SERVER = "https://routing.openstreetmap.de/routed-foot/route/v1/foot/";
    private final Web web;
    private long last;

    public Routes(Web web) {
        this.web = web;
    }

    /** { pts, steps, dist, time } for the watch, or null when there is no way. */
    public synchronized JSONObject find(double lat1, double lon1, double lat2, double lon2) throws IOException, JSONException {
        long wait = last + 1100 - System.currentTimeMillis(); // the server allows one request a second
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        last = System.currentTimeMillis();
        String url = SERVER + String.format(Locale.ROOT, "%.6f,%.6f;%.6f,%.6f", lon1, lat1, lon2, lat2) + "?overview=false&steps=true&geometries=geojson";
        Web.Reply r = web.ask(url, null, null);
        if (r.status >= 500 || r.status == 429) throw new IOException("route " + r.status);
        return read(r.text());
    }

    static JSONObject read(String text) throws JSONException {
        JSONObject o = new JSONObject(text);
        if (!"Ok".equals(o.optString("code"))) return null;
        JSONObject route = o.getJSONArray("routes").getJSONObject(0);
        JSONArray legs = route.getJSONArray("legs");
        JSONArray pts = new JSONArray();
        JSONArray steps = new JSONArray();
        double px = Double.NaN;
        double py = Double.NaN;
        for (int l = 0; l < legs.length(); l++) {
            JSONArray in = legs.getJSONObject(l).getJSONArray("steps");
            for (int i = 0; i < in.length(); i++) {
                JSONObject s = in.getJSONObject(i);
                JSONObject m = s.getJSONObject("maneuver");
                String kind = kind(m.optString("type"), m.optString("modifier"));
                // the step happens where its line starts = the last point so far
                if (kind != null && pts.length() > 0) {
                    steps.put(new JSONObject().put("i", pts.length() - 1).put("k", kind).put("name", s.optString("name")));
                }
                JSONArray line = s.getJSONObject("geometry").getJSONArray("coordinates");
                for (int k = 0; k < line.length(); k++) {
                    double lon = line.getJSONArray(k).getDouble(0);
                    double lat = line.getJSONArray(k).getDouble(1);
                    if (lon == px && lat == py) continue;
                    px = lon;
                    py = lat;
                    pts.put(new JSONArray().put(round(lat)).put(round(lon)));
                }
            }
        }
        if (pts.length() < 2) return null;
        if (steps.length() == 0 || !steps.getJSONObject(steps.length() - 1).getString("k").equals("END")) {
            steps.put(new JSONObject().put("i", pts.length() - 1).put("k", "END").put("name", ""));
        }
        return new JSONObject().put("pts", pts).put("steps", steps)
            .put("dist", Math.round(route.getDouble("distance"))).put("time", Math.round(route.getDouble("duration")));
    }

    private static double round(double d) {
        return Math.round(d * 1e6) / 1e6;
    }

    /** null = nothing to tell the walker. */
    static String kind(String type, String modifier) {
        if (type.equals("arrive")) return "END";
        if (type.equals("depart") || type.equals("new name") || type.equals("notification")) return null;
        switch (modifier) {
            case "left": return "L";
            case "right": return "R";
            case "slight left": return "SL";
            case "slight right": return "SR";
            case "sharp left": return "HL";
            case "sharp right": return "HR";
            case "uturn": return "U";
            default: return null; // straight on
        }
    }
}
