package com.forgeframe.vantaget;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The browser's memory: every page visited (newest first) and the pages bookmarked. Plain Java, kept in two
 * small text files, one page per line: time, address, title, separated by tabs.
 */
final class Pages {
    static final class Entry {
        long time;
        String url = "", title = "";

        Entry(long time, String url, String title) {
            this.time = time;
            this.url = url;
            this.title = title == null ? "" : title;
        }
    }

    private static final int KEEP = 3000;

    private final File historyFile, bookmarkFile;
    /** Oldest first, as in the file. */
    private final List<Entry> history = new ArrayList<>();
    private final List<Entry> bookmarks = new ArrayList<>();

    Pages(File dir) {
        dir.mkdirs();
        historyFile = new File(dir, "history.txt");
        bookmarkFile = new File(dir, "bookmarks.txt");
        read(historyFile, history);
        read(bookmarkFile, bookmarks);
        if (history.size() > KEEP) {
            history.subList(0, history.size() - KEEP).clear();
            write(historyFile, history);
        }
    }

    private static void read(File f, List<Entry> into) {
        if (!f.isFile()) return;
        try {
            for (String line : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n")) {
                String[] p = line.split("\t", 3);
                if (p.length < 2 || p[1].isEmpty()) continue;
                try {
                    into.add(new Entry(Long.parseLong(p[0]), p[1], p.length > 2 ? p[2] : ""));
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static String line(Entry e) {
        return e.time + "\t" + clean(e.url) + "\t" + clean(e.title) + "\n";
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static void write(File f, List<Entry> all) {
        StringBuilder b = new StringBuilder();
        for (Entry e : all) b.append(line(e));
        File tmp = new File(f.getPath() + ".tmp");
        try {
            Files.write(tmp.toPath(), b.toString().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
            }
        } catch (IOException ignored) {
        }
    }

    // ------------------------------------------------------------------ history

    /** Records a visit. Reloading or bouncing on the same address does not add a second line. */
    synchronized void visited(String url, String title) {
        if (url == null || !url.matches("(?i)^https?://.*")) return;
        if (!history.isEmpty() && history.get(history.size() - 1).url.equals(url)) {
            history.get(history.size() - 1).time = System.currentTimeMillis();
            return;
        }
        Entry e = new Entry(System.currentTimeMillis(), clean(url), clean(title));
        history.add(e);
        try (FileWriter w = new FileWriter(historyFile, true)) {
            w.write(line(e));
        } catch (IOException ignored) {
        }
        if (history.size() > KEEP + 500) {
            history.subList(0, history.size() - KEEP).clear();
            write(historyFile, history);
        }
    }

    /** A page's title usually arrives after the visit was recorded. */
    synchronized void retitle(String url, String title) {
        if (url == null || title == null || title.trim().isEmpty()) return;
        for (int i = history.size() - 1; i >= 0 && i >= history.size() - 30; i--) {
            Entry e = history.get(i);
            if (e.url.equals(url)) {
                if (!e.title.equals(clean(title))) {
                    e.title = clean(title);
                    dirtyTitles = true;
                }
                return;
            }
        }
    }

    private boolean dirtyTitles;

    /** Writes late-arriving titles to disk. Cheap to call often; only writes when something changed. */
    synchronized void flush() {
        if (!dirtyTitles) return;
        dirtyTitles = false;
        write(historyFile, history);
    }

    /** Newest first. An empty query lists everything. */
    synchronized List<Entry> history(String query, int limit) {
        return find(history, query, limit);
    }

    synchronized void forget(Entry e) {
        if (history.remove(e)) {
            write(historyFile, history);
        }
    }

    synchronized void clearHistory() {
        history.clear();
        dirtyTitles = false;
        write(historyFile, history);
    }

    // ------------------------------------------------------------------ bookmarks

    synchronized boolean bookmarked(String url) {
        for (Entry e : bookmarks) if (e.url.equals(url)) return true;
        return false;
    }

    synchronized void bookmark(String url, String title) {
        if (url == null || url.isEmpty() || bookmarked(url)) return;
        bookmarks.add(new Entry(System.currentTimeMillis(), clean(url), clean(title)));
        write(bookmarkFile, bookmarks);
    }

    synchronized void unbookmark(String url) {
        boolean changed = false;
        for (int i = bookmarks.size() - 1; i >= 0; i--) {
            if (bookmarks.get(i).url.equals(url)) {
                bookmarks.remove(i);
                changed = true;
            }
        }
        if (changed) write(bookmarkFile, bookmarks);
    }

    synchronized List<Entry> bookmarks(String query, int limit) {
        return find(bookmarks, query, limit);
    }

    private static List<Entry> find(List<Entry> all, String query, int limit) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.US);
        List<Entry> out = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0 && out.size() < limit; i--) {
            Entry e = all.get(i);
            if (q.isEmpty() || e.url.toLowerCase(Locale.US).contains(q) || e.title.toLowerCase(Locale.US).contains(q)) out.add(e);
        }
        return out;
    }
}
