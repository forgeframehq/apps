package com.forgeframe.vantazip;

import android.webkit.MimeTypeMap;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Plain file helpers: names, types, safe new names, recursive size and delete. */
final class Files {
    private static final Set<String> ARCHIVES = new HashSet<>(Arrays.asList(
            "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "tbz", "tbz2", "xz", "txz", "lzma", "z",
            "iso", "cab", "arj", "lzh", "cpio", "rpm", "deb", "wim", "jar", "001"));

    private Files() {
    }

    static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.US);
    }

    static boolean isArchive(String name) {
        return ARCHIVES.contains(ext(name));
    }

    /** True for the 2nd, 3rd... piece of a split archive, which is opened through the first piece. */
    static boolean isLaterPart(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.matches(".*\\.\\d{3}$")) return !n.endsWith(".001");
        if (n.matches(".*\\.part\\d+\\.rar$")) return !n.matches(".*\\.part0*1\\.rar$");
        return n.matches(".*\\.r\\d{2}$");
    }

    /** "Photos.tar.gz" becomes "Photos": the name of the folder an archive is extracted into. */
    static String stem(String name) {
        String n = name;
        n = n.replaceAll("(?i)\\.(7z|zip|rar|tar)\\.\\d{3}$", "");
        n = n.replaceAll("(?i)\\.part\\d+\\.rar$", "");
        n = n.replaceAll("(?i)\\.tar\\.[a-z0-9]+$", "");
        if (n.equals(name)) {
            int dot = n.lastIndexOf('.');
            if (dot > 0 && n.length() - dot <= 6) n = n.substring(0, dot);
        }
        n = n.trim();
        return n.isEmpty() ? "Extracted" : n;
    }

    static String mime(String name) {
        String e = ext(name);
        if (e.equals("apk")) return "application/vnd.android.package-archive";
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e);
        return m != null ? m : "application/octet-stream";
    }

    /** The same path if nothing is there yet, otherwise "name (2)", "name (3)"... so nothing is ever overwritten. */
    static File unique(File f) {
        if (!f.exists()) return f;
        String name = f.getName(), tail = "";
        if (!f.isDirectory()) {
            int dot = name.lastIndexOf('.');
            if (dot > 0) {
                tail = name.substring(dot);
                name = name.substring(0, dot);
            }
        }
        for (int i = 2; ; i++) {
            File g = new File(f.getParentFile(), name + " (" + i + ")" + tail);
            if (!g.exists()) return g;
        }
    }

    /** One path segment made safe for Android storage. */
    static String safe(String segment) {
        String s = segment.replaceAll("[\\\\:*?\"<>|\\x00-\\x1f]", "_").trim();
        return s.isEmpty() ? "_" : s;
    }

    static long sizeOf(File f) {
        if (!f.isDirectory()) return f.length();
        long total = 0;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) total += sizeOf(k);
        }
        return total;
    }

    static boolean delete(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) delete(k);
            }
        }
        return f.delete();
    }
}
