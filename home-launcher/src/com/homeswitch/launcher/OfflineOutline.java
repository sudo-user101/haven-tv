package com.homeswitch.launcher;

import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.Motion;
import com.homeswitch.ui.PillView;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * No internet: a soft orange outline around the clock pill with a brighter light that keeps
 * travelling around it. Drawn in the pill's overlay; gone the moment the internet is back.
 */
final class OfflineOutline extends Drawable {
    static final int ORANGE = 0xFFFF9F0A;

    private final PillView host;
    private final View overlay;
    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float stroke;
    private final PillComet comet;
    private float phase, alpha;
    private boolean started, offline;
    private ValueAnimator spin, fade;
    private final Path path = new Path();
    private final RectF edge = new RectF();
    private int width, height;
    private float corner;

    OfflineOutline(PillView host, View overlay, float density) {
        this.host = host;
        this.overlay = overlay;
        stroke = 2f * density;
        base.setStyle(Paint.Style.STROKE);
        base.setStrokeWidth(stroke);
        base.setColor(ORANGE);
        comet = new PillComet(ORANGE, stroke * 1.4f);
    }

    void setOffline(boolean offline) {
        if (this.offline == offline) return;
        this.offline = offline;
        update();
    }

    void setStarted(boolean started) {
        this.started = started;
        update();
    }

    private void update() {
        if (fade != null) fade.cancel();
        if ((!started || !offline) && spin != null) {
            spin.cancel();
            spin = null;
        }
        if (!started) { alpha = 0f; return; }
        float to = offline ? 1f : 0f;
        if (alpha != to) {
            fade = LauncherAnimations.ofFloat(alpha, to);
            fade.setDuration(MorphText.reduced(host.getContext()) ? Motion.REDUCED : Motion.FADE);
            fade.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) { alpha = (float) a.getAnimatedValue(); overlay.invalidate(); }
            });
            fade.start();
        }
        if (offline && spin == null && !MorphText.reduced(host.getContext())) {
            spin = LauncherAnimations.ofFloat(0f, 1f);
            spin.setDuration(2600);
            spin.setInterpolator(new LinearInterpolator());
            spin.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    phase = (float) a.getAnimatedValue();
                    overlay.invalidate();
                }
            });
            spin.start();
        }
    }

    @Override public void draw(Canvas c) {
        if (alpha <= 0f || host.shapeWidth() <= 0 || host.shapeHeight() <= 0) return;
        if (width != host.shapeWidth() || height != host.shapeHeight() || corner != host.shapeRadius()) {
            width = host.shapeWidth();
            height = host.shapeHeight();
            corner = host.shapeRadius();
            edge.set(0, 0, width, height);
            edge.inset(stroke / 2, stroke / 2);
            float radius = Math.max(0, corner - stroke / 2);
            path.rewind();
            path.addRoundRect(edge, radius, radius, Path.Direction.CW);
        }
        int save = c.save();
        c.translate(host.shapeLeft(), 0);
        base.setAlpha((int) (110 * alpha));
        c.drawPath(path, base);
        comet.draw(c, path, edge, phase, (int) (255 * alpha));
        c.restoreToCount(save);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
