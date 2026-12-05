package com.forgeframe.vantaget;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipFile;

/**
 * Runs one download to the end, or until it is stopped.
 *
 * The rules that keep a file from being corrupted:
 *  - Every resumed connection must prove it is the same file at the same position: the server has to answer
 *    206 with a Content-Range that starts exactly where we asked and has the same total size, and its ETag and
 *    Last-Modified must match what the download started with. Anything else stops the download; it never
 *    writes bytes it cannot place.
 *  - A server that cannot resume is never "resumed": that download starts again from zero.
 *  - Progress is saved only after the bytes it describes have been forced to disk.
 *  - The file keeps a ".vget" ending until every byte is in and any checksum the server published matches.
 */
final class Downloader {
    interface Events {
        /** Progress or state changed; "save" means the task should be written to disk now. */
        void changed(Task t, boolean save);
    }

    private static final int BUFFER = 64 * 1024;
    private static final long MIN_SPLIT = 4L * 1024 * 1024;

    private final Task task;
    private final Events events;
    private final Object lock = new Object();
    private final Set<Task.Seg> busy = new HashSet<>();
    private final Set<HttpURLConnection> open = new HashSet<>();
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean stop;
    private volatile Http.Fatal fatal;
    private volatile long received;
    private volatile int active;
    private volatile boolean streamDone;
    private int restarts;
    private Thread main;
    private FileChannel channel;

    Downloader(Task task, Events events) {
        this.task = task;
        this.events = events;
    }

    synchronized void start() {
        if (main != null) return;
        task.state = Task.RUNNING;
        task.error = "";
        task.needsLink = false;
        task.changed = false;
        main = new Thread(new Runnable() {
            @Override
            public void run() {
                Downloader.this.run();
            }
        }, "vget-" + task.id);
        main.start();
    }

