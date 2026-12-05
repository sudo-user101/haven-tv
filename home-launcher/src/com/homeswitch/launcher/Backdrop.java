package com.homeswitch.launcher;

import com.homeswitch.ui.GlassContrast;
import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.Motion;
import com.homeswitch.motion.Spring;
import com.homeswitch.ui.PillSlotState;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.Surface;
import android.view.PixelCopy;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONObject;


/**
 * Full-screen background: artwork that cross-fades and drifts slowly (Ken Burns),
 * with an optional muted preview (Plex video or YouTube) that fades in on top.
 */
final class Backdrop extends FrameLayout {

    private static final LruCache<String, Double> YOUTUBE_ASPECTS = new LruCache<>(200);
    private static final double DEFAULT_YOUTUBE_ASPECT = 16.0 / 9;
    private static final int PREVIEW_VEIL = 0x73000000;
    static final float PREVIEW_RENDER_SCALE = 0.5f;
    private static final int FULL_RENDER_WIDTH = 1920;
    private static final int FULL_RENDER_HEIGHT = 1080;

    private final ImageView[] layers = new ImageView[2];
    private int front = 0;
    private final ImageView previewArtwork;
    private Bitmap blurredArtwork;
    private int fillGeneration;
    private boolean fillPending;
    private final SurfaceView video;
    private float previewRenderScale = PREVIEW_RENDER_SCALE;
    static final int FULL_MOTION_MS = 450;
    private boolean fullscreen;
    private float framing;
    private long fullTransitionAt;
    private float enterCrop;
    private boolean enterBlank, enterRelayout;
    private final com.homeswitch.motion.Motion.Driver frameMotion =
            new com.homeswitch.motion.Motion.Driver(0, Spring.PILL_DAMPING) {
        @Override protected void apply(float value) {
            framing = Math.max(0f, Math.min(1f, value));
            applyFraming(video);
            if (webActive) applyFraming(web);
            previewArtwork.setAlpha(1f - framing);
            if (value == (fullscreen ? 1f : 0f)) {
                updatePreviewFill();
                logFullEnter();
            }
        }
    };
    private final View stillBase;
    private final ImageView previewCover;
    private android.animation.ValueAnimator coverFade;
    private View raisedPreview;
    private final StillVisibility stillVisibility = new StillVisibility();
    private Runnable pendingVideo;
    private int videoWidth, videoHeight;
    private WebView web;
    private MediaPlayer player;
    private Surface surface;
    private final Handler h = new Handler(Looper.getMainLooper());
    private int token = 0; // invalidates late callbacks after the item changes

    interface SampleListener {
        /** Null bands mean neutral glass over video. */
        void onSample(int[] bands, double luminance);
    }

    private static final long SAMPLE_INTERVAL_MS = 1500;
    private View sampleTarget;
    private SampleListener sampleListener;
    private Bitmap artwork;
    private final Bitmap videoSample = Bitmap.createBitmap(48, 27, Bitmap.Config.ARGB_8888);
    private Bitmap sampledBitmap;
    private final RectF sampledArea = new RectF();
    private boolean sampledNeutral;

    private final Runnable resampleArtwork = new Runnable() { @Override public void run() {
        if (!videoShowing) sampleArtwork();
    } };
    private final int[] targetLocation = new int[2], sourceLocation = new int[2];
    private final RectF sampleArea = new RectF();
    private final RectF videoSampleArea = new RectF();
    private final Matrix sampleMatrix = new Matrix(), inverseSampleMatrix = new Matrix();

    private final Runnable sampleVideo = new Runnable() {
        @Override public void run() {
            if (!videoShowing || player == null || sampleListener == null) return;
            if (!Workers.interactive() && surface != null) {
                final int generation = token;
                try {
                    PixelCopy.request(video, videoSample, new PixelCopy.OnPixelCopyFinishedListener() {
                        @Override public void onPixelCopyFinished(int result) {
                            if (result != PixelCopy.SUCCESS || generation != token || !videoShowing
                                    || !locateSampleArea(video)) return;
                            videoSampleArea.set(sampleArea);
                            // PixelCopy scales the whole buffer, so map from the displayed surface bounds.
                            sampleMatrix.setScale(videoSample.getWidth() / (float) video.getWidth(),
                                    videoSample.getHeight() / (float) video.getHeight());
                            sampleMatrix.mapRect(videoSampleArea);
                            samplePreviewBands();
                        }
                    }, h);
                } catch (IllegalArgumentException e) {
                    // The holder can lose its surface before the copy starts.
                }
            }
            h.postDelayed(this, SAMPLE_INTERVAL_MS);
        }
    };

