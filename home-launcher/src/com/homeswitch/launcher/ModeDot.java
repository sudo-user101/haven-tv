package com.homeswitch.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;
import com.homeswitch.ui.GlassContrast;

final class ModeDot extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private int color, target;
    private boolean initialized;
    private ValueAnimator fade;

    ModeDot(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
    }

    // ---- riding the ring: the dot sits on the leading edge of whichever ring is showing ----

    private float sweep, radius;
    /** Called by the visible ring. The inset leaves room for the dot and its glow. */
    void follow(float sweepDegrees, float ringRadius) {
        float s = Math.max(0f, Math.min(360f, sweepDegrees));
        float delta = Math.abs(s - sweep);
        if (Math.min(delta, 360f - delta) < .5f && Math.abs(ringRadius - radius) < .2f) return;
        sweep = s;
        radius = ringRadius;
        invalidate();
    }

    static final int INSET_DP = 10;

    void color(final int next) {
        if (initialized && next == target) return;
        if (fade != null) fade.cancel();
        target = next;
        if (!initialized || Motion.reduced(getContext())) {
            initialized = true;
            applyColor(next);
            return;
        }
        final int from = color;
        final Spring spring = new Spring(0);
        spring.target(1, Spring.PILL_DAMPING, Spring.PILL);
        fade = ValueAnimator.ofFloat(0, 1);
        fade.setDuration(Spring.PILL);
        fade.setInterpolator(new android.view.animation.LinearInterpolator());
        fade.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            private long last;
            @Override public void onAnimationUpdate(ValueAnimator animation) {
                long now = animation.getCurrentPlayTime();
                spring.advance(now - last);
                last = now;
                applyColor(animation.getAnimatedFraction() == 1 ? next
                        : GlassContrast.blend(from, next, Math.max(0, Math.min(1, spring.position()))));
            }
        });
        fade.start();
    }

    private void applyColor(int value) {
        if (color == value) return;
        color = value;
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        if (fade != null) fade.cancel();
        color = target;
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        float inset = INSET_DP * density;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float rad = radius > 0 ? radius : Math.min(cx, cy) - inset;
        double angle = Math.toRadians(sweep - 90);
        float x = cx + (float) (rad * Math.cos(angle)), y = cy + (float) (rad * Math.sin(angle));
        // Kept small enough to stay inside the pill all the way round (a big glow got clipped at 6 o'clock and
        // looked squashed). Seated on the ring's line so the ring reads as flowing out of it.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((color & 0xffffff) | 0x33000000);
        canvas.drawCircle(x, y, 3.6f * density, paint);
        paint.setColor(color);
        canvas.drawCircle(x, y, 2.6f * density, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(.75f * density);
        paint.setColor(0x73ffffff);
        canvas.drawCircle(x, y, 2.6f * density, paint);
    }
}
