package com.forgeframe.vantazip;

import net.sf.sevenzipjbinding.ExtractAskMode;
import net.sf.sevenzipjbinding.ExtractOperationResult;
import net.sf.sevenzipjbinding.IArchiveExtractCallback;
import net.sf.sevenzipjbinding.IArchiveOpenCallback;
import net.sf.sevenzipjbinding.IArchiveOpenVolumeCallback;
import net.sf.sevenzipjbinding.ICryptoGetTextPassword;
import net.sf.sevenzipjbinding.IInArchive;
import net.sf.sevenzipjbinding.IInStream;
import net.sf.sevenzipjbinding.ISequentialOutStream;
import net.sf.sevenzipjbinding.PropID;
import net.sf.sevenzipjbinding.SevenZip;
import net.sf.sevenzipjbinding.SevenZipException;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One open archive: its list of entries as a folder tree, and extract / test on top of the 7-Zip engine.
 * Never overwrites: a file that already exists gets "name (2)".
 */
final class Archive implements Closeable {

    static final class Entry {
        int index;
        String path = "";
        boolean dir;
        boolean encrypted;
        long size;
        long time;
    }

    /** A row in the archive browser: a real entry, or a folder that only exists as part of a path. */
    static final class Node {
        String name = "";
        String path = "";
        boolean dir;
        Entry entry;
        long size;
        int count;
    }

    interface Listener {
        void progress(long done, long total, String current);
    }

    static final class Result {
        int files;
        int failed;
        boolean wrongPassword;
        String firstFailed;
    }

    static final class NeedPassword extends Exception {
    }

    static final class Cancelled extends Exception {
    }

    final List<Entry> entries = new ArrayList<>();
    String format = "";
    long totalSize;
    int fileCount;
    boolean hasEncrypted;

    private final Map<String, List<Node>> kids = new HashMap<>();
    private final Map<String, Node> dirs = new HashMap<>();
    private final List<Closeable> streams = new ArrayList<>();
    private IInArchive in;
    private File temp;

    private Archive() {
    }

    // ------------------------------------------------------------------ opening

    /**
     * Opens from a file (which also finds the other pieces of a split archive) or from an already open
     * channel. A .tar.gz / .tar.xz / .tgz is unwrapped so its real contents show, not one inner .tar.
     */
    static Archive open(File file, FileChannel channel, Closeable keep, String name, String password, File cacheDir)
            throws Exception {
        Archive a;
        try {
            a = openRaw(file, channel, password);
        } catch (Exception | Error e) {
            quiet(channel);
            quiet(keep);
            throw e;
        }
        if (channel != null) a.streams.add(channel);
        if (keep != null) a.streams.add(keep);
        if (a.entries.size() != 1 || a.entries.get(0).dir) return a;

        String f = a.format.toLowerCase(Locale.US);
        boolean wrapper = f.contains("gzip") || f.contains("bzip2") || f.equals("xz") || f.equals("z") || f.contains("lzma");
        String inner = a.entries.get(0).path.toLowerCase(Locale.US);
        String outer = name.toLowerCase(Locale.US);
        if (!wrapper || !(inner.endsWith(".tar") || outer.matches(".*\\.(tgz|tbz2?|txz|tar\\.[a-z0-9]+)$"))) return a;

        File tmp = new File(cacheDir, "unwrap-" + System.nanoTime() + ".tar");
        try {
            a.extractOne(a.entries.get(0), tmp, password, null, new AtomicBoolean());
            Archive b = openRaw(tmp, null, null);
            b.temp = tmp;
            b.format = "TAR + " + a.format;
            a.close();
            return b;
        } catch (Exception e) {
            tmp.delete();
            return a; // show the single inner file instead
        }
    }

    private static Archive openRaw(File file, FileChannel channel, String password) throws Exception {
        Archive a = new Archive();
        Opener cb = new Opener(a, file, password);
        try {
            IInStream stream;
            if (file != null && file.getName().matches(".*\\.001$")) {
                MultiPartInStream m = new MultiPartInStream(file);
                a.streams.add(m);
                stream = m;
            } else {
                FileChannel ch = channel != null ? channel : new RandomAccessFile(file, "r").getChannel();
                if (channel == null) a.streams.add(ch);
                stream = new ChannelInStream(ch);
            }
            a.in = SevenZip.openInArchive(null, stream, cb);
            a.read(file);
        } catch (Exception e) {
            a.close();
            if (cb.asked) throw new NeedPassword();
            throw e;
        }
        return a;
    }

