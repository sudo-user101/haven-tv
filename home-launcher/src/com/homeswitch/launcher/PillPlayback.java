package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import com.homeswitch.motion.Spring;
import com.homeswitch.ui.MorphText;

/** Playback progress and the Up Next / paused ring. */
final class PillPlayback extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private final Spring progress = new Spring(0), thickness = new Spring(0);
    private final float density;
    private final Paint scrubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics scrubMetrics = new Paint.FontMetrics();
    private String scrubTime;
    private float scrubWidth, scrubHeight;
    private final boolean ring;
    private long frame, glideUntil, thicknessUntil, scrubUntil, deadline, countdown;
    private float target, buffered, sweep;
    private int ringColor = AvatarRing.PLAYBACK;
    private final Runnable countdownFrame = new Runnable() {
        @Override public void run() { refreshCountdown(); }
    };

    PillPlayback(Context context, boolean ring) {
        super(context);
        this.ring = ring;
        density = getResources().getDisplayMetrics().density;
        paint.setStrokeWidth(2 * density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void update(long position, long duration, double ahead, boolean snap) {
        float next = fraction(position, duration);
        float nextBuffer = ahead > 0 ? fraction(position + ahead * 1000, duration) : 0;
        if (target == next && buffered == nextBuffer && (!snap || glideUntil == 0)) return;
        buffered = nextBuffer;
        long now = SystemClock.uptimeMillis();
        advance(now);
        if (target != next) {
            target = next;
            progress.target(next, Spring.PILL_DAMPING, 320);
            glideUntil = now + 320;
        }
        if (snap || scrubUntil == 0 || !visible() || MorphText.reduced(getContext())) {
            progress.finish();
            glideUntil = 0;
        }
        if (visible()) invalidate();
    }

    private static float fraction(double position, long duration) {
        return duration > 0 ? (float) Math.max(0, Math.min(1, position / duration)) : 0;
    }

    private final Runnable settle = new Runnable() {
        @Override public void run() {
            scrubUntil = 0;
            resize(0);
        }
    };

    void scrub() {
        if (scrubUntil == 0) resize(1);
        scrubUntil = SystemClock.uptimeMillis() + 900;
        removeCallbacks(settle);
        postDelayed(settle, 900);
    }

    void scrubTypeface(android.graphics.Typeface typeface) {
        scrubPaint.setTypeface(typeface);
        scrubPaint.setFontFeatureSettings("tnum");
        scrubPaint.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
        scrubPaint.getFontMetrics(scrubMetrics);
        scrubHeight = scrubMetrics.descent - scrubMetrics.ascent + 6 * density;
    }

    int scrubSpace() { return (int) Math.ceil(scrubHeight + 10 * density); }

    void scrubTime(String value) {
        if (java.util.Objects.equals(scrubTime, value)) return;
        scrubTime = value;
        scrubWidth = value == null ? 0 : scrubPaint.measureText(value);
        if (visible()) invalidate();
    }

    void resetScrub() {
        removeCallbacks(settle);
        scrubUntil = 0;
        if (thicknessUntil == 0 && thickness.position() == 0) return;
        thickness.target(0, .8, 220);
        thickness.finish();
        thicknessUntil = 0;
        if (visible()) invalidate();
    }

    private void resize(int target) {
        long now = SystemClock.uptimeMillis();
        advance(now);
        thickness.target(target, .8, 220);
        thicknessUntil = now + 220;
        if (!visible() || MorphText.reduced(getContext())) {
            thickness.finish();
            thicknessUntil = 0;
        }
        if (visible()) invalidate();
    }

    private void advance(long now) {
        if (now <= frame) return;
        if (now < glideUntil) progress.advance(now - frame);
        else if (glideUntil != 0) {
            progress.finish();
            glideUntil = 0;
        }
        if (now < thicknessUntil) thickness.advance(now - frame);
        else if (thicknessUntil != 0) {
            thickness.finish();
            thicknessUntil = 0;
        }
        frame = now;
    }

    void ringColor(int color) {
        if (ringColor == color) return;
        ringColor = color;
        if (visible()) invalidate();
    }

    /** The mode dot rides the countdown ring's edge while it shows. */
    ModeDot dot;

    void countdown(long deadline, long durationMs) {
        if (this.deadline == deadline && countdown == Math.max(1, durationMs)) return;
        this.deadline = deadline;
        countdown = Math.max(1, durationMs);
        refreshCountdown();
    }

    private boolean visible() {
        return isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE;
    }

    private void refreshCountdown() {
        removeCallbacks(countdownFrame);
        if (!visible()) return;
        long left = Math.max(0, deadline - SystemClock.uptimeMillis());
        float next = left == 0 ? 0 : 360 * Math.min(1f, left / (float) countdown);
        if (next != sweep) {
            sweep = next;
            invalidate();
        }
        if (dot != null && getWidth() > 0) dot.follow(sweep, getWidth() / 2f + density);
        if (left > 0) postDelayed(countdownFrame, Math.max(AvatarRing.PROGRESS_FRAME_MS, left - countdown));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (ring) refreshCountdown();
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (ring && countdownFrame != null) refreshCountdown();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (ring) refreshCountdown();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(countdownFrame);
        removeCallbacks(settle);
        scrubUntil = 0;
        thickness.target(0, .8, 220);
        thickness.finish();
        thicknessUntil = 0;
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        arc.set(-density, -density, w + density, h + density);
        if (ring) refreshCountdown();
    }

    @Override protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        if (ring) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor((ringColor & 0xffffff) | 0x38000000);
            canvas.drawArc(arc, 0, 360, false, paint);
            AvatarRing.drawArc(canvas, arc, paint, sweep, 2 * density, density, ringColor, 1f);
            return;
        }
        advance(now);
        if (visible() && (glideUntil != 0 || thicknessUntil != 0)) postInvalidateOnAnimation();
        float expanded = (float) Math.max(0, Math.min(1, thickness.position()));
        float height = (4 + 3 * expanded) * density, radius = height / 2;
        float center = getHeight() / 2f, top = center - radius;
        float end = getWidth() * (float) Math.max(0, Math.min(1, progress.position()));
        float bufferEnd = Math.max(end, getWidth() * buffered);
        drawTrack(canvas, bufferEnd, getWidth(), top, height, radius, 0x38ffffff);
        drawTrack(canvas, end, bufferEnd, top, height, radius, 0x61ffffff);
        drawTrack(canvas, 0, end, top, height, radius, 0xf2ffffff);
        if (expanded > 0) {
            paint.setColor(0xffffffff);
            paint.setAlpha(Math.round(255 * expanded));
            canvas.drawCircle(end, center, 6 * density, paint);
        }
        drawScrubTime(canvas, end, top);
    }
    private void drawScrubTime(Canvas canvas, float playhead, float trackTop) {
        if (scrubTime == null) return;
        float half = scrubWidth / 2 + 8 * density;
        float center = Math.max(half, Math.min(getWidth() - half, playhead));
        float bottom = trackTop - 10 * density, top = bottom - scrubHeight;
        scrubPaint.setColor(0xe6434347);
        canvas.drawRoundRect(center - half, top, center + half, bottom, scrubHeight / 2, scrubHeight / 2, scrubPaint);
        scrubPaint.setColor(0xffffffff);
        canvas.drawText(scrubTime, center - scrubWidth / 2, (top + bottom - scrubMetrics.ascent - scrubMetrics.descent) / 2, scrubPaint);
    }

    private void drawTrack(Canvas canvas, float start, float end, float top, float height, float radius, int color) {
        if (end <= start) return;
        int save = canvas.save();
        canvas.clipRect(start, top, end, top + height);
        paint.setColor(color);
        canvas.drawRoundRect(0, top, getWidth(), top + height, radius, radius, paint);
        canvas.restoreToCount(save);
    }

}
