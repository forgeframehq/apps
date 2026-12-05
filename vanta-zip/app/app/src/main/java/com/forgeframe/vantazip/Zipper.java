package com.forgeframe.vantazip;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.CompressionLevel;
import net.lingala.zip4j.model.enums.CompressionMethod;
import net.lingala.zip4j.model.enums.EncryptionMethod;
import net.lingala.zip4j.progress.ProgressMonitor;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Makes a ZIP from files and folders, optionally locked with a password (AES-256). */
final class Zipper {
    static final String[] LEVELS = {"Normal", "Fastest", "Smallest file", "No compression"};

    private Zipper() {
    }

    static void zip(List<File> items, File out, int level, String password, Archive.Listener l, AtomicBoolean cancel)
            throws Exception {
        long total = 0;
        for (File f : items) total += Files.sizeOf(f);

        ZipParameters p = new ZipParameters();
        if (level == 3) p.setCompressionMethod(CompressionMethod.STORE);
        else p.setCompressionLevel(level == 1 ? CompressionLevel.FASTEST : level == 2 ? CompressionLevel.ULTRA : CompressionLevel.NORMAL);
        char[] pw = null;
        if (password != null && !password.isEmpty()) {
            p.setEncryptFiles(true);
            p.setEncryptionMethod(EncryptionMethod.AES);
            pw = password.toCharArray();
        }

        ZipFile zip = new ZipFile(out, pw);
        zip.setRunInThread(true);
        ProgressMonitor m = zip.getProgressMonitor();
        long before = 0;
        try {
            for (File f : items) {
                if (f.isDirectory()) zip.addFolder(f, p);
                else zip.addFile(f, p);
                while (m.getState() == ProgressMonitor.State.BUSY) {
                    if (cancel.get()) m.setCancelAllTasks(true);
                    String name = m.getFileName();
                    l.progress(before + m.getWorkCompleted(), total, name == null ? f.getName() : new File(name).getName());
                    Thread.sleep(80);
                }
                if (cancel.get() || m.getResult() == ProgressMonitor.Result.CANCELLED) throw new Archive.Cancelled();
                if (m.getResult() == ProgressMonitor.Result.ERROR) {
                    Exception e = m.getException();
                    throw e != null ? e : new IOException("Couldn't add " + f.getName());
                }
                before += Files.sizeOf(f);
            }
        } catch (Exception e) {
            try {
                zip.close();
            } catch (IOException ignored) {
            }
            out.delete();
            throw e;
        }
        zip.close();
    }
}
