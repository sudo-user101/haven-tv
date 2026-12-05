package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;
import android.widget.LinearLayout;

import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.Motion;

/** Staggered player rows. A downsampled snapshot provides the blur at the start of each fade. */
final class PlayerContent extends LinearLayout {
    private static final int[] DELAYS = {40, 80, 100, 130};
    private static final int FADE_MS = 220;
    private final View[] rows = new View[DELAYS.length];
    private final Bitmap[] blur = new Bitmap[DELAYS.length];
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private long started;

    PlayerContent(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
    }

    void rows(View title, View bar, View times, View buttons) {
        rows[0] = title;
        rows[1] = bar;
        rows[2] = times;
        rows[3] = buttons;
    }

    void reveal() {
        clear();
        if (!MorphText.reduced(getContext())) started = SystemClock.uptimeMillis();
        invalidate();
    }

    void clear() {
        started = 0;
        java.util.Arrays.fill(blur, null);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (started == 0) return;
        if (SystemClock.uptimeMillis() - started >= DELAYS[DELAYS.length - 1] + FADE_MS) clear();
        else postInvalidateOnAnimation();
    }

    @Override protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        if (started == 0) return super.drawChild(canvas, child, drawingTime);
        int row = 0;
        while (row < rows.length && rows[row] != child) row++;
        if (row == rows.length) return super.drawChild(canvas, child, drawingTime);
        long elapsed = SystemClock.uptimeMillis() - started - DELAYS[row];
        if (elapsed <= 0) return false;
        if (elapsed >= FADE_MS) return super.drawChild(canvas, child, drawingTime);
        int w = child.getWidth(), h = child.getHeight();
        if (w == 0 || h == 0) return false;
        float fraction = Motion.EASE.getInterpolation(elapsed / (float) FADE_MS);
        if (blur[row] == null) {
            Bitmap sample = Bitmap.createBitmap(Math.max(1, w / 5), Math.max(1, h / 5), Bitmap.Config.ARGB_8888);
            Canvas raster = new Canvas(sample);
            raster.scale(sample.getWidth() / (float) w, sample.getHeight() / (float) h);
            child.draw(raster);
            blur[row] = sample;
        }
        bounds.set(child.getLeft(), child.getTop(), child.getRight(), child.getBottom());
        paint.setAlpha(Math.round(255 * fraction * (1 - fraction)));
        canvas.drawBitmap(blur[row], null, bounds, paint);
        // Give the playhead and focused button room to extend past their measured rows.
        float inset = 8 * getResources().getDisplayMetrics().density;
        if (row == 1 && child instanceof PillPlayback) inset += ((PillPlayback) child).scrubSpace();
        int save = canvas.saveLayerAlpha(bounds.left - inset, bounds.top - inset,
                bounds.right + inset, bounds.bottom + inset, Math.round(255 * fraction * fraction));
        boolean more = super.drawChild(canvas, child, drawingTime);
        canvas.restoreToCount(save);
        return more;
    }

    @Override protected void onDetachedFromWindow() {
        clear();
        super.onDetachedFromWindow();
    }
}
