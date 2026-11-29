package com.forgeframe.vantafiles;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Installs an APK through Android's own installer session, the same way "adb install" does. Updates keep the
 * app's data, and when something fails Android tells us why, which the usual "App not installed" hides.
 */
final class Installer {
    private Installer() {
    }

    static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT < 26 || c.getPackageManager().canRequestPackageInstalls();
    }

    /** Runs on a background thread. Throws with a readable message if the APK could not be handed over. */
    static void install(Context c, File apk) throws IOException {
        PackageManager pm = c.getPackageManager();
        PackageInstaller installer = pm.getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setSize(apk.length());
        int id = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(id);
        try {
            try (InputStream in = new FileInputStream(apk); OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buf = new byte[256 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                session.fsync(out);
            }
            Intent result = new Intent(c, InstallResultReceiver.class).setAction(InstallResultReceiver.ACTION);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(c, id, result, flags);
            session.commit(pending.getIntentSender());
        } catch (IOException | RuntimeException e) {
            session.abandon();
            throw e instanceof IOException ? (IOException) e : new IOException(e.getMessage(), e);
        } finally {
            session.close();
        }
    }

    /** Turns Android's status number into words. */
    static String reason(int status, String message) {
        String base;
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED: base = "The install was cancelled."; break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED: base = "The TV blocked this install."; break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT: base = "An app with the same name is installed but signed with a different key. Uninstall it first, or install a build signed with the same key."; break;
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: base = "This app does not work on this TV (wrong processor type or Android version)."; break;
            case PackageInstaller.STATUS_FAILURE_INVALID: base = "The APK file is damaged or incomplete. Download it again."; break;
            case PackageInstaller.STATUS_FAILURE_STORAGE: base = "Not enough free space on the TV."; break;
            default: base = "The install failed."; break;
        }
        return message == null || message.isEmpty() ? base : base + "\n\nAndroid says: " + message;
    }
}
