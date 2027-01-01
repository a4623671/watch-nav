package app.watchnav.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Scooter routes from the FOSSGIS Valhalla server (OpenStreetMap data), for the
 * small scooters (up to 250 cc) that may not use freeways or expressways in Taiwan.
 *
 * The server has rules for motorcycles and rules for mopeds, and in Taiwan a road can
 * be closed to small scooters by either of them, or only by being an expressway. So a
 * route is made with the first rules, checked against the other two, and made again
 * without the roads that failed. A route that still fails is never given out.
 */
public final class Ride {
    /** There is a way, but not one without roads closed to scooters. */
    public static final class Unsafe extends Exception {
    }

    private static final String SERVER = "https://valhalla1.openstreetmap.de/";
    private static final int TRIES = 5;
    private static final int MOST_AVOIDED = 50; // the server takes no more
    private static final long LONGEST_MS = 26000; // the watch stops waiting a little later

    private final Web web;
    private long last;
    /** The roads of the last route, for the check in tools/LiveCheck. */
    JSONArray roads = new JSONArray();
    long gap = 1050; // ms between requests: one a second, as they ask
    /** Places on closed roads that we met before, so the next route avoids them at once. */
    private final Map<String, JSONObject> avoid = new LinkedHashMap<String, JSONObject>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, JSONObject> e) {
            return size() > 400;
        }
    };

    public Ride(Web web) {
        this.web = web;
    }

    /** { pts, steps, dist, time, way } or null when there is no way at all. heading = degrees, or NaN. */
    public synchronized JSONObject find(double lat1, double lon1, double lat2, double lon2, double heading) throws IOException, JSONException, Unsafe {
        long started = System.currentTimeMillis();
        boolean taiwan = inTaiwan(lat1, lon1) || inTaiwan(lat2, lon2);
        Set<String> tried = new HashSet<>();
        for (int n = 0; n < TRIES && System.currentTimeMillis() - started < LONGEST_MS; n++) {
            JSONArray without = near(lat1, lon1, lat2, lon2);
            JSONObject from = new JSONObject().put("lat", round(lat1)).put("lon", round(lon1));
            if (!Double.isNaN(heading)) from.put("heading", Math.round(heading)).put("heading_tolerance", 60);
            JSONObject ask = new JSONObject()
                .put("locations", new JSONArray().put(from).put(new JSONObject().put("lat", round(lat2)).put("lon", round(lon2))))
                .put("costing", "motorcycle")
                .put("costing_options", new JSONObject().put("motorcycle", new JSONObject().put("use_highways", 0).put("use_tolls", 0).put("use_trails", 0).put("top_speed", 60)))
                .put("directions_type", "maneuvers");
            if (without.length() > 0) ask.put("exclude_locations", without);
            JSONObject answer = ask("route", ask);
            JSONObject trip = answer == null ? null : answer.optJSONObject("trip");
            if (trip == null) {
                if (without.length() == 0) return null;
                throw new Unsafe();
            }
            JSONObject leg = trip.getJSONArray("legs").getJSONObject(0);
            List<JSONObject> closed = closed(leg.getString("shape"), taiwan);
            if (closed.isEmpty()) return packet(trip, leg);
            boolean more = false;
            for (JSONObject p : closed) {
                String key = p.getDouble("lat") + "," + p.getDouble("lon");
                if (tried.add(key)) more = true;
                avoid.remove(key);
                avoid.put(key, p); // newest last
            }
            if (!more) break; // the server can't leave them out
        }
        throw new Unsafe();
    }

    /** Taiwan with its islands; there "trunk" on the map means 快速道路. Elsewhere it is often an ordinary main road. */
    static boolean inTaiwan(double lat, double lon) {
        return lat > 21.7 && lat < 26.5 && lon > 118 && lon < 122.3;
    }

    /** A place on every part of the route that is closed to small scooters. */
    private List<JSONObject> closed(String shape, boolean taiwan) throws IOException, JSONException {
        JSONArray edges = edges(shape, "edge_walk", "motorcycle");
        roads = edges;
        Set<Long> open = new HashSet<>();
        JSONArray snapped = edges(shape, "map_snap", "motor_scooter");
        for (int i = 0; i < snapped.length(); i++) open.add(snapped.getJSONObject(i).getLong("way_id"));
        double[][] pts = decode(shape);
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < edges.length(); i++) {
            JSONObject e = edges.getJSONObject(i);
            String cls = e.optString("road_class");
            boolean express = cls.equals("motorway") || taiwan && cls.equals("trunk");
            if (!express && open.contains(e.getLong("way_id"))) continue;
            int a = e.getInt("begin_shape_index");
            int b = e.getInt("end_shape_index");
            double[] p = pts[(a + b) / 2];
            double[] q = pts[(a + b + 1) / 2];
            JSONObject at = new JSONObject().put("lat", round((p[0] + q[0]) / 2)).put("lon", round((p[1] + q[1]) / 2));
            if (express) at.put("search_filter", new JSONObject().put("min_road_class", "trunk")); // not the street below it
            out.add(at);
        }
        return out;
    }

    private JSONArray edges(String shape, String how, String rules) throws IOException, JSONException {
        JSONArray want = new JSONArray().put("edge.road_class").put("edge.way_id").put("edge.begin_shape_index").put("edge.end_shape_index");
        JSONObject r = ask("trace_attributes", new JSONObject().put("encoded_polyline", shape).put("shape_match", how).put("costing", rules)
            .put("filters", new JSONObject().put("attributes", want).put("action", "include")));
        // without this answer we can't say the route is allowed
        if (r == null || r.optJSONArray("edges") == null) throw new IOException("no check");
        return r.getJSONArray("edges");
    }

    private JSONArray near(double lat1, double lon1, double lat2, double lon2) throws JSONException {
        List<JSONObject> mine = new ArrayList<>();
        for (JSONObject p : avoid.values()) {
            double lat = p.getDouble("lat");
            double lon = p.getDouble("lon");
            if (lat > Math.min(lat1, lat2) - 0.1 && lat < Math.max(lat1, lat2) + 0.1 && lon > Math.min(lon1, lon2) - 0.1 && lon < Math.max(lon1, lon2) + 0.1) mine.add(p);
        }
        JSONArray out = new JSONArray();
        for (JSONObject p : mine.subList(Math.max(0, mine.size() - MOST_AVOIDED), mine.size())) out.put(p);
        return out;
    }

    /** null = the server says there is no such way. */
    private JSONObject ask(String what, JSONObject body) throws IOException, JSONException {
        long wait = last + gap - System.currentTimeMillis();
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        last = System.currentTimeMillis();
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("X-Client-Id", "github.com/a4623671/watch-nav");
        Web.Reply r = web.ask(SERVER + what, headers, body.toString().getBytes(StandardCharsets.UTF_8));
        if (r.status >= 500 || r.status == 429) throw new IOException("ride " + r.status);
        if (r.status != 200) return null;
        return new JSONObject(r.text());
    }

    static JSONObject packet(JSONObject trip, JSONObject leg) throws JSONException {
        double[][] p = decode(leg.getString("shape"));
        JSONArray pts = new JSONArray();
        for (double[] q : p) pts.put(new JSONArray().put(q[0]).put(q[1]));
        JSONArray steps = new JSONArray();
        JSONArray turns = leg.getJSONArray("maneuvers");
        for (int i = 0; i < turns.length(); i++) {
            JSONObject t = turns.getJSONObject(i);
            String kind = kind(t.getInt("type"));
            if (kind == null) continue;
            String name = name(t.optJSONArray("begin_street_names"), t.optJSONArray("street_names"));
            if (kind.equals("O")) {
                name = "第 " + t.optInt("roundabout_exit_count", 1) + " 個出口";
            }
            int at = kind.equals("END") ? pts.length() - 1 : t.getInt("begin_shape_index");
            steps.put(new JSONObject().put("i", at).put("k", kind).put("name", kind.equals("END") ? "" : name));
        }
        if (steps.length() == 0 || !steps.getJSONObject(steps.length() - 1).getString("k").equals("END")) {
            steps.put(new JSONObject().put("i", pts.length() - 1).put("k", "END").put("name", ""));
        }
        JSONObject sum = trip.getJSONObject("summary");
        JSONObject out = new JSONObject().put("pts", pts).put("steps", steps).put("way", "ride")
            .put("dist", Math.round(sum.getDouble("length") * 1000)).put("time", Math.round(sum.getDouble("time")));
        return Routes.light(out);
    }

    /** Valhalla's list of turns, as far as the rider has to do something. */
    static String kind(int type) {
        switch (type) {
            case 4: case 5: case 6: return "END";
            case 9: case 18: case 20: case 23: case 37: return "SR";
            case 10: return "R";
            case 11: return "HR";
            case 12: case 13: return "U";
            case 14: return "HL";
            case 15: return "L";
            case 16: case 19: case 21: case 24: case 38: return "SL";
            case 26: return "O";
            case 28: return "F";
            default: return null;
        }
    }

    /** The first real name; road numbers like 1甲 only when there is nothing else. */
    static String name(JSONArray... lists) throws JSONException {
        String number = "";
        for (JSONArray l : lists) {
            for (int i = 0; l != null && i < l.length(); i++) {
                String s = l.getString(i);
                if (!s.matches("\\p{L}{0,2}\\d+(-\\d+)?[甲乙丙丁戊己庚辛壬癸]?線?")) return s;
                if (number.isEmpty()) number = s;
            }
        }
        return number;
    }

    private static double round(double v) {
        return Math.round(v * 1e6) / 1e6;
    }

    /** Google's line format with six decimals: [[lat, lon], ...]. */
    static double[][] decode(String s) {
        List<double[]> out = new ArrayList<>();
        int i = 0;
        long lat = 0;
        long lon = 0;
        while (i < s.length()) {
            long[] d = new long[2];
            for (int k = 0; k < 2; k++) {
                int shift = 0;
                long v = 0;
                int c;
                do {
                    if (i >= s.length()) throw new IllegalArgumentException("cut off");
                    c = s.charAt(i++) - 63;
                    v |= (long) (c & 31) << shift;
                    shift += 5;
                } while (c >= 32);
                d[k] = (v & 1) != 0 ? ~(v >> 1) : v >> 1;
            }
            lat += d[0];
            lon += d[1];
            out.add(new double[] {lat / 1e6, lon / 1e6});
        }
        return out.toArray(new double[0][]);
    }
}
