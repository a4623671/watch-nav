package app.watchnav.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Answers by the start of the address. */
final class FakeWeb implements Web {
    final List<String> asked = new ArrayList<>();
    final List<String> sent = new ArrayList<>();
    final List<Map<String, String>> headers = new ArrayList<>();
    private final Map<String, Reply> replies = new LinkedHashMap<>();

    FakeWeb on(String start, int status, byte[] body, String location) {
        replies.put(start, new Reply(status, body, location));
        return this;
    }

    FakeWeb on(String start, String text) {
        return on(start, 200, text.getBytes(StandardCharsets.UTF_8), null);
    }

    FakeWeb moved(String start, String to) {
        return on(start, 302, new byte[0], to);
    }

    @Override
    public synchronized Reply ask(String url, Map<String, String> h, byte[] body) throws IOException {
        asked.add(url);
        headers.add(h);
        sent.add(body == null ? null : new String(body, StandardCharsets.UTF_8));
        String best = null;
        for (String s : replies.keySet()) if (url.startsWith(s) && (best == null || s.length() > best.length())) best = s;
        if (best == null) throw new IOException("no network for " + url);
        return replies.get(best);
    }
}
