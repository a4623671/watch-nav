package app.watchnav.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reads one vector map tile (Mapbox Vector Tile 2.1, OpenMapTiles layers, zoom 14)
 * and cuts it into 4 x 4 small squares of plain lines for the watch. For a map seen
 * from far away it takes a zoom 12 or 9 tile instead, keeps only the bigger roads,
 * water and the names of towns, and cuts it into 2 x 2 squares.
 */
public final class MapTile {
    private static final int SIZE = 1024; // one square; a tile is 4096 wide
    private static final int MAX_LINES = 320; // per square, so the watch keeps up
    private static final int MAX_FAR = 180;
    private static final Set<String> NEEDED = new HashSet<>(java.util.Arrays.asList("transportation", "water", "waterway", "park", "landcover", "poi", "transportation_name", "place"));

    private static final class Shape {
        int kind;
        List<int[]> lines; // each [x, y, x, y, ...]
        boolean area;
    }

    private static final class Label {
        String text;
        int x;
        int y;
        int rank;
    }

    private static final class Street {
        String name;
        List<int[]> lines;
    }

    private final List<Shape> roads = new ArrayList<>();
    private final List<Shape> areas = new ArrayList<>();
    private final List<Label> labels = new ArrayList<>();
    private final List<Street> streets = new ArrayList<>();

    private final boolean far;

    public MapTile(byte[] data) {
        this(data, false);
    }

    public MapTile(byte[] data, boolean far) {
        this.far = far;
        Reader r = new Reader(data, 0, data.length);
        while (r.more()) {
            int tag = r.tag();
            if (tag == (3 << 3 | 2)) layer(r.sub());
            else r.skip(tag);
        }
    }

    // ---- protobuf -----------------------------------------------------------

    private static final class Reader {
        final byte[] b;
        int p;
        final int end;

        Reader(byte[] b, int p, int end) {
            this.b = b;
            this.p = p;
            this.end = end;
        }

        boolean more() {
            return p < end;
        }

        long varint() {
            long v = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (p >= end) throw new IllegalArgumentException("cut off");
                byte x = b[p++];
                v |= (long) (x & 127) << shift;
                if (x >= 0) return v;
            }
            throw new IllegalArgumentException("bad number");
        }

        int tag() {
            return (int) varint();
        }

        Reader sub() {
            int n = (int) varint();
            if (n < 0 || p + n > end) throw new IllegalArgumentException("cut off");
            Reader r = new Reader(b, p, p + n);
            p += n;
            return r;
        }

        String text() {
            Reader r = sub();
            return new String(b, r.p, r.end - r.p, StandardCharsets.UTF_8);
        }

