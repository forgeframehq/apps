package com.forgeframe.vantaget;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * A short diary of what the downloader did (answers from servers, retries, failures), kept in a small file so
 * it can be copied out of the app when something goes wrong. Addresses are written without their "?..." part,
 * which is where sites put private tokens.
 */
final class Log {
    private static File file;
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private Log() {
    }

    static synchronized void to(File f) {
        file = f;
        if (f.length() > 200_000) {
            // Keep the newest half.
            try {
                String all = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                Files.write(f.toPath(), all.substring(all.length() / 2).getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
            }
        }
    }

    static synchronized void add(String line) {
        if (file == null) return;
        try (FileWriter w = new FileWriter(file, true)) {
            w.write(TIME.format(new Date()) + " " + line + "\n");
        } catch (IOException ignored) {
        }
    }

    static synchronized String read() {
        if (file == null || !file.isFile()) return "";
        try {
            String all = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            return all.length() > 12000 ? all.substring(all.length() - 12000) : all;
        } catch (IOException e) {
            return "";
        }
    }

    /** "https://host/path/file.zip?token=secret" becomes "host/path/file.zip". */
    static String where(String url) {
        if (url == null) return "";
        String u = url.replaceFirst("^[a-zA-Z]+://", "");
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q) + "?…";
        return u.length() > 90 ? u.substring(0, 90) + "…" : u;
    }
}