    private void read(File file) throws SevenZipException {
        format = String.valueOf(in.getArchiveFormat().getMethodName());
        int n = in.getNumberOfItems();
        for (int i = 0; i < n; i++) {
            Entry e = new Entry();
            e.index = i;
            Object path = in.getProperty(i, PropID.PATH);
            e.path = clean(path == null ? "" : path.toString());
            e.dir = Boolean.TRUE.equals(in.getProperty(i, PropID.IS_FOLDER));
            e.encrypted = Boolean.TRUE.equals(in.getProperty(i, PropID.ENCRYPTED));
            Object size = in.getProperty(i, PropID.SIZE);
            e.size = size instanceof Number ? ((Number) size).longValue() : 0;
            Object time = in.getProperty(i, PropID.LAST_MODIFICATION_TIME);
            e.time = time instanceof Date ? ((Date) time).getTime() : 0;
            if (e.path.isEmpty()) {
                // .gz, .bz2 and .xz hold one nameless file: call it the archive's name without the ending.
                String base = file == null ? "file" : file.getName();
                int dot = base.lastIndexOf('.');
                e.path = Files.safe(dot > 0 ? base.substring(0, dot) : base);
            }
            entries.add(e);
            if (!e.dir) {
                fileCount++;
                totalSize += e.size;
                hasEncrypted |= e.encrypted;
            }
        }
        buildTree();
    }

    private static String clean(String path) {
        String p = path.replace('\\', '/');
        StringBuilder b = new StringBuilder();
        for (String seg : p.split("/")) {
            if (seg.isEmpty() || seg.equals(".") || seg.equals("..")) continue;
            if (b.length() > 0) b.append('/');
            b.append(seg);
        }
        return b.toString();
    }

