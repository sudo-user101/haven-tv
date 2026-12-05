package com.homeswitch.launcher;

import com.homeswitch.performance.SwitchFrames;

import android.view.Window;

import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.Motion;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Path;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.View;

import com.homeswitch.motion.KeyMomentum;
import com.homeswitch.motion.Spring;

import com.homeswitch.apps.AppsPress;

import java.util.Collections;
import java.util.List;

final class AppsOrbit extends View {
    static final class App {
        final String pkg, label;
        final Intent intent;
        final Spring scale = new Spring(1);
        final Spring tiltX = new Spring(0), tiltY = new Spring(0);
        String shortLabel;
        int stagger;
        float emphasis, fromEmphasis, toEmphasis, targetScale = 1;

        App(String pkg, String label, Intent intent) {
            this.pkg = pkg;
            this.label = label;
            this.intent = intent;
        }
    }

    interface Host {
        void load(AppsOrbit view);
        boolean launch(Intent intent);
        void closed(AppsOrbit view);
        default void backgroundProgress(float progress) {}
    }

    private final Host host;
    private final boolean reduced;
    private final boolean launchFromHome;
    private float homeLaunchProgress, homeLaunchScale = 1f;
    private final float dp;
    private int raster;
    private float radius;
    private Bitmap glass, shadow, placeholder;
    private final Paint dim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private static final class Artwork {
        final Bitmap base, foreground, composite, soft;

        Artwork(Bitmap base, Bitmap foreground, Bitmap composite, Bitmap soft) {
            this.base = base;
            this.foreground = foreground;
            this.composite = composite;
            this.soft = soft;
        }

        int bytes() {
            return base.getAllocationByteCount() + composite.getAllocationByteCount() + soft.getAllocationByteCount()
                    + (foreground == null ? 0 : foreground.getAllocationByteCount());
        }
    }

