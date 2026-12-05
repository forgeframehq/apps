package com.forgeframe.vantaget;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Runs the real download engine against a local web server that misbehaves on purpose: it drops connections,
 * swaps the file, forgets how to resume, expires links and limits connections. Every finished file is compared
 * byte for byte with what the server holds. Run with tests/run.sh.
 */
public final class EngineTest {
    static byte[] data;        // what /file serves
    static String etag = "\"v1\"", modified = "Mon, 01 Jan 2026 00:00:00 GMT";
    static volatile boolean ranges = true, expired, ignoreRangeNow, sendLength = true, wrongOffset;
    static volatile int dropEvery;         // close the connection after about this many bytes (0 = never)
    static final AtomicInteger dropsLeft = new AtomicInteger(-1); // how many more times to do that (-1 = always)
    static volatile int maxConnections;    // refuse beyond this many at once (0 = no limit)...
    static volatile int refuseWith = 503;  // ...with this answer: 503, 403, or 200 meaning "an HTML error page"
    static volatile int okLimit = -1;      // how many requests get the file at all (-1 = any number)
    static final AtomicInteger okAsked = new AtomicInteger();
    static volatile boolean blackout;      // the network is gone: everything in flight is cut and nothing is answered
    static volatile int sliceBytes;        // answer every ranged request with at most this many bytes (0 = all that was asked)
    static final AtomicInteger okAnswers = new AtomicInteger(), peak = new AtomicInteger();
    static volatile int delayMicros = 40;  // per 16 KB sent, so downloads last long enough to interrupt
    static volatile String extraHeader, extraValue;
    static final AtomicInteger live = new AtomicInteger(), hits = new AtomicInteger(), busyAnswers = new AtomicInteger();
    static int port;
    static File work;
    static int passed, failed;