    private static String parentOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    private static String nameOf(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    // ------------------------------------------------------------------ the folder tree

    private void buildTree() {
        kids.put("", new ArrayList<Node>());
        for (Entry e : entries) {
            if (e.dir) {
                dirNode(e.path).entry = e;
                continue;
            }
            String parent = parentOf(e.path);
            if (!parent.isEmpty()) dirNode(parent);
            Node n = new Node();
            n.name = nameOf(e.path);
            n.path = e.path;
            n.entry = e;
            n.size = e.size;
            kids.get(parent).add(n);
            for (String p = parent; !p.isEmpty(); p = parentOf(p)) {
                Node d = dirs.get(p);
                d.size += e.size;
                d.count++;
            }
        }
        for (List<Node> list : kids.values()) {
            Collections.sort(list, (x, y) -> x.dir != y.dir ? (x.dir ? -1 : 1) : x.name.compareToIgnoreCase(y.name));
        }
    }

    private Node dirNode(String path) {
        Node n = dirs.get(path);
        if (n != null) return n;
        n = new Node();
        n.dir = true;
        n.path = path;
        n.name = nameOf(path);
        dirs.put(path, n);
        kids.put(path, new ArrayList<Node>());
        String parent = parentOf(path);
        if (!parent.isEmpty()) dirNode(parent);
        kids.get(parent).add(n);
        return n;
    }

    List<Node> children(String dir) {
        List<Node> list = kids.get(dir);
        return list != null ? list : new ArrayList<Node>();
    }

    /** Every file and folder whose name contains the text, wherever it is in the archive. */
    List<Node> search(String text, int limit) {
        String q = text.toLowerCase(Locale.US);
        List<Node> out = new ArrayList<>();
        for (List<Node> list : kids.values()) {
            for (Node n : list) {
                if (n.name.toLowerCase(Locale.US).contains(q)) {
                    out.add(n);
                    if (out.size() >= limit) return out;
                }
            }
        }
        Collections.sort(out, (x, y) -> x.name.compareToIgnoreCase(y.name));
        return out;
    }

    /** The one file or folder at the top, if the archive has exactly one; otherwise null. */
    String singleRoot() {
        List<Node> top = children("");
        return top.size() == 1 ? top.get(0).name : null;
    }

    /** The entries behind a selection: a picked folder means everything under it. */
    List<Entry> expand(Collection<Node> picked) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            for (Node n : picked) {
                if (e.path.equals(n.path) || (n.dir && e.path.startsWith(n.path + "/"))) {
                    out.add(e);
                    break;
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ extracting

    /**
     * Extracts the given entries (null for all) under dest. "strip" is the folder being looked at inside the
     * archive, removed from the front of each path so a picked file lands directly in dest.
     */
    Result extract(List<Entry> which, File dest, String strip, String password, Listener l, AtomicBoolean cancel)
            throws Exception {
        Job job = new Job(dest, strip, null, false, password, l, cancel);
        return run(which, false, job);
    }

    /** Reads every file and checks it against its checksum without writing anything. */
    Result test(String password, Listener l, AtomicBoolean cancel) throws Exception {
        return run(null, true, new Job(null, "", null, true, password, l, cancel));
    }

    /** Extracts one entry to exactly this file (used for previews and for unwrapping .tar.gz). */
    Result extractOne(Entry e, File out, String password, Listener l, AtomicBoolean cancel) throws Exception {
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        return run(Collections.singletonList(e), false, new Job(null, "", out, false, password, l, cancel));
    }

    private Result run(List<Entry> which, boolean test, Job job) throws Exception {
        int[] indices = null;
        if (which != null) {
            indices = new int[which.size()];
            for (int i = 0; i < indices.length; i++) indices[i] = which.get(i).index;
            Arrays.sort(indices);
        }
        try {
            in.extract(indices, test, job);
        } catch (SevenZipException e) {
            job.finish(false);
            if (job.cancel.get()) throw new Cancelled();
            if (job.ioError != null) throw new IOException(job.ioError);
            if (hasEncrypted && job.result.files == 0) {
                job.result.wrongPassword = true;
                return job.result;
            }
            throw e;
        }
        job.finish(true);
        if (job.cancel.get()) throw new Cancelled();
        return job.result;
    }

    private final class Job implements IArchiveExtractCallback, ICryptoGetTextPassword {
        final File dest, single;
        final String strip, password;
        final boolean test;
        final Listener listener;
        final AtomicBoolean cancel;
        final Result result = new Result();
        String ioError;
        private Entry current;
        private File currentFile;
        private OutputStream out;
        private long total, lastTick;

        Job(File dest, String strip, File single, boolean test, String password, Listener l, AtomicBoolean cancel) {
            this.dest = dest;
            this.strip = strip == null ? "" : strip;
            this.single = single;
            this.test = test;
            this.password = password;
            this.listener = l;
            this.cancel = cancel;
        }

        private File target(Entry e) {
            if (single != null) return single;
            String rel = e.path;
            if (!strip.isEmpty()) {
                if (rel.startsWith(strip + "/")) rel = rel.substring(strip.length() + 1);
                else if (rel.equals(strip)) return null;
            }
            File f = dest;
            for (String seg : rel.split("/")) {
                if (!seg.isEmpty()) f = new File(f, Files.safe(seg));
            }
            return f;
        }

        @Override
        public ISequentialOutStream getStream(int index, ExtractAskMode mode) throws SevenZipException {
            finish(false);
            if (cancel.get()) throw new SevenZipException("Cancelled");
            current = entries.get(index);
            if (test || mode != ExtractAskMode.EXTRACT) return null;
            File f = target(current);
            if (f == null) return null;
            if (current.dir) {
                f.mkdirs();
                return null;
            }
            try {
                File parent = f.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
                    throw new IOException("can't create folder " + parent.getName());
                }
                if (single == null) f = Files.unique(f);
                out = new FileOutputStream(f);
                currentFile = f;
            } catch (IOException e) {
                ioError = "Can't write " + f.getName() + ": " + e.getMessage();
                throw new SevenZipException(ioError);
            }
            return new ISequentialOutStream() {
                @Override
                public int write(byte[] data) throws SevenZipException {
                    if (cancel.get()) throw new SevenZipException("Cancelled");
                    try {
                        out.write(data);
                    } catch (IOException e) {
                        ioError = "Can't write " + currentFile.getName() + ": " + e.getMessage();
                        throw new SevenZipException(ioError);
                    }
                    return data.length;
                }
            };
        }

        @Override
        public void prepareOperation(ExtractAskMode mode) {
        }

        @Override
        public void setOperationResult(ExtractOperationResult r) throws SevenZipException {
            boolean ok = r == ExtractOperationResult.OK;
            if (current != null && !current.dir) {
                if (ok) {
                    result.files++;
                } else {
                    result.failed++;
                    if (result.firstFailed == null) result.firstFailed = nameOf(current.path);
                    String kind = String.valueOf(r);
                    if (kind.contains("PASSWORD") || (current.encrypted && (kind.contains("DATA") || kind.contains("CRC")))) {
                        result.wrongPassword = true;
                    }
                }
            }
            finish(ok);
        }

        /** Closes the file being written; a file that did not come out whole is removed. */
        void finish(boolean ok) {
            if (out != null) {
                quiet(out);
                out = null;
                if (currentFile != null) {
                    if (!ok) currentFile.delete();
                    else if (current != null && current.time > 0) currentFile.setLastModified(current.time);
                }
            }
            currentFile = null;
        }

        @Override
        public void setTotal(long t) {
            total = t;
        }

        @Override
        public void setCompleted(long done) throws SevenZipException {
            if (cancel.get()) throw new SevenZipException("Cancelled");
            long now = System.currentTimeMillis();
            if (listener != null && now - lastTick > 90) {
                lastTick = now;
                listener.progress(done, total, current == null ? "" : nameOf(current.path));
            }
        }

        @Override
        public String cryptoGetTextPassword() {
            return password == null ? "" : password;
        }
    }

    @Override
    public void close() {
        if (in != null) {
            try {
                in.close();
            } catch (Exception ignored) {
            }
            in = null;
        }
        for (Closeable c : streams) quiet(c);
        streams.clear();
        if (temp != null) temp.delete();
    }

    private static void quiet(Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ callbacks and streams for 7-Zip

    /** Answers 7-Zip while it opens: the password if headers are encrypted, and the next piece of a split RAR. */
    private static final class Opener implements IArchiveOpenCallback, IArchiveOpenVolumeCallback, ICryptoGetTextPassword {
        private final Archive owner;
        private final File dir;
        private final String password;
        private String currentName;
        boolean asked;

        Opener(Archive owner, File file, String password) {
            this.owner = owner;
            this.dir = file == null ? null : file.getParentFile();
            this.currentName = file == null ? null : file.getAbsolutePath();
            this.password = password;
        }

        @Override
        public void setTotal(Long files, Long bytes) {
        }

        @Override
        public void setCompleted(Long files, Long bytes) {
        }

        @Override
        public Object getProperty(PropID id) {
            return id == PropID.NAME ? currentName : null;
        }

        @Override
        public IInStream getStream(String filename) throws SevenZipException {
            if (dir == null || filename == null) return null;
            File f = new File(filename);
            if (!f.isAbsolute()) f = new File(dir, filename);
            if (!f.isFile()) return null;
            try {
                FileChannel ch = new RandomAccessFile(f, "r").getChannel();
                owner.streams.add(ch);
                currentName = f.getAbsolutePath();
                return new ChannelInStream(ch);
            } catch (IOException e) {
                throw new SevenZipException("Can't read " + f.getName());
            }
        }

        @Override
        public String cryptoGetTextPassword() {
            asked = true;
            return password == null ? "" : password;
        }
    }

    /** Lets 7-Zip read any open file, including one handed over by another app. */
    private static final class ChannelInStream implements IInStream {
        private final FileChannel ch;
        private long pos;

        ChannelInStream(FileChannel ch) {
            this.ch = ch;
        }

        @Override
        public synchronized long seek(long offset, int origin) throws SevenZipException {
            try {
                if (origin == 0) pos = offset;
                else if (origin == 1) pos += offset;
                else pos = ch.size() + offset;
            } catch (IOException e) {
                throw new SevenZipException("Can't read the file: " + e.getMessage());
            }
            return pos;
        }

        @Override
        public synchronized int read(byte[] data) throws SevenZipException {
            try {
                int n = ch.read(ByteBuffer.wrap(data), pos);
                if (n <= 0) return 0;
                pos += n;
                return n;
            } catch (IOException e) {
                throw new SevenZipException("Can't read the file: " + e.getMessage());
            }
        }

        // No @Override: whether IInStream declares close() differs between versions of the library.
        public void close() {
            // The channel is owned and closed by the Archive.
        }
    }

    /** Pieces named .001, .002, .003... read as if they were one file. */
    private static final class MultiPartInStream implements IInStream, Closeable {
        private final List<FileChannel> parts = new ArrayList<>();
        private final List<Long> starts = new ArrayList<>();
        private long total, pos;

        MultiPartInStream(File first) throws IOException {
            String base = first.getAbsolutePath();
            base = base.substring(0, base.length() - 3);
            for (int i = 1; i < 1000; i++) {
                File f = new File(base + String.format(Locale.US, "%03d", i));
                if (!f.isFile()) break;
                FileChannel ch = new RandomAccessFile(f, "r").getChannel();
                parts.add(ch);
                starts.add(total);
                total += ch.size();
            }
        }

        @Override
        public synchronized long seek(long offset, int origin) {
            if (origin == 0) pos = offset;
            else if (origin == 1) pos += offset;
            else pos = total + offset;
            return pos;
        }

        @Override
        public synchronized int read(byte[] data) throws SevenZipException {
            if (pos >= total || data.length == 0) return 0;
            int i = parts.size() - 1;
            while (i > 0 && starts.get(i) > pos) i--;
            try {
                int n = parts.get(i).read(ByteBuffer.wrap(data), pos - starts.get(i));
                if (n <= 0) return 0;
                pos += n;
                return n;
            } catch (IOException e) {
                throw new SevenZipException("Can't read the file: " + e.getMessage());
            }
        }

        @Override
        public void close() {
            for (FileChannel ch : parts) quiet(ch);
        }
    }
}
