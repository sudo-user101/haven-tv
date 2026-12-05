package com.homeswitch.launcher;

import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.PillGlass;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

final class CameraCard extends FrameLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF frame = new RectF();
    private final MorphText title;
    private final TextView badge;
    private Bitmap image;
    private boolean demo, live;
    private long started;
    private long lastSecond = -1;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!live || !demo) return;
            long elapsed = SystemClock.uptimeMillis() - started;
            long seconds = elapsed / 1000;
            if (seconds != lastSecond) {
                lastSecond = seconds;
                badge.setText(String.format(Locale.ROOT, "● REC  %02d:%02d", seconds / 60, seconds % 60));
            }
            invalidate();
            postDelayed(this, 50);
        }
    };

    CameraCard(Context context) {
        super(context);
        setWillNotDraw(false);
        LinearLayout strip = new LinearLayout(context);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setBackground(new PillGlass(getResources().getDisplayMetrics().density));
        strip.setPadding(dp(14), dp(5), dp(14), dp(5));
        title = new MorphText(context);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setSingleLine(false);
        title.setMaxLines(2);
        strip.addView(title, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        badge = new TextView(context);
        badge.setTextColor(0xffff453a);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setPadding(dp(8), 0, 0, 0);
        strip.addView(badge);
        addView(strip, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentDescription("Camera alert");
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    void show(String text, boolean demo, Bitmap still) {
        this.demo = demo;
        live = true;
        started = SystemClock.uptimeMillis();
        lastSecond = -1;
        title.delayNext(45);
        title.setText(text);
        badge.setText("●");
        badge.setContentDescription(demo ? "Demo recording" : "Live");
        frame(still);
        removeCallbacks(tick);
        if (demo) tick.run();
    }

    void stop() {
        live = false;
        removeCallbacks(tick);
        frame(null);
    }

    void frame(Bitmap image) {
        this.image = image;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        paint.setColor(0xff121214);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        if (image == null || image.isRecycled()) return;
        float sx = getWidth() / (float) image.getWidth();
        float sy = getHeight() / (float) image.getHeight();
        float scale = demo ? Math.max(sx, sy) * 1.14f : Math.min(sx, sy);
        float width = image.getWidth() * scale, height = image.getHeight() * scale;
        float pan = demo ? (float) Math.sin((SystemClock.uptimeMillis() - started) / 6500.0) : 0;
        float left = (getWidth() - width) / 2 + (width - getWidth()) * .4f * pan;
        float top = (getHeight() - height) / 2 + (height - getHeight()) * .15f * pan;
        frame.set(left, top, left + width, top + height);
        int save = canvas.save();
        canvas.clipRect(0, 0, getWidth(), getHeight());
        canvas.drawBitmap(image, null, frame, paint);
        canvas.restoreToCount(save);
    }
}
