package com.homeswitch.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.util.LruCache;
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
public final class Glyph extends Drawable {

    public static final int GEAR = 0, HOUSE = 1, GRID = 2, PERSON = 3, AIRPLAY = 4, SUN = 5, SPEAKER = 6, WIFI = 7,
            REMOTE = 8, TOGGLES = 9, INFO = 10, ANDROID = 11, POWER = 12, PLAY = 13, PAUSE = 14, NEXT = 15,
            PREV = 16, MOON = 17, DOCK = 18, SETTINGS = 19, CLOUD = 20, RAIN = 21, STORM = 22, BOLT = 23, BALL = 24;

    public static final int BELL = 25, DOOR = 26, LOCK = 27, SHIELD = 28, WASHER = 29, HOME_THERMOMETER = 30,
            SPEAKER_SLASH = 31, CAPTIONS = 32, CAPTIONS_ON = 33, BOOKMARK = 34, BOOKMARK_FILLED = 35,
            THUMB_UP = 36, THUMB_UP_FILLED = 37, THUMB_DOWN = 38, THUMB_DOWN_FILLED = 39,
            TRACK_PREVIOUS = 40, TRACK_NEXT = 41, LISTENING_MODE = 42, STATIONS = 43, QUEUE = 44, HEART = 45;

    /** Apple's Settings look: light silver tile, dark graphite gear. */
    public static final int[] SILVER = {0xFFEDEDF1, 0xFFB4B4BB};
    public static final int GRAPHITE = 0xFF3A3A3F;

    /** Apple-like tile colours (top, bottom). */
    public static final int[] GRAY = {0xFF8E8E93, 0xFF636366}, BLUE = {0xFF3A9BFF, 0xFF0A6CE8}, INDIGO = {0xFF7472F0, 0xFF4644C8},
            GREEN = {0xFF3EDC6A, 0xFF22A447}, PINK = {0xFFFF5A7A, 0xFFE0264F}, ORANGE = {0xFFFFAA33, 0xFFF07C00},
            TEAL = {0xFF5AD2E8, 0xFF2A9FC0}, DARK = {0xFF4A4A50, 0xFF2C2C30};

