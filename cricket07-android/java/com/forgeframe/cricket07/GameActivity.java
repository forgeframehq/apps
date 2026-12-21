package com.forgeframe.cricket07;

import android.os.Bundle;
import android.view.WindowManager;
import android.widget.RelativeLayout;

import org.libsdl.app.SDLActivity;

import java.io.File;

/** Runs the game (libmain.so) in SDL's activity with the on-screen controls on top. */
public class GameActivity extends SDLActivity {
    static native void key(int usage, boolean down);
    static native boolean inMenu();
    static native void logTo(String path);

    private ControlsView controls;

    @Override protected String[] getLibraries() { return new String[] { "SDL2", "main" }; }

    @Override protected String[] getArguments() { return new String[] { ImportActivity.gameDir(this).getPath() }; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (mBrokenLibraries) return;   // SDL is showing why
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        logTo(new File(getExternalFilesDir(null), "log.txt").getPath());
        controls = new ControlsView(this);
        mLayout.addView(controls, new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
    }

    @Override protected void onPause() {
        if (controls != null) controls.releaseAll();
        super.onPause();
    }

    /** Back pauses the game (Esc) instead of closing it. */
    @Override public void onBackPressed() {
        if (controls != null) controls.tapEscape();
    }
}
