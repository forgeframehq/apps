package com.forgeframe.vantahome;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileWriter;

/** Uses the launcher as a person would, on an emulator set to the tablet's screen size, held both ways. */
@RunWith(AndroidJUnit4.class)
public class DeviceTest {
    private static final String PKG = "com.forgeframe.vantahome";
    private UiDevice d;
    private File shots;
    private final StringBuilder notes = new StringBuilder();
    private int n;

    private void step(String s) throws Exception {
        n++;
        notes.append(n).append(". ").append(s).append('\n');
        try (FileWriter w = new FileWriter(new File(shots, "notes.txt"))) {
            w.write(notes.toString());
        }
    }

    private void shot(String name) throws Exception {
        d.waitForIdle(1000);
        Thread.sleep(600);
        d.takeScreenshot(new File(shots, String.format("%02d-%s.png", n, name)), 0.5f, 90);
    }

    private void clearBoxes() {
        UiObject2 w = d.findObject(By.text("Wait"));
        if (w != null) w.click();
    }

    private UiObject2 need(BySelector s, String what) throws Exception {
        for (int i = 0; i < 8; i++) {
            UiObject2 o = d.wait(Until.findObject(s), 2000);
            if (o != null) {
                // Let the list or a fade settle, then take it afresh: a moved view cannot be tapped.
                Thread.sleep(500);
                o = d.findObject(s);
                if (o != null) return o;
            }
            clearBoxes();
        }
        shot("FAILED");
        fail(what + " never appeared (in front: " + d.getCurrentPackageName() + ")");
        return null;
    }

    private static BySelector mine(String name) {
        return By.pkg(PKG).desc(name);
    }

    private void swipeUp() {
        int w = d.getDisplayWidth(), h = d.getDisplayHeight();
        d.swipe(w * 2 / 3, h * 7 / 10, w * 2 / 3, h * 3 / 10, 12);
    }

    private void home() throws Exception {
        d.pressHome();
        need(mine("Apps"), "the home screen");
    }

    @Test
    public void walkThrough() throws Exception {
        d = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        shots = new File(app.getFilesDir(), "shots");
        shots.mkdirs();
        d.setOrientationNatural();

        step("First opening offers to become the home screen");
        app.startActivity(new Intent().setClassName(PKG, PKG + ".HomeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        need(mine("Make this my home screen"), "the offer");
        shot("first-open");
        d.findObject(mine("Make this my home screen")).click();
        assertTrue("Android's own question did not open", d.wait(Until.gone(By.pkg(PKG).desc("Apps")), 8000));
        shot("android-asks");
        d.pressBack();

        step("The home button comes here, and the offer is gone");
        d.executeShellCommand("cmd package set-home-activity " + PKG + "/.HomeActivity");
        Thread.sleep(1500);
        d.pressHome();
        need(mine("Apps"), "the home screen");
        assertTrue("still offering", d.wait(Until.gone(mine("Make this my home screen")), 5000));

        step("Swiping up lists the apps");
        swipeUp();
        need(mine("Search apps"), "the app list");
        need(mine("Settings").clazz("android.widget.TextView"), "Settings in the list");
        shot("list-upright");

        step("Searching, and putting three apps on the home screen");
        for (String name : new String[]{"Settings", "Calendar", "Chrome"}) {
            need(mine("Search apps"), "search").setText(name.substring(0, 4).toLowerCase());
            Thread.sleep(1000);
            need(mine(name), name).longClick();
            need(mine("Put on home screen"), "the menu").click();
            Thread.sleep(400);
        }
        need(mine("Search apps"), "search").setText("zzzz");
        need(By.pkg(PKG).text("No app by that name"), "the nothing-found line");
        home();
        need(mine("Chrome"), "Chrome on the home screen");
        shot("home-upright");

        step("Turning the tablet lays it out sideways");
        d.setOrientationLeft();
        Thread.sleep(2000);
        Rect clock = need(By.pkg(PKG).text(java.util.regex.Pattern.compile("\\d+:\\d\\d")), "the clock").getVisibleBounds();
        Rect name = need(mine("Chrome"), "Chrome").getVisibleBounds();
        shot("home-sideways");
        assertTrue("screen did not turn", d.getDisplayWidth() > d.getDisplayHeight());
        assertTrue("names should be right of the clock", name.left > clock.right);
        swipeUp();
        need(mine("Search apps"), "the app list sideways");
        shot("list-sideways");

        step("Swiping down closes the list, and turning while it is open keeps it open");
        int w = d.getDisplayWidth(), h = d.getDisplayHeight();
        d.swipe(w / 2, h * 4 / 10, w / 2, h * 8 / 10, 12);
        need(mine("Chrome"), "home after swiping down");
        assertFalse("list still open", d.hasObject(mine("Search apps")));
        need(mine("Apps"), "Apps").click();
        need(mine("Search apps"), "the list");
        d.setOrientationNatural();
        Thread.sleep(2000);
        need(mine("Search apps"), "the list after turning");
        d.pressBack();

        step("A name opens its app, and home comes back");
        need(mine("Settings"), "Settings on home").click();
        assertTrue("Settings did not open", d.wait(Until.hasObject(By.pkg("com.android.settings")), 15000));
        home();

        step("Moving up and taking off");
        need(mine("Chrome"), "Chrome").longClick();
        need(mine("Move up"), "Move up");
        shot("app-menu");
        d.findObject(mine("Move up")).click();
        Thread.sleep(700);
        assertTrue("order did not change", need(mine("Chrome"), "Chrome").getVisibleBounds().top
                < need(mine("Calendar"), "Calendar").getVisibleBounds().top);
        need(mine("Calendar"), "Calendar").longClick();
        need(mine("Take off home screen"), "Take off").click();
        assertTrue("Calendar stayed", d.wait(Until.gone(mine("Calendar")), 5000));

        step("Hiding an app and bringing it back");
        need(mine("Apps"), "Apps").click();
        need(mine("Calendar"), "Calendar in the list").longClick();
        need(mine("Hide from list"), "Hide").click();
        assertTrue("Calendar still listed", d.wait(Until.gone(mine("Calendar")), 5000));
        need(mine("Options"), "Options").click();
        need(mine("Hidden apps"), "Hidden apps");
        shot("options");
        d.findObject(mine("Hidden apps")).click();
        need(mine("Calendar"), "Calendar among the hidden").click();
        need(mine("Options"), "the list again");
        need(mine("Calendar"), "Calendar back in the list");

        step("Holding the empty part of the home screen opens the options");
        home();
        int W = d.getDisplayWidth(), H = d.getDisplayHeight();
        d.swipe(W * 3 / 4, H / 2, W * 3 / 4, H / 2, 300);
        need(mine("Tablet settings"), "the options");
        home();
        assertTrue("home did not close the options", d.wait(Until.gone(mine("Tablet settings")), 4000));

        assertFalse("it crashed along the way", new File(app.getFilesDir(), "crash.txt").exists());
        step("ALL STEPS PASSED");
    }
}
