package app.watchnav.core;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The places the watch shows: the one just sent, the saved ones, the last few used. */
public final class Book {
    /** Where the book is kept (Android preferences, or memory in tests). */
    public interface Shelf {
        String load();

        void save(String text);
    }

    private static final int RECENT = 4;
    private final Shelf shelf;
    private Place fresh;
    private final List<Place> saved = new ArrayList<>();
    private final List<Place> recent = new ArrayList<>();
    private int rev = (int) (System.currentTimeMillis() / 1000 % 1000000);

    public Book(Shelf shelf) {
        this.shelf = shelf;
        try {
            String text = shelf.load();
            JSONObject o = text == null ? new JSONObject() : new JSONObject(text);
            if (o.has("fresh")) fresh = Place.from(o.getJSONObject("fresh"));
            read(o.optJSONArray("saved"), saved);
            read(o.optJSONArray("recent"), recent);
        } catch (JSONException e) {
            // start with an empty book
        }
    }

    private static void read(JSONArray a, List<Place> into) throws JSONException {
        for (int i = 0; a != null && i < a.length(); i++) into.add(Place.from(a.getJSONObject(i)));
    }

    private static JSONArray write(List<Place> from) throws JSONException {
        JSONArray a = new JSONArray();
        for (Place p : from) a.put(p.json());
        return a;
    }

    private void changed() {
        rev++;
        try {
            JSONObject o = new JSONObject().put("saved", write(saved)).put("recent", write(recent));
            if (fresh != null) o.put("fresh", fresh.json());
            shelf.save(o.toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public synchronized int rev() {
        return rev;
    }

    public synchronized Place fresh() {
        return fresh;
    }

    public synchronized List<Place> saved() {
        return new ArrayList<>(saved);
    }

    public synchronized List<Place> recent() {
        return new ArrayList<>(recent);
    }

    public synchronized void send(Place p) {
        fresh = p;
        changed();
    }

    public synchronized boolean isSaved(Place p) {
        for (Place s : saved) if (s.sameSpot(p.lat, p.lon)) return true;
        return false;
    }

    public synchronized void keep(Place p, String name) {
        saved.removeIf(s -> s.sameSpot(p.lat, p.lon));
        saved.add(new Place(name.trim().isEmpty() ? p.name : name.trim(), p.area, p.lat, p.lon));
        recent.removeIf(s -> s.sameSpot(p.lat, p.lon));
        changed();
    }

    public synchronized void forget(Place p) {
        saved.removeIf(s -> s.sameSpot(p.lat, p.lon));
        recent.removeIf(s -> s.sameSpot(p.lat, p.lon));
        if (fresh != null && fresh.sameSpot(p.lat, p.lon)) fresh = null;
        changed();
    }

    /** The watch started going there. */
    public synchronized void used(Place p) {
        if (fresh != null && fresh.sameSpot(p.lat, p.lon)) fresh = null;
        recent.removeIf(s -> s.sameSpot(p.lat, p.lon));
        if (!isSaved(p)) recent.add(0, p);
        while (recent.size() > RECENT) recent.remove(recent.size() - 1);
        changed();
    }

    /** For the watch. */
    public synchronized JSONArray list() throws JSONException {
        JSONArray a = new JSONArray();
        if (fresh != null) a.put(row(fresh, "剛從手機送來").put("fresh", true));
        for (Place p : saved) if (fresh == null || !fresh.sameSpot(p.lat, p.lon)) a.put(row(p, "常用地點"));
        for (Place p : recent) if (fresh == null || !fresh.sameSpot(p.lat, p.lon)) a.put(row(p, "最近去過"));
        return a;
    }

    private static JSONObject row(Place p, String note) throws JSONException {
        return new JSONObject().put("name", p.name).put("note", note).put("lat", p.lat).put("lon", p.lon);
    }
}
