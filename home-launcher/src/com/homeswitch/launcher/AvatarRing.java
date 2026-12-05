package com.homeswitch.launcher;

import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.Motion;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.os.SystemClock;

/**
 * Progress rings drawn around the leading circle of the pill:
 *  - service red: a preview video is loading; fills, completes when the
 *    video appears, then fades;
 *  - blue, just outside it: new artwork is downloading (real percentage).
 */
final class AvatarRing extends View {
    static final int ARTWORK = 0xFF0A84FF, PLAYBACK = 0xFFFF3B30, YOUTUBE = 0xFFFF0033;
    private static final int HANDOFF_MS = Island.FADE_IN_MS;

    /** Is a ring showing around the picture (loading or playing)? The pill halo steps back then. */
    boolean busy() { return live || stallAlpha > 0.05f || loadAlpha > 0.05f || (playAlpha > 0.05f && play >= 0); }

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    /** The mode dot rides this ring's leading edge. */
    ModeDot dot;
    private final Path livePath = new Path();
    static final int DECORATIVE_FRAME_MS = 34;
    static final int PROGRESS_FRAME_MS = 250;
    private static String glowMode = "shadow";
    private boolean live, buffering, freezePulse, debugRedraw;
    private long liveSince, bufferingSince;
    private final Runnable pulse = new Runnable() {
        @Override public void run() { if (visibleRing()) redrawRing(); }
    };
    private final Paint softStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float load, loadAlpha;          // preview loading ring
    private float art = -1, artAlpha;
    private boolean artworkVisible;       // artwork ring (-1 = idle)
    private float play = -1, playAlpha, lastPlay;
    private long playbackFrame;
    private final Runnable playbackSample = new Runnable() {
        @Override public void run() {
            if (play >= 0 && visibleRing()) showPlaybackSample();
        }
    };
    private boolean playbackPaused;
    private ValueAnimator playFade;
    private ValueAnimator loadAnim, loadFade, artFade;
    private final float density;
    private final PreviewProgress progress = new PreviewProgress();
    private long loadStarted, loadExpected;
    private float loaded, loadTarget, stallAlpha, breath = .5f;
    private boolean loading;
    private ValueAnimator stallFade;
    private final Runnable estimate = new Runnable() {
        @Override public void run() {
            if (!loading) return;
            updateLoading(loaded);
            if (loadTarget < .90f && SystemClock.uptimeMillis() - loadStarted < loadExpected * 4)
                postDelayed(this, Motion.LOAD_SAMPLE);
        }
    };

    private final Runnable showLoading = new Runnable() {
        @Override public void run() {
            if (!loading) return;
            loadAlpha = 1f;
            estimate.run();
            redrawRing();
        }
    };

    void stop() {
        buffering = false;
        setLive(false);
        removeCallbacks(pulse);
        loading = false;
        removeCallbacks(estimate);
        removeCallbacks(showLoading);
        for (ValueAnimator a : new ValueAnimator[]{loadAnim, loadFade, artFade, playFade, stallFade}) {
            if (a != null) a.cancel();
        }
        artworkVisible = false;
        loadAlpha = artAlpha = playAlpha = stallAlpha = 0f;
        play = art = -1f;
        removeCallbacks(playbackSample);
        lastPlay = 0f;
        redrawRing();
    }

    AvatarRing(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        track.setStyle(Paint.Style.STROKE);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        softStroke.setStyle(Paint.Style.STROKE);
        softStroke.setStrokeCap(Paint.Cap.ROUND);
    }

    // ---- preview loading ---------------------------------------------------------------

    void startLoading(long expectedMs) {
        setLive(false);
        removeCallbacks(estimate);
        removeCallbacks(showLoading);
        loading = true;
        loadStarted = SystemClock.uptimeMillis();
        loadExpected = expectedMs;
        progress.reset();
        loaded = load = loadTarget = 0f;
        if (loadAnim != null) loadAnim.cancel();
        if (loadFade != null) loadFade.cancel();
        loadAlpha = 0f;
        postDelayed(showLoading, Motion.LOAD_GRACE);
        redrawRing();
    }

    boolean loading() { return loading; }
    float displayedLoad() { return load; }

    private Runnable onHalfLoaded;
    void onHalfLoaded(Runnable callback) { onHalfLoaded = callback; }

    private void setLoad(float value) {
        boolean crossed = load < .5f && value >= .5f;
        load = value;
        if (crossed && onHalfLoaded != null) onHalfLoaded.run();
    }

    void updateLoading(float fraction) {
        if (!loading) return;
        loaded = fraction;
        float target = progress.update(SystemClock.uptimeMillis() - loadStarted, loadExpected, loaded);
        if (target > loadTarget) animateLoad(target, Motion.LOAD_SAMPLE);
    }

