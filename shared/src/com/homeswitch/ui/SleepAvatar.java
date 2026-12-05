package com.homeswitch.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;

public final class SleepAvatar extends FrameLayout {
    private final MorphText digits;
    private final Ring progress, track;
    private int ink = 0xffffffff;
    private long pulseStart = -1;
    private final AccelerateDecelerateInterpolator pulse = new AccelerateDecelerateInterpolator();

    public SleepAvatar(Context context) {
        super(context);
        track = new Ring(context, true);
        addView(track, centered(26));
        progress = new Ring(context, false);
        addView(progress, centered(26));
        digits = new MorphText(context);
        digits.setGravity(Gravity.CENTER);
        digits.setIncludeFontPadding(false);
        digits.setTextColor(0xffffffff);
        digits.setTypeface(Typeface.createFromAsset(context.getAssets(), "fonts/Inter-SemiBold.ttf"));
        digits.countDown();
        addView(digits, centered(26));
    }

    public static boolean lastMinute(long remaining) { return remaining <= 60_000; }

    public void show(long remaining, long total) {
        boolean last = lastMinute(remaining);
        long seconds = (remaining + 999) / 1000;
        String text = last ? String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
                : Long.toString((remaining + 59_999) / 60_000);
        digits.setTextAndSize(text, last || text.length() > 2 ? 9 : 14);
        float fraction = Math.min(1f, remaining / (float) total);
        progress.update(fraction, last);
        setContentDescription("Sleep timer " + text + (last ? "" : " minutes"));
        if (last && pulseStart < 0 && !MorphText.reduced(getContext())) {
            pulseStart = SystemClock.uptimeMillis();
            progress.invalidate();
        } else if (!last && pulseStart >= 0) pause();
    }

    public void palette(int ink) {
        if (this.ink == ink) return;
        this.ink = ink;
        digits.setTextColor(ink);
        track.invalidate();
        progress.invalidate();
    }

    public void pause() {
        if (pulseStart < 0) return;
        pulseStart = -1;
        progress.invalidate();
    }

    private FrameLayout.LayoutParams centered(int size) {
        return new FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER);
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private final class Ring extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF arc = new RectF();
        private final boolean track;
        private boolean glow;
        private float sweep;

        Ring(Context context, boolean track) {
            super(context);
            this.track = track;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
        }

        void update(float fraction, boolean glow) {
            float next = fraction * 360;
            if (sweep == next && this.glow == glow) return;
            sweep = next;
            this.glow = glow;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f, r = getWidth() * .5f - dp(1);
            arc.set(x - r, y - r, x + r, y + r);
            if (track) {
                paint.setColor((ink & 0xffffff) | 0x33000000);
                canvas.drawOval(arc, paint);
            } else {
                long age = pulseStart < 0 ? 1600 : SystemClock.uptimeMillis() - pulseStart;
                float opacity = 1f;
                if (age < 1600 && !MorphText.reduced(getContext())) {
                    float t = 1f - Math.abs(1f - age / 800f);
                    opacity = .6f + .4f * pulse.getInterpolation(t);
                    if (isShown() && getWindowVisibility() == VISIBLE) postInvalidateDelayed(34);
                }
                paint.setColor((ink & 0xffffff) | (Math.round(230 * opacity) << 24));
                if (glow) paint.setShadowLayer(dp(2), 0, 0, ink);
                else paint.clearShadowLayer();
                canvas.drawArc(arc, 270 - sweep, sweep, false, paint);
            }
        }
    }
}