    public static void main(String[] a) throws Exception {
        work = Files.createTempDirectory("vget-test").toFile();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/file", EngineTest::serve);
        server.createContext("/fresh", EngineTest::serve); // a second address for the same file
        server.createContext("/go", x -> {
            x.getResponseHeaders().add("Location", "/hop");
            x.sendResponseHeaders(302, -1);
            x.close();
        });
        server.createContext("/hop", x -> {
            x.getResponseHeaders().add("Location", "http://127.0.0.1:" + port + "/file");
            x.sendResponseHeaders(307, -1);
            x.close();
        });
        server.createContext("/page", x -> {
            byte[] b = "<html>countdown</html>".getBytes();
            x.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            x.sendResponseHeaders(200, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        server.start();
        port = server.getAddress().getPort();

        if (a.length > 0 && a[0].equals("stress")) {
            stress(a.length > 1 ? Integer.parseInt(a[1]) : 20);
            server.stop(0);
            System.out.println("\n" + passed + " passed, " + failed + " failed");
            System.exit(failed == 0 ? 0 : 1);
        }
        run("plain download, 4 connections", EngineTest::plain);
        run("connection drops every ~700 KB", EngineTest::flaky);
        run("pause, restart the app, resume", EngineTest::pauseResume);
        run("many quick pauses and resumes", EngineTest::manyPauses);
        run("app killed mid-download (saved state older than the file)", EngineTest::crash);
        run("file replaced on the server while paused", EngineTest::replaced);
        run("file changed size while paused", EngineTest::resized);
        run("server can't resume: a drop restarts from zero", EngineTest::noRanges);
        run("server can't resume: pause then resume restarts", EngineTest::noRangesPause);
        run("server stops honouring resume part way", EngineTest::rangeIgnored);
        run("server answers with the wrong part of the file", EngineTest::badOffset);
        run("link expires, a fresh link continues the same file", EngineTest::relink);
        run("fresh link to a different file is refused", EngineTest::relinkWrong);
        run("server allows only 2 connections", EngineTest::limited);
        run("site allows one connection and answers 403 to the rest", EngineTest::oneConnection);
        run("site allows one connection and answers the rest with an error page", EngineTest::oneConnectionPage);
        run("link that works exactly once", EngineTest::singleUse);
        run("link that works exactly once, on a server that can't resume", EngineTest::singleUseNoRanges);
        run("server hands the file out in 1 MB slices", EngineTest::slices);
        run("network gone for a few seconds mid-download", EngineTest::blackout);
        run("size not announced", EngineTest::unknownLength);
        run("redirects and a name from the server", EngineTest::redirect);
        run("a web page instead of a file", EngineTest::htmlPage);
        run("server checksum matches / does not match", EngineTest::digest);
        run("finished ZIP is checked", EngineTest::zip);
        run("part-file deleted while paused", EngineTest::partDeleted);
        run("two downloads of the same name", EngineTest::sameName);
        run("queue runs one at a time when told to", EngineTest::queue);

        server.stop(0);
        System.out.println("\n" + passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ the misbehaving server

    static void serve(HttpExchange x) throws IOException {
        hits.incrementAndGet();
        int now = live.incrementAndGet();
        try {
            if (blackout) return;
            if (expired && x.getRequestURI().getPath().equals("/file")) {
                x.sendResponseHeaders(403, -1);
                return;
            }
            peak.accumulateAndGet(now, Math::max);
            if (maxConnections > 0 && now > maxConnections) {
                busyAnswers.incrementAndGet();
                refuse(x, refuseWith);
                return;
            }
            if (okLimit >= 0 && okAsked.incrementAndGet() > okLimit) {
                busyAnswers.incrementAndGet();
                refuse(x, 403);
                return;
            }
            okAnswers.incrementAndGet();
            byte[] d = data;
            String range = x.getRequestHeaders().getFirst("Range");
            long from = 0, to = d.length - 1;
            boolean partial = false;
            if (ranges && !ignoreRangeNow && range != null && range.startsWith("bytes=")) {
                String[] p = range.substring(6).split("-", 2);
                from = Long.parseLong(p[0]);
                if (p.length > 1 && !p[1].isEmpty()) to = Math.min(to, Long.parseLong(p[1]));
                if (sliceBytes > 0) to = Math.min(to, from + sliceBytes - 1);
                if (from >= d.length) {
                    x.getResponseHeaders().add("Content-Range", "bytes */" + d.length);
                    x.sendResponseHeaders(416, -1);
                    return;
                }
                partial = true;
            }
            x.getResponseHeaders().add("ETag", etag);
            x.getResponseHeaders().add("Last-Modified", modified);
            x.getResponseHeaders().add("Content-Type", "application/octet-stream");
            if (extraHeader != null) x.getResponseHeaders().add(extraHeader, extraValue);
            long sendFrom = wrongOffset && partial && from > 0 ? from - 7 : from;
            if (partial) x.getResponseHeaders().add("Content-Range", "bytes " + sendFrom + "-" + to + "/" + d.length);
            long count = to - from + 1;
            x.sendResponseHeaders(partial ? 206 : 200, sendLength ? count : 0);
            OutputStream out = x.getResponseBody();
            boolean drop = dropEvery > 0 && (dropsLeft.get() < 0 || dropsLeft.getAndDecrement() > 0);
            int limit = drop ? dropEvery / 2 + new Random().nextInt(dropEvery) : Integer.MAX_VALUE;
            long sent = 0;
            while (sent < count) {
                if (blackout) return;
                int n = (int) Math.min(16384, count - sent);
                if (sent + n > limit) {
                    out.write(d, (int) (from + sent), (int) Math.max(0, limit - sent));
                    out.flush();
                    return; // closing without sending everything that was promised
                }
                out.write(d, (int) (from + sent), n);
                sent += n;
                if (delayMicros > 0) Thread.sleep(delayMicros / 1000, (delayMicros % 1000) * 1000);
            }
            out.close();
        } catch (IOException | InterruptedException e) {
            // the client hung up (pause): expected
        } finally {
            live.decrementAndGet();
            x.close();
        }
    }

    static void refuse(HttpExchange x, int how) throws IOException {
        if (how == 200) {
            byte[] b = "<html>Too many connections from your address</html>".getBytes();
            x.getResponseHeaders().add("Content-Type", "text/html");
            x.sendResponseHeaders(200, b.length);
            x.getResponseBody().write(b);
        } else {
            if (how == 503) x.getResponseHeaders().add("Retry-After", "0");
            x.sendResponseHeaders(how, -1);
        }
    }

    static void reset(int megabytes, long seed) {
        data = new byte[megabytes * 1024 * 1024 + 12345];
        new Random(seed).nextBytes(data);
        etag = "\"v" + seed + "\"";
        modified = "Mon, 01 Jan 2026 00:00:00 GMT";
        ranges = true;
        expired = false;
        ignoreRangeNow = false;
        sendLength = true;
        wrongOffset = false;
        dropEvery = 0;
        dropsLeft.set(-1);
        maxConnections = 0;
        refuseWith = 503;
        okLimit = -1;
        okAsked.set(0);
        blackout = false;
        sliceBytes = 0;
        delayMicros = 40;
        extraHeader = null;
        hits.set(0);
        busyAnswers.set(0);
        okAnswers.set(0);
        peak.set(0);
    }

    // ------------------------------------------------------------------ helpers

    interface Case {
        void run() throws Exception;
    }

    static void run(String name, Case c) {
        long t0 = System.currentTimeMillis();
        try {
            c.run();
            passed++;
            System.out.println("ok    " + name + "  (" + (System.currentTimeMillis() - t0) + " ms)");
        } catch (Throwable e) {
            failed++;
            System.out.println("FAIL  " + name + "\n      " + e);
            for (StackTraceElement s : e.getStackTrace()) {
                if (s.getClassName().contains("EngineTest")) {
                    System.out.println("      at " + s);
                    break;
                }
            }
        }
    }

    static int dirs;

    static File fresh(String what) {
        File d = new File(work, what + (dirs++));
        d.mkdirs();
        return d;
    }

    static String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    static Manager manager(File root) {
        return new Manager(new File(root, "state"));
    }

    static Task add(Manager m, File root, String path, int connections) {
        return m.add(url(path), "", new File(root, "out").getPath(), connections, "", "", "");
    }

    static void await(Task t, int state, int seconds) throws Exception {
        long until = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < until) {
            if (t.state == state) return;
            if (state != Task.FAILED && t.state == Task.FAILED) break;
            if (state != Task.DONE && t.state == Task.DONE) break;
            Thread.sleep(10);
        }
        throw new AssertionError("expected state " + state + " but it is " + t.state + " (" + t.error + ") at " + t.done() + " of " + t.total);
    }

    static void awaitBytes(Task t, long atLeast) throws Exception {
        long until = System.currentTimeMillis() + 20000;
        while (t.done() < atLeast && System.currentTimeMillis() < until && t.state != Task.DONE && t.state != Task.FAILED) Thread.sleep(2);
        if (t.done() < atLeast) throw new AssertionError("never reached " + atLeast + " bytes, state " + t.state + " " + t.error);
    }

    static void same(Task t) throws Exception {
        File f = t.finalFile();
        check(f.isFile(), "finished file is missing: " + f);
        check(!t.partFile().exists(), "the .vget file was left behind");
        check(f.length() == data.length, "length " + f.length() + " != " + data.length);
        check(Arrays.equals(sha(Files.readAllBytes(f.toPath())), sha(data)), "CONTENT DIFFERS FROM THE SERVER'S FILE");
    }

    static byte[] sha(byte[] b) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(b);
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static void noFile(Task t) {
        check(!t.finalFile().exists(), "a finished file exists although the download must not have completed");
    }

    // ------------------------------------------------------------------ the cases

    static void plain() throws Exception {
        reset(24, 1);
        delayMicros = 300;
        File r = fresh("plain");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        await(t, Task.DONE, 60);
        same(t);
        check(t.name.equals("file"), "name " + t.name);
        check(peak.get() >= 3, "expected several connections at once, the most seen together was " + peak.get());
    }

    static void flaky() throws Exception {
        reset(16, 2);
        dropEvery = 700_000;
        File r = fresh("flaky");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        await(t, Task.DONE, 120);
        same(t);
        check(hits.get() > 15, "the server should have been asked many times, saw " + hits.get());
    }

    static void pauseResume() throws Exception {
        reset(24, 3);
        delayMicros = 300;
        File r = fresh("pause");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 3_000_000);
        m.pause(t.id);
        check(t.state == Task.PAUSED, "state after pause " + t.state);
        long kept = t.done();
        check(kept > 0 && kept < data.length, "paused at " + kept);
        // A new Manager reading the saved state is what the app does after being closed and reopened.
        Manager again = manager(r);
        Task t2 = again.find(t.id);
        check(t2 != null && t2.state == Task.PAUSED, "saved state was not read back");
        check(t2.done() == kept, "saved progress " + t2.done() + " != " + kept);
        hits.set(0);
        delayMicros = 20;
        again.resume(t2.id);
        await(t2, Task.DONE, 60);
        same(t2);
    }

    static void manyPauses() throws Exception {
        reset(12, 4);
        delayMicros = 200;
        File r = fresh("many");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 8);
        Random rnd = new Random(9);
        for (int i = 0; i < 25 && t.state != Task.DONE; i++) {
            Thread.sleep(20 + rnd.nextInt(120));
            m.pause(t.id);
            if (t.state == Task.DONE) break;
            check(t.state == Task.PAUSED, "state " + t.state + " " + t.error);
            m.resume(t.id);
        }
        delayMicros = 0;
        await(t, Task.DONE, 60);
        same(t);
    }

    static void crash() throws Exception {
        reset(40, 5);
        delayMicros = 6000;
        File r = fresh("crash");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 3_000_000);
        Thread.sleep(2400); // let at least one periodic save happen
        check(t.state == Task.RUNNING, "the download ended before the crash could be staged: " + t.state);
        // Snapshot as a power cut would leave things: the state file first, the data file a moment later.
        File r2 = fresh("crashcopy");
        new File(r2, "state").mkdirs();
        new File(r2, "out").mkdirs();
        Files.copy(new File(r, "state/" + t.id + ".task").toPath(), new File(r2, "state/" + t.id + ".task").toPath());
        Files.copy(t.partFile().toPath(), new File(r2, "out/" + t.partFile().getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
        m.pause(t.id);
        String saved = new String(Files.readAllBytes(new File(r2, "state/" + t.id + ".task").toPath()));
        Files.write(new File(r2, "state/" + t.id + ".task").toPath(), saved.replace(new File(r, "out").getPath(), new File(r2, "out").getPath()).getBytes());
        Manager after = manager(r2);
        Task t2 = after.find(t.id);
        check(t2 != null && t2.state == Task.QUEUED, "a download that was running should be queued after a crash, is " + (t2 == null ? "missing" : t2.state));
        check(t2.done() > 1_000_000, "crash snapshot had saved progress of only " + t2.done());
        delayMicros = 0;
        after.pump();
        await(t2, Task.DONE, 60);
        same(t2);
    }

    static void replaced() throws Exception {
        reset(16, 6);
        delayMicros = 300;
        File r = fresh("replaced");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 2_000_000);
        m.pause(t.id);
        new Random(66).nextBytes(data); // same size, different bytes
        etag = "\"other\"";
        modified = "Tue, 02 Jan 2026 00:00:00 GMT";
        m.resume(t.id);
        await(t, Task.FAILED, 30);
        check(t.changed, "should be marked as changed: " + t.error);
        noFile(t);
        // Restart downloads the new file cleanly.
        delayMicros = 0;
        m.restart(t.id);
        await(t, Task.DONE, 60);
        same(t);
    }

    static void resized() throws Exception {
        reset(16, 7);
        delayMicros = 300;
        File r = fresh("resized");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 2_000_000);
        m.pause(t.id);
        data = Arrays.copyOf(data, data.length - 1000);
        m.resume(t.id);
        await(t, Task.FAILED, 30);
        check(t.changed, "should be marked as changed: " + t.error);
        noFile(t);
    }

    static void noRanges() throws Exception {
        reset(8, 8);
        ranges = false;
        dropEvery = 5_000_000;
        dropsLeft.set(3);
        File r = fresh("noranges");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        await(t, Task.DONE, 120);
        same(t);
        check(!t.ranges, "should have noticed the server can't resume");
        check(hits.get() >= 4, "expected failed tries and then a good one, saw " + hits.get() + " requests");

        // A server that can't resume and never gets through must give up with a clear reason, not loop for ever.
        reset(8, 88);
        ranges = false;
        dropEvery = 400_000;
        File r2 = fresh("norangesnever");
        Manager m2 = manager(r2);
        Task t2 = add(m2, r2, "/file", 4);
        await(t2, Task.FAILED, 240);
        check(t2.error.contains("can't resume"), t2.error);
        noFile(t2);
    }

    static void noRangesPause() throws Exception {
        reset(8, 9);
        ranges = false;
        delayMicros = 400;
        File r = fresh("norangespause");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 1_500_000);
        m.pause(t.id);
        check(t.done() == 0, "a download that can't resume must not keep progress, has " + t.done());
        delayMicros = 0;
        m.resume(t.id);
        await(t, Task.DONE, 60);
        same(t);
    }

