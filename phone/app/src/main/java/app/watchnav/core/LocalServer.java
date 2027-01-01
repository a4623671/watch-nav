package app.watchnav.core;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A very small web server that only this phone can reach. The Zepp App asks it on
 * behalf of the watch. Web pages are turned away (they always send an Origin or a
 * foreign Host), other apps lack the watch's name tag.
 */
public final class LocalServer {
    public static final int PORT = 18466;
    private static final int MAX_BODY = 64 * 1024;

    private final PhoneApi api;
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private ServerSocket socket;

    public LocalServer(PhoneApi api) {
        this.api = api;
    }

    public synchronized void start(int port) throws IOException {
        if (socket != null) return;
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 32);
        socket = s;
        Thread t = new Thread(() -> {
            while (!s.isClosed()) {
                try {
                    Socket c = s.accept();
                    workers.execute(() -> serve(c));
                } catch (IOException | RuntimeException e) {
                    if (s.isClosed()) return;
                }
            }
        }, "watch-server");
        t.setDaemon(true);
        t.start();
    }

    public synchronized int port() {
        return socket.getLocalPort();
    }

    public synchronized void stop() {
        try {
            if (socket != null) socket.close();
        } catch (IOException e) {
            // closing anyway
        }
        socket = null;
        workers.shutdown();
    }

    private void serve(Socket c) {
        try (Socket s = c) {
            s.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String first = line(in);
            String[] parts = first.split(" ");
            Map<String, String> h = new HashMap<>();
            for (String l; !(l = line(in)).isEmpty() && h.size() < 60; ) {
                int colon = l.indexOf(':');
                if (colon > 0) h.put(l.substring(0, colon).trim().toLowerCase(Locale.ROOT), l.substring(colon + 1).trim());
            }
            if (parts.length < 2 || !parts[1].startsWith("/")) {
                reply(s, 400, "{}");
                return;
            }
            String host = h.getOrDefault("host", "");
            boolean mine = host.equals("127.0.0.1:" + s.getLocalPort()) || host.equals("localhost:" + s.getLocalPort());
            if (!mine || h.containsKey("origin") || h.containsKey("sec-fetch-site")) {
                reply(s, 403, "{}");
                return;
            }
            byte[] body = new byte[0];
            if (h.containsKey("content-length")) {
                int n = Integer.parseInt(h.get("content-length"));
                if (n < 0 || n > MAX_BODY) {
                    reply(s, 413, "{}");
                    return;
                }
                body = new byte[n];
                for (int at = 0; at < n; ) {
                    int got = in.read(body, at, n - at);
                    if (got < 0) throw new IOException("cut off");
                    at += got;
                }
            } else if ("chunked".equalsIgnoreCase(h.get("transfer-encoding"))) {
                body = chunks(in);
            }
            PhoneApi.Answer a = api.answer(parts[1], h.get("x-watch"), new String(body, StandardCharsets.UTF_8));
            reply(s, a.status, a.json);
        } catch (IOException | RuntimeException e) {
            // the other side went away or sent nonsense
        }
    }

    private static byte[] chunks(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            int n = Integer.parseInt(line(in).split(";")[0].trim(), 16);
            if (n < 0 || out.size() + n > MAX_BODY) throw new IOException("too big");
            for (int i = 0; i < n; i++) {
                int b = in.read();
                if (b < 0) throw new IOException("cut off");
                out.write(b);
            }
            line(in);
            if (n == 0) return out.toByteArray();
        }
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int b; (b = in.read()) != '\n'; ) {
            if (b < 0) throw new IOException("cut off");
            if (b != '\r') out.write(b);
            if (out.size() > 8192) throw new IOException("too long");
        }
        return out.toString("UTF-8");
    }

    private static void reply(Socket s, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + (status == 200 ? " OK" : " No") + "\r\nContent-Type: application/json; charset=utf-8\r\nCache-Control: no-store\r\n"
            + "Content-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
        OutputStream out = s.getOutputStream();
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }
}
