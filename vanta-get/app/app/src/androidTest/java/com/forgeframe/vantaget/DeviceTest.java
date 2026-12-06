package com.forgeframe.vantaget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Environment;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.Configurator;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Uses the app the way a person would, on a real Android (the emulator in the build workflow), against the
 * pretend download site in tests/device/site.py: a countdown page whose button pops an advert before it gives
 * the file. Taps are real taps; nothing is faked from inside. It takes a screenshot at every step and writes
 * notes, which the workflow publishes on the "vanta-get-device" release.
 */
@RunWith(AndroidJUnit4.class)
public class DeviceTest {
    private static final String PKG = "com.forgeframe.vantaget";

    private UiDevice d;
    private Context app;
    private String site, other;
    private File shots;
    private final StringBuilder notes = new StringBuilder();
    private int n;

    // ------------------------------------------------------------------ helpers

    private void note(String s) {
        android.util.Log.i("VGET-TEST", s);
        notes.append(s).append('\n');
        try (FileWriter w = new FileWriter(new File(shots, "notes.txt"))) {
            w.write(notes.toString());
        } catch (Exception ignored) {
        }
    }

    private void step(String name) {
        n++;
        note("== " + n + ". " + name);
    }

    private void shot(String name) {
        d.takeScreenshot(new File(shots, String.format("%02d-%s.png", n, name)), 0.5f, 90);
    }

    /**
     * On a busy build machine the emulator's own launcher sometimes hangs, and Android puts an "isn't
     * responding" box over everything. It has nothing to do with the app; it is told to wait.
     */
    private void clearSystemBoxes() {
        try {
            if (!d.hasObject(By.textContains("isn't responding"))) return;
            UiObject2 wait = d.findObject(By.text("Wait"));
            if (wait == null) return;
            note("   (Android's own \"isn't responding\" box was in the way and was dismissed)");
            wait.click();
            d.waitForIdle(1000);
        } catch (Exception ignored) {
        }
    }

    private UiObject2 need(BySelector s, long ms, String what) {
        long until = System.currentTimeMillis() + ms;
        while (true) {
            UiObject2 o = d.wait(Until.findObject(s), Math.max(200, Math.min(2500, until - System.currentTimeMillis())));
            if (o != null) return o;
            clearSystemBoxes();
            if (System.currentTimeMillis() >= until) break;
        }
        fail(what + " never appeared. On screen: " + screen());
        return null;
    }

    private boolean has(BySelector s, long ms) {
        long until = System.currentTimeMillis() + ms;
        while (true) {
            Boolean b = d.wait(Until.hasObject(s), Math.max(200, Math.min(2500, until - System.currentTimeMillis())));
            if (b != null && b) return true;
            clearSystemBoxes();
            if (System.currentTimeMillis() >= until) return false;
        }
    }

    private boolean gone(BySelector s, long ms) {
        Boolean b = d.wait(Until.gone(s), ms);
        return b != null && b;
    }

    private void tap(BySelector s, String what) {
        need(s, 10000, what).click();
        d.waitForIdle(600);
    }

    /** Every piece of text on screen, for the notes when something is not as expected. */
    private String screen() {
        StringBuilder b = new StringBuilder();
        try {
            if (!d.hasObject(By.pkg(PKG))) b.append("(the app is not what is in front: ").append(d.getCurrentPackageName()).append(") ");
            for (UiObject2 o : d.findObjects(By.pkg(PKG))) {
                String t = o.getText(), c = o.getContentDescription();
                if (t != null && !t.isEmpty()) b.append('[').append(t).append("] ");
                else if (c != null && !c.isEmpty()) b.append('{').append(c).append("} ");
            }
        } catch (Exception e) {
            b.append("(could not read the screen: ").append(e).append(')');
        }
        return b.length() > 1500 ? b.substring(0, 1500) + "…" : b.toString();
    }

    private String token() {
        UiObject2 o = need(By.text(Pattern.compile(".*S\\d{6}.*")), 10000, "the page's session number");
        Matcher m = Pattern.compile("S\\d{6}").matcher(o.getText());
        assertTrue(m.find());
        return m.group();
    }

