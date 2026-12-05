package com.forgeframe.vantaget;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Opening connections the way a download needs them, and reading what the server says about the file. */
final class Http {
    static final String UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    /** A problem that trying again will not fix. */
    static final class Fatal extends IOException {
        final boolean needsLink, changed;

        Fatal(String message, boolean needsLink, boolean changed) {
            super(message);
            this.needsLink = needsLink;
            this.changed = changed;
        }
    }

    /** The server is overloaded or limiting connections: worth trying again, later, with fewer connections. */
    static final class Busy extends IOException {
        final int waitSeconds;

        Busy(String message, int waitSeconds) {
            super(message);
            this.waitSeconds = waitSeconds;
        }
    }

    /** What a server told us about a file before downloading it. */
    static final class Info {
        long total = -1;
        boolean ranges;
        /** The server said "save this as a file", so even an HTML type is a download, not a page to show. */
        boolean attachment;
        String etag = "", lastModified = "", name = "", type = "", digestAlgo = "", digestValue = "";
    }

    private Http() {
    }

    /**
     * Connects and follows redirects by hand, so the same headers go to every hop and http-to-https hops work.
     * from &lt; 0 asks for the whole file; to &lt; 0 means "to the end".
     */
    static HttpURLConnection open(Task t, long from, long to) throws IOException {
        String url = t.url;
        String firstHost = new URL(url).getHost();
        for (int hop = 0; hop < 10; hop++) {
            URL u = new URL(url);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", t.userAgent.isEmpty() ? UA : t.userAgent);
            c.setRequestProperty("Accept", "*/*");
            // Without this the connection may quietly un-gzip the body, and then byte positions mean nothing.
            c.setRequestProperty("Accept-Encoding", "identity");
            if (!t.referer.isEmpty()) c.setRequestProperty("Referer", t.referer);
            if (!t.cookie.isEmpty() && u.getHost().equalsIgnoreCase(firstHost)) c.setRequestProperty("Cookie", t.cookie);
            if (from >= 0) c.setRequestProperty("Range", "bytes=" + from + "-" + (to >= 0 ? String.valueOf(to) : ""));
            int code = c.getResponseCode();
            Log.add("  " + (from >= 0 ? "bytes " + from + "-" + (to >= 0 ? String.valueOf(to) : "") : "whole file") + " from " + Log.where(url)
                    + " -> " + code + " type=" + c.getContentType() + " length=" + c.getHeaderField("Content-Length")
                    + " range=" + c.getHeaderField("Content-Range") + " accept-ranges=" + c.getHeaderField("Accept-Ranges"));
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || loc.isEmpty()) throw new Fatal("The server sent the download nowhere", false, false);
                url = new URL(u, loc).toString();
                continue;
            }
            return c;
        }
        throw new Fatal("The link redirects in circles", false, false);
    }

    /** Turns a refusal into the right kind of error. 200 and 206 pass. */
    static void check(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code == 200 || code == 206) return;
        String retryAfter = String.valueOf(c.getHeaderField("Retry-After")).trim();
        c.disconnect();
        if (code == 404 || code == 410) throw new Fatal("The file is no longer at this link", true, false);
        if (code == 401 || code == 403) throw new Fatal("The server refused the link. It may have expired, or the site needs you to be signed in", true, false);
        if (code == 416) throw new Fatal("The file on the server is not the one this download started with", false, true);
        if (code == 429 || code == 408 || code >= 500) {
            int wait = 0;
            try {
                wait = Integer.parseInt(retryAfter);
            } catch (NumberFormatException ignored) {
            }
            throw new Busy("The server is busy (" + code + ")", Math.max(0, Math.min(wait, 60)));
        }
        throw new Fatal("The server answered with error " + code, false, false);
    }

    /** Asks for the first byte only: enough to learn the size and whether the server can resume, without downloading. */
    static Info probe(Task t) throws IOException {
        HttpURLConnection c = open(t, 0, 0);
        try {
            check(c);
            return describe(c);
        } finally {
            c.disconnect();
        }
    }

    /** Reads what an answer to a request starting at byte 0 says about the file. The connection is left open. */
    static Info describe(HttpURLConnection c) throws IOException {
        Info i = new Info();
        long[] r = c.getResponseCode() == 206 ? contentRange(c.getHeaderField("Content-Range")) : null;
        if (r != null && r[0] != 0) throw new Fatal("The server sent a different part of the file than was asked for", false, false);
        i.ranges = r != null && r[2] > 0;
        i.total = i.ranges ? r[2] : c.getContentLengthLong();
        i.etag = nz(c.getHeaderField("ETag"));
        i.lastModified = nz(c.getHeaderField("Last-Modified"));
        i.type = nz(c.getContentType()).toLowerCase(Locale.US);
        String disposition = c.getHeaderField("Content-Disposition");
        i.attachment = disposition != null && disposition.toLowerCase(Locale.US).matches(".*(attachment|filename).*");
        i.name = fileName(disposition, c.getURL().getPath());
        readDigest(c, i);
        return i;
    }

    private static void readDigest(HttpURLConnection c, Info i) {
        // Google Cloud Storage: "crc32c=...,md5=<base64>"
        String g = c.getHeaderField("x-goog-hash");
        if (g != null) {
            Matcher m = Pattern.compile("md5=([A-Za-z0-9+/=]+)").matcher(g);
            if (m.find()) {
                i.digestAlgo = "md5";
                i.digestValue = m.group(1);
                return;
            }
        }
        // RFC 9530 "Repr-Digest: sha-256=:<base64>:" and the older "Digest: sha-256=<base64>". Both describe the whole file.
        for (String h : new String[]{c.getHeaderField("Repr-Digest"), c.getHeaderField("Digest")}) {
            if (h == null) continue;
            Matcher m = Pattern.compile("(?i)(sha-256|md5)=:?([A-Za-z0-9+/=]+):?").matcher(h);
            if (m.find()) {
                i.digestAlgo = m.group(1).toLowerCase(Locale.US);
                i.digestValue = m.group(2);
                return;
            }
        }
    }

    /** "bytes 5-9/100" gives {5, 9, 100}; a total of "*" gives -1. Null if it can't be read. */
    static long[] contentRange(String h) {
        if (h == null) return null;
        Matcher m = Pattern.compile("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)").matcher(h);
        if (!m.find()) return null;
        return new long[]{Long.parseLong(m.group(1)), Long.parseLong(m.group(2)), m.group(3).equals("*") ? -1 : Long.parseLong(m.group(3))};
    }

    static String fileName(String disposition, String path) {
        String name = null;
        if (disposition != null) {
            Matcher star = Pattern.compile("(?i)filename\\*\\s*=\\s*([\\w-]+)'[^']*'([^;]+)").matcher(disposition);
            if (star.find()) {
                try {
                    name = URLDecoder.decode(star.group(2).trim(), star.group(1));
                } catch (UnsupportedEncodingException | IllegalArgumentException ignored) {
                }
            }
            if (name == null) {
                Matcher plain = Pattern.compile("(?i)filename\\s*=\\s*(\"([^\"]*)\"|[^;]+)").matcher(disposition);
                if (plain.find()) name = plain.group(2) != null ? plain.group(2) : plain.group(1).trim();
            }
        }
        if (name == null || name.trim().isEmpty()) {
            String p = path == null ? "" : path;
            int slash = p.lastIndexOf('/');
            name = slash >= 0 ? p.substring(slash + 1) : p;
            try {
                name = URLDecoder.decode(name.replace("+", "%2B"), "UTF-8");
            } catch (UnsupportedEncodingException | IllegalArgumentException ignored) {
            }
        }
        return safeName(name);
    }

    static String safeName(String name) {
        String s = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();
        while (s.startsWith(".")) s = s.substring(1);
        if (s.length() > 120) {
            int dot = s.lastIndexOf('.');
            String tail = dot > 0 && s.length() - dot <= 10 ? s.substring(dot) : "";
            s = s.substring(0, 120 - tail.length()) + tail;
        }
        return s.isEmpty() ? "download" : s;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