    void setSampleListener(View target, SampleListener listener) {
        sampleTarget = target;
        sampleListener = listener;
        target.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                removeCallbacks(resampleArtwork);
                postDelayed(resampleArtwork, 80);
            }
        });
    }

    private boolean locateSampleArea(View source) {
        if (sampleTarget == null || !sampleTarget.isLaidOut() || !source.isLaidOut()) return false;
        sampleTarget.getLocationOnScreen(targetLocation);
        source.getLocationOnScreen(sourceLocation);
        float left = targetLocation[0] - sourceLocation[0], top = targetLocation[1] - sourceLocation[1];
        sampleArea.set(left, top, left + sampleTarget.getWidth(), top + sampleTarget.getHeight());
        return !sampleArea.isEmpty();
    }

    private void sampleArtwork() {
        if (sampleListener == null) return;
        if (artwork == null || artwork.isRecycled() || artwork.getConfig() == Bitmap.Config.HARDWARE) {
            if (sampledBitmap != null || sampledNeutral) {
                sampledBitmap = null;
                sampledNeutral = false;
                int dark = GlassContrast.DARK;
                java.util.Arrays.fill(sampleBandColors, dark);
                sampleListener.onSample(sampleBandColors, -1);
            }
            return;
        }
        ImageView layer = layers[front];
        if (!locateSampleArea(layer)) return;
        // The screen origin already includes the layer's drift translation and pivot offset.
        sampleMatrix.setScale(1f / layer.getScaleX(), 1f / layer.getScaleY());
        sampleMatrix.mapRect(sampleArea);
        // Use ImageView's CENTER_CROP matrix, including its rounded offsets and drawable density.
        if (!layer.getImageMatrix().invert(inverseSampleMatrix)) return;
        inverseSampleMatrix.mapRect(sampleArea);
        Drawable drawable = layer.getDrawable();
        if (drawable == null) return;
        android.graphics.Rect bounds = drawable.getBounds();
        if (bounds.isEmpty()) return;
        sampleMatrix.setScale(artwork.getWidth() / (float) bounds.width(),
                artwork.getHeight() / (float) bounds.height());
        sampleMatrix.mapRect(sampleArea);
        if (sampledBitmap != artwork || !sampledArea.equals(sampleArea)) sampleBands(artwork);
    }

    private final int[] sampleBandColors = new int[3];

    private void sampleBands(Bitmap bitmap) {
        if (bitmap != videoSample
                && !sampleArea.intersect(0, 0, bitmap.getWidth(), bitmap.getHeight())) return;
        int[] bands = sampleBandColors;
        double luminance = 0;
        for (int band = 0; band < bands.length; band++) {
            int red = 0, green = 0, blue = 0;
            for (int row = 0; row < 8; row++) {
                float y = (row + .5f) / 8;
                for (int column = 0; column < 8; column++) {
                    float x = (band + (column + .5f) / 8) / bands.length;
                    int color = bitmap == videoSample ? previewPixel(x, y)
                            : bitmap.getPixel((int) (sampleArea.left + x * sampleArea.width()),
                                    (int) (sampleArea.top + y * sampleArea.height()));
                    red += Color.red(color);
                    green += Color.green(color);
                    blue += Color.blue(color);
                    luminance += Color.luminance(color);
                }
            }
            float r = red / 64f, g = green / 64f, b = blue / 64f;
            float gray = .213f * r + .715f * g + .072f * b;
            bands[band] = Color.rgb(saturate(r, gray), saturate(g, gray), saturate(b, gray));
        }
        sampledBitmap = bitmap;
        sampledArea.set(sampleArea);
        sampledNeutral = false;
        sampleListener.onSample(bands, luminance / 192);
    }

    private void samplePreviewBands() {
        if (previewArtwork.getVisibility() == View.VISIBLE && blurredArtwork != null && locateSampleArea(previewArtwork)
                && previewArtwork.getImageMatrix().invert(inverseSampleMatrix)) {
            inverseSampleMatrix.mapRect(sampleArea);
            android.graphics.Rect bounds = previewArtwork.getDrawable().getBounds();
            if (!bounds.isEmpty()) {
                sampleMatrix.setScale(blurredArtwork.getWidth() / (float) bounds.width(),
                        blurredArtwork.getHeight() / (float) bounds.height());
                sampleMatrix.mapRect(sampleArea);
                sampleBands(videoSample);
                return;
            }
        }
        sampleArea.setEmpty();
        sampleBands(videoSample);
    }

    private int previewPixel(float x, float y) {
        float vx = videoSampleArea.left + x * videoSampleArea.width();
        float vy = videoSampleArea.top + y * videoSampleArea.height();
        if (vx >= 0 && vy >= 0 && vx < videoSample.getWidth() && vy < videoSample.getHeight()) {
            return videoSample.getPixel((int) vx, (int) vy);
        }
        if (sampleArea.isEmpty()) return Color.BLACK;
        int ax = Math.max(0, Math.min(blurredArtwork.getWidth() - 1,
                (int) (sampleArea.left + x * sampleArea.width())));
        int ay = Math.max(0, Math.min(blurredArtwork.getHeight() - 1,
                (int) (sampleArea.top + y * sampleArea.height())));
        int color = blurredArtwork.getPixel(ax, ay);
        int light = 255 - Color.alpha(PREVIEW_VEIL);
        return Color.rgb(Color.red(color) * light / 255, Color.green(color) * light / 255,
                Color.blue(color) * light / 255);
    }

    private static int saturate(float channel, float gray) {
        return Math.max(0, Math.min(255, Math.round(gray + (channel - gray) * 1.2f)));
    }

    private void sampleNeutral() {
        sampledBitmap = null;
        sampledNeutral = true;
        sampleListener.onSample(null, 0);
    }

    /** Told when a preview's video actually appears over the artwork, and when it goes away. */
    interface VideoListener {
        void onVideoShowing(boolean showing);
        void onPreviewPlaying();
        void onPreviewState(PillSlotState.Preview state);
        void onLoadingProgress(float fraction);
        void onPreviewFailed(boolean terminal, Integer code);
        void onPreviewImminent();
        void onBuffering(boolean buffering);
        void onPreviewEnded();          // stopped for any reason
        void onPreviewCompleting();
        boolean onTrailerEnded();
        void onFullscreenEnded();
        void onPreviewFinished();       // played to its end (or its time limit): time for the next one
    }

    /** End of the trailer / the YouTube clip: stop, then let the home screen move on. */
    private void finished(final String reason) {
        if (trailerPlayback && startedPlayback && videoShowing && !windowPaused && videoListener != null
                && videoListener.onTrailerEnded()) return;
        if (webActive && highlight && raisedPreview != null) {
            if (endingHighlight) return;
            endingHighlight = true;
            fadeToArtwork(new Runnable() {
                @Override public void run() { completePreview(reason); }
            });
        } else completePreview(reason);
    }

    private void completePreview(String reason) {
        if (videoListener != null) videoListener.onPreviewCompleting();
        stopPreview(reason);
        final int finishedToken = token;
        h.post(new Runnable() {
            @Override public void run() {
                if (finishedToken == token && videoListener != null) videoListener.onPreviewFinished();
            }
        });
    }
    private VideoListener videoListener;
    private boolean videoShowing;
    void setVideoListener(VideoListener l) { videoListener = l; }

    private void videoShowing(boolean on) {
        if (videoShowing == on) return;
        videoShowing = on;
        if (!on && fullTransitionAt != 0) enterBlank = true;
        if (on && player != null) nativeCaption.bringToFront();
        if (!on) clearNativeCaption();
        updatePreviewFill();
        h.removeCallbacks(sampleVideo);
        if (!on) {
            sampleArtwork();
        } else if (sampleListener != null) {
            if (player != null && !fullscreen) sampleVideo.run();
            if (player == null || sampledBitmap != videoSample) sampleNeutral();
        }
        if (videoListener != null) videoListener.onVideoShowing(on);
    }

    int fillCacheBytes() { return blurredArtwork == null ? 0 : blurredArtwork.getAllocationByteCount(); }

    private void clearPreviewFill() {
        fillGeneration++;
        fillPending = false;
        blurredArtwork = null;
        previewArtwork.setImageDrawable(null);
    }

    private void updatePreviewFill() {
        boolean vertical = webActive ? youtubeAspect < 1 : videoWidth > 0 && videoWidth < videoHeight;
        boolean show = videoShowing && vertical && (!fullscreen || framing < 1f);
        if (previewArtwork.getVisibility() != (show ? View.VISIBLE : View.INVISIBLE))
            previewArtwork.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        if (!show) {
            if (fillPending || blurredArtwork != null) clearPreviewFill();
            return;
        }
        if (artwork != null && blurredArtwork == null && !fillPending) {
            final Bitmap still = artwork;
            final int generation = fillGeneration;
            fillPending = true;
            previewArtwork.setImageBitmap(still);
            Workers.IO.execute(new Runnable() {
                @Override public void run() {
                    final Bitmap blurred = blurArtwork(still);
                    post(new Runnable() {
                        @Override public void run() {
                            if (generation != fillGeneration) { blurred.recycle(); return; }
                            fillPending = false;
                            blurredArtwork = blurred;
                            previewArtwork.setImageBitmap(blurred);
                        }
                    });
                }
            });
        }
    }

    Backdrop(Context c) {
        super(c);
        fullNextTimingPrefs = c.getSharedPreferences("full_next_timing", Context.MODE_PRIVATE);
        long savedStartup = fullNextTimingPrefs.getLong("startup_ms", FullNextTiming.DEFAULT_STARTUP_MS);
        fullNextStartupMs = FullNextTiming.clampStartup(savedStartup);
        if (savedStartup != fullNextStartupMs)
            fullNextTimingPrefs.edit().putLong("startup_ms", fullNextStartupMs).apply();
        setBackgroundColor(Color.BLACK);
        video = new SurfaceView(c);
        video.setVisibility(View.INVISIBLE);
        updateVideoRenderSize();
        addView(video, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        stillBase = new View(c);
        stillBase.setBackgroundColor(Color.BLACK);
        addView(stillBase, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        // The background (and the preview player inside it) must never take the remote's focus.
        setFocusable(false);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        for (int i = 0; i < 2; i++) {
            ImageView v = new ImageView(c);
            // No forceHasOverlappingRendering(false) here: with it, ImageView pushes view-alpha fades into the
            // drawable's own alpha, and an interrupted fade (leaving Home mid-crossfade) left the artwork at
            // drawable alpha 0 while the view reported alpha 1 (invisible still after returning Home).
            v.setScaleType(ImageView.ScaleType.CENTER_CROP);
            v.setAlpha(0f);
            layers[i] = v;
            addView(v, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        previewArtwork = new ImageView(c);
        previewArtwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
        previewArtwork.setColorFilter(PREVIEW_VEIL, PorterDuff.Mode.SRC_OVER);
        previewArtwork.setBackgroundColor(Color.BLACK);
        previewArtwork.setVisibility(View.INVISIBLE);
        addView(previewArtwork, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        previewCover = new ImageView(c);
        previewCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        previewCover.forceHasOverlappingRendering(false);
        previewCover.setVisibility(View.GONE);
        addView(previewCover, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        nativeCaption = new TextView(c);
        nativeCaption.setTextColor(Color.WHITE);
        nativeCaption.setBackgroundColor(0xc0000000);
        nativeCaption.setGravity(Gravity.CENTER);
        nativeCaption.setTextSize(19);
        float density = getResources().getDisplayMetrics().density;
        int padding = Math.round(8 * density);
        nativeCaption.setPadding(padding, padding / 2, padding, padding / 2);
        nativeCaption.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * .8f));
        nativeCaption.setVisibility(View.GONE);
        LayoutParams captionLayout = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        captionLayout.bottomMargin = Math.round(36 * density);
        addView(nativeCaption, captionLayout);
        video.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                surface = holder.getSurface();
                Runnable start = pendingVideo;
                pendingVideo = null;
                if (start != null) start.run();
            }
            @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int ht) {}
            @Override public void surfaceDestroyed(SurfaceHolder holder) {
                surface = null;
                if (player != null || pendingVideo != null) {
                    stopPreview("native surface destroyed");
                }
            }
        });
    }

    /** Shows new artwork with a cross-fade; null clears to the plain dark backdrop. */
    Bitmap still() { return artwork; }

    /** Debug: the front still and every ancestor's draw-relevant state, so a "visible but not drawn" still can be explained. */
    String viewChain() {
        StringBuilder out = new StringBuilder("viewchain");
        View v = layers[front];
        while (v != null) {
            android.graphics.drawable.Drawable d = v instanceof ImageView ? ((ImageView) v).getDrawable() : null;
            out.append(" | ").append(v.getClass().getSimpleName()).append('@').append(Integer.toHexString(System.identityHashCode(v)))
                    .append(" vis=").append(v.getVisibility()).append(" a=").append(v.getAlpha())
                    .append(" s=").append(v.getScaleX()).append('/').append(v.getScaleY())
                    .append(" t=").append(v.getTranslationX()).append('/').append(v.getTranslationY())
                    .append(" z=").append(v.getZ()).append(" layer=").append(v.getLayerType())
                    .append(" wnd=").append(v.willNotDraw()).append(" size=").append(v.getWidth()).append('x').append(v.getHeight())
                    .append(" attached=").append(v.isAttachedToWindow()).append(" shown=").append(v.isShown());
            if (d != null) out.append(" drawable=").append(d.getClass().getSimpleName()).append(' ').append(d.getBounds().toShortString())
                    .append(" dAlpha=").append(d.getAlpha());
            if (v.getClipBounds() != null) out.append(" clip=").append(v.getClipBounds().toShortString());
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        out.append(" | video vis=").append(video.getVisibility()).append(" surfaceValid=").append(video.getHolder().getSurface().isValid());
        return out.toString();
    }

    String stillStats() {
        StringBuilder stats = new StringBuilder(" backdrop@")
                .append(Integer.toHexString(System.identityHashCode(this)))
                .append(" videoShowing=").append(videoShowing).append(" webView=").append(web != null)
                .append(" children=[");
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            stats.append(i == 0 ? "" : ", ").append(layerName(child))
                    .append('@').append(Integer.toHexString(System.identityHashCode(child)))
                    .append(" visibility=").append(child.getVisibility()).append(" alpha=").append(child.getAlpha());
            if (child instanceof ImageView) {
                ImageView layer = (ImageView) child;
                Drawable drawable = layer.getDrawable();
                Bitmap bitmap = bitmap(layer);
                stats.append(" drawable=").append(drawable == null ? "none"
                                : drawable.getIntrinsicWidth() + "x" + drawable.getIntrinsicHeight())
                        .append(" isRecycled=").append(bitmap == null ? "n/a" : bitmap.isRecycled())
                        .append(" bytes=").append(bitmap == null || bitmap.isRecycled() ? 0 : bitmap.getAllocationByteCount());
            }
        }
        return stats.append(']').toString();
    }

    String layerName(View view) {
        if (view == layers[front]) return "front still";
        if (view == layers[1 - front]) return "back still";
        if (view == stillBase) return "still base";
        if (view == previewArtwork) return "preview fill";
        if (view == previewCover) return "warm-up cover";
        if (view == video) return "native video";
        if (view == web) return "web video";
        return null;
    }

    private String artworkSource;
    private int placeholderColor = Color.BLACK;

    boolean hasArtwork(String source) {
        return source != null && source.equals(artworkSource) && artwork != null && !artwork.isRecycled();
    }

    void restoreImage(Bitmap bitmap, String source) {
        if (bitmap == null) return;
        artwork = bitmap;
        artworkSource = source;
        restoreStills("restored image", true);
        sampleArtwork();
    }

    void trimArtwork() {
        stopArtworkMotion();
        ImageView previous = layers[1 - front];
        com.homeswitch.motion.Motion.cancelFade(previous);
        previous.setImageDrawable(null);
        previous.setAlpha(0);
        clearPreviewFill();
    }

    void clearTileArtwork() {
        if (artworkMotion != null) artworkMotion.cancel();
        artwork = null;
        artworkSource = null;
        clearPreviewFill();
        restoreStills("tile focus changed", true);
        sampleArtwork();
    }

    void placeholder(int color) {
        if (placeholderColor == color) return;
        placeholderColor = color;
        stillBase.setBackgroundColor(color);
    }

    void showImage(Bitmap b, String source) {
        if (previewing()) return;
        restoreStills("new still");
        token++;
        artworkSource = source;
        if (b == artwork) return;
        FrameDebug.mark(FrameDebug.BACKDROP);
        if (b == null || bitmap(layers[1 - front]) != b) {
            if (layers[1 - front].getAlpha() > layers[front].getAlpha()) front = 1 - front;
        }
        final ImageView next = layers[1 - front], prev = layers[front];
        if (artworkMotion != null) artworkMotion.cancel();
        front = 1 - front;
        com.homeswitch.motion.Motion.cancelFade(next);
        com.homeswitch.motion.Motion.cancelFade(prev);
        if (b == null || bitmap(next) != b) {
            next.setAlpha(0f);
            next.setImageBitmap(b);
        }
        next.setScaleX(1f); next.setScaleY(1f);
        next.setTranslationX(0); next.setTranslationY(0);
        next.bringToFront();
        previewArtwork.bringToFront();
        if (raisedPreview != null) raisedPreview.bringToFront();
        Runnable clear = new Runnable() {
            @Override public void run() { if (layers[front] != prev) prev.setImageDrawable(null); }
        };
        if (MorphText.reduced(getContext())) {
            com.homeswitch.motion.Motion.fadeDirect(next, b == null ? 0 : 1, Motion.REDUCED, null);
            com.homeswitch.motion.Motion.fadeDirect(prev, 0, Motion.REDUCED, clear);
        } else {
            com.homeswitch.motion.Motion.propertyAnimator(next).alpha(b == null ? 0f : 1f).setStartDelay(0).setDuration(Motion.FADE)
                    .setInterpolator(Motion.EASE).start();
            com.homeswitch.motion.Motion.propertyAnimator(prev).alpha(0f).setStartDelay(0).setDuration(Motion.FADE)
                    .setInterpolator(Motion.EASE).withEndAction(clear).start();
        }
        artwork = b;
        clearPreviewFill();
        sampleArtwork();
        if (b != null && !MorphText.reduced(getContext())) drift(next);
    }

    private static Bitmap bitmap(ImageView layer) {
        Drawable drawable = layer.getDrawable();
        return drawable instanceof android.graphics.drawable.BitmapDrawable
                ? ((android.graphics.drawable.BitmapDrawable) drawable).getBitmap() : null;
    }

    static Bitmap blurArtwork(Bitmap still) {
        float aspect = still.getHeight() / (float) still.getWidth();
        int width = Math.min(48, still.getWidth());
        Bitmap small = Bitmap.createScaledBitmap(still, width, Math.max(1, Math.round(width * aspect)), true);
        Bitmap medium = Bitmap.createScaledBitmap(small, 160, Math.max(1, Math.round(160 * aspect)), true);
        Bitmap blur = Bitmap.createScaledBitmap(medium, 480, Math.max(1, Math.round(480 * aspect)), true);
        if (small != still) small.recycle();
        medium.recycle();
        return blur;
    }

    private android.animation.ValueAnimator artworkMotion;

    void stopArtworkMotion() {
        if (artworkMotion != null) artworkMotion.cancel();
        restoreStills("artwork motion stopped", true);
    }

    /** Slow push-in and pan, like a film title card. */
    private void drift(final ImageView v) {
        if (!v.isAttachedToWindow() || !v.isShown() || getWindowVisibility() != VISIBLE) return;
        final int pan = (System.nanoTime() & 1) == 0 ? -3 : 3;
        final float distance = Math.max(v.getWidth(), v.getHeight()) * .004f + 3;
        artworkMotion = LauncherAnimations.ofFloat(0f, 1f);
        artworkMotion.setDuration(1_400);
        artworkMotion.setInterpolator(new LinearInterpolator());
        artworkMotion.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            private float drawn;
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                if (!v.isShown() || getWindowVisibility() != VISIBLE) {
                    a.cancel();
                    return;
                }
                float fraction = (float) a.getAnimatedValue();
                // Neither crop edge has moved half a pixel yet.
                if (fraction < 1f && (fraction - drawn) * distance < .5f) return;
                drawn = fraction;
                float scale = 1f + .008f * fraction;
                v.setScaleX(scale);
                v.setScaleY(scale);
                v.setTranslationX(pan * fraction);
                v.setTranslationY(-2 * fraction);
            }
        });
        artworkMotion.start();
    }

    // ---- previews ------------------------------------------------------------------------

    // ---- playback position (for the red ring around the profile picture) -------------

    private static final long END_LEAD_MS = PillTimeline.END_LEAD_MS;
    private boolean trailerPlayback, trailerHandoff, trailerIncomingSound, trailerSoundFading;

    void trailerHandoff(boolean handoff, boolean sound) {
        trailerHandoff = handoff;
        trailerIncomingSound = handoff && sound;
    }

    void holdTrailerFrame() {
        h.removeCallbacks(watchProgress);
        clearStall();
        if (webActive && web != null) {
            web.evaluateJavascript("window.bedroomTrailerQuiet=true;if(window.bedroomHoldTrailer)bedroomHoldTrailer();", null);
        } else if (player != null) {
            try {
                if (player.isPlaying()) player.pause();
            } catch (IllegalStateException ignored) {}
        }
    }

    void updateTrailerSound(long remaining) {
        if (!trailerPlayback || player == null || !unmuted || !startedPlayback || playbackPaused || remaining < 0) return;
        if (!trailerSoundFading && remaining <= 650) {
            trailerSoundFading = true;
            rampNativeSound(0f, (int) Math.max(1, remaining));
        } else if (trailerSoundFading && remaining > 1_250) {
            trailerSoundFading = false;
            rampNativeSound(1f, FULL_FADE_IN);
        }
    }

    private long playStartMs, playCapMs;          // where the clip starts in the video, and its time limit
    private double ytCur = -1, ytDur = -1;
    private long ytSampleAt;
    private int playbackEvidenceToken = -1, youtubeLiveEvidence = -1;
    private double youtubeBufferedAhead;

    boolean reportsLive(ShelfItem item) {
        if (webActive && item != null && youtubeId != null && youtubeId.equals(item.youtubeId)) {
            if (playbackEvidenceToken == token && youtubeLiveEvidence >= 0) return youtubeLiveEvidence == 1;
            if (LiveSources.cachedYouTubeLive(item)) return true;
        }
        return LiveSources.reportsLive(item);
    }

    double bufferedAhead() {
        if (!startedPlayback) return 0;
        if (player != null) return Math.max(0, (fullDuration() * (nativeBuffered / 100.0) - fullPosition()) / 1000);
        return playbackEvidenceToken == token ? youtubeBufferedAhead : 0;
    }

    void seekLive(long deltaMs, android.webkit.ValueCallback<String> result) {
        if (!webActive || !startedPlayback) {
            result.onReceiveValue("false");
            return;
        }
        final int generation = token;
        web.evaluateJavascript("!!(window.bedroomSeekLive&&bedroomSeekLive(" + deltaMs / 1000.0 + "))",
                new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String value) {
                        if (generation == token && webActive) result.onReceiveValue(value);
                    }
                });
    }

    boolean hasPlaybackSampleSince(long since) {
        return !webActive || ytSampleAt >= since;
    }
    private boolean startedPlayback, playing, buffering, stallShowing;
    private long stallStartedAt, lastStallMs;

    private void logFullQuality(double ahead, String cap, String current) {
        long stall = buffering ? android.os.SystemClock.uptimeMillis() - stallStartedAt : lastStallMs;
        android.util.Log.i("HomeLauncher", String.format(java.util.Locale.US,
                "full quality: buffered=%.1f cap=%s current=%s stall=%d", ahead, cap, current, stall));
    }

    /** Position, preview length and media length, all measured from the preview's start. */
    long[] playback() {
        if (!playing) return null;
        long pos, dur;
        if (player != null) {
            try {
                if (!player.isPlaying()) return null;
                pos = player.getCurrentPosition() - playStartMs;
                dur = player.getDuration() - playStartMs;
            } catch (IllegalStateException e) { return null; }
        } else if (ytCur >= 0 && ytDur > 0) {
            pos = (long) (ytCur * 1000) - playStartMs;
            dur = (long) (ytDur * 1000) - playStartMs;
        } else {
            return null;
        }
        if (dur <= 0) return null;
        long cutoff = Math.max(1, dur - (trailerPlayback ? 0 : END_LEAD_MS));
        long length = unmuted && !highlight ? cutoff : Math.min(cutoff, playCapMs);
        return new long[]{Math.max(0, pos), length, dur};
    }

    boolean finishAtCutoff(long position, long duration) {
        if (trailerPlayback) updateTrailerSound((unmuted ? duration : Math.min(duration, playCapMs)) - position);
        if (!trailerPlayback && !webActive && position >= Math.max(1, duration - END_LEAD_MS)) {
            finished("native preview early end");
            return true;
        }
        if (fullYouTube || (unmuted && !highlight) || position < playCapMs) return false;
        finished("preview duration cap reached");
        return true;
    }

    private int fadeDuration() { return MorphText.reduced(getContext()) ? Motion.REDUCED : Motion.FADE; }

    private View previewView() { return player != null ? video : web; }

    private void showStillLayers(boolean show) {
        int visibility = show ? View.VISIBLE : View.INVISIBLE;
        stillBase.setVisibility(visibility);
        for (ImageView layer : layers) layer.setVisibility(visibility);
    }

    private void updateCoverage() {
        boolean covers = player != null ? videoHeight > 0 && videoWidth >= videoHeight
                : webActive && youtubeAspect >= 1;
        boolean hidden = fullscreen && videoShowing
                || stillVisibility.hideLayers(videoShowing && playing && !buffering && !windowPaused, covers);
        if (hidden && artworkMotion != null && artworkMotion.isStarted()) artworkMotion.cancel();
        showStillLayers(!hidden);
    }

    void restoreStills(String reason) {
        restoreStills(reason, false);
    }

    private void restoreStills(String reason, boolean force) {
        ImageView current = layers[front];
        boolean rebind = bitmap(current) != artwork || (artwork == null && current.getDrawable() != null);
        boolean restore = stillVisibility.restore() || force || rebind || current.getVisibility() != View.VISIBLE;
        if (rebind) current.setImageBitmap(artwork);
        if (current.getImageAlpha() != 255) current.setImageAlpha(255);
        Drawable image = current.getDrawable();
        if (image != null && image.getAlpha() != 255) image.setAlpha(255);
        if (!restore) return;
        showStillLayers(true);
        stillBase.setAlpha(1f);
        previewArtwork.setAlpha(1f - framing);
        for (ImageView layer : layers) {
            com.homeswitch.motion.Motion.cancelFade(layer);
            layer.setAlpha(layer == current && artwork != null ? 1f : 0f);
            if (layer != current) layer.setImageDrawable(null);
        }
        logPreview("stills restored (" + reason + ")");
    }

    void restoreHomeStills() {
        lowerPreview();
        restoreStills("Home start", true);
        guardStillVisibility();
    }

    String returnStillStats() {
        ImageView current = layers[front];
        Drawable drawable = current.getDrawable();
        return "stills=" + current.getVisibility() + "/" + current.getAlpha() + "/"
                + (drawable == null ? "none" : drawable.getIntrinsicWidth() + "x" + drawable.getIntrinsicHeight())
                + " source=" + (bitmap(current) == null ? "placeholder"
                        : artworkSource == null ? "placeholder/ambient" : "artwork:" + artworkSource.split("[?#]", 2)[0])
                + " avg=" + String.format(java.util.Locale.ROOT, "#%06x",
                        averageStillColor(bitmap(current)) & 0xffffff)
                + " cover=" + previewCover.getVisibility()
                + " front@" + Integer.toHexString(System.identityHashCode(current))
                + " cover@" + Integer.toHexString(System.identityHashCode(previewCover));
    }

    private int averageStillColor(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled() || bitmap.getConfig() == Bitmap.Config.HARDWARE)
            return placeholderColor;
        int red = 0, green = 0, blue = 0;
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int pixel = bitmap.getPixel((2 * x + 1) * bitmap.getWidth() / 32,
                        (2 * y + 1) * bitmap.getHeight() / 32);
                red += Color.red(pixel);
                green += Color.green(pixel);
                blue += Color.blue(pixel);
            }
        }
        return Color.rgb(red / 256, green / 256, blue / 256);
    }

    void guardStillVisibility() {
        if (videoShowing) return;
        ImageView current = layers[front];
        View obstruction = stillObstruction(current);
        boolean stillBroken = stillVisibility.needsGuard(false, artwork != null,
                current.getParent() == this && bitmap(current) == artwork
                        && stillBase.getAlpha() == 1f && stillBase.getZ() <= current.getZ()
                        && indexOfChild(stillBase) < indexOfChild(current)
                        && current.getVisibility() == View.VISIBLE && current.getAlpha() == 1f
                        && layers[1 - front].getVisibility() == View.VISIBLE
                        && stillBase.getVisibility() == View.VISIBLE);
        if (!stillBroken && obstruction == null && previewCover.getVisibility() == View.GONE
                && previewArtwork.getVisibility() != View.VISIBLE) return;
        android.util.Log.w("HomeLauncher", "visibility-guard: restoring backdrop "
                + (obstruction == null ? "" : "obscured by " + layerName(obstruction) + "@"
                        + Integer.toHexString(System.identityHashCode(obstruction)) + " ") + stillStats());
        lowerPreview();
        restoreStills("visibility guard", true);
        while ((obstruction = stillObstruction(current)) != null) obstruction.setVisibility(View.GONE);
    }

    private View stillObstruction(View current) {
        int frontIndex = indexOfChild(current);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child == stillBase || child == layers[1 - front] || child.getVisibility() != View.VISIBLE || child.getAlpha() < 1f
                    || (child.getZ() < current.getZ() || (child.getZ() == current.getZ() && i <= frontIndex))) continue;
            // Preview WebViews can cover the backdrop even with a smaller layout.
            int right = child == web ? child.getLeft() + Math.round(child.getWidth() * child.getScaleX()) : child.getRight();
            int bottom = child == web ? child.getTop() + Math.round(child.getHeight() * child.getScaleY()) : child.getBottom();
            if (getWidth() == 0 || child.getLeft() > 0 || child.getTop() > 0
                    || right < getWidth() || bottom < getHeight()) continue;
            Drawable background = child.getBackground();
            Drawable image = child instanceof ImageView ? ((ImageView) child).getDrawable() : null;
            if (child == video || child == web || child.isOpaque()
                    || (background != null && background.getOpacity() == android.graphics.PixelFormat.OPAQUE)
                    || (image != null && image.getOpacity() == android.graphics.PixelFormat.OPAQUE)) return child;
        }
        return null;
    }

    private boolean windowPaused;

    /** Cover the player for a transient overlay while retaining its playback and position. */
    void pausePlayback() {
        finishIdleFade();
        discardNextPlayers();
        if (fadingFullNext && unmuted) {
            if (player != null) rampNativeSound(1f, FULL_FADE_IN);
            else if (webActive) setYouTubeSound(true, FULL_FADE_IN);
        }
        fullAudioGapStartedAt = 0;
        windowPaused = true;
        lowerPreview();
        videoShowing(false);
    }

    void resumePlayback(boolean reveal) {
        windowPaused = false;
        if (reveal && playing && !videoShowing) revealPreview("window resumed");
    }

    private void lowerPreview() {
        clearCover();
        restoreStills("preview lowered");
        raisedPreview = null;
        stillBase.bringToFront();
        layers[1 - front].bringToFront();
        layers[front].bringToFront();
        previewArtwork.setVisibility(View.GONE);
        clearPreviewFill();
    }

    private void clearCover() {
        fadingFullNext = false;
        if (coverFade != null) {
            coverFade.removeAllListeners();
            coverFade.cancel();
            coverFade = null;
        }
        previewCover.setVisibility(View.GONE);
        previewCover.setImageDrawable(null);
        previewCover.setAlpha(1f);
    }

    private void revealPreview(String reason) {
        View view = previewView();
        if (windowPaused || view == null) return;
        logVisibility(true, reason);
        if (raisedPreview == view) {
            videoShowing(true);
            markLoadReveal();
            updateCoverage();
            return;
        }
        clearCover();
        if (trailerHandoff) {
            raisedPreview = view;
            previewArtwork.bringToFront();
            view.bringToFront();
            videoShowing(true);
            markLoadReveal();
            stillVisibility.revealed();
            updateCoverage();
            return;
        }
        FrameDebug.mark(FrameDebug.REVEAL);
        raisedPreview = view;
        previewArtwork.bringToFront();
        view.bringToFront();
        previewCover.bringToFront();
        previewCover.setImageBitmap(artwork);
        previewCover.setVisibility(View.VISIBLE);
        videoShowing(true);
        markLoadReveal();
        coverFade = LauncherAnimations.ofFloat(1f, 0f);
        coverFade.setDuration(fadeDuration());
        coverFade.setInterpolator(Motion.EASE);
        coverFade.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator animator) {
                previewCover.setAlpha((Float) animator.getAnimatedValue());
            }
        });
        coverFade.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                coverFade = null;
                clearCover();
                if (videoShowing && playing && !buffering) stillVisibility.revealed();
                updateCoverage();
            }
        });
        coverFade.start();
    }

    private PillSlotState.Preview previewState = PillSlotState.Preview.INACTIVE;

    private void previewState(PillSlotState.Preview state) {
        if (previewState == state) return;
        logPreview("state " + previewState + " -> " + state);
        previewState = state;
        if (videoListener != null) videoListener.onPreviewState(state);
    }

    private final Runnable showStall = new Runnable() {
        @Override public void run() {
            stallShowing = true;
            previewState(PillSlotState.Preview.PAUSED);
            if (videoListener != null) videoListener.onBuffering(true);
        }
    };

    private final Runnable stallDeadline = new Runnable() {
        @Override public void run() {
            if (buffering && !playbackPaused) failPreview("playback stalled for 8 seconds");
        }
    };

    private void clearStall() {
        h.removeCallbacks(stallDeadline);
        h.removeCallbacks(showStall);
        if (buffering) {
            lastStallMs = android.os.SystemClock.uptimeMillis() - stallStartedAt;
            logPreview("buffering cleared");
        }
        buffering = false;
        if (stallShowing && videoListener != null) videoListener.onBuffering(false);
        stallShowing = false;
    }

    private void buffering() {
        if (buffering) return;
        playing = false;
        buffering = true;
        stallStartedAt = android.os.SystemClock.uptimeMillis();
        h.postDelayed(stallDeadline, 8_000);
        logPreview("buffering started");
        if (raisedPreview != null && fullscreen) {
            h.postDelayed(showStall, Motion.BUFFER_GRACE);
            return;
        }
        if (raisedPreview != null) {
            lowerPreview();
            videoShowing(false);
        } else restoreStills("buffering");
        if (startedPlayback) {
            h.postDelayed(showStall, Motion.BUFFER_GRACE);
        }
    }

    private long lastPosition, positionChangedAt;
    private final Runnable watchProgress = new Runnable() {
        @Override public void run() {
            if (!startedPlayback || !previewing()) return;
            long now = android.os.SystemClock.uptimeMillis();
            long position;
            try {
                position = player == null ? Math.round(ytCur * 1000) : player.getCurrentPosition();
            } catch (IllegalStateException error) {
                failPreview("native position unavailable");
                return;
            }
            if (playbackPaused || position != lastPosition) {
                lastPosition = position;
                positionChangedAt = now;
            } else if (now - positionChangedAt >= 8_000) {
                failPreview("playback position stopped advancing");
                return;
            }
            h.postDelayed(this, 1_000);
        }
    };

    private void playing() {
        if (playing) return;
        clearStall();
        playing = true;
        if (fullscreen && player != null && (fullEntryAudio || fullNextPlayback))
            checkAudible(fullNextPlayback ? "handover" : "enter", 0);
        previewState(PillSlotState.Preview.PLAYING);
        maybeStartNativeEntrySound();
        boolean first = !startedPlayback;
        if (first) {
            startedPlayback = confirmedPlayback = true;
            markLoadPlaying();
            h.removeCallbacks(confirmDeadline);
            lastPosition = Long.MIN_VALUE;
            positionChangedAt = android.os.SystemClock.uptimeMillis();
            h.postDelayed(watchProgress, 1_000);
            if (player != null && unmuted && !nativeEntryStarted)
                rampNativeSound(1f, fullscreen || trailerHandoff ? FULL_FADE_IN : 600);
            if (player != null && fullscreen && fullNextPlayback) {
                final int generation = token;
                h.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (generation == token && fullscreen && player != null)
                            logFullNextSound(nativeVolume == 0f, nativeVolume);
                    }
                }, 1_000);
            }
            if (fullAudioGapStartedAt != 0) {
                long gap = android.os.SystemClock.uptimeMillis() - fullAudioGapStartedAt;
                fullNextStartupMs = FullNextTiming.updateStartup(fullNextStartupMs, gap);
                fullNextTimingPrefs.edit().putLong("startup_ms", fullNextStartupMs).apply();
                android.util.Log.i("HomeLauncher", "full next audio: fadeOut=" + fullAudioFadeOut
                        + "ms gap=" + gap + "ms fadeIn=" + (unmuted ? FULL_FADE_IN : 0)
                        + "ms early=" + fullAudioEarlyMs + "ms");
                logFullNext(nativePreloaded, gap);
                fullAudioGapStartedAt = 0;
            }
            if (videoListener != null) videoListener.onPreviewPlaying();
        }
        if (!videoShowing) revealPreview(first ? "initial playback ready" : "stall recovered");
    }

    private final PreviewEta previewEta = new PreviewEta();
    private boolean confirmedPlayback;
    private double bestWarmupMs, bestBufferAhead;
    private int bestNativeBuffer;
    // YouTube sometimes takes 10–12 s to start a stream on this box (seen 2026-11-20 with a fast network); an 8 s
    // limit killed videos just before they played, so nothing ever did.
    private static final long START_DEADLINE_MS = 16_000;
    private final Runnable confirmDeadline = new Runnable() {
        @Override public void run() {
            if (!startedPlayback && previewing()) failPreview("preview did not start within " + START_DEADLINE_MS / 1000 + " seconds");
        }
    };

    private long loadStartedAt, loadPageMs, loadFirstByteMs, loadPlayingMs;
    private boolean loadReported;

    private long loadElapsed() { return android.os.SystemClock.uptimeMillis() - loadStartedAt; }

    private void markFirstByte() {
        if (loadFirstByteMs < 0) loadFirstByteMs = loadElapsed();
    }

    private void markLoadPlaying() {
        if (loadPlayingMs < 0) loadPlayingMs = loadElapsed();
    }

    private void markLoadReveal() { logLoadPhases(loadElapsed()); }

    private void logLoadPhases(long revealMs) {
        if (loadStartedAt == 0 || loadReported) return;
        loadReported = true;
        android.util.Log.i("HomeLauncher", "load phases: page=" + loadPageMs + " firstByte=" + loadFirstByteMs
                + " playing=" + loadPlayingMs + " reveal=" + revealMs);
    }

    private void beginLoading(long estimateMs) {
        loadStartedAt = android.os.SystemClock.uptimeMillis();
        loadPageMs = loadFirstByteMs = loadPlayingMs = -1;
        loadReported = false;
        lastStallMs = 0;
        confirmedPlayback = false;
        bestWarmupMs = Double.POSITIVE_INFINITY;
        bestBufferAhead = 0;
        bestNativeBuffer = 0;
        previewEta.reset(android.os.SystemClock.uptimeMillis(), estimateMs);
        previewState(PillSlotState.Preview.LOADING);
        restartLoadDeadline();
    }

    private void restartLoadDeadline() {
        h.removeCallbacks(confirmDeadline);
        h.postDelayed(confirmDeadline, START_DEADLINE_MS);
    }

    private void warmupSample(double warmupMs, double ahead) {
        if (startedPlayback) return;
        if (warmupMs < bestWarmupMs - 100 || ahead >= bestBufferAhead + .25) {
            bestWarmupMs = Math.min(bestWarmupMs, warmupMs);
            bestBufferAhead = Math.max(bestBufferAhead, ahead);
            restartLoadDeadline();
        }
        if (!confirmedPlayback) FrameDebug.mark(FrameDebug.WARM);
        confirmedPlayback = true;
        if (previewEta.sample(android.os.SystemClock.uptimeMillis(), warmupMs, ahead, Motion.BUFFER_AHEAD)
                && videoListener != null) videoListener.onPreviewImminent();
    }

    private interface PreviewAttempt { void start(boolean alternate); }

    private final PlaybackErrors playbackErrors = new PlaybackErrors();
    private PreviewAttempt previewAttempt;
    private boolean hasAlternate, queuedAttempt;

    private void startAttempt(PreviewAttempt attempt, boolean alternateAvailable, boolean fullNext) {
        playbackErrors.reset();
        previewAttempt = attempt;
        hasAlternate = alternateAvailable;
        queuedAttempt = fullNext;
        runAttempt(attempt, false);
    }

    private void runAttempt(PreviewAttempt attempt, boolean alternate) {
        try {
            attempt.start(alternate);
        } catch (RuntimeException error) {
            failPreview("player failed: " + error.getClass().getSimpleName());
        }
    }

    private void failPreview(String reason) {
        failPreview(reason, null);
    }

    private void failPreview(String reason, Integer code) {
        PreviewAttempt attempt = previewAttempt;
        if (attempt == null) return;
        if (nextWebFailure != null) {
            nextWebFailed();
            return;
        }
        PlaybackErrors.Step step = queuedAttempt ? PlaybackErrors.Step.EXHAUSTED : playbackErrors.failed(hasAlternate);
        if (step == PlaybackErrors.Step.EXHAUSTED) {
            if (fullAudioGapStartedAt != 0) logFullNext(false, -1);
            fullAudioGapStartedAt = 0;
        }
        if (videoListener != null) videoListener.onPreviewFailed(step == PlaybackErrors.Step.EXHAUSTED, code);
        stop(reason);
        destroyPreviewWebView();
        if (step == PlaybackErrors.Step.EXHAUSTED) {
            previewAttempt = null;
        } else {
            final int generation = token;
            h.post(new Runnable() {
                @Override public void run() {
                    if (token == generation && previewAttempt == attempt)
                        runAttempt(attempt, step == PlaybackErrors.Step.ALTERNATE);
                }
            });
        }
    }

    private int nativeBuffered;
    private boolean nativeFrame, nativeWaitExpired;
    private final Runnable nativeRevealDeadline = new Runnable() {
        @Override public void run() {
            nativeWaitExpired = true;
            if (player != null) maybeRevealNative(player);
        }
    };

    private void maybeRevealNative(MediaPlayer media) {
        if (!nativeFrame || startedPlayback || buffering) return;
        if (fullscreen || trailerHandoff) {
            h.removeCallbacks(nativeRevealDeadline);
            playing();
            return;
        }
        double ahead = (media.getDuration() * (nativeBuffered / 100.0) - media.getCurrentPosition()) / 1000;
        warmupSample(0, ahead);
        if (nativeWaitExpired || ahead >= Motion.BUFFER_AHEAD) {
            h.removeCallbacks(nativeRevealDeadline);
            playing();
        }
    }

    void playVideo(String url, long startMs, String fallbackUrl, long fallbackStartMs, long maxMs, long estimateMs,
                   boolean fullNext, boolean trailer) {
        privateMusic = false;
        trailerPlayback = trailer;
        startAttempt(new PreviewAttempt() {
            @Override public void start(boolean alternate) {
                playNative(alternate ? fallbackUrl : url, alternate ? fallbackStartMs : startMs,
                        maxMs, estimateMs, fullNext);
            }
        }, fallbackUrl != null && !fallbackUrl.equals(url), fullNext && fullscreen);
    }

    private void playNative(String url, final long startMs, long maxMs, long estimateMs, boolean fullNext) {
        FrameDebug.mark(FrameDebug.PREVIEW);
        playStartMs = startMs; playCapMs = maxMs;
        stop("replacement", false, fullNext && player != null);
        fullNextPlayback = fullscreen && fullNext;
        if (fullNextPlayback || trailerHandoff) fullEntryAudio = false;
        if (web != null) {
            releaseWebView(web);
            rendererEvent("second-destroy", 0);
        }
        beginLoading(estimateMs);
        rendererEvent("preview-native", 0);
        if (url == null) { failPreview("missing native URL"); return; }
        final int my = ++token;
        pendingVideo = new Runnable() {
            @Override public void run() { if (my == token) startVideo(url, startMs, my); }
        };
        video.setVisibility(View.VISIBLE);
        h.postDelayed(new Runnable() {
            @Override public void run() { if (token == my && pendingVideo != null) failPreview("native surface timeout"); }
        }, 2_000);
        if (surface != null && surface.isValid()) {
            Runnable start = pendingVideo;
            pendingVideo = null;
            if (start != null) start.run();
        }
    }

    private MediaPlayer nextNative;
    private String nextNativeUrl;
    private boolean nextNativeReady;
    private int nextNativeBuffered;

    private void prepareNextNative(final String url) {
        if (url == null || url.equals(nextNativeUrl)) return;
        discardNextNative();
        nextNative = new MediaPlayer();
        rendererEvent("second-native-create", 0);
        nextNativeUrl = url;
        try {
            nextNative.setDataSource(url);
            nextNative.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer m) {
                    if (m == nextNative) nextNativeReady = true;
                }
            });
            nextNative.setOnBufferingUpdateListener(new MediaPlayer.OnBufferingUpdateListener() {
                @Override public void onBufferingUpdate(MediaPlayer m, int percent) {
                    if (m == nextNative) nextNativeBuffered = percent;
                }
            });
            nextNative.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer m, int what, int extra) {
                    if (m == nextNative) discardNextNative();
                    return true;
                }
            });
            nextNative.prepareAsync();
        } catch (Exception e) {
            discardNextNative();
        }
    }

    private void discardNextNative() {
        if (nextNative != null) {
            nextNative.release();
            rendererEvent("second-native-destroy", 0);
        }
        nextNative = null;
        nextNativeUrl = null;
        nextNativeReady = false;
        nextNativeBuffered = 0;
    }

    private void startVideo(String url, final long startMs, final int my) {
        unmuted = fullscreen ? !fullscreenMuted : wantSound || trailerIncomingSound;
        boolean staged = (fullscreen || trailerHandoff) && url.equals(nextNativeUrl);
        boolean ready = staged && nextNativeReady;
        nativePreloaded = ready;
        final MediaPlayer mp = staged ? nextNative : new MediaPlayer();
        nativeBuffered = staged ? nextNativeBuffered : 0;
        if (staged) nextNative = null; // transfer ownership before clearing the countdown state
        discardNextNative();
        player = mp;
        nativePreviewUrl = url;
        Workers.preview(true);
        nativeFrame = nativeWaitExpired = false;
        try {
            mp.setSurface(surface);
            mp.setVolume(0f, 0f);
            if (!staged) mp.setDataSource(url);
            loadPageMs = loadElapsed(); // Native source setup takes the place of the embed page.
            mp.setOnTimedTextListener(new MediaPlayer.OnTimedTextListener() {
                @Override public void onTimedText(MediaPlayer m, android.media.TimedText cue) {
                    if (m == player && fullscreen && captionsRequested && subtitleTrack >= 0)
                        showNativeCaption(cue == null ? null : cue.getText());
                }
            });
            if (android.os.Build.VERSION.SDK_INT >= 28) listenForNativeSubtitles(mp);
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer m) {
                    if (my != token) return;
                    refreshSubtitleTrack(m);
                    if (startMs > 0) m.seekTo((int) startMs);
                    else { m.setOnSeekCompleteListener(null); m.start(); }
                }
            });
            mp.setOnSeekCompleteListener(new MediaPlayer.OnSeekCompleteListener() {
                @Override public void onSeekComplete(MediaPlayer m) {
                    if (my == token) {
                        m.setOnSeekCompleteListener(null);
                        m.start();
                    }
                }
            });
            mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                @Override public void onVideoSizeChanged(MediaPlayer m, int w, int ht) {
                    if (my != token) return;
                    videoWidth = w;
                    videoHeight = ht;
                    fit(w, ht);
                }
            });
            mp.setOnBufferingUpdateListener(new MediaPlayer.OnBufferingUpdateListener() {
                @Override public void onBufferingUpdate(MediaPlayer m, int percent) {
                    if (my != token) return;
                    nativeBuffered = percent;
                    if (percent > 0) markFirstByte();
                    if (!startedPlayback && percent > bestNativeBuffer) {
                        bestNativeBuffer = percent;
                        restartLoadDeadline();
                    }
                    if ((!startedPlayback || buffering) && videoListener != null)
                        videoListener.onLoadingProgress(percent / 100f);
                    maybeRevealNative(m);
                }
            });
            mp.setOnInfoListener(new MediaPlayer.OnInfoListener() {
                @Override public boolean onInfo(MediaPlayer m, int what, int extra) {
                    if (my != token) return false;
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        markFirstByte();
                        markLoadPlaying();
                        nativeFrame = true;
                        h.postDelayed(nativeRevealDeadline, Motion.BUFFER_WAIT);
                        maybeRevealNative(m);
                    }
                    else if (what == MediaPlayer.MEDIA_INFO_METADATA_UPDATE) refreshSubtitleTrack(m);
                    else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) buffering();
                    else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                        if (startedPlayback) playing();
                        else {
                            clearStall();
                            maybeRevealNative(m);
                        }
                    } else return false;
                    return true;
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer m, int what, int extra) { if (my == token) failPreview("native error " + what + "/" + extra); return true; }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer m) { if (my != token) return;
                    if (fullscreen) fullscreenEnded();
                    else finished("native preview completed"); }
            });
            if (ready) {
                refreshSubtitleTrack(mp);
                videoWidth = mp.getVideoWidth();
                videoHeight = mp.getVideoHeight();
                fit(videoWidth, videoHeight);
                if (startMs > 0) mp.seekTo((int) startMs);
                else {
                    mp.setOnSeekCompleteListener(null);
                    mp.start();
                }
            } else if (!staged) mp.prepareAsync();
        } catch (Exception e) {
            failPreview("native preparation failed");
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        fit(videoWidth, videoHeight);
        if (webActive) fitYouTubeView();
    }

    void setFullscreen(boolean fullscreen) {
        if (this.fullscreen == fullscreen) return;
        this.fullscreen = fullscreen;
        if (fullscreen) {
            View view = previewView();
            float contained = view == null ? 1f : containScale(view);
            enterCrop = (1f + framing * (contained - 1f)) / contained;
            fullTransitionAt = android.os.SystemClock.uptimeMillis();
            enterBlank = !videoShowing;
            enterRelayout = false;
            FrameDebug.mark(FrameDebug.FULL_ENTER);
            rendererEvent("full-enter", 0);
        } else {
            logFullEnter();
            FrameDebug.mark(FrameDebug.FULL_EXIT);
        }
        updatePreviewFill();
        updateCoverage();
        float target = fullscreen ? 1f : 0f;
        if (MorphText.reduced(getContext())) frameMotion.snap(target);
        else frameMotion.to(target, FULL_MOTION_MS);
        if (!fullscreen) {
            discardNextPlayers();
            if (startedPlayback) {
                playStartMs = fullPosition();
                playCapMs = webActive && highlight ? YouTubeHighlights.LENGTH_MS : 4 * 60_000L;
            }
            fullAudioGapStartedAt = 0;
            fullscreenMuted = fullEntryAudio = false;
            ++soundEntry;
        }
        applyCaptions();
        h.removeCallbacks(sampleVideo);
        if (!fullscreen && player != null && videoShowing && sampleListener != null) sampleVideo.run();
        if (webActive) {
            fullYouTube = fullscreen;
            needsHighlightDuration = false;
            final int generation = token;
            web.evaluateJavascript("window.bedroomUserMuted=" + fullscreenMuted + ";"
                    + "window.bedroomFullscreen ? bedroomFullscreen(" + fullscreen + ") : false",
                    fullscreen ? new android.webkit.ValueCallback<String>() {
                        @Override public void onReceiveValue(String result) {
                            if (generation == token && Backdrop.this.fullscreen && !"true".equals(result))
                                logFullQuality(0, "auto", "unknown");
                        }
                    } : null);
        } else if (fullscreen) {
            double ahead = 0;
            if (player != null) ahead = Math.max(0, (fullDuration() * (nativeBuffered / 100.0) - fullPosition()) / 1000);
            String quality = player != null ? "native" : "unknown";
            logFullQuality(ahead, quality, quality);
        }
        logPreview("fullscreen=" + fullscreen + " retained player; generation=" + token
                + " embedLoads=" + embedLoads + " positionMs=" + fullPosition());
    }

    private void logFullEnter() {
        if (fullTransitionAt == 0) return;
        logPreview("full enter: crop=" + enterCrop + "→1.0 relayout=" + enterRelayout + " at="
                + (android.os.SystemClock.uptimeMillis() - fullTransitionAt) + "ms blank=" + enterBlank);
        fullTransitionAt = 0;
    }

    // The video is laid out at its preview dimensions, with the crop at the viewport's
    // edge. Scaling the layer down reveals the rest of the frame without resizing the player.
    private float containScale(View view) {
        LayoutParams lp = (LayoutParams) view.getLayoutParams();
        if (lp.width <= 0 || lp.height <= 0 || getWidth() <= 0 || getHeight() <= 0) return 1f;
        float renderScale = view == video ? 1f : previewRenderScale;
        return Math.min(1f, Math.min(getWidth() * renderScale / lp.width,
                getHeight() * renderScale / lp.height));
    }

    private void applyFraming(View view) {
        float base = view == video ? 1f : 1f / previewRenderScale;
        float scale = base * (1f + framing * (containScale(view) - 1f));
        view.setScaleX(scale);
        view.setScaleY(scale);
    }

    void setPreviewRenderScale(float scale) {
        if (!(scale > 0f && scale <= 1f) || previewRenderScale == scale) return;
        previewRenderScale = scale;
        updatePreviewRenderSize();
    }

    private void updatePreviewRenderSize() {
        updateVideoRenderSize();
        if (webActive) fitYouTubeView();
    }

    private void updateVideoRenderSize() {
        SurfaceHolder holder = video.getHolder();
        if (previewRenderScale == 1f) holder.setSizeFromLayout();
        else holder.setFixedSize(Math.max(1, Math.round(FULL_RENDER_WIDTH * previewRenderScale)),
                Math.max(1, Math.round(FULL_RENDER_HEIGHT * previewRenderScale)));
    }

    /** Cover for square and wide previews, contain for vertical ones. */
    private void fit(int vw, int vh) {
        int w = getWidth(), ht = getHeight();
        if (vw <= 0 || vh <= 0 || w <= 0 || ht <= 0) return;
        float sx = w / (float) vw, sy = ht / (float) vh;
        float scale = vw >= vh ? Math.max(sx, sy) : Math.min(sx, sy);
        int width = Math.max(1, Math.round(vw * scale)), height = Math.max(1, Math.round(vh * scale));
        LayoutParams lp = (LayoutParams) video.getLayoutParams();
        if (lp.width != width || lp.height != height) {
            if (fullTransitionAt != 0 && player != null) enterRelayout = true;
            video.setLayoutParams(new LayoutParams(width, height, Gravity.CENTER));
        }
        applyFraming(video);
        updatePreviewFill();
        updateCoverage();
    }

    private static final String YOUTUBE_REFERER = "https://bedroom-tv.local/";
    private static final String YOUTUBE_OPTIONS = "&controls=0&disablekb=1&fs=0"
            + "&iv_load_policy=3&modestbranding=1&playsinline=1&rel=0&cc_load_policy=0&start=";
    private static final String YOUTUBE_CHROME = ".ytp-title,.ytp-title-channel,.ytp-bezel";
    private static final String YOUTUBE_LAYOUT = "html,body{background:#000!important}"
            + "*{pointer-events:none!important;cursor:none!important}"
            + "body *{visibility:hidden!important}body video{visibility:visible!important}"
            + "video{position:absolute!important;top:0!important;left:0!important;"
            + "width:100vw!important;height:100vh!important;object-fit:cover!important}";
    private static final String CAPTION_NODES = ".ytp-caption-window-container,.ytp-caption-window-container *,"
            + ".caption-window,.caption-window *";
    private static final String YOUTUBE_CAPTIONS =
            "function captionPlayer(){var p=nextPlayer();return p&&p.setOption?p:document.getElementById('movie_player');}"
            + "function captionTrack(){var p=captionPlayer();if(!p||!p.setOption)return;"
            + "try{var language=captionLanguage,list=p.getOption&&p.getOption('captions','tracklist');"
            + "if(Array.isArray(list)&&list.length&&!list.some(function(t){return t.languageCode===language;}))language='en';"
            + "p.setOption('captions','track',{languageCode:language});}catch(e){}}"
            + "function applyCaptions(){var p=captionPlayer();clearTimeout(captionTimer);"
            + "if(window.bedroomPreviewCss)window.bedroomPreviewCss(false);"
            + "if(window.bedroomCC){"
            + "try{if(p&&p.loadModule)p.loadModule('captions');}catch(e){}"
            + "captionTrack();captionTimer=setTimeout(captionTrack,400);"
            + "}else{try{if(p&&p.setOption)p.setOption('captions','track',{});}catch(e){}"
            + "try{if(p&&p.unloadModule)p.unloadModule('captions');}catch(e){}tracks();}}";
    private final AdShield adShield = new AdShield();
    private String youtubeId, embedUrl;
    private boolean fullYouTube, highlight, needsHighlightDuration, endingHighlight;
    private long highlightStartMs = -1;

    boolean fullYouTubeActive() { return webActive && fullYouTube; }
    private String nativePreviewUrl;
    private boolean nativeSeekPending;

    String nativePreviewUrl() { return nativePreviewUrl; }
    int playbackGeneration() { return token; }

    long fullSamplePosition() {
        if (nativeSeekPending || (webActive && (ytCur < 0 || ytState == 3))) return -1;
        return fullPosition();
    }

    long fullPosition() {
        try {
            return player != null && startedPlayback ? player.getCurrentPosition()
                    : Math.max(0, (long) (ytCur * 1000));
        } catch (IllegalStateException ignored) { return 0; }
    }

    long fullDuration() {
        try {
            return player != null && startedPlayback ? player.getDuration()
                    : Math.max(0, (long) (ytDur * 1000));
        } catch (IllegalStateException ignored) { return 0; }
    }

    private final TextView nativeCaption;
    private boolean captionsRequested, fullscreenMuted;
    private int subtitleTrack = -1, subtitleType, captionRevision;
    private String subtitleMime;
    private long captionEndMs;

    boolean fullscreenMuted() { return fullscreenMuted; }
    boolean captionsAvailable() { return webActive || subtitleTrack >= 0; }

    void toggleFullscreenMute() {
        if (!fullscreen) return;
        fullscreenMuted = !fullscreenMuted;
        android.util.Log.i("HomeLauncher", "full mute: " + fullscreenMuted + " path="
                + (webActive ? youtubeAudioReady ? "yt" : "staged" : "native"));
        // Only this button may mute in full screen: the page's sound guard checks this flag.
        if (webActive && web != null) web.evaluateJavascript("window.bedroomUserMuted=" + fullscreenMuted + ";", null);
        applySound(!fullscreenMuted, fullscreenMuted ? 0 : 250);
    }

    void setCaptions(boolean enabled) {
        if (captionsRequested == enabled) return;
        captionsRequested = enabled;
        applyCaptions();
    }

    private static String captionLanguage() {
        String language = java.util.Locale.getDefault().getLanguage();
        return language.isEmpty() ? "en" : language;
    }

    private void refreshSubtitleTrack(MediaPlayer media) {
        try {
            MediaPlayer.TrackInfo[] tracks = media.getTrackInfo();
            if (tracks == null) return;
            int candidate = -1;
            String language = captionLanguage();
            for (int i = 0; i < tracks.length; i++) {
                MediaPlayer.TrackInfo track = tracks[i];
                if (track == null) continue;
                int type = track.getTrackType();
                if (type != MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT
                        && type != MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_SUBTITLE) continue;
                if (candidate < 0) candidate = i;
                String code = track.getLanguage();
                if (language.equals(code) || matchesIso3(language, code)) {
                    candidate = i;
                    break;
                }
            }
            subtitleTrack = candidate;
            subtitleType = candidate < 0 ? 0 : tracks[candidate].getTrackType();
            android.media.MediaFormat format = candidate < 0 ? null : tracks[candidate].getFormat();
            subtitleMime = format == null ? null : format.getString(android.media.MediaFormat.KEY_MIME);
            applyNativeCaptions();
        } catch (IllegalStateException | IllegalArgumentException e) {
            android.util.Log.d("HomeLauncher", "Could not read subtitle tracks", e);
        }
    }

    private static boolean matchesIso3(String language, String code) {
        try { return new java.util.Locale(language).getISO3Language().equals(code); }
        catch (java.util.MissingResourceException ignored) { return false; }
    }

    private void applyCaptions() {
        if (webActive) {
            web.evaluateJavascript("if(window.bedroomCaptions)bedroomCaptions(" + (fullscreen && captionsRequested)
                    + "," + JSONObject.quote(captionLanguage()) + ");", null);
        }
        applyNativeCaptions();
    }

    private void applyNativeCaptions() {
        if (player == null || subtitleTrack < 0) return;
        boolean enabled = fullscreen && captionsRequested;
        try {
            int selected = player.getSelectedTrack(subtitleType);
            if (enabled && selected != subtitleTrack) player.selectTrack(subtitleTrack);
            if (!enabled && selected >= 0) player.deselectTrack(selected);
        } catch (IllegalStateException | IllegalArgumentException e) {
            android.util.Log.d("HomeLauncher", "Could not change subtitle track", e);
        }
        if (!enabled) clearNativeCaption();
    }

    @android.annotation.TargetApi(28)
    private void listenForNativeSubtitles(MediaPlayer media) {
        media.setOnSubtitleDataListener(new MediaPlayer.OnSubtitleDataListener() {
            @Override public void onSubtitleData(MediaPlayer m, android.media.SubtitleData cue) {
                if (m != player || !fullscreen || !captionsRequested || cue.getTrackIndex() != subtitleTrack
                        || subtitleMime == null || !(subtitleMime.startsWith("text/")
                        || "application/x-subrip".equals(subtitleMime))) return;
                final String text = new String(cue.getData(), java.nio.charset.StandardCharsets.UTF_8).trim();
                final long start = cue.getStartTimeUs() / 1000;
                final long end = start + cue.getDurationUs() / 1000;
                final int revision = captionRevision;
                h.post(new Runnable() {
                    @Override public void run() {
                        if (revision != captionRevision) return;
                        long now = fullPosition();
                        if (now >= end) return;
                        if (now < start) {
                            h.postDelayed(this, Math.max(100, start - now));
                            return;
                        }
                        showNativeCaption(text);
                        captionEndMs = end;
                        h.postDelayed(expireNativeCaption, end - now);
                    }
                });
            }
        });
    }

    private final Runnable expireNativeCaption = new Runnable() {
        @Override public void run() {
            long left = captionEndMs - fullPosition();
            if (left > 0) h.postDelayed(this, Math.max(100, left));
            else showNativeCaption(null);
        }
    };

    private void showNativeCaption(String text) {
        h.removeCallbacks(expireNativeCaption);
        boolean show = videoShowing && text != null && !text.isEmpty();
        nativeCaption.setText(show ? text : null);
        nativeCaption.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void clearNativeCaption() {
        ++captionRevision;
        showNativeCaption(null);
    }

    private boolean playbackPaused;

    boolean playbackPaused() { return playbackPaused; }

    void togglePlaybackPause() {
        if (!startedPlayback) return;
        boolean pause = !playbackPaused;
        if (pause) restoreOutgoing();
        if (webActive) {
            web.evaluateJavascript("window.bedroomPlayback&&bedroomPlayback(" + pause + ")", null);
        } else if (player != null) {
            try {
                if (pause) player.pause(); else player.start();
            } catch (IllegalStateException ignored) { return; }
        }
        playbackPaused = pause;
        if (!pause) maybeStartNativeEntrySound();
    }

    long seekPlayback(long position) {
        long duration = fullDuration();
        if (!startedPlayback || duration <= 0) return fullPosition();
        position = Math.max(0, Math.min(duration, position));
        if (webActive) {
            web.evaluateJavascript("window.bedroomSeek&&bedroomSeek(" + position / 1000.0 + ")", null);
            ytCur = position / 1000.0;
        } else if (player != null) {
            try {
                clearNativeCaption();
                nativeSeekPending = true;
                player.setOnSeekCompleteListener(new MediaPlayer.OnSeekCompleteListener() {
                    @Override public void onSeekComplete(MediaPlayer m) {
                        if (m == player) nativeSeekPending = false;
                    }
                });
                if (android.os.Build.VERSION.SDK_INT >= 26) player.seekTo(position, MediaPlayer.SEEK_CLOSEST);
                else player.seekTo((int) position);
            } catch (IllegalStateException ignored) {
                nativeSeekPending = false;
                return fullPosition();
            }
        }
        return position;
    }

    private void fullscreenEnded() {
        if (videoListener != null) {
            videoListener.onPreviewCompleting();
            videoListener.onFullscreenEnded();
        }
    }

    private void fadeToArtwork(Runnable covered) {
        fadeToArtwork(artwork, covered, false);
    }

    private static final int ENTRY_FADE_MS = 2500;
    // The next song eases in rather than snapping on; the picture dissolves between the two videos.
    private static final int FULL_FADE_OUT = FullNextTiming.FADE_OUT_MS, FULL_FADE_IN = 1500, NEXT_DISSOLVE_MS = 900;
    private final SharedPreferences fullNextTimingPrefs;
    private long fullNextStartupMs;
    private long fullAudioGapStartedAt, fullAudioFadeOut, fullAudioEarlyMs;

    long fullNextStartupMs() { return fullNextStartupMs; }
    private boolean fadingFullNext, nativePreloaded, fullNextPlayback, outgoingFading;

    /** Music: ease the ending song down over its last seconds while Up Next counts down. */
    void fadeOutgoingForNext(long ms) {
        if (!fullscreen || !unmuted || outgoingFading || fullscreenMuted || ms < 1_500) return;
        outgoingFading = true;
        int duration = (int) Math.min(12_000, ms);
        if (player != null) rampNativeSound(0f, duration);
        else if (webActive && web != null) setYouTubeSound(false, duration);
    }

    /** Up Next was cancelled: bring the song back up. */
    void restoreOutgoing() {
        if (!outgoingFading) return;
        outgoingFading = false;
        if (!unmuted || fullscreenMuted) return;
        if (player != null) rampNativeSound(1f, 800);
        else if (webActive && web != null) setYouTubeSound(true, 800);
    }
    private long nextMemoryMb;

    private WebView nextWeb;
    private String nextWebId, nextEmbedUrl;
    private boolean nextWebReady;
    private long nextWebLoadAt, nextWebPageMs, nextWebFirstByteMs, nextWebPlayingMs;
    private long nextWebRequestedAt, nextWebGapMs;
    private double nextPosition, nextDuration, nextAspect;
    private Runnable nextWebFailure, nextWebPromote;
    private String failedNextWebId;
    private android.animation.ValueAnimator nextWebFade;

    private static final long SECOND_WEB_MIN_AVAILABLE_MB = 450;

    boolean prepareNext(ShelfItem item, boolean card) {
        if (item.previewUrl != null && item.previewUrl.equals(nextNativeUrl)) return false;
        if (item.previewUrl == null && nextWeb != null && item.youtubeId != null
                && item.youtubeId.equals(nextWebId)) return true;
        discardNextPlayers();
        android.app.ActivityManager manager = (android.app.ActivityManager)
                getContext().getSystemService(Context.ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        if (manager != null) manager.getMemoryInfo(memory);
        nextMemoryMb = memory.availMem / (1024 * 1024);
        if ((!fullscreen && !card) || (card && nextMemoryMb < 350)) return false;
        if (item.previewUrl != null) {
            prepareNextNative(item.previewUrl);
            return false;
        }
        // Private music switches in the checked embed; there is no second page to audit.
        if (privateMusic && item.music()) return false;
        String id = item.youtubeId;
        if (memory.lowMemory || nextMemoryMb < SECOND_WEB_MIN_AVAILABLE_MB || id == null || !id.matches("[\\w-]{11}")) return false;
        try {
            adShield.refresh(getContext());
            nextWebLoadAt = android.os.SystemClock.uptimeMillis();
            nextWebPageMs = nextWebFirstByteMs = nextWebPlayingMs = -1;
            nextWebId = id;
            nextEmbedUrl = "https://www.youtube.com/embed/" + id + "?autoplay=1&mute=1"
                    + YOUTUBE_OPTIONS + "0&enablejsapi=1";
            nextWeb = createPreviewWebView();
            ++use(nextWeb).loads;
            fitYouTubeView(nextWeb, DEFAULT_YOUTUBE_ASPECT, .5f);
            nextWeb.setVisibility(View.VISIBLE);
            nextWeb.loadUrl(nextEmbedUrl, java.util.Collections.singletonMap("Referer", YOUTUBE_REFERER));
            rendererEvent("second-create", 300);
            return true;
        } catch (RuntimeException error) {
            discardNextWeb();
            return false;
        }
    }

    void discardNextPlayers() {
        failedNextWebId = null;
        discardNextWeb();
        discardNextNative();
    }

    private void discardNextWeb() {
        h.removeCallbacks(nextWebTimeout);
        if (nextWebFade != null) {
            nextWebFade.removeAllListeners();
            nextWebFade.cancel();
            nextWebFade = null;
            if (unmuted) {
                if (player != null) rampNativeSound(1f, FULL_FADE_IN);
                else if (webActive && web != null) setYouTubeSound(true, FULL_FADE_IN);
            }
        }
        WebView discarded = nextWeb;
        nextWeb = null;
        nextWebReady = false;
        nextWebId = nextEmbedUrl = null;
        nextWebFailure = nextWebPromote = null;
        if (discarded != null) {
            releaseWebView(discarded);
            rendererEvent("second-destroy", 0);
        }
    }

    private void nextWebFailed() {
        Runnable failure = nextWebFailure;
        failedNextWebId = nextWebId;
        discardNextWeb();
        if (failure != null) failure.run();
    }

    private final Runnable nextWebTimeout = new Runnable() {
        @Override public void run() { nextWebFailed(); }
    };

    private void logFullNext(boolean preloaded, long gap) {
        android.util.Log.i("HomeLauncher", "full next: preloaded=" + preloaded + " gap=" + gap + " mem=" + nextMemoryMb);
    }

    private static void logFullNextSound(boolean muted, double volume) {
        android.util.Log.i("HomeLauncher", "full next sound: muted=" + muted + " volume=" + volume);
    }

    boolean stagedFullNextFailed(String id) {
        return id != null && id.equals(failedNextWebId);
    }

    boolean startPreloadedYouTube(String id, Runnable promote, Runnable failure) {
        if ((!fullscreen && !trailerHandoff) || nextWeb == null || !nextWebReady || !id.equals(nextWebId)) {
            discardNextWeb();
            return false;
        }
        nextWebRequestedAt = android.os.SystemClock.uptimeMillis();
        nextWebPromote = promote;
        nextWebFailure = failure;
        h.postDelayed(nextWebTimeout, 300);
        try {
            nextWeb.evaluateJavascript("if(window.bedroomStartStaged)bedroomStartStaged();", null);
            return true;
        } catch (RuntimeException error) {
            discardNextWeb();
            return false;
        }
    }

    private void crossfadeNextWeb(double position, double duration, int width, int height) {
        if (nextWebFade != null) return;
        h.removeCallbacks(nextWebTimeout);
        nextWebGapMs = android.os.SystemClock.uptimeMillis() - nextWebRequestedAt;
        nextPosition = position;
        nextDuration = duration;
        nextAspect = width > 0 && height > 0 ? width / (double) height : DEFAULT_YOUTUBE_ASPECT;
        final WebView incoming = nextWeb;
        fitYouTubeView(incoming, nextAspect, previewRenderScale);
        applyFraming(incoming);
        if (trailerHandoff) {
            incoming.setAlpha(1f);
            nextWebPromote.run();
            return;
        }
        incoming.setAlpha(0f);
        // Keep the outgoing frame visible while the incoming one fades in.
        incoming.bringToFront();
        if (unmuted) {
            if (player != null) rampNativeSound(0f, FULL_FADE_OUT);
            else if (webActive && web != null) setYouTubeSound(false, FULL_FADE_OUT);
        }
        nextWebFade = LauncherAnimations.ofFloat(0f, 1f);
        outgoingFading = false;
        nextWebFade.setDuration(NEXT_DISSOLVE_MS);
        nextWebFade.setInterpolator(Motion.EASE);
        nextWebFade.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator animator) {
                incoming.setAlpha((Float) animator.getAnimatedValue());
            }
        });
        nextWebFade.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                nextWebFade = null;
                nextWebPromote.run();
            }
        });
        nextWebFade.start();
    }

    private boolean adoptNextWeb(String id, long estimateMs, boolean cachedLive) {
        if (nextWeb == null || nextWebPromote == null || !id.equals(nextWebId)) return false;
        WebView incoming = nextWeb;
        String url = nextEmbedUrl;
        nextWeb = null; // Transfer ownership before tearing down the outgoing preview.
        discardNextWeb();
        stop("preloaded YouTube replacement");
        if (web != null) releaseWebView(web);
        beginLoading(estimateMs);
        loadStartedAt = nextWebLoadAt;
        loadPageMs = nextWebPageMs;
        loadFirstByteMs = nextWebFirstByteMs;
        loadPlayingMs = nextWebPlayingMs;
        web = incoming;
        fullEntryAudio = false;
        raisedPreview = incoming;
        incoming.bringToFront();
        webActive = youtubePlayed = youtubeAudioReady = true;
        fullYouTube = fullscreen;
        highlight = endingHighlight = needsHighlightDuration = fallbackEmbed = false;
        ytState = 1;
        ytCur = nextPosition;
        ytDur = nextDuration;
        ytSampleAt = android.os.SystemClock.uptimeMillis();
        youtubeId = id;
        embedUrl = url;
        youtubeAspect = nextAspect;
        YOUTUBE_ASPECTS.put(id, nextAspect);
        setYouTubeStart(0);
        playCapMs = fullscreen ? Long.MAX_VALUE : 4 * 60_000L;
        unmuted = fullscreen ? !fullscreenMuted : trailerIncomingSound;
        ++token;
        cachedYouTubeLive = cachedLive;
        incoming.evaluateJavascript("window.bedroomUserMuted=" + fullscreenMuted + ";"
                + "bedroomPromote(" + token + "," + unmuted + "," + cachedLive + ","
                + fullscreen + "," + trailerPlayback + ");", null);
        applyCaptions();
        Workers.preview(true);
        fitYouTubeView();
        playing();
        logFullNext(true, nextWebGapMs);
        return true;
    }


    private Runnable idleFadeFinished;

    void fadePreviewToStill(final Runnable released) {
        previewAttempt = null;
        ++token;
        h.removeCallbacksAndMessages(null);
        stopArtworkMotion();
        idleFadeFinished = released;
        fadeToArtwork(new Runnable() {
            @Override public void run() { finishIdleFade(); }
        });
    }

    void finishIdleFade() {
        if (idleFadeFinished == null) return;
        Runnable released = idleFadeFinished;
        idleFadeFinished = null;
        stopPreview("low power");
        destroyPreviewWebView();
        released.run();
    }

    void cancelArtworkFade() {
        boolean restoreSound = fadingFullNext && unmuted;
        clearCover();
        fullAudioGapStartedAt = 0;
        if (restoreSound) {
            if (player != null) rampNativeSound(1f, FULL_FADE_IN);
            else if (webActive) setYouTubeSound(true, FULL_FADE_IN);
        }
    }

    void fadeToFullNext(Bitmap image, long earlyMs, Runnable covered) {
        nativePreloaded = false;
        fullAudioEarlyMs = Math.min(FullNextTiming.MAX_EARLY_MS, earlyMs);
        fadeToArtwork(image, covered, true);
    }

    private void fadeToArtwork(final Bitmap image, final Runnable covered, final boolean fullNext) {
        if (raisedPreview == null) {
            if (fullNext) {
                fullAudioFadeOut = 0;
                fullAudioGapStartedAt = android.os.SystemClock.uptimeMillis();
            }
            covered.run();
            return;
        }
        clearCover();
        previewCover.bringToFront();
        previewCover.setImageBitmap(image == null ? artwork : image);
        previewCover.setAlpha(0f);
        previewCover.setVisibility(View.VISIBLE);
        fadingFullNext = fullNext;
        outgoingFading = false;
        final long fadeStartedAt = android.os.SystemClock.uptimeMillis();
        if (fullNext && unmuted) {
            if (player != null) rampNativeSound(0f, FULL_FADE_OUT);
            else if (webActive) setYouTubeSound(false, FULL_FADE_OUT);
        }
        coverFade = LauncherAnimations.ofFloat(0f, 1f);
        coverFade.setDuration(fullNext ? NEXT_DISSOLVE_MS : fadeDuration());
        coverFade.setInterpolator(Motion.EASE);
        coverFade.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator animator) {
                previewCover.setAlpha((Float) animator.getAnimatedValue());
            }
        });
        coverFade.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                coverFade = null;
                fadingFullNext = false;
                if (fullNext) {
                    fullAudioGapStartedAt = android.os.SystemClock.uptimeMillis();
                    fullAudioFadeOut = fullAudioGapStartedAt - fadeStartedAt;
                }
                covered.run();
            }
        });
        coverFade.start();
    }

    void keepYouTubeForReplacement() {
        if (!webActive) return;
        pauseYouTube(web);
        stop("YouTube replacement", true);
    }
    private int youtubeStart, ytState;
    private boolean fallbackEmbed, youtubePlayed, youtubeAudioReady, cachedYouTubeLive;
    static final int WARMUP_MS = 3500;
    private double youtubeAspect;

    private boolean privateMusic, mixPlayback;

    void playYouTube(String id, boolean shortVideo, boolean creator, boolean cachedLive, long peakMs, long estimateMs,
                     boolean fullNext, boolean trailer, boolean mix, boolean privateMusic, long resumeMs) {
        this.privateMusic = privateMusic;
        mixPlayback = mix;
        trailerPlayback = trailer;
        startAttempt(new PreviewAttempt() {
            private boolean reuse = fullNext;

            @Override public void start(boolean alternate) {
                if (resumeMs < 0 && !privateMusic && reuse && (fullscreen || trailerHandoff) && adoptNextWeb(id, estimateMs, cachedLive)) {
                    reuse = false;
                    return;
                }
                boolean samePage = reuse && fullscreen && fullYouTubeActive() && web != null;
                reuse = false; // retry/alternate retain the normal error ladder
                playYouTubeRoute(id, shortVideo, creator, cachedLive, peakMs, estimateMs, alternate, samePage, fullNext, resumeMs);
            }
        }, true, fullNext && fullscreen);
    }

    private void playYouTubeRoute(String id, boolean shortVideo, boolean creator, boolean cachedLive, long peakMs, long estimateMs,
                                  boolean alternate, boolean samePage, boolean fullNext, long resumeMs) {
        FrameDebug.mark(FrameDebug.PREVIEW);
        if (samePage) stop("in-page YouTube replacement", true);
        else if (webActive) keepYouTubeForReplacement();
        else stop("replacement");
        beginLoading(estimateMs);
        if (id == null || !id.matches("[\\w-]{11}")) { failPreview("invalid YouTube ID"); return; }
        adShield.refresh(getContext());
        fullYouTube = fullscreen;
        fullNextPlayback = fullYouTube && fullNext;
        if (fullNextPlayback || trailerHandoff) fullEntryAudio = false;
        cachedYouTubeLive = cachedLive;
        highlight = !fullscreen && creator && !cachedLive && !mixPlayback;
        endingHighlight = false;
        highlightStartMs = peakMs;
        needsHighlightDuration = highlight && peakMs < 0;
        playCapMs = fullYouTube || mixPlayback ? Long.MAX_VALUE : highlight ? YouTubeHighlights.LENGTH_MS : 4 * 60_000L;
        ytCur = ytDur = -1;
        ytState = Integer.MIN_VALUE;
        youtubeId = id;
        // The embed URL takes whole seconds. Round down and warm up through the remaining fraction.
        setYouTubeStart(resumeMs >= 0 && fullYouTube ? resumeMs : highlight ? Math.max(0, highlightStartMs)
                : fullYouTube || trailerHandoff || mixPlayback ? 0 : WARMUP_MS);
        if (!samePage) fallbackEmbed = alternate;
        youtubePlayed = false;
        youtubeAudioReady = false;
        Double cached = YOUTUBE_ASPECTS.get(id);
        youtubeAspect = cached == null ? (shortVideo ? 9.0 / 16 : DEFAULT_YOUTUBE_ASPECT) : cached;
        unmuted = fullscreen ? !fullscreenMuted : wantSound || trailerIncomingSound;
        ++token;
        if (web == null) web = createPreviewWebView();
        webActive = true;
        Workers.preview(true);
        // The opaque still base and artwork sit above the opaque WebView during warm-up.
        lowerPreview();
        web.setVisibility(View.VISIBLE);
        fitYouTubeView();
        final int generation = token;
        if (privateMusic) MusicCookies.verify(id, new MusicCookies.Ready() {
            @Override public void onChecked(boolean clean, boolean cleared) {
                if (generation != token || !webActive) return;
                if (clean) startYouTubeEmbed(id, samePage && !cleared);
                else failPreview("music private: signed-in embed blocked");
            }
        });
        else startYouTubeEmbed(id, samePage);
    }

    private void startYouTubeEmbed(String id, boolean samePage) {
        if (samePage) {
            loadPageMs = loadElapsed();
            switchYouTubeVideo(id);
        } else loadYouTubeEmbed();
    }

    private void switchYouTubeVideo(String id) {
        final int generation = token;
        ++use(web).loads;
        logYouTube("loadVideoById in existing embed");
        rendererEvent("preview-web", 0);
        web.evaluateJavascript("window.bedroomLoadNext ? bedroomLoadNext('" + id + "'," + youtubeStart
                + "," + generation + "," + unmuted + "," + cachedYouTubeLive + "," + trailerPlayback + ") : false", new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String result) {
                if (generation == token && webActive && !"true".equals(result))
                    failPreview("in-page YouTube switch unavailable");
            }
        });
    }

    private void setYouTubeStart(long startMs) {
        playStartMs = startMs;
        youtubeStart = (int) (Math.max(0, startMs - WARMUP_MS) / 1000);
    }

    private int embedLoads;
    private static final long RENDERER_MAX_AGE_MS = 60 * 60_000L;
    private static final int RENDERER_MAX_LOADS = 40;

    private static final class PreviewUse {
        final long createdAt = android.os.SystemClock.elapsedRealtime();
        int loads;
    }

    private static PreviewUse use(WebView preview) { return (PreviewUse) preview.getTag(); }

    boolean rendererDue() {
        if (web == null) return false;
        PreviewUse use = use(web);
        return use.loads >= RENDERER_MAX_LOADS
                || android.os.SystemClock.elapsedRealtime() - use.createdAt >= RENDERER_MAX_AGE_MS;
    }

    boolean recycleDockRenderer(boolean forced) {
        if (fullscreen || webActive || idleFadeFinished != null) return false;
        releaseIdlePlayers();
        if (web == null || !forced && !rendererDue()) return true;
        rendererEvent("recycle-before", 0);
        releaseWebView(web);
        web = createPreviewWebView();
        web.setVisibility(View.INVISIBLE);
        rendererEvent("recycle-after", 2_000);
        return true;
    }

    private void rendererEvent(final String event, long delay) {
        final Context app = getContext().getApplicationContext();
        final long at = android.os.SystemClock.elapsedRealtime();
        Runnable send = new Runnable() {
            @Override public void run() {
                app.sendBroadcast(new android.content.Intent(com.homeswitch.performance.PerformanceLink.RENDERER_EVENT)
                        .setPackage("com.homeswitch.apex").putExtra("event", event).putExtra("at", at),
                        "com.homeswitch.permission.CONTROL");
            }
        };
        if (delay == 0) send.run();
        else soundDiagnostics.postDelayed(send, delay);
    }

    void releaseUnusedWebView() {
        if (!webActive && web != null) releaseWebView(web);
    }

    void releaseIdlePlayers() {
        if (!fullscreen && !trailerHandoff && nextWebPromote == null) discardNextPlayers();
    }

    private void loadYouTubeEmbed() {
        String host = privateMusic != fallbackEmbed ? "www.youtube-nocookie.com" : "www.youtube.com";
        embedUrl = "https://" + host + "/embed/" + youtubeId + "?autoplay=1&mute=1"
                + YOUTUBE_OPTIONS + youtubeStart + "&enablejsapi=1";
        logYouTube("loadUrl #" + (++embedLoads) + (fallbackEmbed ? " path=alternate" : " path=top"));
        ++use(web).loads;
        web.loadUrl(embedUrl, java.util.Collections.singletonMap("Referer", YOUTUBE_REFERER));
        rendererEvent("preview-web", 300);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView createPreviewWebView() {
        final WebView preview = new WebView(getContext());
        preview.setTag(new PreviewUse());
        // Haven uses these WebViews exclusively for embeds, with no account sign-in.
        android.webkit.CookieManager cookies = android.webkit.CookieManager.getInstance();
        cookies.setAcceptCookie(false);
        cookies.setAcceptThirdPartyCookies(preview, false);
        preview.setLayerType(View.LAYER_TYPE_NONE, null);
        preview.setBackgroundColor(Color.BLACK);
        preview.setVisibility(View.INVISIBLE);
        preview.setFocusable(false);
        preview.setFocusableInTouchMode(false);
        preview.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        WebSettings s = preview.getSettings();
        s.setJavaScriptEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        preview.setWebChromeClient(new WebChromeClient() {
            private final Bitmap poster = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);

            @Override public Bitmap getDefaultVideoPoster() { return poster; }
            @Override public View getVideoLoadingProgressView() { return new View(preview.getContext()); }
        });
        preview.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return adShield.intercept(request);
            }

            private boolean isEmbed(WebView view, String url) {
                return (view == web && webActive && url.equals(embedUrl))
                        || (view == nextWeb && url.equals(nextEmbedUrl));
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                return request.isForMainFrame() && !isEmbed(view, url);
            }

            @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (isEmbed(view, url)) {
                    installAdShield(preview, url);
                    injectYouTubeCss(preview, url);
                }
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (isEmbed(view, url)) {
                    injectYouTubeCss(preview, url);
                    installAdShield(preview, url);
                    boolean staged = view == nextWeb;
                    if (staged && nextWebPageMs < 0)
                        nextWebPageMs = android.os.SystemClock.uptimeMillis() - nextWebLoadAt;
                    if (!staged && loadPageMs < 0) loadPageMs = loadElapsed();
                    installYouTubeHooks(preview, staged, url);
                }
            }

            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                if (view == nextWeb) {
                    nextWeb = null;
                    removeView(view);
                    view.destroy();
                    rendererEvent("second-destroy", 0);
                    nextWebFailed();
                    return true;
                }
                if (web != view) return true;
                web = null;
                removeView(view);
                view.destroy();
                if (raisedPreview == view) {
                    lowerPreview();
                    videoShowing(false);
                }
                if (webActive) failPreview("preview renderer exited");
                return true;
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame() && isEmbed(view, request.getUrl().toString())) {
                    if (view == nextWeb) nextWebFailed();
                    else failPreview("YouTube load error");
                }
            }

            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse error) {
                if (request.isForMainFrame() && isEmbed(view, request.getUrl().toString())) {
                    if (view == nextWeb) nextWebFailed();
                    else failPreview("YouTube load error");
                }
            }
        });
        preview.addJavascriptInterface(new Object() {
            @JavascriptInterface public void adBlocked() { adShield.count(); }

            @JavascriptInterface public void fullNextSound(int generation, boolean muted, double volume) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web == preview && generation == token && webActive && fullscreen) {
                            logFullNextSound(muted, volume);
                            checkAudible("handover", 0);
                        }
                    }
                });
            }

            /** The page found the full-screen video muted without the owner asking, and turned it back on. */
            @JavascriptInterface public void soundRestored(final String cause) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web == preview && fullscreen)
                            android.util.Log.w("HomeLauncher", "full sound restored: " + cause + " (userMuted=" + fullscreenMuted + ")");
                    }
                });
            }

            @JavascriptInterface public void nextReady(boolean ready) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (nextWeb != preview) return;
                        nextWebReady = ready;
                        if (!ready) return;
                        nextWebPlayingMs = android.os.SystemClock.uptimeMillis() - nextWebLoadAt;
                        if (nextWebFirstByteMs < 0) nextWebFirstByteMs = nextWebPlayingMs;
                    }
                });
            }

            @JavascriptInterface public void nextPlaying(double position, double duration, int width, int height) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (nextWeb == preview && nextWebFailure != null)
                            crossfadeNextWeb(position, duration, width, height);
                    }
                });
            }

            @JavascriptInterface public void quality(int generation, double ahead, String cap, String current) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web == preview && generation == token && webActive && fullscreen)
                            logFullQuality(ahead, cap, current);
                    }
                });
            }

            @JavascriptInterface public void firstByte(int generation) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (nextWeb == preview && nextWebFirstByteMs < 0)
                            nextWebFirstByteMs = android.os.SystemClock.uptimeMillis() - nextWebLoadAt;
                        if (web == preview && webActive && generation == token) markFirstByte();
                    }
                });
            }

            @JavascriptInterface public void highlightDuration(int generation, double duration) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web != preview || !webActive || generation != token || !needsHighlightDuration
                                || !Double.isFinite(duration) || duration <= 0) return;
                        needsHighlightDuration = false;
                        long target = YouTubeHighlights.start(highlightStartMs, (long) (duration * 1000));
                        setYouTubeStart(target);
                        ++token;
                        ytState = Integer.MIN_VALUE;
                        clearStall();
                        restartLoadDeadline();
                        pauseYouTube(web);
                        loadYouTubeEmbed();
                    }
                });
            }

            @JavascriptInterface public void state(int generation, int state) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web == preview && webActive && generation == token) ytStateChanged(state);
                    }
                });
            }

            @JavascriptInterface public void sample(int generation, int state, double loaded, double cur, double dur) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web != preview || !webActive || generation != token) return;
                        if (state == 1 && (startedPlayback || fullYouTube)) {
                            ytCur = cur;
                            ytSampleAt = android.os.SystemClock.uptimeMillis();
                            if (dur > 0) ytDur = dur;
                        } else if (videoListener != null && (!startedPlayback || buffering)) {
                            videoListener.onLoadingProgress((startedPlayback ? 1f : .45f)
                                    * (float) Math.max(0, Math.min(1, loaded)));
                        }
                    }
                });
            }

            @JavascriptInterface public void playbackEvidence(int generation, int live, double ahead) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web != preview || !webActive || generation != token) return;
                        playbackEvidenceToken = generation;
                        youtubeLiveEvidence = live;
                        youtubeBufferedAhead = Double.isFinite(ahead) ? ahead : 0;
                    }
                });
            }

            @JavascriptInterface public void nearEnd(int generation) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web == preview && webActive && generation == token && !fullscreen)
                            finished("YouTube early end");
                    }
                });
            }

            @JavascriptInterface public void warmup(int generation, double remainingMs, double ahead) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web == preview && webActive && generation == token && ytState == 1)
                            warmupSample(remainingMs, ahead);
                    }
                });
            }

            @JavascriptInterface public void ready(int generation, double position, double duration) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web != preview || !webActive || generation != token || ytState != 1) return;
                        boolean first = !startedPlayback;
                        if (first) {
                            ytCur = position;
                            if (!fullYouTube) playStartMs = (long) (position * 1000);
                        }
                        ytDur = duration;
                        boolean cardFade = !fullYouTube && trailerHandoff;
                        if (fullYouTube || cardFade) youtubeAudioReady = true;
                        if (first && cardFade && unmuted) setYouTubeSound(true, FULL_FADE_IN);
                        playing();
                        if (!first || fullYouTube || cardFade) return;
                        h.postDelayed(new Runnable() {
                            @Override public void run() {
                                if (web != preview || generation != token || !webActive) return;
                                youtubeAudioReady = true;
                                if (unmuted && !fullscreen) ytUnmute();
                            }
                        }, MorphText.reduced(getContext()) ? Motion.REDUCED : Motion.FADE);
                    }
                });
            }

            @JavascriptInterface public void metadata(int generation, int width, int height) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web != preview || !webActive || generation != token || width <= 0 || height <= 0) return;
                        youtubeAspect = width / (double) height;
                        YOUTUBE_ASPECTS.put(youtubeId, youtubeAspect);
                        fitYouTubeView();
                    }
                });
            }

            @JavascriptInterface public void css(int generation, int visible, String chrome) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (web == preview && webActive && generation == token)
                            logYouTube("css visible non-video=" + visible + " chrome=[" + chrome + "]");
                    }
                });
            }

            @JavascriptInterface public void error(int generation, int code) {
                h.post(new Runnable() {
                    @Override public void run() {
                        if (nextWeb == preview) {
                            if (generation != -1) return;
                            logYouTube("staged error code=" + code);
                            nextWebFailed();
                            return;
                        }
                        if (web != preview || !webActive || generation != token) return;
                        logYouTube("state=error code=" + code);
                        failPreview("YouTube playback error " + code, code);
                    }
                });
            }
        }, "Bridge");
        addView(preview, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        return preview;
    }

    private void installAdShield(WebView preview, String url) {
        String script = adShield.installScript();
        if (!script.isEmpty()) preview.evaluateJavascript(
                "if(location.href===" + JSONObject.quote(url) + "){" + script + "}", null);
    }

    private String warmupScript() {
        long warmup = playStartMs - youtubeStart * 1000L;
        return "var warmup=" + warmup
                + ",phase=0,played=0,lastPosition=-1,ready=false,revealed=false,bufferDeadline=0;"
                + "function resetWarmup(){lastPosition=-1;ready=false;}"
                + "function warmFrame(position,duration,ahead){"
                + "var now=performance.now();"
                + "if(lastPosition>=0&&position>lastPosition)played+=(position-lastPosition)*1000;"
                + "lastPosition=position;"
                + "if(phase===0&&(played>=warmup||(duration>0&&duration<"
                + (warmup / 1000.0 + youtubeStart + END_LEAD_MS / 1000.0) + ")))phase=2;"
                + "if(!revealed)Bridge.warmup(generation,Math.max(0,warmup-played),ahead);"
                + "if(phase===2&&!ready){"
                + "if(!bufferDeadline)bufferDeadline=now+" + Motion.BUFFER_WAIT + ";"
                + "if(revealed||ahead>=" + Motion.BUFFER_AHEAD + "||now>=bufferDeadline){"
                + (highlight ? "if(!revealed)clipEnd=position+"
                        + ((YouTubeHighlights.LENGTH_MS - END_LEAD_MS) / 1000.0) + ";" : "")
                + "revealed=ready=true;Bridge.ready(generation,position,duration||0);}}}";
    }

    private void injectYouTubeCss(WebView preview, String url) {
        preview.evaluateJavascript("(function(){var generation=" + token + ";"
                + "if(location.href!==" + JSONObject.quote(url) + ")return;"
                + "window.bedroomDebugCss=" + FrameDebug.enabled() + ";"
                + "if(!window.bedroomPreviewCss){var rules=" + JSONObject.quote(YOUTUBE_LAYOUT) + ",last=null;"
                + "window.bedroomPreviewCss=function(force){var css=document.getElementById('bedroom-preview-css');"
                + "if(!css&&document.head){css=document.createElement('style');css.id='bedroom-preview-css';"
                + "document.head.appendChild(css);}var cc=!!window.bedroomCC;"
                + "var layout=rules+(cc?" + JSONObject.quote(CAPTION_NODES + "{visibility:visible!important}")
                + ":" + JSONObject.quote("video::cue{visibility:hidden!important}") + ");"
                + "if(css&&css.textContent!==layout)css.textContent=layout;"
                + "var inline=document.querySelectorAll('body [style*=visibility]');"
                + "for(var i=0;i<inline.length;i++){var n=inline[i];"
                + "if(n.localName!=='video'&&!n.matches(" + JSONObject.quote(CAPTION_NODES) + ")"
                + "&&n.style.getPropertyPriority('visibility')==='important'&&n.style.visibility!=='hidden')"
                + "n.style.setProperty('visibility','hidden','important');}"
                + "if(!window.bedroomDebugCss)return;var chrome=[],nodes=document.querySelectorAll("
                + JSONObject.quote(YOUTUBE_CHROME) + ");"
                + "for(var j=0;j<nodes.length;j++)chrome.push(nodes[j].className+'='+getComputedStyle(nodes[j]).visibility);"
                + "var summary=chrome.join(',');"
                + "if(force||summary!==last){last=summary;Bridge.css(generation,0,summary);}};"
                + "var pending=false;new MutationObserver(function(){if(pending)return;pending=true;"
                + "setTimeout(function(){pending=false;window.bedroomPreviewCss(false);},250);})"
                + ".observe(document,{childList:true,subtree:true,characterData:true,attributes:true,"
                + "attributeFilter:['class','style','hidden']});}"
                + "window.bedroomPreviewCss(true);})()", null);
    }

    private String earlyEndScript() {
        return "var ending=false,clipEnd=Infinity;"
                + "function nearEnd(cur,dur){"
                + "if(!ending&&(cur>=clipEnd||isFinite(dur)&&dur>0&&cur>=dur-"
                + (END_LEAD_MS / 1000.0) + ")){"
                + "ending=true;Bridge.nearEnd(generation);}return ending;}";
    }

    private String youtubeQualityScript() {
        return "var qualityCap='auto',currentQuality=null,lastQualityAt=0,ahead=0,reportedLive=-1;"
                + "function qualitySample(entry){"
                + "if(!video||staged||switching||ad()||video.readyState<1)return false;"
                + "var now=performance.now();if(!entry&&lastQualityAt&&now-lastQualityAt<250)return;lastQualityAt=now;"
                + "var p=document.getElementById('movie_player')||nextPlayer();"
                + "ahead=bufferedAhead(p);reportedLive=liveEvidence(p);"
                + "Bridge.playbackEvidence(generation,reportedLive,ahead);if(!full)return;"
                + "var q=p&&p.getPlaybackQuality?p.getPlaybackQuality():'unknown';"
                + "var changed=q!==currentQuality;currentQuality=q;"
                + "if(entry||changed)Bridge.quality(generation,ahead,qualityCap,q);"
                + "var remaining=video.duration-video.currentTime;"
                + "if(active&&qualityCap==='auto'&&(ahead>=40||(remaining>0&&ahead>0&&ahead>=remaining-.05))"
                + "&&p&&p.setPlaybackQualityRange){"
                + "try{p.setPlaybackQualityRange('auto','hd1080');qualityCap='hd1080';"
                + "Bridge.quality(generation,ahead,qualityCap,q);}catch(e){}}return true;}";
    }

    private void installYouTubeHooks(WebView preview, boolean staged, String url) {
        preview.evaluateJavascript("(function(){var generation=" + (staged ? -1 : token) + ";"
                + "if(location.href!==" + JSONObject.quote(url) + ")return;"
                + "if(window.bedroomPreviewHooks)return;window.bedroomPreviewHooks=true;"
                + warmupScript() + earlyEndScript() + YOUTUBE_CAPTIONS + youtubeQualityScript()
                + "var video,last=0,reportedError=false,active=false,reportedDuration=false;"
                + "var mix=" + (!staged && mixPlayback) + ";var trailer=" + (!staged && trailerPlayback) + ";var trailerAudioFading=false;window.bedroomTrailerQuiet=false;"
                + "window.bedroomHoldTrailer=function(){if(video&&(!video.paused&&!video.ended))video.pause();};"
                + "var staged=" + staged + ",nextStarting=false,nextReady=false,nextReported=false;"
                + "var cachedLive=" + (!staged && cachedYouTubeLive) + ";"
                + "var full=" + (staged || fullYouTube) + ",probe=" + (!staged && needsHighlightDuration) + ",wasAd=false;"
                + "window.bedroomCC=" + (fullscreen && captionsRequested) + ";"
                + "var captionLanguage=" + JSONObject.quote(captionLanguage()) + ",captionTimer=0;"
                + "window.bedroomCaptions=function(on,lang){window.bedroomCC=on;captionLanguage=lang;applyCaptions();};"
                + "var directStart=" + (staged || fullYouTube || trailerHandoff && !highlight)
                + ",firstFullFrame=full&&!staged,fullSound=" + (!staged && unmuted)
                + ",switching=false,nextId=null,nextSound=" + (!staged && fullNextPlayback)
                + ",entryPending=" + (!staged && fullscreen && fullEntryAudio && !fullNextPlayback && !trailerHandoff && unmuted)
                + ",checkNextSound=false;window.bedroomUserMuted=" + (fullscreen && fullscreenMuted) + ";"
                + "window.bedroomStartStaged=function(){if(!staged||!nextReady||!video)return;"
                + "nextStarting=true;video.play().catch(function(){reportError(0);});};"
                + "window.bedroomPromote=function(nextGeneration,sound,liveHint,inFull,isTrailer){clearTimeout(errorTimer);errorTimer=0;"
                + "generation=nextGeneration;staged=false;cachedLive=liveHint;full=inFull;trailer=isTrailer;"
                + "fullSound=sound;entryPending=false;firstFullFrame=nextSound=true;"
                + "active=!video.paused&&!video.ended;ready=active;if(active)startPendingSound();qualitySample(true);};"
                + "function nextPlayer(){var p=window.player;return p&&p.loadVideoById?p:document.getElementById('movie_player');}"
                + "var errorPlayer=null;function reportError(code){if(reportedError)return;code=Number(code)||0;"
                + "if(!code){if(errorTimer)return;var failedGeneration=generation;"
                + "errorTimer=setTimeout(function(){errorTimer=0;if(generation!==failedGeneration||reportedError)return;"
                + "reportedError=true;Bridge.error(generation,0);},150);return;}"
                + "clearTimeout(errorTimer);errorTimer=0;reportedError=true;Bridge.error(generation,code);}"
                + "var errorTimer=0;"
                + "window.bedroomPlayerError=function(event){reportError(event&&event.data!=null?event.data:event);};"
                + "function watchPlayerErrors(){var p=nextPlayer();if(!p||p===errorPlayer||!p.addEventListener)return;"
                + "try{p.addEventListener('onError','bedroomPlayerError');errorPlayer=p;}"
                + "catch(e){if(!p.loadVideoById)return;"
                + "try{p.addEventListener('onError',window.bedroomPlayerError);errorPlayer=p;}catch(ignored){}}}"
                + "window.bedroomLoadNext=function(id,start,nextGeneration,sound,liveHint,isTrailer){"
                + "var p=nextPlayer();if(!p||!p.loadVideoById)return false;"
                + "clearTimeout(errorTimer);errorTimer=0;"
                + "generation=nextGeneration;switching=true;nextId=id;active=false;last=0;reportedError=false;"
                + "full=directStart=firstFullFrame=true;probe=ending=false;clipEnd=Infinity;resetWarmup();"
                + "trailer=isTrailer;trailerAudioFading=false;window.bedroomTrailerQuiet=false;"
                + "cancelSound();wasAd=false;"
                + "fullSound=sound;entryPending=false;window.bedroomSound=false;nextSound=true;checkNextSound=false;"
                + "if(!timer)timer=setInterval(time,125);"
                + "if(video){video.volume=0;video.muted=true;}"
                + "try{p.loadVideoById({videoId:id,startSeconds:start});}catch(e){return false;}"
                + "bufferDeadline=0;firstByte=false;qualityCap='auto';currentQuality=null;lastQualityAt=0;reportedLive=-1;cachedLive=liveHint;return true;};"
                + "function acceptsNext(){var p=nextPlayer();return !p||!p.getVideoData||"
                + "(p.getVideoData()||{}).video_id===nextId;}"
                + "window.bedroomEntrySound=function(request){if(request!==generation)return;fullSound=entryPending=true;quietUntil=0;"
                + "cancelSound();window.bedroomSound=false;"
                + "if(video){assertFullSound(false,0);"
                + "if(!switching&&!staged&&video.paused&&!video.ended&&!window.bedroomTrailerQuiet)"
                + "video.play().catch(function(){});}startPendingSound();};"
                + "window.bedroomNextSound=function(on,ms){entryPending=false;fullSound=on;"
                + "if(!firstFullFrame&&!switching)bedroomVolume(on,ms);};"
                + "function ad(){if(window.bedroomAdCheck&&bedroomAdCheck(video)){wasAd=true;return true;}"
                + "if(wasAd){wasAd=false;video.style.removeProperty('opacity');"
                + "if(full)assertFullSound(window.bedroomSound,currentSoundGain());"
                + "else{video.muted=!window.bedroomSound;video.volume=window.bedroomSound?soundLevel:0;}}"
                + "return false;}"
                + "window.bedroomFullscreen=function(on){full=on;probe=false;ending=false;"
                + "if(!on){entryPending=firstFullFrame=nextSound=checkNextSound=false;}"
                + "if(!on&&isFinite(clipEnd)&&video)clipEnd=video.currentTime+"
                + (YouTubeHighlights.LENGTH_MS / 1000.0) + ";return on&&qualitySample(true);};"
                + "window.bedroomPlayback=function(pause){if(!video||ad())return;if(pause)video.pause();else video.play();};"
                + "window.bedroomSeek=function(seconds){if(video&&!ad()&&isFinite(video.duration))"
                + "video.currentTime=Math.max(0,Math.min(video.duration,seconds));};"
                + "window.bedroomSeekLive=function(delta){if(!video||ad())return false;"
                + "var ranges=video.seekable,t=video.currentTime,seconds=t+delta,target=t,best=Infinity;"
                + "for(var i=0;i<ranges.length;i++){var a=ranges.start(i),b=ranges.end(i);"
                + "if(b<=a)continue;var near=Math.max(a,Math.min(b,seconds)),dist=Math.abs(near-seconds);"
                + "if(dist<best){best=dist;target=near;}}"
                + "if(Math.abs(target-t)<.05)return false;try{video.currentTime=target;return true;}catch(e){return false;}};"
                + "var soundFrame=0,soundStart=0,soundFrom=0,soundTo=0,soundDuration=600,soundLevel=1,soundEase=false,soundHeld=-1;"
                + "function cancelSound(){clearTimeout(soundFrame);soundFrame=0;soundHeld=-1;}"
                + "function playerMute(on){var p=nextPlayer();try{"
                + "if(p){if(on&&p.mute)p.mute();if(!on&&p.unMute)p.unMute();}}catch(e){}}"
                + "window.bedroomMuteNow=function(){"
                + "soundLevel=1;"
                + "entryPending=fullSound=window.bedroomSound=false;"
                + "cancelSound();playerMute(true);"
                + "if(video){video.muted=true;video.volume=0;}};"
                + "function assertFullSound(on,level){var p=nextPlayer();"
                + "try{if(on&&p&&p.setVolume)p.setVolume(100);}catch(e){}"
                + "video.volume=on?level:0;playerMute(!on);video.muted=!on;video.volume=on?level:0;}"
                // Full screen always has sound unless the owner pressed Mute: anything else that mutes the video
                // (the player's own mute, an ad ending, a quality switch) is undone. Deliberate fades are let through.
                + "var quietUntil=0;"
                + "function soundGuard(cause){if(!full||!timer||window.bedroomUserMuted||staged||switching||entryPending||firstFullFrame||soundFrame||soundHeld>=0"
                + "||!video||video.ended||trailerAudioFading||window.bedroomTrailerQuiet||performance.now()<quietUntil||ad())return;"
                + "var level=soundLevel>.2?soundLevel:1;if(!video.muted&&video.volume>=level-.02)return;"
                + "window.bedroomSound=fullSound=true;assertFullSound(true,level);"
                + "Bridge.soundRestored(cause+(video.muted?' still-muted':''));}"
                + "setInterval(function(){soundGuard('tick');},1000);"
                + "function startPendingSound(){if(!(entryPending||firstFullFrame)||staged||switching"
                + "||!video||video.paused||video.ended||video.seeking||video.readyState<3||ad())return;startFullSound();}"
                + "function startFullSound(){var entry=entryPending;entryPending=firstFullFrame=false;soundLevel=1;"
                + "cancelSound();assertFullSound(false,0);"
                + "window.bedroomSound=fullSound;if(fullSound&&!window.bedroomUserMuted)"
                + "bedroomVolume(true,entry?" + ENTRY_FADE_MS + ":" + FULL_FADE_IN + ",entry);"
                + "if(nextSound){checkNextSound=true;var selectedGeneration=generation;"
                + "setTimeout(function(){if(full&&!staged&&!switching&&generation===selectedGeneration&&video)"
                + "Bridge.fullNextSound(generation,video.muted,video.volume);},1000);}}"
                + "function soundFraction(now){return Math.min(1,(now-soundStart)/soundDuration);}"
                + "function soundGain(t){return soundFrom+(soundTo-soundFrom)*(soundEase?t*t:t);}"
                + "function currentSoundGain(){return soundHeld>=0?soundGain(soundFraction(soundHeld)):"
                + "soundFrame?soundGain(soundFraction(performance.now())):soundLevel;}"
                + "function resumeSound(){if(soundHeld>=0&&video&&!ad()){var now=performance.now();"
                + "soundStart+=now-soundHeld;soundHeld=-1;soundStep(now);}}"
                + "function soundStep(now){if(!video||ad()){soundFrame=0;soundHeld=now;return;}"
                + "var t=soundFraction(now),gain=soundGain(t);video.volume=gain;"
                + "if(soundTo>0&&video.muted){playerMute(false);video.muted=false;video.volume=gain;}"
                + "if(t<1)soundFrame=nextSoundStep();else{soundFrame=0;"
                + "if(soundTo===0)playerMute(true);video.muted=soundTo===0;}}"
                + "window.bedroomVolume=function(on,ms,ease){"
                + "soundLevel=1;"
                + "fullSound=window.bedroomSound=on;soundDuration=ms||600;soundEase=!!ease;"
                + "quietUntil=on?0:performance.now()+soundDuration+3000;"
                + "cancelSound();"
                + "if(!video||ad())return;"
                + "if(!on&&(video.muted||video.volume===0)){assertFullSound(false,0);return;}"
                + "soundFrom=video.muted?0:video.volume;soundTo=on?soundLevel:0;"
                + "soundStart=performance.now();if(on){if(ease)assertFullSound(true,soundFrom);else playerMute(false);}"
                + "video.volume=soundFrom;video.muted=false;"
                + "soundFrame=nextSoundStep();};"
                + "function nextSoundStep(){return setTimeout(function(){soundStep(performance.now());},16);}"
                + "function tracks(){if(!window.bedroomCC&&video&&video.textTracks)for(var i=0;i<video.textTracks.length;i++){"
                + "var t=video.textTracks[i];if(t.mode!=='disabled')t.mode='disabled';}}"
                + "function state(s){if(switching||staged)return;active=s===1;if(!active)resetWarmup();Bridge.state(generation,s);}"
                + "function bufferedAhead(p){var b=video.buffered,t=video.currentTime;"
                + "for(var i=0;i<b.length;i++)if(b.start(i)<=t&&t<=b.end(i))return b.end(i)-t;"
                + "if(!b.length&&p&&p.getVideoLoadedFraction&&isFinite(video.duration))"
                + "return Math.max(0,p.getVideoLoadedFraction()*video.duration-t)||0;return 0;}"
                + "function liveEvidence(p){if(video.readyState<1)return -1;"
                + "if(!isFinite(video.duration))return 1;"
                + "try{var data=p&&p.getVideoData&&p.getVideoData();"
                + "if(data&&typeof data.isLive==='boolean')return data.isLive?1:0;}catch(e){}return -1;}"
                + "function isLive(){return reportedLive===1||reportedLive===-1&&cachedLive;}"
                + "function fadeTrailerAudio(){if(!trailer||isLive()||!isFinite(video.duration))return;"
                + "var left=(video.duration-video.currentTime)*1000;"
                + "if(trailerAudioFading&&left>1250){trailerAudioFading=false;"
                + "if(!window.bedroomUserMuted)bedroomVolume(true," + FULL_FADE_IN + ");}"
                + "else if(!trailerAudioFading&&left>0&&left<=650&&window.bedroomSound){"
                + "trailerAudioFading=true;bedroomVolume(false,left);}}"
                + "function time(){startPendingSound();resumeSound();qualitySample(false);if(staged||!video||ad()||probe||!active||video.seeking||video.paused"
                + "||!mix&&!trailer&&!full&&!isLive()&&nearEnd(video.currentTime,video.duration))return;fadeTrailerAudio();"
                + "if(directStart){if(!ready){ready=true;Bridge.ready(generation,video.currentTime,(isFinite(video.duration)?video.duration:0));}}"
                + "else warmFrame(video.currentTime,video.duration,bufferedAhead(nextPlayer()));"
                + "var now=Date.now();if(ready&&now-last>=245){last=now;"
                + "Bridge.sample(generation,1,0,video.currentTime,(isFinite(video.duration)?video.duration:0));}}"
                + "var timer=setInterval(time,125);"
                + "window.stopSampling=function(){clearInterval(timer);timer=0;cancelSound();"
                + "clearTimeout(captionTimer);active=false;};"
                + "var firstByte=false;"
                + "function mediaData(){if(!firstByte&&!switching&&!ad()){firstByte=true;Bridge.firstByte(generation);}}"
                + "function progress(){var b=video.buffered;if(b.length)mediaData();if(staged)return;Bridge.sample(generation,3,"
                + "b.length&&video.duration>0?b.end(b.length-1)/video.duration:0,0,0);}"
                + "function metadata(){if(switching||ad())return;"
                + "if(probe&&liveEvidence(nextPlayer())===1)probe=false;else if(probe&&!reportedDuration&&isFinite(video.duration)&&video.duration>0){"
                + "reportedDuration=true;Bridge.highlightDuration(generation,video.duration);}"
                + "if(!video.videoWidth||!video.videoHeight)return;"
                + "video.style.setProperty('object-fit','contain','important');"
                + "if(!staged)Bridge.metadata(generation,video.videoWidth,video.videoHeight);}"
                + "function stagedReady(){if(staged&&!nextStarting&&!nextReady&&video.paused&&!ad()){"
                + "nextReady=true;Bridge.nextReady(true);}}"
                + "function bind(){var v=document.querySelector('video');"
                + "watchPlayerErrors();"
                + "var error=document.querySelector('.ytp-error .ytp-error-content-wrap,.ytp-error-content-wrap-reason');"
                + "if(!reportedError&&error&&error.getClientRects().length){"
                + "var code=error.textContent.match(/(?:^|\\D)(100|101|150|153)(?:\\D|$)/);reportError(code?code[1]:0);}"
                + "if(!v)return;if(v===video){ad();return;}"
                + "if(staged&&video){if(nextStarting){reportError(0);return;}"
                + "nextReady=false;Bridge.nextReady(false);}video=v;"
                + "if(entryPending||firstFullFrame){v.muted=true;v.volume=0;}"
                + "else{v.muted=!window.bedroomSound;v.volume=window.bedroomSound?currentSoundGain():0;}"
                + "ad();state(-1);"
                + "function on(event,fn){v.addEventListener(event,function(){if(v===video)fn();});}"
                + "on('loadedmetadata',metadata);on('loadeddata',mediaData);on('resize',metadata);on('progress',progress);"
                + "if(v.textTracks){v.textTracks.addEventListener('addtrack',tracks);"
                + "v.textTracks.addEventListener('change',tracks);}"
                + "function onPlaying(){if(window.bedroomPreviewCss)window.bedroomPreviewCss(true);"
                + "if(staged){if(ad())return;metadata();"
                + "if(!nextStarting){video.pause();if(nextReady)return;"
                + "if(video.currentTime>0){video.currentTime=0;return;}stagedReady();}"
                + "else if(!nextReported){nextReported=true;"
                + "var reported=false;function firstFrame(){if(reported)return;reported=true;"
                + "Bridge.nextPlaying(video.currentTime,(isFinite(video.duration)?video.duration:0),video.videoWidth,video.videoHeight);}"
                + "if(video.requestVideoFrameCallback){video.requestVideoFrameCallback(firstFrame);setTimeout(firstFrame,60);}"
                + "else firstFrame();}"
                + "return;}"
                + "if(switching){if(ad()||!acceptsNext())return;switching=false;}"
                + "metadata();applyCaptions();if(!active)lastPosition=video.currentTime;state(1);"
                + "startPendingSound();if(directStart)time();}"
                + "on('playing',onPlaying);on('seeking',function(){state(3);});"
                + "on('seeked',function(){if(staged&&!nextStarting){stagedReady();return;}if(full&&!ad()&&v.paused){state(2);"
                + "Bridge.sample(generation,1,0,v.currentTime,(isFinite(v.duration)?v.duration:0));}"
                + "else if(!v.paused&&!v.ended&&v.readyState>=3)onPlaying();});"
                + "on('emptied',function(){state(5);});on('error',function(){reportError(0);});"
                + "on('waiting',function(){state(3);progress();});"
                + "on('volumechange',function(){soundGuard('volumechange');});"
                + "on('pause',function(){if(!video.ended)state(2);});on('ended',function(){if(ad()||probe)return;"
                + "if(full)Bridge.sample(generation,1,0,v.currentTime,(isFinite(v.duration)?v.duration:0));state(0);});"
                + "on('timeupdate',function(){"
                + "if(switching&&!v.paused&&!v.seeking&&v.readyState>=3&&acceptsNext())onPlaying();"
                + "if(checkNextSound&&full&&!staged&&!switching&&active&&!v.paused&&!ad()){"
                + "checkNextSound=false;assertFullSound(fullSound,currentSoundGain());}"
                + "time();});if(v.readyState){metadata();progress();if(v.readyState>=2)mediaData();}"
                + "if(!switching&&(firstFullFrame||entryPending||staged&&!nextReady)&&v.paused){var attempt=v.play();if(attempt)attempt.catch(function(e){"
                + "if(e.name==='NotAllowedError'&&v===video&&firstFullFrame){v.muted=true;v.play().catch(function(){});}});}"
                + "if(!v.paused&&!v.ended&&!v.seeking&&v.readyState>=3)onPlaying();}"
                + "new MutationObserver(bind).observe(document.documentElement,{childList:true,subtree:true,"
                + "attributes:true,attributeFilter:['class','hidden']});bind();applyCaptions();})()", null);
    }

    private void fitYouTubeView() {
        fitYouTubeView(web, youtubeAspect, previewRenderScale);
        applyFraming(web);
        updatePreviewFill();
        updateCoverage();
    }

    private void fitYouTubeView(WebView view, double aspect, float scale) {
        int viewportWidth = getWidth() > 0 ? getWidth() : FULL_RENDER_WIDTH;
        int viewportHeight = getHeight() > 0 ? getHeight() : FULL_RENDER_HEIGHT;
        int width = viewportWidth, height = viewportHeight;
        if (aspect < 1) {
            width = Math.max(1, Math.min(viewportWidth, (int) Math.round(viewportHeight * aspect)));
            height = Math.max(1, Math.min(viewportHeight, (int) Math.round(viewportWidth / aspect)));
        } else if (aspect > viewportWidth / (double) viewportHeight) {
            width = (int) Math.round(viewportHeight * aspect);
        } else {
            height = (int) Math.round(viewportWidth / aspect);
        }
        int renderWidth = Math.max(1, Math.round(width * scale));
        int renderHeight = Math.max(1, Math.round(height * scale));
        LayoutParams lp = (LayoutParams) view.getLayoutParams();
        if (lp.width != renderWidth || lp.height != renderHeight || lp.gravity != Gravity.CENTER) {
            if (fullTransitionAt != 0 && view == web) enterRelayout = true;
            view.setLayoutParams(new LayoutParams(renderWidth, renderHeight, Gravity.CENTER));
        }
        view.setScaleX(1f / scale);
        view.setScaleY(1f / scale);
    }

    private void ytStateChanged(int state) {
        if (state == ytState || (ytState == 0 && startedPlayback)) return;
        if (state < -1 || state > 5 || state == 4) return;
        ytState = state;
        logYouTube("state=" + state);
        if (state != 1 && !startedPlayback) previewEta.resetSamples();
        if (state == 2) playbackPaused = true;
        if (state == 1) {
            markFirstByte();
            markLoadPlaying();
            playbackPaused = false;
            if (!fullYouTube) ytCur = -1; // wait for a fresh sample after a stall or pause
            youtubePlayed = true;
        } else if (state == 0 && (startedPlayback || youtubePlayed)) {
            if (fullYouTube) {
                ytCur = ytDur;
                clearStall();
                fullscreenEnded();
            } else finished("YouTube preview completed");
        } else if (state == 3 || (!fullYouTube && startedPlayback && state != 2)) {
            buffering();
        }
    }

    private void logVisibility(boolean show, String reason) {
        if (webActive) logYouTube(show ? "reveal (" + reason + ")" : "hide(" + reason + ")");
        else logPreview((show ? "reveal: " : "hide: ") + reason);
    }

    private static void logPreview(String event) {
        android.util.Log.i("HomeLauncher", "preview " + event);
    }

    private static void logYouTube(String event) {
        android.util.Log.i("HomeLauncher", "yt " + event);
    }

    private boolean unmuted;
    /** Desired sound state, carried over when the current full-screen video is replaced. */
    private boolean wantSound;

    boolean unmuted() { return unmuted; }

    private final Handler soundDiagnostics = new Handler();
    private boolean fullEntryAudio;
    private int soundEntry;

    void enterSound(boolean youtubeSource) {
        fullEntryAudio = wantSound = unmuted = true;
        final int entry = ++soundEntry;
        final String path = entrySoundPath(youtubeSource);
        maybeStartNativeEntrySound();
        logEntrySound("full enter sound:", path, entry, true);
        soundDiagnostics.postDelayed(new Runnable() {
            @Override public void run() {
                logEntrySound("full enter sound +2s:", entrySoundPath(youtubeSource), entry, false);
            }
        }, 2_000);
        checkAudible("enter", 0);
    }

    // ---- is Android actually outputting our sound? -------------------------------------------
    // A WebView can report video.muted=false / volume=1 while its audio output is suspended (seen after the
    // Up Next second-player handover, 2026-11-19 22:45: silent until a new video loaded). So check the real
    // media stream and, if it's silent when it shouldn't be, nudge the player back into audio.
    private int audibleCheck;

    private void checkAudible(final String cause, final int attempt) {
        final int check = attempt == 0 ? ++audibleCheck : audibleCheck;
        final int generation = token;
        soundDiagnostics.postDelayed(new Runnable() {
            @Override public void run() {
                if (check != audibleCheck || !fullscreen || fullscreenMuted || playbackPaused) return;
                boolean nativePlayer = player != null;
                if (nativePlayer) {
                    if (generation != token || windowPaused || fadingFullNext) return;
                    if (!FullPlayback.nativeAudioReady(startedPlayback || nativeFrame, buffering || trailerSoundFading,
                            nativeIsPlaying())) return;
                } else if (!webActive || web == null) return;
                android.media.AudioManager audio = (android.media.AudioManager)
                        getContext().getSystemService(Context.AUDIO_SERVICE);
                if (audio == null || audio.isMusicActive()) {
                    if (attempt > 0) android.util.Log.i("HomeLauncher", "full audible: restored after " + cause + " step " + attempt);
                    return;
                }
                android.util.Log.w("HomeLauncher", "full audible: silent after " + cause + " — step " + (attempt + 1)
                        + " path=" + (nativePlayer ? "native" : "yt"));
                if (nativePlayer) {
                    if (FullPlayback.retryNativeAudio(attempt)) rampNativeSound(1f, 300);
                    else return;
                } else if (attempt == 0) {
                    web.evaluateJavascript("(function(){var v=document.querySelector('video');if(!v)return;"
                            + "v.muted=false;v.pause();setTimeout(function(){v.play().catch(function(){});},80);})()", null);
                } else if (attempt == 1) {
                    web.onPause();
                    web.onResume();
                    web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){v.muted=false;"
                            + "v.play().catch(function(){});}})()", null);
                } else return;
                checkAudible(cause, attempt + 1);
            }
        }, attempt == 0 ? 1_500 : 1_200);
    }

    private boolean nativeIsPlaying() {
        try { return player.isPlaying(); }
        catch (IllegalStateException ignored) { return false; }
    }

    private String entrySoundPath(boolean youtubeSource) {
        return webActive ? youtubeAudioReady ? "yt" : "staged" : youtubeSource && player == null ? "staged" : "native";
    }

    private void logEntrySound(final String label, final String path, final int entry, boolean startWebFade) {
        if (entry != soundEntry || !fullscreen) {
            android.util.Log.i("HomeLauncher", label + " path=" + path + " ended");
            return;
        }
        if (!webActive || web == null) {
            reportEntrySound(label, path, startedPlayback || nativeFrame, nativeVolume == 0f, nativeVolume);
            return;
        }
        final boolean ready = youtubeAudioReady;
        final WebView source = web;
        String start = startWebFade ? "if(window.bedroomEntrySound)bedroomEntrySound(" + token + ");" : "";
        source.evaluateJavascript("(function(){" + start + "var v=document.querySelector('video');"
                + "return v?[v.muted,v.volume]:[true,0];})()", new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String result) {
                try {
                    org.json.JSONArray state = new org.json.JSONArray(result == null ? "[]" : result);
                    reportEntrySound(label, path, ready, state.optBoolean(0, true), state.optDouble(1, 0));
                } catch (org.json.JSONException ignored) {
                    reportEntrySound(label, path, false, true, 0);
                }
            }
        });
    }

    private static void reportEntrySound(String label, String path, boolean ready, boolean muted, double volume) {
        android.util.Log.i("HomeLauncher", label + " path=" + path + " ready=" + ready
                + " muted=" + muted + " volume=" + volume);
    }

    private void maybeStartNativeEntrySound() {
        if (!fullscreen || !fullEntryAudio || !unmuted || nativeEntryStarted || player == null || buffering
                || playbackPaused || (!nativeFrame && !startedPlayback)) return;
        nativeEntryStarted = true;
        nativeVolume = 0f;
        rampNativeSound(1f, ENTRY_FADE_MS);
    }

    void leaveSound() { applySound(false, 600); }

    private void applySound(boolean on, int duration) {
        wantSound = on;
        unmuted = on;
        fullEntryAudio = false;
        if (!on) fullAudioGapStartedAt = 0;
        if (player != null && (startedPlayback || nativeEntryStarted)) rampNativeSound(on ? 1f : 0f, duration);
        if (!webActive || web == null) return;
        if (!on && duration == 0) {
            web.evaluateJavascript("if(window.bedroomMuteNow)bedroomMuteNow();else{"
                    + "var p=document.getElementById('movie_player'),v=document.querySelector('video');"
                    + "try{if(p&&p.mute)p.mute();}catch(e){}if(v){v.muted=true;v.volume=0;}}", null);
        } else if (fullscreen) {
            web.evaluateJavascript("if(window.bedroomNextSound)bedroomNextSound(" + on + "," + duration + ");", null);
        } else setYouTubeSound(on, duration);
    }

    /** Volume Up during a preview: turn its sound on and let it play to the end. */
    boolean unmute() {
        if (fullscreen || !previewing() || unmuted) return false;
        unmuted = true;
        if (player != null && startedPlayback) {
            rampNativeSound(1f);
        } else if (webActive && startedPlayback) {
            ytUnmute();
        }
        return true;
    }

    private void ytUnmute() {
        if (web == null || !youtubeAudioReady) return;
        setYouTubeSound(true);
    }

    private void setYouTubeSound(boolean on) {
        setYouTubeSound(on, 600);
    }

    private void setYouTubeSound(boolean on, int duration) {
        web.evaluateJavascript("if(window.bedroomVolume)bedroomVolume(" + on + "," + duration + ");", null);
    }

    private float nativeVolume, soundFrom, soundTarget;
    private boolean nativeEntryStarted;
    private long soundStart;
    private int soundDuration;
    private final Runnable nativeSound = new Runnable() {
        @Override public void run() {
            if (player == null) return;
            float fraction = soundDuration == 0 ? 1f : Math.min(1f, (android.os.SystemClock.uptimeMillis() - soundStart) / (float) soundDuration);
            float gain = soundDuration == ENTRY_FADE_MS ? fraction * fraction : fraction;
            nativeVolume = soundFrom + (soundTarget - soundFrom) * gain;
            try { player.setVolume(nativeVolume, nativeVolume); }
            catch (IllegalStateException ignored) { return; }
            if (fraction < 1f) h.postDelayed(this, 16);
        }
    };

    private void rampNativeSound(float target) {
        rampNativeSound(target, 600);
    }

    private void rampNativeSound(float target, int duration) {
        soundDuration = duration;
        h.removeCallbacks(nativeSound);
        soundFrom = nativeVolume;
        soundTarget = target;
        soundStart = android.os.SystemClock.uptimeMillis();
        nativeSound.run();
    }

    /** Back to the dock: quiet again. */
    void mute() {
        if (!unmuted) return;
        unmuted = false;
        if (player != null) rampNativeSound(0f);
        else if (web != null) setYouTubeSound(false);
    }

    boolean previewing() { return pendingVideo != null || player != null || webActive; }

    private boolean webActive;

    void stopPreview(String reason) {
        previewAttempt = null;
        fullAudioGapStartedAt = 0;
        discardNextPlayers();
        boolean keepDockWeb = webActive && !fullscreen && !trailerHandoff;
        if (keepDockWeb) pauseYouTube(web);
        stop(reason, keepDockWeb);
        if (keepDockWeb && web != null) {
            web.setVisibility(View.INVISIBLE);
            web.loadUrl("about:blank");
        }
    }

    void destroyPreviewWebView() {
        if (webActive) stopPreview("hidden WebView teardown");
        if (web == null) return;
        releaseWebView(web);
    }

    private void releaseWebView(WebView preview) {
        if (web == preview) web = null;
        removeView(preview);
        preview.onPause();
        preview.stopLoading();
        preview.removeAllViews();
        preview.destroy();
    }

    private static void pauseYouTube(WebView preview) {
        preview.evaluateJavascript("if(window.stopSampling)stopSampling();"
                + "if(window.player&&player.pauseVideo){player.mute();player.pauseVideo();}"
                + "var v=document.querySelector('video');if(v){v.muted=true;v.pause();}", null);
    }

    void stopPreviewImmediately(String reason) {
        stopPreview(reason);
        destroyPreviewWebView();
    }

    private void stop(String reason) { stop(reason, false); }

    private void stop(String reason, boolean keepWebView) { stop(reason, keepWebView, false); }

    private void stop(String reason, boolean keepWebView, boolean keepSurface) {
        h.removeCallbacks(nativeSound);
        trailerSoundFading = false;
        nativeVolume = 0f;
        nativeEntryStarted = false;
        fullNextPlayback = false;
        subtitleTrack = -1;
        clearNativeCaption();
        playbackPaused = false;
        boolean active = previewing();
        token++;
        h.removeCallbacksAndMessages(null);
        final MediaPlayer oldPlayer = player;
        final WebView oldWeb = webActive ? web : null;
        boolean ending = active || previewState != PillSlotState.Preview.INACTIVE;
        if (ending) logPreview("stop: " + reason);
        logLoadPhases(-1);
        if (raisedPreview != null) logVisibility(false, reason);
        lowerPreview();
        videoShowing(false);
        pendingVideo = null;
        clearStall();
        playing = startedPlayback = false;
        nativePreviewUrl = null;
        nativeSeekPending = nativeFrame = nativeWaitExpired = false;
        unmuted = false;
        player = null;
        webActive = false;
        if (oldPlayer != null) oldPlayer.release();
        if (!keepSurface && video.getVisibility() == View.VISIBLE) {
            video.setVisibility(View.INVISIBLE);
            videoWidth = videoHeight = 0;
            video.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        }
        if (oldWeb != null && !keepWebView) releaseWebView(oldWeb);
        if (active) Workers.preview(false);
        if (ending && videoListener != null) videoListener.onPreviewEnded();
        if (ending) previewState(PillSlotState.Preview.INACTIVE);
    }
}