    private String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int k;
            while ((k = in.read(buf)) > 0) out.write(buf, 0, k);
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private static String sha(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int k;
            while ((k = in.read(buf)) > 0) md.update(buf, 0, k);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : md.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    private Task task(String name) {
        for (Task t : App.manager.list()) if (t.name.equals(name)) return t;
        return null;
    }

    private Task waitFor(String name, int state, int seconds) throws Exception {
        long until = System.currentTimeMillis() + seconds * 1000L;
        Task t = null;
        while (System.currentTimeMillis() < until) {
            t = task(name);
            if (t != null && t.state == state) return t;
            if (t != null && state != Task.FAILED && t.state == Task.FAILED) break;
            Thread.sleep(200);
        }
        fail(name + " should have reached state " + state + " but " + (t == null ? "there is no such download. Downloads: " + names()
                : "is in state " + t.state + " at " + t.done() + " of " + t.total + " (" + t.error + ")"));
        return null;
    }

    private String names() {
        StringBuilder b = new StringBuilder();
        for (Task t : App.manager.list()) b.append(t.name).append('=').append(t.state).append(' ');
        return b.toString();
    }

    /** The finished file must be in the public Download folder and identical to what the site holds. */
    private void sameAsServer(String name, String path, JSONObject shas) throws Exception {
        File f = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name);
        assertTrue(f + " should exist", f.isFile());
        assertEquals("size of " + name, shas.getJSONArray(path).getLong(0), f.length());
        assertEquals("content of " + name, shas.getJSONArray(path).getString(1), sha(f));
        assertTrue("the .vget working file should be gone", !new File(f.getPath() + ".vget").exists());
        note("   " + name + " is in Download and matches the site byte for byte (" + f.length() + " bytes)");
    }

