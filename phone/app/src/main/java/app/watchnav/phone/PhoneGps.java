package app.watchnav.phone;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import app.watchnav.core.PhoneApi;

/** The phone's position, switched on only while the watch keeps asking for it. */
final class PhoneGps implements PhoneApi.Gps {
    private static final long KEEP_MS = 15000;
    private static final float MAX_ERROR_M = 60;

    private final Context context;
    private final LocationManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile long wantedAt;
    private volatile Location best;
    private boolean running;

    private final LocationListener listener = new LocationListener() {
        @Override
        public void onLocationChanged(Location l) {
            Location old = best;
            boolean rough = l.hasAccuracy() && l.getAccuracy() > MAX_ERROR_M;
            // a rough position is better than none, but must not replace a good recent one
            if (rough && old != null && age(old) < 20000) return;
            best = l;
        }

        // needed before Android 11
        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {
        }

        @Override
        public void onProviderEnabled(String provider) {
        }

        @Override
        public void onProviderDisabled(String provider) {
        }
    };

    private final Runnable stopWhenIdle = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (SystemClock.elapsedRealtime() - wantedAt > KEEP_MS) {
                manager.removeUpdates(listener);
                running = false;
            } else {
                main.postDelayed(this, KEEP_MS);
            }
        }
    };

    PhoneGps(Context context) {
        this.context = context;
        manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
    }

    boolean allowed() {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private static long age(Location l) {
        return (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1000000;
    }

    @Override
    public void want(boolean on) {
        if (!on) return; // stopWhenIdle takes care of it
        wantedAt = SystemClock.elapsedRealtime();
        main.post(this::start);
    }

    private void start() {
        if (running || !allowed()) return;
        try {
            for (String provider : providers()) {
                manager.requestLocationUpdates(provider, 1000, 0, listener, Looper.getMainLooper());
                running = true;
            }
        } catch (SecurityException | IllegalArgumentException e) {
            return; // permission taken away, or no such receiver
        }
        if (running) main.postDelayed(stopWhenIdle, KEEP_MS);
    }

    private String[] providers() {
        if (Build.VERSION.SDK_INT >= 31 && manager.hasProvider(LocationManager.FUSED_PROVIDER)) return new String[] {LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER};
        return new String[] {LocationManager.GPS_PROVIDER};
    }

    @Override
    public double[] last() {
        Location l = best;
        if (l == null) return null;
        return new double[] {l.getLatitude(), l.getLongitude(), l.hasAccuracy() ? l.getAccuracy() : 0, Math.max(0, age(l))};
    }

    /** Roughly where we are, for sorting search results; may be old or null. */
    double[] lastKnown() {
        if (best != null) return last();
        if (!allowed()) return null;
        try {
            for (String p : manager.getProviders(true)) {
                Location l = manager.getLastKnownLocation(p);
                if (l != null) return new double[] {l.getLatitude(), l.getLongitude()};
            }
        } catch (SecurityException e) {
            return null;
        }
        return null;
    }
}
