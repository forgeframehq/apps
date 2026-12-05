package com.forgeframe.vantadocs;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Colours, sizes and small view builders. Everything is drawn in code, so there are no layout files. */
final class Ui {
    static final int BG = 0xFF000000;
    static final int CARD = 0xFF14111C;
    static final int CARD_HI = 0xFF241A3D;
    static final int ACCENT = 0xFF8B3DFF;
    static final int ACCENT_DOWN = 0xFF6D2BD1;
    static final int ACCENT_SOFT = 0xFFC2A6FF;
    static final int TEXT = 0xFFFFFFFF;
    static final int DIM = 0xFFA9A3B8;
    static final int EDGE = 0xFF2A2438;
    static final int DANGER = 0xFFFF6B86;
    static final int GOOD = 0xFF5BE3A0;

    private Ui() {
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable round(Context c, int fill, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radius));
        return g;
    }

    /** Background that darkens or lights up while a finger is on it. */
    static Drawable pressable(Context c, int fill, int pressed, float radius) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, round(c, pressed, radius));
        // A white outline shows where the TV remote is.
        GradientDrawable focused = round(c, pressed, radius);
        focused.setStroke(dp(c, 2), TEXT);
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{}, round(c, fill, radius));
        return s;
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

    private static TextView button(Context c, String label, int color, Drawable bg, View.OnClickListener l) {
        TextView b = text(c, label, 15, color, true);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setBackground(bg);
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        b.setMinHeight(dp(c, 50));
        b.setMinimumHeight(dp(c, 50));
        b.setClickable(true);
        b.setFocusable(true);
        b.setContentDescription(label);
        b.setOnClickListener(l);
        return b;
    }

    /** The one filled button on a screen. */
    static TextView primary(Context c, String label, View.OnClickListener l) {
        return button(c, label, TEXT, pressable(c, ACCENT, ACCENT_DOWN, 14), l);
    }

    static TextView secondary(Context c, String label, View.OnClickListener l) {
        return button(c, label, TEXT, pressable(c, CARD, CARD_HI, 14), l);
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

    static String date(long ms) {
        if (ms <= 0) {
            return "";
        }
        return new SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(new Date(ms));
    }

    static String count(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }
}