    private void animateLoad(float target, long duration) {
        if (loadAnim != null) loadAnim.cancel();
        loadTarget = target;
        loadAnim = anim(load, target, duration, new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { setLoad((float) a.getAnimatedValue()); redrawRing(); }
        });
        loadAnim.start();
    }

    void finishLoading() {
        if (!loading) return;
        loading = false;
        removeCallbacks(estimate);
        removeCallbacks(showLoading);
        if (loadAnim != null) loadAnim.cancel();
        setLoad(1f);
        fadeLoad(0f, HANDOFF_MS);
    }

    void hideLoading() {
        loading = false;
        removeCallbacks(estimate);
        removeCallbacks(showLoading);
        if (loadAnim != null) loadAnim.cancel();
        fadeLoad(0f, Island.FADE_OUT_MS);
    }

    void setBuffering(boolean on) {
        if (buffering == on) return;
        buffering = on;
        if (on) bufferingSince = SystemClock.uptimeMillis();
        if (stallFade != null) stallFade.cancel();
        stallFade = anim(stallAlpha, on ? 1f : 0f, on ? Island.FADE_IN_MS : Island.FADE_OUT_MS,
                new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator a) {
                        stallAlpha = (float) a.getAnimatedValue();
                        redrawRing();
                    }
                });
        stallFade.start();
        updatePulse();
    }

    private void fadeLoad(float to, long ms) {
        if (loadFade != null) loadFade.cancel();
        if (loadAlpha == to) return;
        loadFade = anim(loadAlpha, to, ms, new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { loadAlpha = (float) a.getAnimatedValue(); redrawRing(); }
        });
        loadFade.start();
    }

    // ---- trailer playback ----------------------------------------------------------------

    /** 0..1 through the trailer: a red ring in the same place as the loading ring. */
    void setPlayback(float fraction, boolean paused) {
        float next = Math.max(0f, Math.min(1f, fraction));
        boolean first = play < 0;
        if (first) {
            if (playFade != null) playFade.cancel();
            playFade = anim(playAlpha, 1f, HANDOFF_MS, new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) { playAlpha = (float) a.getAnimatedValue(); redrawRing(); }
            });
            playFade.start();
        }
        play = next;
        removeCallbacks(playbackSample);
        if (first || paused && !playbackPaused) showPlaybackSample();
        else if (lastPlay != play && visibleRing()) {
            long delay = playbackFrame + PROGRESS_FRAME_MS - SystemClock.uptimeMillis();
            if (delay <= 0) showPlaybackSample();
            else postDelayed(playbackSample, delay);
        }
        playbackPaused = paused;
    }

    private void showPlaybackSample() {
        if (lastPlay == play) return;
        lastPlay = play;
        playbackFrame = SystemClock.uptimeMillis();
        redrawRing();
    }

    void hidePlayback() {
        if (play < 0) return;
        play = -1;
        removeCallbacks(playbackSample);
        if (playFade != null) playFade.cancel();
        playFade = anim(playAlpha, 0f, Island.FADE_OUT_MS, new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { playAlpha = (float) a.getAnimatedValue(); redrawRing(); }
        });
        playFade.start();
    }

    // ---- artwork download --------------------------------------------------------------

    /** fraction 0..1 while downloading, or a negative number when done. */
    void setArtwork(float fraction) {
        boolean on = fraction >= 0;
        if (on && art != fraction) {
            art = fraction;
            redrawRing();
        }
        if (artworkVisible == on) return;
        artworkVisible = on;
        if (artFade != null) artFade.cancel();
        artFade = anim(artAlpha, on ? 1f : 0f, on ? Island.FADE_IN_MS : Island.FADE_OUT_MS,
                new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator a) {
                        artAlpha = (float) a.getAnimatedValue();
                        redrawRing();
                    }
                });
        artFade.start();
    }

    private ValueAnimator anim(float from, float to, long ms, ValueAnimator.AnimatorUpdateListener l) {
        ValueAnimator a = LauncherAnimations.ofFloat(from, to);
        a.setDuration(ms);
        a.setInterpolator(Motion.EASE);
        a.addUpdateListener(l);
        return a;
    }

    // ---- drawing -----------------------------------------------------------------------

    private int indicatorColor = PLAYBACK;

    void indicatorColor(int color) {
        if (indicatorColor == color) return;
        indicatorColor = color;
        redrawRing();
    }

    void setLive(boolean on) {
        if (live == on) return;
        live = on;
        liveSince = SystemClock.uptimeMillis();
        redrawRing();
        updatePulse();
    }

    void debugRing(String glow, boolean freeze, boolean redraw) {
        glowMode = "off".equals(glow) || "soft".equals(glow) ? glow : "shadow";
        freezePulse = freeze;
        debugRedraw = redraw;
        updatePulse();
        redrawRing();
    }

    private boolean visibleRing() {
        return isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE;
    }

    private boolean pulsing() {
        return !freezePulse && !MorphText.reduced(getContext()) && (live || buffering);
    }

    private void updatePulse() {
        removeCallbacks(pulse);
        if (visibleRing() && (pulsing() || debugRedraw && live))
            postDelayed(pulse, DECORATIVE_FRAME_MS);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updatePulse();
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (pulse != null) {
            followedSweep = Float.NaN;
            if (!visibleRing()) removeCallbacks(playbackSample);
            else {
                if (play >= 0) showPlaybackSample();
                updateDot();
            }
            updatePulse();
        }
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (pulse != null) updatePulse();
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        livePath.rewind();
        livePath.addCircle(w / 2f, h / 2f, Math.min(w, h) / 2f + density, Path.Direction.CW);
        updateDot();
    }

    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float picR = Math.min(cx, cy);
        float inner = picR + 1.7f * density;
        if (loadAlpha > 0f) ring(c, cx, cy, inner, density, indicatorColor, load, loadAlpha);
        long now = SystemClock.uptimeMillis();
        boolean animate = pulsing();
        if (live) {
            float reveal = animate ? Math.min(1f, (now - liveSince) / 300f) : 1f;
            float wave = animate ? wave(now - liveSince, 2400) : .5f;
            float alpha = reveal * (.55f + .35f * wave);
            arc.setColor(indicatorColor);
            arc.setAlpha(Math.round(255 * alpha));
            arc.setStrokeWidth(2 * density);
            float glow = 4 * density * wave;
            if (glow > 0 && "soft".equals(glowMode)) {
                for (int layer = 2; layer >= 1; layer--) {
                    softStroke.setStrokeWidth(2 * density + layer * glow);
                    softStroke.setColor(tint(indicatorColor, alpha * (layer == 1 ? .19f : .09f)));
                    c.drawPath(livePath, softStroke);
                }
            } else if (glow > 0 && "shadow".equals(glowMode)) {
                arc.setShadowLayer(glow, 0, 0, tint(indicatorColor, .35f * alpha));
            }
            c.drawPath(livePath, arc);
            arc.clearShadowLayer();
        } else {
            if (buffering) breath = animate ? wave(now - bufferingSince, 3000) : .5f;
            if (stallAlpha > 0f) ring(c, cx, cy, inner, density, indicatorColor,
                    .22f + .1f * breath, stallAlpha * (.55f + .35f * breath));
            if (playAlpha > 0f) {
                float alpha = playAlpha * (1f - stallAlpha);
                r.set(cx - inner, cy - inner, cx + inner, cy + inner);
                track.setStrokeWidth(2 * density);
                track.setColor(tint(0xffffffff, .12f * alpha));
                c.drawArc(r, 0, 360, false, track);
                drawArc(c, r, arc, 360 * lastPlay, 2 * density, density, indicatorColor, alpha);
            }
        }
        if (artAlpha > 0f && art >= 0) ring(c, cx, cy, picR + 5f * density, 1.7f * density, ARTWORK, art, artAlpha);
        if (animate || debugRedraw && live) updatePulse();
    }

    private float followedSweep = Float.NaN, followedRadius;

    private void redrawRing() {
        updateDot();
        invalidate();
    }

    private void updateDot() {
        if (dot == null || !visibleRing() || getWidth() == 0 || getHeight() == 0) return;
        float tip = live ? 0f : loadAlpha > .5f ? 360 * Math.min(1f, load) : playAlpha > .5f ? 360 * lastPlay : 0f;
        float radius = Math.min(getWidth(), getHeight()) / 2f + 1.7f * density;
        if (followedSweep == tip && followedRadius == radius) return;
        followedSweep = tip;
        followedRadius = radius;
        dot.follow(tip, radius);
    }

    private static float wave(long elapsed, int period) {
        return (float) (.5 - .5 * Math.cos((elapsed % period) * 2 * Math.PI / period));
    }

    static void drawArc(Canvas c, RectF bounds, Paint paint, float sweep, float width,
                        float density, int color, float alpha) {
        if (sweep <= 1f || alpha <= 0f) return;
        paint.setStrokeWidth(width);
        paint.setColor(tint(color, alpha));
        if (color == PLAYBACK && "soft".equals(glowMode)) {
            for (int layer = 2; layer >= 1; layer--) {
                paint.setStrokeWidth(width + layer * 2 * density);
                paint.setColor(tint(color, alpha * (layer == 1 ? .19f : .09f)));
                c.drawArc(bounds, -90, sweep, false, paint);
            }
            paint.setStrokeWidth(width);
            paint.setColor(tint(color, alpha));
        } else if (color == PLAYBACK && "shadow".equals(glowMode)) {
            paint.setShadowLayer(2 * density, 0, 0, tint(color, .35f * alpha));
        }
        c.drawArc(bounds, -90, sweep, false, paint);
        paint.clearShadowLayer();
    }

    private static int tint(int color, float alpha) {
        return (color & 0xffffff) | (Math.round(255 * alpha) << 24);
    }

    private void ring(Canvas c, float cx, float cy, float rad, float w, int color, float frac, float alpha) {
        r.set(cx - rad, cy - rad, cx + rad, cy + rad);
        track.setStrokeWidth(w);
        track.setColor((color & 0xffffff) | ((int) (30 * alpha) << 24));
        c.drawArc(r, 0, 360, false, track);
        drawArc(c, r, arc, 360 * Math.min(1f, frac), w, density, color, alpha);
    }
}