    private final LruCache<String, Artwork> plates = new LruCache<String, Artwork>(6 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Artwork artwork) { return artwork.bytes(); }
    };
    private List<App> apps = Collections.emptyList();
    private Honeycomb grid = new Honeycomb(0, 0, 0);
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean completionPosted;
    private final Runnable finish = new Runnable() {
        @Override public void run() { host.closed(AppsOrbit.this); }
    };
    private final Runnable launchApp = new Runnable() {
        @Override public void run() {
            if (released || closing || launchIntent == null) return;
            Intent intent = launchIntent;
            launchIntent = null;
            if (host.launch(intent)) host.closed(AppsOrbit.this);
            else { launched = 0; completionPosted = false; invalidate(); }
        }
    };
    private final Paint noticeBackground = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String noticeText;
    private final Runnable clearNotice = new Runnable() {
        @Override public void run() {
            noticeText = null;
            invalidate();
        }
    };

    void notice(String message) {
        noticeText = message;
        removeCallbacks(clearNotice);
        postDelayed(clearNotice, 2_400);
        invalidate();
    }

    private final Runnable logShown = new Runnable() {
        @Override public void run() {
            android.util.Log.i("HomeLauncher", "apps overlay shown n=" + apps.size() + " visible=" + drawn
                    + " iconCacheBytes=" + plates.size());
        }
    };

    private volatile boolean released;
    static final java.util.concurrent.ExecutorService ARTWORK =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private boolean catalogReady, loading, closing, pressed, loggedShown, loggedLayout;
    private int drawn;

    int drawnIcons() { return drawn; }
    private long visibleSince = -1;
    private int focus;
    private long opened, gridOpened, closed, lastFrame, focusChanged, settling, parallaxUntil, launched;
    private float closeDim, labelBaseline;
    private Intent launchIntent;

    AppsOrbit(Context context, Host host) {
        this(context, host, false);
    }

    AppsOrbit(Context context, Host host, boolean launchFromHome) {
        super(context);
        this.launchFromHome = launchFromHome;
        this.host = host;
        reduced = MorphText.reduced(context);
        dp = getResources().getDisplayMetrics().density;
        label.setTypeface(Typeface.createFromAsset(context.getAssets(), "fonts/Inter-Medium.ttf"));
        label.setTextAlign(Paint.Align.CENTER);
        label.setColor(Color.WHITE);
        setFocusableInTouchMode(true);
    }

    private SwitchFrames frames;
    private float drawnShade = -1;

    void open(Window window) {
        frames = new SwitchFrames(window);
        frames.mark("All Apps open");
        opened = SystemClock.uptimeMillis();
        invalidate();
        requestFocus();
        host.load(this);
    }

    void showApps(List<App> result) {
        if (released || closing) return;
        apps = result;
        catalogReady = true;
        updateGrid(getWidth(), getHeight());
        targetFocus(0);
        if (getWidth() > 0 && getHeight() > 0 && !loadPlates()) startGrid();
        invalidate();
    }

    private void startGrid() {
        if (gridOpened != 0) return;
        gridOpened = SystemClock.uptimeMillis();
        frames.mark("All Apps grid entry");
    }

    private boolean loadPlates() {
        if (released || closing || loading || apps.isEmpty() || getWidth() == 0 || getHeight() == 0) return false;
        final List<App> wanted = new java.util.ArrayList<>();
        for (App app : apps) {
            if (plates.get(app.pkg) == null) wanted.add(app);
        }
        if (wanted.isEmpty()) return false;
        loading = true;
        final Bitmap plateGlass = glass, fallback = placeholder;
        ARTWORK.execute(new Runnable() {
            @Override public void run() {
                PackageManager pm = getContext().getPackageManager();
                for (App app : wanted) {
                    if (released) return;
                    Artwork plate;
                    try {
                        plate = renderArtwork(pm, app.pkg, plateGlass);
                    } catch (RuntimeException e) {
                        android.util.Log.w("HomeLauncher", "Could not rasterize icon for " + app.pkg, e);
                        plate = new Artwork(fallback, null, fallback, fallback);
                    }
                    synchronized (plates) {
                        if (released) return;
                        plates.put(app.pkg, plate);
                    }
                }
                main.post(new Runnable() {
                    @Override public void run() {
                        if (released) return;
                        loading = false;
                        if (!closing) startGrid();
                        invalidate();
                    }
                });
            }
        });
        return true;
    }

    private Artwork renderArtwork(PackageManager pm, String pkg, Bitmap plateGlass) {
        Drawable icon;
        try { icon = pm.getApplicationIcon(pkg); }
        catch (PackageManager.NameNotFoundException e) { icon = pm.getDefaultActivityIcon(); }
        AdaptiveIconDrawable adaptive = icon instanceof AdaptiveIconDrawable ? (AdaptiveIconDrawable) icon : null;
        Bitmap base = bitmap(raster);
        drawCover(new Canvas(base), adaptive == null ? icon : adaptive.getBackground(), raster);
        Bitmap foreground = adaptive == null ? null : bitmap(raster);
        if (foreground != null) drawCover(new Canvas(foreground), adaptive.getForeground(), raster);
        Bitmap composite = bitmap(raster);
        Canvas canvas = new Canvas(composite);
        Paint filter = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        // Mask once in software; the steady-state draw uses a single icon texture.
        float half = raster / 2f;
        canvas.drawCircle(half, half, half * .96f, filter);
        filter.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN));
        float overscan = raster * 4f / Honeycomb.MAX_DIAMETER;
        RectF full = new RectF(-overscan, -overscan, raster + overscan, raster + overscan);
        if (foreground == null) canvas.drawBitmap(base, null, full, filter);
        else canvas.drawBitmap(base, 0, 0, filter);
        filter.setXfermode(null);
        if (foreground != null) {
            Path circle = new Path();
            circle.addCircle(half, half, half * .96f, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(circle);
            canvas.drawBitmap(foreground, null, full, filter);
            canvas.restore();
        }
        canvas.drawBitmap(plateGlass, 0, 0, filter);
        Bitmap soft = bitmap(Math.min(raster, 32));
        new Canvas(soft).drawBitmap(composite, null,
                new RectF(0, 0, soft.getWidth(), soft.getHeight()), filter);
        return new Artwork(base, foreground, composite, soft);
    }

    private static Bitmap bitmap(int size) {
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        bitmap.setDensity(Bitmap.DENSITY_NONE);
        return bitmap;
    }

    private static void drawCover(Canvas canvas, Drawable drawable, int size) {
        if (drawable == null) return;
        int width = Math.max(1, drawable.getIntrinsicWidth());
        int height = Math.max(1, drawable.getIntrinsicHeight());
        float scale = size / (float) Math.min(width, height);
        int w = Math.round(width * scale), h = Math.round(height * scale);
        int x = (size - w) / 2, y = (size - h) / 2;
        if (drawable instanceof android.graphics.drawable.BitmapDrawable) {
            Bitmap source = ((android.graphics.drawable.BitmapDrawable) drawable).getBitmap();
            if (source != null && source.getConfig() == Bitmap.Config.HARDWARE) {
                Bitmap software = source.copy(Bitmap.Config.ARGB_8888, false);
                if (software == null) throw new IllegalStateException("Could not copy app icon");
                canvas.drawBitmap(software, null, new Rect(x, y, x + w, y + h), new Paint(Paint.FILTER_BITMAP_FLAG));
                return;
            }
        }
        drawable.setBounds(x, y, x + w, y + h);
        drawable.draw(canvas);
    }

    private Bitmap renderShadow() {
        Bitmap result = bitmap(raster * 3 / 2);
        Canvas canvas = new Canvas(result);
        Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
        shade.setColor(0x59000000);
        shade.setMaskFilter(new BlurMaskFilter(raster * 14f / Honeycomb.MAX_DIAMETER, BlurMaskFilter.Blur.NORMAL));
        canvas.drawCircle(result.getWidth() / 2f, result.getHeight() / 2f, raster * .48f, shade);
        return result;
    }

    private Bitmap renderGlass() {
        Bitmap result = bitmap(raster);
        Canvas canvas = new Canvas(result);
        float half = raster / 2f;
        Path circle = new Path();
        circle.addCircle(half, half, half * .96f, Path.Direction.CW);
        Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        canvas.save();
        canvas.clipPath(circle);
        sheen.setShader(new LinearGradient(0, 0, 0, raster * .45f,
                0x52ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
        canvas.drawOval(0, -raster * .11f, raster, raster * .45f, sheen);
        sheen.setShader(new LinearGradient(0, raster * .8f, 0, raster,
                0x00000000, 0x2e000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, raster * .8f, raster, raster, sheen);
        canvas.restore();
        sheen.setShader(new LinearGradient(0, 0, 0, raster,
                0x8cffffff, 0x1affffff, Shader.TileMode.CLAMP));
        sheen.setStyle(Paint.Style.STROKE);
        sheen.setStrokeWidth(raster * 1.2f / Honeycomb.MAX_DIAMETER);
        canvas.drawCircle(half, half, half * .96f - sheen.getStrokeWidth() / 2, sheen);
        return result;
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        updateGrid(w, h);
        if (catalogReady) {
            targetFocus(0);
            if (!loading && !loadPlates()) startGrid();
        }
    }

    private void updateGrid(int width, int height) {
        grid = new Honeycomb(apps.size(), width / dp, height / dp);
        if (width <= 0 || height <= 0 || apps.isEmpty()) return;
        radius = grid.diameter * dp / 2;
        clip.rewind();
        clip.addCircle(0, 0, radius * .96f, Path.Direction.CW);
        glow.setShader(new RadialGradient(0, 0, radius * 1.14f,
                new int[]{0x00ffffff, 0x6affffff, 0x00ffffff},
                new float[]{.78f, .88f, 1}, Shader.TileMode.CLAMP));
        // Keep every icon in this window within the cache, including adaptive icon layers.
        if (raster == 0) {
            int pixelsPerIcon = plates.maxSize() / apps.size() / 16;
            raster = Math.max(2, Math.min(128, Math.min(Math.round(2 * radius), (int) Math.sqrt(pixelsPerIcon))));
            glass = renderGlass();
            placeholder = bitmap(raster);
            Canvas fallback = new Canvas(placeholder);
            Path inset = new Path();
            inset.addCircle(raster / 2f, raster / 2f, raster * .48f, Path.Direction.CW);
            fallback.clipPath(inset);
            drawCover(fallback, getContext().getPackageManager().getDefaultActivityIcon(), raster);
            fallback.drawBitmap(glass, 0, 0, null);
            shadow = renderShadow();
        }
        label.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
        float lineHeight = label.descent() - label.ascent();
        float maxHeight = grid.labelHeight * dp;
        if (lineHeight > maxHeight) label.setTextSize(label.getTextSize() * maxHeight / lineHeight);
        labelBaseline = (maxHeight - label.ascent() - label.descent()) / 2;
        for (App app : apps) {
            app.shortLabel = TextUtils.ellipsize(app.label.replace('\n', ' '), label, grid.labelWidth * dp,
                    TextUtils.TruncateAt.END).toString();
        }
        if (!loggedLayout) {
            loggedLayout = true;
            float focusedRadius = grid.diameter * Honeycomb.FOCUS_SCALE / 2;
            float halfWidth = (grid.columns - 1) * grid.pitch / 2 + Math.max(grid.labelWidth / 2, focusedRadius);
            float top = grid.y(0) - focusedRadius;
            float bottom = grid.y(apps.size() - 1) + focusedRadius + grid.labelGap + grid.labelHeight;
            android.util.Log.i("HomeLauncher", "apps grid window=" + width + "x" + height + "px density=" + dp
                    + " D=" + grid.diameter + "dp pitch=" + grid.pitch + "x" + grid.rowPitch
                    + "dp rows=" + grid.rows + " cols=" + grid.columns
                    + " bounds=[" + (width / (2 * dp) - halfWidth) + ","
                    + (height / (2 * dp) + top) + "," + (width / (2 * dp) + halfWidth) + ","
                    + (height / (2 * dp) + bottom) + "]dp");
        }
    }

    private void targetFocus(long held) {
        int duration = KeyMomentum.settle(held, reduced);
        int nearest = 0;
        float cutoff = 0;
        int reach = grid.columns * 2;
        // Find the four closest circles, preserving the stable ordering of ties.
        for (int pass = 0; !reduced && pass < 4 && pass < apps.size() - 1; pass++) {
            float best = Float.POSITIVE_INFINITY;
            for (int i = Math.max(0, focus - reach); i < Math.min(apps.size(), focus + reach + 1); i++) {
                if (i == focus) continue;
                float distance = distance(i) + i * .001f;
                if (distance > cutoff && distance < best) { best = distance; nearest = i; }
            }
            cutoff = distance(nearest) + nearest * .001f;
        }
        for (int i = 0; i < apps.size(); i++) {
            App app = apps.get(i);
            boolean active = i == focus;
            float scale = active && !reduced ? Honeycomb.FOCUS_SCALE : !reduced && distance(i) + i * .001f <= cutoff ? Honeycomb.NEIGHBOUR_SCALE : 1f;
            if (app.scale.position() != scale || app.targetScale != scale) {
                app.scale.target(scale, Spring.FOCUS_DAMPING, duration);
                app.targetScale = scale;
            }

            app.stagger = Math.min(220, Math.round(.42f * (float) Math.hypot(grid.x(i),
                    grid.y(i))));
            app.fromEmphasis = app.emphasis;
            app.toEmphasis = active ? 1 : 0;
        }
        if (gridOpened != 0) frames.mark("All Apps focus");
        focusChanged = SystemClock.uptimeMillis();
        settling = focusChanged + duration;
    }

    private float distance(int i) {
        float x = grid.x(i) - grid.x(focus), y = grid.y(i) - grid.y(focus);
        return (x * x + y * y) / 1000;
    }

    boolean key(KeyEvent event) {
        int key = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (key == KeyEvent.KEYCODE_BACK) {
            if (down && event.getRepeatCount() == 0) close();
            return true;
        }
        if (closing || launched != 0) return true;
        if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER || key == KeyEvent.KEYCODE_BUTTON_A) {
            if (apps.isEmpty() || gridOpened == 0) return true;
            if (down) {
                pressed = true;
            } else if (pressed) {
                pressed = false;
                if (!event.isCanceled()) {
                    launched = SystemClock.uptimeMillis();
                    launchIntent = apps.get(focus).intent;
                    if (launchFromHome) {
                        Intent intent = launchIntent;
                        launchIntent = null;
                        if (!host.launch(intent)) launched = 0;
                        else if (reduced) host.closed(this);
                    }
                }
            }
            invalidate();
            return true;
        }
        int dx = key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
        int dy = key == KeyEvent.KEYCODE_DPAD_UP ? -1 : key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
        if (down && (dx != 0 || dy != 0) && !apps.isEmpty()) {
            long held = event.getEventTime() - event.getDownTime();
            int next = focus;
            int steps = KeyMomentum.steps(event.getRepeatCount(), held, reduced);
            for (int i = 0; i < steps; i++) next = grid.next(next, dx, dy);
            if (focus != next) {
                pressed = false;
                focus = next;
                FrameDebug.mark(FrameDebug.FOCUS);
                targetFocus(held);
                invalidate();
            }
            if (!reduced) {
                parallaxUntil = SystemClock.uptimeMillis() + Spring.FOCUS;
                App active = apps.get(focus);
                active.tiltX.target(-dx, Spring.FOCUS_DAMPING, Spring.FOCUS);
                active.tiltX.finish();
                active.tiltY.target(-dy, Spring.FOCUS_DAMPING, Spring.FOCUS);
                active.tiltY.finish();
                active.tiltX.target(0, Spring.FOCUS_DAMPING, Spring.FOCUS);
                active.tiltY.target(0, Spring.FOCUS_DAMPING, Spring.FOCUS);
                invalidate();
            }
        }
        return dx != 0 || dy != 0;
    }

    static AppsPress.Action buttonAction(String branch, Intent request, AppsOrbit view) {
        AppsPress.Action action = AppsPress.action(view != null, view == null ? -1 : view.visibleSince(),
                request.getLongExtra(AppsPress.TIME, -1));
        android.util.Log.i("HomeLauncher", "All Apps source=" + request.getStringExtra(AppsPress.SOURCE)
                + " id=" + request.getStringExtra(AppsPress.ID) + " branch=" + branch + " action=" + action.logName
                + " apps overlay shown n=" + (view == null ? 0 : view.apps.size())
                + " visible=" + (view == null || view.visibleSince() < 0 ? 0 : view.drawn));
        return action;
    }

    private long visibleSince() {
        return closing || released || launched != 0 ? -1 : visibleSince;
    }

    void close() {
        if (closing || released) return;
        FrameDebug.mark(FrameDebug.APPS_CLOSE);
        frames.mark("All Apps close");
        removeCallbacks(launchApp);
        completionPosted = false;
        closed = SystemClock.uptimeMillis();
        closeDim = backgroundProgress(closed);
        closing = true;
        invalidate();
    }

    void release() {
        released = true;
        if (frames != null) frames.stop();
        removeCallbacks(finish);
        removeCallbacks(launchApp);
        removeCallbacks(clearNotice);
        removeCallbacks(logShown);
        synchronized (plates) { plates.evictAll(); }
        glass = shadow = placeholder = null;
        glow.setShader(null);
        apps = Collections.emptyList();
        launchIntent = null;
    }

    private static float fraction(long elapsed, int duration) {
        if (duration <= 0) return elapsed < 0 ? 0 : 1;
        return Math.max(0, Math.min(1f, elapsed / (float) duration));
    }

    private static float sheet(float t) {
        if (t >= 1) return 1;
        double time = 7 * t;
        return (float) (1 - (1 + time) * Math.exp(-time));
    }

    private int closeDuration() { return reduced ? Motion.REDUCED : 250; }

    private float backgroundProgress(long now) {
        float t = closing ? fraction(now - closed, closeDuration())
                : fraction(now - opened, reduced ? Motion.REDUCED : Motion.FADE);
        float progress = reduced ? t : sheet(t);
        return closing ? closeDim * (1f - progress) : progress;
    }

    @Override protected void onDraw(Canvas canvas) {
        if (released) return;
        long now = SystemClock.uptimeMillis();
        int closeDuration = closeDuration();
        if (closing && now - closed >= closeDuration) {
            postCompletion(finish);
            return;
        }
        if (!launchFromHome && !closing && launched != 0 && now - launched >= (reduced ? Motion.REDUCED : 210)) {
            postCompletion(launchApp);
            return;
        }
        float step = lastFrame == 0 ? 16 : now - lastFrame;
        lastFrame = now;
        boolean moving = now < settling;
        boolean tilting = now < parallaxUntil;
        float shade = backgroundProgress(now);
        if (launchFromHome) {
            if (drawnShade != shade) {
                drawnShade = shade;
                host.backgroundProgress(shade);
                dim.setAlpha(Math.round(153 * shade));
            }
            canvas.drawRect(0, 0, getWidth(), getHeight(), dim);
        }
        if (gridOpened != 0) {
            drawn = 0;
            float emphasis = fraction(now - focusChanged, (int) (settling - focusChanged));
            for (int i = 0; i < apps.size(); i++) {
                App app = apps.get(i);
                if (!reduced) {
                    if (app.scale.position() != app.targetScale) update(app.scale, moving, step);
                    if (app.tiltX.position() != 0) update(app.tiltX, tilting, step);
                    if (app.tiltY.position() != 0) update(app.tiltY, tilting, step);
                }
                app.emphasis = app.fromEmphasis + emphasis * (app.toEmphasis - app.fromEmphasis);
                if (i != focus) drawApp(canvas, i, now, closeDuration);
            }
            if (!apps.isEmpty()) drawApp(canvas, focus, now, closeDuration);
            if (!loggedShown && !closing && shade == 1 && !loading && now - gridOpened >= (reduced ? Motion.REDUCED : Spring.SHEET + 220)) {
                loggedShown = true;
                visibleSince = SystemClock.elapsedRealtime();
                post(logShown);
            }
        }
        if (noticeText != null && !closing) {
            float mid = getWidth() / 2f, y = getHeight() - 34 * dp;
            float half = label.measureText(noticeText) / 2 + 16 * dp;
            noticeBackground.setColor(0xed24262b);
            canvas.drawRoundRect(mid - half, y - 16 * dp, mid + half, y + 16 * dp, 16 * dp, 16 * dp, noticeBackground);
            canvas.drawText(noticeText, mid, y - (label.ascent() + label.descent()) / 2, label);
        }
        if (moving || tilting || closing || (!launchFromHome && launched != 0) || shade < 1
                || (gridOpened != 0 && now - gridOpened < (reduced ? Motion.REDUCED : Spring.SHEET + 220))) {
            postInvalidateOnAnimation();
        } else lastFrame = 0;
    }

    private void postCompletion(Runnable action) {
        if (completionPosted) return;
        completionPosted = true;
        post(action);
    }

    void setLaunchProgress(float progress, float rootScale) {
        homeLaunchProgress = progress;
        homeLaunchScale = rootScale;
        invalidate();
    }

    private static void update(Spring spring, boolean moving, float dt) {
        if (moving) spring.advance(dt);
        else spring.finish();
    }

    private void drawApp(Canvas canvas, int i, long now, int closeDuration) {
        App app = apps.get(i);
        float y = grid.y(i) * dp;
        float age = fraction(now - gridOpened - (reduced ? 0 : app.stagger), reduced ? Motion.REDUCED : Spring.SHEET);
        float travel = reduced ? 1 : sheet(age);
        float alpha = Math.min(1, age * (reduced ? 1 : 5));
        if (closing) {
            float out = fraction(now - closed, closeDuration);
            if (!reduced) travel *= 1 - sheet(out);
            alpha *= 1 - out;
        }
        boolean active = i == focus;
        float scale = Math.min(Honeycomb.FOCUS_SCALE, (float) app.scale.position());
        if (!reduced) scale *= .85f + .15f * travel;
        if (active && pressed && !reduced) scale *= .96f;
        if (launched != 0 && launchFromHome) {
            if (active) scale *= (1f + .12f * homeLaunchProgress) / homeLaunchScale;
        } else if (launched != 0) {
            float exit = fraction(now - launched, reduced ? Motion.REDUCED : 210);
            if (active && !reduced) scale *= .96f + .29f * sheet(exit);
            alpha *= 1 - exit;
        }
        if (alpha <= 0) return;
        float centerX = getWidth() / 2f + grid.x(i) * dp;
        float centerY = getHeight() / 2f + y;
        float drawRadius = radius * scale;
        float shadowRadius = drawRadius * 1.6f;
        float labelTop = centerY + drawRadius + grid.labelGap * dp;
        boolean labelVisible = labelTop >= 0 && labelTop + grid.labelHeight * dp <= getHeight();
        if (!labelVisible && (centerY + shadowRadius + 7 * dp < 0 || centerY - shadowRadius > getHeight())) return;
        Artwork plate = plates.get(app.pkg);
        canvas.save();
        canvas.translate(centerX, centerY);
        canvas.scale(scale, scale);
        float depth = app.emphasis;
        float shadowEdge = radius * (1.5f + .10f * depth);
        bounds.set(-shadowEdge, 6 * dp - shadowEdge, shadowEdge, 6 * dp + shadowEdge);
        paint.setAlpha((int) (255 * alpha));
        canvas.drawBitmap(shadow, null, bounds, paint);
        if (depth > 0) {
            glow.setAlpha((int) (255 * alpha * depth));
            canvas.drawCircle(0, 0, radius * 1.14f, glow);
        }
        float x = (float) app.tiltX.position(), z = (float) app.tiltY.position();
        if (plate == null) {
            drawBitmap(canvas, placeholder, radius, 0, 0);
        } else if (age < .12f && !reduced) {
            drawBitmap(canvas, plate.soft, radius, 0, 0);
        } else if (Math.abs(x) + Math.abs(z) < .01f) {
            drawBitmap(canvas, plate.composite, radius, 0, 0);
        } else {
            canvas.save();
            canvas.clipPath(clip);
            if (plate.foreground != null) {
                drawBitmap(canvas, plate.base, radius, 0, 0);
                drawBitmap(canvas, plate.foreground, radius + 4 * dp, x * 4 * dp, z * 4 * dp);
            } else {
                drawBitmap(canvas, plate.base, radius + 4 * dp, x * 4 * dp, z * 4 * dp);
            }
            canvas.restore();
            drawBitmap(canvas, glass, radius, x * 1.5f * dp, z * 1.5f * dp);
        }
        canvas.restore();
        if (plate != null && centerY + drawRadius > 0 && centerY - drawRadius < getHeight()) drawn++;

        label.setAlpha((int) (255 * alpha * (.55f + .45f * depth)));
        if (labelVisible) {
            float labelY = labelTop + labelBaseline;
            canvas.drawText(app.shortLabel, centerX, labelY, label);
        }
    }

    private void drawBitmap(Canvas canvas, Bitmap bitmap, float edge, float x, float y) {
        bounds.set(x - edge, y - edge, x + edge, y + edge);
        canvas.drawBitmap(bitmap, null, bounds, paint);
    }
}
