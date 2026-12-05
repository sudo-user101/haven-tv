package com.homeswitch.tv;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Simple, crisp white symbols drawn in code (no image assets), optionally on an
 * Apple-style rounded-square colour tile. Shared look for Settings and Control Center.
 */
final class Glyph extends Drawable {

    static final int GEAR = 0, HOUSE = 1, GRID = 2, PERSON = 3, AIRPLAY = 4, SUN = 5, SPEAKER = 6, WIFI = 7,
            REMOTE = 8, TOGGLES = 9, INFO = 10, ANDROID = 11, POWER = 12, PLAY = 13, PAUSE = 14, NEXT = 15,
            PREV = 16, MOON = 17, DOCK = 18, SETTINGS = 19;

    /** Apple's Settings look: light silver tile, dark graphite gear. */
    static final int[] SILVER = {0xFFEDEDF1, 0xFFB4B4BB};
    static final int GRAPHITE = 0xFF3A3A3F;

    /** Apple-like tile colours (top, bottom). */
    static final int[] GRAY = {0xFF8E8E93, 0xFF636366}, BLUE = {0xFF3A9BFF, 0xFF0A6CE8}, INDIGO = {0xFF7472F0, 0xFF4644C8},
            GREEN = {0xFF3EDC6A, 0xFF22A447}, PINK = {0xFFFF5A7A, 0xFFE0264F}, ORANGE = {0xFFFFAA33, 0xFFF07C00},
            TEAL = {0xFF5AD2E8, 0xFF2A9FC0}, DARK = {0xFF4A4A50, 0xFF2C2C30};

    private final int type;
    private final int[] tile;        // null = symbol only
    private int color = Color.WHITE;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    Glyph(int type, int[] tile) {
        this.type = type;
        this.tile = tile;
    }

