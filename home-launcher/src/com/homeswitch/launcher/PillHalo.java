package com.homeswitch.launcher;

import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.Motion;
import com.homeswitch.ui.PillView;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.ViewTreeObserver;

/**
 * New artwork downloading, kept minimal: the clock pill's own hairline edge fills with blue,
 * clockwise from the top centre. It is a separate view that re-traces the pill every frame, so
 * it moves and stretches with the pill; while the ring around the profile picture is busy it
 * fades back so only one thing asks for attention.
 */
final class PillHalo extends View {
    private static final int BLUE = 0xFF0A84FF, CYAN = 0xFF64D2FF;

    private final PillView pill;
    private final float stroke;
    private final PillComet comet;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF edge = new RectF(), circle = new RectF();
    private final Path avatarPath = new Path();
    private float left, top, corner;
    private int width, height;
    private final Path path = new Path(), seg = new Path();
    private final PathMeasure measure = new PathMeasure();
    private final Matrix shadeMatrix = new Matrix();
    private final LinearGradient shade = new LinearGradient(0, 0, 1, 0, CYAN, BLUE, Shader.TileMode.CLAMP);
    private float frac = -1, shown, alpha;
    private ValueAnimator fade, glide, homeFade;
    private boolean home, offline;
    private float homeAlpha;
    private long homeStarted;
    private final int[] pillLoc = new int[2], myLoc = new int[2];
    private AvatarRing ring;
    private long quietTick;
    private float quiet = 1f;            // 1 = full, 0.35 = stepped back while the picture's ring is busy

    /** Only one indicator should have your attention: yield to the ring around the picture. */
    void yieldTo(AvatarRing r) { ring = r; }

    PillHalo(Context c, PillView pill) {
        super(c);
        this.pill = pill;
        float density = c.getResources().getDisplayMetrics().density;
        stroke = 1.4f * density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(stroke);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setShader(shade);
        comet = new PillComet(0xffff9f0a, 1.5f * density);
        setWillNotDraw(false);
    }

    private boolean tracking, active, reduceMotion;
    private final ViewTreeObserver.OnPreDrawListener tracker = new ViewTreeObserver.OnPreDrawListener() {
        @Override public boolean onPreDraw() {
            follow();
            float target = ring != null && ring.busy() ? 0.35f : 1f;
            long now = android.os.SystemClock.uptimeMillis();
            if (!offline && isShown() && getWindowVisibility() == VISIBLE
                    && alpha > 0 && homeAlpha == 0 && quiet != target && now >= quietTick) {
                quiet = Math.abs(quiet - target) <= .01f ? target : quiet + (target - quiet) * .23f;
                quietTick = now + AvatarRing.DECORATIVE_FRAME_MS;
                if (quiet == target) invalidate();
                else postInvalidateDelayed(AvatarRing.DECORATIVE_FRAME_MS);
            }
            return true;
        }
    };

    void setActive(boolean on) {
        active = on;
        if (on) return;
        if (fade != null) fade.cancel();
        if (glide != null) glide.cancel();
        if (homeFade != null) homeFade.cancel();
        home = false;
        homeAlpha = 0f;
        alpha = 0f;
        frac = -1f;
        trackPill(false);
        invalidate();
    }

    void setOffline(boolean value) {
        offline = value;
        invalidate();
    }

