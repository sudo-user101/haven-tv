package com.homeswitch.launcher;

import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.SweepGradient;

/** The shader rotates over the cached rounded path in one stroke. */
final class PillComet {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix rotation = new Matrix();
    private final SweepGradient gradient;

    PillComet(int color, float stroke) {
        gradient = new SweepGradient(0, 0, new int[]{0, color & 0xffffff, color, color & 0xffffff},
                new float[]{0, .76f, .99f, 1f});
        paint.setShader(gradient);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
    }

    void draw(Canvas canvas, Path path, RectF bounds, float phase, int alpha) {
        rotation.setRotate(phase * 360);
        rotation.postTranslate(bounds.centerX(), bounds.centerY());
        gradient.setLocalMatrix(rotation);
        paint.setAlpha(alpha);
        canvas.drawPath(path, paint);
    }
}
