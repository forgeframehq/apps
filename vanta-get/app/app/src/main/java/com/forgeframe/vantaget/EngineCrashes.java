package com.forgeframe.vantaget;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import org.json.JSONObject;
import org.mozilla.geckoview.GeckoRuntime;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Writes down what the browser engine says when one of its processes crashes: which process, and the
 * engine's own reason if it gives one. The engine starts this in a process of its own, because the one that
 * crashed may be the app itself. The note is read back into the report that can be copied out of the app.
 * Nothing is sent anywhere, and the crash dump (which is large) is deleted.
 */
public final class EngineCrashes extends Service {
    static final String FILE = "engine-crashes.txt";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // The engine starts this as a foreground service, so Android expects a notification straight away.
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("engine", "Browser problems", NotificationManager.IMPORTANCE_MIN));
            Notification n = new Notification.Builder(this, "engine")
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("Noting why a page stopped")
                    .build();
            startForeground(41, n);
        } catch (Throwable ignored) {
        }
        try {
            if (intent != null && GeckoRuntime.ACTION_CRASHED.equals(intent.getAction())) note(intent);
        } catch (Throwable ignored) {
        }
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        stopSelf();
        return START_NOT_STICKY;
    }

    private void note(Intent i) throws Exception {
        String which = i.getStringExtra(GeckoRuntime.EXTRA_CRASH_PROCESS_VISIBILITY);
        String type = i.getStringExtra(GeckoRuntime.EXTRA_CRASH_PROCESS_TYPE);
        String remote = i.getStringExtra(GeckoRuntime.EXTRA_CRASH_REMOTE_TYPE);
        String dump = i.getStringExtra(GeckoRuntime.EXTRA_MINIDUMP_PATH);
        String extras = i.getStringExtra(GeckoRuntime.EXTRA_EXTRAS_PATH);
        StringBuilder line = new StringBuilder(new SimpleDateFormat("d MMM HH:mm:ss", Locale.US).format(new Date()));
        line.append("  ").append(GeckoRuntime.CRASHED_PROCESS_VISIBILITY_MAIN.equals(which) ? "the app's own process" : "a page process")
                .append(" (").append(which).append(", ").append(type).append(remote == null ? "" : ", " + remote).append(")");
        if (extras != null) {
            File f = new File(extras);
            try {
                JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                for (String key : new String[]{"MozCrashReason", "AbortMessage", "OOMAllocationSize", "ipc_channel_error", "JavaException", "CrashType"}) {
                    String v = o.optString(key, "");
                    if (v.length() > 400) v = v.substring(0, 400) + "…";
                    if (!v.isEmpty()) line.append(" · ").append(key).append(": ").append(v.replace('\n', ' '));
                }
            } catch (Throwable ignored) {
            }
            f.delete();
        }
        if (dump != null) new File(dump).delete();
        File out = new File(getFilesDir(), FILE);
        if (out.length() > 20_000) out.delete();
        try (FileWriter w = new FileWriter(out, true)) {
            w.write(line.append('\n').toString());
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
