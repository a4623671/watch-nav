package app.watchnav.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Writes a small vector tile, so tests need no downloaded map. */
final class TileMaker {
    private final ByteArrayOutputStream tile = new ByteArrayOutputStream();

    static void num(ByteArrayOutputStream o, long v) {
        while ((v & ~127L) != 0) {
            o.write((int) (v & 127 | 128));
            v >>>= 7;
        }
        o.write((int) v);
    }

    static void field(ByteArrayOutputStream o, int n, byte[] b) {
        num(o, n << 3 | 2);
        num(o, b.length);
        o.write(b, 0, b.length);
    }

    static byte[] utf(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** type 1 point, 2 line, 3 area; tags = key, value, key, value... */
    TileMaker add(String layer, int type, String[] tags, int... xy) {
        ByteArrayOutputStream l = new ByteArrayOutputStream();
        num(l, 15 << 3);
        num(l, 2);
        field(l, 1, utf(layer));
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        ByteArrayOutputStream t = new ByteArrayOutputStream();
        for (int i = 0; i < tags.length / 2; i++) {
            num(t, i);
            num(t, i);
        }
        field(f, 2, t.toByteArray());
        num(f, 3 << 3);
        num(f, type);
        ByteArrayOutputStream g = new ByteArrayOutputStream();
        int n = xy.length / 2;
        int px = 0;
        int py = 0;
        for (int i = 0; i < n; i++) {
            if (i == 0) num(g, 1 | 1 << 3);
            if (i == 1) num(g, 2 | (n - 1) << 3);
            int dx = xy[2 * i] - px;
            int dy = xy[2 * i + 1] - py;
            num(g, (dx << 1 ^ dx >> 31) & 0xffffffffL);
            num(g, (dy << 1 ^ dy >> 31) & 0xffffffffL);
            px = xy[2 * i];
            py = xy[2 * i + 1];
        }
        if (type == 3) num(g, 7 | 1 << 3);
        field(f, 4, g.toByteArray());
        field(l, 2, f.toByteArray());
        for (int i = 0; i < tags.length; i += 2) field(l, 3, utf(tags[i]));
        for (int i = 1; i < tags.length; i += 2) {
            ByteArrayOutputStream v = new ByteArrayOutputStream();
            field(v, 1, utf(tags[i]));
            field(l, 4, v.toByteArray());
        }
        num(l, 5 << 3);
        num(l, 4096);
        field(tile, 3, l.toByteArray());
        return this;
    }

    byte[] bytes() {
        return tile.toByteArray();
    }
}
