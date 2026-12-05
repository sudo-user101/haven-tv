package com.homeswitch.launcher;

import com.homeswitch.ui.Avatar;
import com.homeswitch.ui.Glyph;
import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.Motion;

import android.app.ActivityManager;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Settings, laid out like Apple TV: a large icon on the left for whatever is selected,
 * a calm list on the right, focused row lifts and turns white. Pages stack; Back pops.
 * Choices open their own list with a ✓ (never cycle blindly); questions and text entry
 * use an in-app sheet instead of Android's dialogs.
 */
public class SettingsActivity extends Activity {

    // ---- model ---------------------------------------------------------------------------

    interface Val { String get(); }
    interface Maker { Page make(); }
    interface Pick { void set(String key); }

    static final class Row {
        final String title;
        Val value;
        TextView valueView;
        Runnable action;
        Maker sub;
        boolean more;        // shows a chevron: opens a page, a list of choices or Android's own settings
        boolean header;      // section label (or a plain gap when the title is empty); never focused
        String artPackage;
        Drawable art;        // big picture on the left while focused (defaults to the page icon)
        String about;        // caption under the picture while focused
        Row(String title) { this.title = title; }
    }

    static final class Page {
        final String title;
        final Drawable icon;
        String about;
        int initialFocus, columns = 1;
        final List<Row> rows = new ArrayList<>();
        Page(String title, Drawable icon) { this.title = title; this.icon = icon; }
        Row add(String title) { Row r = new Row(title); rows.add(r); return r; }
        void section(String title) { add(title).header = true; }
    }

    private final ArrayDeque<Maker> stack = new ArrayDeque<>();
    private final ArrayDeque<Integer> focusStack = new ArrayDeque<>();
    private Page page;
    private FeedbackPage feedbackPage;
    private View beforeFeedback;
    private Feeds feeds;
    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile Link linkWorker;
    private int linkFocus;
    private boolean picking;         // a choice was just made; its page closes by itself
    private int moving = -1;         // Arrange Dock: index being moved

    private enum Weight {
        REGULAR("Regular", "sans-serif"),
        MEDIUM("Medium", "sans-serif-medium"),
        SEMIBOLD("SemiBold", "sans-serif-medium");

        final String asset, fallback;
        Typeface typeface;

        Weight(String asset, String fallback) {
            this.asset = "fonts/Inter-" + asset + ".ttf";
            this.fallback = fallback;
        }
    }

    private static final int PANEL_COLOR = 0x12FFFFFF;
    private static final int FOCUS_COLOR = 0xFFF5F5F7;
    private static final int CAPTION_COLOR = 0x9EFFFFFF;
    private static final android.view.animation.Interpolator FOCUS_EASE =
            new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
    private final com.homeswitch.motion.Motion.Driver rowScroll = new com.homeswitch.motion.Motion.Driver(0, 1) {
        @Override protected void apply(float value) {
            if (scroll != null) scroll.scrollTo(0, Math.round(value));
        }
    };
    private boolean fastFocus;
    private final java.util.concurrent.ExecutorService artworkWorker = Workers.IO;
    private final android.util.LruCache<String, java.util.Optional<Drawable>> artwork = new android.util.LruCache<>(16);
    private Map<String, String> appLabels = new java.util.HashMap<>();
    private Map<String, String> installedApps = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, String> serviceKeys = new java.util.HashMap<>();
    private boolean youtubeConfigured;
    private String appVersion = "…", storageInfo = "…";
    private Row requestedArt;
    private boolean loadingArt;

    // ---- views ---------------------------------------------------------------------------

