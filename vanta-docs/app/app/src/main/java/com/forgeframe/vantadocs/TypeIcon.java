package com.forgeframe.vantadocs;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import java.util.Locale;

/** A folder shape, or a coloured tile with the file's ending on it. Drawn in code: no image files. */
final class TypeIcon extends Drawable {
    private static final int[] COLORS = {0xFF3A3449, 0xFFD9486A, 0xFF3D7BFF, 0xFF2E9E62, 0xFFE08A2B, 0xFF8B3DFF, 0xFF5A546B, 0xFF3A3449};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean folder;
    private final String label;
    private final int color;

    private TypeIcon(boolean folder, String label, int color) {
        this.folder = folder;
        this.label = label;
        this.color = color;
    }

    static TypeIcon folder() {
        return new TypeIcon(true, "", Ui.ACCENT_SOFT);
    }

    static TypeIcon file(String name) {
        String ext = Docs.ext(name);
        String l = ext.length() > 4 ? ext.substring(0, 4) : ext;
        return new TypeIcon(false, l.toUpperCase(Locale.US), COLORS[Docs.group(name)]);
    }

    @Override
    public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height();
        float x = getBounds().left, y = getBounds().top;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        if (folder) {
            Path p = new Path();
            float r = w * 0.08f;
            p.addRoundRect(new RectF(x + w * 0.08f, y + h * 0.20f, x + w * 0.50f, y + h * 0.50f), r, r, Path.Direction.CW);
            p.addRoundRect(new RectF(x + w * 0.08f, y + h * 0.30f, x + w * 0.92f, y + h * 0.82f), r, r, Path.Direction.CW);
            c.drawPath(p, paint);
            return;
        }
        float r = w * 0.22f;
        c.drawRoundRect(new RectF(x + w * 0.06f, y + h * 0.06f, x + w * 0.94f, y + h * 0.94f), r, r, paint);
        if (!label.isEmpty()) {
            paint.setColor(0xFFFFFFFF);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(h * (label.length() > 3 ? 0.24f : 0.29f));
            Paint.FontMetrics m = paint.getFontMetrics();
            c.drawText(label, x + w / 2, y + h / 2 - (m.ascent + m.descent) / 2, paint);
        }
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
}