    static void rangeIgnored() throws Exception {
        reset(16, 10);
        delayMicros = 300;
        File r = fresh("ignored");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 2_000_000);
        m.pause(t.id);
        ignoreRangeNow = true; // now answers 200 with the whole file, whatever is asked
        m.resume(t.id);
        await(t, Task.FAILED, 30);
        check(t.changed, "should refuse to continue: " + t.error);
        noFile(t);
    }

    static void badOffset() throws Exception {
        reset(16, 11);
        delayMicros = 300;
        File r = fresh("offset");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 1);
        awaitBytes(t, 2_000_000);
        m.pause(t.id);
        wrongOffset = true;
        m.resume(t.id);
        await(t, Task.FAILED, 30);
        noFile(t);
    }

    static void relink() throws Exception {
        reset(16, 12);
        delayMicros = 300;
        File r = fresh("relink");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 2_000_000);
        m.pause(t.id);
        long kept = t.done();
        expired = true;
        m.resume(t.id);
        await(t, Task.FAILED, 30);
        check(t.needsLink, "should ask for a fresh link: " + t.error);
        check(t.done() >= kept, "progress was thrown away");
        delayMicros = 0;
        hits.set(0);
        String problem = m.relink(t.id, url("/fresh"));
        check(problem == null, "fresh link refused: " + problem);
        await(t, Task.DONE, 60);
        same(t);
    }

    static void relinkWrong() throws Exception {
        reset(16, 13);
        delayMicros = 300;
        File r = fresh("relinkwrong");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 2_000_000);
        m.pause(t.id);
        byte[] original = data;
        data = Arrays.copyOf(data, data.length + 5);
        String problem = m.relink(t.id, url("/fresh"));
        check(problem != null && problem.contains("different file"), "a different file was accepted: " + problem);
        check(m.relink(t.id, url("/page")) != null, "a web page was accepted as the file");
        data = original;
    }

    static void limited() throws Exception {
        reset(16, 14);
        maxConnections = 2;
        delayMicros = 60;
        File r = fresh("limited");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 8);
        await(t, Task.DONE, 120);
        same(t);
        check(busyAnswers.get() > 0, "the limit was never hit, so this proved nothing");
    }

    static void oneConnection() throws Exception {
        reset(16, 30);
        maxConnections = 1;
        refuseWith = 403;
        delayMicros = 1000;
        File r = fresh("one403");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 8);
        await(t, Task.DONE, 120);
        same(t);
        check(busyAnswers.get() > 0, "the limit was never hit, so this proved nothing");
        check(okAnswers.get() == 1, "the one allowed connection should have read the whole file in a single request, but " + okAnswers.get() + " requests were served");
    }

    static void oneConnectionPage() throws Exception {
        reset(16, 31);
        maxConnections = 1;
        refuseWith = 200;
        delayMicros = 1000;
        File r = fresh("onepage");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 8);
        await(t, Task.DONE, 120);
        same(t);
        check(busyAnswers.get() > 0, "the limit was never hit, so this proved nothing");
    }

    static void singleUse() throws Exception {
        reset(16, 32);
        okLimit = 1;
        delayMicros = 1000;
        File r = fresh("once");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 8);
        await(t, Task.DONE, 120);
        same(t);
        check(okAnswers.get() == 1, "served " + okAnswers.get() + " requests");
        check(busyAnswers.get() > 0, "no second request was ever refused, so this proved nothing");
    }

    static void singleUseNoRanges() throws Exception {
        reset(8, 33);
        okLimit = 1;
        ranges = false;
        File r = fresh("oncenoranges");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 8);
        await(t, Task.DONE, 60);
        same(t);
        check(hits.get() == 1, "a server that can't resume should have been asked exactly once, was asked " + hits.get() + " times");
    }

    static void slices() throws Exception {
        reset(12, 34);
        sliceBytes = 1024 * 1024;
        File r = fresh("slices");
        Manager m = manager(r);
        long t0 = System.currentTimeMillis();
        Task t = add(m, r, "/file", 4);
        await(t, Task.DONE, 60);
        same(t);
        check(okAnswers.get() >= 12, "expected a request per slice, saw " + okAnswers.get());
        check(System.currentTimeMillis() - t0 < 8000, "slices were treated as failures and waited on: took " + (System.currentTimeMillis() - t0) + " ms");
    }

    /** Wi-Fi drops out and comes back: every connection should pick up again, not just one of them. */
    static void blackout() throws Exception {
        reset(40, 35);
        delayMicros = 3000;
        File r = fresh("blackout");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 4_000_000);
        check(peak.get() >= 3, "it should have been on several connections before the cut, was on " + peak.get());
        long had = t.done();
        blackout = true;         // everything is cut off at once...
        Thread.sleep(3500);      // ...for a few seconds
        check(t.state == Task.RUNNING, "a short outage should not stop the download: " + t.state + " " + t.error);
        blackout = false;
        peak.set(0);
        check(t.done() >= had, "progress went backwards during the outage");
        delayMicros = 600;
        await(t, Task.DONE, 120);
        same(t);
        check(peak.get() >= 3, "after the network came back only " + peak.get() + " connection(s) carried on");
    }

    /** The timing-sensitive cases again and again at random sizes and speeds, to shake out races. */
    static void stress(int rounds) {
        final Random rnd = new Random(1234);
        for (int i = 0; i < rounds; i++) {
            final int mb = 5 + rnd.nextInt(28), delay = rnd.nextInt(4) == 0 ? 0 : rnd.nextInt(600), conns = 2 + rnd.nextInt(15);
            final int kind = i % 6;
            final String[] names = {"one connection (403)", "one connection (page)", "works once", "limit of 2 (503)", "pauses", "drops"};
            run("stress " + i + ": " + names[kind] + ", " + mb + " MB, " + conns + " connections, delay " + delay, () -> {
                reset(mb, 1000 + rnd.nextInt(100000));
                delayMicros = delay;
                File r = fresh("stress");
                Manager m = manager(r);
                if (kind == 0 || kind == 1) {
                    maxConnections = 1;
                    refuseWith = kind == 0 ? 403 : 200;
                } else if (kind == 2) {
                    okLimit = 1;
                } else if (kind == 3) {
                    maxConnections = 2;
                } else if (kind == 5) {
                    dropEvery = 300_000 + rnd.nextInt(3_000_000);
                }
                Task t = add(m, r, "/file", conns);
                if (kind == 4) {
                    for (int k = 0; k < 12 && t.state != Task.DONE; k++) {
                        Thread.sleep(rnd.nextInt(60));
                        m.pause(t.id);
                        if (t.state == Task.DONE) break;
                        check(t.state == Task.PAUSED, "state " + t.state + " " + t.error);
                        m.resume(t.id);
                    }
                }
                await(t, Task.DONE, 180);
                same(t);
            });
        }
    }

    static void unknownLength() throws Exception {
        reset(6, 15);
        ranges = false;
        sendLength = false;
        File r = fresh("unknown");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        await(t, Task.DONE, 60);
        same(t);
    }

    static void redirect() throws Exception {
        reset(6, 16);
        extraHeader = "Content-Disposition";
        extraValue = "attachment; filename=\"Ubuntu 24.04 (final).iso\"";
        File r = fresh("redirect");
        Manager m = manager(r);
        Task t = add(m, r, "/go", 4);
        await(t, Task.DONE, 60);
        same(t);
        check(t.name.equals("Ubuntu 24.04 (final).iso"), "name from the server: " + t.name);
        check(Http.fileName("attachment; filename*=UTF-8''na%C3%AFve%20file.zip", "/x").equals("naïve file.zip"), "encoded name");
        check(Http.fileName(null, "/a/b/My%20Game.iso").equals("My Game.iso"), "name from the address");
        check(Http.fileName(null, "/").equals("download"), "fallback name");
        check(Http.fileName("attachment; filename=\"../../etc/passwd\"", "/x").equals("_.._etc_passwd"), "unsafe name: " + Http.fileName("attachment; filename=\"../../etc/passwd\"", "/x"));
    }

    static void htmlPage() throws Exception {
        reset(1, 17);
        File r = fresh("html");
        Manager m = manager(r);
        Task t = add(m, r, "/page", 4);
        await(t, Task.FAILED, 30);
        check(t.error.contains("web page"), t.error);
        check(!new File(r, "out/page").exists() && !new File(r, "out/page.vget").exists(), "a file was created for a web page");
    }

    static void digest() throws Exception {
        reset(6, 18);
        extraHeader = "x-goog-hash";
        extraValue = "crc32c=AAAAAA==,md5=" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(data));
        File r = fresh("digest");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        await(t, Task.DONE, 60);
        same(t);
        check(t.note.contains("checksum"), "note: " + t.note);

        extraHeader = "Repr-Digest";
        extraValue = "sha-256=:" + Base64.getEncoder().encodeToString(sha(new byte[]{1, 2, 3})) + ":";
        File r2 = fresh("digestbad");
        Manager m2 = manager(r2);
        Task t2 = add(m2, r2, "/file", 4);
        await(t2, Task.FAILED, 60);
        check(t2.error.contains("checksum"), t2.error);
        noFile(t2);
    }

    static void zip() throws Exception {
        reset(1, 19);
        File z = new File(work, "sample.zip");
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(z))) {
            byte[] junk = new byte[3_000_000];
            new Random(1).nextBytes(junk);
            for (int i = 0; i < 3; i++) {
                out.putNextEntry(new ZipEntry("file" + i + ".bin"));
                out.write(junk);
                out.closeEntry();
            }
        }
        data = Files.readAllBytes(z.toPath());
        extraHeader = "Content-Disposition";
        extraValue = "attachment; filename=pack.zip";
        dropEvery = 900_000;
        File r = fresh("zip");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        await(t, Task.DONE, 120);
        same(t);
        check(t.note.equals("ZIP checked: 3 files inside"), "note: " + t.note);
    }

    static void partDeleted() throws Exception {
        reset(12, 20);
        delayMicros = 300;
        File r = fresh("partgone");
        Manager m = manager(r);
        Task t = add(m, r, "/file", 4);
        awaitBytes(t, 2_000_000);
        m.pause(t.id);
        check(t.partFile().delete(), "couldn't delete the part file");
        delayMicros = 0;
        m.resume(t.id);
        await(t, Task.DONE, 60);
        same(t);
    }

    static void sameName() throws Exception {
        reset(5, 21);
        File r = fresh("samename");
        Manager m = manager(r);
        Task a = add(m, r, "/file", 2);
        Task b = add(m, r, "/file", 2);
        await(a, Task.DONE, 60);
        await(b, Task.DONE, 60);
        check(!a.name.equals(b.name), "both downloads were given the name " + a.name);
        same(a);
        same(b);
    }

    static void queue() throws Exception {
        reset(6, 22);
        delayMicros = 150;
        File r = fresh("queue");
        Manager m = manager(r);
        m.maxActive = 1;
        Task a = add(m, r, "/file", 2);
        Task b = add(m, r, "/file", 2);
        Task c = add(m, r, "/file", 2);
        awaitBytes(a, 500_000);
        check(b.state == Task.QUEUED && c.state == Task.QUEUED, "others should wait their turn: " + b.state + " " + c.state);
        delayMicros = 0;
        await(c, Task.DONE, 120);
        check(a.state == Task.DONE && b.state == Task.DONE, "queue stalled: " + a.state + " " + b.state);
        same(a);
        same(b);
        same(c);
        check(!m.busy(), "manager still thinks it is busy");
    }
}
