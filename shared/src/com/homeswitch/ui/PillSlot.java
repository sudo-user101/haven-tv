package com.homeswitch.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.FrameLayout;

public final class PillSlot extends FrameLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final int PLAY_TRACE_MS = 420, PLAY_FILL_MS = 180;
    private final Path clip = new Path();
    private final Path playOutline = new Path(), playSegment = new Path();
    private final PathMeasure playMeasure = new PathMeasure();
    private long playStarted = -1;
    private final RectF photoBounds = new RectF(), profileBounds = new RectF();
    private final PillIconTransition circleTransition = new PillIconTransition();
    private final PillIconTransition glyphTransition = new PillIconTransition();
    private final PlayPauseGlyph playPause = new PlayPauseGlyph(), badgeGlyph = new PlayPauseGlyph();
    private boolean playbackBadge, badgePaused;
    private final SleepAvatar sleep;
    private final ValueAnimator dots = ValueAnimator.ofFloat(0f, 1f);
    private long dotsTime;
    private final Typeface semibold;
    private final int size;
    private final PillIconTransition.Draw circle = new PillIconTransition.Draw() {
        @Override public void icon(Canvas canvas) { drawContent(canvas); }
    };
    private final PillIconTransition.Draw glyph = new PillIconTransition.Draw() {
        @Override public void icon(Canvas canvas) { drawGlyph(canvas); }
    };
    private Shader rim;
    private Object image, profile;
    private PillSlotState.Content content;
    private int plate;
    private Bitmap symbol, profilePlate, initial;
    private long dimStart;
    private float dimFrom, dimTo;
    private final android.util.LruCache<Object, Bitmap> symbols = new android.util.LruCache<>(16);

    public PillSlot(Context context, SleepAvatar sleep, int size) {
        super(context);
        this.sleep = sleep;
        this.size = size;
        semibold = Typeface.createFromAsset(context.getAssets(), "fonts/Inter-SemiBold.ttf");
        addView(sleep, new LayoutParams(size, size, Gravity.CENTER));
        sleep.setVisibility(INVISIBLE);
        sleep.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        float radius = size * .5f;
        clip.addCircle(radius, radius, radius, Path.Direction.CW);
        playOutline.moveTo(size * .35f, size * .342f);
        playOutline.cubicTo(size * .35f, size * .296f, size * .373f, size * .278f, size * .418f, size * .303f);
        playOutline.lineTo(size * .716f, size * .466f);
        playOutline.cubicTo(size * .756f, size * .489f, size * .756f, size * .511f, size * .716f, size * .534f);
        playOutline.lineTo(size * .418f, size * .697f);
        playOutline.cubicTo(size * .373f, size * .722f, size * .35f, size * .704f, size * .35f, size * .658f);
        playOutline.close();
        playMeasure.setPath(playOutline, false);
        dots.setDuration(1200);
        dots.setRepeatCount(ValueAnimator.INFINITE);
        dots.setInterpolator(new android.view.animation.LinearInterpolator());
        dots.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator animation) {
                dotsTime = animation.getCurrentPlayTime();
                invalidate();
            }
        });
        rim = new LinearGradient(0, 0, size, size, 0x8cffffff, 0x14ffffff, Shader.TileMode.CLAMP);
    }

    public void profile(Object picture) {
        if (profile == picture) return;
        profile = picture;
        profilePlate = initial = null;
        if (picture instanceof Avatar) {
            Avatar avatar = (Avatar) picture;
            profilePlate = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            initial = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            float radius = size * .5f;
            avatar.drawPlate(new Canvas(profilePlate), glyphPaint, radius);
            avatar.drawInitial(new Canvas(initial), glyphPaint, radius, radius, radius, semibold);
        } else if (picture instanceof Bitmap) {
            crop((Bitmap) picture, profileBounds);
            dimFrom = dimTo = content == PillSlotState.Content.PROFILE ? 0 : .55f;
        }
        invalidate();
    }

    public void playback(Bitmap photo, boolean paused) {
        String label = paused ? "Play" : "Pause";
        if (photo == null) {
            show(paused ? PillSlotState.Content.PLAY : PillSlotState.Content.PAUSE,
                    paused ? Glyph.PLAY : Glyph.PAUSE, label);
            return;
        }
        boolean samePhoto = playbackBadge && image == photo;
        show(PillSlotState.Content.PERSON, photo, label, true);
        if (samePhoto && paused != badgePaused) {
            if (MorphText.reduced(getContext())) badgeGlyph.clear();
            else badgeGlyph.retarget(badgePaused, paused, SystemClock.uptimeMillis());
            invalidate();
        }
        badgePaused = paused;
    }

    public void show(PillSlotState.Content next, Object value, CharSequence description) {
        show(next, value, description, false);
    }

    private void show(PillSlotState.Content next, Object value, CharSequence description, boolean badge) {
        if (content == next && playbackBadge == badge && java.util.Objects.equals(image, value)) {
            if (!android.text.TextUtils.equals(getContentDescription(), description)) setContentDescription(description);
            return;
        }
        boolean replace = content != null && isShown() && getWidth() > 0;
        boolean reduced = MorphText.reduced(getContext());
        boolean kindFade = movieKind(content, image) || movieKind(next, value);
        boolean glyphSwap = !kindFade && replace && usesProfile(content, image) && usesProfile(next, value);
        boolean morph = glyphSwap && !reduced && playbackGlyph(content) && playbackGlyph(next);
        long now = SystemClock.uptimeMillis();
        boolean trace = next == PillSlotState.Content.DRAW_PLAY && !reduced;
        if (glyphSwap) {
            if (morph) {
                glyphTransition.clear();
                playPause.retarget(content == PillSlotState.Content.PLAY, next == PillSlotState.Content.PLAY, now);
            } else {
                glyphTransition.capture(size, size, glyph);
                playPause.clear();
                if (trace) glyphTransition.leave(false, 0);
                else glyphTransition.beginAvatar(reduced);
            }
            if (profile instanceof Bitmap) {
                dimFrom = dim(now);
                dimTo = next == PillSlotState.Content.PROFILE ? 0 : .55f;
                dimStart = now;
            }
        } else {
            if (replace) circleTransition.capture(getWidth(), getHeight(), circle);
            glyphTransition.clear();
            playPause.clear();
            dimFrom = dimTo = next == PillSlotState.Content.PROFILE ? 0 : .55f;
            if (replace && (kindFade || badge || playbackBadge)) circleTransition.beginFade(reduced ? Motion.REDUCED : 250);
            else if (replace) circleTransition.begin(reduced, 0);
            else circleTransition.clear();
        }
        playStarted = trace ? now : -1;
        playbackBadge = badge;
        badgeGlyph.clear();
        content = next;
        image = value;
        sleep.setVisibility(next == PillSlotState.Content.COUNTDOWN ? VISIBLE : INVISIBLE);
        updateDots();
        symbol = null;
        if (value instanceof Bitmap) crop((Bitmap) value, photoBounds);
        else if (value instanceof Drawable) ((Drawable) value).setBounds(0, 0, size, size);
        setContentDescription(description);
        invalidate();
    }

    public void cameraFrame(Bitmap photo, String description) {
        if (content != PillSlotState.Content.THUMBNAIL || !(image instanceof Bitmap)) {
            show(PillSlotState.Content.THUMBNAIL, photo, description);
            return;
        }
        image = photo;
        crop(photo, photoBounds);
        invalidate();
    }

    private void crop(Bitmap photo, RectF bounds) {
        float scale = size / (float) Math.min(photo.getWidth(), photo.getHeight());
        float w = photo.getWidth() * scale, h = photo.getHeight() * scale;
        bounds.set((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2);
    }

    public void palette(int plate, int ink) {
        boolean changed = this.plate != plate;
        this.plate = plate;
        if (content == PillSlotState.Content.COUNTDOWN) {
            sleep.palette(ink);
            if (changed) invalidate();
        }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        boolean animating = circleTransition.draw(canvas, getWidth(), getHeight(), circle);
        if (!animating) animating = drawContent(canvas);
        if (animating && isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE)
            postInvalidateOnAnimation();
    }

    private boolean drawContent(Canvas canvas) {
        boolean animating = false;
        int save = canvas.save();
        float pictureScale = getWidth() / (float) size;
        canvas.translate(0, (getHeight() - getWidth()) / 2f);
        canvas.scale(pictureScale, pictureScale);
        float radius = size * .5f;
        paint.setColor(Color.WHITE);
        if (usesProfile(content, image)) {
            if (profilePlate != null) canvas.drawBitmap(profilePlate, 0, 0, paint);
            else if (profile instanceof Bitmap) animating = drawProfilePhoto(canvas);
            boolean replacing = glyphTransition.draw(canvas, size, size, glyph);
            animating |= replacing;
            if (!replacing || playStarted >= 0) animating |= drawGlyph(canvas);
        } else if (content == PillSlotState.Content.COUNTDOWN) {
            paint.setColor(plate);
            canvas.drawCircle(radius, radius, radius, paint);
            canvas.translate(-sleep.getLeft(), -sleep.getTop());
            super.dispatchDraw(canvas);
            canvas.translate(sleep.getLeft(), sleep.getTop());
        } else if (image instanceof Bitmap || image instanceof Drawable) {
            int clipped = canvas.save();
            canvas.clipPath(clip);
            if (image instanceof Bitmap) canvas.drawBitmap((Bitmap) image, null, photoBounds, paint);
            else ((Drawable) image).draw(canvas);
            canvas.restoreToCount(clipped);
        }
        paint.setShader(rim);
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        canvas.drawCircle(radius, radius, radius - .5f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        if (playbackBadge) animating |= drawBadge(canvas);
        canvas.restoreToCount(save);
        return animating;
    }

    private boolean drawBadge(Canvas canvas) {
        int save = canvas.save();
        int diameter = Math.round(size * .43f);
        canvas.translate(size * .54f - diameter / 2f, size * .79f - diameter / 2f);
        float radius = diameter / 2f;
        paint.setColor(0xdb1c1c1e);
        canvas.drawCircle(radius, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(0x70ffffff);
        canvas.drawCircle(radius, radius, radius - .5f, paint);
        paint.setStyle(Paint.Style.FILL);
        glyphPaint.setColor(Color.WHITE);
        boolean morphing = badgeGlyph.draw(canvas, glyphPaint, diameter, SystemClock.uptimeMillis());
        if (!morphing) badgeGlyph.draw(canvas, glyphPaint, diameter, badgePaused ? 1f : 0f);
        canvas.restoreToCount(save);
        return morphing;
    }

    private float dim(long now) {
        float progress = Math.min(1, (now - dimStart) / (float) Motion.REDUCED);
        return dimFrom + (dimTo - dimFrom) * progress;
    }

    private boolean drawProfilePhoto(Canvas canvas) {
        int save = canvas.save();
        canvas.clipPath(clip);
        canvas.drawBitmap((Bitmap) profile, null, profileBounds, paint);
        long now = SystemClock.uptimeMillis();
        paint.setColor(Color.BLACK);
        paint.setAlpha(Math.round(255 * dim(now)));
        canvas.drawPath(clip, paint);
        paint.setColor(Color.WHITE);
        canvas.restoreToCount(save);
        return dimFrom != dimTo && now < dimStart + Motion.REDUCED;
    }

    private static boolean movieKind(PillSlotState.Content content, Object value) {
        return content == PillSlotState.Content.KIND && (KindGlyph.MOVIE.equals(value) || KindGlyph.TV.equals(value));
    }

    private static boolean usesProfile(PillSlotState.Content content, Object value) {
        return content == PillSlotState.Content.PROFILE || content == PillSlotState.Content.DOTS
                || value instanceof String || value instanceof Integer;
    }

    private static boolean playbackGlyph(PillSlotState.Content content) {
        return content == PillSlotState.Content.PLAY || content == PillSlotState.Content.PAUSE;
    }

    private boolean drawGlyph(Canvas canvas) {
        paint.setColor(Color.WHITE);
        if (content == PillSlotState.Content.PROFILE) {
            if (initial != null) canvas.drawBitmap(initial, 0, 0, paint);
            return false;
        }
        if (content == PillSlotState.Content.DOTS) {
            drawDots(canvas);
            return false;
        }
        glyphPaint.setColor(Color.WHITE);
        glyphPaint.setShadowLayer(size * .04f, 0, size * .02f, 0x3c000000);
        boolean morphing;
        if (content == PillSlotState.Content.DRAW_PLAY) morphing = drawPlay(canvas);
        else {
            morphing = playbackGlyph(content) && playPause.draw(canvas, glyphPaint, size, SystemClock.uptimeMillis());
            if (!morphing) {
                if (symbol == null) symbol = symbol();
                canvas.drawBitmap(symbol, 0, 0, paint);
            }
        }
        glyphPaint.clearShadowLayer();
        return morphing;
    }

    private boolean drawPlay(Canvas canvas) {
        long elapsed = playStarted < 0 ? PLAY_TRACE_MS + PLAY_FILL_MS : SystemClock.uptimeMillis() - playStarted;
        if (elapsed >= PLAY_TRACE_MS + PLAY_FILL_MS) {
            playStarted = -1;
            canvas.drawPath(playOutline, glyphPaint);
            return false;
        }
        float traced = Math.min(1f, elapsed / (float) PLAY_TRACE_MS);
        playSegment.rewind();
        if (playMeasure.getSegment(0, playMeasure.getLength() * traced, playSegment, true)) {
            glyphPaint.setStyle(Paint.Style.STROKE);
            glyphPaint.setStrokeCap(Paint.Cap.ROUND);
            glyphPaint.setStrokeJoin(Paint.Join.ROUND);
            glyphPaint.setStrokeWidth(size * .045f);
            glyphPaint.setAlpha(Math.round(255 * (1 - Math.max(0f, (elapsed - PLAY_TRACE_MS) / (float) PLAY_FILL_MS))));
            canvas.drawPath(playSegment, glyphPaint);
            glyphPaint.setStyle(Paint.Style.FILL);
        }
        if (elapsed >= PLAY_TRACE_MS) {
            glyphPaint.setAlpha(Math.round(255 * (elapsed - PLAY_TRACE_MS) / (float) PLAY_FILL_MS));
            canvas.drawPath(playOutline, glyphPaint);
        }
        glyphPaint.setAlpha(255);
        return true;
    }

    private Bitmap symbol() {
        Object key = content == PillSlotState.Content.TOMATOES || content == PillSlotState.Content.SCORE
                ? content.name() + image : image;
        Bitmap cached = symbols.get(key);
        if (cached != null) return cached;
        Bitmap raster = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(raster);
        if (playbackGlyph(content)) {
            playPause.draw(canvas, glyphPaint, size, content == PillSlotState.Content.PLAY ? 1f : 0f);
        } else if (content == PillSlotState.Content.LENGTH) {
            drawLength(canvas, (String) image);
        } else if (content == PillSlotState.Content.TOMATOES || content == PillSlotState.Content.SCORE) {
            drawRating(canvas, (String) image);
        } else if (image instanceof String) {
            KindGlyph.draw((String) image, canvas, glyphPaint, size);
        } else {
            new Glyph((Integer) image, null).drawAvatarSymbol(canvas, size);
        }
        symbols.put(key, raster);
        return raster;
    }

    private void drawRating(Canvas canvas, String label) {
        glyphPaint.setTypeface(semibold);
        glyphPaint.setFontFeatureSettings("tnum");
        glyphPaint.setTextAlign(Paint.Align.CENTER);
        glyphPaint.setTextSize(size * .33f);
        float width = glyphPaint.measureText(label);
        if (width > size * .74f) glyphPaint.setTextSize(glyphPaint.getTextSize() * size * .74f / width);
        canvas.drawText(label, size * .5f, size * .75f, glyphPaint);

        int save = canvas.save();
        canvas.translate(size * .5f, size * .31f);
        canvas.scale(size, size);
        glyphPaint.clearShadowLayer();
        if (content == PillSlotState.Content.SCORE) {
            Path star = new Path();
            for (int i = 0; i < 10; i++) {
                double angle = i * Math.PI / 5 - Math.PI / 2;
                float radius = i % 2 == 0 ? .16f : .073f;
                float x = (float) Math.cos(angle) * radius, y = (float) Math.sin(angle) * radius;
                if (i == 0) star.moveTo(x, y);
                else star.lineTo(x, y);
            }
            star.close();
            glyphPaint.setColor(0xffffd46a);
            canvas.drawPath(star, glyphPaint);
        } else if (Integer.parseInt(label.substring(0, label.length() - 1)) >= 60) {
            glyphPaint.setColor(0xffff5147);
            canvas.drawOval(-.155f, -.085f, .155f, .14f, glyphPaint);
            glyphPaint.setColor(0xff75d36c);
            canvas.drawOval(-.085f, -.12f, .095f, -.043f, glyphPaint);
            canvas.drawRoundRect(-.027f, -.155f, .027f, -.078f, .02f, .02f, glyphPaint);
        } else {
            glyphPaint.setColor(0xff83d452);
            canvas.drawOval(-.105f, -.08f, .105f, .10f, glyphPaint);
            canvas.drawCircle(-.12f, -.042f, .046f, glyphPaint);
            canvas.drawCircle(.102f, -.075f, .056f, glyphPaint);
            canvas.drawCircle(.13f, .06f, .039f, glyphPaint);
            canvas.drawCircle(-.062f, .107f, .045f, glyphPaint);
        }
        canvas.restoreToCount(save);
    }

    private void drawLength(Canvas canvas, String label) {
        glyphPaint.setTypeface(semibold);
        glyphPaint.setFontFeatureSettings("tnum");
        glyphPaint.setTextAlign(Paint.Align.CENTER);
        glyphPaint.setTextSize(size * .34f);
        String[] lines = glyphPaint.measureText(label) > size * .74f ? label.split(" ") : new String[]{label};
        float widest = 0;
        for (String line : lines) widest = Math.max(widest, glyphPaint.measureText(line));
        if (widest > size * .74f) glyphPaint.setTextSize(glyphPaint.getTextSize() * size * .74f / widest);
        Paint.FontMetrics metrics = glyphPaint.getFontMetrics();
        float step = glyphPaint.getTextSize() * .92f;
        float y = (size - metrics.ascent - metrics.descent - step * (lines.length - 1)) * .5f;
        for (String line : lines) {
            canvas.drawText(line, size * .5f, y, glyphPaint);
            y += step;
        }
    }

    private void drawDots(Canvas canvas) {
        glyphPaint.setColor(Color.WHITE);
        for (int i = 0; i < 3; i++) {
            long phase = (dotsTime + 1200 - 160 * i) % 1200;
            float rise = 0;
            if (phase < 640 && !dotsReduced) {
                double wave = Math.sin(Math.PI * phase / 640);
                rise = (float) (wave * wave);
            }
            glyphPaint.setAlpha(Math.round(255 * (.55f + .45f * rise)));
            canvas.drawCircle(size * (.5f + .23f * (i - 1)), size * (.61f - .22f * rise),
                    size * .07f, glyphPaint);
        }
    }

    private boolean dotsReduced;

    private void updateDots() {
        dotsReduced = MorphText.reduced(getContext());
        boolean show = content == PillSlotState.Content.DOTS && isAttachedToWindow()
                && getWindowVisibility() == VISIBLE && isShown() && !dotsReduced;
        if (show && !dots.isStarted()) dots.start();
        else if (!show && dots.isStarted()) dots.cancel();
    }

    public void finishGlyphTransition() {
        playStarted = -1;
        playPause.clear();
        badgeGlyph.clear();
        glyphTransition.clear();
        circleTransition.clear();
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateDots();
    }

    @Override protected void onVisibilityChanged(android.view.View view, int visibility) {
        super.onVisibilityChanged(view, visibility);
        if (dots != null) updateDots();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (dots != null) updateDots();
    }

    public void release() {
        dots.cancel();
        playStarted = -1;
        circleTransition.clear();
        glyphTransition.clear();
        playPause.clear();
        badgeGlyph.clear();
        symbols.evictAll();
        symbol = null;
    }

    @Override protected void onDetachedFromWindow() {
        release();
        super.onDetachedFromWindow();
    }
}
