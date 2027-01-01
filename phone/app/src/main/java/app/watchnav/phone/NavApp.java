package app.watchnav.phone;

import android.app.Application;
import android.content.SharedPreferences;
import app.watchnav.core.Book;
import app.watchnav.core.LocalServer;
import app.watchnav.core.MapStore;
import app.watchnav.core.PhoneApi;
import app.watchnav.core.Ride;
import app.watchnav.core.Routes;
import app.watchnav.core.Search;
import app.watchnav.core.Voice;
import app.watchnav.core.Web;
import java.io.File;
import java.io.IOException;

/** Holds the parts that the screen and the background service share. */
public final class NavApp extends Application {
    private SharedPreferences prefs;
    private LocalServer server;
    volatile boolean onScreen;
    Book book;
    Search search;
    Voice voice;
    PhoneGps gps;
    PhoneApi api;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("watchnav", MODE_PRIVATE);
        book = new Book(new Book.Shelf() {
            @Override
            public String load() {
                return prefs.getString("places", null);
            }

            @Override
            public void save(String text) {
                prefs.edit().putString("places", text).apply();
            }
        });
        search = new Search(Web.REAL);
        voice = new Voice(Web.REAL, search);
        gps = new PhoneGps(this);
        api = new PhoneApi(book, new Routes(Web.REAL), new Ride(Web.REAL), new MapStore(Web.REAL, new File(getCacheDir(), "map")), voice, gps, this::key, this::allow);
    }

    String key() {
        return prefs.getString("key", "");
    }

    void setKey(String key) {
        prefs.edit().putString("key", key).apply();
    }

    private synchronized boolean allow(String token) {
        String known = prefs.getString("watch", "");
        if (token.equals(known)) return true;
        if (!known.isEmpty() && !onScreen) return false;
        prefs.edit().putString("watch", token).apply();
        return true;
    }

    /** true while the watch has been in touch lately. */
    boolean watchNear() {
        return System.currentTimeMillis() - api.lastAsked() < 30000;
    }

    synchronized void serve() throws IOException {
        if (server != null) return;
        LocalServer s = new LocalServer(api);
        s.start(LocalServer.PORT);
        server = s;
    }

    synchronized void stopServing() {
        if (server != null) server.stop();
        server = null;
    }
}
