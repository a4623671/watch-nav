package app.watchnav.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import app.watchnav.R;
import app.watchnav.core.Place;
import app.watchnav.core.SharedPlace;
import app.watchnav.core.Voice;
import app.watchnav.core.Web;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One screen: is the watch there, where to go, saved places, and the voice key. */
public final class MainActivity extends Activity {
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private NavApp app;
    private TextView status;
    private TextView permission;
    private LinearLayout found;
    private LinearLayout lists;
    private EditText words;
    private EditText key;
    private TextView keyStatus;
    private int searchNumber;

    private final Runnable watchStatus = new Runnable() {
        @Override
        public void run() {
            showStatus();
            main.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (NavApp) getApplication();
        setContentView(build());
        if (state == null) readShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readShare(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        app.onScreen = true;
        begin();
        showLists();
        main.post(watchStatus);
    }

    @Override
    protected void onStop() {
        super.onStop();
        app.onScreen = false;
        main.removeCallbacks(watchStatus);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        work.shutdown();
    }

    // ---- permission and service ----------------------------------------------

    private boolean askedBefore;

    private void begin() {
        if (app.gps.allowed()) NavService.start(this);
        else if (!askedBefore) askPermission();
        showStatus();
    }

    private void askPermission() {
        askedBefore = true;
        List<String> all = new ArrayList<>();
        all.add(Manifest.permission.ACCESS_FINE_LOCATION);
        all.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) all.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(all.toArray(new String[0]), 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (app.gps.allowed()) NavService.start(this);
        showStatus();
    }

    private void fixPermission() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) askPermission();
        else startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }

    private void showStatus() {
        boolean allowed = app.gps.allowed();
        permission.setVisibility(allowed ? View.GONE : View.VISIBLE);
        boolean near = app.watchNear();
        status.setText(near ? "● 手錶已連線" : "○ 等手錶打開「手錶導航」");
        status.setTextColor(getColor(near ? R.color.good : R.color.dim));
    }

    // ---- finding a place ------------------------------------------------------

