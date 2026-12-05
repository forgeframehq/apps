package com.forgeframe.vantaget;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * One download and everything needed to carry it on after a pause, a crash or a reboot. Plain Java (no
 * Android), saved as key=value lines so it can be read back by eye.
 */
final class Task {
    static final int QUEUED = 0, RUNNING = 1, PAUSED = 2, FAILED = 3, DONE = 4;

    /** A stretch of the file fetched by one connection. "end" is the last byte, or -1 if the size is unknown. */
    static final class Seg {
        long start;
        volatile long end;
        volatile long pos;

        Seg(long start, long end, long pos) {
            this.start = start;
            this.end = end;
            this.pos = pos;
        }

        boolean complete() {
            return end >= 0 && pos > end;
        }
    }

    String id = "";
    String url = "";
    String name = "";
    String dir = "";
    /** What the server said identifies this exact file. Checked on every resume. */
    String etag = "", lastModified = "";
    String cookie = "", referer = "", userAgent = "";
    /** A checksum the server published for the whole file, if any ("md5" or "sha-256", then base64). */
    String digestAlgo = "", digestValue = "";
    String error = "";
    /** FAILED because the address stopped working: a fresh link to the same file can carry on. */
    boolean needsLink;
    /** FAILED because the server's file is no longer the one that was started. */
    boolean changed;
    long total = -1;
    long created;
    long finished;
    boolean ranges;
    volatile int state = QUEUED;
    int connections = 4;
    final List<Seg> segs = new ArrayList<>();

    // Not saved: live figures for the screen, and which Downloader is in charge of this task right now.
    volatile Object owner;
    volatile long speed;
    volatile String note = "";

    long done() {
        long d = 0;
        synchronized (segs) {
            for (Seg s : segs) d += s.pos - s.start;
        }
        return d;
    }

    File partFile() {
        return new File(dir, name + ".vget");
    }

    File finalFile() {
        return new File(dir, name);
    }

    String save() {
        StringBuilder b = new StringBuilder();
        put(b, "id", id);
        put(b, "url", url);
        put(b, "name", name);
        put(b, "dir", dir);
        put(b, "etag", etag);
        put(b, "lastModified", lastModified);
        put(b, "cookie", cookie);
        put(b, "referer", referer);
        put(b, "userAgent", userAgent);
        put(b, "digestAlgo", digestAlgo);
        put(b, "digestValue", digestValue);
        put(b, "error", error);
        put(b, "needsLink", String.valueOf(needsLink));
        put(b, "changed", String.valueOf(changed));
        put(b, "total", String.valueOf(total));
        put(b, "created", String.valueOf(created));
        put(b, "finished", String.valueOf(finished));
        put(b, "ranges", String.valueOf(ranges));
        put(b, "state", String.valueOf(state));
        put(b, "connections", String.valueOf(connections));
        StringBuilder s = new StringBuilder();
        synchronized (segs) {
            for (Seg g : segs) s.append(g.start).append(':').append(g.end).append(':').append(g.pos).append(';');
        }
        put(b, "segs", s.toString());
        return b.toString();
    }

    private static void put(StringBuilder b, String k, String v) {
        b.append(k).append('=').append(v == null ? "" : v.replace("\\", "\\\\").replace("\n", "\\n")).append('\n');
    }

    static Task load(String text) {
        Task t = new Task();
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq);
            String v = line.substring(eq + 1).replace("\\n", "\n").replace("\\\\", "\\");
            try {
                switch (k) {
                    case "id": t.id = v; break;
                    case "url": t.url = v; break;
                    case "name": t.name = v; break;
                    case "dir": t.dir = v; break;
                    case "etag": t.etag = v; break;
                    case "lastModified": t.lastModified = v; break;
                    case "cookie": t.cookie = v; break;
                    case "referer": t.referer = v; break;
                    case "userAgent": t.userAgent = v; break;
                    case "digestAlgo": t.digestAlgo = v; break;
                    case "digestValue": t.digestValue = v; break;
                    case "error": t.error = v; break;
                    case "needsLink": t.needsLink = Boolean.parseBoolean(v); break;
                    case "changed": t.changed = Boolean.parseBoolean(v); break;
                    case "total": t.total = Long.parseLong(v); break;
                    case "created": t.created = Long.parseLong(v); break;
                    case "finished": t.finished = Long.parseLong(v); break;
                    case "ranges": t.ranges = Boolean.parseBoolean(v); break;
                    case "state": t.state = Integer.parseInt(v); break;
                    case "connections": t.connections = Integer.parseInt(v); break;
                    case "segs":
                        for (String g : v.split(";")) {
                            String[] p = g.split(":");
                            if (p.length == 3) t.segs.add(new Seg(Long.parseLong(p[0]), Long.parseLong(p[1]), Long.parseLong(p[2])));
                        }
                        break;
                    default:
                        break;
                }
            } catch (NumberFormatException ignored) {
                // a damaged line: leave the default
            }
        }
        return t.id.isEmpty() || t.url.isEmpty() ? null : t;
    }
}
