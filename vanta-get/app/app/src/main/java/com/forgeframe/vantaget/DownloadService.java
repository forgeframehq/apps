package com.forgeframe.vantaget;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps the app alive while anything is downloading or queued, shows the progress notification, and holds the
 * CPU and Wi-Fi awake. It does no downloading itself: that is {@link Manager} and {@link Downloader}.
 */
public final class DownloadService extends Service {
    private static final String PROGRESS = "progress", RESULTS = "results";
    private static final String PAUSE_ALL = "com.forgeframe.vantaget.PAUSE_ALL";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Integer> lastState = new HashMap<>();
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private NotificationManager nm;
    private boolean ticking;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!ticking) return;
            beat();
            ui.postDelayed(this, 1000);
        }
    };

    static void ensure(Context c) {
        try {
            c.startForegroundService(new Intent(c, DownloadService.class));
        } catch (Exception ignored) {
            // Android refuses this from the background; the service is restarted by the system in that case anyway.
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(PROGRESS, "Download progress", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(RESULTS, "Finished and failed downloads", NotificationManager.IMPORTANCE_DEFAULT));
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vantaget:download");
        wake.setReferenceCounted(false);
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "vantaget:download");
            wifi.setReferenceCounted(false);
        }
        for (Task t : App.manager.list()) lastState.put(t.id, t.state);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = progress();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(1, n);
        if (intent != null && PAUSE_ALL.equals(intent.getAction())) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    App.manager.pauseAll();
                }
            }).start();
        }
        try {
            wake.acquire(12 * 60 * 60 * 1000L);
            if (wifi != null) wifi.acquire();
        } catch (Exception ignored) {
        }
        if (!ticking) {
            ticking = true;
            ui.post(tick);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        ticking = false;
        ui.removeCallbacks(tick);
        try {
            if (wake.isHeld()) wake.release();
            if (wifi != null && wifi.isHeld()) wifi.release();
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    /** Once a second: obey "Wi-Fi only", start whatever can start, refresh the notification, announce results. */
    private void beat() {
        final Manager m = App.manager;
        boolean ok = App.networkOk();
        if (!ok && m.count(Task.RUNNING) > 0) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    m.hold();
                }
            }).start();
        } else if (ok) {
            m.pump();
        }
        for (Task t : m.list()) {
            Integer was = lastState.put(t.id, t.state);
            if (was == null || was == t.state) continue;
            if (t.state == Task.DONE) result(t, "Downloaded", t.name + " · " + Manager.size(t.total));
            else if (t.state == Task.FAILED) result(t, "Download stopped: " + t.name, t.error);
        }
        if (!m.busy()) {
            ticking = false;
            stopForeground(true);
            stopSelf();
            return;
        }
        nm.notify(1, progress());
    }

    private PendingIntent openApp() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification progress() {
        List<Task> all = App.manager.list();
        int running = 0, queued = 0;
        long done = 0, total = 0, speed = 0;
        boolean sized = true;
        Task one = null;
        for (Task t : all) {
            if (t.state == Task.RUNNING) {
                running++;
                one = t;
                speed += t.speed;
                done += t.done();
                if (t.total > 0) total += t.total;
                else sized = false;
            } else if (t.state == Task.QUEUED) {
                queued++;
            }
        }
        String title, text;
        int permille = sized && total > 0 ? (int) (done * 1000 / total) : -1;
        if (running == 1) {
            title = one.name.isEmpty() ? "Starting download" : one.name;
            text = App.status(one);
        } else if (running > 1) {
            title = running + " downloads";
            text = (permille >= 0 ? (permille / 10) + "% · " : "") + App.speed(speed) + (queued > 0 ? " · " + queued + " waiting" : "");
        } else {
            title = queued + (queued == 1 ? " download waiting" : " downloads waiting");
            text = App.networkOk() ? "Starting…" : "Waiting for Wi-Fi";
        }
        Intent pause = new Intent(this, DownloadService.class).setAction(PAUSE_ALL);
        PendingIntent pausePi = PendingIntent.getService(this, 1, pause, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, PROGRESS)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(Ui.ACCENT)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), "Pause all", pausePi).build());
        if (running > 0) b.setProgress(1000, Math.max(0, permille), permille < 0);
        return b.build();
    }

    private void result(Task t, String title, String text) {
        Notification n = new Notification.Builder(this, RESULTS)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(Ui.ACCENT)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openApp())
                .build();
        nm.notify(t.id.hashCode(), n);
    }
}
