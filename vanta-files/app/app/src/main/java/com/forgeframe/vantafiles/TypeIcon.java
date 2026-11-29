package com.forgeframe.vantafiles;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import java.io.File;
import java.util.Locale;

/** A small drawn icon: a folder, or a page with a coloured band showing the file type. */
final class TypeIcon extends Drawable {
    private final String label;
    private final int color;
    private final int kind;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    static final int FOLDER = 0, PAGE = 1, DRIVE = 2, GLYPH = 3;

    TypeIcon(int kind, String label, int color) {
        this.kind = kind;
        this.label = label == null ? "" : label;
        this.color = color;
    }

    static TypeIcon folder() {
        return new TypeIcon(FOLDER, "", Ui.ACCENT);
    }

    static TypeIcon drive(boolean usb) {
        return new TypeIcon(DRIVE, usb ? "USB" : "", usb ? 0xFF2EC4FF : Ui.ACCENT);
    }

    static TypeIcon forFile(File f) {
        if (f.isDirectory()) {
            return folder();
        }
        String e = Tools.ext(f.getName());
        String label = e.isEmpty() ? "FILE" : e.toUpperCase(Locale.US);
        if (label.length() > 4) {
            label = label.substring(0, 4);
        }
        int c;
        switch (Tools.kind(e)) {
            case Tools.APK: c = 0xFF3DDC84; break;
            case Tools.VIDEO: c = 0xFFFF5C7A; break;
            case Tools.AUDIO: c = 0xFFFFB020; break;
            case Tools.IMAGE: c = 0xFF2EC4FF; break;
            case Tools.ARCHIVE: c = 0xFF9AA0A6; break;
            case Tools.TEXT: c = 0xFF8B8FA3; break;
            default: c = 0xFF6E5A9E; break;
        }
        return new TypeIcon(PAGE, label, c);
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float w = b.width(), h = b.height(), x = b.left, y = b.top;
        paint.setStyle(Paint.Style.FILL);
        if (kind == FOLDER) {
            paint.setColor(color);
            c.drawRoundRect(new RectF(x + w * 0.08f, y + h * 0.20f, x + w * 0.46f, y + h * 0.38f), w * 0.05f, w * 0.05f, paint);
            c.drawRoundRect(new RectF(x + w * 0.08f, y + h * 0.28f, x + w * 0.92f, y + h * 0.82f), w * 0.09f, w * 0.09f, paint);
            paint.setColor(0x33FFFFFF);
            c.drawRoundRect(new RectF(x + w * 0.08f, y + h * 0.40f, x + w * 0.92f, y + h * 0.82f), w * 0.09f, w * 0.09f, paint);
            return;
        }
        if (kind == DRIVE) {
            paint.setColor(0xFF2A2438);
            c.drawRoundRect(new RectF(x + w * 0.08f, y + h * 0.30f, x + w * 0.92f, y + h * 0.74f), w * 0.1f, w * 0.1f, paint);
            paint.setColor(color);
            c.drawCircle(x + w * 0.76f, y + h * 0.52f, w * 0.06f, paint);
            if (!label.isEmpty()) {
                drawLabel(c, x + w * 0.42f, y + h * 0.59f, h * 0.2f);
            }
            return;
        }
        if (kind == GLYPH) {
            drawGlyph(c, x, y, w, h);
            return;
        }
        paint.setColor(0xFF2A2438);
        c.drawRoundRect(new RectF(x + w * 0.18f, y + h * 0.08f, x + w * 0.82f, y + h * 0.92f), w * 0.08f, w * 0.08f, paint);
        paint.setColor(color);
        c.drawRoundRect(new RectF(x + w * 0.06f, y + h * 0.50f, x + w * 0.94f, y + h * 0.78f), w * 0.05f, w * 0.05f, paint);
        drawLabel(c, x + w / 2, y + h * 0.71f, h * (label.length() > 3 ? 0.17f : 0.21f));
    }

    /** Simple line pictures for the side menu: install, apps, phone, clean up. */
    private void drawGlyph(Canvas c, float x, float y, float w, float h) {
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(w * 0.085f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        switch (label) {
            case "APK": {   // arrow into a tray
                c.drawLine(x + w * 0.5f, y + h * 0.12f, x + w * 0.5f, y + h * 0.58f, paint);
                c.drawLine(x + w * 0.30f, y + h * 0.40f, x + w * 0.5f, y + h * 0.60f, paint);
                c.drawLine(x + w * 0.70f, y + h * 0.40f, x + w * 0.5f, y + h * 0.60f, paint);
                android.graphics.Path p = new android.graphics.Path();
                p.moveTo(x + w * 0.14f, y + h * 0.62f);
                p.lineTo(x + w * 0.14f, y + h * 0.86f);
                p.lineTo(x + w * 0.86f, y + h * 0.86f);
                p.lineTo(x + w * 0.86f, y + h * 0.62f);
                c.drawPath(p, paint);
                break;
            }
            case "APP": {   // four tiles
                paint.setStyle(Paint.Style.FILL);
                float s = w * 0.30f, g = w * 0.12f, o = w * 0.14f;
                for (int i = 0; i < 4; i++) {
                    float lx = x + o + (i % 2) * (s + g), ty = y + o + (i / 2) * (s + g);
                    c.drawRoundRect(new RectF(lx, ty, lx + s, ty + s), w * 0.07f, w * 0.07f, paint);
                }
                break;
            }
            case "WEB": {   // phone with signal
                c.drawRoundRect(new RectF(x + w * 0.16f, y + h * 0.12f, x + w * 0.52f, y + h * 0.88f), w * 0.08f, w * 0.08f, paint);
                c.drawArc(new RectF(x + w * 0.52f, y + h * 0.30f, x + w * 0.80f, y + h * 0.58f), -60, 120, false, paint);
                c.drawArc(new RectF(x + w * 0.48f, y + h * 0.16f, x + w * 0.96f, y + h * 0.72f), -55, 110, false, paint);
                break;
            }
            default: {      // storage ring, mostly free
                paint.setColor(0x55FFFFFF);
                RectF r = new RectF(x + w * 0.16f, y + h * 0.16f, x + w * 0.84f, y + h * 0.84f);
                c.drawArc(r, 0, 360, false, paint);
                paint.setColor(color);
                c.drawArc(r, -90, 250, false, paint);
                break;
            }
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawLabel(Canvas c, float cx, float baseline, float size) {
        paint.setColor(0xFFFFFFFF);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(size);
        c.drawText(label, cx, baseline, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        paint.setColorFilter(cf);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public int getIntrinsicWidth() {
        return 96;
    }

    @Override
    public int getIntrinsicHeight() {
        return 96;
    }
}
