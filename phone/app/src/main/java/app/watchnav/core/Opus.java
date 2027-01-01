package app.watchnav.core;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The watch records bare Opus packets: repeat { length, encoder state (both 32 bit, big end first), packet }.
 * Gemini needs a normal file, so they are wrapped in Ogg (RFC 3533, RFC 7845).
 */
public final class Opus {
    private static final int PRE_SKIP = 312;
    private static final int SERIAL = 0x57415443;
    private static final int[] CRC = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int v = i << 24;
            for (int b = 0; b < 8; b++) v = v < 0 ? (v << 1) ^ 0x04c11db7 : v << 1;
            CRC[i] = v;
        }
    }

    private Opus() {}

    /** Samples at 48 kHz in a packet; 0 = not an Opus packet. */
    static int samples(byte[] p) {
        int config = (p[0] & 255) >> 3;
        int code = p[0] & 3;
        int frame = config < 12 ? new int[] {480, 960, 1920, 2880}[config & 3]
            : config < 16 ? new int[] {480, 960}[config & 1] : new int[] {120, 240, 480, 960}[config & 3];
        int count = code == 0 ? 1 : code == 3 ? (p.length > 1 ? p[1] & 63 : 0) : 2;
        return frame * count <= 5760 ? frame * count : 0;
    }

    static List<byte[]> packets(byte[] b) {
        List<byte[]> out = new ArrayList<>();
        ByteBuffer in = ByteBuffer.wrap(b);
        int at = 0;
        while (at + 8 < b.length) {
            int n = in.getInt(at);
            if (n == 0) break;
            if (n < 0 || n > 1500) return new ArrayList<>();
            if (at + 8 + n > b.length) break; // cut off when the recorder stopped
            byte[] p = Arrays.copyOfRange(b, at + 8, at + 8 + n);
            if (samples(p) == 0) return new ArrayList<>();
            out.add(p);
            at += 8 + n;
        }
        return out;
    }

    /** null when the format is not recognised. */
    public static byte[] toOgg(byte[] recording) {
        if (recording.length > 4 && new String(recording, 0, 4, StandardCharsets.ISO_8859_1).equals("OggS")) return recording;
        List<byte[]> packets = packets(recording);
        if (packets.isEmpty()) return null;

        ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        head.put("OpusHead".getBytes(StandardCharsets.US_ASCII)).put((byte) 1).put((byte) 1).putShort((short) PRE_SKIP).putInt(16000);
        ByteBuffer tags = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        tags.put("OpusTags".getBytes(StandardCharsets.US_ASCII)).putInt(8).put("watchnav".getBytes(StandardCharsets.US_ASCII));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        page(out, Collections.singletonList(head.array()), 2, 0, 0);
        page(out, Collections.singletonList(tags.array()), 0, 0, 1);
        long granule = 0;
        int sequence = 2;
        for (int at = 0; at < packets.size(); ) {
            List<byte[]> batch = new ArrayList<>();
            int used = 0;
            while (at < packets.size() && batch.size() < 50) {
                byte[] p = packets.get(at);
                int need = p.length / 255 + 1;
                if (used + need > 255) break;
                used += need;
                granule += samples(p);
                batch.add(p);
                at++;
            }
            page(out, batch, at >= packets.size() ? 4 : 0, granule, sequence++);
        }
        return out.toByteArray();
    }

    private static void page(ByteArrayOutputStream out, List<byte[]> packets, int flags, long granule, int sequence) {
        ByteArrayOutputStream lacing = new ByteArrayOutputStream();
        int size = 0;
        for (byte[] p : packets) {
            for (int left = p.length; ; left -= 255) {
                lacing.write(Math.min(left, 255));
                if (left < 255) break;
            }
            size += p.length;
        }
        ByteBuffer b = ByteBuffer.allocate(27 + lacing.size() + size).order(ByteOrder.LITTLE_ENDIAN);
        b.put("OggS".getBytes(StandardCharsets.US_ASCII)).put((byte) 0).put((byte) flags).putLong(granule).putInt(SERIAL).putInt(sequence).putInt(0);
        b.put((byte) lacing.size()).put(lacing.toByteArray());
        for (byte[] p : packets) b.put(p);
        int crc = 0;
        for (byte x : b.array()) crc = (crc << 8) ^ CRC[(crc >>> 24) ^ (x & 255)];
        b.putInt(22, crc);
        byte[] all = b.array();
        out.write(all, 0, all.length);
    }
}
