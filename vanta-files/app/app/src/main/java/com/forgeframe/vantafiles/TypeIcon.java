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

    static final int FOLDER = 0, PAGE = 1, DRIVE = 2;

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
        paint.setColor(0xFF2A2438);
        c.drawRoundRect(new RectF(x + w * 0.18f, y + h * 0.08f, x + w * 0.82f, y + h * 0.92f), w * 0.08f, w * 0.08f, paint);
        paint.setColor(color);
        c.drawRoundRect(new RectF(x + w * 0.06f, y + h * 0.50f, x + w * 0.94f, y + h * 0.78f), w * 0.05f, w * 0.05f, paint);
        drawLabel(c, x + w / 2, y + h * 0.71f, h * (label.length() > 3 ? 0.17f : 0.21f));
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
