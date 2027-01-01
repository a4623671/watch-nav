package app.watchnav.core;

import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Answers the watch's questions. Paths are the same as in watch/shared/app.js. */
public final class PhoneApi {
    /** The phone's own position. */
    public interface Gps {
        /** on = the watch wants positions now; they stop by themselves when it no longer asks. */
        void want(boolean on);

        /** { lat, lon, accuracy in metres, age in ms } or null. */
        double[] last();
    }

    public interface Key {
        String get();
    }

    /** Which watch may ask. A new one is accepted while nobody is paired or our app is on screen. */
    public interface Pairing {
        boolean allow(String token);
    }

    public static final class Answer {
        public final int status;
        public final String json;

        Answer(int status, String json) {
            this.status = status;
            this.json = json;
        }
    }

    private static final Answer BAD = new Answer(400, "{\"err\":\"BAD\"}");

    private final Book book;
    /** The watch asks for an update when this is older than it needs. */
    static final int VERSION = 2;

    private final Routes routes;
    private final Ride ride;
    private final MapStore maps;
    private final Voice voice;
    private final Gps gps;
    private final Key key;
    private final Pairing pairing;
    private volatile long lastAsked;

    public PhoneApi(Book book, Routes routes, Ride ride, MapStore maps, Voice voice, Gps gps, Key key, Pairing pairing) {
        this.book = book;
        this.routes = routes;
        this.ride = ride;
        this.maps = maps;
        this.voice = voice;
        this.gps = gps;
        this.key = key;
        this.pairing = pairing;
    }

    /** When the watch last asked something, or 0. */
    public long lastAsked() {
        return lastAsked;
    }

    public Answer answer(String target, String token, String body) {
        if (token == null || token.length() < 16 || token.length() > 64 || !pairing.allow(token)) return new Answer(403, "{}");
        lastAsked = System.currentTimeMillis();
        int q = target.indexOf('?');
        String path = q < 0 ? target : target.substring(0, q);
        String query = q < 0 ? "" : target.substring(q + 1);
        try {
            JSONObject in = body == null || body.isEmpty() ? new JSONObject() : new JSONObject(body);
            JSONObject out = route(path, query, in);
            return out == null ? new Answer(404, "{}") : new Answer(200, out.toString());
        } catch (IOException e) {
            return new Answer(200, "{\"err\":\"NET\"}");
        } catch (Voice.Problem e) {
            return new Answer(200, "{\"code\":\"" + e.code + "\"}");
        } catch (JSONException e) {
            return BAD;
        } catch (RuntimeException e) {
            return BAD;
        }
    }

    private JSONObject route(String path, String query, JSONObject in) throws IOException, JSONException, Voice.Problem {
        switch (path) {
            case "/sync": {
                boolean want = query.equals("gps=1");
                gps.want(want);
                double[] at = want ? gps.last() : null;
                JSONObject out = new JSONObject().put("v", VERSION).put("rev", book.rev());
                if (at != null) out.put("gps", new JSONObject().put("lat", at[0]).put("lon", at[1]).put("acc", Math.round(at[2])).put("age", Math.round(at[3])));
                return out;
            }
            case "/places":
                return new JSONObject().put("places", book.list());
            case "/route": {
                JSONArray a = in.getJSONArray("from");
                JSONArray b = in.getJSONArray("to");
                boolean riding = in.optString("way").equals("ride");
                JSONObject way;
                try {
                    way = riding ? ride.find(a.getDouble(0), a.getDouble(1), b.getDouble(0), b.getDouble(1), in.optDouble("heading", Double.NaN))
                        : routes.find(a.getDouble(0), a.getDouble(1), b.getDouble(0), b.getDouble(1));
                } catch (Ride.Unsafe e) {
                    return new JSONObject().put("err", "UNSAFE");
                }
                book.used(new Place(in.optString("name", "目的地"), "", b.getDouble(0), b.getDouble(1)));
                if (way == null) return new JSONObject().put("err", "NONE");
                if (!riding) Routes.nameTurns(way, maps);
                return way;
            }
            case "/map":
                return maps.square(query.replaceFirst("^k=", ""));
            case "/voice":
                return new JSONObject().put("ok", voice.part(in.getString("id"), in.getInt("seq"), in.getInt("total"), in.getString("data")));
            case "/voice/find": {
                JSONArray at = in.optJSONArray("at");
                double[] here = at != null ? new double[] {at.getDouble(0), at.getDouble(1)} : gps.last();
                return voice.find(in.getString("id"), key.get(), here);
            }
            default:
                return null;
        }
    }
}
