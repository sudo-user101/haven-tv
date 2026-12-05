package com.homeswitch.tv;

import com.homeswitch.performance.SwitchFrames;

import com.homeswitch.motion.Motion;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class VolumeHud {
    private static final int XIAOMI_HIDE_MS = 3400;
    private static final DecelerateInterpolator EASE_OUT = new DecelerateInterpolator(2f);
    private final Context context;
    private final Handler handler;
    private final WindowManager windows;
    private final float density;
    private final Point displaySize = new Point();
    private final Rect displayBounds = new Rect();
    private final Rect positionedBounds = new Rect();
    private boolean attached;
    private final SwitchFrames.Timings drawTimings = new SwitchFrames.Timings();
    private final SwitchFrames.Timings glassTimings = new SwitchFrames.Timings();
    private final SwitchFrames.Timings trackTimings = new SwitchFrames.Timings();
    private final SwitchFrames.Timings glyphTimings = new SwitchFrames.Timings();
    private FrameLayout window;
    private Slider slider;
    private Glass tag;
    private TextView title, subtitle;
    private VolumeKeys.Route lastRoute;
    private boolean hiding;
    private boolean sliderHidden;
    private boolean tagHidden;

    private final Runnable hideTag = new Runnable() {
        @Override public void run() {
            Motion.transform(tag, dp(12), 0, 1, 200, false);
            Motion.fade(tag, 0, Motion.reduced(context) ? Motion.REDUCED : 200, new Runnable() {
                @Override public void run() {
                    tagHidden = true;
                    closeWhenHidden();
                }
            });
        }
    };

    private final Runnable hide = new Runnable() {
        @Override public void run() {
            hiding = true;
            Motion.cancelFade(slider);
            Motion.transform(slider, dp(8), 0, 1, 200, false);
            Motion.fade(slider, 0, Motion.reduced(context) ? Motion.REDUCED : 200, new Runnable() {
                @Override public void run() {
                    sliderHidden = true;
                    closeWhenHidden();
                }
            });
        }
    };

    VolumeHud(Context context, Handler handler) {
        this.context = context;
        this.handler = handler;
        windows = context.getSystemService(WindowManager.class);
        density = context.getResources().getDisplayMetrics().density;
    }

    boolean isShowing() {
        return window != null && !hiding;
    }

    boolean outputChanged(VolumeKeys.Route route) {
        return lastRoute != null && (lastRoute.kind != route.kind
                || !lastRoute.title.equals(route.title) || !lastRoute.subtitle.equals(route.subtitle));
    }

    void deferHide() {
        if (window == null || sliderHidden) return;
        if (hiding) {
            Motion.cancelFade(slider);
            Motion.transform(slider, 0, 0, 1, 200, false);
            sliderHidden = false;
            Motion.fade(slider, 1, Motion.reduced(context) ? Motion.REDUCED : 200, null);
            hiding = false;
        }
        handler.removeCallbacks(hide);
        handler.postDelayed(hide, XIAOMI_HIDE_MS);
    }

    void show(VolumeKeys.Route route, float level, boolean silent,
            float previousLevel, boolean previouslySilent) {
        boolean fresh = window == null;
        boolean entering = fresh || hiding;
        if (window == null) {
            window = new FrameLayout(context);
            window.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            slider = new Slider(previouslySilent ? 0f : previousLevel);
            tag = new Glass(0xe01c1c1e, false);
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(16), dp(9), dp(16), dp(9));
            title = label(16, Color.WHITE);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            subtitle = label(12, 0x99ffffff);
            labels.addView(title);
            labels.addView(subtitle);
            tag.addView(labels);
            window.addView(tag);
            window.addView(slider);
        }

        slider.update(route.hudGlyph(), level, silent);
        if (entering || outputChanged(route)) {
            title.setText(route.title);
            subtitle.setText(route.subtitle);
            subtitle.setVisibility(route.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            Motion.cancelFade(tag);
            Motion.transform(tag, 0, 0, 1, 200, false);
            Motion.fade(tag, 1, Motion.reduced(context) ? Motion.REDUCED : 200, null);
            tagHidden = false;
            handler.removeCallbacks(hideTag);
            handler.postDelayed(hideTag, 2000);
        }
        lastRoute = route;

        if (entering) {
            hiding = false;
            sliderHidden = false;
            Motion.cancelFade(slider);
            if (fresh) {
                slider.setAlpha(0f);
                Motion.transform(slider, dp(8), 0, 1, 200, true);
            }
            Motion.transform(slider, 0, 0, 1, 200, false);
            Motion.fade(slider, 1, Motion.reduced(context) ? Motion.REDUCED : 200, null);
        }
        position();
    }

    private void closeWhenHidden() {
        if (sliderHidden && tagHidden) close();
    }

    private TextView label(int sp, int color) {
        TextView view = new TextView(context);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setSingleLine();
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        return view;
    }

    private void position() {
        windows.getDefaultDisplay().getRealSize(displaySize);
        Point size = displaySize;
        Rect bounds = displayBounds;
        bounds.set(Math.round(size.x * 1790f / 1920), Math.round(size.y * 263f / 1080),
                Math.round(size.x * 1888f / 1920), Math.round(size.y * 816f / 1080));
        if (attached && bounds.equals(positionedBounds)) return;

        int shadow = dp(32);
        int gap = dp(16);
        int tagWidth = Math.max(0, Math.min(dp(300), bounds.left - gap));
        int contentHeight = Math.max(bounds.height(), dp(64));
        int sliderLeft = shadow + tagWidth + gap;
        FrameLayout.LayoutParams sliderLayout = new FrameLayout.LayoutParams(
                bounds.width(), bounds.height(), Gravity.TOP | Gravity.LEFT);
        sliderLayout.leftMargin = sliderLeft;
        sliderLayout.topMargin = shadow + (contentHeight - bounds.height()) / 2;
        slider.setLayoutParams(sliderLayout);

        FrameLayout.LayoutParams tagLayout = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        tagLayout.rightMargin = shadow + bounds.width() + gap;
        tag.setLayoutParams(tagLayout);
        title.setMaxWidth(Math.max(0, tagWidth - dp(32)));
        subtitle.setMaxWidth(Math.max(0, tagWidth - dp(32)));
        tag.setVisibility(tagWidth > dp(32) ? View.VISIBLE : View.INVISIBLE);

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                sliderLeft + bounds.width() + shadow, contentHeight + 2 * shadow,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = bounds.left - sliderLeft;
        params.y = bounds.top - sliderLayout.topMargin;
        try {
            if (!attached) windows.addView(window, params);
            else windows.updateViewLayout(window, params);
            attached = true;
            positionedBounds.set(bounds);
        } catch (WindowManager.BadTokenException | SecurityException e) {
            Log.w("HomeSwitch", "Could not position volume overlay", e);
            close();
        }
    }

    void close() {
        handler.removeCallbacks(hide);
        handler.removeCallbacks(hideTag);
        if (window == null) return;
        slider.animate().cancel();
        slider.stop();
        tag.animate().cancel();
        if (attached) windows.removeViewImmediate(window);
        attached = false;
        long glass = glassTimings.maxNs(), track = trackTimings.maxNs(), glyph = glyphTimings.maxNs();
        long slowest = Math.max(glass, Math.max(track, glyph));
        if (slowest > 0) SwitchFrames.logSlowest(
                "volume HUD " + (slowest == glass ? "glass" : slowest == track ? "track" : "icon"), slowest);
        glassTimings.report("volume HUD glass");
        trackTimings.report("volume HUD track");
        glyphTimings.report("volume HUD icon");
        drawTimings.report("volume HUD draw");
        window = null;
        slider = null;
        tag = null;
        title = null;
        subtitle = null;
        lastRoute = null;
        hiding = false;
        sliderHidden = false;
        tagHidden = false;
    }

    private int dp(float value) {
        return Math.round(value * density);
    }

    private class Glass extends FrameLayout {
        private final Paint glassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final GradientDrawable background = new GradientDrawable();
        private final boolean vertical;
        private Shader sheen, rim;
        private float radius;

        Glass(int color, boolean vertical) {
            super(context);
            this.vertical = vertical;
            setWillNotDraw(false);
            background.setColor(color);
            setBackground(background);
            setElevation(dp(24));
            if (Build.VERSION.SDK_INT >= 28) setOutlineSpotShadowColor(0x99000000);
        }

        @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
            if (w == 0 || h == 0) return;
            radius = Math.min(w, h) / 2f;
            background.setCornerRadius(radius);
            invalidateOutline();
            sheen = vertical ? new LinearGradient(0, 0, w * 0.4f, 0,
                    0x24ffffff, 0x00ffffff, Shader.TileMode.CLAMP) : null;
            rim = new LinearGradient(0, 0, 0, h,
                    0x73ffffff, 0x0fffffff, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (sheen != null) {
                glassPaint.setStyle(Paint.Style.FILL);
                glassPaint.setShader(sheen);
                canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, glassPaint);
            }
            glassPaint.setShader(rim);
            glassPaint.setStyle(Paint.Style.STROKE);
            glassPaint.setStrokeWidth(density);
            float inset = density / 2f;
            float innerRadius = Math.max(0f, radius - inset);
            canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset,
                    innerRadius, innerRadius, glassPaint);
        }
    }

    private final class Slider extends Glass {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final Path clip = new Path();
        private final Path bluetooth = new Path(), speaker = new Path();
        private final ValueAnimator barAnimation = ValueAnimator.ofFloat(0f, 1f);
        private float bar, barFrom, barTarget, level;
        private float width, iconSize, padding, top, bottom, radius;
        private int glyph;
        private boolean silent;

        Slider(float initialLevel) {
            super(0xff1c1c1e, true);
            bar = barTarget = initialLevel;
            bluetooth.moveTo(6, 6);
            bluetooth.lineTo(17, 17);
            bluetooth.lineTo(12, 22);
            bluetooth.lineTo(12, 2);
            bluetooth.lineTo(17, 7);
            bluetooth.lineTo(6, 18);
            speaker.moveTo(3, 9);
            speaker.lineTo(6, 9);
            speaker.lineTo(11, 5);
            speaker.lineTo(11, 19);
            speaker.lineTo(6, 15);
            speaker.lineTo(3, 15);
            speaker.close();
            barAnimation.setDuration(200);
            barAnimation.setInterpolator(EASE_OUT);
            barAnimation.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator animation) {
                    bar = barFrom + (barTarget - barFrom) * animation.getAnimatedFraction();
                    invalidate();
                }
            });
        }

        void update(int glyph, float level, boolean silent) {
            boolean iconChanged = this.glyph != glyph || this.silent != silent
                    || waves(this.level) != waves(level);
            this.glyph = glyph;
            this.level = level;
            this.silent = silent;
            float target = silent ? 0f : level;
            if (barTarget != target) animateBar(target);
            if (iconChanged) invalidate();
        }

        private void animateBar(float target) {
            stop();
            barFrom = bar;
            barTarget = target;
            barAnimation.start();
        }

        void stop() { barAnimation.cancel(); }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w, h, oldW, oldH);
            width = w / density;
            float height = h / density;
            iconSize = Math.min(24f, Math.min(width * 0.6f, height * 0.3f));
            padding = Math.min(12f, Math.min(width * 0.2f, height * 0.1f));
            top = iconSize + 2 * padding;
            bottom = height - padding;
            radius = (width - 2 * padding) / 2f;
            clip.rewind();
            clip.addRoundRect(padding, top, width - padding, bottom, radius, radius, Path.Direction.CW);
        }

        @Override protected void onDraw(Canvas canvas) {
            long started = SwitchFrames.enabled ? System.nanoTime() : 0;
            super.onDraw(canvas);
            long trackStart = started == 0 ? 0 : System.nanoTime();
            canvas.save();
            canvas.scale(density, density);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x29ffffff);
            canvas.drawRoundRect(padding, top, width - padding, bottom, radius, radius, paint);
            if (bar > 0f) {
                float fillHeight = (bottom - top) * bar;
                float fillRadius = Math.min(radius, fillHeight / 2f);
                canvas.save();
                canvas.clipPath(clip);
                paint.setColor(Color.WHITE);
                canvas.drawRoundRect(padding, bottom - fillHeight, width - padding, bottom,
                        fillRadius, fillRadius, paint);
                canvas.restore();
            }
            long glyphStart = started == 0 ? 0 : System.nanoTime();
            canvas.translate((width - iconSize) / 2f, padding);
            canvas.scale(iconSize / 24f, iconSize / 24f);
            drawGlyph(canvas, silent ? VolumeKeys.SPEAKER : glyph, silent, 255);
            canvas.restore();
            if (started != 0) {
                long finished = System.nanoTime();
                glassTimings.draw(trackStart - started);
                trackTimings.draw(glyphStart - trackStart);
                glyphTimings.draw(finished - glyphStart);
                drawTimings.draw(finished - started);
            }
        }

        private void drawGlyph(Canvas canvas, int icon, boolean crossed, int alpha) {
            paint.setColor(Color.WHITE);
            paint.setAlpha(alpha);
            paint.setStrokeWidth(1.65f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStyle(Paint.Style.STROKE);

            if (icon == VolumeKeys.TV) {
                canvas.drawRoundRect(2, 4, 22, 17, 2, 2, paint);
                canvas.drawLine(8, 20, 16, 20, paint);
            } else if (icon == VolumeKeys.BLUETOOTH_GLYPH) {
                canvas.drawPath(bluetooth, paint);
            } else if (icon == VolumeKeys.HEADPHONES) {
                canvas.drawArc(3, 3, 21, 21, 180, 180, false, paint);
                canvas.drawLine(3, 12, 3, 17, paint);
                canvas.drawLine(21, 12, 21, 17, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(3, 12, 8, 21, 2, 2, paint);
                canvas.drawRoundRect(16, 12, 21, 21, 2, 2, paint);
            } else {
                drawSpeaker(canvas, crossed);
            }
        }

        private int waves(float volume) { return (int) Math.ceil(volume * 3f); }

        private void drawSpeaker(Canvas canvas, boolean crossed) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawPath(speaker, paint);
            paint.setStyle(Paint.Style.STROKE);
            if (crossed) {
                canvas.drawLine(21, 4, 4, 21, paint);
                return;
            }

            int waves = waves(level);
            for (int i = 0; i < waves; i++) {
                float radius = 5 + i * 3;
                bounds.set(11 - radius, 12 - radius, 11 + radius, 12 + radius);
                canvas.drawArc(bounds, -44, 88, false, paint);
            }
        }
    }
}