    /**
     * Kills the process that draws the page in front, the way Android does to a page that uses too much
     * memory. This is the one thing here that is not a tap: there is no way to tap a page into crashing.
     */
    private void crashThePage() throws Exception {
        final Activity[] front = new Activity[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
            @Override
            public void run() {
                for (Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) front[0] = a;
            }
        });
        assertTrue("the app should be in front", front[0] instanceof MainActivity);
        Field b = MainActivity.class.getDeclaredField("browser");
        b.setAccessible(true);
        final Browser browser = (Browser) b.get(front[0]);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(new Runnable() {
            @Override
            public void run() {
                browser.crashPageForTest();
            }
        });
    }

    /** Something on a page, found by what it says or by what a screen reader would call it. */
    private UiObject2 onPage(String words, long ms, String what) {
        long until = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < until) {
            UiObject2 o = d.findObject(By.textContains(words));
            if (o == null) o = d.findObject(By.descContains(words));
            if (o != null) return o;
            try {
                Thread.sleep(250);
            } catch (InterruptedException ignored) {
            }
        }
        fail(what + " never appeared. On screen: " + screen());
        return null;
    }

    private void typeAddress(String url) {
        UiObject2 address = need(By.clazz("android.widget.EditText"), 5000, "the address bar");
        address.click();
        address.setText(url);
        d.pressEnter();
    }

    private void addLink(String url) {
        tap(By.text("Add a link"), "the Add a link button");
        need(By.clazz("android.widget.EditText"), 5000, "the box to paste a link into").setText(url);
        tap(By.text("Download"), "the Download button");
    }

    // ------------------------------------------------------------------ the walk-through

    @Test
    public void usedLikeAPerson() throws Exception {
        app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        d = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        Configurator.getInstance().setWaitForIdleTimeout(1500); // the list redraws while downloading: never wait long for "idle"
        site = InstrumentationRegistry.getArguments().getString("site", "http://10.0.2.2:8765");
        other = InstrumentationRegistry.getArguments().getString("other", site);
        shots = new File(app.getFilesDir(), "shots");
        shots.mkdirs();
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(PKG, Manifest.permission.POST_NOTIFICATIONS);
        }
        note(App.about());
        note("site " + site + ", other site " + other);
        try {
            walk();
            note("ALL STEPS PASSED");
        } catch (Throwable e) {
            note("FAILED at step " + n + ": " + e);
            note("on screen: " + screen());
            note("downloads: " + names());
            note("--- the app's activity log ---\n" + Log.read());
            shot("FAILED");
            throw e;
        }
    }

    private void walk() throws Exception {
        JSONObject shas = new JSONObject(get(site + "/sha"));

        step("the app opens on the browser's start page");
        Intent launch = app.getPackageManager().getLaunchIntentForPackage(PKG);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        long began = System.currentTimeMillis();
        app.startActivity(launch);
        need(By.text("Vanta Get browser"), 90000, "the browser's start page");
        note("   on screen " + (System.currentTimeMillis() - began) + " ms after launch");
        Thread.sleep(1200); // let the first frame be drawn before taking its picture
        shot("browser-start");

        step("the list of downloads is one tap away, and empty");
        tap(By.text("Downloads"), "the Downloads button");
        need(By.text("No downloads yet"), 10000, "the empty list");
        shot("list");
        tap(By.text("Browser"), "the Browser button");
        need(By.text("Vanta Get browser"), 10000, "the browser's start page again");

        step("typing an address loads the timer page");
        began = System.currentTimeMillis();
        typeAddress(site + "/timer.html");
        need(By.text("Timer page"), 90000, "the timer page");
        note("   first page on screen " + (System.currentTimeMillis() - began) + " ms after pressing Go");
        String token = token();
        note("   page session " + token);
        Thread.sleep(1500); // the page can be read a moment before it is painted
        shot("timer-counting");

        step("the countdown finishes");
        need(By.text("Get file"), 20000, "the Get file button");
        assertTrue(has(By.textContains("Countdown finished"), 3000));

        step("first tap: the site pops an advert. It must be blocked and the page must stay exactly as it was");
        tap(By.text("Get file"), "Get file");
        assertTrue("the Blocked a pop-up notice should show. On screen: " + screen(), has(By.textContains("Blocked a pop-up"), 8000));
        assertTrue("the advert must not be on screen", !has(By.textContains("ADVERT PAGE"), 1500));
        assertTrue("the countdown must still be finished. On screen: " + screen(), has(By.textContains("Countdown finished"), 2000));
        assertEquals("the page must not have been reloaded", token, token());
        assertEquals("only one tab", true, has(By.desc("1 tab open"), 2000));
        note("   the page itself reports: " + (has(By.textContains("believes its window opened"), 1000) ? "it believes its window opened (good: it can't tell)" : "it saw its window refused"));
        shot("popup-blocked");

        step("Open it on the notice shows the blocked window in a tab of its own; Back returns to the untouched page");
        tap(By.text("Open it"), "Open it");
        need(By.textContains("ADVERT PAGE"), 15000, "the blocked page, now opened on request");
        assertTrue("two tabs. On screen: " + screen(), has(By.desc("2 tabs open"), 3000));
        d.pressBack();
        need(By.textContains("Countdown finished"), 8000, "the timer page again");
        assertEquals("the page must not have been reloaded", token, token());
        assertTrue("back to one tab. On screen: " + screen(), has(By.desc("1 tab open"), 3000));

        step("a link to another site that asks for a new window is held back the same way, one tap from opening");
        tap(By.text("Mirror link"), "the Mirror link");
        assertTrue("the Blocked a pop-up notice should show. On screen: " + screen(), has(By.textContains("Blocked a pop-up"), 8000));
        assertTrue("the page must stay. On screen: " + screen(), has(By.textContains("Countdown finished"), 2000));
        assertTrue("still one tab", has(By.desc("1 tab open"), 2000));
        tap(By.text("Open it"), "Open it");
        need(By.textContains("Mirror page content"), 15000, "the mirror page in its own tab");
        assertTrue("two tabs should be open. On screen: " + screen(), has(By.desc("2 tabs open"), 3000));
        shot("new-tab");
        d.pressBack();
        need(By.textContains("Countdown finished"), 8000, "the timer page again");
        assertEquals("the page must not have been reloaded", token, token());
        assertTrue("back to one tab. On screen: " + screen(), has(By.desc("1 tab open"), 3000));

        step("tabs: open a new one, switch back, close the new one");
        tap(By.desc("1 tab open"), "the tabs button");
        tap(By.text("New tab"), "New tab");
        need(By.text("Vanta Get browser"), 8000, "the start page in the new tab");
        assertTrue("the start page should list the timer page as recently visited. On screen: " + screen(), has(By.text("Timer page"), 3000));
        shot("new-tab-start-page");
        tap(By.desc("2 tabs open"), "the tabs button");
        shot("tabs-sheet");
        tap(By.desc("Go to tab Timer page"), "the timer page's row in the tabs sheet");
        need(By.textContains("Countdown finished"), 8000, "the timer page");
        assertEquals("the page must not have been reloaded", token, token());
        tap(By.desc("2 tabs open"), "the tabs button");
        tap(By.desc("Close tab New tab"), "the close button of the empty tab");
        assertTrue("one tab left. On screen: " + screen(), has(By.desc("1 tab open"), 5000));
        assertEquals("the page must not have been reloaded", token, token());

        step("holding a link offers to download it");
        need(By.text("Plain file link"), 5000, "the plain file link").longClick();
        need(By.text("Download this link with Vanta Get"), 8000, "the menu for a held link");
        shot("link-menu");
        tap(By.text("Download this link with Vanta Get"), "Download this link");
        need(By.textStartsWith("Download big.zip"), 10000, "the offer to download the held link");
        tap(By.text("Cancel"), "Cancel");

        step("a locked page stays put: what it navigates to opens beside it");
        tap(By.desc("Browser menu"), "the browser's menu");
        tap(By.textStartsWith("Lock this page"), "Lock this page");
        assertTrue("the lock notice should show. On screen: " + screen(), has(By.textContains("This page is locked"), 5000));
        tap(By.text("Advert that takes over this tab"), "a link that replaces the page with an advert");
        need(By.textContains("ADVERT PAGE"), 15000, "the advert, in a tab of its own");
        assertTrue("two tabs. On screen: " + screen(), has(By.desc("2 tabs open"), 3000));
        shot("locked-advert-in-own-tab");
        d.pressBack();
        need(By.textContains("Countdown finished"), 8000, "the locked page, still there");
        assertEquals("the page must not have been reloaded", token, token());
        tap(By.text("Plain file link"), "a plain link to a file, on the locked page");
        need(By.textStartsWith("Download big.zip"), 15000, "the offer to download, from a locked page");
        tap(By.text("Cancel"), "Cancel");
        assertTrue("the tab that only carried the download closed itself. On screen: " + screen(), has(By.desc("1 tab open"), 5000));
        assertEquals("the page must not have been reloaded", token, token());
        shot("locked");
        tap(By.text("Unlock"), "Unlock");
        assertTrue("the lock notice should be gone. On screen: " + screen(), gone(By.textContains("This page is locked"), 5000));

        step("second tap: the site gives the file and Vanta Get offers to take it");
        tap(By.text("Get file"), "Get file");
        need(By.textStartsWith("Download big.zip"), 15000, "the offer to download big.zip");
        shot("offer");
        tap(By.text("Download"), "Download");

        step("the download finishes, lands in the Download folder, and matches the site");
        tap(By.text("Downloads"), "the Downloads button");
        waitFor("big.zip", Task.DONE, 90);
        sameAsServer("big.zip", "/files/big.zip", shas);
        assertTrue("the list should say the ZIP was checked. On screen: " + screen(), has(By.textContains("ZIP checked"), 8000));
        shot("download-done");

        step("going back to the browser: the page is still there, not reloaded");
        tap(By.text("Browser"), "the Browser button");
        need(By.textContains("Countdown finished"), 8000, "the timer page, kept alive");
        assertEquals("the page must not have been reloaded", token, token());
        shot("browser-kept");

        step("history lists the pages that were visited");
        tap(By.desc("Browser menu"), "the browser's menu");
        shot("menu");
        tap(By.text("History"), "History");
        assertTrue("Timer page in history. On screen: " + screen(), has(By.text("Timer page"), 5000));
        assertTrue("Mirror page in history. On screen: " + screen(), has(By.text("Mirror page"), 2000));
        shot("history");
        d.pressBack();
        need(By.textContains("Countdown finished"), 5000, "the timer page after closing history");

        step("the page's process dies (as when a heavy page runs out of memory): the app survives and reloads the page");
        crashThePage();
        Thread.sleep(2500);
        need(By.text("Timer page"), 40000, "the timer page, loaded again after its process died");
        String after = token();
        assertTrue("the page should have been loaded afresh (session " + token + " before, " + after + " after)", !after.equals(token));
        assertTrue("still one tab. On screen: " + screen(), has(By.desc("1 tab open"), 3000));
        note("   the app survived; the page was reloaded (session " + token + " -> " + after + ")");
        shot("after-page-crash");

        step("what a page asks the browser to draw: a drop-down list and a message box");
        tap(By.desc("New tab"), "the new tab button");
        typeAddress(site + "/extras.html");
        need(By.text("Extras page"), 40000, "the extras page");
        // The engine does not say what a closed drop-down list holds, so it is found by what it is, or failing
        // that by where it is: just above the line of text under it.
        UiObject2 list = d.findObject(By.clazz("android.widget.Spinner"));
        if (list == null) list = d.findObject(By.textContains("Quality low"));
        if (list != null) {
            list.click();
        } else {
            android.graphics.Rect under = need(By.text("picked nothing yet"), 5000, "the line under the drop-down list").getVisibleBounds();
            d.click(under.centerX(), under.top - Math.round(38 * app.getResources().getDisplayMetrics().density));
            note("   (the drop-down list was tapped by position)");
        }
        need(By.clazz("android.widget.TextView").text("Quality high"), 8000, "the list of choices");
        shot("drop-down");
        tap(By.clazz("android.widget.TextView").text("Quality high"), "a choice in the list");
        assertTrue("the page should have been told the choice. On screen: " + screen(), has(By.textContains("picked: Quality high"), 6000));
        tap(By.text("Show a message"), "the button that makes the page show a message");
        need(By.textContains("Message from the page"), 8000, "the page's message");
        shot("page-message");
        tap(By.text("OK"), "OK");
        assertTrue("the page should carry on after its message is closed. On screen: " + screen(), has(By.textContains("message was closed"), 6000));

        step("an advert sent to an empty window is blocked too; the site's own new window becomes a tab");
        tap(By.text("Advert in an empty window"), "the button that opens an empty window and sends it to an advert");
        assertTrue("the Blocked a pop-up notice should show. On screen: " + screen(), has(By.textContains("Blocked a pop-up"), 10000));
        assertTrue("the advert must not be on screen", !has(By.textContains("ADVERT PAGE"), 1500));
        assertTrue("the page stays. On screen: " + screen(), has(By.text("Extras page"), 2000));
        note("   the page itself reports: " + (has(By.textContains("believes its empty window opened"), 1000) ? "it believes its empty window opened" : "it saw its empty window refused"));
        assertTrue("two tabs", has(By.desc("2 tabs open"), 2000));
        tap(By.text("Same-site new tab"), "a link to the same site that asks for a new window");
        need(By.textContains("Mirror page content"), 15000, "the same site's page in a tab of its own");
        assertTrue("three tabs. On screen: " + screen(), has(By.desc("3 tabs open"), 3000));
        d.pressBack();
        need(By.text("Extras page"), 8000, "the extras page again");
        tap(By.desc("2 tabs open"), "the tabs button");
        tap(By.desc("Close tab Extras page"), "the close button of the extras tab");
        need(By.textContains("Countdown finished"), 15000, "the timer page, the one tab left");
        assertTrue("one tab left. On screen: " + screen(), has(By.desc("1 tab open"), 5000));

        step("a slow download is paused half way and resumed");
        tap(By.text("Downloads"), "the Downloads button");
        addLink(site + "/files/slow.bin");
        long until = System.currentTimeMillis() + 60000, fastest = 0;
        while (System.currentTimeMillis() < until && (task("slow.bin") == null || task("slow.bin").done() < 6_000_000)) {
            if (task("slow.bin") != null) fastest = Math.max(fastest, task("slow.bin").speed);
            Thread.sleep(100);
        }
        assertTrue("slow.bin should be downloading: " + names(), task("slow.bin") != null && task("slow.bin").state == Task.RUNNING);
        assertTrue("a speed should be measured while downloading", fastest > 0);
        note("   speed seen: " + Manager.size(fastest) + "/s");
        Thread.sleep(700);
        shot("downloading");
        tap(By.desc("Pause slow.bin"), "the pause button");
        Task slow = waitFor("slow.bin", Task.PAUSED, 30);
        long kept = slow.done();
        note("   paused at " + kept + " of " + slow.total + ", resume supported: " + slow.ranges + ", pieces: " + slow.segs.size());
        assertTrue("paused somewhere in the middle", kept > 0 && kept < slow.total);
        Thread.sleep(1500);
        assertEquals("nothing more arrives while paused", kept, slow.done());
        shot("paused");
        tap(By.desc("Resume slow.bin"), "the resume button");
        waitFor("slow.bin", Task.DONE, 180);
        sameAsServer("slow.bin", "/files/slow.bin", shas);
        shot("resumed-done");

        step("a link that works exactly once");
        addLink(site + "/files/once.bin");
        waitFor("once.bin", Task.DONE, 120);
        sameAsServer("once.bin", "/files/once.bin", shas);
        JSONObject stats = new JSONObject(get(site + "/stats"));
        note("   site: served once.bin " + stats.getInt("once_served") + " time(s), refused " + stats.getInt("once_refused") + " further request(s)");

        step("a site that allows one connection at a time");
        addLink(site + "/files/single.bin");
        waitFor("single.bin", Task.DONE, 120);
        sameAsServer("single.bin", "/files/single.bin", shas);
        stats = new JSONObject(get(site + "/stats"));
        note("   site: served single.bin over " + stats.getInt("single_served") + " connection(s), refused " + stats.getInt("single_refused"));

        step("a link shared from another app, with words around it");
        Intent share = new Intent(Intent.ACTION_SEND).setClassName(PKG, PKG + ".MainActivity").setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Big pack - get it here " + site + "/files/big.zip (shared from Chrome)")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(share);
        need(By.text("Download a link"), 10000, "the sheet offering the shared link");
        shot("shared-link");
        tap(By.text("Download"), "Download");
        waitFor("big (2).zip", Task.DONE, 90);
        sameAsServer("big (2).zip", "/files/big.zip", shas);
        d.waitForIdle(1000);
        shot("final-list");
    }
}