    private final int type;
    private final int[] tile;        // null = symbol only
    private int color = Color.WHITE;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
    };
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private String key;

    public static int cacheBytes() { return CACHE.size(); }
    public static void trimCache() { CACHE.evictAll(); }
    public static void trimCacheHalf() { CACHE.trimToSize(CACHE.maxSize() / 2); }

    public Glyph(int type, int[] tile) {
        this.type = type;
        this.tile = tile;
    }

    public int type() { return type; }

    public Glyph tint(int c) {
        if (color != c) {
            color = c;
            key = null;
            invalidateSelf();
        }
        return this;
    }

    @Override protected void onBoundsChange(Rect bounds) { key = null; }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        int w = b.width(), h = b.height();
        if (w <= 0 || h <= 0) return;
        if (key == null) key = type + ":" + w + ":" + h + ":" + color
                + (tile == null ? "" : ":" + tile[0] + ":" + tile[1]);
        Bitmap bitmap = CACHE.get(key);
        if (bitmap == null) {
            bitmap = rasterize(w, h);
            CACHE.put(key, bitmap);
        }
        c.drawBitmap(bitmap, null, b, bitmapPaint);
    }

    private Bitmap rasterize(int w, int h) {
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bitmap);
        float size = Math.min(w, h), cx = w / 2f, cy = h / 2f;
        if (tile != null) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, 0, h, tile[0], tile[1], Shader.TileMode.CLAMP));
            float r = size * 0.225f;
            c.drawRoundRect(new RectF(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2), r, r, p);
            p.setShader(null);
            size *= 0.56f;
        }
        // Cut-outs affect only the symbol, leaving the tile underneath intact.
        Bitmap ink = tile == null ? bitmap : Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        p.setColor(color);
        symbol(tile == null ? c : new Canvas(ink), cx, cy, size / 2f);
        if (tile != null) {
            c.drawBitmap(ink, 0, 0, null);
            ink.recycle();
        }
        return bitmap;
    }

    public void drawAvatarSymbol(Canvas canvas, int size) {
        float radius = size * (type == BELL ? .245f : .25f);
        p.setShadowLayer(size * .04f, 0, size * .02f, 0x3c000000);
        avatarStroke = size * .085f;
        symbol(canvas, size * .5f, size * .5f, radius);
        avatarStroke = 0;
        p.clearShadowLayer();
    }

    private float avatarStroke;

    private void fill() { p.setStyle(Paint.Style.FILL); p.setXfermode(null); p.setColor(color); }

    private void stroke(float w) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(avatarStroke > 0 ? avatarStroke : w); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); p.setXfermode(null); p.setColor(color); }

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
            case SPEAKER_SLASH:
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
                if (type == SPEAKER_SLASH) {
                    p.setStrokeWidth(r * .42f);
                    p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
                    c.drawLine(x - r * .75f, y - r * .76f, x + r * .76f, y + r * .76f, p);
                    stroke(r * .16f);
                    c.drawLine(x - r * .75f, y - r * .76f, x + r * .76f, y + r * .76f, p);
                    break;
                }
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
            case HEART: {
                stroke(r * .14f);
                Path heart = new Path();
                heart.moveTo(x, y + r * .83f);
                heart.cubicTo(x - r * 1.55f, y - r * .08f, x - r, y - r * 1.36f, x, y - r * .45f);
                heart.cubicTo(x + r, y - r * 1.36f, x + r * 1.55f, y - r * .08f, x, y + r * .83f);
                heart.close();
                c.drawPath(heart, p);
                break;
            }
            case QUEUE: {
                stroke(r * .15f);
                for (int row = -1; row <= 1; row++) {
                    float lineY = y + row * r * .52f;
                    c.drawLine(x - r * .37f, lineY, x + r * .86f, lineY, p);
                    c.drawPoint(x - r * .80f, lineY, p);
                }
                break;
            }
            case STATIONS: {
                stroke(r * .13f);
                RectF outer = new RectF(x - r, y - r * .86f, x + r, y + r * .86f);
                RectF inner = new RectF(x - r * .62f, y - r * .54f, x + r * .62f, y + r * .54f);
                c.drawArc(outer, -48, 96, false, p);
                c.drawArc(outer, 132, 96, false, p);
                c.drawArc(inner, -48, 96, false, p);
                c.drawArc(inner, 132, 96, false, p);
                fill();
                c.drawCircle(x, y, r * .19f, p);
                break;
            }
            case LISTENING_MODE: {
                stroke(r * .15f);
                c.drawLine(x - r * .18f, y + r * .44f, x - r * .18f, y - r * .72f, p);
                c.drawLine(x - r * .18f, y - r * .72f, x + r * .16f, y - r * .50f, p);
                c.drawLine(x + r * .26f, y + r * .57f, x + r * .26f, y + r * .10f, p);
                c.drawLine(x + r * .55f, y + r * .57f, x + r * .55f, y - r * .16f, p);
                c.drawLine(x + r * .84f, y + r * .57f, x + r * .84f, y + r * .25f, p);
                fill();
                c.drawOval(x - r * .82f, y + r * .24f, x - r * .10f, y + r * .69f, p);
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
            case CAPTIONS:
            case CAPTIONS_ON: {
                RectF frame = new RectF(x - r * .95f, y - r * .65f, x + r * .95f, y + r * .65f);
                boolean on = type == CAPTIONS_ON;
                if (on) fill(); else stroke(r * .13f);
                c.drawRoundRect(frame, r * .21f, r * .21f, p);
                stroke(r * .135f);
                if (on) p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
                for (int side = -1; side <= 1; side += 2) {
                    float cx = x + side * r * .36f;
                    c.drawArc(new RectF(cx - r * .22f, y - r * .24f, cx + r * .22f, y + r * .24f),
                            45, 270, false, p);
                }
                p.setXfermode(null);
                break;
            }
            case BOOKMARK:
            case BOOKMARK_FILLED: {
                if (type == BOOKMARK) stroke(r * .10f);     // fine line, like SF Symbols' regular weight
                else fill();
                path.moveTo(x - r * .53f, y - r * .83f);
                path.lineTo(x + r * .53f, y - r * .83f);
                path.lineTo(x + r * .53f, y + r * .83f);
                path.lineTo(x, y + r * .40f);
                path.lineTo(x - r * .53f, y + r * .83f);
                path.close();
                c.drawPath(path, p);
                break;
            }
            case THUMB_UP:
            case THUMB_UP_FILLED:
            case THUMB_DOWN:
            case THUMB_DOWN_FILLED: {
                boolean down = type == THUMB_DOWN || type == THUMB_DOWN_FILLED;
                c.save();
                c.translate(x, y);
                c.scale(r, down ? -r : r);
                if (type == THUMB_UP_FILLED || type == THUMB_DOWN_FILLED) fill();
                else stroke(.14f);
                path.moveTo(-.30f, .69f);
                path.lineTo(-.30f, -.08f);
                path.cubicTo(-.30f, -.18f, -.22f, -.30f, -.10f, -.43f);
                path.cubicTo(.01f, -.56f, .10f, -.72f, .13f, -.85f);
                path.cubicTo(.17f, -1.00f, .43f, -.92f, .44f, -.72f);
                path.cubicTo(.45f, -.55f, .37f, -.33f, .31f, -.17f);
                path.lineTo(.73f, -.17f);
                path.cubicTo(.91f, -.17f, .97f, -.05f, .94f, .10f);
                path.lineTo(.82f, .60f);
                path.cubicTo(.78f, .78f, .69f, .85f, .50f, .85f);
                path.lineTo(.04f, .85f);
                path.cubicTo(-.11f, .85f, -.22f, .79f, -.30f, .69f);
                path.close();
                path.addRoundRect(-.91f, -.10f, -.51f, .84f, .12f, .12f, Path.Direction.CW);
                c.drawPath(path, p);
                c.restore();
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
            case BOLT: {
                fill();
                path.moveTo(x + r * .10f, y - r * .84f);
                path.lineTo(x - r * .58f, y + r * .15f);
                path.lineTo(x - r * .06f, y + r * .15f);
                path.lineTo(x - r * .17f, y + r * .84f);
                path.lineTo(x + r * .58f, y - r * .17f);
                path.lineTo(x + r * .07f, y - r * .17f);
                path.close();
                c.drawPath(path, p);
                break;
            }
            case BALL: {
                stroke(r * .13f);
                c.drawCircle(x, y, r * .70f, p);
                c.drawLine(x - r * .48f, y - r * .49f, x + r * .49f, y + r * .48f, p);
                c.drawLine(x - r * .48f, y + r * .49f, x + r * .49f, y - r * .48f, p);
                c.drawOval(x - r * .34f, y - r * .70f, x + r * .34f, y + r * .70f, p);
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
            case TRACK_NEXT: case TRACK_PREVIOUS: {
                fill();
                float d = type == TRACK_NEXT ? 1 : -1;
                for (int i = 0; i < 2; i++) {
                    float o = (-.85f + i * .67f) * d;
                    Path triangle = new Path();
                    triangle.moveTo(x + o * r, y - r * .58f);
                    triangle.lineTo(x + (o + .7f * d) * r, y);
                    triangle.lineTo(x + o * r, y + r * .58f);
                    triangle.close();
                    c.drawPath(triangle, p);
                }
                float bar = x + .68f * r * d;
                c.drawRoundRect(new RectF(bar - .11f * r, y - .58f * r, bar + .11f * r, y + .58f * r),
                        .07f * r, .07f * r, p);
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
            case CLOUD: case RAIN: case STORM: {
                stroke(r * .13f);
                path.moveTo(x - .48f*r, y + .18f*r);
                path.cubicTo(x - .94f*r, y + .18f*r, x - .88f*r, y - .42f*r, x - .45f*r, y - .4f*r);
                path.cubicTo(x - .3f*r, y - .94f*r, x + .4f*r, y - .84f*r, x + .49f*r, y - .43f*r);
                path.cubicTo(x + .98f*r, y - .45f*r, x + .99f*r, y + .18f*r, x + .49f*r, y + .18f*r);
                path.close();
                c.drawPath(path, p);
                if (type == RAIN) {
                    for (int i = -1; i <= 1; i++) {
                        float rx = x + i * .34f*r;
                        c.drawLine(rx, y + .39f*r, rx - .12f*r, y + .69f*r, p);
                    }
                } else if (type == STORM) {
                    path.reset();
                    path.moveTo(x + .1f*r, y + .31f*r);
                    path.lineTo(x - .15f*r, y + .58f*r);
                    path.lineTo(x + .12f*r, y + .58f*r);
                    path.lineTo(x - .07f*r, y + .86f*r);
                    c.drawPath(path, p);
                }
                break;
            }
            case BELL: {
                fill();
                path.moveTo(x - .67f*r, y + .38f*r);
                path.quadTo(x - .43f*r, y + .13f*r, x - .42f*r, y - .3f*r);
                path.cubicTo(x - .42f*r, y - 1.02f*r, x + .42f*r, y - 1.02f*r, x + .42f*r, y - .3f*r);
                path.quadTo(x + .43f*r, y + .13f*r, x + .67f*r, y + .38f*r);
                path.close();
                c.drawPath(path, p);
                c.drawCircle(x, y + .58f*r, .13f*r, p);
                break;
            }
            case DOOR: {
                stroke(.15f*r);
                c.drawRect(x - .54f*r, y - .8f*r, x + .54f*r, y + .79f*r, p);
                fill();
                c.drawCircle(x + .25f*r, y + .06f*r, .1f*r, p);
                break;
            }
            case LOCK: {
                stroke(.16f*r);
                c.drawArc(x - .37f*r, y - .79f*r, x + .37f*r, y + .15f*r, 180, 180, false, p);
                c.drawLine(x - .37f*r, y - .32f*r, x - .37f*r, y + .05f*r, p);
                c.drawLine(x + .37f*r, y - .32f*r, x + .37f*r, y + .05f*r, p);
                fill();
                c.drawRoundRect(x - .6f*r, y - .12f*r, x + .6f*r, y + .75f*r, .16f*r, .16f*r, p);
                clear();
                c.drawCircle(x, y + .29f*r, .1f*r, p);
                break;
            }
            case SHIELD: {
                fill();
                path.moveTo(x, y - .83f*r);
                path.quadTo(x + .34f*r, y - .58f*r, x + .66f*r, y - .52f*r);
                path.quadTo(x + .67f*r, y + .48f*r, x, y + .82f*r);
                path.quadTo(x - .67f*r, y + .48f*r, x - .66f*r, y - .52f*r);
                path.quadTo(x - .34f*r, y - .58f*r, x, y - .83f*r);
                c.drawPath(path, p);
                break;
            }
            case WASHER: {
                stroke(.13f*r);
                c.drawRoundRect(x - .69f*r, y - .8f*r, x + .69f*r, y + .8f*r, .12f*r, .12f*r, p);
                c.drawLine(x - .65f*r, y - .39f*r, x + .65f*r, y - .39f*r, p);
                c.drawCircle(x, y + .18f*r, .36f*r, p);
                fill();
                c.drawCircle(x + .39f*r, y - .6f*r, .07f*r, p);
                break;
            }
            case HOME_THERMOMETER: {
                stroke(.14f*r);
                path.moveTo(x - .83f*r, y - .1f*r);
                path.lineTo(x, y - .77f*r);
                path.lineTo(x + .83f*r, y - .1f*r);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(x - .63f*r, y - .22f*r);
                path.lineTo(x - .63f*r, y + .72f*r);
                path.lineTo(x + .63f*r, y + .72f*r);
                path.lineTo(x + .63f*r, y - .22f*r);
                c.drawPath(path, p);
                c.drawLine(x, y - .3f*r, x, y + .28f*r, p);
                fill();
                c.drawCircle(x, y + .29f*r, .2f*r, p);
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
