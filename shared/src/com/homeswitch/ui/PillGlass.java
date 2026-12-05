package com.homeswitch.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

public final class PillGlass extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path clip = new Path();
    private final RectF area = new RectF(), destination = new RectF();
    private final Rect source = new Rect();
    private final int[] sourceX = new int[4], sourceY = new int[4];
    private final float[] targetX = new float[4], targetY = new float[4];
    private final float dp;
    private final Bitmap colors = Bitmap.createBitmap(3, 1, Bitmap.Config.ARGB_8888);
    private final RectF ramp = new RectF();
    private final Matrix matrix = new Matrix();
    private final Shader sheen = new LinearGradient(0, 0, 0, .45f, 0x38ffffff, 0x00ffffff, Shader.TileMode.CLAMP);
    private final Shader playerSheen = new LinearGradient(0, 0, 0, .45f,
            GlassContrast.PLAYER_SHEEN << 24 | 0xffffff, 0x00ffffff, Shader.TileMode.CLAMP);
    private final Shader rim = new LinearGradient(0, 0, 1, 1, 0x8cffffff, 0x14ffffff, Shader.TileMode.CLAMP);
    private final Shader bottom = new LinearGradient(0, 1, 0, .5f, 0x1f000000, 0x00000000, Shader.TileMode.CLAMP);
    private Bitmap cache;
    private Canvas raster;
    private int band0, band1, band2, gradientAlpha, veil = GlassContrast.DARK;
    private float corner, cachedCorner, continuity;
    private boolean player;
    private boolean dirty = true, customShape, moving;

    public PillGlass(float density) { dp = density; }

    public void palette(int[] bands, int alpha, int color) {
        if (gradientAlpha == alpha && veil == color
                && (alpha == 0 || band0 == bands[0] && band1 == bands[1] && band2 == bands[2])) return;
        if (alpha > 0) {
            band0 = bands[0];
            band1 = bands[1];
            band2 = bands[2];
            colors.setPixels(bands, 0, 3, 0, 0, 3, 1);
        }
        gradientAlpha = alpha;
        veil = color;
        dirty = true;
        prepare();
        invalidateSelf();
    }

    public int cacheBytes() { return colors.getAllocationByteCount() + (cache == null ? 0 : cache.getAllocationByteCount()); }

    public void release() {
        cache = null;
        raster = null;
    }

    float radius(float height, boolean capsule) {
        return Math.min(height / 2, player ? PillMetrics.PLAYER_CORNER_DP * dp : capsule ? height / 2 : 22 * dp);
    }

    void player(boolean player) {
        if (this.player == player) return;
        this.player = player;
        dirty = true;
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        if (!customShape) {
            update(bounds.left, bounds.top, bounds.right, bounds.bottom, radius(bounds.height(), false), 0);
            prepare();
        }
    }

    void shape(int left, int top, int right, int bottom, float radius, float smooth, boolean animate) {
        customShape = true;
        moving = animate;
        update(left, top, right, bottom, radius, smooth);
        prepare();
    }

    private void update(int left, int top, int right, int bottom, float radius, float smooth) {
        if (area.left == left && area.top == top && area.right == right && area.bottom == bottom && corner == radius && continuity == smooth) return;
        area.set(left, top, right, bottom);
        corner = radius;
        clip.rewind();
        continuity = smooth;
        if (smooth <= 0 || radius <= 0) {
            clip.addRoundRect(area, corner, corner, Path.Direction.CW);
            return;
        }
        float reach = Math.min(Math.min(area.width(), area.height()) / 2, radius * (1 + .35f * smooth));
        float l = area.left, r = area.right, t = area.top, b = area.bottom;
        clip.moveTo(l + reach, t);
        clip.lineTo(r - reach, t);
        continuousCorner(r - reach, t, 1, 0, reach, smooth);
        clip.lineTo(r, b - reach);
        continuousCorner(r, b - reach, 0, 1, reach, smooth);
        clip.lineTo(l + reach, b);
        continuousCorner(l + reach, b, -1, 0, reach, smooth);
        clip.lineTo(l, t + reach);
        continuousCorner(l, t + reach, 0, -1, reach, smooth);
        clip.close();
    }

    private void continuousCorner(float x, float y, float dx, float dy, float reach, float smooth) {
        // At full continuity the first two control points lie on the straight edge.
        // Reflecting the curve across the diagonal gives the same curvature at the join.
        float first = (.2652f + .1248f * smooth) * reach;
        float second = (.5196f + .0404f * smooth) * reach;
        float lift = .1054f * (1 - smooth) * reach;
        float mid = (.7071f + .0729f * smooth) * reach;
        float nx = -dy, ny = dx;
        clip.cubicTo(x + dx * first, y + dy * first,
                x + dx * second + nx * lift, y + dy * second + ny * lift,
                x + dx * mid + nx * (reach - mid), y + dy * mid + ny * (reach - mid));
        clip.cubicTo(x + dx * (reach - lift) + nx * (reach - second),
                y + dy * (reach - lift) + ny * (reach - second),
                x + dx * reach + nx * (reach - first), y + dy * reach + ny * (reach - first),
                x + (dx + nx) * reach, y + (dy + ny) * reach);
    }

    void clip(Canvas canvas) { canvas.clipPath(clip); }

    public void prepare() {
        if (area.isEmpty()) return;
        int w = (int) area.width(), h = (int) area.height();
        if (cache == null || !moving && (Math.abs(w - cache.getWidth()) > 1
                || Math.abs(h - cache.getHeight()) > 1 || Math.abs(corner - cachedCorner) > 1)) {
            cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            raster = new Canvas(cache);
            cachedCorner = corner;
            dirty = true;
        }
        if (dirty) rebuild();
    }

    @Override public void draw(Canvas canvas) {
        if (area.isEmpty() || cache == null) return;
        int w = (int) area.width(), h = (int) area.height();
        paint.setAlpha(255);
        if (w == cache.getWidth() && h == cache.getHeight() && corner == cachedCorner) {
            int save = canvas.save();
            clip(canvas);
            canvas.drawBitmap(cache, null, area, paint);
            drawPlayerRim(canvas);
            canvas.restoreToCount(save);
            return;
        }
        float cap = Math.max(dp, cachedCorner);
        float targetCap = Math.max(dp, corner);
        partitions(sourceX, targetX, cache.getWidth(), cap, area.left, area.right, targetCap);
        partitions(sourceY, targetY, cache.getHeight(), cap, area.top, area.bottom, targetCap);
        int save = canvas.save();
        clip(canvas);
        for (int y = 0; y < 3; y++) {
            for (int x = 0; x < 3; x++) {
                source.set(sourceX[x], sourceY[y], sourceX[x + 1], sourceY[y + 1]);
                if (source.isEmpty()) continue;
                destination.set(targetX[x], targetY[y], targetX[x + 1], targetY[y + 1]);
                canvas.drawBitmap(cache, source, destination, paint);
            }
        }
        drawPlayerRim(canvas);
        canvas.restoreToCount(save);
    }

    private void drawPlayerRim(Canvas canvas) {
        if (!player) return;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * dp);
        paint.setColor(0x38ffffff);
        canvas.drawPath(clip, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private static void partitions(int[] source, float[] target, int size, float cap,
                                   float start, float end, float targetCap) {
        // Keep a sample of the middle even when the cached shape is a full capsule.
        int fixed = Math.min((int) Math.ceil(cap), (size - 1) / 2);
        float edge = Math.min(targetCap, (end - start) / 2);
        source[1] = fixed;
        source[2] = size - fixed;
        source[3] = size;
        target[0] = start;
        target[1] = start + edge;
        target[2] = end - edge;
        target[3] = end;
    }

    private void rebuild() {
        dirty = false;
        cache.eraseColor(0);
        int w = cache.getWidth(), h = cache.getHeight();
        matrix.setScale(w, h);
        sheen.setLocalMatrix(matrix);
        playerSheen.setLocalMatrix(matrix);
        rim.setLocalMatrix(matrix);
        bottom.setLocalMatrix(matrix);
        raster.save();
        paint.setStyle(Paint.Style.FILL);
        if (gradientAlpha > 0) {
            // Composite the sampled ramp and veil before masking the rounded outline.
            ramp.set(-w / 4f, 0, w * 1.25f, h);
            paint.setAlpha(gradientAlpha);
            raster.drawBitmap(colors, null, ramp, paint);
        }
        paint.setColor(veil);
        raster.drawRect(0, 0, w, h, paint);
        paint.setAlpha(255);
        paint.setShader(player ? playerSheen : sheen);
        raster.drawRect(0, 0, w, h, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp);
        // The player rim follows the continuous clip, including during the spring.
        if (player) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            raster.restore();
            return;
        }
        paint.setShader(rim);
        float inset = dp / 2;
        float r = Math.max(0, cachedCorner - inset);
        raster.drawRoundRect(inset, inset, w - inset, h - inset, r, r, paint);
        paint.setShader(bottom);
        inset += dp;
        r = Math.max(0, cachedCorner - inset);
        raster.drawRoundRect(inset, inset, w - inset, h - inset, r, r, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        raster.restore();
    }

    @Override public void getOutline(Outline outline) {
        if (continuity > 0 && clip.isConvex()) outline.setConvexPath(clip);
        else outline.setRoundRect((int) area.left, (int) area.top, (int) area.right, (int) area.bottom, corner);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