    void setHome(boolean value) {
        if (!active || home == value) return;
        home = value;
        if (home) homeStarted = android.os.SystemClock.uptimeMillis();
        reduceMotion = MorphText.reduced(getContext());
        if (homeFade != null) homeFade.cancel();
        if (home) trackPill(true);
        homeFade = LauncherAnimations.ofFloat(homeAlpha, home ? 1f : 0f);
        homeFade.setDuration(home ? Island.FADE_IN_MS : Island.FADE_OUT_MS);
        homeFade.setInterpolator(Motion.EASE);
        homeFade.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator animation) {
                homeAlpha = (float) animation.getAnimatedValue();
                if (homeAlpha == 0 && !home && frac < 0 && alpha == 0) trackPill(false);
                invalidate();
            }
        });
        homeFade.start();
    }

    private void trackPill(boolean on) {
        if (tracking == on) return;
        tracking = on;
        if (on) getViewTreeObserver().addOnPreDrawListener(tracker);
        else getViewTreeObserver().removeOnPreDrawListener(tracker);
    }

    /** 0..1 while downloading; negative when finished (fades away). */
    void set(float f) {
        if (!active || frac == f) return;
        boolean on = f >= 0;
        if (on) trackPill(true);
        if ((frac >= 0) != on && fade != null) fade.cancel();
        if (!on && glide != null) glide.cancel();
        float to = on ? 1f : 0f;
        if (alpha != to && (fade == null || !fade.isRunning())) {
            fade = LauncherAnimations.ofFloat(alpha, to);
            fade.setDuration(on ? Island.FADE_IN_MS : Island.FADE_OUT_MS);
            fade.setInterpolator(Motion.EASE);
            fade.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) { float value = (float) a.getAnimatedValue();
                    if (value != alpha) { alpha = value; invalidate(); }
                    if (!on && alpha == 0f && !home && homeAlpha == 0) trackPill(false); }
            });
            fade.start();
        }
        if (!on) {
            frac = -1f;
            if (alpha == 0f && !home && homeAlpha == 0) trackPill(false);
            return;
        }
        if (frac < 0) shown = f;
        float target = Math.max(frac, f);
        if (frac == target || shown == target) { frac = target; return; }
        frac = target;
        if (glide != null) glide.cancel();
        glide = LauncherAnimations.ofFloat(shown, frac);
        glide.setDuration(360);
        glide.setInterpolator(Motion.EASE);
        glide.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { float value = (float) a.getAnimatedValue(); if (shown != value) { shown = value; invalidate(); } }
        });
        glide.start();
    }

    /** Where is the pill right now (including any running size/position animation)? */
    private void follow() {
        pill.getLocationInWindow(pillLoc);
        getLocationInWindow(myLoc);
        float diameter = pill.slotWidth() - stroke;
        float ax = pillLoc[0] - myLoc[0] + pill.slotLeft() + (pill.slotWidth() - diameter) / 2;
        float ay = pillLoc[1] - myLoc[1] + (pill.shapeHeight() - diameter) / 2;
        if (diameter > 0 && (circle.left != ax || circle.top != ay || circle.width() != diameter)) {
            circle.set(ax, ay, ax + diameter, ay + diameter);
            avatarPath.rewind();
            avatarPath.addOval(circle, Path.Direction.CW);
            invalidate();
        }
        float x = pillLoc[0] - myLoc[0] + pill.shapeLeft(), y = pillLoc[1] - myLoc[1];
        boolean resized = width != pill.shapeWidth() || height != pill.shapeHeight() || corner != pill.shapeRadius();
        if (resized) {
            width = pill.shapeWidth();
            height = pill.shapeHeight();
            corner = pill.shapeRadius();
            rebuild();
        }
        if (resized || x != left || y != top) {
            left = x;
            top = y;
            invalidate();
        }
    }

    private void rebuild() {
        float in = stroke / 2;
        edge.set(in, in, width - in, height - in);
        float radius = Math.max(0, corner - in);
        path.reset();
        path.moveTo(edge.centerX(), edge.top);
        path.lineTo(edge.right - radius, edge.top);
        path.arcTo(edge.right - 2 * radius, edge.top, edge.right, edge.top + 2 * radius, -90, 90, false);
        path.lineTo(edge.right, edge.bottom - radius);
        path.arcTo(edge.right - 2 * radius, edge.bottom - 2 * radius, edge.right, edge.bottom, 0, 90, false);
        path.lineTo(edge.left + radius, edge.bottom);
        path.arcTo(edge.left, edge.bottom - 2 * radius, edge.left + 2 * radius, edge.bottom, 90, 90, false);
        path.lineTo(edge.left, edge.top + radius);
        path.arcTo(edge.left, edge.top, edge.left + 2 * radius, edge.top + 2 * radius, 180, 90, false);
        path.close();
        measure.setPath(path, false);
        shadeMatrix.setScale(Math.max(1, edge.width()), 1);
        shadeMatrix.postTranslate(edge.left, 0);
        shade.setLocalMatrix(shadeMatrix);
    }

    boolean animating() {
        return home && !offline && !reduceMotion && android.os.SystemClock.uptimeMillis() - homeStarted < 1800;
    }

    @Override protected void onDraw(Canvas c) {
        if (offline || width <= 0 || height <= 0 || homeAlpha <= 0 && alpha <= 0) return;
        int save = c.save();
        if (homeAlpha > 0) {
            long elapsed = android.os.SystemClock.uptimeMillis() - homeStarted;
            float phase = reduceMotion || elapsed >= 1800 ? .22f : (.22f + elapsed / 1800f) % 1f;
            comet.draw(c, avatarPath, circle, phase, Math.round(230 * homeAlpha));
            c.translate(left, top);
            comet.draw(c, path, edge, phase, Math.round(230 * homeAlpha));
            if (home && !reduceMotion && elapsed < 1800 && isShown() && getWindowVisibility() == VISIBLE)
                postInvalidateDelayed(AvatarRing.DECORATIVE_FRAME_MS);
        } else {
            line.setShader(null);
            line.setColor(BLUE);
            line.setAlpha((int) (200 * alpha * quiet));
            c.drawArc(circle, -90, 360 * Math.max(.012f, Math.min(1f, shown)), false, line);
            line.setShader(shade);
            c.translate(left, top);
            float end = measure.getLength() * Math.max(.012f, Math.min(1f, shown));
            seg.rewind();
            measure.getSegment(0, end, seg, true);
            line.setAlpha((int) (200 * alpha * quiet));
            c.drawPath(seg, line);
        }
        c.restoreToCount(save);
    }
}
