package app.watchnav.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/** Map tiles from OpenFreeMap, kept on the phone for a month. */
public final class MapStore {
    private static final String INFO = "https://tiles.openfreemap.org/planet";
    private static final long DAY = 24L * 3600 * 1000;
    private static final int MAX_FILES = 400;
    private static final int TILES = 16384; // across the world at zoom 14

    private final Web web;
    private final File dir;
    private final Map<String, MapTile> open = new LinkedHashMap<String, MapTile>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, MapTile> e) {
            return size() > 6;
        }
    };
    private String address;
    private long addressAt;

    public MapStore(Web web, File dir) {
        this.web = web;
        this.dir = dir;
        dir.mkdirs();
    }

    /** key = "x_y" at zoom 16, or "13_x_y" and "10_x_y" for the map from far away. */
    public synchronized JSONObject square(String key) throws IOException, JSONException {
        String[] p = key.split("_");
        int z = p.length == 3 ? Integer.parseInt(p[0]) : 16;
        if (p.length < 2 || p.length > 3 || p.length == 3 && z != 13 && z != 10) throw new IllegalArgumentException("bad square");
        int x = Integer.parseInt(p[p.length - 2]);
        int y = Integer.parseInt(p[p.length - 1]);
        if (x < 0 || y < 0 || x >= 1 << z || y >= 1 << z) throw new IllegalArgumentException("bad square");
        if (z == 16) return tile(14, x >> 2, y >> 2).square(x & 3, y & 3);
        return tile(z - 1, x >> 1, y >> 1).square(x & 1, y & 1);
    }

    /** Name of the street that goes from here (lat, lon) towards there, or "". */
    public synchronized String street(double lat, double lon, double lat2, double lon2) throws IOException, JSONException {
        double[] a = at(lat, lon);
        double[] b = at(lat2, lon2);
        int x = (int) a[0];
        int y = (int) a[1];
        double metres = 40075017 * Math.cos(Math.toRadians(lat)) / TILES / 4096; // one step inside a tile
        return tile(14, x, y).street((a[0] - x) * 4096, (a[1] - y) * 4096, b[0] - a[0], b[1] - a[1], 25 / metres);
    }

    private static double[] at(double lat, double lon) {
        double r = Math.toRadians(lat);
        return new double[] {(lon + 180) / 360 * TILES, (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * TILES};
    }

    private MapTile tile(int z, int x, int y) throws IOException, JSONException {
        String name = (z == 14 ? "" : z + "_") + x + "_" + y;
        MapTile tile = open.get(name);
        if (tile == null) {
            tile = new MapTile(load(name, z, x, y), z != 14);
            open.put(name, tile);
        }
        return tile;
    }

    private byte[] load(String name, int z, int x, int y) throws IOException, JSONException {
        File file = new File(dir, name + ".pbf");
        boolean have = file.isFile();
        if (have && System.currentTimeMillis() - file.lastModified() < 30 * DAY) return Files.readAllBytes(file.toPath());
        try {
            Web.Reply r = web.ask(address().replace("{z}", "" + z).replace("{x}", "" + x).replace("{y}", "" + y), null, null);
            byte[] data;
            if (r.status == 200) data = r.body;
            else if (r.status == 204 || r.status == 404) data = new byte[0]; // open sea
            else throw new IOException("map " + r.status);
            Files.write(file.toPath(), data);
            tidy();
            return data;
        } catch (IOException e) {
            address = null;
            if (have) return Files.readAllBytes(file.toPath()); // old is better than none
            throw e;
        }
    }

    private String address() throws IOException, JSONException {
        if (address == null || System.currentTimeMillis() - addressAt > DAY) {
            Web.Reply r = web.ask(INFO, null, null);
            if (r.status != 200) throw new IOException("map info " + r.status);
            address = new JSONObject(r.text()).getJSONArray("tiles").getString(0);
            addressAt = System.currentTimeMillis();
        }
        return address;
    }

    private void tidy() {
        File[] all = dir.listFiles();
        if (all == null || all.length <= MAX_FILES) return;
        Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < all.length - MAX_FILES; i++) all[i].delete();
    }
}
