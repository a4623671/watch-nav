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
        trip(out, "sapporo", 43.0672, 141.3508, 43.0625, 141.3536);
        trip(out, "taipei", 25.0461, 121.5172, 25.0374, 121.5168);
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
