package app.watchnav.core;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What another app shared with us: usually Google Maps' "name, address, short link".
 * place = exact spot; otherwise words = what to search for.
 */
public final class SharedPlace {
    private static final Pattern LINK = Pattern.compile("https?://[^\\s\"'<>]+");
    private static final Pattern PIN = Pattern.compile("!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)");
    private static final Pattern QUERY = Pattern.compile("[?&](?:q|query|ll|destination|daddr)=(?:loc:)?(-?\\d+\\.\\d+)(?:,|%2C)\\+?(-?\\d+\\.\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIEW = Pattern.compile("/@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)");
    private static final Pattern PLAIN = Pattern.compile("^\\s*(-?\\d{1,2}\\.\\d{3,})\\s*[,，]\\s*(-?\\d{1,3}\\.\\d{3,})\\s*$");
    private static final Pattern NAME = Pattern.compile("/maps/(?:place|search)/([^/?@]+)");
    private static final Pattern TEXT_QUERY = Pattern.compile("[?&](?:q|query)=([^&]+)");

    public final Place place;
    public final String words;

    private SharedPlace(Place place, String words) {
        this.place = place;
        this.words = words;
    }

    /** Google's own links only: anything else is not opened. */
    static boolean mapsHost(String url) {
        Matcher m = Pattern.compile("^https?://([^/?#:@]+)(?:[/?#]|$)").matcher(url);
        if (!m.find()) return false;
        String host = m.group(1).toLowerCase(java.util.Locale.ROOT);
        return host.equals("maps.app.goo.gl") || host.equals("goo.gl") || host.equals("g.co")
            || host.matches("(www\\.|maps\\.|consent\\.)?google\\.(com|co\\.[a-z]{2}|com\\.[a-z]{2}|[a-z]{2})");
    }

    public static SharedPlace read(String shared, Web web) throws IOException {
        String text = shared == null ? "" : shared.trim();
        Matcher m = PLAIN.matcher(text);
        if (m.find()) return spot(null, m.group(1), m.group(2), text);

        String link = null;
        m = LINK.matcher(text);
        if (m.find()) link = m.group().replaceAll("[.,;:!?)]+$", "");
        // the lines before the link are the name, then the address
        String before = link == null ? text : text.substring(0, text.indexOf(link));
        String[] lines = before.trim().split("\\s*\\n\\s*");
        String title = lines[0].trim();

        String full = link;
        if (link != null && mapsHost(link)) {
            for (int hop = 0; hop < 6 && !PIN.matcher(full).find(); hop++) {
                Web.Reply r = web.ask(full.replaceFirst("^http:", "https:"), null, null);
                if (r.status < 300 || r.status > 399 || r.location == null) break;
                String next = r.location.startsWith("http") ? r.location : new java.net.URL(new java.net.URL(full), r.location).toString();
                Matcher c = Pattern.compile("[?&]continue=([^&]+)").matcher(next);
                if (next.contains("://consent.google.") && c.find()) next = decode(c.group(1));
                if (!mapsHost(next)) break;
                full = next;
            }
            if (title.isEmpty()) {
                Matcher n = NAME.matcher(full);
                if (n.find()) title = decode(n.group(1));
            }
            Matcher typed = PLAIN.matcher(title);
            if (typed.find()) return spot(null, typed.group(1), typed.group(2), title);
            Matcher pin = PIN.matcher(full);
            String[] last = null;
            while (pin.find()) last = new String[] {pin.group(1), pin.group(2)};
            if (last != null) return spot(title, last[0], last[1], title);
            Matcher q = QUERY.matcher(full);
            if (q.find()) return spot(title, q.group(1), q.group(2), title);
            // "@lat,lon" is only the middle of the picture, so it does not count as the spot
            if (title.isEmpty()) {
                Matcher t = TEXT_QUERY.matcher(full);
                if (t.find()) title = decode(t.group(1));
            }
            if (title.isEmpty()) {
                Matcher v = VIEW.matcher(full);
                if (v.find()) return spot(null, v.group(1), v.group(2), "");
            }
        }
        return new SharedPlace(null, title);
    }

    private static SharedPlace spot(String name, String lat, String lon, String words) {
        double a = Double.parseDouble(lat);
        double b = Double.parseDouble(lon);
        if (!Place.valid(a, b)) return new SharedPlace(null, words);
        String label = name == null || name.isEmpty() ? "地圖上的點" : name;
        return new SharedPlace(new Place(label, "", a, b), label);
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8").trim();
        } catch (Exception e) {
            return s;
        }
    }
}