    /** Stops the connections and waits until nothing more will be written. The task ends up PAUSED. */
    void stop() {
        stop = true;
        closeConnections();
        Thread m;
        synchronized (this) {
            m = main;
        }
        if (m != null && m != Thread.currentThread()) {
            m.interrupt();
            try {
                m.join(15000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    boolean finished() {
        Thread m;
        synchronized (this) {
            m = main;
        }
        return m != null && !m.isAlive();
    }

    private void closeConnections() {
        List<HttpURLConnection> all;
        synchronized (open) {
            all = new ArrayList<>(open);
        }
        for (HttpURLConnection c : all) {
            try {
                c.disconnect();
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ the whole job

    private void run() {
        RandomAccessFile raf = null;
        Log.add("START " + Log.where(task.url) + " name=" + task.name + " already=" + task.done() + " of " + task.total);
        try {
            if (task.segs.isEmpty()) begin();
            if (stop) return;
            File part = task.partFile();
            if (task.done() > 0 && !part.isFile()) {
                // The half-finished file was deleted behind our back: its saved progress describes nothing.
                resetSegments();
            }
            if (!task.ranges && task.done() > 0) resetSegments(); // can't resume: from the top
            raf = new RandomAccessFile(part, "rw");
            channel = raf.getChannel();
            if (task.total > 0 && raf.length() != task.total) raf.setLength(task.total);

            int n = Math.max(1, task.ranges ? task.connections : 1);
            active = n;
            for (int i = 0; i < n; i++) {
                Thread w = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        boolean counted = false;
                        try {
                            counted = work();
                        } finally {
                            if (!counted) {
                                synchronized (lock) {
                                    active--;
                                }
                            }
                        }
                    }
                }, "vget-" + task.id + "-" + i);
                workers.add(w);
                w.start();
            }

            long lastBytes = received, lastTime = System.nanoTime(), lastSave = lastTime;
            double smooth = 0;
            while (active > 0) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    // stop() woke us: fall through and let the workers wind down
                }
                long now = System.nanoTime();
                double secs = (now - lastTime) / 1e9;
                if (secs >= 0.4) {
                    double inst = (received - lastBytes) / secs;
                    smooth = smooth == 0 ? inst : smooth * 0.7 + inst * 0.3;
                    task.speed = (long) smooth;
                    lastBytes = received;
                    lastTime = now;
                }
                boolean save = now - lastSave > 2_000_000_000L;
                if (save) {
                    channel.force(false); // bytes first, then the note saying they are there
                    lastSave = now;
                }
                events.changed(task, save);
            }
            for (Thread w : workers) w.join();
            task.speed = 0;
            channel.force(true);

            if (fatal != null) throw fatal;
            if (stop) return;
            if (!allComplete()) throw new IOException("The download stopped before the end");
            raf.close();
            raf = null;
            finish(part);
        } catch (Http.Fatal f) {
            fail(f.getMessage(), f.needsLink, f.changed);
        } catch (InterruptedException e) {
            // stopping
        } catch (Exception e) {
            Log.add("  error " + e.getClass().getName() + ": " + e.getMessage());
            if (!stop) fail(friendly(e), false, false);
        } finally {
            task.speed = 0;
            if (raf != null) {
                try {
                    raf.getChannel().force(true);
                    raf.close();
                } catch (IOException ignored) {
                }
            }
            if (task.state == Task.RUNNING) {
                if (!task.ranges && task.done() > 0 && !allComplete()) resetSegments();
                Log.add("PAUSED " + task.name + " at " + task.done());
                task.state = Task.PAUSED;
                task.note = "";
            }
            events.changed(task, true);
        }
    }

    private void fail(String message, boolean needsLink, boolean changed) {
        Log.add("FAILED " + task.name + ": " + message + (needsLink ? " [needs a fresh link]" : "") + (changed ? " [file changed]" : ""));
        task.state = Task.FAILED;
        task.error = message == null ? "Something went wrong" : message;
        task.needsLink = needsLink;
        task.changed = changed;
        task.note = "";
    }

    private static String friendly(Exception e) {
        String m = e.getMessage();
        String kind = e.getClass().getSimpleName();
        if (kind.contains("UnknownHost")) return "No internet connection, or the site's address can't be found";
        if (m != null && (m.contains("ENOSPC") || m.toLowerCase().contains("no space"))) return "The phone ran out of storage space";
        if (m != null && (m.contains("EACCES") || m.contains("EPERM") || m.toLowerCase().contains("permission denied")))
            return "Android didn't allow writing to the download folder";
        return m == null || m.isEmpty() ? kind : m;
    }

    /** First contact: learn the size and whether the server can resume, then carve the file into segments. */
    private void begin() throws IOException {
        task.note = "Checking the link";
        events.changed(task, false);
        Http.Info info = probeWithRetry();
        if (stop) return;
        if (info.type.startsWith("text/html") && !task.name.toLowerCase().matches(".*\\.(html?|xhtml)$")) {
            throw new Http.Fatal("This link opens a web page, not a file. Open it in the built-in browser and press the site's download button there", false, false);
        }
        task.total = info.total;
        task.ranges = info.ranges;
        task.etag = info.etag;
        task.lastModified = info.lastModified;
        task.digestAlgo = info.digestAlgo;
        task.digestValue = info.digestValue;
        if (task.name.isEmpty()) task.name = info.name;
        File dir = new File(task.dir);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Android didn't allow writing to the download folder");
        if (task.total > 0 && dir.getUsableSpace() < task.total + 16L * 1024 * 1024) {
            throw new Http.Fatal("Not enough free space: this file needs " + Manager.size(task.total), false, false);
        }
        // Claim the name on disk in one step, so two downloads started together can't both pick the same file.
        synchronized (Downloader.class) {
            task.name = uniqueName(dir, task.name);
            if (!task.partFile().createNewFile() && !task.partFile().isFile()) {
                throw new IOException("Android didn't allow writing to the download folder");
            }
        }
        resetSegments();
        Log.add("  file " + task.name + " size=" + task.total + " canResume=" + task.ranges + " type=" + info.type + " pieces=" + task.segs.size()
                + " folder=" + task.dir);
        task.note = "";
        events.changed(task, true);
    }

    private Http.Info probeWithRetry() throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 6 && !stop; attempt++) {
            try {
                return Http.probe(task);
            } catch (Http.Fatal f) {
                throw f;
            } catch (IOException e) {
                last = e;
                pause(Math.min(15, 1 << attempt) * 1000L);
            }
        }
        if (stop) return new Http.Info();
        throw last == null ? new IOException("Couldn't reach the server") : new IOException(friendly(last));
    }

