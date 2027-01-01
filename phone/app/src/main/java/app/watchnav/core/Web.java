package app.watchnav.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Requests to the internet. Tests pass in a pretend one. */
public interface Web {
    final class Reply {
        public final int status;
        public final byte[] body;
        public final String location;

        public Reply(int status, byte[] body, String location) {
            this.status = status;
            this.body = body;
            this.location = location;
        }

        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    /** body null = GET. Redirects are returned, not followed. */
    Reply ask(String url, Map<String, String> headers, byte[] body) throws IOException;

    /** The services we use ask every app to say who it is. */
    String AGENT = "WatchNav/1.0 (personal Amazfit navigation app)";

    Web REAL = (url, headers, body) -> {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", AGENT);
            c.setRequestProperty("Accept-Encoding", "gzip");
            if (headers != null) for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
            if (body != null) {
                c.setDoOutput(true);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body);
                }
            }
            int status = c.getResponseCode();
            InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            return new Reply(status, unzip(in == null ? new byte[0] : readAll(in)), c.getHeaderField("Location"));
        } finally {
            c.disconnect();
        }
    };

    static byte[] unzip(byte[] b) throws IOException {
        if (b.length < 2 || (b[0] & 255) != 0x1f || (b[1] & 255) != 0x8b) return b;
        return readAll(new GZIPInputStream(new java.io.ByteArrayInputStream(b)));
    }

    static byte[] readAll(InputStream in) throws IOException {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = s.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
