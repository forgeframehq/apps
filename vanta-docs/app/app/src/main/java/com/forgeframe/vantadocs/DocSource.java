package com.forgeframe.vantadocs;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Base64;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * The document being shown, wherever it came from: a file on storage, or a link handed over by another app.
 * The viewer page asks for any part of it by position, so it is always opened as something that can seek.
 */
final class DocSource implements Closeable {
    final String name;
    final long size;
    /** The real file when there is one (needed to remember it under Recent, and to share it). */
    final File file;
    final Uri uri;
    private final FileChannel channel;
    private final Closeable keep;

    private DocSource(String name, File file, Uri uri, FileChannel channel, Closeable keep) throws IOException {
        this.name = name;
        this.file = file;
        this.uri = uri;
        this.channel = channel;
        this.keep = keep;
        this.size = channel.size();
    }

    static DocSource open(Context c, File f) throws IOException {
        return new DocSource(f.getName(), f, null, new RandomAccessFile(f, "r").getChannel(), null);
    }

    static DocSource open(Context c, Uri u) throws IOException {
        if ("file".equals(u.getScheme()) && u.getPath() != null) return open(c, new File(u.getPath()));
        String name = null, path = null;
        try (Cursor cur = c.getContentResolver().query(u, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int n = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (n >= 0) name = cur.getString(n);
                int d = cur.getColumnIndex("_data");
                if (d >= 0) path = cur.getString(d);
            }
        } catch (Exception ignored) {
        }
        if (name == null || name.isEmpty()) {
            String last = u.getLastPathSegment();
            name = last == null ? "document" : new File(last).getName();
        }
        if (path != null) {
            File f = new File(path);
            if (f.isFile() && f.canRead()) {
                try {
                    return new DocSource(name, f, u, new RandomAccessFile(f, "r").getChannel(), null);
                } catch (IOException ignored) {
                    // fall through to the link itself
                }
            }
        }
        ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(u, "r");
        if (pfd != null) {
            FileChannel ch = new FileInputStream(pfd.getFileDescriptor()).getChannel();
            try {
                ch.size();
                ch.read(ByteBuffer.allocate(1), 0);
                return new DocSource(name, null, u, ch, pfd);
            } catch (IOException e) {
                pfd.close(); // a pipe: it can only be read once, front to back
            }
        }
        // Keep a private copy that can be read at any position.
        File dir = new File(c.getCacheDir(), "incoming");
        dir.mkdirs();
        File copy = new File(dir, name.replaceAll("[\\\\/:*?\"<>|]", "_"));
        try (InputStream in = c.getContentResolver().openInputStream(u); OutputStream out = new FileOutputStream(copy)) {
            if (in == null) throw new IOException("The other app didn't hand over the file");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return new DocSource(name, null, u, new RandomAccessFile(copy, "r").getChannel(), null);
    }

    /** Part of the document as base64, the form that crosses into the viewer page. */
    String read(long offset, int length) throws IOException {
        if (offset < 0 || length <= 0 || offset >= size) return "";
        int want = (int) Math.min(length, size - offset);
        ByteBuffer buf = ByteBuffer.allocate(want);
        while (buf.hasRemaining()) {
            int n = channel.read(buf, offset + buf.position());
            if (n <= 0) break;
        }
        return Base64.encodeToString(buf.array(), 0, buf.position(), Base64.NO_WRAP);
    }

    InputStream stream(Context c) throws IOException {
        if (file != null) return new FileInputStream(file);
        final long[] pos = {0};
        return new InputStream() {
            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) <= 0 ? -1 : one[0] & 0xFF;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = channel.read(ByteBuffer.wrap(b, off, len), pos[0]);
                if (n > 0) pos[0] += n;
                return n;
            }
        };
    }

    @Override
    public void close() {
        try {
            channel.close();
        } catch (IOException ignored) {
        }
        if (keep != null) {
            try {
                keep.close();
            } catch (IOException ignored) {
            }
        }
    }
}
