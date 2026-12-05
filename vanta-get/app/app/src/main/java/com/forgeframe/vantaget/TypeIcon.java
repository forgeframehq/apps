package com.forgeframe.vantaget;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** A coloured tile with the file's ending on it. Drawn in code: no image files. */
final class TypeIcon extends Drawable {
    private static final Set<String> ARCHIVE = set("zip", "rar", "7z", "tar", "gz", "xz", "bz2", "iso", "img", "bin");
    private static final Set<String> VIDEO = set("mp4", "mkv", "avi", "mov", "webm", "ts", "m4v");
    private static final Set<String> AUDIO = set("mp3", "wav", "flac", "m4a", "ogg", "aac", "opus");
    private static final Set<String> DOC = set("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub");

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String label;
    private final int color;

    TypeIcon(String name) {
        String ext = App.ext(name);
        if (ARCHIVE.contains(ext)) color = Ui.ACCENT;
        else if (VIDEO.contains(ext)) color = 0xFFD9486A;
        else if (AUDIO.contains(ext)) color = 0xFFE08A2B;
        else if (DOC.contains(ext)) color = 0xFF3D7BFF;
        else if (ext.equals("apk")) color = 0xFF3FAE6B;
        else color = 0xFF3A3449;
        label = (ext.length() > 4 ? ext.substring(0, 4) : ext).toUpperCase(Locale.US);
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    @Override
    public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height();
        float x = getBounds().left, y = getBounds().top;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        float r = w * 0.22f;
        c.drawRoundRect(new RectF(x + w * 0.06f, y + h * 0.06f, x + w * 0.94f, y + h * 0.94f), r, r, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        String text = label.isEmpty() ? "↓" : label;
        paint.setTextSize(h * (text.length() > 3 ? 0.24f : 0.29f));
        Paint.FontMetrics m = paint.getFontMetrics();
        c.drawText(text, x + w / 2, y + h / 2 - (m.ascent + m.descent) / 2, paint);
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