    private static String uniqueName(File dir, String name) {
        if (!new File(dir, name).exists() && !new File(dir, name + ".vget").exists()) return name;
        String stem = name, tail = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            stem = name.substring(0, dot);
            tail = name.substring(dot);
        }
        for (int i = 2; ; i++) {
            String n = stem + " (" + i + ")" + tail;
            if (!new File(dir, n).exists() && !new File(dir, n + ".vget").exists()) return n;
        }
    }

    private void resetSegments() {
        synchronized (task.segs) {
            task.segs.clear();
            if (!task.ranges || task.total <= 0) {
                task.segs.add(new Task.Seg(0, task.total > 0 ? task.total - 1 : -1, 0));
                return;
            }
            int n = (int) Math.max(1, Math.min(task.connections, task.total / MIN_SPLIT));
            long size = task.total / n;
            for (int i = 0; i < n; i++) {
                long a = i * size, b = i == n - 1 ? task.total - 1 : a + size - 1;
                task.segs.add(new Task.Seg(a, b, a));
            }
        }
    }

    private boolean allComplete() {
        synchronized (task.segs) {
            for (Task.Seg s : task.segs) {
                if (s.end < 0 ? !streamDone : !s.complete()) return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ one connection

    /** Takes a segment nobody is working on. With none left, takes over the second half of the biggest one in progress. */
    private Task.Seg claim() {
        synchronized (lock) {
            synchronized (task.segs) {
                for (Task.Seg s : task.segs) {
                    if (!busy.contains(s) && (s.end < 0 ? !streamDone : !s.complete())) {
                        busy.add(s);
                        return s;
                    }
                }
                if (!task.ranges) return null;
                Task.Seg big = null;
                for (Task.Seg s : task.segs) {
                    if (s.end >= 0 && (big == null || s.end - s.pos > big.end - big.pos)) big = s;
                }
                if (big == null || big.end - big.pos + 1 < MIN_SPLIT * 2) return null;
                long mid = big.pos + (big.end - big.pos + 1) / 2;
                Task.Seg half = new Task.Seg(mid, big.end, mid);
                big.end = mid - 1; // the connection on "big" sees the new end before its next write
                task.segs.add(half);
                busy.add(half);
                return half;
            }
        }
    }

    private void release(Task.Seg s) {
        synchronized (lock) {
            busy.remove(s);
        }
    }

    /** Returns true if it already took itself off the count of active connections. */
    private boolean work() {
        int failures = 0;
        while (!stop && fatal == null) {
            Task.Seg seg = claim();
            if (seg == null) return false;
            try {
                long before = seg.pos;
                try {
                    fetch(seg);
                    failures = 0;
                } catch (Http.Fatal f) {
                    if (!stop) {
                        fatal = f;
                        closeConnections();
                    }
                    return false;
                } catch (Http.Busy b) {
                    // The server is limiting us. If other connections are still going, bow out and let them finish the job.
                    synchronized (lock) {
                        if (active > 1 && seg.pos == before) {
                            active--; // decided and counted in one step, so two connections can't both be "the last one"
                            return true;
                        }
                    }
                    failures++;
                    Log.add("  " + b.getMessage());
                    task.note = "Server busy, waiting";
                    pause(Math.max(b.waitSeconds, Math.min(30, 1 << Math.min(failures, 5))) * 1000L);
                } catch (IOException e) {
                    if (stop) return false;
                    Log.add("  dropped at " + seg.pos + " after " + (seg.pos - before) + " bytes: " + e.getClass().getSimpleName() + " " + e.getMessage());
                    if (seg.pos > before) failures = 0; // it got somewhere: the connection works, just not steadily
                    failures++;
                    if (!task.ranges) {
                        // No resume on this server: the only safe retry is from the first byte.
                        synchronized (lock) {
                            received -= seg.pos;
                            seg.pos = 0;
                        }
                        if (++restarts > 8) {
                            fatal = new Http.Fatal("This server can't resume downloads, and the connection dropped " + restarts + " times before the file finished", false, false);
                            return false;
                        }
                    }
                    if (failures > 60) {
                        fatal = new Http.Fatal("The connection kept failing: " + friendly(e), false, false);
                        return false;
                    }
                    task.note = "Connection lost, retrying";
                    pause(Math.min(15, 1 << Math.min(failures - 1, 4)) * 1000L);
                }
            } finally {
                release(seg);
            }
        }
        return false;
    }

    private static String tag(String etag) {
        String t = etag.trim();
        return t.startsWith("W/") ? t.substring(2) : t;
    }

    private void pause(long ms) {
        long until = System.currentTimeMillis() + ms;
        while (!stop && fatal == null && System.currentTimeMillis() < until) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void fetch(Task.Seg seg) throws IOException {
        long from = seg.pos;
        boolean ranged = task.ranges;
        HttpURLConnection c = Http.open(task, ranged ? from : -1, ranged ? seg.end : -1);
        synchronized (open) {
            open.add(c);
        }
        try {
            Http.check(c);
            int code = c.getResponseCode();
            if (ranged) {
                if (code != 206) {
                    throw new Http.Fatal("The server stopped allowing resume, so the part already downloaded can't be continued safely", false, true);
                }
                long[] r = Http.contentRange(c.getHeaderField("Content-Range"));
                if (r == null || r[0] != from) throw new Http.Fatal("The server sent a different part of the file than was asked for", false, true);
                if (r[2] >= 0 && r[2] != task.total) throw new Http.Fatal("The file on the server changed size since this download started", false, true);
                String modified = c.getHeaderField("Last-Modified");
                boolean dated = modified != null && !task.lastModified.isEmpty();
                if (dated && !modified.equals(task.lastModified)) {
                    throw new Http.Fatal("The file on the server was replaced since this download started", false, true);
                }
                // Some sites serve one file from several machines that each give it a different ETag. A matching
                // size and date outweigh a differing ETag; with no date to go by, a differing ETag stops the download.
                String etag = c.getHeaderField("ETag");
                if (!dated && etag != null && !task.etag.isEmpty() && !tag(etag).equals(tag(task.etag))) {
                    throw new Http.Fatal("The file on the server is not the one this download started with", false, true);
                }
            } else {
                if (from != 0) throw new IOException("restart needed");
                long len = c.getContentLengthLong();
                if (task.total > 0 && len > 0 && len != task.total) throw new Http.Fatal("The file on the server changed size since this download started", false, true);
            }
            task.note = "";
            byte[] buf = new byte[BUFFER];
            try (InputStream in = c.getInputStream()) {
                while (!stop && fatal == null) {
                    if (seg.end >= 0 && seg.pos > seg.end) return; // done, or another connection took over the rest
                    int n = in.read(buf);
                    if (n < 0) break;
                    synchronized (lock) {
                        long room = seg.end >= 0 ? seg.end - seg.pos + 1 : Long.MAX_VALUE;
                        int w = (int) Math.min(n, room);
                        if (w <= 0) return;
                        ByteBuffer bb = ByteBuffer.wrap(buf, 0, w);
                        long at = seg.pos;
                        while (bb.hasRemaining()) at += channel.write(bb, at);
                        seg.pos += w;
                        received += w;
                    }
                }
            }
            if (stop || fatal != null) return;
            if (seg.end < 0) {
                streamDone = true; // size was never announced: the end of the stream is the end of the file
                synchronized (lock) {
                    task.total = seg.pos;
                    seg.end = seg.pos - 1;
                }
            } else if (seg.pos <= seg.end) {
                throw new IOException("The connection closed early");
            }
        } finally {
            synchronized (open) {
                open.remove(c);
            }
            c.disconnect();
        }
    }

    // ------------------------------------------------------------------ the end

    private void finish(File part) throws IOException {
        if (task.total > 0 && part.length() != task.total) {
            if (part.length() > task.total) {
                try (RandomAccessFile r = new RandomAccessFile(part, "rw")) {
                    r.setLength(task.total);
                }
            } else {
                throw new IOException("The finished file is shorter than it should be");
            }
        }
        if (!task.digestAlgo.isEmpty() && !task.digestValue.isEmpty()) {
            task.note = "Checking the file against the server's checksum";
            events.changed(task, false);
            String mine = Base64.getEncoder().encodeToString(digest(part, task.digestAlgo.equals("md5") ? "MD5" : "SHA-256"));
            if (stop) return;
            if (!strip(mine).equals(strip(task.digestValue))) {
                throw new Http.Fatal("The finished file does not match the checksum the server published. It is kept as " + part.getName(), false, false);
            }
        }
        File out = task.finalFile();
        if (out.exists()) {
            task.name = uniqueName(new File(task.dir), task.name);
            out = task.finalFile();
        }
        if (!part.renameTo(out)) throw new IOException("Couldn't give the finished file its name. It is saved as " + part.getName());
        task.note = "";
        if (out.getName().toLowerCase().endsWith(".zip")) {
            // Opening the ZIP reads its index at the very end of the file: a cheap test that the whole thing arrived intact.
            try (ZipFile z = new ZipFile(out)) {
                task.note = "ZIP checked: " + z.size() + " files inside";
            } catch (Exception e) {
                task.note = "Downloaded completely, but the ZIP's index is unreadable: the file was already damaged on the server";
            }
        } else if (!task.digestAlgo.isEmpty()) {
            task.note = "Matches the server's checksum";
        }
        task.finished = System.currentTimeMillis();
        task.state = Task.DONE;
        Log.add("DONE " + task.name + " " + task.total + " bytes. " + task.note);
    }

    private static String strip(String b64) {
        return b64.replace("=", "").trim();
    }

    byte[] digest(File f, String algorithm) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance(algorithm);
            byte[] buf = new byte[1 << 16];
            int n;
            while (!stop && (n = in.read(buf)) > 0) md.update(buf, 0, n);
            return md.digest();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