    private void readShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null || text.trim().isEmpty()) return;
        int mine = ++searchNumber;
        message("正在讀分享的地點…");
        work.execute(() -> {
            SharedPlace shared = null;
            try {
                shared = SharedPlace.read(text, Web.REAL);
            } catch (Exception e) {
                // shown below
            }
            SharedPlace s = shared;
            main.post(() -> {
                if (mine != searchNumber) return;
                if (s != null && s.place != null) {
                    send(s.place);
                } else if (s != null && !s.words.isEmpty()) {
                    words.setText(s.words);
                    search();
                } else {
                    message("讀不到這個地點。請確認手機有網路，或在上面打名稱搜尋。");
                }
            });
        });
    }

    private void search() {
        String q = words.getText().toString().trim();
        if (q.isEmpty()) return;
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(words.getWindowToken(), 0);
        int mine = ++searchNumber;
        message("搜尋中…");
        double[] at = app.gps.lastKnown();
        work.execute(() -> {
            List<Place> list = null;
            try {
                SharedPlace typed = SharedPlace.read(q, Web.REAL); // "lat, lon" or a pasted map link
                if (typed.place != null) {
                    list = new ArrayList<>();
                    list.add(typed.place);
                } else {
                    list = app.search.find(q, at);
                }
            } catch (Exception e) {
                // shown below
            }
            List<Place> l = list;
            main.post(() -> {
                if (mine != searchNumber) return;
                if (l == null) message("連不到搜尋服務，請檢查網路再試。");
                else if (l.isEmpty()) message("找不到「" + q + "」。換個寫法試試，例如日本的地點用日文。");
                else {
                    message("選一個送到手錶：");
                    for (Place p : l) found.addView(row(p, at));
                }
            });
        });
    }

    private void message(String text) {
        found.removeAllViews();
        TextView t = text(text, 16, R.color.dim);
        t.setPadding(0, dp(12), 0, dp(4));
        found.addView(t);
    }

    private void send(Place p) {
        searchNumber++;
        app.book.send(p);
        found.removeAllViews();
        LinearLayout box = box();
        box.addView(bold("已送到手錶", 16, R.color.good));
        box.addView(bold(p.name, 20, R.color.text));
        box.addView(text("在手錶上點它就開始導航。", 15, R.color.dim));
        if (!app.book.isSaved(p)) box.addView(button("存成常用地點", false, v -> keep(p)));
        found.addView(box);
        showLists();
    }

    private void keep(Place p) {
        EditText name = new EditText(this);
        name.setText(p.name);
        name.setSelectAllOnFocus(true);
        name.setSingleLine();
        FrameBox frame = new FrameBox(name);
        new AlertDialog.Builder(this).setTitle("常用地點的名稱").setView(frame.view)
            .setPositiveButton("儲存", (d, w) -> {
                app.book.keep(p, name.getText().toString());
                found.removeAllViews();
                showLists();
            })
            .setNegativeButton("取消", null).show();
    }

    private final class FrameBox {
        final LinearLayout view = new LinearLayout(MainActivity.this);

        FrameBox(View inside) {
            view.setPadding(dp(20), dp(8), dp(20), 0);
            view.addView(inside, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void showLists() {
        lists.removeAllViews();
        List<Place> saved = app.book.saved();
        if (!saved.isEmpty()) {
            lists.addView(heading("常用地點"));
            for (Place p : saved) lists.addView(row(p, null));
        }
        List<Place> recent = app.book.recent();
        if (!recent.isEmpty()) {
            lists.addView(heading("最近去過"));
            for (Place p : recent) lists.addView(row(p, null));
        }
    }

    private View row(Place p, double[] at) {
        LinearLayout r = box();
        r.addView(bold(p.name, 18, R.color.text));
        String where = p.area;
        if (at != null) {
            double m = Place.metres(at[0], at[1], p.lat, p.lon);
            where = (m < 1000 ? Math.round(m / 10) * 10 + " 公尺" : String.format(java.util.Locale.ROOT, "%.1f 公里", m / 1000)) + (where.isEmpty() ? "" : " · " + where);
        }
        if (!where.isEmpty()) r.addView(text(where, 15, R.color.dim));
        r.setOnClickListener(v -> send(p));
        r.setContentDescription(p.name + " " + where + "，送到手錶");
        boolean known = app.book.isSaved(p) || at == null;
        if (known) {
            r.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setTitle(p.name)
                    .setItems(new String[] {"改名稱", "刪除"}, (d, which) -> {
                        if (which == 0) keep(p);
                        else {
                            app.book.forget(p);
                            showLists();
                        }
                    }).show();
                return true;
            });
        }
        return r;
    }

    // ---- voice key ------------------------------------------------------------

    private void saveKey() {
        String k = Voice.cleanKey(key.getText().toString());
        app.setKey(k);
        key.setText(k);
        if (k.isEmpty()) {
            keyStatus.setText("金鑰已清除。");
            return;
        }
        keyStatus.setText("測試中…");
        work.execute(() -> {
            String problem = app.voice.test(k);
            String say = problem == null ? "可以用了，在手錶上按「用說的」試試。"
                : problem.equals("BAD_KEY") ? "Google 不接受這把金鑰，請重新複製。"
                : problem.equals("QUOTA") ? "金鑰是對的，但今天的用量滿了。"
                : problem.equals("NET") ? "連不到 Google，金鑰已存，請檢查網路。" : "金鑰已存，但測試沒成功，請再試一次。";
            main.post(() -> keyStatus.setText(say));
        });
    }

    // ---- building the screen ----------------------------------------------------

    private View build() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(16), dp(20), dp(32));

        page.addView(bold("手錶導航", 28, R.color.text));
        status = text("", 16, R.color.dim);
        page.addView(status);
        permission = button("要允許「精確位置」，手錶才能連到手機。按這裡設定", true, v -> fixPermission());
        page.addView(permission);

        page.addView(heading("要去哪裡？"));
        words = new EditText(this);
        words.setHint("地點名稱");
        words.setTextSize(18);
        words.setSingleLine();
        words.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        words.setOnEditorActionListener((v, action, event) -> {
            search();
            return true;
        });
        page.addView(words, wide());
        page.addView(button("搜尋", true, v -> search()));
        page.addView(text("也可以在 Google 地圖選地點，按「分享」，再選「送到手錶」。", 15, R.color.dim));
        found = new LinearLayout(this);
        found.setOrientation(LinearLayout.VERTICAL);
        page.addView(found, wide());
        lists = new LinearLayout(this);
        lists.setOrientation(LinearLayout.VERTICAL);
        page.addView(lists, wide());

        page.addView(heading("語音輸入"));
        page.addView(text("在手錶上說出地點，要用你自己的 Gemini API 金鑰。錄音會送到 Google 辨識，金鑰只存在這支手機。", 15, R.color.dim));
        key = new EditText(this);
        key.setHint("貼上 Gemini 金鑰");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setText(app.key());
        page.addView(key, wide());
        page.addView(button("儲存並測試", false, v -> saveKey()));
        keyStatus = text("", 15, R.color.dim);
        page.addView(keyStatus);
        page.addView(link("到 Google AI Studio 拿金鑰", "https://aistudio.google.com/api-keys"));

        page.addView(heading("地圖資料"));
        page.addView(text("© OpenStreetMap 貢獻者。地圖：OpenFreeMap、OpenMapTiles。路線：FOSSGIS（OSRM、Valhalla）。搜尋：Photon（komoot）。", 14, R.color.dim));
        page.addView(link("回報地圖錯誤", "https://www.openstreetmap.org/fixthemap"));

        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(page);
        return scroll;
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private static LinearLayout.LayoutParams wide() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(getColor(color));
        return t;
    }

    private TextView bold(String s, int size, int color) {
        TextView t = text(s, size, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView heading(String s) {
        TextView t = bold(s, 20, R.color.text);
        t.setPadding(0, dp(28), 0, dp(8));
        if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        return t;
    }

    private RippleDrawable surface(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(getColor(color));
        g.setCornerRadius(dp(14));
        return new RippleDrawable(ColorStateList.valueOf(0x33808080), g, null);
    }

    private LinearLayout box() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setBackground(surface(R.color.card));
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        b.setMinimumHeight(dp(56));
        LinearLayout.LayoutParams p = wide();
        p.topMargin = dp(8);
        b.setLayoutParams(p);
        return b;
    }

    private TextView button(String s, boolean strong, View.OnClickListener act) {
        TextView t = bold(s, 17, strong ? R.color.on_accent : R.color.accent);
        t.setBackground(surface(strong ? R.color.accent : R.color.card));
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setMinHeight(dp(52));
        t.setOnClickListener(act);
        LinearLayout.LayoutParams p = wide();
        p.topMargin = dp(8);
        p.bottomMargin = dp(8);
        t.setLayoutParams(p);
        return t;
    }

    private TextView link(String s, String url) {
        TextView t = text(s, 15, R.color.accent);
        t.setPadding(0, dp(12), 0, dp(12));
        t.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))));
        return t;
    }
}
