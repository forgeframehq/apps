package com.forgeframe.vantaget;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.os.Environment;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.util.Locale;

/** Holds the one download manager for the whole app, so the screen, the browser and the service share it. */
public final class App extends Application {
    static Manager manager;
    static SharedPreferences prefs;
    private static App self;

    @Override
    public void onCreate() {
        super.onCreate();
        self = this;
        prefs = getSharedPreferences("get", MODE_PRIVATE);
        Log.to(new File(getFilesDir(), "log.txt"));
        catchCrashes();
        manager = new Manager(new File(getFilesDir(), "tasks"));
        manager.maxActive = prefs.getInt("atOnce", 2);
        manager.gate = new Manager.Gate() {
            @Override
            public boolean allowed() {
                return networkOk();
            }
        };
    }

    static File crashFile() {
        return new File(self.getFilesDir(), "crash.txt");
    }

    /** What phone and which version this is: the first thing needed to make sense of a report. */
    static String about() {
        String version = "?", webview = "?";
        try {
            version = self.getPackageManager().getPackageInfo(self.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        try {
            android.content.pm.PackageInfo w = android.webkit.WebView.getCurrentWebViewPackage();
            if (w != null) webview = w.packageName + " " + w.versionName;
        } catch (Throwable ignored) {
        }
        return "Vanta Get " + version + " · Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ") · "
                + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + " · WebView " + webview;
    }

    /** When the app crashes, write down exactly where, so the next launch can show it and it can be sent on. */
    private void catchCrashes() {
        final Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable e) {
                try {
                    java.io.StringWriter sw = new java.io.StringWriter();
                    e.printStackTrace(new java.io.PrintWriter(sw));
                    String trace = sw.toString();
                    if (trace.length() > 6000) trace = trace.substring(0, 6000) + "\n…";
                    try (java.io.FileWriter w = new java.io.FileWriter(crashFile())) {
                        w.write(about() + "\nThread: " + thread.getName() + "\n\n" + trace);
                    }
                    Log.add("CRASH " + e);
                } catch (Throwable ignored) {
                }
                if (before != null) before.uncaughtException(thread, e);
            }
        });
    }

    /** False while "Wi-Fi only" is on and the phone is on mobile data (or has no connection at all). */
    static boolean networkOk() {
        if (!prefs.getBoolean("wifiOnly", false)) return true;
        ConnectivityManager cm = (ConnectivityManager) self.getSystemService(Context.CONNECTIVITY_SERVICE);
        return cm != null && cm.getActiveNetwork() != null && !cm.isActiveNetworkMetered();
    }

    static int connections() {
        return prefs.getInt("connections", 4);
    }

    static File folder() {
        File d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        d.mkdirs();
        return d;
    }

    static Task add(String url, String cookie, String referer, String userAgent) {
        Task t = manager.add(url, "", folder().getPath(), connections(), cookie, referer, userAgent);
        DownloadService.ensure(self);
        return t;
    }

    static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.US);
    }

    static String mime(String name) {
        String e = ext(name);
        if (e.equals("apk")) return "application/vnd.android.package-archive";
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e);
        return m != null ? m : "application/octet-stream";
    }

    static String speed(long bytesPerSecond) {
        return Manager.size(bytesPerSecond) + "/s";
    }

    static String eta(long seconds) {
        if (seconds < 60) return Math.max(1, seconds) + " sec left";
        if (seconds < 3600) return (seconds / 60) + " min left";
        return (seconds / 3600) + " h " + ((seconds % 3600) / 60) + " min left";
    }

    /** One line describing where a download stands, shared by the list and the notification. */
    static String status(Task t) {
        long done = t.done();
        int pct = t.total > 0 ? (int) (done * 100 / t.total) : -1;
        switch (t.state) {
            case Task.RUNNING:
                if (!t.note.isEmpty()) return t.note + (pct >= 0 ? " · " + pct + "%" : "");
                if (t.total <= 0) return Manager.size(done) + " · " + speed(t.speed);
                return pct + "% · " + Manager.size(done) + " of " + Manager.size(t.total) + " · " + speed(t.speed)
                        + (t.speed > 0 ? " · " + eta((t.total - done) / t.speed) : "");
            case Task.QUEUED:
                return (networkOk() ? "Waiting its turn" : "Waiting for Wi-Fi") + (pct > 0 ? " · " + pct + "%" : "");
            case Task.PAUSED:
                return "Paused" + (pct >= 0 ? " · " + pct + "% of " + Manager.size(t.total) : "");
            case Task.FAILED:
                return t.error;
            default:
                return Manager.size(t.total) + (t.note.isEmpty() ? "" : " · " + t.note);
        }
    }
}