        void skip(int tag) {
            switch (tag & 7) {
                case 0: varint(); break;
                case 1: p += 8; break;
                case 2: sub(); break;
                case 5: p += 4; break;
                default: throw new IllegalArgumentException("bad field");
            }
        }
    }

    private void layer(Reader r) {
        String name = "";
        int extent = 4096;
        List<Reader> features = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        while (r.more()) {
            int tag = r.tag();
            switch (tag >> 3) {
                case 1: name = r.text(); break;
                case 2: features.add(r.sub()); break;
                case 3: keys.add(r.text()); break;
                case 4: values.add(value(r.sub())); break;
                case 5: extent = (int) r.varint(); break;
                default: r.skip(tag);
            }
        }
        if (!NEEDED.contains(name)) return;
        for (Reader f : features) feature(name, extent, f, keys, values);
    }

    private static Object value(Reader r) {
        Object v = null;
        while (r.more()) {
            int tag = r.tag();
            switch (tag >> 3) {
                case 1: v = r.text(); break;
                case 4:
                case 5: v = r.varint(); break;
                case 6: { long n = r.varint(); v = (n >>> 1) ^ -(n & 1); break; }
                case 7: v = r.varint() != 0; break;
                default: r.skip(tag);
            }
        }
        return v;
    }

    private void feature(String layer, int extent, Reader r, List<String> keys, List<Object> values) {
        Map<String, Object> tags = new HashMap<>();
        int type = 0;
        Reader geometry = null;
        while (r.more()) {
            int tag = r.tag();
            switch (tag >> 3) {
                case 2: {
                    Reader t = r.sub();
                    while (t.more()) {
                        int k = (int) t.varint();
                        int v = (int) t.varint();
                        if (k < keys.size() && v < values.size()) tags.put(keys.get(k), values.get(v));
                    }
                    break;
                }
                case 3: type = (int) r.varint(); break;
                case 4: geometry = r.sub(); break;
                default: r.skip(tag);
            }
        }
        if (geometry == null) return;
        String cls = str(tags, "class");

        if (far ? layer.equals("poi") || layer.equals("transportation_name") || layer.equals("park") || layer.equals("landcover") : layer.equals("place")) return;
        if (layer.equals("poi") || layer.equals("place")) {
            int rank = far ? placeRank(cls) : labelRank(cls, str(tags, "subclass"));
            String text = str(tags, "name");
            if (type != 1 || rank < 0 || text.isEmpty()) return;
            int[] at = geometry(geometry, extent).get(0);
            Label l = new Label();
            l.text = text.length() > 9 ? text.substring(0, 8) + "…" : text;
            l.x = at[0];
            l.y = at[1];
            Object order = tags.get("rank"); // how important the map makers find it, 1 first
            l.rank = rank * 1000 + (order instanceof Long ? (int) Math.min(999, (Long) order) : 999);
            labels.add(l);
            return;
        }
        if (layer.equals("transportation_name")) {
            if (type != 2 || str(tags, "name").isEmpty() || cls.equals("rail") || cls.equals("transit")) return;
            Street st = new Street();
            st.name = str(tags, "name");
            st.lines = geometry(geometry, extent);
            streets.add(st);
            return;
        }
        Shape s = new Shape();
        if (layer.equals("transportation") && type == 2) {
            s.kind = far ? farKind(cls) : roadKind(cls, str(tags, "subclass"), str(tags, "service"));
        } else if (layer.equals("waterway") && type == 2) {
            if (far && !cls.equals("river")) return;
            s.kind = 4;
        } else if (type == 3 && layer.equals("water")) {
            s.area = true;
        } else if (type == 3 && (layer.equals("park") || layer.equals("landcover") && (cls.equals("grass") || cls.equals("wood")))) {
            s.area = true;
            s.kind = 1;
        } else {
            return;
        }
        if (s.kind < 0) return;
        s.lines = geometry(geometry, extent);
        (s.area ? areas : roads).add(s);
    }

    private static String str(Map<String, Object> tags, String key) {
        Object v = tags.get(key);
        return v instanceof String ? (String) v : "";
    }

    // 0 big, 1 middle, 2 small, 3 footpath, 5 railway (4 is water, see above), -1 leave out
    private static int roadKind(String cls, String sub, String service) {
        switch (cls) {
            case "motorway":
            case "trunk":
            case "primary": return 0;
            case "secondary":
            case "tertiary": return 1;
            case "minor": return 2;
            case "service": return service.isEmpty() || service.equals("alley") ? 3 : -1;
            case "path":
            case "track": return 3;
            case "rail":
            case "transit": return sub.equals("subway") || !service.isEmpty() ? -1 : 5;
            default: return -1;
        }
    }

    private static int farKind(String cls) {
        switch (cls) {
            case "motorway":
            case "trunk":
            case "primary": return 0;
            case "secondary": return 1;
            case "tertiary": return 2;
            default: return -1;
        }
    }

    private static int placeRank(String cls) {
        switch (cls) {
            case "city": return 0;
            case "town": return 1;
            case "suburb": return 2;
            case "village": return 3;
            default: return -1;
        }
    }

    private static int labelRank(String cls, String sub) {
        if (cls.equals("railway") && (sub.equals("station") || sub.equals("subway") || sub.equals("halt"))) return 0;
        if (cls.equals("attraction") || cls.equals("castle") || cls.equals("park") || cls.equals("stadium")) return 1;
        if (cls.equals("museum")) return 2;
        return -1;
    }

    private List<int[]> geometry(Reader r, int extent) {
        double whole = far ? 2 * SIZE : 4 * SIZE;
        List<int[]> out = new ArrayList<>();
        int[] cur = new int[64];
        int n = 0;
        int x = 0;
        int y = 0;
        while (r.more()) {
            int c = (int) r.varint();
            int cmd = c & 7;
            int count = c >>> 3;
            if (cmd == 7) { // close the ring
                if (n >= 2) {
                    if (n + 2 > cur.length) cur = java.util.Arrays.copyOf(cur, cur.length * 2);
                    cur[n++] = cur[0];
                    cur[n++] = cur[1];
                }
                continue;
            }
            for (int i = 0; i < count; i++) {
                int a = (int) r.varint();
                int b = (int) r.varint();
                x += (a >>> 1) ^ -(a & 1);
                y += (b >>> 1) ^ -(b & 1);
                if (cmd == 1 && n > 0) {
                    out.add(java.util.Arrays.copyOf(cur, n));
                    n = 0;
                }
                if (n + 2 > cur.length) cur = java.util.Arrays.copyOf(cur, cur.length * 2);
                cur[n++] = (int) Math.round(x * whole / extent);
                cur[n++] = (int) Math.round(y * whole / extent);
            }
        }
        if (n > 0) out.add(java.util.Arrays.copyOf(cur, n));
        if (out.isEmpty()) out.add(new int[] {-1, -1});
        return out;
    }

    /**
     * The named street that runs along (x, y) in the direction (dx, dy), at most `reach` away, or "".
     * Footpaths beside a road have no name of their own, so walkers need the road's.
     */
    public String street(double x, double y, double dx, double dy, double reach) {
        String best = "";
        double bestD = reach;
        double len = Math.hypot(dx, dy);
        for (Street s : streets) {
            for (int[] p : s.lines) {
                for (int i = 2; i < p.length; i += 2) {
                    double ex = p[i] - p[i - 2];
                    double ey = p[i + 1] - p[i - 1];
                    double el = Math.hypot(ex, ey);
                    if (el == 0 || Math.abs(ex * dx + ey * dy) < 0.9 * el * len) continue; // not the same way
                    double t = Math.max(0, Math.min(1, ((x - p[i - 2]) * ex + (y - p[i - 1]) * ey) / (el * el)));
                    double d = Math.hypot(x - p[i - 2] - ex * t, y - p[i - 1] - ey * t);
                    if (d < bestD) {
                        bestD = d;
                        best = s.name;
                    }
                }
            }
        }
        return best;
    }

    // ---- squares ------------------------------------------------------------

    /** Square (sx, sy), each 0..3 (0..1 from far away), as { r: [[kind, x, y, dx, dy...]], a: [...], l: [[name, x, y]] }. */
    public JSONObject square(int sx, int sy) throws JSONException {
        int ox = sx * SIZE;
        int oy = sy * SIZE;
        List<int[]> lines = new ArrayList<>(); // kind first
        Set<String> seen = new HashSet<>();
        for (Shape s : roads) {
            for (int[] line : s.lines) {
                for (int[] part : clipLine(line, ox, oy)) {
                    int[] simple = simplify(part, far ? 7 : s.kind == 3 ? 6 : 4);
                    if (simple.length < 4 || length(simple) < (far || s.kind == 3 ? 25 : 8)) continue;
                    int[] one = withKind(s.kind, simple);
                    if (seen.add(java.util.Arrays.toString(one))) lines.add(one);
                }
            }
        }
        int most = far ? MAX_FAR : MAX_LINES;
        if (lines.size() > most) { // drop the shortest footpaths first, from far away the shortest small roads
            Collections.sort(lines, (a, b) -> Double.compare(weight(b), weight(a)));
            lines = lines.subList(0, most);
        }
        JSONArray r = new JSONArray();
        for (int[] l : lines) r.put(delta(l));

        JSONArray a = new JSONArray();
        for (Shape s : areas) {
            for (int[] ring : s.lines) {
                double size = ringArea(ring);
                if (size <= 0) continue; // holes turn the other way
                int[] cut = simplify(clipRing(ring, ox, oy), 9);
                if (cut.length < 8 || Math.abs(ringArea(cut)) < 2500) continue;
                a.put(delta(withKind(s.kind, cut)));
            }
        }

        List<Label> mine = new ArrayList<>();
        for (Label l : labels) if (l.x >= ox && l.x < ox + SIZE && l.y >= oy && l.y < oy + SIZE) mine.add(l);
        Collections.sort(mine, (p, q) -> p.rank - q.rank);
        JSONArray names = new JSONArray();
        Set<String> used = new HashSet<>();
        for (Label l : mine) {
            if (names.length() < 4 && used.add(l.text)) names.put(new JSONArray().put(l.text).put(l.x - ox).put(l.y - oy));
        }
        return new JSONObject().put("r", r).put("a", a).put("l", names);
    }

    private static int[] withKind(int kind, int[] pts) {
        int[] out = new int[pts.length + 1];
        out[0] = kind;
        System.arraycopy(pts, 0, out, 1, pts.length);
        return out;
    }

    private double weight(int[] l) {
        double w = 0;
        for (int i = 3; i < l.length; i += 2) w += Math.hypot(l[i] - l[i - 2], l[i + 1] - l[i - 1]);
        return w * (l[0] == 3 ? 0.2 : far && l[0] < 2 ? 40 : 10);
    }

    private static double length(int[] p) {
        double w = 0;
        for (int i = 2; i < p.length; i += 2) w += Math.hypot(p[i] - p[i - 2], p[i + 1] - p[i - 1]);
        return w;
    }

    private static JSONArray delta(int[] l) {
        JSONArray out = new JSONArray().put(l[0]);
        int x = 0;
        int y = 0;
        for (int i = 1; i < l.length; i += 2) {
            out.put(l[i] - x).put(l[i + 1] - y);
            x = l[i];
            y = l[i + 1];
        }
        return out;
    }

    /** Parts of the line inside the square, moved so the square starts at 0, 0. */
    static List<int[]> clipLine(int[] p, int ox, int oy) {
        List<int[]> out = new ArrayList<>();
        List<Integer> cur = new ArrayList<>();
        for (int i = 2; i < p.length; i += 2) {
            double x0 = p[i - 2] - ox;
            double y0 = p[i - 1] - oy;
            double dx = p[i] - ox - x0;
            double dy = p[i + 1] - oy - y0;
            double t0 = 0;
            double t1 = 1;
            double[] q = {-dx, dx, -dy, dy};
            double[] d = {x0, SIZE - x0, y0, SIZE - y0};
            boolean in = true;
            for (int e = 0; e < 4 && in; e++) {
                if (q[e] == 0) in = d[e] >= 0;
                else {
                    double t = d[e] / q[e];
                    if (q[e] < 0) t0 = Math.max(t0, t);
                    else t1 = Math.min(t1, t);
                    in = t0 <= t1;
                }
            }
            if (!in) {
                flush(out, cur);
                continue;
            }
            int ax = (int) Math.round(x0 + dx * t0);
            int ay = (int) Math.round(y0 + dy * t0);
            int bx = (int) Math.round(x0 + dx * t1);
            int by = (int) Math.round(y0 + dy * t1);
            if (t0 > 0 || cur.isEmpty()) {
                flush(out, cur);
                cur.add(ax);
                cur.add(ay);
            }
            cur.add(bx);
            cur.add(by);
            if (t1 < 1) flush(out, cur);
        }
        flush(out, cur);
        return out;
    }

    private static void flush(List<int[]> out, List<Integer> cur) {
        if (cur.size() >= 4) out.add(ints(cur));
        cur.clear();
    }

    private static int[] ints(List<Integer> l) {
        int[] a = new int[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    /** Sutherland-Hodgman on a closed ring. */
    static int[] clipRing(int[] ring, int ox, int oy) {
        List<double[]> pts = new ArrayList<>();
        for (int i = 0; i < ring.length - 2; i += 2) pts.add(new double[] {ring[i] - ox, ring[i + 1] - oy});
        for (int e = 0; e < 4; e++) {
            int k = e / 2;
            double edge = e % 2 == 0 ? 0 : SIZE;
            List<double[]> next = new ArrayList<>();
            for (int i = 0; i < pts.size(); i++) {
                double[] a = pts.get((i + pts.size() - 1) % pts.size());
                double[] b = pts.get(i);
                boolean ia = e % 2 == 0 ? a[k] >= edge : a[k] <= edge;
                boolean ib = e % 2 == 0 ? b[k] >= edge : b[k] <= edge;
                if (ia != ib) {
                    double t = (edge - a[k]) / (b[k] - a[k]);
                    next.add(new double[] {a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t});
                }
                if (ib) next.add(b);
            }
            pts = next;
        }
        if (pts.size() < 3) return new int[0];
        int[] out = new int[pts.size() * 2 + 2];
        for (int i = 0; i < pts.size(); i++) {
            out[2 * i] = (int) Math.round(pts.get(i)[0]);
            out[2 * i + 1] = (int) Math.round(pts.get(i)[1]);
        }
        out[out.length - 2] = out[0];
        out[out.length - 1] = out[1];
        return out;
    }

    static double ringArea(int[] p) {
        double s = 0;
        for (int i = 2; i < p.length; i += 2) s += (double) p[i - 2] * p[i + 1] - (double) p[i] * p[i - 1];
        return s / 2;
    }

    /** Douglas-Peucker. */
    static int[] simplify(int[] p, double tolerance) {
        int n = p.length / 2;
        if (n < 3) return p;
        boolean[] keep = new boolean[n];
        keep(p, tolerance, keep, 0);
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (keep[i]) {
                out.add(p[2 * i]);
                out.add(p[2 * i + 1]);
            }
        }
        return ints(out);
    }

    /** Marks the points of p that matter, in keep[first...]. */
    static void keep(int[] p, double tolerance, boolean[] keep, int first) {
        int n = p.length / 2;
        keep[first] = true;
        keep[first + n - 1] = true;
        java.util.ArrayDeque<int[]> todo = new java.util.ArrayDeque<>();
        todo.push(new int[] {0, n - 1});
        while (!todo.isEmpty()) {
            int[] s = todo.pop();
            int a = s[0];
            int b = s[1];
            double dx = p[2 * b] - p[2 * a];
            double dy = p[2 * b + 1] - p[2 * a + 1];
            double len = Math.hypot(dx, dy);
            double worst = 0;
            int at = -1;
            for (int i = a + 1; i < b; i++) {
                double ex = p[2 * i] - p[2 * a];
                double ey = p[2 * i + 1] - p[2 * a + 1];
                double d = len == 0 ? Math.hypot(ex, ey) : Math.abs(dx * ey - dy * ex) / len;
                if (d > worst) {
                    worst = d;
                    at = i;
                }
            }
            if (worst > tolerance) {
                keep[first + at] = true;
                todo.push(new int[] {a, at});
                todo.push(new int[] {at, b});
            }
        }
    }
}
