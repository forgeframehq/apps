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
 *    206 with a Content-Range that starts exactly where we asked and has the same total size, and its
 *    Last-Modified (or, with no date, its ETag) must match what the download started with. Anything else is
 *    never written to the file.
 *  - A server that cannot resume is never "resumed": that download starts again from zero.
 *  - Progress is saved only after the bytes it describes have been forced to disk.
 *  - The file keeps a ".vget" ending until every byte is in and any checksum the server published matches.
 *
 * How it stays compatible with strict sites:
 *  - The very first request is an ordinary "give me the file from byte 0" and is also the one that downloads:
 *    a site that hands a link out once sees exactly one request, as it would from a browser.
 *  - Extra connections are only tried after the first one is delivering. If the site turns them away, they
 *    leave quietly and the first connection reads on through their share of the file.
 *  - Only a connection that is working alone can declare the download dead.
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
    /** Guards segment positions, who is working on what, and the count of live connections. */
    private final Object lock = new Object();
    /** Segments a checked connection is reading into. */
    private final Set<Task.Seg> busy = new HashSet<>();
    /** Segments a connection is still trying to open for. Until it is checked, a neighbour may read on into them. */
    private final Set<Task.Seg> aimed = new HashSet<>();
    private final Set<HttpURLConnection> open = new HashSet<>();
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean stop;
    private volatile Http.Fatal fatal;
    private volatile long received;
    private volatile int active;
    private volatile boolean streamDone;
    /** A checked connection has delivered data in this run: the link works. */
    private volatile boolean proven;
    /** The server turned extra connections away: stop asking for more. */
    private volatile boolean limited;
    private volatile long lastGood;
    private int restarts;
    private Thread main;
    private FileChannel channel;

    Downloader(Task task, Events events) {
        this.task = task;
        this.events = events;
    }

    synchronized void start() {
        if (main != null) return;
        task.owner = this;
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
        synchronized (lock) {
            lock.notifyAll();
        }
        Thread m;
        synchronized (this) {
            m = main;
        }
        // No Thread.interrupt() anywhere in here: interrupting a thread that is inside a FileChannel call closes the file.
        if (m != null && m != Thread.currentThread()) {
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

    private void forget(HttpURLConnection c) {
        if (c == null) return;
        synchronized (open) {
            open.remove(c);
        }
        try {
            c.disconnect();
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ the whole job

    private void run() {
        RandomAccessFile raf = null;
        HttpURLConnection first = null;
        Log.add("START " + Log.where(task.url) + " name=" + task.name + " already=" + task.done() + " of " + task.total);
        try {
            if (task.segs.isEmpty()) {
                first = begin();
                if (first == null || stop) return;
            }
            File part = task.partFile();
            if (task.done() > 0 && !part.isFile()) {
                // The half-finished file was deleted behind our back: its saved progress describes nothing.
                resetSegments();
            }
            if (!task.ranges && task.done() > 0) resetSegments(); // can't resume: from the top
            raf = new RandomAccessFile(part, "rw");
            channel = raf.getChannel();
            if (task.total > 0 && raf.length() != task.total) raf.setLength(task.total);

            int wanted = Math.max(1, task.ranges ? task.connections : 1);
            boolean ramped = false;
            spawn(first);
            first = null;

            long lastBytes = received, lastTime = System.nanoTime(), lastSave = lastTime;
            double smooth = 0;
            while (true) {
                synchronized (lock) {
                    if (active == 0) {
                        if (stop || fatal != null || allComplete()) break;
                        // Every connection left without finishing (several were turned away in the same instant).
                        // One carries on alone, and that one's verdict counts.
                        spawn(null);
                    } else if (!ramped && proven && !limited && !stop && fatal == null && task.ranges) {
                        ramped = true;
                        for (int i = 1; i < wanted; i++) spawn(null);
                    }
                    try {
                        lock.wait(250);
                    } catch (InterruptedException ignored) {
                    }
                }
                long now = System.nanoTime();
                double secs = (now - lastTime) / 1e9;
                if (secs >= 0.4) {
                    double inst = Math.max(0, received - lastBytes) / secs;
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
            List<Thread> all;
            synchronized (lock) {
                all = new ArrayList<>(workers);
            }
            for (Thread w : all) w.join();
            task.speed = 0;
            channel.force(true);

            if (fatal != null) throw fatal;
            if (stop) return;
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
            forget(first);
            if (raf != null) {
                try {
                    raf.getChannel().force(true);
                    raf.close();
                } catch (IOException ignored) {
                }
            }
            // A pause that gave up waiting for a hung connection may already have been followed by a resume:
            // then a newer Downloader runs this task, and this one must not touch its state on the way out.
            if (task.owner != this) return;
            task.speed = 0;
            if (task.state == Task.RUNNING) {
                if (!task.ranges && task.done() > 0 && !allComplete()) resetSegments();
                Log.add("PAUSED " + task.name + " at " + task.done());
                task.state = Task.PAUSED;
                task.note = "";
            }
            events.changed(task, true);
        }
    }

    /** Starts one connection thread. "adopted" is a connection that is already open at byte 0, or null. */
    private void spawn(final HttpURLConnection adopted) {
        synchronized (lock) {
            active++;
            Thread w = new Thread(new Runnable() {
                @Override
                public void run() {
                    boolean counted = false;
                    try {
                        counted = work(adopted);
                    } finally {
                        if (!counted) {
                            synchronized (lock) {
                                active--;
                                lock.notifyAll();
                            }
                        }
                    }
                }
            }, "vget-" + task.id + "-" + workers.size());
            workers.add(w);
            w.start();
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

    /**
     * First contact. Asks for the file from byte 0 the way a browser would, learns from the answer how big the
     * file is and whether the server can resume, carves the file into segments, and hands back the connection
     * still open, so the same request goes on to deliver the data.
     */
    private HttpURLConnection begin() throws IOException {
        task.note = "Checking the link";
        events.changed(task, false);
        HttpURLConnection c = firstContact();
        if (c == null) return null;
        boolean ok = false;
        try {
            Http.Info info = Http.describe(c);
            if (info.type.startsWith("text/html") && !info.attachment && !task.name.toLowerCase().matches(".*\\.(html?|xhtml)$")) {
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
            ok = true;
            return c;
        } finally {
            if (!ok) forget(c);
        }
    }

    private HttpURLConnection firstContact() throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 6 && !stop; attempt++) {
            HttpURLConnection c = null;
            try {
                c = Http.open(task, 0, -1);
                synchronized (open) {
                    open.add(c);
                }
                Http.check(c);
                return c;
            } catch (Http.Fatal f) {
                forget(c);
                throw f;
            } catch (Http.Busy b) {
                forget(c);
                last = b;
                task.note = "Server busy, waiting";
                pause(Math.max(b.waitSeconds, Math.min(15, 1 << attempt)) * 1000L);
            } catch (IOException e) {
                forget(c);
                last = e;
                Log.add("  no answer: " + e.getClass().getSimpleName() + " " + e.getMessage());
                pause(Math.min(15, 1 << attempt) * 1000L);
            }
        }
        if (stop) return null;
        throw new IOException(last == null ? "Couldn't reach the server" : friendly(last));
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

    /**
     * Picks a segment to go for: one nobody is on, or failing that the second half of the biggest one in progress.
     * This only "aims" at it. The segment is not this connection's until the server's answer has been checked
     * (see settle), and until then the connection reading the stretch before it may simply read on into it.
     * That is what lets a single allowed connection fetch the whole file while the others are being turned away.
     */
    private Task.Seg claim() {
        synchronized (lock) {
            synchronized (task.segs) {
                for (Task.Seg s : task.segs) {
                    if (!busy.contains(s) && !aimed.contains(s) && (s.end < 0 ? !streamDone : !s.complete())) {
                        aimed.add(s);
                        return s;
                    }
                }
                if (!task.ranges || limited) return null;
                Task.Seg big = null;
                for (Task.Seg s : task.segs) {
                    if (s.end >= 0 && (big == null || s.end - s.pos > big.end - big.pos)) big = s;
                }
                if (big == null || big.end - big.pos + 1 < MIN_SPLIT * 2) return null;
                long mid = big.pos + (big.end - big.pos + 1) / 2;
                Task.Seg half = new Task.Seg(mid, big.end, mid);
                big.end = mid - 1; // the connection on "big" sees the new end before its next write
                task.segs.add(half);
                aimed.add(half);
                return half;
            }
        }
    }

    /**
     * The connection for this segment has been checked and is about to read. Returns false if the segment is no
     * longer there to take: its neighbour read on into it while this connection was still opening. Call with
     * "lock" held.
     */
    private boolean settle(Task.Seg seg) {
        if (!aimed.remove(seg)) return false;
        synchronized (task.segs) {
            if (!task.segs.contains(seg)) return false;
        }
        busy.add(seg);
        return true;
    }

    private void release(Task.Seg s) {
        synchronized (lock) {
            busy.remove(s);
            aimed.remove(s);
        }
    }

    /**
     * A connection reached the end of its segment. If the stretch right after it is untouched and nobody is on
     * it, absorb it and keep reading the same response: no new request needed. Call with "lock" held.
     */
    private boolean extend(Task.Seg seg) {
        synchronized (task.segs) {
            for (Task.Seg next : task.segs) {
                if (next != seg && next.end >= 0 && next.start == seg.end + 1 && next.pos == next.start && !busy.contains(next)) {
                    seg.end = next.end;
                    task.segs.remove(next);
                    aimed.remove(next); // whoever was opening a connection for it will find it gone and look elsewhere
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A connection that has brought in nothing was turned away. If others are still at work it simply leaves:
     * the site allows fewer connections than we tried, which is not a reason to stop the download.
     */
    private boolean bowOut(Task.Seg seg, long before, String why) {
        synchronized (lock) {
            if (active > 1 && seg.pos == before) {
                active--; // decided and counted in one step, so two connections can't both think they are the last
                limited = true;
                lock.notifyAll();
                Log.add("  an extra connection was not allowed (" + why + "); " + active + " still going");
                return true;
            }
        }
        return false;
    }

    /** Returns true if it already took itself off the count of active connections. */
    private boolean work(HttpURLConnection adopted) {
        int failures = 0, refusals = 0;
        boolean delivered = false; // this connection thread has brought data in at some point
        while (!stop && fatal == null) {
            Task.Seg seg = claim();
            if (seg == null) {
                forget(adopted);
                return false;
            }
            long before = seg.pos;
            try {
                try {
                    fetch(seg, adopted);
                    failures = 0;
                } catch (Http.Fatal f) {
                    if (stop) return false;
                    if (bowOut(seg, before, f.getMessage())) return true;
                    if (proven && seg.pos == before && System.nanoTime() - lastGood < 30_000_000_000L && ++refusals <= 3) {
                        // Data was flowing seconds ago. The site may be counting connections that have only just
                        // closed; give it a moment before believing the refusal.
                        Log.add("  refused while alone (" + f.getMessage() + "); trying again shortly");
                        pause(1500L * refusals);
                    } else {
                        fatal = f;
                        closeConnections();
                        return false;
                    }
                } catch (Http.Busy b) {
                    if (stop) return false;
                    if (!delivered && bowOut(seg, before, b.getMessage())) return true;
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
                    // One that has never got through gives up its place after two tries. One that has delivered
                    // before keeps trying: when the network comes back, every connection picks up where it was.
                    if (!delivered && seg.pos == before && failures >= 2 && bowOut(seg, before, "no answer")) return true;
                    if (failures > 60) {
                        fatal = new Http.Fatal("The connection kept failing: " + friendly(e), false, false);
                        return false;
                    }
                    task.note = "Connection lost, retrying";
                    pause(Math.min(15, 1 << Math.min(failures - 1, 4)) * 1000L);
                }
            } finally {
                if (seg.pos > before) delivered = true;
                adopted = null; // an adopted connection is used once
                release(seg);
            }
        }
        forget(adopted);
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
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void fetch(Task.Seg seg, HttpURLConnection adopted) throws IOException {
        long from = seg.pos;
        boolean ranged = task.ranges;
        HttpURLConnection c = adopted;
        if (c == null) {
            // "From here to the end", even when this segment stops sooner: if the neighbouring stretch turns out
            // to be free, the same response can simply be read further.
            c = Http.open(task, ranged ? from : -1, -1);
            synchronized (open) {
                open.add(c);
            }
        }
        try {
            long promisedEnd = -1;
            if (adopted == null) {
                Http.check(c);
                int code = c.getResponseCode();
                if (ranged) {
                    if (code != 206) {
                        throw new Http.Fatal("The server stopped allowing resume, so the part already downloaded can't be continued safely", false, true);
                    }
                    long[] r = Http.contentRange(c.getHeaderField("Content-Range"));
                    if (r == null || r[0] != from) throw new Http.Fatal("The server sent a different part of the file than was asked for", false, true);
                    if (r[2] >= 0 && r[2] != task.total) throw new Http.Fatal("The file on the server changed size since this download started", false, true);
                    promisedEnd = r[1];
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
            } else if (ranged) {
                long[] r = Http.contentRange(c.getHeaderField("Content-Range"));
                if (r != null) promisedEnd = r[1];
            }
            synchronized (lock) {
                if (!settle(seg)) return; // the stretch was read by its neighbour in the meantime: nothing to do here
            }
            task.note = "";
            byte[] buf = new byte[BUFFER];
            try (InputStream in = c.getInputStream()) {
                while (!stop && fatal == null) {
                    if (seg.end >= 0 && seg.pos > seg.end) {
                        synchronized (lock) {
                            if (seg.pos > seg.end && !extend(seg)) return; // done, or another connection has the rest
                        }
                    }
                    int n = in.read(buf);
                    if (n < 0) break;
                    int off = 0;
                    while (off < n) {
                        synchronized (lock) {
                            // The next byte of the response always belongs at seg.pos. If this segment is full and the
                            // next stretch can't be absorbed, what is left of this read is someone else's to fetch.
                            if (seg.end >= 0 && seg.pos > seg.end && !extend(seg)) return;
                            long room = seg.end >= 0 ? seg.end - seg.pos + 1 : Long.MAX_VALUE;
                            int w = (int) Math.min(n - off, room);
                            ByteBuffer bb = ByteBuffer.wrap(buf, off, w);
                            long at = seg.pos;
                            while (bb.hasRemaining()) at += channel.write(bb, at);
                            seg.pos += w;
                            received += w;
                            off += w;
                            lastGood = System.nanoTime();
                            if (!proven) {
                                proven = true;
                                lock.notifyAll(); // the link works: time to try more connections
                            }
                        }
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
                // Some servers hand a big file out in slices and end each answer early. That is not a failure:
                // the next request picks up at the next slice.
                if (ranged && promisedEnd >= 0 && seg.pos == promisedEnd + 1 && seg.pos > from) return;
                throw new IOException("The connection closed early");
            }
        } finally {
            forget(c);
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
