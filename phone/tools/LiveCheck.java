package app.watchnav.core;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.json.JSONObject;

/**
 * Asks the real map, route and search services a few questions about public
 * landmarks, to see that we still understand their answers. Not part of the app.
 * usage: LiveCheck <output folder>
 */
public final class LiveCheck {
    public static void main(String[] args) throws Exception {
        File out = new File(args[0]);
        out.mkdirs();
        Search search = new Search(Web.REAL);
        double[] sapporo = {43.0686, 141.3508};
        double[] taipei = {25.0478, 121.517};
        for (Object[] q : new Object[][] {{"札幌駅", sapporo}, {"札幌市時計台", sapporo}, {"大通公園", sapporo}, {"台北車站", taipei}, {"中正紀念堂", taipei}, {"臺北101", taipei}}) {
            List<Place> l;
            try {
                l = search.find((String) q[0], (double[]) q[1]);
            } catch (java.io.IOException e) {
                System.out.println(q[0] + ": " + e + ", once more");
                Thread.sleep(5000);
                l = search.find((String) q[0], (double[]) q[1]);
            }
            System.out.println(q[0] + ": " + l.size());
            for (Place p : l.subList(0, Math.min(3, l.size()))) System.out.println("   " + p.name + " | " + p.area + " | " + p.lat + "," + p.lon);
            Thread.sleep(1200);
        }
        Ride ride = new Ride(Web.REAL);
        int wrong = 0;
        wrong += ride(out, ride, "ride-tamsui", 25.0478, 121.5170, 25.1677, 121.4450);
        wrong += ride(out, ride, "ride-sanchong", 25.0556, 121.4843, 25.0347, 121.5218);
        wrong += ride(out, ride, "ride-taichung", 24.1369, 120.6850, 24.0817, 120.5385);
        wrong += ride(out, ride, "ride-tainan", 22.6394, 120.3025, 22.9971, 120.2126);
        if (wrong > 0) throw new AssertionError(wrong + " parts of scooter routes are closed to scooters");
        trip(out, "sapporo", 43.0672, 141.3508, 43.0625, 141.3536);
        trip(out, "taipei", 25.0461, 121.5172, 25.0374, 121.5168);
    }

    /** One scooter route, and what OpenStreetMap itself says about every road on it. */
    private static int ride(File out, Ride ride, String name, double lat1, double lon1, double lat2, double lon2) throws Exception {
        long from = System.currentTimeMillis();
        JSONObject route = ride.find(lat1, lon1, lat2, lon2, Double.NaN);
        System.out.println(name + ": " + route.getInt("dist") + " m, " + route.getInt("time") / 60 + " min, " + route.getJSONArray("pts").length() + " points, "
            + route.toString().length() + " bytes, found in " + (System.currentTimeMillis() - from) + " ms, steps " + route.getJSONArray("steps"));
        java.util.Set<Long> ways = new java.util.TreeSet<>();
        for (int i = 0; i < ride.roads.length(); i++) ways.add(ride.roads.getJSONObject(i).getLong("way_id"));
        String ids = ways.toString().replaceAll("[\\[\\] ]", "");
        org.json.JSONArray found = new JSONObject(Web.REAL.ask("https://api.openstreetmap.org/api/0.6/ways.json?ways=" + ids, null, null).text()).getJSONArray("elements");
        int wrong = 0;
        for (int i = 0; i < found.length(); i++) {
            JSONObject t = found.getJSONObject(i).optJSONObject("tags");
            if (t == null) continue;
            String road = t.optString("highway");
            boolean closed = road.startsWith("motorway") || road.startsWith("trunk") || t.optString("moped").equals("no") || t.optString("motorroad").equals("yes")
                || t.optString("motorcycle").equals("no") && !t.optString("moped").equals("yes") && !t.optString("moped").equals("designated");
            if (closed) {
                wrong++;
                System.out.println("   CLOSED " + t.optString("name") + " " + t);
            }
        }
        System.out.println("   roads checked: " + found.length() + " of " + ways.size() + ", closed: " + wrong);
        // the map for the picture of the whole way, and the squares close to the start
        double x0 = 999, x1 = -999, y0 = 999, y1 = -999;
        for (int i = 0; i < route.getJSONArray("pts").length(); i++) {
            org.json.JSONArray p = route.getJSONArray("pts").getJSONArray(i);
            x0 = Math.min(x0, p.getDouble(1));
            x1 = Math.max(x1, p.getDouble(1));
            y0 = Math.min(y0, p.getDouble(0));
            y1 = Math.max(y1, p.getDouble(0));
        }
        MapStore maps = new MapStore(Web.REAL, new File(out, "tiles"));
        JSONObject cells = new JSONObject();
        double[][] at = {{13, (y0 + y1) / 2, (x0 + x1) / 2}, {10, (y0 + y1) / 2, (x0 + x1) / 2}, {13, lat1, lon1}, {16, lat1, lon1}};
        for (double[] a : at) {
            int n = 1 << (int) a[0];
            double r = Math.toRadians(a[1]);
            int cx = (int) ((a[2] + 180) / 360 * n);
            int cy = (int) ((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n);
            StringBuilder sizes = new StringBuilder();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    String key = (a[0] == 16 ? "" : (int) a[0] + "_") + (cx + dx) + "_" + (cy + dy);
                    JSONObject c = maps.square(key);
                    cells.put(key, c);
                    sizes.append(' ').append(c.getJSONArray("r").length()).append('/').append(c.toString().getBytes(StandardCharsets.UTF_8).length);
                }
            }
            System.out.println("   zoom " + (int) a[0] + " lines/bytes:" + sizes);
        }
        Files.write(new File(out, name + ".json").toPath(), new JSONObject().put("route", route).put("cells", cells).toString().getBytes(StandardCharsets.UTF_8));
        return wrong;
    }

    private static void trip(File out, String name, double lat1, double lon1, double lat2, double lon2) throws Exception {
        JSONObject route = new Routes(Web.REAL).find(lat1, lon1, lat2, lon2);
        MapStore maps = new MapStore(Web.REAL, new File(out, "tiles"));
        Routes.nameTurns(route, maps);
        System.out.println(name + " route: " + route.getInt("dist") + " m, " + route.getInt("time") + " s, " + route.getJSONArray("pts").length() + " points, steps " + route.getJSONArray("steps"));
        JSONObject cells = new JSONObject();
        int n = 65536;
        for (double t = 0; t <= 1; t += 0.25) {
            double lat = Math.toRadians(lat1 + (lat2 - lat1) * t);
            int x = (int) ((lon1 + (lon2 - lon1) * t + 180) / 360 * n);
            int y = (int) ((1 - Math.log(Math.tan(lat) + 1 / Math.cos(lat)) / Math.PI) / 2 * n);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    String key = (x + dx) + "_" + (y + dy);
                    if (cells.has(key)) continue;
                    JSONObject c = maps.square(key);
                    cells.put(key, c);
                    System.out.println("   square " + key + ": lines " + c.getJSONArray("r").length() + ", areas " + c.getJSONArray("a").length()
                        + ", names " + c.getJSONArray("l") + ", " + c.toString().getBytes(StandardCharsets.UTF_8).length + " bytes");
                }
            }
        }
        Files.write(new File(out, name + ".json").toPath(), new JSONObject().put("route", route).put("cells", cells).toString().getBytes(StandardCharsets.UTF_8));
    }
}
