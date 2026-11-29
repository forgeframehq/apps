package com.forgeframe.vantafiles;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import java.util.Locale;

/** Colours, sizes and small view builders. Everything is drawn in code, so there are no layout files. */
final class Ui {
    static final int BG = 0xFF000000;
    static final int RAIL = 0xFF07060B;
    static final int TILE = 0xFF14111C;
    static final int TILE_FOCUS = 0xFF241A3D;
    static final int ACCENT = 0xFF8B3DFF;
    static final int ACCENT_SOFT = 0xFFC2A6FF;
    static final int TEXT = 0xFFFFFFFF;
    static final int DIM = 0xFFA9A3B8;
    static final int EDGE = 0x30FFFFFF;
    static final int DANGER = 0xFFFF6B86;
    static final int GOOD = 0xFF5BE3A0;

    private Ui() {
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable round(Context c, int fill, int stroke, float radius, float strokeWidth) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radius));
        if (stroke != 0) {
            g.setStroke(dp(c, strokeWidth), stroke);
        }
        return g;
    }

    /** Dark tile that lights up with the accent ring when the remote is on it. */
    static StateListDrawable focusable(Context c, float radius) {
        StateListDrawable s = new StateListDrawable();
        Drawable on = round(c, TILE_FOCUS, ACCENT, radius, 2);
        s.addState(new int[]{android.R.attr.state_focused}, on);
        s.addState(new int[]{android.R.attr.state_pressed}, on);
        s.addState(new int[]{}, round(c, TILE, 0, radius, 0));
        return s;
    }

    static Drawable listSelector(Context c) {
        return round(c, TILE_FOCUS, ACCENT, 12, 2);
    }

    static TextView text(Context c, String t, float sp, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        if (bold) {
            v.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return v;
    }

    static TextView line(Context c, String t, float sp, int color, boolean bold) {
        TextView v = text(c, t, sp, color, bold);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }

    static Button button(Context c, String label, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setBackground(focusable(c, 12));
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        b.setMinHeight(dp(c, 40));
        b.setMinimumHeight(dp(c, 40));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setFocusable(true);
        b.setStateListAnimator(null);
        b.setOnClickListener(l);
        return b;
    }

    static String size(long b) {
        if (b < 1024) {
            return b + " B";
        }
        double k = b / 1024.0;
        if (k < 1024) {
            return String.format(Locale.US, "%.0f KB", k);
        }
        double m = k / 1024;
        if (m < 1024) {
            return String.format(Locale.US, "%.1f MB", m);
        }
        return String.format(Locale.US, "%.2f GB", m / 1024);
    }
}
