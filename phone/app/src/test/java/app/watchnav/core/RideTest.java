package app.watchnav.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class RideTest {
    /** A pretend Valhalla: first the fast way, then, once the closed roads are left out, the allowed one. */
    private static final class Valhalla implements Web {
        final List<JSONObject> routes = new ArrayList<>();
        final List<String> clients = new ArrayList<>();
        String fast = "trunk";
        boolean closedToMopeds;
        boolean stubborn;
        boolean checkDown;

        @Override
        public Reply ask(String url, java.util.Map<String, String> h, byte[] body) throws IOException {
            try {
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                clients.add(h.get("X-Client-Id"));
                if (url.endsWith("/route")) {
                    routes.add(in);
                    boolean slow = in.has("exclude_locations") && !stubborn;
                    return ok(route(slow));
                }
                if (checkDown) return new Reply(400, "{}".getBytes(StandardCharsets.UTF_8), null);
                boolean slow = in.getString("encoded_polyline").equals(line(SLOW));
                boolean scooter = in.getString("costing").equals("motor_scooter");
                JSONArray e = new JSONArray().put(edge(1, "primary", 0, 1));
                if (slow) e.put(edge(3, "secondary", 1, 2));
                else if (!scooter || !closedToMopeds) e.put(edge(2, fast, 1, 2));
                return ok(new JSONObject().put("edges", e));
            } catch (JSONException e) {
                throw new IOException(e);
            }
        }

        private static Reply ok(JSONObject o) {
            return new Reply(200, o.toString().getBytes(StandardCharsets.UTF_8), null);
        }

        private static JSONObject edge(long way, String cls, int a, int b) throws JSONException {
            return new JSONObject().put("way_id", way).put("road_class", cls).put("begin_shape_index", a).put("end_shape_index", b);
        }

        private static JSONObject route(boolean slow) throws JSONException {
            JSONArray turns = new JSONArray()
                .put(new JSONObject().put("type", 1).put("begin_shape_index", 0))
                .put(new JSONObject().put("type", 15).put("begin_shape_index", 1).put("street_names", new JSONArray().put("1甲").put("重新路一段")))
                .put(new JSONObject().put("type", 4).put("begin_shape_index", 2));
            return new JSONObject().put("trip", new JSONObject()
                .put("summary", new JSONObject().put("length", 2.1).put("time", 300.4))
                .put("legs", new JSONArray().put(new JSONObject().put("shape", line(slow ? SLOW : FAST)).put("maneuvers", turns))));
        }
    }

    private static final double[][] FAST = {{25.05, 121.5}, {25.05, 121.51}, {25.06, 121.51}};
    private static final double[][] SLOW = {{25.05, 121.5}, {25.05, 121.511}, {25.06, 121.51}};

    static String line(double[][] pts) {
        StringBuilder s = new StringBuilder();
        long[] last = new long[2];
        for (double[] p : pts) {
            for (int k = 0; k < 2; k++) {
                long v = Math.round(p[k] * 1e6);
                long d = v - last[k];
                last[k] = v;
                d = d < 0 ? ~(d << 1) : d << 1;
                while (d >= 32) {
                    s.append((char) ((32 | d & 31) + 63));
                    d >>= 5;
                }
                s.append((char) (d + 63));
            }
        }
        return s.toString();
    }

    private static Ride quick(Web web) {
        Ride r = new Ride(web);
        r.gap = 0;
        return r;
    }

    private static JSONObject taipei(Ride ride) throws Exception {
        return ride.find(25.05, 121.5, 25.06, 121.51, Double.NaN);
    }

    @Test
    public void leavesOutExpresswaysAndRemembersThem() throws Exception {
        Valhalla web = new Valhalla();
        Ride ride = quick(web);
        JSONObject r = taipei(ride);
        assertEquals("ride", r.getString("way"));
        assertEquals(2100, r.getInt("dist"));
        assertEquals(121.511, r.getJSONArray("pts").getJSONArray(1).getDouble(1), 1e-9);
        assertEquals("[{\"i\":1,\"k\":\"L\",\"name\":\"重新路一段\"},{\"i\":2,\"k\":\"END\",\"name\":\"\"}]", sorted(r.getJSONArray("steps")));
        assertEquals(2, web.routes.size());
        JSONObject out = web.routes.get(1).getJSONArray("exclude_locations").getJSONObject(0);
        assertEquals("the middle of the closed part", 25.055, out.getDouble("lat"), 1e-6);
        assertEquals("only the expressway, not the street under it", "trunk", out.getJSONObject("search_filter").getString("min_road_class"));
        assertEquals("github.com/a4623671/watch-nav", web.clients.get(0));
        taipei(ride);
        assertEquals("the next route leaves them out at once", 3, web.routes.size());
    }

    @Test
    public void leavesOutRoadsClosedToSmallScootersOnly() throws Exception {
        Valhalla web = new Valhalla();
        web.fast = "primary";
        web.closedToMopeds = true;
        taipei(quick(web));
        assertEquals(2, web.routes.size());
        assertFalse(web.routes.get(1).getJSONArray("exclude_locations").getJSONObject(0).has("search_filter"));
    }

    @Test
    public void anOpenRoadIsTakenAtOnce() throws Exception {
        Valhalla web = new Valhalla();
        web.fast = "primary";
        assertEquals(121.51, taipei(quick(web)).getJSONArray("pts").getJSONArray(1).getDouble(1), 1e-9);
        assertEquals(1, web.routes.size());
        assertFalse(web.routes.get(0).getJSONArray("locations").getJSONObject(0).has("heading"));
    }

    @Test
    public void neverGivesOutARouteThatFailsTheCheck() throws Exception {
        Valhalla web = new Valhalla();
        web.stubborn = true;
        try {
            taipei(quick(web));
            fail();
        } catch (Ride.Unsafe expected) {
            assertTrue(web.routes.size() >= 2);
        }
        Valhalla blind = new Valhalla();
        blind.fast = "primary";
        blind.checkDown = true;
        try {
            taipei(quick(blind));
            fail("a route that can't be checked");
        } catch (IOException expected) {
            // said as "no route" on the watch, which tries again later
        }
    }

    @Test
    public void trunkRoadsAreOnlyClosedInTaiwan() throws Exception {
        assertTrue(Ride.inTaiwan(25.05, 121.5));
        assertTrue("金門", Ride.inTaiwan(24.44, 118.32));
        assertFalse("沖繩", Ride.inTaiwan(24.34, 124.16));
        Valhalla web = new Valhalla();
        quick(web).find(43.06, 141.35, 43.07, 141.36, 90);
        assertEquals(1, web.routes.size());
        assertEquals(90, web.routes.get(0).getJSONArray("locations").getJSONObject(0).getInt("heading"));
    }

    @Test
    public void noWayAtAll() throws Exception {
        assertNull(taipei(quick((u, h, b) -> new Web.Reply(400, "{\"error_code\":442}".getBytes(StandardCharsets.UTF_8), null))));
    }

    @Test
    public void namesPreferWordsOverNumbers() throws Exception {
        assertEquals("重新路一段", Ride.name(null, new JSONArray("[\"1甲\",\"重新路一段\"]")));
        assertEquals("環河路", Ride.name(new JSONArray("[\"北100\",\"環河路\"]")));
        assertEquals("64", Ride.name(new JSONArray("[\"64\",\"台64線\"]")));
        assertEquals("", Ride.name((JSONArray) null));
    }

    private static String sorted(JSONArray steps) throws JSONException {
        StringBuilder s = new StringBuilder("[");
        for (int i = 0; i < steps.length(); i++) {
            JSONObject o = steps.getJSONObject(i);
            s.append(i > 0 ? "," : "").append("{\"i\":").append(o.getInt("i")).append(",\"k\":\"").append(o.getString("k")).append("\",\"name\":\"").append(o.getString("name")).append("\"}");
        }
        return s.append("]").toString();
    }
}
