package com.forgeframe.vantaget;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The list of downloads and the queue that runs them. One per app. Plain Java: the Android side only tells it
 * where to keep its files and whether the network may be used right now.
 */
final class Manager implements Downloader.Events {
    interface Listener {
        void changed();
    }

    interface Gate {
        /** False while downloads should wait (for example: Wi-Fi only, and the phone is on mobile data). */
        boolean allowed();
    }

    private final File store;
    private final List<Task> tasks = new ArrayList<>();
    private final Map<String, Downloader> running = new HashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    volatile int maxActive = 2;
    volatile Gate gate;

    Manager(File store) {
        this.store = store;
        store.mkdirs();
        File[] files = store.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.getName().endsWith(".task")) continue;
                try {
                    Task t = Task.load(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                    if (t == null) continue;
                    // Still marked as running: the app was killed mid-download. Carry on from the saved position.
                    if (t.state == Task.RUNNING) t.state = Task.QUEUED;
                    tasks.add(t);
                } catch (IOException ignored) {
                }
            }
        }
        tasks.sort((a, b) -> Long.compare(b.created, a.created));
    }

    void listen(Listener l) {
        listeners.add(l);
    }

    void unlisten(Listener l) {
        listeners.remove(l);
    }

    synchronized List<Task> list() {
        return new ArrayList<>(tasks);
    }

    synchronized Task find(String id) {
        for (Task t : tasks) if (t.id.equals(id)) return t;
        return null;
    }

    /** True while anything is downloading or waiting its turn: the reason to stay alive in the background. */
    synchronized boolean busy() {
        for (Task t : tasks) if (t.state == Task.RUNNING || t.state == Task.QUEUED) return true;
        return false;
    }

    synchronized int count(int state) {
        int n = 0;
        for (Task t : tasks) if (t.state == state) n++;
        return n;
    }

    synchronized Task add(String url, String name, String dir, int connections, String cookie, String referer, String userAgent) {
        Task t = new Task();
        t.id = Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1296), 36);
        t.url = url;
        t.name = name == null ? "" : name.isEmpty() ? "" : Http.safeName(name);
        t.dir = dir;
        t.connections = Math.max(1, Math.min(16, connections));
        t.cookie = cookie == null ? "" : cookie;
        t.referer = referer == null ? "" : referer;
        t.userAgent = userAgent == null ? "" : userAgent;
        t.created = System.currentTimeMillis();
        t.state = Task.QUEUED;
        tasks.add(0, t);
        save(t);
        pump();
        return t;
    }

    /** Starts queued downloads while there is room. Safe to call any time. */
    synchronized void pump() {
        running.values().removeIf(Downloader::finished);
        Gate g = gate;
        boolean ok = g == null || g.allowed();
        for (int i = tasks.size() - 1; i >= 0 && ok; i--) { // oldest first
            if (running.size() >= maxActive) break;
            Task t = tasks.get(i);
            if (t.state != Task.QUEUED || running.containsKey(t.id)) continue;
            Downloader d = new Downloader(t, this);
            running.put(t.id, d);
            d.start();
        }
        fire();
    }

    /** The gate closed (left Wi-Fi): stop what is running but keep it queued, so it carries on by itself later. */
    void hold() {
        List<Downloader> stopping;
        List<Task> held = new ArrayList<>();
        synchronized (this) {
            stopping = new ArrayList<>(running.values());
            for (Task t : tasks) if (running.containsKey(t.id)) held.add(t);
            running.clear();
        }
        for (Downloader d : stopping) d.stop();
        synchronized (this) {
            for (Task t : held) {
                if (t.state == Task.PAUSED) {
                    t.state = Task.QUEUED;
                    save(t);
                }
            }
        }
        fire();
    }

    void pause(String id) {
        Downloader d;
        Task t;
        synchronized (this) {
            t = find(id);
            d = running.remove(id);
        }
        if (d != null) d.stop();
        synchronized (this) {
            if (t != null && (t.state == Task.QUEUED || t.state == Task.RUNNING)) {
                t.state = Task.PAUSED;
                save(t);
            }
        }
        pump();
    }

    void pauseAll() {
        List<Task> all = list();
        for (Task t : all) if (t.state == Task.RUNNING || t.state == Task.QUEUED) pause(t.id);
    }

    synchronized void resume(String id) {
        Task t = find(id);
        if (t == null || t.state == Task.DONE || t.state == Task.RUNNING) return;
        t.state = Task.QUEUED;
        t.error = "";
        save(t);
        pump();
    }

    /** Throws away what was downloaded and starts again from the first byte. */
    void restart(String id) {
        pause(id);
        synchronized (this) {
            Task t = find(id);
            if (t == null) return;
            t.partFile().delete();
            synchronized (t.segs) {
                t.segs.clear();
            }
            t.total = -1;
            t.etag = "";
            t.lastModified = "";
            t.digestAlgo = "";
            t.digestValue = "";
            t.error = "";
            t.note = "";
            t.state = Task.QUEUED;
            save(t);
        }
        pump();
    }

    /**
     * Gives a stalled download a fresh address for the same file. Returns null if it was accepted, otherwise why
     * not. Call off the main thread: it contacts the server.
     */
    String relink(String id, String url) {
        pause(id);
        Task t = find(id);
        if (t == null) return "That download is gone";
        Task probe = new Task();
        probe.url = url;
        probe.cookie = t.cookie;
        probe.referer = t.referer;
        probe.userAgent = t.userAgent;
        Http.Info info;
        try {
            info = Http.probe(probe);
        } catch (IOException e) {
            return e.getMessage() == null ? "Couldn't reach that link" : e.getMessage();
        }
        boolean started = t.done() > 0;
        if (started) {
            if (info.type.startsWith("text/html")) return "That link opens a web page, not the file";
            if (!info.ranges) return "The server behind that link can't resume, so it can't continue this download";
            if (info.total != t.total) return "That link is a different file (" + size(info.total) + ", this download is " + size(t.total) + ")";
        }
        synchronized (this) {
            t.url = url;
            if (started) {
                // Same size from a new address: trust the new address's own identity marks from here on.
                t.etag = info.etag;
                t.lastModified = info.lastModified;
            }
            t.state = Task.QUEUED;
            t.error = "";
            t.needsLink = false;
            save(t);
        }
        pump();
        return null;
    }

    void remove(String id, boolean deleteFile) {
        pause(id);
        synchronized (this) {
            Task t = find(id);
            if (t == null) return;
            tasks.remove(t);
            new File(store, t.id + ".task").delete();
            if (t.state != Task.DONE) t.partFile().delete();
            else if (deleteFile) t.finalFile().delete();
        }
        fire();
    }

    @Override
    public void changed(Task t, boolean save) {
        if (save) {
            save(t);
            if (t.state != Task.RUNNING) {
                // It ended one way or another: free its place and start the next in line.
                synchronized (this) {
                    running.remove(t.id);
                }
                pump();
            }
        }
        fire();
    }

    private void fire() {
        for (Listener l : listeners) l.changed();
    }

    /** Written to a second file and swapped in, so a crash mid-write can't destroy the record. */
    private void save(Task t) {
        File tmp = new File(store, t.id + ".tmp");
        File dst = new File(store, t.id + ".task");
        if (find(t.id) == null) return; // removed while it was winding down
        synchronized (t) {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(t.save().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            } catch (IOException e) {
                return;
            }
            if (!tmp.renameTo(dst)) {
                dst.delete();
                tmp.renameTo(dst);
            }
        }
    }

    static String size(long b) {
        if (b < 0) return "unknown size";
        if (b < 1024) return b + " B";
        double k = b / 1024.0;
        if (k < 1024) return String.format(Locale.US, "%.0f KB", k);
        double m = k / 1024;
        if (m < 1024) return String.format(Locale.US, "%.1f MB", m);
        return String.format(Locale.US, "%.2f GB", m / 1024);
    }
}
