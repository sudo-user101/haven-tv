package com.homeswitch.ui;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

/**
 * A profile picture in Apple's monogram style (Contacts / Apple TV): a soft, muted gradient
 * in the profile's colour — lighter at the top, deeper at the bottom — a faint glossy
 * highlight, and a clean white initial.
 */
public final class Avatar extends Drawable {
    private final String initial;
    private final int color;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public Avatar(String name, int color) {
        this.initial = name == null || name.trim().isEmpty() ? "?" : name.trim().substring(0, 1).toUpperCase();
        this.color = color;
    }

    /** {top, bottom} gradient for a profile colour: desaturated towards Apple's slate greys. */
    public static int[] tones(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        float s = Math.min(hsv[1], 0.42f) * 0.85f;          // muted, never neon
        int top = Color.HSVToColor(new float[]{hsv[0], s * 0.70f, 0.80f});
        int bottom = Color.HSVToColor(new float[]{hsv[0], s, 0.55f});
        return new int[]{top, bottom};
    }

    /** The same soft circle, for anything else drawn in the profile circle. */
    public static void paintCircle(Canvas c, Paint p, float cx, float cy, float r, int color) {
        int[] t = tones(color);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, cy - r, 0, cy + r, t[0], t[1], Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        // glossy top highlight, very subtle
        p.setShader(new RadialGradient(cx, cy - r * 0.9f, r * 1.1f, Color.argb(70, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        float r = Math.min(b.width(), b.height()) / 2f, cx = b.exactCenterX(), cy = b.exactCenterY();
        paintCircle(c, p, cx, cy, r, color);
        drawInitial(c, p, cx, cy, r, Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    void drawPlate(Canvas canvas, Paint paint, float radius) {
        paintCircle(canvas, paint, radius, radius, radius, color);
    }

    void drawInitial(Canvas c, Paint p, float cx, float cy, float r, Typeface typeface) {
        p.setColor(Color.WHITE);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(typeface);
        p.setTextSize(r * 0.98f);
        p.setShadowLayer(r * 0.08f, 0, r * 0.04f, Color.argb(60, 0, 0, 0));
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(initial, cx, cy - (fm.ascent + fm.descent) / 2f, p);
        p.clearShadowLayer();
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
