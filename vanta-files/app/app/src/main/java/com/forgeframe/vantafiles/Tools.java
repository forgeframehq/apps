package com.forgeframe.vantafiles;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** File helpers that do not touch the screen: types, copying, scanning, storage drives, APK details. */
final class Tools {
    static final int OTHER = 0, APK = 1, VIDEO = 2, AUDIO = 3, IMAGE = 4, ARCHIVE = 5, TEXT = 6;

    private static final Set<String> VIDEO_EXT = set("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "ts", "mpg", "mpeg", "3gp", "m2ts", "vob");
    private static final Set<String> AUDIO_EXT = set("mp3", "flac", "aac", "m4a", "ogg", "opus", "wav", "wma", "alac", "ac3");
    private static final Set<String> IMAGE_EXT = set("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif");
    private static final Set<String> ARCHIVE_EXT = set("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz");
    private static final Set<String> TEXT_EXT = set("txt", "log", "json", "xml", "m3u", "m3u8", "srt", "vtt", "ass", "nfo", "ini", "cfg", "conf", "md", "csv", "py", "sh", "properties", "yml", "yaml", "html", "htm");

    /** Folders at the top of internal storage that belong to the system and should never be treated as clutter. */
    static final Set<String> STANDARD_DIRS = set("android", "download", "dcim", "movies", "music", "pictures", "documents", "alarms", "notifications", "podcasts", "ringtones", "audiobooks", "recordings");

    private Tools() {
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.US);
    }

    static int kind(String ext) {
        if (ext.equals("apk")) return APK;
        if (VIDEO_EXT.contains(ext)) return VIDEO;
        if (AUDIO_EXT.contains(ext)) return AUDIO;
        if (IMAGE_EXT.contains(ext)) return IMAGE;
        if (ARCHIVE_EXT.contains(ext)) return ARCHIVE;
        if (TEXT_EXT.contains(ext)) return TEXT;
        return OTHER;
    }

    static int kind(File f) {
        return kind(ext(f.getName()));
    }

