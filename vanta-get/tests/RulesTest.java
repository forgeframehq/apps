package com.forgeframe.vantaget;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

/** The browser's plain-Java parts: what to do with a pop-up, and the history and bookmark store. */
public final class RulesTest {
    static int failed;

    static void eq(Object got, Object want, String what) {
        if (!String.valueOf(got).equals(String.valueOf(want))) {
            failed++;
            System.out.println("FAIL  " + what + ": got " + got + ", wanted " + want);
        }
    }

    public static void main(String[] a) throws Exception {
        String timer = "https://files.dlhost.com/wait/abc123";

        // An advert opened by a script on a tap: blocked, never shown over the page.
        eq(Popups.decide("https://ads.trkr.net/click?id=9", timer, "", true), Popups.BLOCK, "script pop-up to another site");
        eq(Popups.decide("https://ads.trkr.net/click?id=9", timer, "javascript:void(0)", true), Popups.BLOCK, "tapped a script button, got an advert");
        eq(Popups.decide("https://ads.trkr.net/click?id=9", timer, "https://files.dlhost.com/get/abc123", true), Popups.BLOCK, "tapped one link, a different address opened");
        // Things the user asked for.
        eq(Popups.decide("https://other.example.org/page", timer, "https://other.example.org/page#top", true), Popups.TAB, "tapped a real link that opens a new tab");
        eq(Popups.decide("https://www.dlhost.com/get/abc123", timer, "", true), Popups.TAB, "the site opening its own next page");
        eq(Popups.decide("https://ads.trkr.net/click?id=9", timer, "", false), Popups.TAB, "blocking switched off");
        // Files and non-web links.
        eq(Popups.decide("https://cdn9.dlhost.com/d/abc/Game%20Pack.zip?token=1", timer, "", true), Popups.FILE, "a pop-up that is a file");
        eq(Popups.decide("https://elsewhere.net/big.ISO", timer, "", true), Popups.FILE, "file on another site, capital ending");
        eq(Popups.decide("intent://scan/#Intent;scheme=zxing;end", timer, "", true), Popups.DROP, "a link that launches an app");
        eq(Popups.decide("market://details?id=x", timer, "", false), Popups.DROP, "store link");
        eq(Popups.decide("about:blank", timer, "", true), Popups.DROP, "blank window");

        eq(Popups.site("https://www.example.com/a"), "example.com", "site");
        eq(Popups.site("http://a.b.c.example.co.uk:8080/x?y"), "example.co.uk", "site with a country ending");
        eq(Popups.site("https://user:pw@files.example.com.au/"), "example.com.au", "site with login and country ending");
        eq(Popups.site("https://example.io"), "example.io", "bare site");
        eq(Popups.site("http://192.168.1.20:8080/x"), "192.168.1.20", "an address made of numbers");
        eq(Popups.sameSite("https://dl.example.com/x", "https://example.com"), true, "same site");
        eq(Popups.sameSite("https://example.com.evil.net/x", "https://example.com"), false, "look-alike site");
        eq(Popups.sameSite("", ""), false, "nothing is not a site");
        eq(Popups.looksLikeFile("https://example.com/"), false, "front page");
        eq(Popups.looksLikeFile("https://example.zip"), false, "a site whose name ends in zip");
        eq(Popups.looksLikeFile("https://example.com/download.php?file=a.zip"), false, "a page that mentions a file");
        eq(Popups.looksLikeFile("https://example.com/a/b/setup.exe#x"), true, "exe");
        eq(Popups.looksLikeFile("https://example.com/v1.2/readme"), false, "no ending");

        File dir = Files.createTempDirectory("vget-pages").toFile();
        Pages p = new Pages(dir);
        p.visited("https://a.example/one", "");
        p.retitle("https://a.example/one", "Page\tOne");
        p.visited("https://a.example/one", "");          // reload: no second line
        p.visited("https://b.example/two", "Second");
        p.visited("about:blank", "");                     // not a web page: not kept
        p.visited("https://a.example/one", "Page One");   // back again later: a new line
        eq(p.history("", 100).size(), 3, "history length");
        eq(p.history("", 100).get(0).url, "https://a.example/one", "newest first");
        eq(p.history("second", 100).size(), 1, "search by title");
        eq(p.history("B.EXAMPLE", 100).size(), 1, "search by address, any case");
        eq(p.history("", 2).size(), 2, "limit");
        p.bookmark("https://b.example/two", "Second");
        p.bookmark("https://b.example/two", "Second");
        eq(p.bookmarks("", 100).size(), 1, "no duplicate bookmarks");
        p.flush();

        Pages again = new Pages(dir);                     // the app was closed and opened
        eq(again.history("", 100).size(), 3, "history survives a restart");
        eq(again.history("", 100).get(2).title, "Page One", "late title was saved, without the tab character");
        eq(again.bookmarked("https://b.example/two"), true, "bookmark survives a restart");
        List<Pages.Entry> h = again.history("", 100);
        again.forget(h.get(1));
        again.unbookmark("https://b.example/two");
        Pages third = new Pages(dir);
        eq(third.history("", 100).size(), 2, "a forgotten page stays forgotten");
        eq(third.bookmarked("https://b.example/two"), false, "a removed bookmark stays removed");
        for (int i = 0; i < 3700; i++) third.visited("https://c.example/" + i, "t");
        Pages fourth = new Pages(dir);
        eq(fourth.history("", 10000).size() <= 3500, true, "history is trimmed, not kept for ever");
        eq(fourth.history("", 1).get(0).url, "https://c.example/3699", "trimming keeps the newest");
        fourth.clearHistory();
        eq(new Pages(dir).history("", 10).size(), 0, "clearing empties the file");

        System.out.println(failed == 0 ? "ok    browser rules, history and bookmarks" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
