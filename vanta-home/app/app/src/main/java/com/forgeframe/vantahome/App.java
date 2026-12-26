package com.forgeframe.vantahome;

import android.app.Application;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;

/** Writes any crash to a file, so the options can offer to copy it. */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        final File out = crashFile();
        final Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            try (PrintWriter w = new PrintWriter(new FileWriter(out))) {
                w.println("Android " + android.os.Build.VERSION.RELEASE + ", " + android.os.Build.MODEL);
                e.printStackTrace(w);
            } catch (Throwable ignored) {
            }
            if (before != null) before.uncaughtException(thread, e);
        });
    }

    File crashFile() {
        return new File(getFilesDir(), "crash.txt");
    }
}
