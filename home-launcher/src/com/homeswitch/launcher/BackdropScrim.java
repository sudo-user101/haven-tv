package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Shader;
import android.view.View;

/** Caches all shading in a small mask and rebuilds it only when the size or dock shading changes.
 *  ARGB_8888, not ALPHA_8: this box's GPU samples A8 textures as opaque grey. */
final class BackdropScrim extends View {
    private final float density;
    private final Paint paint = new Paint();
    private final Paint shade = new Paint();
    private Bitmap fixedMask;
    private Bitmap mask;
    private Canvas maskCanvas;
    private float bottom = 1f;

    BackdropScrim(Context context) {
        super(context);
        forceHasOverlappingRendering(false);
        density = getResources().getDisplayMetrics().density;
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        if (w <= 0 || h <= 0) return;
        // The gradients are smooth across hundreds of pixels. Keep the mask at quarter resolution.
        int width = (w + 3) / 4, height = (h + 3) / 4;
        fixedMask = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(fixedMask);
        canvas.scale(width / (float) w, height / (float) h);
        shade.setShader(gradient(0, 0, 0, 240 * density, 130, 45));
        canvas.drawRect(0, 0, w, h, shade);
        shade.setShader(gradient(0, 0, 560 * density, 0, 110, 35));
        canvas.drawRect(0, 0, w, h, shade);

        mask = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        maskCanvas = new Canvas(mask);
        BitmapShader shader = new BitmapShader(mask, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix scale = new Matrix();
        scale.setScale(w / (float) width, h / (float) height);
        shader.setLocalMatrix(scale);
        paint.setShader(shader);
        paint.setFilterBitmap(true);
        updateMask();
    }

    void setBottom(float strength) {
        if (bottom == strength) return;
        boolean changed = Math.round(170 * bottom) != Math.round(170 * strength)
                || Math.round(70 * bottom) != Math.round(70 * strength);
        bottom = strength;
        if (!changed) return;
        updateMask();
        invalidate();
    }

    float bottom() { return bottom; }

    private void updateMask() {
        if (maskCanvas == null) return;
        maskCanvas.drawColor(0, PorterDuff.Mode.CLEAR);
        maskCanvas.drawBitmap(fixedMask, 0, 0, null);
        int h = mask.getHeight();
        float depth = 260 * density * h / getHeight();
        shade.setShader(gradient(0, h, 0, h - depth,
                Math.round(170 * bottom), Math.round(70 * bottom)));
        maskCanvas.drawRect(0, 0, mask.getWidth(), h, shade);
    }

    private static LinearGradient gradient(float x0, float y0, float x1, float y1, int start, int middle) {
        return new LinearGradient(x0, y0, x1, y1, new int[]{start << 24, middle << 24, 0},
                null, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
    }
}
