package com.forgeframe.vantaget;

import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Environment;
import android.webkit.MimeTypeMap;

import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Holds what the whole app shares: the one download manager, the one browser engine, the settings, and the
 * record of what went wrong last time.
 */
public final class App extends Application {
    static Manager manager;
    static SharedPreferences prefs;
    private static App self;
    private static GeckoRuntime runtime;

    @Override
    public void onCreate() {
        super.onCreate();
        self = this;
        // The browser engine runs its pages in processes of their own, and Android starts this class in each of
        // them (and in the crash recorder's). Only the app's own process keeps the downloads and the log.
        if (!mainProcess()) return;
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

    private boolean mainProcess() {
        String name = null;
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                name = Application.getProcessName();
            } else {
                byte[] raw = Files.readAllBytes(new File("/proc/self/cmdline").toPath());
                int end = 0;
                while (end < raw.length && raw[end] != 0) end++;
                name = new String(raw, 0, end, StandardCharsets.UTF_8);
            }
        } catch (Throwable ignored) {
        }
        return name == null || name.isEmpty() || name.equals(getPackageName());
    }

    /** True for the build the on-device test drives, never for the one that is installed from the download link. */
    static boolean debuggable() {
        return (self.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    // ================================================================== the browser engine

    /**
     * Firefox's engine (GeckoView). There is one for the whole app, started the first time the browser is
     * shown, and it lives until the app's process ends.
     */
    static synchronized GeckoRuntime runtime() {
        if (runtime != null) return runtime;
        GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                .crashHandler(EngineCrashes.class)
                .consoleOutput(false)
                .javaScriptEnabled(true)
                .aboutConfigEnabled(true)
                // The same protection Firefox gives by default: other sites' cookies are kept apart, known
                // cryptominers and fingerprinters are blocked. Blocking trackers' content outright is a switch
                // in the browser's menu, because some download sites refuse to work with it on.
                .contentBlocking(new ContentBlocking.Settings.Builder()
                        .antiTracking(ContentBlocking.AntiTracking.DEFAULT | ContentBlocking.AntiTracking.STP)
                        .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                        .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.DEFAULT)
                        .build())
                .build();
        runtime = GeckoRuntime.create(self, settings);
        // The on-device test reads pages through Android's accessibility tree, which the engine otherwise
        // only fills in when a screen reader is on.
        if (debuggable()) runtime.getSettings().setForceEnableAccessibility(true);
        runtime.setDelegate(new GeckoRuntime.Delegate() {
            @Override
            public void onShutdown() {
                // The engine cannot be started twice in one process. With nothing downloading, start afresh.
                Log.add("ENGINE shut down");
                if (manager == null || !manager.busy()) System.exit(0);
            }
        });
        Log.add("ENGINE started: " + engine());
        return runtime;
    }

    static String engine() {
        return "GeckoView " + org.mozilla.geckoview.BuildConfig.MOZ_APP_VERSION + " (" + org.mozilla.geckoview.BuildConfig.MOZ_APP_BUILDID + ")";
    }

    // ================================================================== what went wrong last time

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
            if (w != null) webview = w.versionName;
        } catch (Throwable ignored) {
        }
        return "Vanta Get " + version + " · " + engine() + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · "
                + Build.MANUFACTURER + " " + Build.MODEL + " · system WebView " + webview;
    }

    /** When the app's own code crashes, write down exactly where, so the next launch can show it. */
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
                        w.write("Thread: " + thread.getName() + "\n\n" + trace);
                    }
                    Log.add("CRASH " + e);
                } catch (Throwable ignored) {
                }
                if (before != null) before.uncaughtException(thread, e);
            }
        });
    }

    private static String why(int reason) {
        switch (reason) {
            case 1: return "closed itself";
            case 2: return "killed by a signal";
            case 3: return "killed because the phone was out of memory";
            case 4: return "crashed in the app's own code";
            case 5: return "crashed in native code";
            case 6: return "stopped responding";
            case 7: return "failed to start";
            case 8: return "closed for a permission change";
            case 9: return "killed for using too much";
            case 10: return "closed by the user or the system on request";
            case 11: return "stopped by the user";
            case 12: return "closed because something it depends on died";
            case 13: return "killed by the system (other)";
            case 14: return "frozen and killed";
            case 15: return "closed for a package change";
            case 16: return "closed for an update";
            default: return "ended (reason " + reason + ")";
        }
    }

    private static boolean abnormal(ApplicationExitInfo e) {
        int r = e.getReason();
        if (r == 4 || r == 5 || r == 6 || r == 7) return true;
        // Being cleared away in the background is normal life for an app. In front of the user it is not.
        boolean inFront = e.getImportance() <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
        return inFront && (r == 2 || r == 3 || r == 9 || r == 12);
    }

    /**
     * Android's own record of why this app's processes ended, newest first: the app itself and the engine's
     * page processes. It goes back before this version was installed. Android 11 and later.
     */
    static String exits(int max) {
        if (Build.VERSION.SDK_INT < 30) return "(this Android version keeps no record)\n";
        StringBuilder b = new StringBuilder();
        try {
            ActivityManager am = (ActivityManager) self.getSystemService(Context.ACTIVITY_SERVICE);
            SimpleDateFormat when = new SimpleDateFormat("d MMM HH:mm:ss", Locale.US);
            for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(null, 0, max)) {
                String name = String.valueOf(e.getProcessName()).replace(self.getPackageName(), "app");
                b.append(when.format(new Date(e.getTimestamp()))).append("  ").append(name).append(": ").append(why(e.getReason()));
                if (e.getStatus() != 0) b.append(", status ").append(e.getStatus());
                b.append(", importance ").append(e.getImportance());
                if (e.getRss() > 0) b.append(", memory ").append(e.getRss() / 1024).append(" MB");
                String d = e.getDescription();
                if (d != null && !d.isEmpty()) b.append(" [").append(d).append("]");
                b.append('\n');
            }
        } catch (Throwable t) {
            b.append("(could not be read: ").append(t).append(")\n");
        }
        return b.length() == 0 ? "(nothing recorded)\n" : b.toString();
    }

    /**
     * One sentence about the last time the app itself went away without being asked to, or null if that has
     * not happened since this was last asked.
     */
    static String lastBadExit() {
        long seen = prefs.getLong("exitSeen", 0), newest = seen;
        String found = null;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                ActivityManager am = (ActivityManager) self.getSystemService(Context.ACTIVITY_SERVICE);
                List<ApplicationExitInfo> all = am.getHistoricalProcessExitReasons(null, 0, 16);
                for (ApplicationExitInfo e : all) {
                    if (e.getTimestamp() <= seen) continue;
                    newest = Math.max(newest, e.getTimestamp());
                    if (found == null && self.getPackageName().equals(e.getProcessName()) && abnormal(e)) found = "The app " + why(e.getReason()) + ".";
                }
            } catch (Throwable ignored) {
            }
        }
        if (found == null && crashFile().isFile()) found = "The app " + why(4) + ".";
        prefs.edit().putLong("exitSeen", newest).apply();
        return found;
    }

    /** Everything worth sending when something went wrong, ready to paste. */
    static String report() {
        StringBuilder b = new StringBuilder(about()).append("\n");
        File crash = crashFile();
        if (crash.isFile()) {
            b.append("\n--- where the app's own code crashed ---\n").append(read(crash, 7000)).append("\n");
            crash.delete();
        }
        b.append("\n--- why the app's processes ended (Android's record) ---\n").append(exits(24));
        File engine = new File(self.getFilesDir(), EngineCrashes.FILE);
        if (engine.isFile()) b.append("\n--- crashes the browser engine reported ---\n").append(read(engine, 4000)).append("\n");
        b.append("\n--- downloads ---\n");
        for (Task t : manager.list()) {
            b.append("[").append(t.state).append("] ").append(t.name).append(" · ").append(t.done()).append(" of ").append(t.total)
                    .append(" · resume=").append(t.ranges).append(" · ").append(t.error).append("\n");
        }
        b.append("\n--- recent activity ---\n").append(Log.read());
        return b.toString();
    }

    private static String read(File f, int max) {
        try {
            String all = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            return all.length() > max ? all.substring(all.length() - max) : all;
        } catch (Exception e) {
            return "";
        }
    }

    // ================================================================== downloads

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
