package app.watchnav.core;

import org.json.JSONException;
import org.json.JSONObject;

/** A destination. */
public final class Place {
    public final String name;
    public final String area;
    public final double lat;
    public final double lon;

    public Place(String name, String area, double lat, double lon) {
        this.name = name;
        this.area = area == null ? "" : area;
        this.lat = lat;
        this.lon = lon;
    }

    public boolean sameSpot(double lat2, double lon2) {
        return metres(lat, lon, lat2, lon2) < 15;
    }

    public JSONObject json() throws JSONException {
        return new JSONObject().put("name", name).put("area", area).put("lat", lat).put("lon", lon);
    }

    public static Place from(JSONObject o) throws JSONException {
        return new Place(o.getString("name"), o.optString("area"), o.getDouble("lat"), o.getDouble("lon"));
    }

    public static double metres(double lat1, double lon1, double lat2, double lon2) {
        double a = Math.toRadians(lat1);
        double b = Math.toRadians(lat2);
        double h = Math.pow(Math.sin((b - a) / 2), 2) + Math.cos(a) * Math.cos(b) * Math.pow(Math.sin(Math.toRadians(lon2 - lon1) / 2), 2);
        return 2 * 6371000 * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    public static boolean valid(double lat, double lon) {
        return Math.abs(lat) <= 85 && Math.abs(lon) <= 180 && (lat != 0 || lon != 0);
    }
}
