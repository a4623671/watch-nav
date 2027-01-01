package app.watchnav.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import app.watchnav.R;
import java.io.IOException;

/** Keeps answering the watch while the phone is in a pocket. Stops by itself after half an hour without the watch. */
public final class NavService extends Service {
    private static final String CHANNEL = "watch";
    private static final String STOP = "app.watchnav.STOP";
    private static final long IDLE_MS = 30 * 60 * 1000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private long startedAt;

    private final Runnable check = new Runnable() {
        @Override
        public void run() {
            NavApp app = (NavApp) getApplication();
            long quiet = System.currentTimeMillis() - Math.max(startedAt, app.api.lastAsked());
            if (quiet > IDLE_MS && !app.onScreen) stopSelf();
            else main.postDelayed(this, 60000);
        }
    };

    static void start(Context context) {
        context.startForegroundService(new Intent(context, NavService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startedAt = System.currentTimeMillis();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        else startForeground(1, notification());
        try {
            ((NavApp) getApplication()).serve();
        } catch (IOException e) {
            stopSelf(); // another app took our door number
        }
        main.removeCallbacks(check);
        main.postDelayed(check, 60000);
        return START_NOT_STICKY;
    }

    private Notification notification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "和手錶連線", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, NavService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle("手錶導航準備好了")
            .setContentText("手錶需要時才會用手機的 GPS")
            .setContentIntent(open)
            .addAction(new Notification.Action.Builder(null, "停止", stop).build())
            .setOngoing(true)
            .build();
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(check);
        ((NavApp) getApplication()).stopServing();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