    private FrameLayout root;
    private TextView heading, caption, notice;
    private ImageView picture, previousPicture;
    private boolean destroyed;
    private final Rect focusBounds = new Rect();
    private LinearLayout list;
    private ScrollView scroll;
    private FrameLayout sheet;              // open question / text entry, drawn over everything
    private View beforeSheet;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setBackgroundDrawable(null);
        feeds = Feeds.get(this);
        root = new FrameLayout(this);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF16161A, 0xFF050506}));

        heading = label("", 30, Color.WHITE, Weight.SEMIBOLD);
        heading.setLetterSpacing(-0.01f);
        heading.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        hl.topMargin = dp(34);
        root.addView(heading, hl);

        LinearLayout panes = new LinearLayout(this);
        panes.setOrientation(LinearLayout.HORIZONTAL);

        FrameLayout left = new FrameLayout(this);
        LinearLayout art = new LinearLayout(this);
        art.setOrientation(LinearLayout.VERTICAL);
        art.setGravity(Gravity.CENTER);
        FrameLayout pictures = new FrameLayout(this);
        pictures.addView(new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
                if (w > 0 && h > 0) paint.setShader(new RadialGradient(w / 2f, h / 2f,
                        Math.min(w, h) / 2f, 0x0AFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            }

            @Override protected void onDraw(Canvas canvas) {
                canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
            }
        }, new FrameLayout.LayoutParams(-1, -1));
        picture = new ImageView(this);
        picture.forceHasOverlappingRendering(false);
        previousPicture = new ImageView(this);
        previousPicture.forceHasOverlappingRendering(false);
        picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previousPicture.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pictures.addView(previousPicture, new FrameLayout.LayoutParams(-1, -1));
        pictures.addView(picture, new FrameLayout.LayoutParams(-1, -1));
        art.addView(pictures, new LinearLayout.LayoutParams(dp(260), dp(230)));

        View shadow = new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                paint.setShader(new RadialGradient(0, 0, 1, 0x73000000, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            }

            @Override protected void onDraw(Canvas canvas) {
                canvas.save();
                canvas.translate(getWidth() / 2f, getHeight() / 2f);
                canvas.scale(getWidth() / 2f, getHeight() / 2f);
                canvas.drawCircle(0, 0, 1, paint);
                canvas.restore();
            }
        };
        LinearLayout.LayoutParams shadowParams = new LinearLayout.LayoutParams(dp(200), dp(34));
        shadowParams.topMargin = dp(18);
        art.addView(shadow, shadowParams);
        caption = label("", 15, CAPTION_COLOR, Weight.REGULAR);
        caption.setGravity(Gravity.CENTER);
        caption.setMaxWidth(dp(360));
        caption.setLineSpacing(0, 1.25f);
        caption.setPadding(0, dp(8), 0, 0);
        art.addView(caption);
        left.addView(art, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        panes.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.44f));

        pageHost = new FrameLayout(this);
        newPageViews();
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.56f);
        sl.topMargin = dp(92);
        panes.addView(pageHost, sl);
        root.addView(panes, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        notice = label("", 16, Color.WHITE, Weight.MEDIUM);   // small confirmation that floats up and fades
        notice.setPadding(dp(22), dp(11), dp(22), dp(11));
        notice.setBackground(pill(0xEB2C2C2E, 22));
        softShadow(notice);
        notice.setElevation(dp(18));
        notice.setAlpha(0f);
        FrameLayout.LayoutParams nl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        nl.bottomMargin = dp(44);
        root.addView(notice, nl);

        setContentView(root);
        push(new Maker() { @Override public Page make() { return mainPage(); } }, 0);
        if ("profiles".equals(getIntent().getStringExtra("page"))) {    // opened from Control Center's "+"
            push(new Maker() { @Override public Page make() { return profilesPage(); } }, 1);
        }
    }

    private FrameLayout pageHost;
    private ScrollView outgoingScroll;
    private LinearLayout outgoingList;
    private Maker renderedMaker, outgoingMaker;
    private Page outgoingPage;

    private void newPageViews() {
        scroll = new ScrollView(this) {
            private boolean layingOutFocus;

            @Override public void requestChildFocus(View child, View focused) {
                layingOutFocus = true;
                super.requestChildFocus(child, focused);
                layingOutFocus = false;
            }

            @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                layingOutFocus = true;
                super.onLayout(changed, left, top, right, bottom);
                layingOutFocus = false;
            }

            @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
                // Row focus uses the smooth centering below instead of ScrollView's immediate reveal.
                return layingOutFocus ? 0 : super.computeScrollDeltaToGetChildRectOnScreen(rect);
            }
        };
        scroll.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        list.setPadding(dp(10), dp(20), dp(70), dp(160));
        scroll.addView(list);
        pageHost.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    }

    @Override protected void onResume() {
        super.onResume();
        refreshPageData();
        if (page != null && linkWorker == null && !picking && sheet == null && feedbackPage == null) rebuild(focusedIndex(), 0); // values may have changed (e.g. Wi-Fi)
    }

    @Override protected void onStop() {
        remote.clear();
        rowScroll.snap(scroll.getScrollY());
        super.onStop();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        rowScroll.snap(scroll.getScrollY());
        cancelLink();
        h.removeCallbacksAndMessages(null);
        feeds.refresh(true);
        super.onDestroy();
    }

    private void refreshPageData() {
        final List<String> dock = AppPrefs.dock(this);
        artworkWorker.execute(new Runnable() { @Override public void run() {
            PackageManager pm = getPackageManager();
            final Map<String, String> apps = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            final Map<String, String> labels = new java.util.HashMap<>();
            for (String cat : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
                for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.startsWith("com.homeswitch.") || labels.containsKey(pkg)) continue;
                    apps.put(ri.loadLabel(pm) + "|" + pkg, pkg);
                    labels.put(pkg, appLabel(pm, pkg));
                }
            }
            for (String pkg : dock) {
                if (!labels.containsKey(pkg) && !AppPrefs.SETTINGS_TILE.equals(pkg)) labels.put(pkg, appLabel(pm, pkg));
            }
            final String version = version();
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            final String storage = gb(fs.getAvailableBytes()) + " free of " + gb(fs.getTotalBytes());
            final boolean configured = feeds.youtube.credentials() != null;
            final Map<String, String> keys = new java.util.HashMap<>();
            for (String name : new String[]{"tmdb_api_key", "youtube_api_key", Ratings.KEY}) keys.put(name, feeds.trending.key(name));
            runOnUiThread(new Runnable() { @Override public void run() {
                if (destroyed) return;
                appLabels = labels;
                installedApps = apps;
                youtubeConfigured = configured;
                appVersion = version;
                storageInfo = storage;
                serviceKeys.putAll(keys);
                if (page == null || picking || sheet != null || linkWorker != null || feedbackPage != null) return;
                String title = page.title;
                if ("Apps".equals(title) || "Home Screen".equals(title) || "Arrange Dock".equals(title) || "Accounts".equals(title) || "About".equals(title)) {
                    rebuild(focusedIndex(), 0);
                }
            } });
        } });
    }

    private String labelForApp(String pkg) {
        String label = appLabels.get(pkg);
        return label == null ? pkg : label;
    }

    // ---- navigation ----------------------------------------------------------------------

    private void push(Maker m, int dir) {
        if (page != null) focusStack.push(focusedIndex());
        stack.push(m);
        Page next = m.make();
        render(next, next.initialFocus, dir);
    }

    private void pop() {
        moving = -1;
        if (stack.size() <= 1) { finish(); return; }
        stack.pop();
        render(stack.peek().make(), focusStack.isEmpty() ? 0 : focusStack.pop(), -1);
    }

    private void rebuild(int focus, int dir) {
        render(stack.peek().make(), focus, dir);
    }

    /** Index into the page's rows (not the list's children) of the focused row. */
    private int focusedIndex() {
        View focused = list.findFocus();
        if (focused != null && focused.getTag() instanceof Integer) return (Integer) focused.getTag();
        return 0;
    }

    private void render(Page p, int focus, int dir) {
        rowScroll.snap(scroll.getScrollY());
        boolean reused = dir != 0 && outgoingScroll != null && outgoingMaker == stack.peek();
        if (dir != 0) {
            final ScrollView leaving = scroll;
            leaving.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            LinearLayout leavingList = list;
            if (reused) {
                scroll = outgoingScroll;
                list = outgoingList;
                p = outgoingPage;
                com.homeswitch.motion.Motion.cancelFade(scroll);
                scroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
                scroll.bringToFront();
            } else {
                if (outgoingScroll != null) {
                    com.homeswitch.motion.Motion.cancelFade(outgoingScroll);
                    pageHost.removeView(outgoingScroll);
                }
                newPageViews();
                scroll.setAlpha(0f);
                com.homeswitch.motion.Motion.transform(scroll, dp(60) * dir, 0, 1, 380, true);
            }
            rowScroll.snap(scroll.getScrollY());
            outgoingScroll = leaving;
            outgoingList = leavingList;
            outgoingPage = page;
            outgoingMaker = renderedMaker;
            com.homeswitch.motion.Motion.transform(leaving, -dp(60) * dir, 0, 1, 380, false);
            int duration = MorphText.reduced(this) ? Motion.REDUCED : 380;
            com.homeswitch.motion.Motion.fade(leaving, 0, duration, new Runnable() {
                @Override public void run() {
                    if (outgoingScroll != leaving) return;
                    pageHost.removeView(leaving);
                    outgoingScroll = null;
                    outgoingList = null;
                    outgoingPage = null;
                    outgoingMaker = null;
                }
            });
            com.homeswitch.motion.Motion.transform(scroll, 0, 0, 1, 380, false);
            com.homeswitch.motion.Motion.fade(scroll, 1, duration, null);
        }
        page = p;
        renderedMaker = stack.peek();
        picking = false;
        heading.setText(p.title);
        if (!reused) list.removeAllViews();
        View target = null, first = null;
        LinearLayout panel = null;
        for (int i = 0; !reused && i < p.rows.size(); i++) {
            Row r = p.rows.get(i);
            if (r.header) {
                if (panel != null) {
                    View gap = new View(this);
                    list.addView(gap, new LinearLayout.LayoutParams(-1, dp(22)));
                }
                if (!r.title.isEmpty()) list.addView(headerView(r));
                panel = null;
                continue;
            }
            boolean chips = p.columns > 1;
            if (panel == null || chips && panel.getChildCount() == p.columns) {
                panel = chips ? new LinearLayout(this) : rowPanel();
                if (chips) {
                    panel.setWeightSum(p.columns);
                    panel.setClipChildren(false);
                    panel.setClipToPadding(false);
                }
                list.addView(panel, new LinearLayout.LayoutParams(-1, -2));
            }
            View v = rowView(r, i, chips);
            panel.addView(v);
            if (first == null) first = v;
            if (target == null && i >= focus) target = v;   // a header at `focus` hands it to the next row
        }
        if (reused) {
            target = rowAt(focus);
        } else if (target == null) target = first;
        fastFocus = false;
        showArt(target == null ? null : p.rows.get((Integer) target.getTag()));
        if (target != null && sheet == null) target.requestFocus();
    }

    private View rowAt(int index) {
        View first = null;
        for (int i = 0; i < list.getChildCount(); i++) {
            if (!(list.getChildAt(i) instanceof LinearLayout)) continue;
            LinearLayout panel = (LinearLayout) list.getChildAt(i);
            for (int j = 0; j < panel.getChildCount(); j++) {
                View child = panel.getChildAt(j);
                if (first == null) first = child;
                if (child.getTag() instanceof Integer && (Integer) child.getTag() >= index) return child;
            }
        }
        return first;
    }

    private void showArt(Row r) {
        requestedArt = r != null && r.artPackage != null ? r : null;
        java.util.Optional<Drawable> cached = requestedArt == null ? null : artwork.get(r.artPackage);
        loadRowArt();
        Drawable d = cached == null ? (r == null ? null : r.art) : cached.orElse(null);
        if (d == null) d = page.icon;
        if (fastFocus && picture.getDrawable() != d) {
            com.homeswitch.motion.Motion.cancelFade(picture);
            com.homeswitch.motion.Motion.cancelFade(previousPicture);
            picture.setImageDrawable(d);
            picture.setAlpha(1f);
            com.homeswitch.motion.Motion.place(picture, 0, 0, 1);
            previousPicture.setAlpha(0f);
            previousPicture.setImageDrawable(null);
        }
        if (picture.getDrawable() != d) {
            boolean reduced = MorphText.reduced(this);
            int duration = reduced ? Motion.REDUCED : 300;
            boolean reversing = previousPicture.getDrawable() == d;
            com.homeswitch.motion.Motion.cancelFade(picture);
            com.homeswitch.motion.Motion.cancelFade(previousPicture);
            if (!reversing) {
                previousPicture.setImageDrawable(d);
                previousPicture.setAlpha(0f);
                com.homeswitch.motion.Motion.transform(previousPicture, 0, 0, .96f, 300, true);
            }
            final ImageView outgoing = picture;
            picture = previousPicture;
            previousPicture = outgoing;
            picture.bringToFront();
            com.homeswitch.motion.Motion.transform(picture, 0, 0, 1, 300, false);
            com.homeswitch.motion.Motion.fade(picture, 1, duration, null);
            com.homeswitch.motion.Motion.fade(outgoing, 0, duration, new Runnable() {
                @Override public void run() { if (previousPicture == outgoing) outgoing.setImageDrawable(null); }
            });
        }
        String about = r != null && r.about != null ? r.about : page.about;
        caption.setText(about == null ? "" : about);
    }

    /** Resolve only the latest requested row while the remote moves through the list. */
    private void loadRowArt() {
        if (destroyed || loadingArt || requestedArt == null) return;
        final String pkg = requestedArt.artPackage;
        if (artwork.get(pkg) != null) return;
        loadingArt = true;
        artworkWorker.execute(new Runnable() { @Override public void run() {
            final Drawable art = appArt(getPackageManager(), pkg);
            runOnUiThread(new Runnable() { @Override public void run() {
                loadingArt = false;
                if (destroyed) return;
                artwork.put(pkg, java.util.Optional.ofNullable(art));
                if (requestedArt != null && pkg.equals(requestedArt.artPackage)) showArt(requestedArt);
                else loadRowArt();
            } });
        } });
    }

    private final com.homeswitch.motion.Motion.Input remote = new com.homeswitch.motion.Motion.Input();

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        View previous = getCurrentFocus();
        remote.key(e, previous);
        Workers.keyPressed();
        int k = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN && (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
                || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            fastFocus = remote.fast() && !MorphText.reduced(this);
        }
        if (e.getAction() == KeyEvent.ACTION_UP) fastFocus = false;
        if (picking && (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
                || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER)) return true;
        if (moving >= 0 && sheet == null) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
            if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
                List<String> dock = AppPrefs.dock(this);
                if (moving >= dock.size()) {
                    int at = moving;
                    moving = -1;
                    rebuild(at, 0);
                    return true;
                }
                int to = moving + (k == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                if (to >= 0 && to < dock.size()) {
                    String x = dock.remove(moving);
                    dock.add(to, x);
                    AppPrefs.setDock(this, dock);
                    moving = to;
                    rebuild(to, 0);
                }
                return true;
            }
        }
        boolean handled = super.dispatchKeyEvent(e);
        remote.afterDirection(e, previous, getCurrentFocus());
        return handled;
    }

    @Override public void onBackPressed() {
        if (feedbackPage != null) {
            if (!feedbackPage.closeDetail()) closeFeedbackPage();
            return;
        }
        if (sheet != null) { closeSheet(); return; }
        if (linkWorker != null) { cancelLink(); rebuild(linkFocus, 0); return; }
        if (moving >= 0) {
            int at = moving;
            moving = -1;
            rebuild(at, 0);
            return;
        }
        if (picking) return;
        pop();
    }

    // ---- pages ---------------------------------------------------------------------------

    private Page mainPage() {
        Page p = new Page("Settings", new Glyph(Glyph.SETTINGS, Glyph.SILVER).tint(Glyph.GRAPHITE));
        final AppPrefs.Profile me = AppPrefs.current(this);
        Row who = p.add("Profiles");
        who.art = new Avatar(me.name, me.color);
        who.about = "Everyone gets their own dock, hidden apps and backgrounds. Switch quickly from Control Center.";
        who.value = new Val() { @Override public String get() { return me.name; } };
        who.sub = new Maker() { @Override public Page make() { return profilesPage(); } };
        p.section("");
        link(p, "General", Glyph.GEAR, Glyph.GRAY, "TV name, clock, motion and About.", new Maker() { @Override public Page make() { return generalPage(); } });
        link(p, "Home Screen", Glyph.HOUSE, Glyph.BLUE, "What plays behind your apps, and video previews.", new Maker() { @Override public Page make() { return homePage(); } });
        link(p, "Apps", Glyph.GRID, Glyph.INDIGO, "Arrange the dock, and choose which apps are shown.", new Maker() { @Override public Page make() { return appsPage(); } });
        link(p, "Accounts", Glyph.PERSON, Glyph.GREEN, "Plex, YouTube and artwork services.", new Maker() { @Override public Page make() { return accountsPage(); } });
        link(p, "Privacy", Glyph.LOCK, Glyph.GRAY, HISTORY_RETENTION,
                new Maker() { @Override public Page make() { return privacyPage(); } });
        p.section("");
        link(p, "AirPlay", Glyph.AIRPLAY, Glyph.BLUE, "Mirror your iPhone, iPad or Mac.", new Maker() { @Override public Page make() { return airplayPage(); } });
        link(p, "Remotes & Devices", Glyph.REMOTE, Glyph.GRAY, "Control Center, Bluetooth remotes, keyboards and speakers.", new Maker() { @Override public Page make() { return remotesPage(); } });
        link(p, "Video & Audio", Glyph.SUN, Glyph.ORANGE, "Resolution, HDR, sound and screen saver.", new Maker() { @Override public Page make() { return videoPage(); } });
        link(p, "Network", Glyph.WIFI, Glyph.BLUE, "Wi-Fi and connection details.", new Maker() { @Override public Page make() { return networkPage(); } });
        p.section("");
        Row android = p.add("Android Settings");
        android.art = tileIcon(Glyph.ANDROID, Glyph.GREEN);
        android.about = "Everything else, in Android's own settings.";
        android.more = true;
        android.action = new Runnable() { @Override public void run() { open("com.android.tv.settings", Settings.ACTION_SETTINGS); } };
        return p;
    }

    private Page profilesPage() {
        final AppPrefs.Profile me = AppPrefs.current(this);
        Page p = new Page("Profiles", new Avatar(me.name, me.color));
        p.about = "Each profile has its own dock, hidden apps and home screen backgrounds.";
        for (final AppPrefs.Profile pr : AppPrefs.profiles(this)) {
            Row r = p.add(pr.name);
            r.art = new Avatar(pr.name, pr.color);
            r.about = pr.id.equals(me.id) ? "This is who's watching now." : "Switch to " + pr.name + ", rename or remove.";
            r.value = new Val() { @Override public String get() { return pr.id.equals(AppPrefs.currentId(SettingsActivity.this)) ? "Watching Now" : ""; } };
            r.sub = new Maker() { @Override public Page make() { return profilePage(pr.id); } };
        }
        p.section("");
        Row add = p.add("Add Profile…");
        add.art = new Glyph(Glyph.PERSON, Glyph.GREEN);
        add.about = "Give someone their own home screen.";
        add.action = new Runnable() { @Override public void run() {
            askText("New Profile", "Who's this profile for?", "", "Add", 20, false, new Pick() { @Override public void set(String name) {
                AppPrefs.addProfile(SettingsActivity.this, name);
                rebuild(AppPrefs.profiles(SettingsActivity.this).size() - 1, 0);
                say("Added " + name);
            } });
        } };
        return p;
    }

    private Page profilePage(final String id) {
        AppPrefs.Profile found = null;
        for (AppPrefs.Profile pr : AppPrefs.profiles(this)) if (pr.id.equals(id)) found = pr;
        if (found == null) return profilesPage();
        final AppPrefs.Profile pr = found;
        Page p = new Page(pr.name, new Avatar(pr.name, pr.color));
        boolean isMe = pr.id.equals(AppPrefs.currentId(this));
        p.about = isMe ? "This is who's watching now." : null;
        if (!isMe) {
            Row sw = p.add("Switch to " + pr.name);
            sw.about = "Their dock, hidden apps and backgrounds load straight away.";
            sw.action = new Runnable() { @Override public void run() {
                AppPrefs.switchTo(SettingsActivity.this, pr.id);
                say("Switched to " + pr.name);
                pop();
            } };
        }
        Row rn = p.add("Name");
        rn.value = new Val() { @Override public String get() { return pr.name; } };
        rn.action = new Runnable() { @Override public void run() {
            askText("Rename Profile", null, pr.name, "Done", 20, false, new Pick() { @Override public void set(String name) {
                AppPrefs.renameProfile(SettingsActivity.this, pr.id, name);
                rebuild(focusedIndex(), 0);
            } });
        } };
        Row modes = p.add("View Modes");
        modes.sub = new Maker() { @Override public Page make() { return modesPage(pr); } };
        if (AppPrefs.profiles(this).size() > 1) {
            p.section("");
            Row rm = p.add("Remove Profile");
            rm.about = "Removes " + pr.name + "'s dock and background choices. Accounts stay.";
            rm.action = new Runnable() { @Override public void run() {
                confirm("Remove " + pr.name + "?", "Their dock, hidden apps and backgrounds will be removed. Accounts stay signed in.",
                        "Remove", new Runnable() { @Override public void run() {
                            AppPrefs.removeProfile(SettingsActivity.this, pr.id);
                            say("Removed " + pr.name);
                            pop();
                        } });
            } };
        }
        return p;
    }

    private Page modesPage(final AppPrefs.Profile profile) {
        Page p = new Page("View Modes", new Avatar(profile.name, profile.color));
        p.about = "Choose who is watching. Each mode has its own music and video preferences.";
        ViewingModes modes = ModePrefs.get(this, profile.id);
        for (final ViewingModes.Mode mode : modes.modes) {
            Row r = p.add(mode.name);
            r.art = new Avatar(mode.name, mode.color);
            if (mode.id.equals(modes.active.id)) r.value = new Val() {
                @Override public String get() { return "✓"; }
            };
            r.sub = new Maker() { @Override public Page make() { return modePage(profile, mode.id); } };
        }
        Row add = p.add("Add Mode");
        add.about = "Create a mode for someone, then choose their music and video preferences.";
        add.action = new Runnable() { @Override public void run() {
            askText("Add Mode", null, "", "Add", 20, false, new Pick() {
                @Override public void set(String name) {
                    if (name.trim().isEmpty()) return;
                    ModePrefs.add(SettingsActivity.this, profile.id, name, MODE_COLOUR_VALUES[4]);
                    ViewingModes updated = ModePrefs.get(SettingsActivity.this, profile.id);
                    final String created = updated.modes.get(updated.modes.size() - 1).id;
                    push(new Maker() { @Override public Page make() { return modePage(profile, created); } }, 0);
                }
            });
        } };
        return p;
    }

    private static final String[] MODE_COLOURS = {"Grey", "Pink", "Teal", "Indigo", "Blue", "Green", "Orange", "Purple"};
    private static final int[] MODE_COLOUR_VALUES = {0xFF8E8E93, 0xFFFF375F, 0xFF30B0C7, 0xFF5E5CE6,
            0xFF0A84FF, 0xFF30D158, 0xFFFF9F0A, 0xFFBF5AF2};

    private Page modePage(final AppPrefs.Profile profile, final String id) {
        ViewingModes modes = ModePrefs.get(this, profile.id);
        final ViewingModes.Mode mode = modes.find(id);
        Page p = new Page(mode.name, new Avatar(mode.name, mode.color));
        Row select = p.add("Select Mode");
        if (id.equals(modes.active.id)) select.value = new Val() {
            @Override public String get() { return "✓"; }
        };
        select.action = new Runnable() { @Override public void run() {
            ModePrefs.select(SettingsActivity.this, profile.id, id);
            outgoingMaker = null;
            pop();
        } };
        if (ViewingModes.COUPLE.equals(id)) {
            p.about = "Blend your Just Me likes with another mode. Add songs you want to hear together.";
            couplePartnerRow(p, profile.id);
            songSettingsRow(p, profile.id, mode, "Songs to play together");
        }
        Row music = p.add("Music");
        music.about = "Choose favourite songs, artists and genres for this mode.";
        music.sub = new Maker() { @Override public Page make() {
            Page page = new Page("Music", new Avatar(mode.name, mode.color));
            musicTastes(page, profile.id, mode);
            return page;
        } };
        Row video = p.add("YouTube, films and TV");
        video.about = "Choose video interests, favourite titles and genres.";
        video.sub = new Maker() { @Override public Page make() {
            Page page = new Page("YouTube, films and TV", new Avatar(mode.name, mode.color));
            tastes(page, profile.id, mode);
            return page;
        } };
        Row history = p.add("Likes and dislikes");
        history.about = "Review what this mode has liked and disliked.";
        history.sub = new Maker() { @Override public Page make() {
            Page page = new Page("Likes and dislikes", new Avatar(mode.name, mode.color));
            feedbackRows(page, profile.id, mode);
            return page;
        } };
        Row details = p.add("Mode details");
        details.about = "Change the name, colour and visit settings.";
        details.sub = new Maker() { @Override public Page make() { return modeDetails(profile, mode); } };
        return p;
    }

    private void couplePartnerRow(Page page, final String profile) {
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        ids.add("");
        names.add("Just Me only");
        for (ViewingModes.Mode option : ModePrefs.get(this, profile).modes) {
            if (ViewingModes.DEFAULT.equals(option.id) || ViewingModes.COUPLE.equals(option.id)) continue;
            ids.add(option.id);
            names.add(option.name);
        }
        choose(page, "Blend with", "Choose the other view mode whose liked songs you want to blend with Just Me.",
                ids.toArray(new String[0]), names.toArray(new String[0]), null, new Val() {
                    @Override public String get() { return ModePrefs.couplePartner(SettingsActivity.this, profile); }
                }, new Pick() { @Override public void set(String key) {
                    ModeTastes tastes = ModePrefs.tastes(SettingsActivity.this, profile, ViewingModes.COUPLE);
                    tastes.couplePartner = key;
                    ModePrefs.saveTastes(SettingsActivity.this, profile, ViewingModes.COUPLE, tastes);
                } });
    }

    private Page modeDetails(final AppPrefs.Profile profile, final ViewingModes.Mode previous) {
        final String id = previous.id;
        final ViewingModes.Mode mode = ModePrefs.get(this, profile.id).find(id);
        Page p = new Page("Mode details", new Avatar(mode.name, mode.color));
        if (!ViewingModes.DEFAULT.equals(id)) {
            Row rename = p.add("Rename");
            rename.action = new Runnable() { @Override public void run() {
                askText("Rename Mode", null, mode.name, "Done", 20, false, new Pick() {
                    @Override public void set(String name) {
                        ModePrefs.rename(SettingsActivity.this, profile.id, id, name);
                        rebuild(focusedIndex(), 0);
                    }
                });
            } };
        }
        String[] keys = new String[MODE_COLOUR_VALUES.length];
        for (int i = 0; i < keys.length; i++) keys[i] = Integer.toString(MODE_COLOUR_VALUES[i]);
        choose(p, "Colour", null, keys, MODE_COLOURS, null, new Val() {
            @Override public String get() {
                return Integer.toString(ModePrefs.get(SettingsActivity.this, profile.id).find(id).color);
            }
        }, new Pick() {
            @Override public void set(String key) {
                ModePrefs.recolor(SettingsActivity.this, profile.id, id, Integer.parseInt(key));
            }
        });
        if (!ViewingModes.DEFAULT.equals(id)) visitSettings(p, profile.id, id);
        return p;
    }

    private void feedbackRows(Page page, final String profile, final ViewingModes.Mode mode) {
        final Row liked = page.add("Liked");
        final Row disliked = page.add("Disliked");
        Runnable refresh = new Runnable() {
            @Override public void run() {
                if (!destroyed) loadFeedbackCounts(profile, mode.id, liked, disliked);
            }
        };
        configureFeedbackRow(liked, profile, mode, 1, refresh);
        configureFeedbackRow(disliked, profile, mode, -1, refresh);
        refresh.run();
    }

    private void configureFeedbackRow(Row row, final String profile, final ViewingModes.Mode mode,
                                      final int value, final Runnable refresh) {
        row.more = true;
        row.value = new Val() { @Override public String get() { return "…"; } };
        row.action = new Runnable() { @Override public void run() {
            if (feedbackPage != null) return;
            beforeFeedback = getCurrentFocus();
            pageHost.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            feedbackPage = new FeedbackPage(SettingsActivity.this, profile, mode.id, mode.name, value, refresh);
            root.addView(feedbackPage, new FrameLayout.LayoutParams(-1, -1));
            feedbackPage.requestFocus();
        } };
    }

    private void closeFeedbackPage() {
        root.removeView(feedbackPage);
        feedbackPage = null;
        pageHost.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (beforeFeedback != null) beforeFeedback.requestFocus();
        beforeFeedback = null;
    }

    private void loadFeedbackCounts(final String profile, final String mode, final Row liked, final Row disliked) {
        ForYouStore.enqueue(new Runnable() { @Override public void run() {
            List<HistoryDb.FeedbackCard> cards = HistoryDb.get(SettingsActivity.this).feedbackCards(profile, mode);
            final int[][] counts = new int[2][FeedbackCards.Kind.values().length];
            if (cards != null) for (HistoryDb.FeedbackCard card : cards)
                counts[card.vote.value > 0 ? 0 : 1][card.vote.kind.ordinal()]++;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (destroyed) return;
                updateFeedbackCount(liked, cards == null ? "" : feedbackCount(counts[0], false));
                updateFeedbackCount(disliked, cards == null ? "" : feedbackCount(counts[1], true));
            } });
        } });
    }

    private static void updateFeedbackCount(Row row, final String count) {
        row.value = new Val() { @Override public String get() { return count; } };
        if (row.valueView != null) row.valueView.setText(count);
    }

    private static String feedbackCount(int[] counts, boolean videos) {
        List<String> parts = new ArrayList<>();
        for (FeedbackCards.Kind kind : FeedbackCards.Kind.values()) {
            if (!videos && kind == FeedbackCards.Kind.VIDEOS) continue;
            int count = counts[kind.ordinal()];
            parts.add(count + " " + kind.noun + (count == 1 ? "" : "s"));
        }
        return String.join(" · ", parts);
    }

    // ---- a mode's tastes: what fills the home previews while it's on ----------------------

    private void visitSettings(Page page, final String profile, final String mode) {
        choose(page, "Lives with me", null, new String[]{"on", "off"}, new String[]{"On", "Off"}, null,
                new Val() { @Override public String get() {
                    return ModePrefs.tastes(SettingsActivity.this, profile, mode).livesWithMe ? "on" : "off";
                } }, new Pick() { @Override public void set(String key) {
                    ModeTastes tastes = ModePrefs.tastes(SettingsActivity.this, profile, mode);
                    tastes.livesWithMe = "on".equals(key);
                    ModePrefs.saveTastes(SettingsActivity.this, profile, mode, tastes);
                } });
        if (ModePrefs.tastes(this, profile, mode).livesWithMe) return;
        String[] keys = new String[24], labels = new String[24];
        for (int i = 0; i < keys.length; i++) {
            int time = 720 + i * 30;
            keys[i] = Integer.toString(time);
            labels[i] = String.format(Locale.ROOT, "%02d:%02d", time / 60, time % 60);
        }
        choose(page, "Usually leaves around", null, keys, labels, null, new Val() {
            @Override public String get() {
                return Integer.toString(ModePrefs.tastes(SettingsActivity.this, profile, mode).leavesAt);
            }
        }, new Pick() { @Override public void set(String key) {
            ModeTastes tastes = ModePrefs.tastes(SettingsActivity.this, profile, mode);
            tastes.leavesAt = Integer.parseInt(key);
            ModePrefs.saveTastes(SettingsActivity.this, profile, mode, tastes);
        } });
    }

    private interface Picked { java.util.Set<String> of(ModeTastes tastes); }

    private void tastes(Page p, final String profile, final ViewingModes.Mode mode) {
        final String id = mode.id;
        final ModeCatalogue catalogue = ModeCatalogue.get(this);
        tasteRow(p, "YouTube interests", "Pick what this mode enjoys. Previews lean toward it while it's on.",
                profile, mode, cardIds(catalogue.interests), cardTitles(catalogue.interests), null, new Picked() {
            @Override public java.util.Set<String> of(ModeTastes t) { return t.interests; }
        });
        for (final boolean tv : new boolean[]{true, false}) {
            Row r = p.add(tv ? "Favourite TV Shows" : "Favourite Movies");
            r.about = "Trailers of these lead each app where they're available in South Africa, then similar titles.";
            r.value = new Val() { @Override public String get() {
                int n = ModePrefs.tastes(SettingsActivity.this, profile, id).favourites(tv).size();
                return n == 0 ? "None" : Integer.toString(n);
            } };
            r.more = true;
            r.sub = new Maker() { @Override public Page make() { return favouritesPage(profile, mode, tv); } };
        }
        tasteRow(p, "Liked Genres", "Trailers in these genres rank higher.", profile, mode,
                ModeTitles.GENRES, ModeTitles.GENRES, null, new Picked() {
            @Override public java.util.Set<String> of(ModeTastes t) { return t.genres; }
        });
        tasteRow(p, "Genres to Avoid", "Movies in these genres are left out while this mode is on.", profile, mode,
                ModeTitles.GENRES, ModeTitles.GENRES, null, new Picked() {
            @Override public java.util.Set<String> of(ModeTastes t) { return t.avoid; }
        });
        java.util.List<String> abouts = new ArrayList<>();
        for (ModeCatalogue.Card card : catalogue.discover) if (card.channels.length > 0) abouts.add(card.description);
        tasteRow(p, "Discover", "Things this mode may love but hasn't found yet, from official channels.", profile, mode,
                cardIds(catalogue.discover), cardTitles(catalogue.discover), abouts.toArray(new String[0]), new Picked() {
            @Override public java.util.Set<String> of(ModeTastes t) { return t.discover; }
        });
    }

    private void musicTastes(Page p, final String profile, final ViewingModes.Mode mode) {
        final String id = mode.id;
        songSettingsRow(p, profile, mode, "Favourite songs");
        Row artists = p.add("Favourite Artists");
        artists.about = "Music videos from their official channels join the previews.";
        artists.value = new Val() { @Override public String get() {
            int n = ModePrefs.tastes(SettingsActivity.this, profile, id).artists.size();
            return n == 0 ? "None" : Integer.toString(n);
        } };
        artists.more = true;
        artists.sub = new Maker() { @Override public Page make() { return artistsPage(profile, mode); } };
        java.util.List<ModeCatalogue.Card> genres = ModeCatalogue.get(this).musicGenres;
        String[] keys = new String[genres.size()], names = new String[genres.size()];
        for (int i = 0; i < genres.size(); i++) {
            keys[i] = genres.get(i).id;
            names[i] = genres.get(i).title;
        }
        tasteRow(p, "Music Genres", "Pick genres for the YouTube Music tile.", profile, mode,
                keys, names, null, new Picked() {
            @Override public java.util.Set<String> of(ModeTastes t) { return t.musicGenres; }
        });
        Row shared = p.add("Shared likes");
        shared.about = "Recommend songs liked in another mode of this profile.";
        shared.more = true;
        shared.sub = new Maker() { @Override public Page make() { return sharedLikesPage(profile, mode); } };
        artistFilterRow(p, "Artists to avoid", "Leave these artists and their featured appearances out of music recommendations.",
                profile, mode, new Picked() {
                    @Override public java.util.Set<String> of(ModeTastes t) { return t.avoidArtists; }
                });
    }

    private Page sharedLikesPage(final String profile, final ViewingModes.Mode mode) {
        Page p = new Page("Shared likes", new Avatar(mode.name, mode.color));
        p.about = "Recommend recent likes from another mode in the genres or by the artists you choose.";
        java.util.List<String> keys = new ArrayList<>(), names = new ArrayList<>();
        keys.add("");
        names.add("None");
        for (ViewingModes.Mode other : ModePrefs.get(this, profile).modes) {
            if (mode.id.equals(other.id)) continue;
            keys.add(other.id);
            names.add(other.name);
        }
        choose(p, "From", "Choose which mode to take likes from.", keys.toArray(new String[0]),
                names.toArray(new String[0]), null, new Val() {
            @Override public String get() {
                ViewingModes.Mode source = SharedLikes.source(ModePrefs.get(SettingsActivity.this, profile), mode.id,
                        ModePrefs.tastes(SettingsActivity.this, profile, mode.id));
                return source == null ? "" : source.id;
            }
        }, new Pick() {
            @Override public void set(String key) {
                ModeTastes tastes = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                tastes.shareFrom = key;
                ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, tastes);
            }
        });
        MusicGenre.Family[] families = MusicGenre.Family.values();
        String[] genres = new String[families.length];
        for (int i = 0; i < families.length; i++) genres[i] = MusicGenre.id(families[i]);
        tasteRow(p, "Genres", "Only likes from these music genres join this mode.", profile, mode,
                genres, MusicGenre.NAMES, null, new Picked() {
                    @Override public java.util.Set<String> of(ModeTastes t) { return t.shareGenres; }
                });
        artistFilterRow(p, "Always share", "Likes of these artists, and songs they feature on, join this mode whatever the genre.",
                profile, mode, new Picked() {
                    @Override public java.util.Set<String> of(ModeTastes t) { return t.shareArtists; }
                });
        artistFilterRow(p, "Except artists", "Leave these artists and their featured appearances out of shared likes.",
                profile, mode, new Picked() {
                    @Override public java.util.Set<String> of(ModeTastes t) { return t.shareExclude; }
                });
        return p;
    }

    private void artistFilterRow(Page p, final String title, final String about, final String profile,
                                 final ViewingModes.Mode mode, final Picked picked) {
        Row row = p.add(title);
        row.about = about;
        row.more = true;
        row.value = new Val() { @Override public String get() {
            int count = picked.of(ModePrefs.tastes(SettingsActivity.this, profile, mode.id)).size();
            return count == 0 ? "None" : Integer.toString(count);
        } };
        row.sub = new Maker() { @Override public Page make() {
            Page list = new Page(title, new Avatar(mode.name, mode.color));
            list.about = about;
            Row add = list.add("Add an artist");
            add.about = "Enter the artist’s name as it appears in song credits.";
            add.action = new Runnable() { @Override public void run() {
                askText("Add an artist", null, "", "Add", 60, false, new Pick() {
                    @Override public void set(String name) {
                        name = name.trim();
                        if (name.isEmpty()) return;
                        ModeTastes tastes = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                        java.util.Set<String> saved = picked.of(tastes);
                        if (new SharedLikes.Artists(saved).matches(0, name, null, null) || !saved.add(name)) return;
                        ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, tastes);
                        rebuild(focusedIndex(), 0);
                        resolveArtistFilter(profile, mode.id, picked, name);
                    }
                });
            } };
            for (final String value : picked.of(ModePrefs.tastes(SettingsActivity.this, profile, mode.id))) {
                Row artist = list.add(value.substring(value.indexOf('|') + 1));
                artist.about = "Press OK to remove.";
                artist.action = new Runnable() { @Override public void run() {
                    ModeTastes tastes = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                    java.util.Set<String> saved = picked.of(tastes);
                    String name = value.substring(value.indexOf('|') + 1);
                    java.util.Iterator<String> entries = saved.iterator();
                    while (entries.hasNext()) {
                        String entry = entries.next();
                        if (name.equals(entry.substring(entry.indexOf('|') + 1))) entries.remove();
                    }
                    ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, tastes);
                    rebuild(Math.max(0, focusedIndex() - 1), 0);
                } };
            }
            return list;
        } };
    }

    private void resolveArtistFilter(final String profile, final String mode, final Picked picked, final String name) {
        final android.content.Context app = getApplicationContext();
        if (Net.offline() || name.matches("(?:deezer:artist:)?[1-9][0-9]*")) return;
        Workers.NETWORK.execute(new Runnable() { @Override public void run() {
            final MusicRadio.Artist artist;
            try {
                artist = MusicRadio.resolve(new Deezer(app, new java.util.function.BooleanSupplier() {
                    @Override public boolean getAsBoolean() { return !Net.offline(); }
                }), name);
            } catch (java.io.IOException | IllegalArgumentException e) { return; }
            if (artist == null) return;
            h.post(new Runnable() { @Override public void run() {
                if (ModePrefs.get(app, profile).find(mode) == null) return;
                ModeTastes tastes = ModePrefs.tastes(app, profile, mode);
                java.util.Set<String> saved = picked.of(tastes);
                if (!saved.remove(name)) return;
                saved.add(artist.id + "|" + name);
                ModePrefs.saveTastes(app, profile, mode, tastes);
            } });
        } });
    }

    private static String[] cardIds(java.util.List<ModeCatalogue.Card> cards) {
        java.util.List<String> out = new ArrayList<>();
        for (ModeCatalogue.Card card : cards) if (card.channels.length > 0) out.add(card.id);
        return out.toArray(new String[0]);
    }

    private static String[] cardTitles(java.util.List<ModeCatalogue.Card> cards) {
        java.util.List<String> out = new ArrayList<>();
        for (ModeCatalogue.Card card : cards) if (card.channels.length > 0) out.add(card.title);
        return out.toArray(new String[0]);
    }

    /** A row showing how many are picked, opening a ✓ checklist; each OK toggles and saves at once. */
    private void tasteRow(Page p, final String title, String about, final String profile, final ViewingModes.Mode mode,
                          final String[] keys, final String[] names, final String[] abouts, final Picked picked) {
        Row r = p.add(title);
        r.about = about;
        r.value = new Val() { @Override public String get() {
            int n = picked.of(ModePrefs.tastes(SettingsActivity.this, profile, mode.id)).size();
            return n == 0 ? "None" : Integer.toString(n);
        } };
        r.more = true;
        r.sub = new Maker() { @Override public Page make() {
            Page list = new Page(title, new Avatar(mode.name, mode.color));
            if ("Music Genres".equals(title)) list.columns = 3;
            for (int i = 0; i < keys.length; i++) {
                final String key = keys[i];
                Row item = list.add(names[i]);
                if (abouts != null && i < abouts.length) item.about = abouts[i];
                item.value = new Val() { @Override public String get() {
                    return picked.of(ModePrefs.tastes(SettingsActivity.this, profile, mode.id)).contains(key) ? "✓" : "";
                } };
                item.action = new Runnable() { @Override public void run() {
                    ModeTastes now = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                    java.util.Set<String> chosen = picked.of(now);
                    if (!chosen.remove(key)) chosen.add(key);
                    ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, now);
                    rebuild(focusedIndex(), 0);
                } };
            }
            return list;
        } };
    }

    private Page favouritesPage(final String profile, final ViewingModes.Mode mode, final boolean tv) {
        Page p = new Page(tv ? "Favourite TV Shows" : "Favourite Movies", new Avatar(mode.name, mode.color));
        Row add = p.add(tv ? "Add a Show" : "Add a Movie");
        add.about = "Type the name, then pick it from the results.";
        add.action = new Runnable() { @Override public void run() {
            askText(tv ? "Add a Show" : "Add a Movie", null, "", "Search", 60, false, new Pick() {
                @Override public void set(String query) { searchTitles(profile, mode, tv, query.trim()); }
            });
        } };
        java.util.List<ModeTastes.Title> saved = ModePrefs.tastes(this, profile, mode.id).favourites(tv);
        if (!saved.isEmpty()) p.section("");
        for (final ModeTastes.Title title : saved) {
            Row r = p.add(title.title);
            r.about = "Press OK to remove.";
            if (title.year > 0) r.value = new Val() { @Override public String get() { return Integer.toString(title.year); } };
            r.action = new Runnable() { @Override public void run() {
                ModeTastes now = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                java.util.Iterator<ModeTastes.Title> it = now.favourites(tv).iterator();
                while (it.hasNext()) if (it.next().sameTitle(title)) it.remove();
                ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, now);
                say("Removed " + title.title);
                rebuild(Math.max(0, focusedIndex() - 1), 0);
            } };
        }
        return p;
    }

    private void songSettingsRow(Page page, final String profile, final ViewingModes.Mode mode, String label) {
        Row songs = page.add(label);
        songs.about = "Add a song by artist and title, then choose how often it should play.";
        songs.value = new Val() { @Override public String get() {
            return Integer.toString(ModePrefs.tastes(SettingsActivity.this, profile, mode.id).songs.size());
        } };
        songs.sub = new Maker() { @Override public Page make() { return songsPage(profile, mode); } };
    }

    private Page songsPage(final String profile, final ViewingModes.Mode mode) {
        Page page = new Page(ViewingModes.COUPLE.equals(mode.id) ? "Songs to play together" : "Favourite songs",
                new Avatar(mode.name, mode.color));
        Row add = page.add("Add a song");
        add.action = new Runnable() { @Override public void run() {
            askText("Artist and song title", null, "", "Search", 120, false, new Pick() {
                @Override public void set(String query) { searchSongs(profile, mode, query.trim()); }
            });
        } };
        for (final VibeSeed song : ModePrefs.tastes(this, profile, mode.id).songs) {
            Row row = page.add(song.title + " · " + song.artist);
            row.more = true;
            row.sub = new Maker() { @Override public Page make() { return songOptions(profile, mode, song.key); } };
        }
        return page;
    }

    private void searchSongs(final String profile, final ViewingModes.Mode mode, final String query) {
        if (query.isEmpty()) return;
        final Maker origin = stack.peek();
        final int request = ++titleSearch;
        say("Searching…");
        Workers.NETWORK.execute(new Runnable() { @Override public void run() {
            java.util.List<VibeSeed> result;
            try { result = MusicFeeds.searchSongs(SettingsActivity.this, query); }
            catch (Exception e) { result = null; }
            final java.util.List<VibeSeed> found = result;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (isDestroyed() || isFinishing() || request != titleSearch || stack.peek() != origin) return;
                if (found == null || found.isEmpty()) {
                    say(found == null ? "Couldn't search right now" : "No songs found");
                    return;
                }
                push(new Maker() { @Override public Page make() {
                    Page page = new Page("Songs found", new Avatar(mode.name, mode.color));
                    for (final VibeSeed song : found) {
                        Row row = page.add(song.title + " · " + song.artist);
                        row.action = new Runnable() { @Override public void run() {
                            ModeTastes tastes = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                            if (tastes.addSong(song)) ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, tastes);
                            outgoingMaker = null;
                            pop();
                        } };
                    }
                    return page;
                } }, 1);
            } });
        } });
    }

    private static final String[] SONG_PLAY = {"Play normally", "Play rarely", "Vibe only — never play"};
    private static final String[] SONG_ENERGY = {"Auto", "Calm", "Mellow", "Lively", "Hype"};

    private Page songOptions(final String profile, final ViewingModes.Mode mode, final String key) {
        final ModeTastes tastes = ModePrefs.tastes(this, profile, mode.id);
        final VibeSeed song = tastes.song(key, null);
        Page page = new Page(song == null ? "Favourite songs" : song.title, new Avatar(mode.name, mode.color));
        if (song == null) return page;
        for (final VibeSeed.Play play : VibeSeed.Play.values()) {
            Row row = page.add(SONG_PLAY[play.ordinal()]);
            row.value = new Val() { @Override public String get() {
                VibeSeed current = ModePrefs.tastes(SettingsActivity.this, profile, mode.id).song(key, null);
                return current != null && current.play == play ? "✓" : "";
            } };
            row.action = new Runnable() { @Override public void run() {
                ModeTastes current = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                VibeSeed selected = current.song(key, null);
                if (selected == null) return;
                selected.play = play;
                ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, current);
                rebuild(focusedIndex(), 0);
            } };
        }
        page.section("Energy");
        for (int i = 0; i < SONG_ENERGY.length; i++) {
            final int band = i;
            Row row = page.add(SONG_ENERGY[i]);
            row.value = new Val() { @Override public String get() {
                VibeSeed current = ModePrefs.tastes(SettingsActivity.this, profile, mode.id).song(key, null);
                return current != null && current.energy == band ? "✓" : "";
            } };
            row.action = new Runnable() { @Override public void run() {
                ModeTastes current = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                VibeSeed selected = current.song(key, null);
                if (selected == null) return;
                selected.energy = band;
                ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, current);
                rebuild(focusedIndex(), 0);
            } };
        }
        page.section("Mood timeline");
        for (final MusicSequence.Target target : MusicSequence.Target.values()) {
            if (target == MusicSequence.Target.ANY) continue;
            Row row = page.add(target.name().replace('_', ' ').toLowerCase(java.util.Locale.ROOT));
            row.value = new Val() { @Override public String get() {
                VibeSeed current = ModePrefs.tastes(SettingsActivity.this, profile, mode.id).song(key, null);
                return current != null && current.dayParts.contains(target.name()) ? "✓" : "";
            } };
            row.action = new Runnable() { @Override public void run() {
                ModeTastes current = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                VibeSeed selected = current.song(key, null);
                if (selected == null) return;
                if (!selected.dayParts.remove(target.name())) selected.dayParts.add(target.name());
                ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, current);
                rebuild(focusedIndex(), 0);
            } };
        }
        page.section("");
        Row remove = page.add("Remove song");
        remove.action = new Runnable() { @Override public void run() {
            ModeTastes current = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
            current.songs.remove(current.song(key, null));
            ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, current);
            outgoingMaker = null;
            pop();
        } };
        return page;
    }

    private Page artistsPage(final String profile, final ViewingModes.Mode mode) {
        Page p = new Page("Favourite Artists", new Avatar(mode.name, mode.color));
        Row add = p.add("Add an Artist");
        add.about = "Search YouTube; only verified official channels are offered.";
        add.action = new Runnable() { @Override public void run() {
            askText("Add an Artist", null, "", "Search", 60, false, new Pick() {
                @Override public void set(String query) { searchArtists(profile, mode, query.trim()); }
            });
        } };
        java.util.Set<String> saved = ModePrefs.tastes(this, profile, mode.id).artists;
        if (!saved.isEmpty()) p.section("");
        for (final String artist : saved) {
            int bar = artist.indexOf('|');
            final String name = bar < 0 ? artist : artist.substring(bar + 1);
            Row r = p.add(name);
            r.about = "Press OK to remove.";
            r.action = new Runnable() { @Override public void run() {
                ModeTastes now = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                now.artists.remove(artist);
                ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, now);
                say("Removed " + name);
                rebuild(Math.max(0, focusedIndex() - 1), 0);
            } };
        }
        return p;
    }

    private void searchArtists(final String profile, final ViewingModes.Mode mode, final String query) {
        if (query.isEmpty()) return;
        final Maker origin = stack.peek();
        final int request = ++titleSearch;
        say("Searching…");
        Workers.NETWORK.execute(new Runnable() { @Override public void run() {
            java.util.List<ChannelSearch.Candidate> verified = null;
            try {
                verified = new ArrayList<>();
                for (ChannelSearch.Candidate c : MusicFeeds.channelSearch(query)) if (c.artist && verified.size() < 10) verified.add(c);
            } catch (Exception e) { android.util.Log.d("HomeLauncher", "artist search failed (" + e.getClass().getSimpleName() + ")"); }
            final java.util.List<ChannelSearch.Candidate> found = verified;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (isDestroyed() || isFinishing() || request != titleSearch || stack.peek() != origin) return;
                if (found == null) { say("Couldn't search right now"); return; }
                if (found.isEmpty()) { say("No verified channel for “" + query + "”"); return; }
                push(new Maker() { @Override public Page make() {
                    Page results = new Page("Results", new Avatar(mode.name, mode.color));
                    for (final ChannelSearch.Candidate c : found) {
                        Row r = results.add(c.title);
                        r.value = new Val() { @Override public String get() { return "Verified"; } };
                        r.action = new Runnable() { @Override public void run() {
                            ModeTastes now = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                            boolean added = now.artists.add(c.id + "|" + c.title);
                            if (added) ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, now);
                            say(added ? "Added " + c.title : "Already in the list");
                            outgoingMaker = null;
                            pop();
                        } };
                    }
                    return results;
                } }, 1);
            } });
        } });
    }

    private int titleSearch;

    private void searchTitles(final String profile, final ViewingModes.Mode mode, final boolean tv, final String query) {
        if (query.isEmpty()) return;
        final String key = feeds.trending.key("tmdb_api_key");
        if (key.isEmpty() && !tv) { say("Movie search needs a TMDB key"); return; }
        final Maker origin = stack.peek();
        final int request = ++titleSearch;
        say("Searching…");
        Workers.NETWORK.execute(new Runnable() { @Override public void run() {
            java.util.List<ModeTitles.Result> hits = null;
            try { hits = ModeTitles.search(key, query, tv); }
            catch (Exception e) { android.util.Log.d("HomeLauncher", "title search failed (" + e.getClass().getSimpleName() + ")"); }
            final java.util.List<ModeTitles.Result> found = hits;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (isDestroyed() || isFinishing() || request != titleSearch || stack.peek() != origin) return;
                if (found == null) { say("Couldn't search right now"); return; }
                if (found.isEmpty()) { say("Nothing found for “" + query + "”"); return; }
                push(new Maker() { @Override public Page make() { return resultsPage(profile, mode, tv, found); } }, 1);
            } });
        } });
    }

    private Page resultsPage(final String profile, final ViewingModes.Mode mode, final boolean tv,
                             java.util.List<ModeTitles.Result> found) {
        Page p = new Page("Results", new Avatar(mode.name, mode.color));
        for (final ModeTitles.Result hit : found) {
            Row r = p.add(hit.title.title);
            if (hit.title.year > 0) r.value = new Val() { @Override public String get() { return Integer.toString(hit.title.year); } };
            r.action = new Runnable() { @Override public void run() {
                ModeTastes now = ModePrefs.tastes(SettingsActivity.this, profile, mode.id);
                boolean added = now.add(tv, hit.title);
                if (added) ModePrefs.saveTastes(SettingsActivity.this, profile, mode.id, now);
                say(added ? "Added " + hit.title.title : "Already in the list");
                outgoingMaker = null;
                pop();
            } };
        }
        return p;
    }

    private static final String HISTORY_RETENTION =
            "Kept on this TV for 180 days (up to 20,000 videos per mode). Never uploaded.";
    private boolean historyWorking;

    private Page privacyPage() {
        Page p = new Page("Privacy", tileIcon(Glyph.LOCK, Glyph.GRAY));
        p.about = HISTORY_RETENTION;
        p.add("Export History").action = new Runnable() {
            @Override public void run() { runHistoryOperation(null); }
        };
        p.add("Back Up Profiles").action = new Runnable() {
            @Override public void run() { pickProfileBackup(false); }
        };
        p.add("Restore Profiles").action = new Runnable() {
            @Override public void run() { pickProfileBackup(true); }
        };
        p.add("Delete History").action = new Runnable() {
            @Override public void run() { chooseHistoryScope(); }
        };
        return p;
    }

    private static final int CREATE_PROFILE_BACKUP = 714, OPEN_PROFILE_BACKUP = 715;

    private void pickProfileBackup(boolean restore) {
        if (historyWorking) return;
        Intent picker = new Intent(restore ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(restore ? "*/*" : "application/json");
        if (!restore) picker.putExtra(Intent.EXTRA_TITLE, "haven-profile-backup.json");
        android.content.pm.ResolveInfo target = getPackageManager().resolveActivity(picker, 0);
        if (target == null || target.activityInfo.name.endsWith("$DocumentsStub")) {
            chooseTvBackup(restore);
            return;
        }
        try { startActivityForResult(picker, restore ? OPEN_PROFILE_BACKUP : CREATE_PROFILE_BACKUP); }
        catch (android.content.ActivityNotFoundException error) { chooseTvBackup(restore); }
    }

    private void chooseTvBackup(boolean restore) {
        if (restore) {
            confirm("Restore TV backup?", "Haven will add restored profiles alongside the profiles already on this TV.",
                    "Restore", new Runnable() { @Override public void run() { runProfileBackup(null, true); } });
        } else {
            runProfileBackup(null, false);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null
                || request != CREATE_PROFILE_BACKUP && request != OPEN_PROFILE_BACKUP) return;
        final android.net.Uri uri = data.getData();
        if (request == CREATE_PROFILE_BACKUP) runProfileBackup(uri, false);
        else confirm("Restore profiles?", "Haven will add restored profiles alongside the profiles already on this TV.",
                "Restore", new Runnable() { @Override public void run() { runProfileBackup(uri, true); } });
    }

    private void runProfileBackup(final android.net.Uri uri, final boolean restore) {
        if (historyWorking) return;
        historyWorking = true;
        showBackupResult(restore ? "Restoring profiles" : "Creating backup", "Please wait.");
        final android.content.Context app = getApplicationContext();
        ForYouStore.enqueue(new Runnable() { @Override public void run() {
            String heading, details;
            try {
                java.io.File local = null;
                if (uri == null) {
                    java.io.File folder = app.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS);
                    if (folder == null) folder = app.getFilesDir();
                    local = new java.io.File(folder, "haven-profile-backup.json");
                }
                if (restore) {
                    int count;
                    try (java.io.InputStream input = local == null ? app.getContentResolver().openInputStream(uri)
                            : new android.util.AtomicFile(local).openRead()) {
                        if (input == null) throw new java.io.IOException("Backup is unreadable");
                        count = ProfileBackup.restore(app, input);
                    }
                    heading = "Profiles restored";
                    details = count + (count == 1 ? " profile added" : " profiles added");
                } else if (local != null) {
                    android.util.AtomicFile file = new android.util.AtomicFile(local);
                    java.io.FileOutputStream output = file.startWrite();
                    try {
                        ProfileBackup.write(app, output);
                        file.finishWrite(output);
                    } catch (Exception error) {
                        file.failWrite(output);
                        throw error;
                    }
                    heading = "Backup saved";
                    details = local.getAbsolutePath();
                } else {
                    try (java.io.OutputStream output = app.getContentResolver().openOutputStream(uri, "wt")) {
                        if (output == null) throw new java.io.IOException("Backup location is unavailable");
                        ProfileBackup.write(app, output);
                    }
                    heading = "Backup saved";
                    details = "Profiles, mode settings, likes, and playback history were saved.";
                }
            } catch (Exception error) {
                android.util.Log.w("HomeLauncher", "Profile backup operation failed", error);
                heading = restore ? "Restore failed" : "Backup failed";
                details = "Check that the file is a supported Haven backup and the location is available.";
            }
            final String title = heading, message = details;
            h.post(new Runnable() { @Override public void run() {
                historyWorking = false;
                if (!isFinishing() && !isDestroyed()) showBackupResult(title, message);
            } });
        } });
    }

    private void showBackupResult(String title, String message) {
        LinearLayout box = sheetBox(title, message);
        View done = sheetButton("Done", false, null);
        box.addView(done);
        openSheet(box, done);
    }

    private void chooseHistoryScope() {
        if (historyWorking) return;
        AppPrefs.Profile profile = AppPrefs.current(this);
        ViewingModes.Mode mode = ModePrefs.get(this, profile.id).active;
        LinearLayout box = sheetBox("Delete History", "Choose the history you want to delete.");
        box.addView(historyScopeButton("This Mode", mode.name + " in " + profile.name,
                new HistoryScope(profile.id, mode.id)));
        box.addView(historyScopeButton("This Profile", "all modes in " + profile.name,
                new HistoryScope(profile.id, null)));
        box.addView(historyScopeButton("Everything", "all profiles and modes", new HistoryScope(null, null)));
        View cancel = sheetButton("Cancel", false, null);
        box.addView(cancel);
        openSheet(box, cancel);
    }

    private View historyScopeButton(String label, final String description, final HistoryScope scope) {
        return sheetButton(label, false, new Runnable() { @Override public void run() {
            confirm("Delete History?", "This deletes playback history, likes and dislikes for " + description
                    + " and resets recommendations. Saved watchlist items stay.", "Delete", new Runnable() {
                @Override public void run() { runHistoryOperation(scope); }
            });
        } });
    }

    private void runHistoryOperation(final HistoryScope scope) {
        if (historyWorking) return;
        historyWorking = true;
        final boolean exporting = scope == null;
        final android.content.Context app = getApplicationContext();
        LinearLayout box = sheetBox(exporting ? "Exporting History" : "Deleting History", "Please wait.");
        View hide = sheetButton("Hide", false, null);
        box.addView(hide);
        openSheet(box, hide);
        ForYouStore.enqueue(new Runnable() { @Override public void run() {
            HistoryDb.Export result = null;
            boolean success = false;
            try {
                HistoryDb db = HistoryDb.get(app);
                if (exporting) {
                    result = db.exportHistory();
                    success = true;
                } else success = db.deleteScope(scope);
            } catch (java.io.IOException | RuntimeException e) {
                android.util.Log.w("HomeLauncher", "History operation failed", e);
            }
            final HistoryDb.Export exported = result;
            final boolean done = success;
            h.post(new Runnable() { @Override public void run() {
                historyWorking = false;
                if (isFinishing() || isDestroyed()) return;
                String message = !done ? "The operation could not be completed. Try again."
                        : exported == null ? null : exported.folder.getAbsolutePath() + "\n\n"
                        + "Playback rows  " + exported.playback + "\nCurrent votes  " + exported.votes
                        + "\nVote events  " + exported.events + "\nWatchlist entries  " + exported.watchlist;
                LinearLayout resultBox = sheetBox(historyResultTitle(exporting, done), message);
                View ok = sheetButton("Done", false, null);
                resultBox.addView(ok);
                openSheet(resultBox, ok);
            } });
        } });
    }

    private static String historyResultTitle(boolean exporting, boolean done) {
        if (exporting) return done ? "History Exported" : "Export Failed";
        return done ? "History Deleted" : "Deletion Incomplete";
    }

    private Page generalPage() {
        Page p = new Page("General", tileIcon(Glyph.GEAR, Glyph.GRAY));
        link(p, "About", Glyph.INFO, Glyph.GRAY, "This TV, its software and storage.", new Maker() { @Override public Page make() { return aboutPage(); } });
        p.section("");
        Row name = p.add("Name");
        name.about = "How this TV appears in AirPlay and on your network.";
        name.value = new Val() { @Override public String get() { return AppPrefs.tvName(SettingsActivity.this); } };
        name.action = new Runnable() { @Override public void run() { editName(); } };

        Row clock = p.add("Clock");
        clock.about = "12-hour or 24-hour time across the TV.";
        clock.value = new Val() { @Override public String get() { return android.text.format.DateFormat.is24HourFormat(SettingsActivity.this) ? "24-Hour" : "12-Hour"; } };
        clock.action = new Runnable() { @Override public void run() {
            boolean is24 = android.text.format.DateFormat.is24HourFormat(SettingsActivity.this);
            try { Settings.System.putString(getContentResolver(), Settings.System.TIME_12_24, is24 ? "12" : "24"); }
            catch (Exception e) { say("Not permitted yet"); }
            rebuild(focusedIndex(), 0);
        } };

        Row date = p.add("Date & Time");
        date.about = "Time zone and automatic time, in Android's settings.";
        date.more = true;
        date.action = new Runnable() { @Override public void run() { open(null, Settings.ACTION_DATE_SETTINGS); } };

        p.section("Accessibility");
        choose(p, "Motion", "How fast menus and windows animate.",
                new String[]{"1", "0.5", "0"},
                new String[]{"Standard", "Fast", "Reduced"},
                new String[]{"Android's normal speed.", "Half-length animations. Feels snappiest on this box.", "Screens switch without animating."},
                new Val() { @Override public String get() {
                    float s = Settings.Global.getFloat(getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                    return MorphText.reduced(SettingsActivity.this) ? "0" : s < 0.75f ? "0.5" : "1";
                } },
                new Pick() { @Override public void set(String key) {
                    float next = Float.parseFloat(key);
                    try {
                        ContentResolver cr = getContentResolver();
                        Settings.Global.putFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, next);
                        Settings.Global.putFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, next);
                        Settings.Global.putInt(cr, "homeswitch_reduce_motion", next == 0 ? 1 : 0);
                        Settings.Global.putFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, next == 0 ? 1 : next);
                    } catch (SecurityException e) { say("Not permitted yet"); }
                } });
        return p;
    }

    private Page homePage() {
        Page p = new Page("Home Screen", tileIcon(Glyph.HOUSE, Glyph.BLUE));
        p.about = "Choose what plays behind each app in the dock.";
        p.section("Backgrounds");
        String[] keys = Feeds.SOURCES, labels = new String[keys.length], notes = new String[keys.length];
        for (int i = 0; i < keys.length; i++) { labels[i] = sourceLabel(keys[i]); notes[i] = sourceNote(keys[i]); }
        for (final String pkg : AppPrefs.dock(this)) {
            final String key = pkg.equals(AppPrefs.SETTINGS_TILE) ? "settings" : pkg;
            Row r = choose(p, pkg.equals(AppPrefs.SETTINGS_TILE) ? "Settings" : labelForApp(pkg),
                    "What plays behind this app while it's selected.", keys, labels, notes,
                    new Val() { @Override public String get() { return feeds.sourceFor(key); } },
                    new Pick() { @Override public void set(String src) { feeds.setSourceFor(key, src); } });
            if (pkg.equals(AppPrefs.SETTINGS_TILE)) r.art = new Glyph(Glyph.SETTINGS, Glyph.SILVER).tint(Glyph.GRAPHITE);
            else r.artPackage = pkg;
        }
        p.section("Previews");
        choose(p, "Video Previews", "Muted trailers and clips that fade in over the artwork.",
                new String[]{Feeds.PREVIEW_AFTER, Feeds.PREVIEW_ALWAYS, Feeds.PREVIEW_OFF},
                new String[]{"After a Moment", "Right Away", "Off"},
                new String[]{"Artwork first; the video fades in once you settle on an app.",
                        "The video starts as soon as you land on an app.",
                        "Still artwork only. Lightest on the box and your data."},
                new Val() { @Override public String get() { return feeds.previewMode(); } },
                new Pick() { @Override public void set(String m) { feeds.setPreviewMode(m); } });
        onOff(p, "For You", "Learns what you watch to choose the next preview. Stays on this TV.", "forYou", true);
        Row resetFeed = p.add("Reset For You");
        resetFeed.action = new Runnable() { @Override public void run() {
            final String profile = AppPrefs.currentId(SettingsActivity.this);
            confirm("Reset For You?", "Clear this profile's preview history and preferences learned from watching.",
                    "Reset", new Runnable() { @Override public void run() {
                        ForYouStore.reset(SettingsActivity.this, profile);
                        say("For You reset");
                    } });
        } };
        link(p, "Island", Glyph.INFO, Glyph.BLUE, "Choose what appears in the clock pill.",
                new Maker() { @Override public Page make() { return islandPage(); } });
        p.section("Artwork");
        Row upd = p.add("Last Updated");
        upd.about = "New HD artwork downloads once a week. The old set is removed only after the new one is ready.";
        upd.value = new Val() { @Override public String get() { return feeds.trending.status(); } };
        Row refresh = p.add("Update Now");
        refresh.about = "Download this week's artwork now.";
        refresh.action = new Runnable() { @Override public void run() { feeds.refresh(true); say("Updating artwork…"); } };
        return p;
    }

    private void onOff(Page page, String title, String about, final String key, final boolean fallback) {
        choose(page, title, about, new String[]{"on", "off"}, new String[]{"On", "Off"}, null,
                new Val() { @Override public String get() {
                    return AppPrefs.p(SettingsActivity.this).getBoolean(key, fallback) ? "on" : "off";
                } },
                new Pick() { @Override public void set(String value) {
                    AppPrefs.p(SettingsActivity.this).edit().putBoolean(key, "on".equals(value)).apply();
                } });
    }

    private Page islandPage() {
        Page p = new Page("Island", tileIcon(Glyph.INFO, Glyph.BLUE));
        onOff(p, "Weather", "Show local weather beside the time.", "island.weather", false);
        final android.content.SharedPreferences prefs = AppPrefs.p(this);
        Row location = p.add("Location");
        location.value = new Val() { @Override public String get() { return prefs.getString("island.city", "None"); } };
        location.action = new Runnable() { @Override public void run() {
            askText("Location", "Enter your city name.", prefs.getString("island.city", ""), "Save", 80, false,
                    new Pick() { @Override public void set(final String city) {
                        Workers.NETWORK.execute(new Runnable() { @Override public void run() {
                            try {
                                org.json.JSONObject place = IslandWeather.locate(city.trim());
                                prefs.edit().putString("island.city", place.getString("name"))
                                        .putFloat("island.latitude", (float) place.getDouble("latitude"))
                                        .putFloat("island.longitude", (float) place.getDouble("longitude")).apply();
                                runOnUiThread(new Runnable() { @Override public void run() {
                                    if (!isDestroyed()) { rebuild(focusedIndex(), 0); say("Location saved"); }
                                } });
                            } catch (Exception e) {
                                runOnUiThread(new Runnable() { @Override public void run() {
                                    if (!isDestroyed()) say("Could not find that city");
                                } });
                            }
                        } });
                    } });
        } };
        onOff(p, "Load-shedding", "Show EskomSePush countdowns and stage changes.", IslandInfo.LOAD, false);
        final Row apiKey = p.add("API Key");
        apiKey.value = new Val() { @Override public String get() {
            return prefs.getString(IslandInfo.TOKEN, "").isEmpty() ? "None" : "Set";
        } };
        apiKey.action = new Runnable() { @Override public void run() {
            askMaskedText("API Key", "Enter your EskomSePush key. Save an empty field to clear it.",
                    prefs.getString(IslandInfo.TOKEN, ""), new Pick() { @Override public void set(String key) {
                        if (!key.equals(prefs.getString(IslandInfo.TOKEN, ""))) {
                            prefs.edit().putString(IslandInfo.TOKEN, key)
                                    .putLong(IslandInfo.TOKEN + ".revision", System.currentTimeMillis()).apply();
                        }
                        rebuild(focusedIndex(), 0);
                    } });
        } };
        Row area = p.add("Area");
        area.value = new Val() { @Override public String get() { return prefs.getString(IslandInfo.AREA + ".name", "None"); } };
        area.action = new Runnable() { @Override public void run() {
            if (prefs.getString(IslandInfo.TOKEN, "").isEmpty()) { say("Set an API key first"); return; }
            islandSearch(prefs, "area", "Area", "Enter your suburb.", null, 1);
        } };
        onOff(p, "Sports", "Show kick-off countdowns and final scores.", IslandInfo.SPORTS, false);
        islandCollection(p, prefs, "Teams", "teams", IslandInfo.TEAMS, 5);
        onOff(p, "New Episodes", "Show airtimes for your shows.", IslandInfo.EPISODES, false);
        islandCollection(p, prefs, "Your Shows", "shows", IslandInfo.SHOWS, Integer.MAX_VALUE);
        onOff(p, "Rain Alert", "Show an alert when rain is expected at your saved location.", IslandInfo.RAIN, false);
        onOff(p, "Cast & Channels", "Show the people and channels behind a preview.", "island.cast", true);
        onOff(p, "Facts", "Show ratings and other details when available.", "island.facts", true);
        onOff(p, "Alerts", "Show updates in the Island.", "island.alerts", true);
        onOff(p, "Now Playing", "Show live playback when available.", "island.playing", true);
        link(p, "Smart Home", Glyph.HOUSE, Glyph.TEAL, "Smart Home is coming soon. Turn on Demo to see how doorbells, cameras and appliances will feel in the pill.",
                new Maker() { @Override public Page make() { return smartHomePage(); } });
        return p;
    }

    private Page smartHomePage() {
        final android.content.SharedPreferences prefs = AppPrefs.p(this);
        Page page = new Page("Smart Home", tileIcon(Glyph.HOUSE, Glyph.TEAL));
        page.about = "Smart Home is coming soon. Turn on Demo to see how doorbells, cameras and appliances will feel in the pill.";
        choose(page, "Smart Home", page.about,
                new String[]{"off", "demo"}, new String[]{"Off", "Demo"}, null,
                new Val() { @Override public String get() { return SmartHome.mode(prefs.getString(SmartHome.MODE, "off")); } },
                new Pick() { @Override public void set(String value) {
                    prefs.edit().putString(SmartHome.MODE, value).apply();
                } });
        page.add("Home Assistant · Coming Soon");
        if ("assistant".equals(SmartHome.mode(prefs.getString(SmartHome.MODE, "off")))) {
            Row server = page.add("Server");
            server.value = new Val() { @Override public String get() { return prefs.getString(SmartHome.SERVER, "None"); } };
            server.action = new Runnable() { @Override public void run() {
                askText("Server", "Enter the LAN or Tailscale URL, for example http://homeassistant.local:8123.",
                        prefs.getString(SmartHome.SERVER, ""), "Save", 240, false,
                        new Pick() { @Override public void set(String value) {
                            try { HomeAssistant.serverUri(value); }
                            catch (java.io.IOException e) { say(e.getMessage()); return; }
                            if (!value.equals(prefs.getString(SmartHome.SERVER, "")))
                                prefs.edit().putString(SmartHome.SERVER, value).remove(SmartHome.DEVICES).apply();
                            rebuild(focusedIndex(), 0);
                        } });
            } };
            Row token = page.add("Access Token");
            token.value = new Val() { @Override public String get() {
                return prefs.getString(SmartHome.TOKEN, "").isEmpty() ? "None" : "Set";
            } };
            token.action = new Runnable() { @Override public void run() {
                askMaskedText("Access Token", "Create a long-lived access token in Home Assistant under Profile → Security.",
                        prefs.getString(SmartHome.TOKEN, ""), new Pick() { @Override public void set(String value) {
                            prefs.edit().putString(SmartHome.TOKEN, value).apply();
                            rebuild(focusedIndex(), 0);
                        } });
            } };
            page.add("Test Connection").action = new Runnable() { @Override public void run() {
                fetchSmartHome(prefs, false);
            } };
            Row devices = page.add("Devices");
            devices.more = true;
            devices.value = new Val() { @Override public String get() { return Integer.toString(smartDevices(prefs).size()); } };
            devices.action = new Runnable() { @Override public void run() { fetchSmartHome(prefs, true); } };
        }
        return page;
    }

    private static java.util.Set<String> smartDevices(android.content.SharedPreferences prefs) {
        return prefs.getStringSet(SmartHome.DEVICES, java.util.Collections.<String>emptySet());
    }

    private int smartHomeRequest;

    private void fetchSmartHome(final android.content.SharedPreferences prefs, final boolean devices) {
        final String server = prefs.getString(SmartHome.SERVER, "");
        final String token = prefs.getString(SmartHome.TOKEN, "");
        final HomeAssistant client = new HomeAssistant(server, token);
        final Maker origin = stack.peek();
        final int request = ++smartHomeRequest;
        say(devices ? "Loading devices…" : "Testing connection…");
        Workers.NETWORK.execute(new Runnable() { @Override public void run() {
            java.util.List<SmartHome.Device> found = null;
            String result = null;
            try {
                if (devices) {
                    found = client.devices();
                    java.util.Collections.sort(found, new java.util.Comparator<SmartHome.Device>() {
                        @Override public int compare(SmartHome.Device a, SmartHome.Device b) {
                            return a.name.compareToIgnoreCase(b.name);
                        }
                    });
                } else {
                    String version = client.version();
                    result = "Connected to Home Assistant" + (version.isEmpty() ? "" : " " + version);
                }
            } catch (HomeAssistant.RequestError e) {
                result = e.getMessage();
            } catch (java.net.SocketTimeoutException e) {
                result = "Home Assistant request timed out";
            } catch (java.io.IOException | org.json.JSONException | IllegalArgumentException e) {
                result = "Could not read the Home Assistant API";
            }
            final java.util.List<SmartHome.Device> entries = found;
            final String message = result;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (isDestroyed() || isFinishing() || request != smartHomeRequest || stack.peek() != origin
                        || !"assistant".equals(prefs.getString(SmartHome.MODE, "off"))
                        || !server.equals(prefs.getString(SmartHome.SERVER, ""))
                        || !token.equals(prefs.getString(SmartHome.TOKEN, ""))) return;
                if (entries == null) say(message);
                else push(new Maker() { @Override public Page make() { return smartDeviceGroups(prefs, entries); } }, 1);
            } });
        } });
    }

    private Page smartDeviceGroups(final android.content.SharedPreferences prefs,
                                   java.util.List<SmartHome.Device> devices) {
        Page page = new Page("Devices", tileIcon(Glyph.HOUSE, Glyph.TEAL));
        if (devices.isEmpty()) page.about = "No supported entities found.";
        final java.util.List<SmartHome.Device> catalog = devices;
        final java.util.List<String> cameraIds = new java.util.ArrayList<>();
        final java.util.List<String> cameraNames = new java.util.ArrayList<>();
        cameraIds.add("");
        cameraNames.add("None");
        for (SmartHome.Device device : catalog) {
            if (device.type != SmartHome.Type.CAMERA) continue;
            cameraIds.add(device.id);
            cameraNames.add(device.name + " · " + device.id);
        }
        for (final SmartHome.Type type : SmartHome.Type.values()) {
            if (type == SmartHome.Type.CAMERA) continue;
            final java.util.List<SmartHome.Device> group = new java.util.ArrayList<>();
            for (SmartHome.Device device : devices) if (device.type == type) group.add(device);
            if (group.isEmpty()) continue;
            Row row = page.add(type.label);
            row.sub = new Maker() { @Override public Page make() {
                Page entries = new Page(type.label, tileIcon(Glyph.HOUSE, Glyph.TEAL));
                for (final SmartHome.Device device : group) {
                    choose(entries, device.name, device.id, new String[]{"off", "on"}, new String[]{"Off", "On"},
                            null, new Val() { @Override public String get() {
                                return smartDevices(prefs).contains(device.id) ? "on" : "off";
                            } }, new Pick() { @Override public void set(String value) {
                                java.util.Set<String> selected = new java.util.HashSet<>(smartDevices(prefs));
                                if ("on".equals(value)) selected.add(device.id);
                                else selected.remove(device.id);
                                prefs.edit().putStringSet(SmartHome.DEVICES, selected).apply();
                            } });
                    if (SmartHome.cameraTrigger(device.type)) {
                        final String key = SmartHome.cameraKey(prefs.getString(SmartHome.SERVER, ""), device.id);
                        final String automatic = SmartHome.matchCamera(device, catalog);
                        choose(entries, "Camera", "Preview for " + device.name, cameraIds.toArray(new String[0]),
                                cameraNames.toArray(new String[0]), null, new Val() {
                            @Override public String get() {
                                String value = prefs.getString(key, automatic);
                                return cameraIds.contains(value) ? value : "";
                            }
                        }, new Pick() {
                            @Override public void set(String value) { prefs.edit().putString(key, value).apply(); }
                        });
                    }
                }
                return entries;
            } };
        }
        return page;
    }

    private final android.util.LruCache<String, java.util.List<IslandSources.Choice>> islandSearchCache =
            new android.util.LruCache<>(24);
    private final java.util.Map<String, long[]> islandSearchFailures = new java.util.HashMap<>();

    private void islandCollection(Page page, final android.content.SharedPreferences prefs, final String title,
                                  final String type, final String key, final int limit) {
        Row row = page.add(title);
        row.value = new Val() { @Override public String get() {
            return String.valueOf(IslandSources.selection(prefs.getString(key, "")).size());
        } };
        row.action = new Runnable() { @Override public void run() {
            final java.util.Map<String, String> entries = IslandSources.selection(prefs.getString(key, ""));
            LinearLayout box = sheetBox(title, "shows".equals(type) ? "Add to the shows found in your For You history." : null);
            LinearLayout choices = islandChoiceList(box);
            View first = null;
            if (entries.size() < limit) {
                first = sheetButton("Add", false, new Runnable() { @Override public void run() {
                    islandSearch(prefs, type, title, "Enter a name.", key, limit);
                } });
                choices.addView(first);
            }
            for (final java.util.Map.Entry<String, String> entry : entries.entrySet()) {
                View remove = sheetButton("Remove " + entry.getValue(), true, new Runnable() {
                    @Override public void run() {
                        java.util.Map<String, String> saved = IslandSources.selection(prefs.getString(key, ""));
                        saved.remove(entry.getKey());
                        prefs.edit().putString(key, IslandSources.selection(saved)).remove(key + ".badge." + entry.getKey()).apply();
                        rebuild(focusedIndex(), 0);
                    }
                });
                if (first == null) first = remove;
                choices.addView(remove);
            }
            View done = sheetButton("Done", false, null);
            box.addView(done);
            openSheet(box, first == null ? done : first);
        } };
    }

    private LinearLayout islandChoiceList(LinearLayout box) {
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(choices);
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(230)));
        return choices;
    }

    private void islandSearch(final android.content.SharedPreferences prefs, final String type, final String title,
                              String prompt, final String key, final int limit) {
        final Page origin = page;
        final String profile = AppPrefs.currentId(this);
        askText(title, prompt, "", "Search", 100, false, new Pick() { @Override public void set(final String query) {
            final String source = type + ":" + profile + ":" + prefs.getLong(IslandInfo.TOKEN + ".revision", 0);
            final String cacheKey = source + ":" + query.toLowerCase(java.util.Locale.ROOT);
            java.util.List<IslandSources.Choice> cached = islandSearchCache.get(cacheKey);
            if (cached != null) {
                showIslandChoices(prefs, title, key, limit, cached);
                return;
            }
            final long[] failure = islandSearchFailures.containsKey(source) ? islandSearchFailures.get(source) : new long[2];
            if (!Backoff.mayRetry(failure[0], (int) failure[1], System.currentTimeMillis())) {
                say("Search is temporarily unavailable");
                return;
            }
            final String token = "area".equals(type) ? prefs.getString(IslandInfo.TOKEN, "") : "";
            LinearLayout box = sheetBox(title, "Searching…");
            View cancel = sheetButton("Cancel", false, null);
            box.addView(cancel);
            openSheet(box, cancel);
            final FrameLayout searching = sheet;
            Workers.NETWORK.execute(new Runnable() { @Override public void run() {
                java.util.List<IslandSources.Choice> matches;
                try { matches = IslandSources.search(type, query, token); }
                catch (Exception ignored) { matches = null; }
                final java.util.List<IslandSources.Choice> results = matches;
                runOnUiThread(new Runnable() { @Override public void run() {
                    if (isDestroyed()) return;
                    if (results == null) {
                        failure[0] = System.currentTimeMillis();
                        failure[1]++;
                        islandSearchFailures.put(source, failure);
                    } else {
                        islandSearchFailures.remove(source);
                        islandSearchCache.put(cacheKey, results);
                    }
                    if (sheet != searching || page != origin || !profile.equals(AppPrefs.currentId(SettingsActivity.this))) return;
                    closeSheet();
                    if (results == null) say("Search is temporarily unavailable");
                    else showIslandChoices(prefs, title, key, limit, results);
                } });
            } });
        } });
    }

    private void showIslandChoices(final android.content.SharedPreferences prefs, String title, final String key,
                                   final int limit, java.util.List<IslandSources.Choice> results) {
        if (results.isEmpty()) { say("No matches"); return; }
        LinearLayout box = sheetBox(title, null);
        LinearLayout choices = islandChoiceList(box);
        View first = null;
        for (final IslandSources.Choice result : results) {
            View choice = sheetButton(IslandSources.label(result.name, result.detail), false, new Runnable() {
                @Override public void run() {
                    if (key == null) {
                        prefs.edit().putString(IslandInfo.AREA, result.id)
                                .putString(IslandInfo.AREA + ".name", result.name).apply();
                    } else {
                        java.util.Map<String, String> entries = IslandSources.selection(prefs.getString(key, ""));
                        if (entries.size() < limit || entries.containsKey(result.id)) {
                            entries.put(result.id, result.name);
                            android.content.SharedPreferences.Editor edit = prefs.edit().putString(key, IslandSources.selection(entries));
                            if (result.badge.startsWith("https://")) edit.putString(key + ".badge." + result.id, result.badge);
                            edit.apply();
                        }
                    }
                    rebuild(focusedIndex(), 0);
                }
            });
            if (first == null) first = choice;
            choices.addView(choice);
        }
        box.addView(sheetButton("Cancel", false, null));
        openSheet(box, first);
    }

    private Page appsPage() {
        Page p = new Page("Apps", tileIcon(Glyph.GRID, Glyph.INDIGO));
        link(p, "Arrange Dock", Glyph.DOCK, Glyph.INDIGO, "Change the order of apps in the dock.", new Maker() { @Override public Page make() { return arrangePage(); } });
        p.section("Installed Apps");
        Row settings = choose(p, "Settings", "Where Settings appears.", new String[]{"dock", "shown"},
                new String[]{"In Dock", "In All Apps"}, null, new Val() {
                    @Override public String get() {
                        return AppPrefs.dock(SettingsActivity.this).contains(AppPrefs.SETTINGS_TILE) ? "dock" : "shown";
                    }
                }, new Pick() {
                    @Override public void set(String where) { place(AppPrefs.SETTINGS_TILE, where); }
                });
        settings.art = new Glyph(Glyph.SETTINGS, Glyph.SILVER).tint(Glyph.GRAPHITE);
        for (final String pkg : installedApps.values()) {
            Row r = choose(p, labelForApp(pkg), "Where this app appears.",
                    new String[]{"dock", "shown", "hidden"},
                    new String[]{"In Dock", "In All Apps", "Hidden"},
                    new String[]{"On the home screen, with a background behind it.",
                            "In the All Apps row (press ▼ on the home screen).",
                            "Not on the home screen. It stays installed."},
                    new Val() { @Override public String get() {
                        if (AppPrefs.dock(SettingsActivity.this).contains(pkg)) return "dock";
                        return AppPrefs.hidden(SettingsActivity.this).contains(pkg) ? "hidden" : "shown";
                    } },
                    new Pick() { @Override public void set(String where) { place(pkg, where); } });
            r.artPackage = pkg;
        }
        return p;
    }

    private void place(String pkg, String where) {
        List<String> dock = AppPrefs.dock(this);
        Set<String> hidden = AppPrefs.hidden(this);
        if (where.equals("dock")) {
            hidden.remove(pkg);
            if (!dock.contains(pkg)) {
                int at = dock.indexOf(AppPrefs.SETTINGS_TILE);           // new apps go just before Settings
                dock.add(at < 0 ? dock.size() : at, pkg);
            }
        } else {
            dock.remove(pkg);
            if (where.equals("hidden")) hidden.add(pkg); else hidden.remove(pkg);
        }
        AppPrefs.setDock(this, dock);
        AppPrefs.setHidden(this, hidden);
    }

    private Page arrangePage() {
        Page p = new Page("Arrange Dock", tileIcon(Glyph.DOCK, Glyph.INDIGO));
        p.about = "Press OK on an app, move it with ▲ ▼, then press OK again.";
        List<String> dock = AppPrefs.dock(this);
        for (int i = 0; i < dock.size(); i++) {
            final String pkg = dock.get(i);
            final int idx = i;
            Row r = p.add(pkg.equals(AppPrefs.SETTINGS_TILE) ? "Settings" : labelForApp(pkg));
            if (pkg.equals(AppPrefs.SETTINGS_TILE)) r.art = new Glyph(Glyph.SETTINGS, Glyph.SILVER).tint(Glyph.GRAPHITE);
            else r.artPackage = pkg;
            r.value = new Val() { @Override public String get() { return moving == idx ? "▲ ▼  Moving" : String.valueOf(idx + 1); } };
            r.action = new Runnable() { @Override public void run() { moving = moving == idx ? -1 : idx; rebuild(idx, 0); } };
        }
        return p;
    }

    private Page accountsPage() {
        Page p = new Page("Accounts", tileIcon(Glyph.PERSON, Glyph.GREEN));
        p.section("Signed In");
        Row plex = p.add("Plex");
        plex.about = feeds.plex.signedIn() ? "Your Continue Watching and Recently Added appear on the home screen." : "Sign in with a code at plex.tv/link to see your own library.";
        plex.value = new Val() { @Override public String get() {
            return feeds.plex.signedIn() ? (feeds.plex.serverName() != null ? feeds.plex.serverName() : "Signed In") : "Sign In";
        } };
        plex.action = new Runnable() { @Override public void run() {
            if (!feeds.plex.signedIn()) { linkPlex(); return; }
            confirm("Sign Out of Plex?", "Your Plex library will no longer appear on the home screen.", "Sign Out", new Runnable() { @Override public void run() {
                feeds.plex.signOut();
                rebuild(focusedIndex(), 0);
                say("Signed out of Plex");
            } });
        } };
        Row yt = p.add("YouTube");
        yt.about = !youtubeConfigured ? "Needs the one-time Google setup first."
                : feeds.youtube.signedIn() ? "Your subscriptions can play behind any app." : "Sign in with a code at google.com/device.";
        yt.value = new Val() { @Override public String get() {
            return !youtubeConfigured ? "Not Set Up" : feeds.youtube.signedIn() ? "Signed In" : "Sign In";
        } };
        yt.action = new Runnable() { @Override public void run() {
            if (!youtubeConfigured) { say("Needs the one-time Google setup first"); return; }
            if (!feeds.youtube.signedIn()) { linkYouTube(); return; }
            confirm("Sign Out of YouTube?", "Your subscriptions will no longer play on the home screen.", "Sign Out", new Runnable() { @Override public void run() {
                feeds.youtube.signOut();
                rebuild(focusedIndex(), 0);
                say("Signed out of YouTube");
            } });
        } };
        Row blockAds = p.add("Block YouTube ads");
        blockAds.about = "Blocking ads violates YouTube’s Terms of Service.";
        blockAds.value = new Val() { @Override public String get() {
            return AdShield.enabled(SettingsActivity.this) ? "On" : "Off";
        } };
        blockAds.action = new Runnable() { @Override public void run() {
            AppPrefs.p(SettingsActivity.this).edit().putBoolean(AdShield.KEY,
                    !AdShield.enabled(SettingsActivity.this)).apply();
            rebuild(focusedIndex(), 0);
        } };
        p.section("Artwork Services");
        Row tmdb = p.add("Movies & TV");
        tmdb.about = "Trending movies and shows, with HD backdrops, title logos and trailers, from TMDB. Needs a free API key from themoviedb.org.";
        tmdb.value = new Val() { @Override public String get() { return !serviceKey("tmdb_api_key").isEmpty() ? "Connected" : "Add Key"; } };
        tmdb.action = new Runnable() { @Override public void run() { editKey("Movies & TV", "Enter your TMDB API key (free at themoviedb.org).", "tmdb_api_key"); } };
        Row ratings = p.add("Ratings (OMDb)");
        ratings.about = "Rotten Tomatoes and IMDb ratings for movies and TV shows.";
        ratings.value = new Val() { @Override public String get() { return serviceKey(Ratings.KEY).isEmpty() ? "Add Key" : "Connected"; } };
        ratings.action = new Runnable() { @Override public void run() {
            editKey("Ratings (OMDb)", "Enter your OMDb API key from omdbapi.com.", Ratings.KEY);
        } };
        Row ytk = p.add("Trending on YouTube");
        ytk.about = "The most popular YouTube videos in your region. Needs a free YouTube Data API key from Google.";
        ytk.value = new Val() { @Override public String get() { return !serviceKey("youtube_api_key").isEmpty() ? "Connected" : "Add Key"; } };
        ytk.action = new Runnable() { @Override public void run() { editKey("Trending on YouTube", "Enter your YouTube Data API key (free from Google Cloud).", "youtube_api_key"); } };
        return p;
    }

    private Page airplayPage() {
        Page p = new Page("AirPlay", tileIcon(Glyph.AIRPLAY, Glyph.BLUE));
        p.about = "Mirror an iPhone, iPad or Mac from its Control Center → Screen Mirroring → “"
                + AppPrefs.tvName(this) + "”. Change the name in General.";
        Row on = p.add("AirPlay");
        on.value = new Val() { @Override public String get() { return AppPrefs.airplayOn(SettingsActivity.this) ? "On" : "Off"; } };
        on.action = new Runnable() { @Override public void run() { AppPrefs.setAirplayOn(SettingsActivity.this, !AppPrefs.airplayOn(SettingsActivity.this)); rebuild(focusedIndex(), 0); } };
        if (!AppPrefs.airplayOn(this)) return p;
        p.section("Security");
        Row code = p.add("Require Code");
        code.about = "On: a new iPhone, iPad or Mac must type the code shown on this TV the first time it mirrors. "
                + "Off: anyone on your network can mirror.";
        code.value = new Val() { @Override public String get() { return AppPrefs.airplayCode(SettingsActivity.this) ? "On" : "Off"; } };
        code.action = new Runnable() { @Override public void run() {
            AppPrefs.setAirplayCode(SettingsActivity.this, !AppPrefs.airplayCode(SettingsActivity.this));
            rebuild(focusedIndex(), 0);
        } };
        if (AppPrefs.airplayCode(this)) {
            Row forget = p.add("Forget Paired Devices");
            forget.about = "Every device will need the code again next time.";
            forget.action = new Runnable() { @Override public void run() {
                confirm("Forget Paired Devices?", "Every iPhone, iPad and Mac will need to type the code again next time.", "Forget", new Runnable() { @Override public void run() {
                    AppPrefs.forgetAirplayDevices(SettingsActivity.this);
                    say("Paired devices forgotten");
                } });
            } };
        }
        return p;
    }

    private Page remotesPage() {
        Page p = new Page("Remotes & Devices", tileIcon(Glyph.REMOTE, Glyph.GRAY));
        p.section("Control Center");
        Row on = p.add("Hold Back to Open");
        on.art = tileIcon(Glyph.TOGGLES, Glyph.DARK);
        on.about = "Hold Back on the remote, from anywhere, to open Control Center.";
        on.value = new Val() { @Override public String get() { return AppPrefs.ccOn(SettingsActivity.this) ? "On" : "Off"; } };
        on.action = new Runnable() { @Override public void run() {
            AppPrefs.setControlCenter(SettingsActivity.this, !AppPrefs.ccOn(SettingsActivity.this), AppPrefs.ccHoldMs(SettingsActivity.this));
            rebuild(focusedIndex(), 0);
        } };
        if (AppPrefs.ccOn(this)) {
            Row hold = choose(p, "Hold Time", "How long to hold Back before Control Center appears.",
                    new String[]{"1000", "2000", "3000", "4000", "5000"},
                    new String[]{"1 Second", "2 Seconds", "3 Seconds", "4 Seconds", "5 Seconds"},
                    new String[]{"Quickest, but easy to open by accident.", "Recommended.", null, null, "Hardest to open by accident."},
                    new Val() { @Override public String get() { return String.valueOf(AppPrefs.ccHoldMs(SettingsActivity.this) / 1000 * 1000); } },
                    new Pick() { @Override public void set(String ms) {
                        AppPrefs.setControlCenter(SettingsActivity.this, AppPrefs.ccOn(SettingsActivity.this), Integer.parseInt(ms));
                    } });
            hold.art = tileIcon(Glyph.TOGGLES, Glyph.DARK);
        }
        p.section("Bluetooth");
        Row bt = p.add("Pair a Device");
        bt.about = "Pair remotes, game controllers, keyboards and headphones.";
        bt.more = true;
        bt.action = new Runnable() { @Override public void run() { open(null, Settings.ACTION_BLUETOOTH_SETTINGS); } };
        return p;
    }

    private Page videoPage() {
        Page p = new Page("Video & Audio", tileIcon(Glyph.SUN, Glyph.ORANGE));
        p.about = "These open the TV's own hardware settings.";
        Row res = p.add("Resolution & HDR");
        res.more = true;
        res.action = new Runnable() { @Override public void run() { open(null, Settings.ACTION_DISPLAY_SETTINGS); } };
        Row snd = p.add("Sound");
        snd.art = tileIcon(Glyph.SPEAKER, Glyph.PINK);
        snd.more = true;
        snd.action = new Runnable() { @Override public void run() { open(null, Settings.ACTION_SOUND_SETTINGS); } };
        final String profile = AppPrefs.currentId(this);
        Row lyrics = choose(p, "Music Lyrics", "Choose which versions Haven uses for this profile.",
                new String[]{"CLEAN", "ALLOW", "PREFER", "EXPLICIT_ONLY"},
                new String[]{"Clean only", "Allow explicit", "Prefer explicit", "Explicit only"},
                new String[]{"Filter recordings marked explicit and skip unclassified mixes.",
                        "Play clean and explicit recordings.", AppPrefs.FIRST_PROFILE.equals(profile)
                            ? "Boost explicit tracks. Hip-Hop labels a fallback when an explicit upload is unavailable."
                            : "Give explicit recordings priority.", "Require videos labeled explicit or uncensored."},
                new Val() { @Override public String get() {
                    return AppPrefs.musicLyrics(SettingsActivity.this, profile).name();
                } },
                new Pick() { @Override public void set(String value) {
                    AppPrefs.musicLyrics(SettingsActivity.this, profile, value);
                } });
        lyrics.art = tileIcon(Glyph.SPEAKER, Glyph.PINK);
        Row ss = p.add("Screen Saver & Sleep");
        ss.art = tileIcon(Glyph.MOON, Glyph.INDIGO);
        ss.more = true;
        ss.action = new Runnable() { @Override public void run() { open(null, Settings.ACTION_DREAM_SETTINGS); } };
        return p;
    }

    private Page networkPage() {
        Page p = new Page("Network", tileIcon(Glyph.WIFI, Glyph.BLUE));
        final WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        final WifiInfo wi = wm == null ? null : wm.getConnectionInfo();
        Row wifi = p.add("Wi-Fi");
        wifi.about = "Choose a network, in Android's settings.";
        wifi.more = true;
        wifi.value = new Val() { @Override public String get() {
            if (wi == null || wi.getNetworkId() == -1) return "Not Connected";
            String ssid = wi.getSSID();
            return ssid == null || ssid.contains("unknown") ? "Connected" : ssid.replace("\"", "");
        } };
        wifi.action = new Runnable() { @Override public void run() { open(null, Settings.ACTION_WIFI_SETTINGS); } };
        p.section("Connection");
        Row ip = p.add("IP Address");
        ip.value = new Val() { @Override public String get() { return ipAddress(wi); } };
        Row sig = p.add("Signal");
        sig.value = new Val() { @Override public String get() {
            if (wi == null || wi.getNetworkId() == -1) return "—";
            int lvl = WifiManager.calculateSignalLevel(wi.getRssi(), 5);
            return new String[]{"Very Weak", "Weak", "Fair", "Good", "Excellent"}[Math.max(0, Math.min(4, lvl))] + " · " + wi.getLinkSpeed() + " Mbps";
        } };
        return p;
    }

    private Page aboutPage() {
        Page p = new Page("About", tileIcon(Glyph.INFO, Glyph.GRAY));
        final WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        info(p, "Name", AppPrefs.tvName(this));
        info(p, "Model", Build.MANUFACTURER + " " + Build.MODEL);
        info(p, "Android", Build.VERSION.RELEASE + " (" + Build.ID + ")");
        info(p, "Home", "Version " + appVersion);
        p.section("");
        info(p, "IP Address", ipAddress(wm == null ? null : wm.getConnectionInfo()));
        info(p, "Storage", storageInfo);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);
        info(p, "Memory", gb(mi.availMem) + " free of " + gb(mi.totalMem));
        long up = SystemClock.elapsedRealtime() / 60000;
        info(p, "Up Time", (up / 1440 > 0 ? up / 1440 + " d " : "") + (up / 60 % 24) + " h " + (up % 60) + " min");
        p.section("");
        Row credits = p.add("Artwork");
        credits.about = "TV data from TVmaze. This product uses the TMDB API but is not endorsed or certified by TMDB.";
        credits.value = new Val() { @Override public String get() { return "TVmaze · TMDB"; } };
        return p;
    }

    // ---- sign-in -------------------------------------------------------------------------

    private void linkPlex() { startLink("Plex", "plex.tv/link", false); }

    private void linkYouTube() { startLink("YouTube", "google.com/device", true); }

    private final class Link implements Runnable {
        final String what, site;
        final boolean youtube;
        String token;
        int attempts, interval;

        Link(String what, String site, boolean youtube) {
            this.what = what;
            this.site = site;
            this.youtube = youtube;
        }

        @Override public void run() {
            if (linkWorker != this) return;
            try {
                if (token == null) {
                    String[] result = youtube ? feeds.youtube.startLink() : feeds.plex.startLink();
                    token = result[0];
                    interval = youtube ? Integer.parseInt(result[3]) * 1000 : 2000;
                    postLinkCode(this, what, youtube ? result[2].replace("https://", "").replace("www.", "") : site, result[1]);
                } else if (youtube ? feeds.youtube.pollLink(token) : feeds.plex.pollLink(token)) {
                    finishLink(this, "Signed in", true);
                    return;
                } else if (++attempts >= (youtube ? 120 : 180)) {
                    finishLink(this, "Code expired. Try signing in again.", false);
                    return;
                }
                h.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (linkWorker == Link.this) Workers.NETWORK.execute(Link.this);
                    }
                }, interval);
            } catch (Exception e) {
                finishLink(this, "Couldn't sign in. Check the internet and try again.", false);
            }
        }
    }

    private void startLink(String what, String site, boolean youtube) {
        if (linkWorker != null) return;
        linkFocus = focusedIndex();
        showCode(what, site, "…");
        Link link = new Link(what, site, youtube);
        linkWorker = link;
        Workers.NETWORK.execute(link);
    }

    private void cancelLink() { linkWorker = null; }

    private void postLinkCode(final Link worker, final String what, final String site, final String code) {
        if (linkWorker != worker) return;
        h.post(new Runnable() { @Override public void run() {
            if (linkWorker == worker) showCode(what, site, code);
        } });
    }

    private void finishLink(final Link worker, final String message, final boolean signedIn) {
        if (linkWorker != worker) return;
        h.post(new Runnable() { @Override public void run() {
            if (linkWorker != worker) return;
            linkWorker = null;
            if (signedIn) feeds.refresh(true);
            rebuild(linkFocus, 0);
            say(message);
        } });
    }

    private void showCode(String what, String site, String code) {
        heading.setText("Sign In to " + what);
        list.removeAllViews();
        scroll.scrollTo(0, 0);
        caption.setText("This updates by itself once you've signed in. Press Back to cancel.");
        list.addView(label("On your phone or computer, go to", 16, Color.argb(190, 255, 255, 255), Weight.REGULAR));
        TextView s = label(site, 28, Color.WHITE, Weight.SEMIBOLD);
        s.setPadding(0, dp(6), 0, dp(26));
        list.addView(s);
        list.addView(label("and enter this code", 16, Color.argb(190, 255, 255, 255), Weight.REGULAR));
        TextView c = label(code, 56, Color.WHITE, Weight.SEMIBOLD);
        c.setLetterSpacing(0.18f);
        c.setPadding(0, dp(10), 0, 0);
        list.addView(c);
    }

    // ---- rows ----------------------------------------------------------------------------

    private void link(Page p, String title, int glyph, int[] color, String about, Maker sub) {
        Row r = p.add(title);
        r.art = tileIcon(glyph, color);
        r.about = about;
        r.sub = sub;
    }

    private void info(Page p, String title, final String value) {
        Row r = p.add(title);
        r.value = new Val() { @Override public String get() { return value; } };
    }

    /**
     * A row whose value is one of a few choices. OK opens the choices as their own page, with a ✓ on
     * the current one; picking one ticks it, then the page closes by itself — like Apple TV.
     */
    private Row choose(Page p, final String title, final String about, final String[] keys, final String[] labels,
                       final String[] notes, final Val current, final Pick pick) {
        final Drawable icon = p.icon;
        Row r = p.add(title);
        r.about = about;
        r.value = new Val() { @Override public String get() { return labelFor(keys, labels, current.get()); } };
        final Row row = r;
        r.sub = new Maker() { @Override public Page make() {
            Page c = new Page(title, row.art != null ? row.art : icon);
            c.about = about;
            String cur = current.get();
            for (int i = 0; i < keys.length; i++) {
                final String key = keys[i];
                if (key.equals(cur)) c.initialFocus = i;
                Row o = c.add(labels[i]);
                o.about = notes != null && notes[i] != null ? notes[i] : null;
                o.value = new Val() { @Override public String get() { return key.equals(current.get()) ? "✓" : ""; } };
                o.action = new Runnable() { @Override public void run() {
                    if (picking) return;
                    pick.set(key);
                    int at = focusedIndex();
                    rebuild(at, 0);
                    picking = true;                  // render() cleared it; set after so Back can't double-pop
                    h.postDelayed(new Runnable() { @Override public void run() { if (picking) pop(); } }, 320);
                } };
            }
            return c;
        } };
        return r;
    }

    private static String labelFor(String[] keys, String[] labels, String key) {
        for (int i = 0; i < keys.length; i++) if (keys[i].equals(key)) return labels[i];
        return "";
    }

    private View headerView(Row r) {
        TextView t = label(r.title.toUpperCase(Locale.ROOT), 13, 0x73FFFFFF, Weight.SEMIBOLD);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(24), 0, dp(24), dp(8));
        return t;
    }

    private LinearLayout rowPanel() {
        LinearLayout panel = new LinearLayout(this) {
            private final Paint separator = new Paint();
            private final int inset = dp(24);
            {
                separator.setColor(0x14FFFFFF);
            }

            @Override protected void dispatchDraw(Canvas canvas) {
                for (int i = 1; i < getChildCount(); i++) {
                    View above = getChildAt(i - 1);
                    View below = getChildAt(i);
                    if (above.isFocused() || below.isFocused()) continue;
                    int y = below.getTop();
                    canvas.drawRect(inset, y, getWidth() - inset, y + 1, separator);
                }
                super.dispatchDraw(canvas);
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        panel.setBackground(pill(PANEL_COLOR, 18));
        return panel;
    }

    private void centerRow(final View row) {
        final ScrollView activeScroll = scroll;
        scroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                activeScroll.getViewTreeObserver().removeOnPreDrawListener(this);
                if (scroll != activeScroll || !row.isAttachedToWindow() || !row.isFocused()) return true;
                row.getDrawingRect(focusBounds);
                scroll.offsetDescendantRectToMyCoords(row, focusBounds);
                int y = focusBounds.centerY() - Math.round(scroll.getHeight() * 0.45f);
                int max = Math.max(0, list.getHeight() - scroll.getHeight());
                int target = Math.max(0, Math.min(y, max));
                if (MorphText.reduced(SettingsActivity.this)) rowScroll.snap(target);
                else if (scroll.getScrollY() != target) rowScroll.to(target, remote.settle(row));
                return true;
            }
        });
    }

    private View rowView(final Row r, final int index, final boolean chip) {
        final LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setFocusable(true);
        v.setTag(index);
        v.setMinimumHeight(dp(chip ? 52 : 66));
        v.setPadding(dp(chip ? 14 : 24), 0, dp(chip ? 14 : 24), 0);
        final int background = chip ? PANEL_COLOR : Color.TRANSPARENT;
        final GradientDrawable bg = pill(background, chip ? 26 : 16);
        v.setBackground(bg);
        softShadow(v);
        final TextView t = label(r.title, chip ? 16 : 19, Color.WHITE, Weight.MEDIUM);
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String value = r.value == null ? "" : r.value.get();
        final boolean check = "✓".equals(value);
        final int valColor = check ? Color.WHITE : 0x8CFFFFFF;
        final TextView val = label(value, check ? 20 : 17, valColor, check ? Weight.SEMIBOLD : Weight.REGULAR);
        val.setMaxLines(1);
        val.setEllipsize(android.text.TextUtils.TruncateAt.END);
        val.setMaxWidth(dp(240));
        if (r.value != null && !check) val.setMinWidth(dp(116));
        val.setPadding(dp(chip ? 6 : 16), 0, 0, 0);
        v.addView(val);
        r.valueView = val;
        final boolean chevron = r.sub != null || r.more;
        final TextView more = label(chevron ? "›" : "", 22, 0x59FFFFFF, Weight.MEDIUM);
        more.setPadding(chevron ? dp(12) : 0, 0, 0, dp(2));
        v.addView(more);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (chip) {
            lp.width = 0;
            lp.weight = 1;
            lp.setMargins(dp(5), dp(5), dp(5), dp(5));
            bg.setColor(check ? 0x45FFFFFF : background);
            v.setContentDescription(check ? r.title + ", selected" : r.title);
        }
        v.setLayoutParams(lp);
        final boolean actionable = r.action != null || r.sub != null;
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean has) {
                boolean lit = has && actionable;
                bg.setColor(lit ? FOCUS_COLOR : has ? 0x24FFFFFF : chip && check ? 0x45FFFFFF : background);
                t.setTextColor(lit ? Color.BLACK : Color.WHITE);
                val.setTextColor(lit ? (check ? Color.BLACK : 0x8C000000) : valColor);
                more.setTextColor(lit ? 0x66000000 : 0x59FFFFFF);
                lift(view, lit, 1.06f);
                if (view.getParent() instanceof View) ((View) view.getParent()).invalidate();
                if (has) {
                    showArt(r);
                    centerRow(view);
                }
            }
        });
        if (actionable) v.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View view) {
            if (!view.isAttachedToWindow() || sheet != null || picking || linkWorker != null) return;
            if (r.sub != null) push(r.sub, 1);
            else if (r.action != null) r.action.run();
        } });
        return v;
    }

    // ---- sheets: Apple-style questions and text entry ------------------------------------

    /** Asks before something that can't be undone. The safe choice (Cancel) is focused first. */
    private void confirm(String title, String message, String verb, final Runnable yes) {
        LinearLayout box = sheetBox(title, message);
        View cancel = sheetButton("Cancel", false, null);
        box.addView(sheetButton(verb, true, yes));
        box.addView(cancel);
        openSheet(box, cancel);
    }

    private void askMaskedText(String title, String message, String current, Pick done) {
        askText(title, message, current, "Save", 512, true, true, done);
    }

    private void askText(String title, String message, String current, String verb, int max,
                         boolean secret, Pick done) {
        askText(title, message, current, verb, max, secret, false, done);
    }

    private void askText(String title, String message, String current, String verb, final int max,
                         final boolean secret, boolean masked, final Pick done) {
        final LinearLayout box = sheetBox(title, message);
        final EditText in = new EditText(this);
        in.setText(current);
        in.setSelectAllOnFocus(true);
        in.setSingleLine(true);
        in.setTextColor(Color.WHITE);
        in.setHintTextColor(Color.argb(90, 255, 255, 255));
        in.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        in.setGravity(Gravity.CENTER);
        in.setPadding(dp(18), dp(14), dp(18), dp(14));
        in.setInputType(secret ? InputType.TYPE_CLASS_TEXT | (masked ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        in.setTypeface(typeface(Weight.REGULAR));
        in.setImeOptions(EditorInfo.IME_ACTION_DONE);
        final GradientDrawable field = pill(0x1AFFFFFF, 14);
        in.setBackground(field);
        in.setOnFocusChangeListener(new View.OnFocusChangeListener() { @Override public void onFocusChange(View view, boolean has) {
            field.setStroke(dp(2), has ? 0xD9FFFFFF : Color.TRANSPARENT);
        } });
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fl.bottomMargin = dp(18);
        box.addView(in, fl);
        final Runnable save = new Runnable() { @Override public void run() {
            if (sheet == null || box.getParent() != sheet) return;
            String s = in.getText().toString().trim();
            if (s.isEmpty() && !secret) {
                in.requestFocus();
                in.setError("Enter a name");
                return;
            }
            closeSheet();
            done.set(max > 0 && s.length() > max ? s.substring(0, max) : s);
        } };
        in.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView tv, int id, KeyEvent ev) {
                if (ev != null) {
                    if (ev.getKeyCode() != KeyEvent.KEYCODE_ENTER && ev.getKeyCode() != KeyEvent.KEYCODE_NUMPAD_ENTER) return false;
                    if (ev.getAction() == KeyEvent.ACTION_DOWN && ev.getRepeatCount() == 0) save.run();
                } else {
                    if (id != EditorInfo.IME_ACTION_DONE) return false;
                    save.run();
                }
                return true;
            }
        });
        box.addView(sheetButton(verb, false, save, false));
        box.addView(sheetButton("Cancel", false, null));
        openSheet(box, in);
    }

    private LinearLayout sheetBox(String title, String message) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setClipChildren(false);
        box.setClipToPadding(false);
        box.setBackground(pill(PANEL_COLOR, 18));
        box.setPadding(dp(24), dp(24), dp(24), dp(14));
        TextView t = label(title, 26, Color.WHITE, Weight.SEMIBOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, dp(message == null ? 26 : 10));
        box.addView(t);
        if (message != null) {
            TextView m = label(message, 15, CAPTION_COLOR, Weight.REGULAR);
            m.setGravity(Gravity.CENTER);
            m.setLineSpacing(0, 1.25f);
            m.setPadding(0, 0, 0, dp(28));
            box.addView(m);
        }
        return box;
    }

    private View sheetButton(String text, boolean destructive, Runnable action) {
        return sheetButton(text, destructive, action, true);
    }

    private View sheetButton(String text, final boolean destructive, final Runnable action, final boolean dismiss) {
        final int normalColor = destructive ? 0xFFFF453A : Color.WHITE;
        final int focusedColor = destructive ? 0xFFD70015 : Color.BLACK;
        final TextView b = label(text, 19, normalColor, Weight.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setFocusable(true);
        b.setMinimumHeight(dp(66));
        b.setPadding(dp(24), 0, dp(24), 0);
        final GradientDrawable bg = pill(0x1AFFFFFF, 16);
        b.setBackground(bg);
        softShadow(b);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() { @Override public void onFocusChange(View view, boolean has) {
            bg.setColor(has ? FOCUS_COLOR : 0x1AFFFFFF);
            b.setTextColor(has ? focusedColor : normalColor);
            lift(view, has, 1.05f);
        } });
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View view) {
            android.view.ViewParent parent = view.getParent();
            while (parent instanceof View && parent != sheet) parent = parent.getParent();
            if (sheet == null || parent != sheet) return;
            if (dismiss) closeSheet();
            if (action != null) action.run();
        } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private void openSheet(LinearLayout box, final View focus) {
        if (sheet != null) closeSheet();
        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(0x99000000);
        scrim.setClipChildren(false);
        scrim.setElevation(dp(19));
        scrim.setClickable(true);
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(470), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        scrim.addView(box, bl);
        beforeSheet = getCurrentFocus();
        list.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);   // focus can't wander behind the sheet
        root.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sheet = scrim;
        scrim.setAlpha(0f);
        com.homeswitch.motion.Motion.transform(box, 0, dp(16), .97f, 380, true);
        com.homeswitch.motion.Motion.transform(box, 0, 0, 1, 380, false);
        com.homeswitch.motion.Motion.fade(scrim, 1, MorphText.reduced(this) ? Motion.REDUCED : 300, null);
        focus.requestFocus();
    }

    private void closeSheet() {
        if (sheet == null) return;
        final FrameLayout s = sheet;
        InputMethodManager ime = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (ime != null) ime.hideSoftInputFromWindow(s.getWindowToken(), 0);
        s.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        sheet = null;
        list.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        com.homeswitch.motion.Motion.transform(s.getChildAt(0), 0, dp(16), .97f, 380, false);
        com.homeswitch.motion.Motion.fade(s, 0, MorphText.reduced(this) ? Motion.REDUCED : 380, new Runnable() {
            @Override public void run() { root.removeView(s); }
        });
        if (beforeSheet != null && beforeSheet.isAttachedToWindow()) beforeSheet.requestFocus();
        beforeSheet = null;
    }

    // ---- helpers -------------------------------------------------------------------------

    private void editName() {
        askText("TV Name", "How this TV appears in AirPlay and on your network.", AppPrefs.tvName(this), "Done", 30, false,
                new Pick() { @Override public void set(String n) {
                    AppPrefs.setTvName(SettingsActivity.this, n);
                    rebuild(focusedIndex(), 0);
                } });
    }

    private String serviceKey(String name) {
        String key = serviceKeys.get(name);
        return key == null ? "" : key;
    }

    private void editKey(String title, String message, final String name) {
        askText(title, message, serviceKey(name), "Save", 0, true, new Pick() { @Override public void set(String key) {
            feeds.trending.setKey(name, key);
            serviceKeys.put(name, key.trim());
            rebuild(focusedIndex(), 0);
            if (Ratings.KEY.equals(name)) {
                say(key.isEmpty() ? "Key removed" : "Key saved");
            } else {
                say(key.isEmpty() ? "Key removed" : "Saved. Downloading artwork…");
                feeds.refresh(true);
            }
        } });
    }

    /** A small confirmation that floats up from the bottom and fades away. */
    private void say(String s) {
        notice.setText(s);
        notice.animate().cancel();
        notice.setTranslationY(dp(16));
        notice.animate().withLayer().alpha(1f).translationY(0).setStartDelay(0).setDuration(220).setInterpolator(new DecelerateInterpolator()).withEndAction(new Runnable() {
            @Override public void run() { notice.animate().withLayer().alpha(0f).setStartDelay(1800).setDuration(400).withEndAction(null).start(); }
        }).start();
    }

    private void open(String pkg, String action) {
        Intent settings = new Intent(action);
        if (!Launch.open(this, null, pkg, settings)) say(Launch.notice("Settings"));
    }

    private Drawable tileIcon(int glyph, int[] color) { return new Glyph(glyph, color); }

    private GradientDrawable pill(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(radius));
        d.setColor(color);
        return d;
    }

    private static String appLabel(PackageManager pm, String pkg) {
        try { return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); } catch (Exception e) { return pkg; }
    }

    private static Drawable appArt(PackageManager pm, String pkg) {
        try {
            Drawable d = pm.getApplicationBanner(pkg);
            if (d == null) {
                Intent l = pm.getLeanbackLaunchIntentForPackage(pkg);
                if (l != null && l.getComponent() != null) d = pm.getActivityBanner(l.getComponent());
            }
            return d != null ? d : pm.getApplicationIcon(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    private static String sourceLabel(String s) {
        switch (s) {
            case Feeds.APP: return "Automatic";
            case TrendingClient.TOP15: return "Top YouTube Videos";
            case TrendingClient.TRAILERS: return "Movie Trailers";
            case Feeds.YT_ALL: return "Trailers & Creators";
            case TrendingClient.FEATURED: return "Trailers & Hits";
            case TrendingClient.CREATORS: return "Top Creators";
            case TrendingClient.POPULAR: return "Popular Shows";
            case TrendingClient.SABC: return "SABC Shows";
            case TrendingClient.MITV: return "Top Shows";
            case TrendingClient.YOUTUBE: return "Trending on YouTube";
            case TrendingClient.MOVIES: return "Trending Movies";
            case TrendingClient.TV: return "Trending Shows";
            case Feeds.MIXED: return "A Bit of Everything";
            case ShelfItem.YOUTUBE: return "My Subscriptions";
            case ShelfItem.PLEX: return "My Plex";
            default: return "None";
        }
    }

    private static String sourceNote(String s) {
        switch (s) {
            case Feeds.APP: return "Picks what suits the app: its own channel, trailers, or top creators.";
            case TrendingClient.TOP15: return "This week's most-watched videos from popular creators.";
            case TrendingClient.TRAILERS: return "The most-watched new trailers from the big studios.";
            case TrendingClient.SABC: return "The top 10 shows from SABC 1, 2 and 3.";
            case TrendingClient.POPULAR: return "Popular shows airing this week, with HD artwork.";
            case Feeds.MIXED: return "A mix of trailers, shows and videos.";
            case ShelfItem.PLEX: return "Your Continue Watching and Recently Added. Needs Plex in Accounts.";
            case ShelfItem.YOUTUBE: return "New videos from channels you follow. Needs YouTube in Accounts.";
            default: return "Plain black. Calmest, and lightest on the box.";
        }
    }

    private static String ipAddress(WifiInfo wi) {
        if (wi == null || wi.getIpAddress() == 0) return "—";
        int ip = wi.getIpAddress();
        return String.format(Locale.US, "%d.%d.%d.%d", ip & 0xff, (ip >> 8) & 0xff, (ip >> 16) & 0xff, (ip >> 24) & 0xff);
    }

    private static String gb(long bytes) { return String.format(Locale.US, "%.1f GB", bytes / 1e9); }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    private void softShadow(View view) {
        view.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        if (Build.VERSION.SDK_INT >= 28) {
            view.setOutlineSpotShadowColor(0x99000000);
            view.setOutlineAmbientShadowColor(0x55000000);
        }
    }

    private void lift(View view, boolean focused, float scale) {
        boolean reduced = MorphText.reduced(this);
        view.setElevation(focused && !reduced && !fastFocus ? dp(18) : 0);
        com.homeswitch.motion.Motion.focus(view, focused ? scale : 1f, 0, remote.settle(view), false);
    }

    private Typeface typeface(Weight weight) {
        if (weight.typeface == null) {
            try {
                weight.typeface = Typeface.createFromAsset(getAssets(), weight.asset);
            } catch (RuntimeException e) {
                weight.typeface = Typeface.create(weight.fallback, Typeface.NORMAL);
            }
        }
        return weight.typeface;
    }

    private TextView label(String s, int sp, int color, Weight weight) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(typeface(weight));
        return t;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