    static String mime(File f) {
        String e = ext(f.getName());
        if (e.equals("apk")) return "application/vnd.android.package-archive";
        if (e.equals("mkv")) return "video/x-matroska";
        if (e.equals("ts") || e.equals("m2ts")) return "video/mp2t";
        if (e.equals("m3u8")) return "application/vnd.apple.mpegurl";
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e);
        if (m != null) return m;
        switch (kind(e)) {
            case VIDEO: return "video/*";
            case AUDIO: return "audio/*";
            case IMAGE: return "image/*";
            case TEXT: return "text/plain";
            default: return "*/*";
        }
    }

    /** A name in dir that is not taken yet: "film.mkv", then "film (1).mkv", "film (2).mkv" ... */
    static File unique(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = name, extension = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            extension = name.substring(dot);
        }
        for (int i = 1; ; i++) {
            f = new File(dir, base + " (" + i + ")" + extension);
            if (!f.exists()) return f;
        }
    }

    /** True if child is the same as, or inside, parent. */
    static boolean inside(File child, File parent) {
        try {
            String c = child.getCanonicalPath(), p = parent.getCanonicalPath();
            return c.equals(p) || c.startsWith(p + File.separator);
        } catch (IOException e) {
            return false;
        }
    }

    static List<File> children(File dir, boolean hidden) {
        File[] list = dir.listFiles();
        List<File> out = new ArrayList<>();
        if (list == null) return out;
        for (File f : list) {
            if (hidden || !f.getName().startsWith(".")) out.add(f);
        }
        return out;
    }

    // ---------------------------------------------------------------- copying

    interface Progress {
        /** Return false to cancel. */
        boolean step(long done, long total, String name);
    }

    static final class Cancelled extends IOException {
        Cancelled() {
            super("Cancelled");
        }
    }

    static long size(File f) {
        if (f.isFile()) return f.length();
        long total = 0;
        File[] list = f.listFiles();
        if (list != null) {
            for (File c : list) total += size(c);
        }
        return total;
    }

    static long count(File f) {
        if (f.isFile()) return 1;
        long n = 0;
        File[] list = f.listFiles();
        if (list != null) {
            for (File c : list) n += count(c);
        }
        return n;
    }

    /** Copy (or move) files into dir. Returns how many top-level items were done. */
    static int transfer(List<File> items, File dir, boolean move, Progress progress) throws IOException {
        long total = 0;
        for (File f : items) total += size(f);
        long[] done = {0};
        int n = 0;
        for (File f : items) {
            if (move && inside(dir, f)) throw new IOException("A folder cannot be moved into itself.");
            if (!move && f.isDirectory() && inside(dir, f)) throw new IOException("A folder cannot be copied into itself.");
            File target = unique(dir, f.getName());
            if (move && f.renameTo(target)) {
                done[0] += size(target);
                if (!progress.step(done[0], total, f.getName())) throw new Cancelled();
            } else {
                copy(f, target, done, total, progress);
                if (move && !delete(f)) throw new IOException("Copied, but could not remove the original " + f.getName() + ".");
            }
            n++;
        }
        return n;
    }

    private static void copy(File src, File dst, long[] done, long total, Progress progress) throws IOException {
        if (src.isDirectory()) {
            if (!dst.mkdirs() && !dst.isDirectory()) throw new IOException("Could not create " + dst.getName() + " here.");
            File[] list = src.listFiles();
            if (list != null) {
                for (File c : list) copy(c, new File(dst, c.getName()), done, total, progress);
            }
            return;
        }
        byte[] buf = new byte[256 * 1024];
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            int r;
            long last = 0;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
                done[0] += r;
                if (done[0] - last > 1024 * 1024 || done[0] == total) {
                    last = done[0];
                    if (!progress.step(done[0], total, src.getName())) {
                        out.close();
                        //noinspection ResultOfMethodCallIgnored
                        dst.delete();
                        throw new Cancelled();
                    }
                }
            }
        } catch (IOException e) {
            if (!(e instanceof Cancelled)) {
                //noinspection ResultOfMethodCallIgnored
                dst.delete();
            }
            throw e;
        }
        //noinspection ResultOfMethodCallIgnored
        dst.setLastModified(src.lastModified());
    }

    static boolean delete(File f) {
        if (f.isDirectory()) {
            File[] list = f.listFiles();
            if (list != null) {
                for (File c : list) delete(c);
            }
        }
        return f.delete() || !f.exists();
    }

    // ---------------------------------------------------------------- drives

    static final class Drive {
        final String name;
        final File root;
        final boolean removable;

        Drive(String name, File root, boolean removable) {
            this.name = name;
            this.root = root;
            this.removable = removable;
        }

        long free() {
            try {
                return new StatFs(root.getPath()).getAvailableBytes();
            } catch (RuntimeException e) {
                return -1;
            }
        }

        long total() {
            try {
                return new StatFs(root.getPath()).getTotalBytes();
            } catch (RuntimeException e) {
                return -1;
            }
        }
    }

    static List<Drive> drives(Context c) {
        List<Drive> out = new ArrayList<>();
        File internal = Environment.getExternalStorageDirectory();
        out.add(new Drive("Internal storage", internal, false));
        Set<String> seen = new HashSet<>();
        seen.add(internal.getAbsolutePath());
        StorageManager sm = (StorageManager) c.getSystemService(Context.STORAGE_SERVICE);
        if (sm != null) {
            for (StorageVolume v : sm.getStorageVolumes()) {
                if (v.isPrimary() || !Environment.MEDIA_MOUNTED.equals(v.getState()) && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(v.getState())) {
                    continue;
                }
                File root = volumeRoot(v);
                if (root == null || !seen.add(root.getAbsolutePath())) continue;
                String name = v.getDescription(c);
                out.add(new Drive(name == null || name.isEmpty() ? "USB drive" : name, root, v.isRemovable()));
            }
        }
        // Some Fire OS builds do not list USB drives above; they still appear under /storage.
        File[] mounted = new File("/storage").listFiles();
        if (mounted != null) {
            for (File f : mounted) {
                String n = f.getName();
                if (n.equals("emulated") || n.equals("self") || !f.canRead() || !seen.add(f.getAbsolutePath())) continue;
                out.add(new Drive("Drive " + n, f, true));
            }
        }
        return out;
    }

    private static File volumeRoot(StorageVolume v) {
        if (Build.VERSION.SDK_INT >= 30) {
            return v.getDirectory();
        }
        try {
            Method m = StorageVolume.class.getMethod("getPath");
            Object p = m.invoke(v);
            return p == null ? null : new File(p.toString());
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- APKs

    static final class ApkInfo {
        final File file;
        final String label;
        final String pkg;
        final String version;
        final long code;
        final String installedVersion;  // null when not installed
        final long installedCode;

        ApkInfo(File file, String label, String pkg, String version, long code, String installedVersion, long installedCode) {
            this.file = file;
            this.label = label;
            this.pkg = pkg;
            this.version = version;
            this.code = code;
            this.installedVersion = installedVersion;
            this.installedCode = installedCode;
        }

        boolean broken() {
            return pkg == null;
        }

        boolean installed() {
            return installedVersion != null;
        }

        boolean isUpdate() {
            return installed() && code > installedCode;
        }

        /** Already installed at this version or newer: the file is no longer needed. */
        boolean leftover() {
            return broken() || installed() && code <= installedCode;
        }

        String status() {
            if (broken()) return "Not a valid APK";
            if (!installed()) return "Not installed";
            if (code > installedCode) return "Update: " + installedVersion + "  →  " + version;
            if (code == installedCode) return "Installed (same version)";
            return "Older than installed " + installedVersion;
        }
    }

    static long versionCode(PackageInfo p) {
        if (Build.VERSION.SDK_INT >= 28) return p.getLongVersionCode();
        //noinspection deprecation
        return p.versionCode;
    }

    static ApkInfo apkInfo(PackageManager pm, File f) {
        PackageInfo p = null;
        try {
            p = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
        } catch (RuntimeException ignored) {
        }
        if (p == null || p.applicationInfo == null) {
            return new ApkInfo(f, f.getName(), null, "", 0, null, 0);
        }
        ApplicationInfo ai = p.applicationInfo;
        ai.sourceDir = f.getAbsolutePath();
        ai.publicSourceDir = f.getAbsolutePath();
        String label;
        try {
            label = ai.loadLabel(pm).toString();
        } catch (RuntimeException e) {
            label = p.packageName;
        }
        String iv = null;
        long ic = 0;
        try {
            PackageInfo inst = pm.getPackageInfo(p.packageName, 0);
            iv = inst.versionName == null ? String.valueOf(versionCode(inst)) : inst.versionName;
            ic = versionCode(inst);
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        String v = p.versionName == null ? String.valueOf(versionCode(p)) : p.versionName;
        return new ApkInfo(f, label, p.packageName, v, versionCode(p), iv, ic);
    }

    /** APK files on every drive, a few folders deep, skipping Android's own folders. */
    static List<File> findApks(List<Drive> drives) {
        List<File> out = new ArrayList<>();
        for (Drive d : drives) walk(d.root, 0, 5, out, true);
        Collections.sort(out, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    private static void walk(File dir, int depth, int max, List<File> out, boolean apksOnly) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) {
                if (depth < max && !(depth == 0 && f.getName().equalsIgnoreCase("Android")) && !f.getName().startsWith(".")) {
                    walk(f, depth + 1, max, out, apksOnly);
                }
            } else if (!apksOnly || ext(f.getName()).equals("apk")) {
                out.add(f);
            }
        }
    }

    /** The biggest files on a drive. */
    static List<File> largest(File root, int limit, long minimum) {
        List<File> all = new ArrayList<>();
        walk(root, 0, 12, all, false);
        List<File> big = new ArrayList<>();
        for (File f : all) {
            if (f.length() >= minimum) big.add(f);
        }
        Collections.sort(big, (a, b) -> Long.compare(b.length(), a.length()));
        return big.size() > limit ? new ArrayList<>(big.subList(0, limit)) : big;
    }

    /** Folders with nothing in them (or only other empty folders), leaving the standard ones alone. */
    static List<File> emptyFolders(File root) {
        List<File> out = new ArrayList<>();
        File[] list = root.listFiles();
        if (list == null) return out;
        for (File f : list) {
            if (f.isDirectory() && !STANDARD_DIRS.contains(f.getName().toLowerCase(Locale.US))) {
                collectEmpty(f, out);
            } else if (f.isDirectory() && !f.getName().equalsIgnoreCase("Android")) {
                File[] inner = f.listFiles();
                if (inner != null) {
                    for (File c : inner) {
                        if (c.isDirectory()) collectEmpty(c, out);
                    }
                }
            }
        }
        return out;
    }

    /** Returns true if dir is empty once its empty sub-folders are counted as nothing. */
    private static boolean collectEmpty(File dir, List<File> out) {
        File[] list = dir.listFiles();
        if (list == null) return false;
        boolean empty = true;
        List<File> sub = new ArrayList<>();
        for (File f : list) {
            if (f.isDirectory() && collectEmpty(f, sub)) continue;
            empty = false;
        }
        if (empty) {
            out.add(dir);
        } else {
            out.addAll(sub);
        }
        return empty;
    }
}