    Glyph tint(int c) { color = c; return this; }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        float size = Math.min(b.width(), b.height());
        float cx = b.exactCenterX(), cy = b.exactCenterY();
        int layer = c.saveLayer(b.left, b.top, b.right, b.bottom, null);
        if (tile != null) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, b.top, 0, b.bottom, tile[0], tile[1], Shader.TileMode.CLAMP));
            float r = size * 0.225f;
            c.drawRoundRect(new RectF(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2), r, r, p);
            p.setShader(null);
            size *= 0.56f;
        }
        // The symbol gets its own layer so its cut-outs (gear hole, door…) never punch through the tile.
        int symbolLayer = c.saveLayer(b.left, b.top, b.right, b.bottom, null);
        p.setColor(color);
        symbol(c, cx, cy, size / 2f);
        c.restoreToCount(symbolLayer);
        c.restoreToCount(layer);
    }

    private void fill() { p.setStyle(Paint.Style.FILL); p.setXfermode(null); p.setColor(color); }

    private void stroke(float w) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); p.setXfermode(null); p.setColor(color); }

    private void clear() { p.setStyle(Paint.Style.FILL); p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR)); }

    private void symbol(Canvas c, float x, float y, float r) {
        Path path = new Path();
        switch (type) {
            case GEAR: {
                fill();
                for (int i = 0; i < 8; i++) {
                    c.save();
                    c.rotate(i * 45f, x, y);
                    c.drawRoundRect(new RectF(x - r * 0.17f, y - r, x + r * 0.17f, y - r * 0.5f), r * 0.06f, r * 0.06f, p);
                    c.restore();
                }
                c.drawCircle(x, y, r * 0.72f, p);
                clear();
                c.drawCircle(x, y, r * 0.3f, p);
                fill();
                break;
            }
            case HOUSE: {
                fill();
                path.moveTo(x, y - r * 0.95f);
                path.lineTo(x + r, y - r * 0.05f);
                path.lineTo(x + r * 0.72f, y - r * 0.05f);
                path.lineTo(x + r * 0.72f, y + r * 0.85f);
                path.lineTo(x - r * 0.72f, y + r * 0.85f);
                path.lineTo(x - r * 0.72f, y - r * 0.05f);
                path.lineTo(x - r, y - r * 0.05f);
                path.close();
                c.drawPath(path, p);
                clear();
                c.drawRoundRect(new RectF(x - r * 0.2f, y + r * 0.3f, x + r * 0.2f, y + r * 0.86f), r * 0.06f, r * 0.06f, p);
                break;
            }
            case GRID: case DOCK: {
                fill();
                float s = r * 0.8f, g = r * 0.16f;
                if (type == DOCK) {
                    for (int i = -1; i <= 1; i++) c.drawRoundRect(new RectF(x + i * (s * 0.7f + g) - s * 0.35f, y - s * 0.35f, x + i * (s * 0.7f + g) + s * 0.35f, y + s * 0.35f), r * 0.14f, r * 0.14f, p);
                    break;
                }
                for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) {
                    float l = x - s - g / 2 + i * (s + g), t = y - s - g / 2 + j * (s + g);
                    c.drawRoundRect(new RectF(l, t, l + s, t + s), r * 0.2f, r * 0.2f, p);
                }
                break;
            }
            case PERSON: {
                fill();
                c.drawCircle(x, y - r * 0.38f, r * 0.42f, p);
                c.drawArc(new RectF(x - r * 0.85f, y + r * 0.15f, x + r * 0.85f, y + r * 1.6f), 180, 180, true, p);
                break;
            }
            case AIRPLAY: {
                stroke(r * 0.16f);
                c.drawRoundRect(new RectF(x - r, y - r * 0.85f, x + r, y + r * 0.45f), r * 0.16f, r * 0.16f, p);
                clear();
                path.moveTo(x, y - r * 0.05f);
                path.lineTo(x + r * 0.75f, y + r * 0.95f);
                path.lineTo(x - r * 0.75f, y + r * 0.95f);
                path.close();
                c.drawPath(path, p);
                fill();
                Path t = new Path();
                t.moveTo(x, y + r * 0.15f);
                t.lineTo(x + r * 0.55f, y + r * 0.95f);
                t.lineTo(x - r * 0.55f, y + r * 0.95f);
                t.close();
                c.drawPath(t, p);
                break;
            }
            case SUN: {
                fill();
                c.drawCircle(x, y, r * 0.42f, p);
                stroke(r * 0.14f);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    c.drawLine(x + (float) Math.cos(a) * r * 0.66f, y + (float) Math.sin(a) * r * 0.66f,
                            x + (float) Math.cos(a) * r * 0.95f, y + (float) Math.sin(a) * r * 0.95f, p);
                }
                break;
            }
            case SPEAKER: {
                fill();
                path.moveTo(x - r * 0.95f, y - r * 0.3f);
                path.lineTo(x - r * 0.5f, y - r * 0.3f);
                path.lineTo(x + r * 0.05f, y - r * 0.8f);
                path.lineTo(x + r * 0.05f, y + r * 0.8f);
                path.lineTo(x - r * 0.5f, y + r * 0.3f);
                path.lineTo(x - r * 0.95f, y + r * 0.3f);
                path.close();
                c.drawPath(path, p);
                stroke(r * 0.13f);
                c.drawArc(new RectF(x - r * 0.25f, y - r * 0.45f, x + r * 0.6f, y + r * 0.45f), -50, 100, false, p);
                c.drawArc(new RectF(x - r * 0.45f, y - r * 0.8f, x + r * 0.95f, y + r * 0.8f), -50, 100, false, p);
                break;
            }
            case WIFI: {
                stroke(r * 0.17f);
                for (int i = 0; i < 3; i++) {
                    float rr = r * (0.38f + i * 0.33f);
                    c.drawArc(new RectF(x - rr, y + r * 0.55f - rr, x + rr, y + r * 0.55f + rr), 225, 90, false, p);
                }
                fill();
                c.drawCircle(x, y + r * 0.55f, r * 0.13f, p);
                break;
            }
            case REMOTE: {
                stroke(r * 0.13f);
                c.drawRoundRect(new RectF(x - r * 0.42f, y - r, x + r * 0.42f, y + r), r * 0.3f, r * 0.3f, p);
                fill();
                c.drawCircle(x, y - r * 0.45f, r * 0.2f, p);
                c.drawCircle(x, y + r * 0.15f, r * 0.08f, p);
                c.drawCircle(x, y + r * 0.45f, r * 0.08f, p);
                break;
            }
            case TOGGLES: {
                stroke(r * 0.12f);
                c.drawRoundRect(new RectF(x - r, y - r * 0.8f, x + r, y - r * 0.12f), r * 0.34f, r * 0.34f, p);
                c.drawRoundRect(new RectF(x - r, y + r * 0.12f, x + r, y + r * 0.8f), r * 0.34f, r * 0.34f, p);
                fill();
                c.drawCircle(x + r * 0.62f, y - r * 0.46f, r * 0.22f, p);
                c.drawCircle(x - r * 0.62f, y + r * 0.46f, r * 0.22f, p);
                break;
            }
            case INFO: {
                stroke(r * 0.12f);
                c.drawCircle(x, y, r * 0.92f, p);
                fill();
                c.drawCircle(x, y - r * 0.42f, r * 0.11f, p);
                c.drawRoundRect(new RectF(x - r * 0.09f, y - r * 0.15f, x + r * 0.09f, y + r * 0.55f), r * 0.06f, r * 0.06f, p);
                break;
            }
            case ANDROID: {
                fill();
                c.drawArc(new RectF(x - r * 0.75f, y - r * 0.75f, x + r * 0.75f, y + r * 0.15f), 180, 180, true, p);
                c.drawRoundRect(new RectF(x - r * 0.75f, y - r * 0.2f + r * 0.1f, x + r * 0.75f, y + r * 0.8f), r * 0.12f, r * 0.12f, p);
                clear();
                c.drawCircle(x - r * 0.3f, y - r * 0.38f, r * 0.08f, p);
                c.drawCircle(x + r * 0.3f, y - r * 0.38f, r * 0.08f, p);
                c.drawRect(x - r, y - r * 0.18f, x + r, y - r * 0.08f, p);
                break;
            }
            case POWER: {
                stroke(r * 0.15f);
                c.drawArc(new RectF(x - r * 0.8f, y - r * 0.75f, x + r * 0.8f, y + r * 0.85f), -60, 300, false, p);
                c.drawLine(x, y - r * 0.95f, x, y - r * 0.05f, p);
                break;
            }
            case PLAY: {
                fill();
                path.moveTo(x - r * 0.5f, y - r * 0.75f);
                path.lineTo(x + r * 0.75f, y);
                path.lineTo(x - r * 0.5f, y + r * 0.75f);
                path.close();
                c.drawPath(path, p);
                break;
            }
            case PAUSE: {
                fill();
                c.drawRoundRect(new RectF(x - r * 0.6f, y - r * 0.75f, x - r * 0.15f, y + r * 0.75f), r * 0.08f, r * 0.08f, p);
                c.drawRoundRect(new RectF(x + r * 0.15f, y - r * 0.75f, x + r * 0.6f, y + r * 0.75f), r * 0.08f, r * 0.08f, p);
                break;
            }
            case NEXT: case PREV: {
                fill();
                float d = type == NEXT ? 1 : -1;
                for (int i = 0; i < 2; i++) {
                    Path t = new Path();
                    float o = (i == 0 ? -0.55f : 0.15f) * d;
                    t.moveTo(x + o * r, y - r * 0.55f);
                    t.lineTo(x + (o + 0.7f * d) * r, y);
                    t.lineTo(x + o * r, y + r * 0.55f);
                    t.close();
                    c.drawPath(t, p);
                }
                break;
            }
            case SETTINGS: {
                // Fine-toothed outer ring, a gap, an inner ring, six spokes and a hub — like Apple's Settings icon.
                fill();
                for (int i = 0; i < 36; i++) {
                    c.save();
                    c.rotate(i * 10f, x, y);
                    c.drawRoundRect(new RectF(x - r * 0.05f, y - r, x + r * 0.05f, y - r * 0.8f), r * 0.025f, r * 0.025f, p);
                    c.restore();
                }
                c.drawCircle(x, y, r * 0.85f, p);
                clear();
                c.drawCircle(x, y, r * 0.71f, p);
                fill();
                c.drawCircle(x, y, r * 0.63f, p);
                clear();
                c.drawCircle(x, y, r * 0.53f, p);
                fill();
                for (int i = 0; i < 3; i++) {
                    c.save();
                    c.rotate(i * 60f + 30f, x, y);
                    c.drawRoundRect(new RectF(x - r * 0.56f, y - r * 0.055f, x + r * 0.56f, y + r * 0.055f), r * 0.05f, r * 0.05f, p);
                    c.restore();
                }
                c.drawCircle(x, y, r * 0.2f, p);
                clear();
                c.drawCircle(x, y, r * 0.075f, p);
                fill();
                break;
            }
            case MOON: {
                fill();
                c.drawCircle(x, y, r * 0.8f, p);
                clear();
                c.drawCircle(x + r * 0.42f, y - r * 0.32f, r * 0.68f, p);
                break;
            }
        }
        p.setXfermode(null);
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
