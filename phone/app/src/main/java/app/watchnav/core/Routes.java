package app.watchnav.core;

import java.io.IOException;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Walking routes from the FOSSGIS server (OpenStreetMap data, OSRM).
 * Its list of turns follows every kerb and crossing, which is far too much for a
 * wrist. So the turns here are worked out from the shape of the way itself:
 * only where the walker really changes direction.
 */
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
        String url = SERVER + String.format(Locale.ROOT, "%.6f,%.6f;%.6f,%.6f", lon1, lat1, lon2, lat2) + "?overview=full&geometries=geojson";
        Web.Reply r = web.ask(url, null, null);
        if (r.status >= 500 || r.status == 429) throw new IOException("route " + r.status);
        return read(r.text());
    }

    static JSONObject read(String text) throws JSONException {
        JSONObject o = new JSONObject(text);
        if (!"Ok".equals(o.optString("code"))) return null;
        JSONObject route = o.getJSONArray("routes").getJSONObject(0);
        JSONArray line = route.getJSONObject("geometry").getJSONArray("coordinates");
        JSONArray pts = new JSONArray();
        double px = Double.NaN;
        double py = Double.NaN;
        for (int k = 0; k < line.length(); k++) {
            double lon = Math.round(line.getJSONArray(k).getDouble(0) * 1e6) / 1e6;
            double lat = Math.round(line.getJSONArray(k).getDouble(1) * 1e6) / 1e6;
            if (lon == px && lat == py) continue;
            px = lon;
            py = lat;
            pts.put(new JSONArray().put(lat).put(lon));
        }
        if (pts.length() < 2) return null;
        return light(new JSONObject().put("pts", pts).put("steps", turns(pts)).put("way", "walk")
            .put("dist", Math.round(route.getDouble("distance"))).put("time", Math.round(route.getDouble("duration"))));
    }

    /** Leaves out points that lie on a straight line (within 2 m), so a long route travels to the watch quickly. */
    static JSONObject light(JSONObject way) throws JSONException {
        JSONArray pts = way.getJSONArray("pts");
        JSONArray steps = way.getJSONArray("steps");
        int n = pts.length();
        int[] dm = new int[2 * n]; // decimetres from the start
        double lat0 = pts.getJSONArray(0).getDouble(0);
        double lon0 = pts.getJSONArray(0).getDouble(1);
        for (int i = 0; i < n; i++) {
            dm[2 * i] = (int) Math.round((pts.getJSONArray(i).getDouble(1) - lon0) * 1113200 * Math.cos(Math.toRadians(lat0)));
            dm[2 * i + 1] = (int) Math.round((pts.getJSONArray(i).getDouble(0) - lat0) * 1113200);
        }
        boolean[] keep = new boolean[n];
        int from = 0;
        for (int k = 0; k <= steps.length(); k++) { // piece by piece, so every turn keeps its own point
            int to = k < steps.length() ? steps.getJSONObject(k).getInt("i") : n - 1;
            if (to < from) continue;
            MapTile.keep(java.util.Arrays.copyOfRange(dm, 2 * from, 2 * to + 2), 20, keep, from);
            from = to;
        }
        int[] now = new int[n];
        JSONArray less = new JSONArray();
        for (int i = 0; i < n; i++) {
            now[i] = less.length();
            if (keep[i]) less.put(pts.getJSONArray(i));
        }
        for (int k = 0; k < steps.length(); k++) steps.getJSONObject(k).put("i", now[steps.getJSONObject(k).getInt("i")]);
        return way.put("pts", less);
    }

    private static final double LOOK = 28; // metres before and after a corner that decide its direction
    private static final double APART = 30; // corners closer than this are one turn

    /** [{ i, k, name }], i = index in pts; ends with END. */
    static JSONArray turns(JSONArray pts) throws JSONException {
        int n = pts.length();
        double[] x = new double[n];
        double[] y = new double[n];
        double[] s = new double[n];
        double lat0 = pts.getJSONArray(0).getDouble(0);
        double lon0 = pts.getJSONArray(0).getDouble(1);
        for (int i = 0; i < n; i++) {
            x[i] = (pts.getJSONArray(i).getDouble(1) - lon0) * 111320 * Math.cos(Math.toRadians(lat0));
            y[i] = (pts.getJSONArray(i).getDouble(0) - lat0) * 111320;
            if (i > 0) s[i] = s[i - 1] + Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]);
        }
        double[] turn = new double[n];
        for (int i = 1; i < n - 1; i++) {
            if (s[i] < 8 || s[n - 1] - s[i] < 12) continue; // at the very start and end it only confuses
            double sharp = by(before(x, y, s, i, 12), after(x, y, s, i, 12));
            double wide = by(before(x, y, s, i, LOOK), after(x, y, s, i, LOOK));
            turn[i] = Math.abs(sharp) > Math.abs(wide) ? sharp : wide;
        }
        JSONArray out = new JSONArray();
        for (int i = 1; i < n - 1; i++) {
            if (Math.abs(turn[i]) < 25) continue;
            // corners close together are one turn; what counts is the direction before and after all of them
            int best = i;
            int last = i;
            for (int j = i + 1; j < n - 1 && s[j] - s[last] < APART; j++) {
                if (Math.abs(turn[j]) < 25) continue;
                last = j;
                if (Math.abs(turn[j]) > Math.abs(turn[best]) + 3) best = j;
            }
            double whole = by(before(x, y, s, i, LOOK), after(x, y, s, last, LOOK));
            // right after the start there is too little way to compare with, so only clear turns count
            if (Math.abs(whole) >= (s[i] < LOOK ? 55 : 35)) out.put(new JSONObject().put("i", best).put("k", kind(whole)).put("name", ""));
            i = last;
        }
        out.put(new JSONObject().put("i", n - 1).put("k", "END").put("name", ""));
        return out;
    }

    private static double before(double[] x, double[] y, double[] s, int i, double look) {
        double[] a = along(x, y, s, s[i] - look);
        return angle(x[i] - a[0], y[i] - a[1]);
    }

    private static double after(double[] x, double[] y, double[] s, int i, double look) {
        double[] b = along(x, y, s, s[i] + look);
        return angle(b[0] - x[i], b[1] - y[i]);
    }

    private static double[] along(double[] x, double[] y, double[] s, double d) {
        int i = 0;
        while (i < s.length - 2 && s[i + 1] < d) i++;
        double t = Math.max(0, Math.min(1, (d - s[i]) / (s[i + 1] - s[i])));
        return new double[] {x[i] + (x[i + 1] - x[i]) * t, y[i] + (y[i + 1] - y[i]) * t};
    }

    private static double angle(double dx, double dy) {
        return Math.toDegrees(Math.atan2(dx, dy));
    }

    private static double by(double from, double to) {
        return ((to - from) % 360 + 540) % 360 - 180;
    }

    static String kind(double turn) {
        double a = Math.abs(turn);
        if (a > 160) return "U";
        String side = turn < 0 ? "L" : "R";
        return a < 50 ? "S" + side : a > 125 ? "H" + side : side;
    }

    /** Adds the street each turn leads into. Without a map the turns still work. */
    public static void nameTurns(JSONObject route, MapStore maps) throws JSONException {
        JSONArray pts = route.getJSONArray("pts");
        JSONArray steps = route.getJSONArray("steps");
        for (int k = 0; k < steps.length() - 1; k++) {
            int i = steps.getJSONObject(k).getInt("i");
            int end = steps.getJSONObject(k + 1).getInt("i");
            // look from a little after the corner to where this stretch ends
            int from = Math.min(i + 1, end - 1);
            JSONArray a = pts.getJSONArray(Math.max(from, i));
            JSONArray b = pts.getJSONArray(end);
            double lat = (a.getDouble(0) + b.getDouble(0)) / 2;
            double lon = (a.getDouble(1) + b.getDouble(1)) / 2;
            try {
                steps.getJSONObject(k).put("name", maps.street(lat, lon, b.getDouble(0), b.getDouble(1)));
            } catch (IOException e) {
                return;
            }
        }
    }
}
