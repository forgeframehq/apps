package com.forgeframe.cricket07;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * On-screen controls. They press the PC game's own keys, like the browser version's: a direction pad on the
 * left (two arrows at once for diagonal shots, one at a time in menus), the action keys on the right. A quick
 * tap on Shift, Alt or Ctrl holds it until the next action key is let go, for a lofted shot with one thumb.
 */
class ControlsView extends View {
    private static final int RIGHT = 79, LEFT = 80, DOWN = 81, UP = 82, ESC = 41;
    private static final int[] ARROWS = { RIGHT, LEFT, DOWN, UP };
    private static final int[][] AROUND = { { RIGHT }, { RIGHT, DOWN }, { DOWN }, { DOWN, LEFT }, { LEFT }, { LEFT, UP }, { UP }, { UP, RIGHT } };

    private static class Key {
        final String label; final int usage; final boolean shoulder;
        float x, y, r;
        long since;
        boolean latched, unlatching;
        Key(String label, int usage, boolean shoulder) { this.label = label; this.usage = usage; this.shoulder = shoulder; }
    }

    private final Key[] keys = {
        new Key("S", 22, false), new Key("D", 7, false), new Key("A", 4, false), new Key("W", 26, false),
        new Key("Shift", 225, true), new Key("Alt", 226, true), new Key("Ctrl", 224, true),
        new Key("Space", 44, false), new Key("Enter", 40, false), new Key("Esc", ESC, false),
    };
    private final Set<Integer> held = new HashSet<>();
    private final Map<Integer, Key> fingers = new HashMap<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int padFinger = -1;
    private float padX, padY, padR, knobX, knobY;

    ControlsView(Context c) {
        super(c);
        setContentDescription("Game controls");
        ink.setColor(0xCCFFFFFF);
        ink.setTextAlign(Paint.Align.CENTER);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        float u = Math.min(h, w * 9f / 16) / 100f;   // sizes in hundredths of the screen's height
        padR = 21 * u; padX = 28 * u; padY = h - 27 * u;
        float cx = w - 27 * u, cy = h - 27 * u, d = 14 * u;
        place(0, cx, cy + d, 8.5f * u); place(1, cx + d, cy, 8.5f * u);
        place(2, cx - d, cy, 8.5f * u); place(3, cx, cy - d, 8.5f * u);
        place(4, w - 14 * u, h - 62 * u, 7 * u); place(5, w - 31 * u, h - 62 * u, 7 * u);
        place(6, 14 * u, h - 62 * u, 7 * u); place(7, 31 * u, h - 62 * u, 7 * u);
        place(8, w / 2f + 9 * u, 8 * u, 6 * u); place(9, w / 2f - 9 * u, 8 * u, 6 * u);
        ink.setTextSize(4.2f * u);
    }

    private void place(int i, float x, float y, float r) { keys[i].x = x; keys[i].y = y; keys[i].r = r; }

    private void set(int usage, boolean down) {
        if (down ? held.add(usage) : held.remove(usage)) GameActivity.key(usage, down);
    }

    @Override protected void onDraw(Canvas c) {
        fill.setColor(0x33FFFFFF);
        c.drawCircle(padX, padY, padR, fill);
        fill.setColor(0x66FFFFFF);
        c.drawCircle(padX + knobX * padR * 0.55f, padY + knobY * padR * 0.55f, padR * 0.4f, fill);
        for (Key k : keys) {
            fill.setColor(held.contains(k.usage) ? 0x99FFC107 : 0x33FFFFFF);
            c.drawCircle(k.x, k.y, k.r, fill);
            c.drawText(k.label, k.x, k.y - (ink.ascent() + ink.descent()) / 2, ink);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int i = e.getActionIndex(), id = e.getPointerId(i);
        switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN: case MotionEvent.ACTION_POINTER_DOWN: press(id, e.getX(i), e.getY(i), e.getEventTime()); break;
        case MotionEvent.ACTION_MOVE:
            int p = padFinger < 0 ? -1 : e.findPointerIndex(padFinger);
            if (p >= 0) steer(e.getX(p), e.getY(p));
            break;
        case MotionEvent.ACTION_UP: case MotionEvent.ACTION_POINTER_UP: release(id, e.getEventTime()); break;
        case MotionEvent.ACTION_CANCEL: releaseAll(); break;
        }
        invalidate();
        return true;   // a thumb that misses a control does nothing
    }

    private void press(int id, float x, float y, long now) {
        if (padFinger < 0 && Math.hypot(x - padX, y - padY) < padR * 1.3f) { padFinger = id; steer(x, y); return; }
        for (Key k : keys) {
            if (Math.hypot(x - k.x, y - k.y) > k.r * 1.15f || fingers.containsValue(k)) continue;
            fingers.put(id, k);
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            k.since = now;
            k.unlatching = k.latched;
            k.latched = false;
            set(k.usage, !k.unlatching);
            return;
        }
    }

    private void release(int id, long now) {
        if (id == padFinger) { centre(); return; }
        Key k = fingers.remove(id);
        if (k == null || k.unlatching) return;
        if (k.shoulder && now - k.since < 300) { k.latched = true; return; }
        set(k.usage, false);
        if (!k.shoulder) for (Key s : keys) if (s.latched) { s.latched = false; set(s.usage, false); }
    }

    private void steer(float x, float y) {
        float dx = (x - padX) / padR, dy = (y - padY) / padR, d = (float) Math.hypot(dx, dy);
        boolean menu = GameActivity.inMenu();
        int[] want = {};
        if (d >= 0.28f) {
            double turn = Math.atan2(dy, dx) / (Math.PI / 4);
            want = AROUND[(menu ? 2 * (int) Math.round(turn / 2) + 8 : (int) Math.round(turn) + 8) % 8];
        }
        for (int a : ARROWS) if (!has(want, a)) set(a, false);
        for (int a : want) set(a, true);
        knobX = d > 1 ? dx / d : dx;
        knobY = d > 1 ? dy / d : dy;
    }

    private static boolean has(int[] a, int v) { for (int x : a) if (x == v) return true; return false; }

    private void centre() {
        padFinger = -1;
        knobX = knobY = 0;
        for (int a : ARROWS) set(a, false);
    }

    void releaseAll() {
        centre();
        fingers.clear();
        for (Key k : keys) k.latched = k.unlatching = false;
        for (int u : new HashSet<>(held)) set(u, false);
        invalidate();
    }

    void tapEscape() {
        set(ESC, true);
        postDelayed(() -> set(ESC, false), 80);
    }
}
