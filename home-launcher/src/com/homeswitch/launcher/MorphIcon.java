package com.homeswitch.launcher;

import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.PillIconTransition;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.widget.ImageView;

final class MorphIcon extends ImageView {
    private final Path pictureClip = new Path();
    private int radius;
    private final PillIconTransition transition = new PillIconTransition();
    private final PillIconTransition.Draw sharp = new PillIconTransition.Draw() {
        @Override public void icon(Canvas canvas) {
            if (radius == 0) {
                MorphIcon.super.onDraw(canvas);
                return;
            }
            int save = canvas.save();
            canvas.clipPath(pictureClip);
            MorphIcon.super.onDraw(canvas);
            canvas.restoreToCount(save);
        }
    };

    private boolean leaving;

    MorphIcon(Context context) { super(context); }

    void capture() {
        if (getDrawable() != null && isShown() && getAlpha() > 0) {
            transition.capture(getWidth(), getHeight(), sharp);
        } else transition.clear();
    }

    void pictureRadius(int radius) {
        if (this.radius == radius) return;
        this.radius = radius;
        updateClip(getWidth(), getHeight());
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
        super.onSizeChanged(w, h, oldWidth, oldHeight);
        updateClip(w, h);
    }

    private void updateClip(int width, int height) {
        pictureClip.rewind();
        if (radius != 0) pictureClip.addRoundRect(0, 0, width, height, radius, radius, Path.Direction.CW);
    }

    void hideAfter(long delay) {
        if (getAlpha() == 0 || leaving) return;
        capture();
        leaving = true;
        transition.leave(MorphText.reduced(getContext()), delay);
        invalidate();
    }

    void revealAfter(long delay) {
        leaving = false;
        setAlpha(1f);
        setScaleX(1f);
        setScaleY(1f);
        transition.begin(MorphText.reduced(getContext()), delay);
        invalidate();
    }

    boolean animating() { return transition.animating(); }

    @Override protected void onDraw(Canvas canvas) {
        if (transition.draw(canvas, getWidth(), getHeight(), sharp)) postInvalidateOnAnimation();
        else if (leaving) {
            leaving = false;
            setAlpha(0f);
        } else sharp.icon(canvas);
    }
}
