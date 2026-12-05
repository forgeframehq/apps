package com.forgeframe.vantaget;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Decides what happens when a page asks to open a new window. Plain Java so the rules can be tested.
 *
 * The page that asked is never replaced, whatever the verdict: that is what keeps a finished countdown alive.
 */
final class Popups {
    /** Show it as a new tab. */
    static final int TAB = 0;
    /** Don't open it; tell the user one was blocked and let them open it if they want it. */
    static final int BLOCK = 1;
    /** It is a file: offer to download it. */
    static final int FILE = 2;
    /** Not a web address at all (a link that tries to launch another app): ignore it. */
    static final int DROP = 3;

    private static final Set<String> FILES = new HashSet<>(Arrays.asList(
            "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso", "img", "bin", "cue", "nrg", "chd", "cso",
            "apk", "xapk", "apks", "obb", "exe", "msi", "dmg", "pkg", "deb", "rpm", "jar",
            "mp4", "mkv", "avi", "mov", "webm", "m4v", "mp3", "flac", "wav", "m4a", "ogg",
            "pdf", "epub", "mobi", "cbz", "cbr", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv",
            "nsp", "xci", "wbfs", "gba", "nds", "3ds", "rom", "pkg", "xex", "torrent"));

    private Popups() {
    }

    /**
     * @param url        what the new window wants to show
     * @param openerUrl  the page that asked for it
     * @param tappedHref the address of the link the user actually tapped, or "" if they tapped something else
     * @param block      whether pop-up blocking is switched on
     */
    static int decide(String url, String openerUrl, String tappedHref, boolean block) {
        if (!isWeb(url)) return DROP;
        if (looksLikeFile(url)) return FILE;
        if (!block) return TAB;
        // The user tapped a real link and the window shows exactly that link: they asked for it.
        if (tappedHref != null && !tappedHref.isEmpty() && same(url, tappedHref)) return TAB;
        // The site opening one of its own pages (the next step of a download, a login) is not an advert.
        if (sameSite(url, openerUrl)) return TAB;
        // What is left: a script opened some other site's page on a tap. That is how pop-up adverts work.
        return BLOCK;
    }

    static boolean isWeb(String url) {
        return url != null && url.matches("(?i)^https?://.+");
    }

    static String host(String url) {
        if (url == null) return "";
        String u = url.replaceFirst("(?i)^[a-z][a-z0-9+.-]*://", "");
        int end = u.length();
        for (int i = 0; i < u.length(); i++) {
            char c = u.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        u = u.substring(0, end);
        int at = u.lastIndexOf('@');
        if (at >= 0) u = u.substring(at + 1);
        int colon = u.lastIndexOf(':');
        if (colon >= 0 && u.indexOf(']') < colon) u = u.substring(0, colon);
        return u.toLowerCase(Locale.US);
    }

    /**
     * The part of a host that names the site: "files.example.com" and "www.example.com" are both "example.com".
     * Without a full list of country endings this treats "example.co.uk" style names by their last three parts.
     */
    static String site(String url) {
        String h = host(url);
        if (h.isEmpty() || h.matches("[0-9.]+") || h.contains(":")) return h; // an IP address is its own site
        String[] p = h.split("\\.");
        if (p.length <= 2) return h;
        String tld = p[p.length - 1], second = p[p.length - 2];
        boolean country = tld.length() == 2 && (second.length() <= 3 || second.equals("gov") || second.equals("edu"));
        int keep = country ? 3 : 2;
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, p.length - keep); i < p.length; i++) {
            if (b.length() > 0) b.append('.');
            b.append(p[i]);
        }
        return b.toString();
    }

    static boolean sameSite(String a, String b) {
        String x = site(a), y = site(b);
        return !x.isEmpty() && x.equals(y);
    }

    /** The same address, ignoring a "#part" at the end and a trailing slash. */
    static boolean same(String a, String b) {
        return norm(a).equals(norm(b));
    }

    private static String norm(String u) {
        if (u == null) return "";
        int hash = u.indexOf('#');
        String s = hash >= 0 ? u.substring(0, hash) : u;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.trim();
    }

    /** True when the address itself ends in a kind of file people download, such as ".zip" or ".iso". */
    static boolean looksLikeFile(String url) {
        if (!isWeb(url)) return false;
        String u = url;
        int cut = u.indexOf('?');
        if (cut >= 0) u = u.substring(0, cut);
        cut = u.indexOf('#');
        if (cut >= 0) u = u.substring(0, cut);
        int slash = u.lastIndexOf('/');
        if (slash < 8) return false; // no path: just a site's front page
        String name = u.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return false;
        return FILES.contains(name.substring(dot + 1).toLowerCase(Locale.US));
    }
}
