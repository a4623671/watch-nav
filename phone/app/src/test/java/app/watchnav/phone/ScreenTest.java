package app.watchnav.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import app.watchnav.R;
import app.watchnav.core.LocalServer;
import app.watchnav.core.Place;
import java.io.File;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Opens the real screen in a simulated phone. Places are public landmarks. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = "zh-rTW-w400dp-h860dp-xhdpi")
public class ScreenTest {
    private NavApp app;

    @Before
    public void allow() {
        app = (NavApp) RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    private static String words(View v) {
        if (v.getVisibility() != View.VISIBLE) return "";
        if (v instanceof TextView) return ((TextView) v).getText() + "\n";
        StringBuilder b = new StringBuilder();
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) b.append(words(((ViewGroup) v).getChildAt(i)));
        return b.toString();
    }

    private static void picture(View root, String name) throws Exception {
        ViewGroup scroll = (ViewGroup) ((ViewGroup) root.findViewById(android.R.id.content)).getChildAt(0);
        View page = scroll.getChildAt(0);
        Bitmap b = Bitmap.createBitmap(page.getWidth(), page.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(root.getContext().getColor(R.color.background));
        page.draw(c);
        File dir = new File("build/screens");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private static void settle() throws Exception {
        for (int i = 0; i < 10; i++) {
            Thread.sleep(30);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    public void sharedSpotGoesToTheWatch() throws Exception {
        app.book.keep(new Place("札幌駅", "札幌市 北区", 43.0686, 141.3508), "札幌駅");
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "43.06255, 141.35364");
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class, share).setup();
        settle();
        View root = c.get().getWindow().getDecorView();
        String says = words(root);
        assertTrue(says, says.contains("已送到手錶"));
        assertTrue(says, says.contains("常用地點"));
        assertTrue(says, says.contains("等手錶打開"));
        assertEquals(43.06255, app.book.fresh().lat, 1e-9);
        assertEquals("the service was started", NavService.class.getName(), Shadows.shadowOf(app).getNextStartedService().getComponent().getClassName());
        picture(root, "light");
        c.pause().stop().destroy();
    }

    @Test
    @Config(qualifiers = "+night")
    public void nightColours() throws Exception {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        settle();
        picture(c.get().getWindow().getDecorView(), "night");
        c.destroy();
    }

    private static int status(String token) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + LocalServer.PORT + "/places").openConnection();
        c.setRequestProperty("X-Watch", token);
        return c.getResponseCode();
    }

    @Test
    public void serviceAnswersOnlyThePairedWatch() throws Exception {
        ServiceController<NavService> s = Robolectric.buildService(NavService.class, new Intent()).create().startCommand(0, 1);
        String first = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        String second = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
        assertEquals("the first watch is taken", 200, status(first));
        assertTrue(app.watchNear());
        assertEquals("another one is not", 403, status(second));
        app.onScreen = true;
        assertEquals("unless our app is open", 200, status(second));
        app.onScreen = false;
        assertEquals(403, status(first));
        s.destroy();
    }
}
