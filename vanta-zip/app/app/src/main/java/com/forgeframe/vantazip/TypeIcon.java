package com.forgeframe.vantazip;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** A folder shape, or a coloured tile with the file's extension on it. Drawn in code: no image files. */
final class TypeIcon extends Drawable {
    private static final Set<String> IMAGE = set("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "svg");
    private static final Set<String> VIDEO = set("mp4", "mkv", "avi", "mov", "webm", "3gp", "ts", "m4v");
    private static final Set<String> AUDIO = set("mp3", "wav", "flac", "m4a", "ogg", "aac", "opus");
    private static final Set<String> DOC = set("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "epub");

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
        String ext = Files.ext(name);
        int color;
        if (Files.isArchive(name)) color = Ui.ACCENT;
        else if (IMAGE.contains(ext)) color = 0xFF1FA89A;
        else if (VIDEO.contains(ext)) color = 0xFFD9486A;
        else if (AUDIO.contains(ext)) color = 0xFFE08A2B;
        else if (DOC.contains(ext)) color = 0xFF3D7BFF;
        else if (ext.equals("apk")) color = 0xFF3FAE6B;
        else color = 0xFF3A3449;
        String l = ext.length() > 4 ? ext.substring(0, 4) : ext;
        return new TypeIcon(false, l.toUpperCase(Locale.US), color);
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    @Override
    public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height();
        float x = getBounds().left, y = getBounds().top;
        paint.setStyle(Paint.Style.FILL);
        if (folder) {
            paint.setColor(color);
            Path p = new Path();
            float r = w * 0.08f;
            p.addRoundRect(new RectF(x + w * 0.08f, y + h * 0.20f, x + w * 0.50f, y + h * 0.50f), r, r, Path.Direction.CW);
            p.addRoundRect(new RectF(x + w * 0.08f, y + h * 0.30f, x + w * 0.92f, y + h * 0.82f), r, r, Path.Direction.CW);
            c.drawPath(p, paint);
            return;
        }
        paint.setColor(color);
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
