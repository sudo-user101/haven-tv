package com.homeswitch.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import com.homeswitch.motion.Spring;

/** Hold two small rasters during a cross-blur so each frame only composites bitmaps. */
public final class PillIconTransition {
    public interface Draw { void icon(Canvas canvas); }

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private Bitmap previous, softPrevious, next, softNext;
    private long start, lastScaleFrame;
    private int duration, outDuration, clarityDuration;
    private Spring scale;
    private boolean reduced, running, leaving;
    private float shrink = .3f;

    public void capture(int width, int height, Draw draw) {
        if (width <= 0 || height <= 0) return;
        Bitmap snapshot = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(snapshot);
        if (!draw(canvas, width, height, draw)) draw.icon(canvas);
        previous = snapshot;
    }

    public void begin(boolean reduce, long delay) {
        begin(reduce, delay, false);
    }

    public void begin(boolean reduce, long delay, boolean quick) {
        shrink = .3f;
        leaving = false;
        reduced = reduce;
        duration = reduce ? Motion.REDUCED : quick ? 120 : Spring.PILL;
        outDuration = quick ? 120 : 140;
        clarityDuration = quick ? 100 : 180;
        start = SystemClock.uptimeMillis() + (reduce ? 0 : delay);
        next = softNext = softPrevious = null;
        running = true;
        lastScaleFrame = start;
        scale = new Spring(.7);
        scale.target(1, .46, quick ? 120 : Spring.PILL);
    }

    void beginAvatar(boolean reduce) {
        begin(reduce, 60);
        shrink = .2f;
        if (!reduce) {
            duration = 260;
            scale = new Spring(.8);
            scale.target(1, .86, duration);
        }
    }

    void beginFade(int milliseconds) {
        begin(true, 0);
        duration = milliseconds;
    }

    public void leave(boolean reduce, long delay) {
        begin(reduce, delay);
        leaving = true;
        if (!reduced && previous != null) softPrevious = soften(previous);
    }

    public boolean animating() { return running; }

    public void clear() {
        running = false;
        previous = softPrevious = next = softNext = null;
    }

    public boolean draw(Canvas canvas, int width, int height, Draw draw) {
        if (!running || width <= 0 || height <= 0) return false;
        long now = SystemClock.uptimeMillis();
        long elapsed = now - start;
        float fraction = elapsed / (float) (leaving && !reduced ? outDuration : duration);
        if (fraction >= 1) {
            clear();
            return false;
        }
        fraction = Motion.EASE.getInterpolation(Math.max(0, fraction));
        if (!leaving && next == null) {
            next = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            draw.icon(new Canvas(next));
            if (!reduced) {
                softNext = soften(next);
                if (previous != null) softPrevious = soften(previous);
            }
        }
        bounds.set(0, 0, width, height);
        if (reduced) {
            blend(canvas, previous, 1 - fraction);
            blend(canvas, next, fraction);
            return true;
        }
        float out = Motion.EASE.getInterpolation(Math.max(0f, Math.min(1f, elapsed / (float) outDuration)));
        int save = canvas.save();
        float oldScale = 1f - shrink * out;
        canvas.scale(oldScale, oldScale, width * .5f, height * .5f);
        blend(canvas, previous, (1 - out) * (1 - out));
        blend(canvas, softPrevious, (1 - out) * out);
        canvas.restoreToCount(save);
        if (now > lastScaleFrame) {
            scale.advance(now - lastScaleFrame);
            lastScaleFrame = now;
        }
        save = canvas.save();
        float incoming = (float) Math.min(1.06, scale.position());
        canvas.scale(incoming, incoming, width * .5f, height * .5f);
        float clarity = Motion.EASE.getInterpolation(Math.max(0f, Math.min(1f, elapsed / (float) clarityDuration)));
        blend(canvas, softNext, clarity * (1 - clarity));
        if (clarity == 1f && !leaving) draw.icon(canvas);
        else blend(canvas, next, clarity * clarity);
        canvas.restoreToCount(save);
        return true;
    }

    private static Bitmap soften(Bitmap bitmap) {
        return Bitmap.createScaledBitmap(bitmap, Math.max(1, bitmap.getWidth() / 4),
                Math.max(1, bitmap.getHeight() / 4), true);
    }

    private void blend(Canvas canvas, Bitmap bitmap, float alpha) {
        if (bitmap == null || alpha <= 0) return;
        paint.setAlpha(Math.round(255 * alpha));
        canvas.drawBitmap(bitmap, null, bounds, paint);
    }
}
