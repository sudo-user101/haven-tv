package com.homeswitch.apex;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Apex: storage cleaner, activity manager and server diagnostics for the Bedroom TV.
 * tvOS-style: a calm sidebar on the left, content on the right; focus lifts and turns white.
 */
public class ApexActivity extends Activity {

    private static final String[] TABS = {"Overview", "Storage", "Performance", "This TV", "Servers"};
    private static final int OVERVIEW = 0, STORAGE = 1, ACTIVITY = 2, TV = 3, SERVERS = 4;
    /** Apps Apex will never force-stop: the TV itself and the Bedroom TV apps. */
    private static final Set<String> PROTECTED = new HashSet<>(Arrays.asList(
            "com.homeswitch.tv", "com.homeswitch.launcher", "com.homeswitch.airplay", "com.homeswitch.apex",
            "com.google.android.gms", "com.android.systemui", "com.google.android.tvlauncher",
            "com.google.android.inputmethod.latin", "com.tailscale.ipn", "android"));

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();   // shell + storage
    private final ExecutorService net = Executors.newSingleThreadExecutor();    // server checks + internet

    private AdbShell sh;
    private TvStats stats;
    private Storage storage;
    private Cleaner cleaner;
    private Watch watch;
    private volatile List<TvStats.Proc> procs = new ArrayList<>();
    private volatile long procsAt;
    private volatile boolean bootstrapped;

    private int tab = -1;
    private final TextView[] navItems = new TextView[TABS.length];
    private LinearLayout content;
    private ScrollView scroll;
    private TextView statusText;
    private Ui.Dot statusDot;
    private final List<Runnable> binders = new ArrayList<>();
    private String note;            // one-off message shown on the Storage / Activity page (e.g. "Freed 600 MB")
    private boolean busy;

    // ---- lifecycle ---------------------------------------------------------------------

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        sh = AdbShell.get(this);
        stats = new TvStats(this);
        storage = new Storage(this);
        cleaner = new Cleaner(this);
        watch = Watch.get(this);
        WatchReceiver.schedule(this);
        PerformanceService.start(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(30, 30, 35), Color.rgb(12, 12, 14)}));

        // header: mark + name on the left, status pill + clock on the right
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        // The Apex icon
        android.widget.ImageView mark = new android.widget.ImageView(this);
        mark.setImageResource(getResources().getIdentifier("apex_icon", "drawable", getPackageName()));
        mark.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(8)); }
        });
        mark.setClipToOutline(true);
        header.addView(mark, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView name = label("Apex", 22, Color.WHITE, true);
        TextView name2 = label("  Activity Manager", 22, 0xFF8CDB9E, false);
        name.setPadding(dp(10), 0, 0, 0);
        header.addView(name);
        header.addView(name2);
        TextView by = label("   by CyberNet Labs", 13, Ui.TEXT3, false);
        header.addView(by);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(10), dp(5), dp(14), dp(5));
        GradientDrawable pb = new GradientDrawable();
        pb.setCornerRadius(dp(16));
        pb.setColor(Ui.CARD);
        pill.setBackground(pb);
        statusDot = new Ui.Dot(this);
        pill.addView(statusDot, new LinearLayout.LayoutParams(dp(12), dp(12)));
        statusText = label("Checking…", 13, Ui.TEXT, false);
        statusText.setPadding(dp(8), 0, 0, 0);
        pill.addView(statusText);
        header.addView(pill);
        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("h:mm a");
        clock.setFormat24Hour("HH:mm");
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        clock.setTextColor(Ui.TEXT);
        clock.setPadding(dp(18), 0, 0, 0);
        header.addView(clock);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        hl.setMargins(dp(44), dp(28), dp(44), 0);
        root.addView(header, hl);

        LinearLayout body = new LinearLayout(this);
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        nav.setPadding(dp(34), dp(6), dp(14), 0);
        for (int i = 0; i < TABS.length; i++) nav.addView(navItem(i));
        body.addView(nav, new LinearLayout.LayoutParams(dp(210), ViewGroup.LayoutParams.MATCH_PARENT));

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(40));
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setPadding(dp(14), dp(6), dp(48), dp(120));
        scroll.addView(content);
        body.addView(scroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        bl.topMargin = dp(84);
        root.addView(body, bl);

        splash(root);
        setContentView(root);
        showTab(OVERVIEW, false);
        navItems[OVERVIEW].requestFocus();
    }

    /**
     * Opening screen: the icon on a soft glow, "Apex Activity Manager", and a gold, widely spaced
     * "BY CYBERNET LABS" between fine gold rules — the letters drift together as they appear.
     */
    private void splash(FrameLayout root) {
        final int GOLD = 0xFFE6C096;
        final FrameLayout sp = new FrameLayout(this);
        sp.setClickable(true);
        android.graphics.drawable.GradientDrawable glow = new android.graphics.drawable.GradientDrawable();
        glow.setGradientType(android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientRadius(dp(520));
        glow.setGradientCenter(0.5f, 0.42f);
        glow.setColors(new int[]{0xFF183A30, 0xFF0F1D1E, 0xFF0A1213});
        sp.setBackground(glow);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        final android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageResource(getResources().getIdentifier("apex_icon", "drawable", getPackageName()));
        icon.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(30)); }
        });
        icon.setClipToOutline(true);
        icon.setElevation(dp(24));
        col.addView(icon, new LinearLayout.LayoutParams(dp(150), dp(150)));

        final LinearLayout name = new LinearLayout(this);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(30), 0, 0);
        TextView n1 = label("Apex ", 34, Color.WHITE, true);
        TextView n2 = label("Activity Manager", 34, 0xFF8CDB9E, false);
        n1.setLetterSpacing(0.01f); n2.setLetterSpacing(0.01f);
        name.addView(n1);
        name.addView(n2);
        col.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final LinearLayout byRow = new LinearLayout(this);
        byRow.setGravity(Gravity.CENTER_VERTICAL);
        byRow.setPadding(0, dp(18), 0, 0);
        final View ruleL = new View(this), ruleR = new View(this);
        ruleL.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x00E6C096, 0xB3E6C096}));
        ruleR.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xB3E6C096, 0x00E6C096}));
        final TextView by = label("BY  CYBERNET  LABS", 13, GOLD, true);
        by.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        by.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        by.setPadding(dp(16), 0, dp(16), 0);
        byRow.addView(ruleL, new LinearLayout.LayoutParams(dp(56), Math.max(1, dp(1))));
        byRow.addView(by);
        byRow.addView(ruleR, new LinearLayout.LayoutParams(dp(56), Math.max(1, dp(1))));
        col.addView(byRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sp.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        root.addView(sp, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // choreography
        android.view.animation.Interpolator soft = new DecelerateInterpolator(2f);
        icon.setScaleX(0.9f); icon.setScaleY(0.9f); icon.setAlpha(0f);
        icon.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(800).setInterpolator(soft).start();
        name.setAlpha(0f); name.setTranslationY(dp(10));
        name.animate().alpha(1f).translationY(0).setStartDelay(350).setDuration(700).setInterpolator(soft).start();
        by.setAlpha(0f);
        ruleL.setScaleX(0f); ruleR.setScaleX(0f);
        ruleL.setPivotX(dp(56)); ruleR.setPivotX(0);
        ruleL.animate().scaleX(1f).setStartDelay(800).setDuration(900).setInterpolator(soft).start();
        ruleR.animate().scaleX(1f).setStartDelay(800).setDuration(900).setInterpolator(soft).start();
        android.animation.ValueAnimator track = android.animation.ValueAnimator.ofFloat(0.75f, 0.42f);
        track.setStartDelay(750);
        track.setDuration(1300);
        track.setInterpolator(soft);
        track.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                by.setLetterSpacing((float) a.getAnimatedValue());
                by.setAlpha(Math.min(1f, a.getAnimatedFraction() * 1.6f));
            }
        });
        track.start();
        sp.animate().alpha(0f).setStartDelay(2700).setDuration(600).withEndAction(new Runnable() {
            @Override public void run() { ViewGroup p = (ViewGroup) sp.getParent(); if (p != null) p.removeView(sp); }
        }).start();
    }

    @Override protected void onResume() {
        super.onResume();
        WatchReceiver.appInFront = true;
        work.execute(new Runnable() { @Override public void run() { bootstrapHelper(); } });
        h.post(tick);
        h.post(slowTick);
    }

    @Override protected void onPause() {
        WatchReceiver.appInFront = false;
        h.removeCallbacks(tick);
        h.removeCallbacks(slowTick);
        super.onPause();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (com.homeswitch.reliability.HavenApplication.runningLow(level)) storage.trimMemory();
    }

    @Override protected void onDestroy() {
        work.shutdownNow();
        net.shutdownNow();
        super.onDestroy();
    }

    /** Connect the helper (first time: the TV asks to allow it) and give Apex its own permissions. */
    private void bootstrapHelper() {
        if (!sh.ready()) {
            runOnUiThread(new Runnable() { @Override public void run() { refreshBinders(); } });
            sh.connect();
        }
        RemoteButtons.sync(this, sh);
        if (sh.ready() && !bootstrapped) {
            String me = getPackageName();
            sh.quiet("appops set " + me + " GET_USAGE_STATS allow; appops set " + me + " MANAGE_EXTERNAL_STORAGE allow; "
                    + "appops set " + me + " SYSTEM_ALERT_WINDOW allow; pm grant " + me + " android.permission.ACCESS_FINE_LOCATION", 8000);
            bootstrapped = true;
            storage.scannedAt = 0;               // rescan with the new access
        }
        runOnUiThread(new Runnable() { @Override public void run() { rebuild(); } });
    }

    /** Every 3 s: live numbers. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            work.execute(new Runnable() {
                @Override public void run() {
                    stats.sample(sh);
                    stats.sampleNetwork();
                    boolean wantProcs = (tab == ACTIVITY && System.currentTimeMillis() - procsAt > 6000)
                            || (tab == OVERVIEW && System.currentTimeMillis() - procsAt > 20_000);
                    if (wantProcs && sh.ready()) { procs = TvStats.apps(sh); procsAt = System.currentTimeMillis(); }
                    final boolean rebuildProcs = wantProcs && tab == ACTIVITY;
                    runOnUiThread(new Runnable() { @Override public void run() {
                        if (rebuildProcs && !busy) rebuild(); else refreshBinders();
                    } });
                }
            });
            h.postDelayed(this, 3000);
        }
    };

    /** Every 30 s: internet latency; servers every 3 min; storage rescan when stale. */
    private final Runnable slowTick = new Runnable() {
        @Override public void run() {
            net.execute(new Runnable() { @Override public void run() { stats.sampleInternet(); } });
            if (System.currentTimeMillis() - watch.checkedAt > 3 * 60_000) checkServers();
            if (System.currentTimeMillis() - storage.scannedAt > 5 * 60_000) scanStorage();
            h.postDelayed(this, 30_000);
        }
    };

    private void checkServers() {
        if (watch.checking) return;
        net.execute(new Runnable() {
            @Override public void run() {
                watch.runAll(sh);
                runOnUiThread(new Runnable() { @Override public void run() {
                    if (tab == SERVERS || tab == OVERVIEW) rebuild(); else refreshBinders();
                } });
            }
        });
        if (tab == SERVERS) refreshBinders();
    }

    private void scanStorage() {
        if (storage.scanning) return;
        storage.scanning = true;
        work.execute(new Runnable() {
            @Override public void run() {
                storage.scan(sh);
                runOnUiThread(new Runnable() { @Override public void run() { if (tab == STORAGE && !busy) rebuild(); } });
                List<Storage.AppSize> apps;
                synchronized (storage) { apps = new ArrayList<>(storage.appList); }
                cleaner.scan(sh, apps);
                runOnUiThread(new Runnable() { @Override public void run() {
                    if ((tab == STORAGE || tab == OVERVIEW) && !busy) rebuild(); else refreshBinders();
                } });
            }
        });
    }

    // ---- navigation --------------------------------------------------------------------

    private TextView navItem(final int i) {
        final TextView t = label(TABS[i], 17, Ui.TEXT2, false);
        t.setPadding(dp(18), dp(11), dp(18), dp(11));
        t.setFocusable(true);
        final GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(Color.TRANSPARENT);
        t.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(4);
        t.setLayoutParams(lp);
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                if (has && tab != i && !rebuilding) showTab(i, true);
                styleNav();
                v.animate().scaleX(has ? 1.05f : 1f).scaleY(has ? 1.05f : 1f).setDuration(160).start();
            }
        });
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { View f = firstFocusable(content); if (f != null) f.requestFocus(); }
        });
        navItems[i] = t;
        return t;
    }

    private void styleNav() {
        for (int i = 0; i < navItems.length; i++) {
            TextView t = navItems[i];
            boolean focused = t.hasFocus(), current = i == tab;
            ((GradientDrawable) t.getBackground()).setColor(focused ? Color.argb(245, 255, 255, 255) : current ? Ui.CARD : Color.TRANSPARENT);
            t.setTextColor(focused ? Color.BLACK : current ? Color.WHITE : Ui.TEXT2);
            t.setTypeface(Typeface.create(current || focused ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        }
    }

    private void showTab(int i, boolean animate) {
        tab = i;
        note = null;
        rebuildPage(animate);
        styleNav();
        if (i == STORAGE) sMode = S_HUB;
        if (i == STORAGE && System.currentTimeMillis() - storage.scannedAt > 60_000) scanStorage();
        if (i == SERVERS && System.currentTimeMillis() - watch.checkedAt > 60_000) checkServers();
        if (i == ACTIVITY) procsAt = 0;
    }

    /** Rebuild the current page keeping focus on the same item (by tag). */
    private void rebuild() {
        View f = getCurrentFocus();
        Object tag = f != null && isIn(f, content) ? f.getTag() : null;
        int scrollY = scroll.getScrollY();
        rebuildPage(false);
        scroll.scrollTo(0, scrollY);
        if (tag != null) {
            View again = content.findViewWithTag(tag);
            if (again != null) again.requestFocus();
            else { View first = firstFocusable(content); if (first != null) first.requestFocus(); }
        }
    }

    private boolean rebuilding;

    private void rebuildPage(boolean animate) {
        binders.clear();
        // Removing the focused row makes Android jump focus to the first sidebar item; while we
        // rebuild, the sidebar must not take that as "switch tab".
        boolean hadFocus = content.hasFocus();
        rebuilding = true;
        content.removeAllViews();
        switch (tab) {
            case OVERVIEW: overview(); break;
            case STORAGE: storagePage(); break;
            case ACTIVITY: performancePage(); break;
            case TV: tvPage(); break;
            case SERVERS: serversPage(); break;
        }
        refreshBinders();
        rebuilding = false;
        if (hadFocus && !content.hasFocus() && tab >= 0) {
            View f = firstFocusable(content);
            if (f != null) f.requestFocus(); else navItems[tab].requestFocus();
        }
        if (animate) {
            content.setAlpha(0f);
            content.setTranslationY(dp(14));
            content.animate().alpha(1f).translationY(0).setDuration(260).setInterpolator(new DecelerateInterpolator(1.6f)).start();
            scroll.scrollTo(0, 0);
        }
    }

    private void refreshBinders() {
        for (Runnable r : binders) try { r.run(); } catch (Exception e) { android.util.Log.d("Apex", "Could not bind status view", e); }
        updateStatusPill();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        View f = getCurrentFocus();
        if (e.getAction() == KeyEvent.ACTION_DOWN && f != null && isIn(f, content)) {
            int k = e.getKeyCode();
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                View next = f.focusSearch(View.FOCUS_LEFT);
                if (next == null || !isIn(next, content)) { navItems[tab].requestFocus(); return true; }
            }
            if (k == KeyEvent.KEYCODE_BACK) {
                if (storageBack()) return true;
                navItems[tab].requestFocus(); scroll.smoothScrollTo(0, 0); return true;
            }
        }
        if (e.getAction() == KeyEvent.ACTION_UP && e.getKeyCode() == KeyEvent.KEYCODE_BACK && f != null && isIn(f, content)) return true;
        return super.dispatchKeyEvent(e);
    }

    private static boolean isIn(View v, View parent) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == parent) return true;
        return false;
    }

    private static View firstFocusable(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE) continue;
            if (c.isFocusable()) return c;
            if (c instanceof ViewGroup) { View x = firstFocusable((ViewGroup) c); if (x != null) return x; }
        }
        return null;
    }

    // ---- status pill -------------------------------------------------------------------

    private List<String[]> issues() {        // {text, "warn"|"down"}
        List<String[]> out = new ArrayList<>();
        for (Watch.Check c : watch.results()) {
            if (!c.important) continue;
            if (c.state == Watch.DOWN) out.add(new String[]{c.name + " is down", "down"});
            else if (c.state == Watch.WARN) out.add(new String[]{c.name + ": " + c.value, "warn"});
        }
        long[] ft = Storage.freeTotal();
        if (ft[0] < ft[1] * 0.10) out.add(new String[]{"Storage almost full", "down"});
        else if (ft[0] < ft[1] * 0.15) out.add(new String[]{"Storage getting full", "warn"});
        if (stats.temp > 80) out.add(new String[]{"TV is running hot", "warn"});
        return out;
    }

    private void updateStatusPill() {
        List<String[]> is = issues();
        int down = 0;
        for (String[] x : is) if (x[1].equals("down")) down++;
        if (is.isEmpty()) {
            statusDot.set(watch.checkedAt == 0 ? Ui.GRAY : Ui.GREEN);
            statusText.setText(watch.checkedAt == 0 ? "Checking…" : "All systems normal");
        } else {
            statusDot.set(down > 0 ? Ui.RED : Ui.ORANGE);
            statusText.setText(is.size() == 1 ? is.get(0)[0] : is.size() + " things need attention");
        }
    }

    // ---- pages: Overview ---------------------------------------------------------------

    private void overview() {
        List<String[]> is = issues();
        final TextView hero = label("", 26, Color.WHITE, true);
        final TextView heroSub = label("", 14, Ui.TEXT2, false);
        heroSub.setPadding(0, dp(4), 0, dp(18));
        content.addView(hero);
        content.addView(heroSub);
        binders.add(new Runnable() { @Override public void run() {
            List<String[]> x = issues();
            hero.setText(x.isEmpty() ? (watch.checkedAt == 0 ? "Checking everything…" : "Everything's running smoothly")
                    : x.size() == 1 ? "One thing needs attention" : x.size() + " things need attention");
            StringBuilder s = new StringBuilder();
            for (String[] i : x) { if (s.length() > 0) s.append("  ·  "); s.append(i[0]); }
            if (x.isEmpty()) s.append(watch.checkedAt == 0 ? "This takes a few seconds." : "Servers checked " + Watch.ago(watch.checkedAt) + ".");
            heroSub.setText(s);
        } });
        helperBanner();

        LinearLayout row1 = gridRow(), row2 = gridRow();
        row1.addView(storageCard(), cardLp(0));
        row1.addView(tvCard(), cardLp(1));
        row1.addView(activityCard(), cardLp(2));
        row2.addView(siteCard(), cardLp(0));
        row2.addView(plexCard(), cardLp(1));
        row2.addView(tailscaleCard(), cardLp(2));
        content.addView(row1);
        content.addView(row2);
    }

    private LinearLayout gridRow() {
        LinearLayout r = new LinearLayout(this);
        r.setClipChildren(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(156));
        lp.bottomMargin = dp(16);
        r.setLayoutParams(lp);
        return r;
    }

    private LinearLayout.LayoutParams cardLp(int col) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        if (col > 0) lp.leftMargin = dp(16);
        return lp;
    }

    /** A focusable overview card; OK jumps to its page. */
    private LinearLayout card(String id, String title, final int target) {
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(14), dp(18), dp(14));
        c.setTag(id);
        final GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(Ui.CARD);
        c.setBackground(bg);
        c.setFocusable(true);
        TextView t = label(title.toUpperCase(Locale.ROOT), 11, Ui.TEXT3, true);
        t.setLetterSpacing(0.08f);
        c.addView(t);
        c.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                bg.setColor(has ? Color.argb(52, 255, 255, 255) : Ui.CARD);
                bg.setStroke(has ? dp(2) : 0, Color.argb(has ? 150 : 0, 255, 255, 255));
                v.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).translationZ(has ? dp(12) : 0).setDuration(180)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
        });
        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showTab(target, true);
                View f = firstFocusable(content);
                if (f != null) f.requestFocus(); else navItems[target].requestFocus();
            }
        });
        return c;
    }

    private View storageCard() {
        LinearLayout c = card("card:storage", "Storage", STORAGE);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(10), 0, 0);
        FrameLayout ringBox = new FrameLayout(this);
        final Ui.Ring ring = new Ui.Ring(this);
        ringBox.addView(ring, new FrameLayout.LayoutParams(dp(62), dp(62)));
        final TextView pct = label("", 13, Color.WHITE, true);
        pct.setGravity(Gravity.CENTER);
        ringBox.addView(pct, new FrameLayout.LayoutParams(dp(62), dp(62)));
        r.addView(ringBox);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(14), 0, 0, 0);
        final TextView big = label("", 17, Color.WHITE, true);
        final TextView small = label("", 12, Ui.TEXT2, false);
        tx.addView(big);
        tx.addView(small);
        r.addView(tx);
        c.addView(r);
        final TextView clean = label("", 12, Ui.GREEN, true);
        clean.setPadding(0, dp(10), 0, 0);
        c.addView(clean);
        binders.add(new Runnable() { @Override public void run() {
            long[] ft = Storage.freeTotal();
            float used = 1f - (float) ft[0] / ft[1];
            ring.set(used, used > 0.9f ? Ui.RED : used > 0.85f ? Ui.ORANGE : Ui.BLUE);
            pct.setText(Math.round(used * 100) + "%");
            big.setText(Storage.size(ft[0]) + " free");
            small.setText("of " + Storage.size(ft[1]));
            long can = cleanable();
            clean.setText(cleaner.scannedAt == 0 ? "Looking for junk…" : can > (1 << 20) ? Storage.size(can) + " safe to clear" : "Nothing to clean");
            clean.setTextColor(can > (1 << 20) ? Ui.GREEN : Ui.TEXT2);
        } });
        return c;
    }

    private long cleanable() {
        return cleaner.safeSize();
    }

    private View tvCard() {
        LinearLayout c = card("card:tv", "This TV", TV);
        final TextView[] v = new TextView[3];
        final Ui.SegBar[] bars = new Ui.SegBar[3];
        String[] names = {"Processor", "Memory", "Temperature"};
        for (int i = 0; i < 3; i++) {
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, dp(i == 0 ? 10 : 7), 0, 0);
            TextView n = label(names[i], 12, Ui.TEXT2, false);
            line.addView(n, new LinearLayout.LayoutParams(dp(86), ViewGroup.LayoutParams.WRAP_CONTENT));
            bars[i] = new Ui.SegBar(this);
            line.addView(bars[i], new LinearLayout.LayoutParams(0, dp(6), 1f));
            v[i] = label("", 12, Color.WHITE, true);
            v[i].setGravity(Gravity.END);
            line.addView(v[i], new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));
            c.addView(line);
        }
        binders.add(new Runnable() { @Override public void run() {
            float cpu = Math.max(0, stats.cpu), mem = stats.memTotal > 0 ? 100f * (stats.memTotal - stats.memAvail) / stats.memTotal : 0;
            bars[0].set(new float[]{cpu / 100f}, new int[]{cpu > 85 ? Ui.ORANGE : Ui.BLUE});
            bars[1].set(new float[]{mem / 100f}, new int[]{mem > 90 ? Ui.ORANGE : Ui.INDIGO});
            bars[2].set(new float[]{Math.max(0, stats.temp) / 100f}, new int[]{tempColor(stats.temp)});
            v[0].setText(stats.cpu < 0 ? "—" : Math.round(cpu) + "%");
            v[1].setText(Math.round(mem) + "%");
            v[2].setText(stats.temp < 0 ? "—" : Math.round(stats.temp) + "°");
        } });
        return c;
    }

    private static int tempColor(float t) { return t > 80 ? Ui.RED : t > 68 ? Ui.ORANGE : Ui.GREEN; }

    private View activityCard() {
        LinearLayout c = card("card:activity", "Performance", ACTIVITY);
        final TextView big = label("", 17, Color.WHITE, true);
        big.setPadding(0, dp(10), 0, 0);
        final TextView small = label("", 12, Ui.TEXT2, false);
        small.setPadding(0, dp(4), 0, 0);
        small.setMaxLines(2);
        c.addView(big);
        c.addView(small);
        binders.add(new Runnable() { @Override public void run() {
            List<TvStats.Proc> p = procs;
            if (!sh.ready()) { big.setText("—"); small.setText(helperLine()); return; }
            big.setText(p.isEmpty() ? "Loading…" : p.size() + " apps running");
            small.setText(p.isEmpty() ? "" : "Biggest: " + appLabel(p.get(0).pkg) + " · " + Storage.size(p.get(0).rssBytes));
        } });
        return c;
    }

    private View siteCard() {
        LinearLayout c = card("card:site", "Website", SERVERS);
        return statusCard(c, "site", "Not checked yet");
    }

    private View plexCard() {
        LinearLayout c = card("card:plex", "Plex", SERVERS);
        return statusCard(c, "plex", null);
    }

    /** First two checks of a group as dot + name / value lines. */
    private View statusCard(LinearLayout c, final String group, final String empty) {
        final LinearLayout lines = new LinearLayout(this);
        lines.setOrientation(LinearLayout.VERTICAL);
        c.addView(lines);
        List<Watch.Check> cs = watch.group(group);
        if (cs.isEmpty()) {
            TextView t = label(group.equals("plex") && !watch.plexNote.isEmpty() ? watch.plexNote : empty == null ? "Not checked yet" : empty, 13, Ui.TEXT2, false);
            t.setPadding(0, dp(10), 0, 0);
            t.setMaxLines(3);
            lines.addView(t);
            return c;
        }
        for (int i = 0; i < Math.min(2, cs.size()); i++) {
            Watch.Check k = cs.get(i);
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, dp(i == 0 ? 10 : 8), 0, 0);
            Ui.Dot d = new Ui.Dot(this);
            d.set(Ui.stateColor(k.state));
            line.addView(d, new LinearLayout.LayoutParams(dp(10), dp(10)));
            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            tx.setPadding(dp(8), 0, 0, 0);
            TextView n = label(k.name.trim(), i == 0 ? 15 : 13, Color.WHITE, i == 0);
            n.setMaxLines(1);
            TextView v = label(k.value == null ? "" : k.value, 12, Ui.TEXT2, false);
            v.setMaxLines(1);
            tx.addView(n);
            tx.addView(v);
            line.addView(tx);
            lines.addView(line);
        }
        return c;
    }

    private View tailscaleCard() {
        LinearLayout c = card("card:ts", "Tailscale", SERVERS);
        List<Watch.Check> cs = watch.group("ts");
        int online = 0, watched = 0, watchedDown = 0;
        List<String> down = new ArrayList<>();
        for (Watch.Check k : cs) {
            if (k.state == Watch.OK || k.state == Watch.WARN) online++;
            if (k.important) { watched++; if (k.state == Watch.DOWN) { watchedDown++; down.add(k.name); } }
        }
        TextView big = label(cs.isEmpty() ? "No machines yet" : online + " of " + cs.size() + " online", 17, Color.WHITE, true);
        big.setPadding(0, dp(10), 0, 0);
        c.addView(big);
        TextView small = label(cs.isEmpty() ? "Open Servers to set up." : watched == 0 ? "No servers watched"
                : watchedDown == 0 ? "All " + watched + " watched servers up" : "Down: " + join(down), 12,
                watchedDown > 0 ? Ui.RED : Ui.TEXT2, false);
        small.setPadding(0, dp(4), 0, 0);
        small.setMaxLines(2);
        c.addView(small);
        return c;
    }

    private void helperBanner() {
        if (sh.ready()) return;
        Row r = row("helper", "Apex Helper", null, true, new Runnable() { @Override public void run() { connectHelper(); } });
        r.about(sh.state() == AdbShell.State.NEEDS_APPROVAL
                ? "The TV is asking to allow Apex. Tick “Always allow” and choose OK — cleaning and live stats need it."
                : sh.state() == AdbShell.State.UNAVAILABLE
                ? "Network debugging is off on this TV, so Apex can't clean caches or read CPU and temperature. Turn on USB debugging in Developer options."
                : "Connecting…");
        r.dot(Ui.ORANGE);
        final Row rr = r;
        binders.add(new Runnable() { @Override public void run() { rr.value(helperLine()); } });
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) r.view.getLayoutParams();
        lp.bottomMargin = dp(18);
    }

    private String helperLine() {
        switch (sh.state()) {
            case CONNECTED: return "Connected";
            case NEEDS_APPROVAL: return "Approve on the TV";
            case UNAVAILABLE: return "Unavailable";
            default: return "Connecting…";
        }
    }

    private void connectHelper() {
        toast("Connecting… if the TV asks, tick “Always allow” and choose OK.");
        work.execute(new Runnable() { @Override public void run() { bootstrapped = false; bootstrapHelper(); } });
    }

    // ---- pages: Storage — Optimize · Analyze · Clean, like Apex on the Mac ---------------

    private static final int S_HUB = 0, S_CLEAN = 1, S_REVIEW = 2, S_OPTIMIZE = 3, S_ANALYZE = 4;
    private int sMode = S_HUB;
    private String reviewKey;
    private final java.util.ArrayList<String> analyzeStack = new java.util.ArrayList<>();
    private volatile List<Analyzer.Entry> analyzeList;
    private volatile boolean analyzing;
    private final Set<String> optChosen = new HashSet<>();
    private final java.util.Map<String, Optimizer.Outcome> optOutcomes = new java.util.HashMap<>();
    private volatile boolean optRunning;
    private volatile String optNow;

    private void storageGo(int mode) {
        sMode = mode;
        note = null;
        rebuildPage(true);
        View f = firstFocusable(content);
        if (f != null) f.requestFocus();
    }

    /** Back inside Storage goes up one level (Review → Clean → hub, Analyze folder → parent). */
    private boolean storageBack() {
        if (tab != STORAGE || sMode == S_HUB) return false;
        if (sMode == S_REVIEW) { storageGo(S_CLEAN); return true; }
        if (sMode == S_ANALYZE && analyzeStack.size() > 0) { analyzeStack.remove(analyzeStack.size() - 1); loadAnalyze(); return true; }
        storageGo(S_HUB);
        return true;
    }

    private void storagePage() {
        switch (sMode) {
            case S_CLEAN: cleanPage(); return;
            case S_REVIEW: reviewPage(); return;
            case S_OPTIMIZE: optimizePage(); return;
            case S_ANALYZE: analyzePage(); return;
            default: storageHub();
        }
    }

    private void storageHub() {
        long[] ft = Storage.freeTotal();
        content.addView(label(Storage.size(ft[0]) + " free", 26, Color.WHITE, true));
        TextView sub = label("of " + Storage.size(ft[1]) + " · " + Storage.size(ft[1] - ft[0]) + " used", 14, Ui.TEXT2, false);
        sub.setPadding(0, dp(4), 0, dp(14));
        content.addView(sub);
        if (ft[0] < Performance.WARN_BYTES) storageWarning();
        long used = ft[1] - ft[0];
        long apps = Math.max(0, storage.apps), data = Math.max(0, storage.data), cache = Math.max(0, storage.cache), media = Math.max(0, storage.media);
        long other = Math.max(0, used - apps - data - cache - media);
        boolean known = storage.apps >= 0 && storage.scannedAt > 0;
        Ui.SegBar bar = new Ui.SegBar(this);
        float T = ft[1];
        if (known) bar.set(new float[]{apps / T, data / T, cache / T, media / T, other / T}, new int[]{Ui.BLUE, Ui.INDIGO, Ui.ORANGE, Ui.TEAL, Ui.GRAY});
        else bar.set(new float[]{used / T}, new int[]{Ui.GRAY});
        content.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(16)));
        if (known) {
            LinearLayout legend = new LinearLayout(this);
            legend.setPadding(0, dp(10), 0, 0);
            legend(legend, Ui.BLUE, "Apps", apps);
            legend(legend, Ui.INDIGO, "App data", data);
            legend(legend, Ui.ORANGE, "Caches", cache);
            legend(legend, Ui.TEAL, "Media & files", media);
            legend(legend, Ui.GRAY, "System & other", other);
            content.addView(legend);
        }

        LinearLayout tiles = gridRow();
        tiles.getLayoutParams().height = dp(150);
        ((LinearLayout.LayoutParams) tiles.getLayoutParams()).topMargin = dp(22);
        tiles.addView(hubTile("s:optimize", "Optimize", "Check what slows the TV down and run quick maintenance.", null, S_OPTIMIZE), cardLp(0));
        tiles.addView(hubTile("s:analyze", "Analyze", "See what uses the storage, folder by folder, and remove big things you don't need.", null, S_ANALYZE), cardLp(1));
        long safe = cleaner.safeSize();
        tiles.addView(hubTile("s:clean", "Clean", "Remove caches, logs, leftovers and other junk, sorted into categories.",
                cleaner.scannedAt == 0 ? "Looking…" : safe > (1 << 20) ? Storage.size(safe) + " safe to clear" : "Nothing to clear", S_CLEAN), cardLp(2));
        content.addView(tiles);

        if (storage.scannedAt > 0 && (!storage.usageAccess || !storage.filesAccess)) {
            section("Access");
            Row r = row("access", "Let Apex see app sizes and files", sh.ready() ? "Allow" : "Needs Apex Helper", true,
                    new Runnable() { @Override public void run() {
                        if (!sh.ready()) { connectHelper(); return; }
                        bootstrapped = false;
                        work.execute(new Runnable() { @Override public void run() { bootstrapHelper(); } });
                    } });
            r.dot(Ui.ORANGE);
        }

        section("Settings");
        Row auto = row("auto", "Automatic clean-up", Storage.autoClean(this) ? "Haven artwork below 300 MB" : "Off", true,
                new Runnable() { @Override public void run() { Storage.setAutoClean(ApexActivity.this, !Storage.autoClean(ApexActivity.this)); rebuild(); } });
        auto.about("Clears temporary app files whenever free space drops below 15%, back up to 20% free. Checked every 15 minutes.");
        long at = Storage.prefs(this).getLong("clean_at", 0);
        if (at > 0) row("last", "Last clean-up", Watch.ago(at) + " · " + Storage.size(Storage.prefs(this).getLong("clean_freed", 0))
                + (Storage.prefs(this).getBoolean("clean_auto", false) ? " (automatic)" : ""), false, null);
        Row hr = row("helper", "Apex Helper", helperLine(), true, new Runnable() { @Override public void run() { connectHelper(); } });
        hr.about("Lets Apex clear caches, read CPU and temperature, and close apps. Approved once on the TV.");
        hr.dot(sh.ready() ? Ui.GREEN : Ui.ORANGE);
    }

    private View hubTile(String id, String title, String text, String extra, final int mode) {
        LinearLayout c = card(id, title, STORAGE);
        c.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            if (mode == S_ANALYZE) { analyzeStack.clear(); loadAnalyze(); }
            if (mode == S_CLEAN && cleaner.scannedAt == 0) scanStorage();
            storageGo(mode);
        } });
        TextView t = label(text, 13, Ui.TEXT2, false);
        t.setPadding(0, dp(10), 0, 0);
        t.setMaxLines(3);
        c.addView(t);
        if (extra != null) {
            TextView e = label(extra, 13, Ui.GREEN, true);
            e.setPadding(0, dp(8), 0, 0);
            c.addView(e);
        }
        return c;
    }

    private void legend(LinearLayout l, int color, String name, long bytes) {
        LinearLayout item = new LinearLayout(this);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(0, 0, dp(18), 0);
        Ui.Dot d = new Ui.Dot(this);
        d.set(color);
        item.addView(d, new LinearLayout.LayoutParams(dp(10), dp(10)));
        TextView t = label(name + "  " + Storage.size(bytes), 12, Ui.TEXT2, false);
        t.setPadding(dp(6), 0, 0, 0);
        item.addView(t);
        l.addView(item);
    }

    /** Page title with a back hint and something on the right. */
    private void pageHead(String title, String right) {
        LinearLayout h = new LinearLayout(this);
        h.setGravity(Gravity.BOTTOM);
        TextView back = label("‹ ", 26, Ui.TEXT3, false);
        h.addView(back);
        h.addView(label(title, 26, Color.WHITE, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (right != null) h.addView(label(right, 14, Ui.TEXT2, false));
        content.addView(h);
    }

    private CharSequence safetyText(Cleaner.Safety s, String rest) {
        String chip = s == Cleaner.Safety.SAFE ? "Safe to clear" : s == Cleaner.Safety.CHECK_FIRST ? "Check first" : "Can't be undone";
        int col = s == Cleaner.Safety.SAFE ? Ui.GREEN : s == Cleaner.Safety.CHECK_FIRST ? Ui.ORANGE : Ui.RED;
        android.text.SpannableString sp = new android.text.SpannableString(chip + "  ·  " + rest);
        sp.setSpan(new android.text.style.ForegroundColorSpan(col), 0, chip.length(), 0);
        sp.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, chip.length(), 0);
        return sp;
    }

    // Clean ---------------------------------------------------------------------------------

    private void cleanPage() {
        long free = Storage.freeTotal()[0];
        pageHead("Clean", Storage.size(free) + " available");
        if (free < Performance.WARN_BYTES) storageWarning();
        boolean scanning = cleaner.scanning || cleaner.scannedAt == 0;
        TextView lead = label(scanning ? "Looking for space you can get back" + (cleaner.scanningNow.isEmpty() ? "…" : " · " + cleaner.scanningNow + "…")
                : "You can safely get back " + Storage.size(cleaner.safeSize()) + ". Your own files (videos, photos, music, anything you made) are never included.", 15, Ui.TEXT, true);
        lead.setPadding(0, dp(10), 0, dp(2));
        content.addView(lead);
        TextView how = label("Tick what you want to clear. Files go to Apex's Trash first, so you can still get them back.", 13, Ui.TEXT2, false);
        how.setPadding(0, 0, 0, dp(6));
        content.addView(how);
        if (note != null) { TextView n = label(note, 14, Ui.GREEN, true); n.setPadding(0, dp(4), 0, dp(4)); content.addView(n); }

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(0, dp(10), 0, dp(6));
        actions.setClipChildren(false);
        long chosen = cleaner.chosenSize();
        actions.addView(button("free", busy ? "Cleaning…" : chosen > 0 ? "Free Up " + Storage.size(chosen) : "Free Up Space",
                new Runnable() { @Override public void run() { cleanUp(); } }));
        TextView gap = new TextView(this);
        actions.addView(gap, new LinearLayout.LayoutParams(dp(14), 1));
        actions.addView(button("rescan", "Rescan", new Runnable() { @Override public void run() { if (!busy) { note = null; scanStorage(); rebuild(); } } }));
        content.addView(actions);

        List<Cleaner.Category> cats;
        synchronized (cleaner) { cats = new ArrayList<>(cleaner.cats); }
        for (final Cleaner.Category c : cats) categoryRow(c);
    }

    private void storageWarning() {
        Row warning = row("storage-warning", "Low storage", "Less than 500 MB free", false, null);
        warning.dot(Ui.ORANGE);
    }

    private void categoryRow(final Cleaner.Category c) {
        final boolean trash = c.key.equals(Cleaner.TRASH);
        boolean empty = c.items.isEmpty();
        boolean blocked = c.key.equals(Cleaner.CACHES) && !sh.ready();
        String v = empty ? "Nothing found" : blocked ? Storage.size(c.size()) + " · needs Apex Helper"
                : Storage.size(c.size()) + (trash ? "" : c.enabled ? "   ✓" : "   ○");
        Row r = row("cat:" + c.key, c.title, v, true, new Runnable() { @Override public void run() {
            if (trash || c.items.isEmpty()) { reviewKey = c.key; storageGo(S_REVIEW); return; }
            if (c.key.equals(Cleaner.CACHES) && !sh.ready()) { connectHelper(); return; }
            c.enabled = !c.enabled;
            rebuild();
        } });
        r.about(safetyText(c.safety, c.explanation).toString());
        r.about.setText(safetyText(c.safety, c.explanation));
        if (c.enabled && !trash) r.dot(Ui.GREEN);
        // a second, smaller button to its right: Review (or Empty… for the Trash)
        if (!empty) {
            LinearLayout wrap = new LinearLayout(this);
            wrap.setGravity(Gravity.CENTER_VERTICAL);
            wrap.setClipChildren(false);
            content.removeView(r.view);
            wrap.addView(r.view, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView b = button("rev:" + c.key, trash ? "Empty…" : "Review ›", new Runnable() { @Override public void run() {
                if (trash) confirmEmptyTrash(); else { reviewKey = c.key; storageGo(S_REVIEW); }
            } });
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.leftMargin = dp(10);
            wrap.addView(b, bl);
            content.addView(wrap);
        }
    }

    private void cleanUp() {
        if (busy || cleaner.scanning) return;
        if (cleaner.chosenCount() == 0) { toast("Tick something to clear first."); return; }
        busy = true;
        note = null;
        rebuild();
        work.execute(new Runnable() { @Override public void run() {
            final Cleaner.Result r = cleaner.clean(sh);
            storage.scan(sh);
            List<Storage.AppSize> apps;
            synchronized (storage) { apps = new ArrayList<>(storage.appList); }
            cleaner.scan(sh, apps);
            runOnUiThread(new Runnable() { @Override public void run() {
                busy = false;
                note = "✓  Freed " + Storage.size(r.freed) + (r.trashed > 0 ? " · " + Storage.size(r.trashed) + " moved to the Trash (empty it to free that too)" : "")
                        + (r.cachesNeedHelper ? " · app caches need network ADB" : "")
                        + (r.cachesQueued ? " · app-cache trim queued for a quiet period" : "");
                rebuild();
            } });
        } });
    }

    private void confirmEmptyTrash() {
        final Cleaner.Category t = cleaner.get(Cleaner.TRASH);
        if (t == null || t.items.isEmpty()) return;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Empty the Trash?")
                .setMessage(t.items.size() + (t.items.size() == 1 ? " item" : " items") + " · " + Storage.size(t.size())
                        + "\nItems in the Trash will be permanently deleted. This can't be undone.")
                .setPositiveButton("Empty Trash", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) {
                    busy = true;
                    work.execute(new Runnable() { @Override public void run() {
                        final long freed = cleaner.emptyTrash();
                        cleaner.tidyIndex();
                        List<Storage.AppSize> apps;
                        synchronized (storage) { apps = new ArrayList<>(storage.appList); }
                        cleaner.scan(sh, apps);
                        runOnUiThread(new Runnable() { @Override public void run() {
                            busy = false; note = "✓  Trash emptied · " + Storage.size(freed) + " freed";
                            if (sMode == S_REVIEW) storageGo(S_CLEAN); else rebuild();
                        } });
                    } });
                } })
                .setNegativeButton("Cancel", null).show();
    }

    // Review one category -------------------------------------------------------------------

    private void reviewPage() {
        final Cleaner.Category c = cleaner.get(reviewKey);
        if (c == null) { sMode = S_CLEAN; cleanPage(); return; }
        final boolean trash = c.key.equals(Cleaner.TRASH);
        pageHead(c.title, Storage.size(c.size()));
        TextView ex = label("", 13, Ui.TEXT2, false);
        ex.setText(safetyText(c.safety, c.explanation));
        ex.setPadding(0, dp(8), 0, dp(10));
        content.addView(ex);
        if (note != null) { TextView n = label(note, 14, Ui.GREEN, true); n.setPadding(0, 0, 0, dp(6)); content.addView(n); }
        if (trash) {
            if (!c.items.isEmpty()) {
                LinearLayout a = new LinearLayout(this);
                a.setPadding(0, 0, 0, dp(8));
                a.addView(button("empty", "Empty Trash…", new Runnable() { @Override public void run() { confirmEmptyTrash(); } }));
                content.addView(a);
            }
            TextView t = label("Choose an item to put it back where it was, or delete it now. Items leave the Trash by themselves after 30 days.", 13, Ui.TEXT3, false);
            t.setPadding(0, 0, 0, dp(6));
            content.addView(t);
        } else {
            row("include", "Include in Clean", c.enabled ? "On" : "Off", true, new Runnable() { @Override public void run() {
                if (c.key.equals(Cleaner.CACHES) && !sh.ready()) { connectHelper(); return; }
                c.enabled = !c.enabled; rebuild(); } }).dot(c.enabled ? Ui.GREEN : Ui.GRAY);
            if (c.together) {
                TextView t = label("Android clears temporary app files for all apps together, so they can't be picked one by one.", 13, Ui.TEXT3, false);
                t.setPadding(dp(18), dp(4), 0, dp(6));
                content.addView(t);
            }
        }
        section(c.items.isEmpty() ? "Nothing found" : c.items.size() + (c.items.size() == 1 ? " item" : " items"));
        int shown = Math.min(200, c.items.size());
        for (int k = 0; k < shown; k++) {
            final Cleaner.Item i = c.items.get(k);
            String v = Storage.size(i.size) + (trash || c.together ? "" : i.selected ? "   ✓" : "   ○");
            Row r = row("item:" + i.path, i.name, v, true, new Runnable() { @Override public void run() {
                if (trash) { trashItemActions(i); return; }
                if (c.together) return;
                i.selected = !i.selected;
                rebuild();
            } });
            r.about(i.detail);
            if (!trash && !c.together && i.selected && c.enabled) r.dot(Ui.GREEN);
        }
        if (c.items.size() > shown) row("more", "+ " + (c.items.size() - shown) + " more", null, false, null);
    }

    private void trashItemActions(final Cleaner.Item i) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(i.name)
                .setItems(i.trashId != null ? new String[]{"Put Back", "Delete Now"} : new String[]{"Delete Now"}, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, final int w) {
                        final boolean putBack = i.trashId != null && w == 0;
                        work.execute(new Runnable() { @Override public void run() {
                            final boolean ok = putBack ? cleaner.putBack(i) : true;
                            if (!putBack) cleaner.deleteForGood(i);
                            List<Storage.AppSize> apps;
                            synchronized (storage) { apps = new ArrayList<>(storage.appList); }
                            cleaner.scan(sh, apps);
                            runOnUiThread(new Runnable() { @Override public void run() {
                                note = putBack ? (ok ? "✓  Put back" : "Couldn't put it back (something is already there)") : "✓  Deleted";
                                rebuild();
                            } });
                        } });
                    }
                }).show();
    }

    // Optimize ------------------------------------------------------------------------------

    private void optimizePage() {
        if (optChosen.isEmpty() && optOutcomes.isEmpty()) for (Optimizer.Task t : Optimizer.ALL) if (t.defaultOn) optChosen.add(t.id);
        pageHead("Optimize", null);
        section("PERFORMANCE CHECK");
        for (String[] d : Optimizer.diagnose(stats)) {
            Row r = row("diag:" + d[0].split(":")[0], d[0], null, false, null);
            r.dot(d[1].equals("warn") ? Ui.ORANGE : Ui.GREEN);
        }
        section("MAINTENANCE");
        for (final Optimizer.Task t : Optimizer.ALL) {
            Optimizer.Outcome o = optOutcomes.get(t.id);
            String v = optRunning && t.id.equals(optNow) ? "Working…"
                    : o == Optimizer.Outcome.APPLIED ? "Applied" : o == Optimizer.Outcome.QUEUED ? "Queued"
                    : o == Optimizer.Outcome.SKIPPED ? "Skipped" : optChosen.contains(t.id) ? "✓" : "○";
            Row r = row("opt:" + t.id, t.title, v, true, new Runnable() { @Override public void run() {
                if (optRunning) return;
                if (!optChosen.remove(t.id)) optChosen.add(t.id);
                optOutcomes.remove(t.id);
                rebuild();
            } });
            r.about(t.detail);
            if (o != null) r.dot(o == Optimizer.Outcome.APPLIED ? Ui.GREEN : o == Optimizer.Outcome.QUEUED ? Ui.GRAY : Ui.ORANGE);
            else if (optChosen.contains(t.id)) r.dot(Ui.GREEN);
        }
        LinearLayout a = new LinearLayout(this);
        a.setGravity(Gravity.CENTER_VERTICAL);
        a.setPadding(0, dp(16), 0, 0);
        a.addView(button("optimize", optRunning ? "Optimizing…" : "Optimize (" + optChosen.size() + ")", new Runnable() { @Override public void run() { runOptimize(); } }));
        if (!optOutcomes.isEmpty() && !optRunning) {
            int ap = 0, queued = 0, sk = 0;
            for (Optimizer.Outcome o : optOutcomes.values()) { if (o == Optimizer.Outcome.APPLIED) ap++; else if (o == Optimizer.Outcome.QUEUED) queued++; else sk++; }
            TextView n = label("Applied " + ap + " · " + queued + " queued · " + sk + " skipped or failed", 13, Ui.TEXT2, false);
            n.setPadding(dp(18), 0, 0, 0);
            a.addView(n);
        }
        content.addView(a);
    }

    private void runOptimize() {
        if (optRunning || optChosen.isEmpty()) return;
        optRunning = true;
        optOutcomes.clear();
        final List<String> ids = new ArrayList<>();
        for (Optimizer.Task t : Optimizer.ALL) if (optChosen.contains(t.id)) ids.add(t.id);
        optNow = ids.get(0);
        rebuild();
        work.execute(new Runnable() { @Override public void run() {
            Optimizer.run(ids, sh, ApexActivity.this, new Optimizer.Progress() {
                @Override public void done(final String id, final Optimizer.Outcome o) {
                    runOnUiThread(new Runnable() { @Override public void run() {
                        optOutcomes.put(id, o);
                        int k = ids.indexOf(id);
                        optNow = k + 1 < ids.size() ? ids.get(k + 1) : null;
                        if (tab == STORAGE && sMode == S_OPTIMIZE) rebuild();
                    } });
                }
            });
            stats.sample(sh);
            runOnUiThread(new Runnable() { @Override public void run() { optRunning = false; optNow = null; if (tab == STORAGE && sMode == S_OPTIMIZE) rebuild(); } });
        } });
    }

    // Analyze -------------------------------------------------------------------------------

    private String analyzeAt() { return analyzeStack.isEmpty() ? "" : analyzeStack.get(analyzeStack.size() - 1); }

    private void loadAnalyze() {
        analyzeList = null;
        analyzing = true;
        if (tab == STORAGE && sMode == S_ANALYZE) rebuild();
        final String at = analyzeAt();
        work.execute(new Runnable() { @Override public void run() {
            List<Analyzer.Entry> l;
            if (at.isEmpty()) l = Analyzer.roots();
            else if (at.equals(Analyzer.OLD_DOWNLOADS)) l = Analyzer.oldDownloads();
            else if (at.equals(Analyzer.APPS)) l = new ArrayList<>();
            else l = Analyzer.children(new File(at));
            final List<Analyzer.Entry> res = l;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (!at.equals(analyzeAt())) return;
                analyzeList = res;
                analyzing = false;
                if (tab == STORAGE && sMode == S_ANALYZE) {
                    rebuildPage(false);
                    View f = firstFocusable(content);
                    if (f != null) f.requestFocus();
                }
            } });
        } });
    }

    private void analyzePage() {
        String at = analyzeAt();
        String where = at.isEmpty() ? "Storage" : at.equals(Analyzer.OLD_DOWNLOADS) ? "Old Downloads (90 days+)"
                : at.equals(Analyzer.APPS) ? "Apps" : new File(at).getName();
        List<Analyzer.Entry> l = analyzeList;
        long total = 0;
        if (l != null) for (Analyzer.Entry e : l) if (!e.path.equals(Analyzer.OLD_DOWNLOADS)) total += e.size;
        pageHead("Analyze · " + where, analyzing ? "Measuring…" : at.equals(Analyzer.APPS) ? null : Storage.size(total) + " in " + (l == null ? 0 : l.size()) + " items");
        TextView how = label("Largest first. Choose a folder to look inside; choose a file or folder to move it to the Trash.", 13, Ui.TEXT2, false);
        how.setPadding(0, dp(8), 0, dp(8));
        content.addView(how);
        if (at.equals(Analyzer.APPS)) { appsList(); return; }
        if (at.isEmpty()) {
            Row ar = row("an:apps", "Apps", storage.apps < 0 ? "—" : Storage.size(storage.apps + storage.data + storage.cache) + "  ›", true,
                    new Runnable() { @Override public void run() { analyzeStack.add(Analyzer.APPS); loadAnalyze(); } });
            ar.about("Installed apps and their data, biggest first");
        }
        if (l == null) { row("an:wait", "Measuring…", null, false, null); return; }
        if (l.isEmpty()) row("an:empty", "Empty, or Android doesn't let Apex look inside.", null, false, null);
        for (int k = 0; k < Math.min(150, l.size()); k++) {
            final Analyzer.Entry e = l.get(k);
            Row r = row("an:" + e.path, e.name, Storage.size(e.size) + (e.dir ? "  ›" : ""), true, new Runnable() { @Override public void run() { analyzeOpen(e); } });
            if (e.note != null) r.about(e.note);
        }
    }

    private void appsList() {
        List<Storage.AppSize> apl;
        synchronized (storage) { apl = new ArrayList<>(storage.appList); }
        if (apl.isEmpty()) row("apps-none", storage.scannedAt == 0 ? "Measuring…" : "Needs access to app sizes", null, false, null);
        for (final Storage.AppSize a : apl) {
            Row r = row("app:" + a.pkg, a.label + (a.enabled ? "" : "  (turned off)"), Storage.size(a.total()), true,
                    new Runnable() { @Override public void run() { appActions(a.pkg, a.label, !a.system, a.enabled); } });
            r.about("App " + Storage.size(a.app) + " · Data " + Storage.size(a.data - a.cache) + " · Cache " + Storage.size(a.cache));
            if (!a.enabled && !a.system) r.dot(Ui.ORANGE);
        }
    }

    private void analyzeOpen(final Analyzer.Entry e) {
        if (e.path.equals(Analyzer.OLD_DOWNLOADS)) { analyzeStack.add(e.path); loadAnalyze(); return; }
        final File f = new File(e.path);
        if (e.dir && e.note != null && e.note.startsWith("Android keeps")) { toast("Android keeps that folder private to each app."); return; }
        String[] opts = e.dir ? new String[]{"Open", "Move to Trash"} : new String[]{"Move to Trash"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(e.name)
                .setMessage(null)
                .setItems(opts, new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) {
                    if (e.dir && w == 0) { analyzeStack.add(e.path); loadAnalyze(); return; }
                    work.execute(new Runnable() { @Override public void run() {
                        final boolean ok = cleaner.toTrash(f);
                        runOnUiThread(new Runnable() { @Override public void run() {
                            toast(ok ? e.name + " moved to the Trash. Empty it in Clean to free the space." : "Couldn't move that to the Trash.");
                            if (ok) { cleaner.scannedAt = 0; loadAnalyze(); }
                        } });
                    } });
                } }).show();
    }

    private void appActions(final String pkg, final String name, final boolean canUninstall, final boolean enabled) {
        final List<String> items = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        final PackageManager pm = getPackageManager();
        final Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg) != null ? pm.getLeanbackLaunchIntentForPackage(pkg) : pm.getLaunchIntentForPackage(pkg);
        if (launch != null && enabled) { items.add("Open"); acts.add(new Runnable() { @Override public void run() { startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } }); }
        if (!PROTECTED.contains(pkg) && enabled) { items.add("Force Stop"); acts.add(new Runnable() { @Override public void run() { forceStop(pkg, name); } }); }
        if (canUninstall && !pkg.startsWith("com.homeswitch.")) {
            items.add("Uninstall…");
            acts.add(new Runnable() { @Override public void run() {
                startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                storage.scannedAt = 0;
            } });
        }
        items.add("App Info");
        acts.add(new Runnable() { @Override public void run() {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } });
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(name)
                .setItems(items.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { acts.get(w).run(); }
                }).show();
    }

    private void forceStop(final String pkg, final String name) {
        if (!sh.ready()) { connectHelper(); return; }
        work.execute(new Runnable() { @Override public void run() {
            sh.quiet("am force-stop " + AdbShell.q(pkg), 8000);
            procs = TvStats.apps(sh);
            procsAt = System.currentTimeMillis();
            runOnUiThread(new Runnable() { @Override public void run() { toast(name + " stopped."); rebuild(); } });
        } });
    }

    // ---- pages: Performance -------------------------------------------------------------

    /** Live graphs for everything, like the Mac app's Performance view; processes below. */
    private void performancePage() {
        LinearLayout r1 = gridRow(), r2 = gridRow();
        r1.getLayoutParams().height = dp(158);
        r2.getLayoutParams().height = dp(158);
        r1.addView(metricCard("Processor", stats.cpuHist, 100, Ui.BLUE, new Val() {
            @Override public String get() { return stats.cpu < 0 ? "—" : Math.round(stats.cpu) + "%"; } }, new Val() {
            @Override public String get() {
                float[] c = stats.cores;
                if (c.length == 0) return Runtime.getRuntime().availableProcessors() + " cores";
                StringBuilder b = new StringBuilder();
                for (float x : c) { if (b.length() > 0) b.append(" · "); b.append(Math.round(x)).append('%'); }
                return b.toString();
            } }), cardLp(0));
        r1.addView(metricCard("Memory", stats.memHist, 100, Ui.INDIGO, new Val() {
            @Override public String get() { return stats.memTotal == 0 ? "—" : Math.round(100f * (stats.memTotal - stats.memAvail) / stats.memTotal) + "%"; } }, new Val() {
            @Override public String get() { return Storage.size(stats.memAvail) + " free"
                    + (stats.swapTotal > 0 ? " · swap " + Storage.size(stats.swapTotal - stats.swapFree) : ""); } }), cardLp(1));
        r1.addView(metricCard("Temperature", stats.tempHist, 100, Ui.GREEN, new Val() {
            @Override public String get() { return stats.temp < 0 ? "—" : Math.round(stats.temp) + "°C"; } }, new Val() {
            @Override public String get() { return stats.temp < 0 ? (sh.ready() ? "Reading…" : "Needs Apex Helper")
                    : stats.temp > 80 ? "Hot" : stats.temp > 68 ? "Warm" : "Normal"; } }), cardLp(2));
        r2.addView(dualCard("Network", stats.rxHist, stats.txHist, Ui.BLUE, Ui.PURPLE, new Val() {
            @Override public String get() { return stats.netRx < 0 ? "—" : "↓ " + rate(stats.netRx); } }, new Val() {
            @Override public String get() { return (stats.netTx < 0 ? "" : "↑ " + rate(stats.netTx) + " · ") + Storage.size(stats.rxTotal) + " down since on"; } }), cardLp(0));
        r2.addView(dualCard("Storage", stats.readHist, stats.writeHist, Ui.TEAL, Ui.ORANGE, new Val() {
            @Override public String get() { return stats.diskRead < 0 ? "—" : "R " + rate(stats.diskRead); } }, new Val() {
            @Override public String get() { return (stats.diskWrite < 0 ? "" : "W " + rate(stats.diskWrite) + " · ") + Storage.size(Storage.freeTotal()[0]) + " free"; } }), cardLp(1));
        r2.addView(metricCard("Internet", stats.pingHist, 0, Ui.YELLOW, new Val() {
            @Override public String get() { return stats.internetMs >= 0 ? stats.internetMs + " ms" : stats.internetAt == 0 ? "—" : "Offline"; } }, new Val() {
            @Override public String get() {
                String sig = stats.rssi == Integer.MIN_VALUE ? "" : stats.rssi > -55 ? "Wi-Fi excellent" : stats.rssi > -67 ? "Wi-Fi good" : stats.rssi > -75 ? "Wi-Fi fair" : "Wi-Fi weak";
                return (stats.dnsMs >= 0 ? "DNS " + stats.dnsMs + " ms" : "") + (sig.isEmpty() ? "" : " · " + sig);
            } }), cardLp(2));
        content.addView(r1);
        content.addView(r2);
        havenPerformance();
        activityPage();
    }

    private void havenPerformance() {
        section("Haven");
        final Row helper = row("performance-adb", "Performance helper", null, true,
                new Runnable() { @Override public void run() { connectHelper(); PerformanceService.start(ApexActivity.this); } });
        binders.add(new Runnable() { @Override public void run() {
            boolean connected = Performance.prefs(ApexActivity.this).getBoolean("adb", false);
            helper.value(connected ? "Network ADB connected" : "Needs network ADB");
            helper.dot(connected ? Ui.GREEN : Ui.ORANGE);
        } });
        final Row airPlay = row("performance-airplay", "AirPlay", null, false, null);
        live(airPlay, new Val() { @Override public String get() { return AirPlayWatch.status(ApexActivity.this); } });
        televisionHistory();
        final Row restrictions = row("standby-apps", "Restricted background apps", null, true,
                new Runnable() { @Override public void run() { standbyPicker(); } });
        live(restrictions, new Val() { @Override public String get() {
            int count = StandbyBuckets.restricted(ApexActivity.this).size();
            return count == 0 ? "None set by Apex" : count + " set by Apex";
        } });
        final Row log = row("performance-log", "Activity log", null, true, new Runnable() {
            @Override public void run() {
                StringBuilder history = new StringBuilder();
                for (String[] entry : Performance.activity(ApexActivity.this)) {
                    history.append(entry[0]).append('\n').append(entry[1]).append("\n\n");
                }
                new AlertDialog.Builder(ApexActivity.this).setTitle("Activity log")
                        .setMessage(history.length() == 0 ? "No activity recorded yet" : history.toString().trim())
                        .setPositiveButton("Close", null).show();
            }
        });
        live(log, new Val() { @Override public String get() {
            return Performance.prefs(ApexActivity.this).getString("latest_activity", "No activity yet");
        } });
    }

    private void televisionHistory() {
        final TelevisionPerformance.Metric[] metrics = TelevisionPerformance.Metric.values();
        final Row[] lines = new Row[metrics.length];
        for (final TelevisionPerformance.Metric metric : metrics) {
            lines[metric.ordinal()] = row("history:" + metric.name(), metric.title, null, true, new Runnable() {
                @Override public void run() { showTelevisionHistory(metric); }
            }).about("Waiting for the first screen-on sample");
        }
        binders.add(new Runnable() {
            private long lastTime = -1, firstTime = -1, readMinute = -1;
            private String raw;

            @Override public void run() {
                String data = TelevisionPerformance.historyData(ApexActivity.this);
                long minute = System.currentTimeMillis() / 60_000;
                if (minute == readMinute && data.equals(raw)) return;
                readMinute = minute;
                raw = data;
                List<TelevisionPerformance.Sample> history = TelevisionPerformance.history(data);
                boolean empty = history.isEmpty();
                long newest = empty ? 0 : history.get(history.size() - 1).time;
                long oldest = empty ? 0 : history.get(0).time;
                if (lastTime == newest && firstTime == oldest) return;
                lastTime = newest;
                firstTime = oldest;
                for (TelevisionPerformance.Metric metric : metrics) {
                    Row line = lines[metric.ordinal()];
                    if (empty) {
                        line.value("Unavailable");
                        line.about("Waiting for the first screen-on sample");
                        continue;
                    }
                    double first = -1, last = -1, peak = -1;
                    int readings = 0;
                    for (TelevisionPerformance.Sample sample : history) {
                        double value = sample.value(metric);
                        if (value < 0) continue;
                        if (first < 0) first = value;
                        last = value;
                        peak = Math.max(peak, value);
                        ++readings;
                    }
                    line.value(metric.format(history.get(history.size() - 1).value(metric)));
                    line.about("24 h peak " + metric.format(peak) + (readings > 1
                            ? " · trend " + metric.trend(first, last) : ""));
                }
            }
        });
    }

    private void showTelevisionHistory(TelevisionPerformance.Metric metric) {
        List<TelevisionPerformance.Sample> samples = TelevisionPerformance.history(this);
        StringBuilder history = new StringBuilder();
        if (!samples.isEmpty() && metric.ordinal() >= TelevisionPerformance.Metric.HOME_INTERVAL_JANK.ordinal())
            history.append("Frames rendered between consecutive samples\n\n");
        else if (!samples.isEmpty() && metric.ordinal() >= TelevisionPerformance.Metric.HOME_JANK.ordinal())
            history.append("Android’s frame totals at each sample\n\n");
        for (int i = samples.size() - 1; i >= 0; i--) {
            TelevisionPerformance.Sample sample = samples.get(i);
            history.append(Watch.ago(sample.time)).append(" · ").append(metric.format(sample.value(metric))).append('\n');
        }
        new AlertDialog.Builder(this).setTitle(metric.title + " · last 24 hours")
                .setMessage(samples.isEmpty() ? "Waiting for a screen-on sample" : history.toString().trim())
                .setPositiveButton("Close", null).show();
    }

    private void standbyPicker() {
        final List<android.content.pm.ApplicationInfo> apps = StandbyBuckets.apps(getPackageManager());
        final Set<String> restricted = StandbyBuckets.restricted(this);
        String[] labels = new String[apps.size()];
        for (int i = 0; i < labels.length; i++) {
            android.content.pm.ApplicationInfo app = apps.get(i);
            labels[i] = app.loadLabel(getPackageManager()) + (restricted.contains(app.packageName) ? " · Restricted" : "")
                    + "\n" + app.packageName;
        }
        new AlertDialog.Builder(this).setTitle("Restricted background apps")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int index) {
                        final String pkg = apps.get(index).packageName;
                        final boolean restrict = !restricted.contains(pkg);
                        String action = restrict ? "Restrict" : "Set active";
                        new AlertDialog.Builder(ApexActivity.this).setTitle(appLabel(pkg))
                                .setMessage(restrict ? "Ask Android to restrict background activity for this app."
                                        : "Return this app to Android’s active standby bucket.")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton(action, new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int which) {
                                        work.execute(new Runnable() { @Override public void run() {
                                            final String result = StandbyBuckets.set(ApexActivity.this, sh, pkg, restrict);
                                            runOnUiThread(new Runnable() { @Override public void run() {
                                                toast(result);
                                                refreshBinders();
                                            } });
                                        } });
                                    }
                                }).show();
                    }
                }).setNegativeButton("Close", null).show();
    }

    private View dualCard(String title, final TvStats.Series a, final TvStats.Series b, final int ca, final int cb, final Val value, final Val sub) {
        final LinearLayout c = (LinearLayout) metricCard(title, a, 0, ca, value, sub);
        final Ui.Spark sp = (Ui.Spark) c.getChildAt(c.getChildCount() - 1);
        binders.add(new Runnable() { @Override public void run() { sp.set2(a.snapshot(), b.snapshot(), ca, cb); } });
        return c;
    }

    private static String rate(long bps) {
        if (bps < 1024) return bps + " B/s";
        if (bps < 1024 * 1024) return (bps >> 10) + " KB/s";
        return String.format(Locale.US, "%.1f MB/s", bps / 1048576.0);
    }


    private void activityPage() {
        section("Running apps");
        if (!sh.ready()) {
            Row r = row("helper", "Apex Helper is needed to see running apps", helperLine(), true,
                    new Runnable() { @Override public void run() { connectHelper(); } });
            r.dot(Ui.ORANGE);
            return;
        }
        List<TvStats.Proc> p = procs;
        if (p.isEmpty()) row("procs-none", "Loading…", null, false, null);
        for (final TvStats.Proc x : p) {
            final String name = appLabel(x.pkg);
            Row r = row("proc:" + x.pkg, name, Storage.size(x.rssBytes) + (x.cpu >= 1 ? " · " + Math.round(x.cpu) + "% CPU" : ""), true,
                    new Runnable() { @Override public void run() { appActions(x.pkg, name, false, true); } });
            if (PROTECTED.contains(x.pkg) || x.pkg.startsWith("com.homeswitch.")) r.about("Part of the TV · always kept running");
            if (x.cpu >= 50) r.dot(Ui.ORANGE);
        }
    }

    // ---- pages: This TV ----------------------------------------------------------------

    private void tvPage() {
        section("Network");
        live(row("wifi", "Wi-Fi", null, false, null), new Val() { @Override public String get() { return stats.ssid == null ? "Not connected" : stats.ssid; } });
        live(row("signal", "Signal", null, false, null), new Val() { @Override public String get() {
            if (stats.rssi == Integer.MIN_VALUE) return "—";
            int r = stats.rssi;
            String q = r > -55 ? "Excellent" : r > -67 ? "Good" : r > -75 ? "Fair" : "Weak";
            return q + " · " + r + " dBm" + (stats.wifiBand == null ? "" : " · " + stats.wifiBand) + (stats.linkMbps > 0 ? " · " + stats.linkMbps + " Mbps" : "");
        } });
        live(row("ip", "IP address", null, false, null), new Val() { @Override public String get() { return stats.lanIp == null ? "—" : stats.lanIp; } });
        live(row("tsip", "Tailscale", null, false, null), new Val() { @Override public String get() { return stats.tailscaleIp == null ? "Off" : stats.tailscaleIp; } });
        live(row("internet", "Internet", null, false, null), new Val() { @Override public String get() {
            if (stats.internetAt == 0) return "Checking…";
            if (stats.internetMs < 0) return "No connection";
            String q = stats.internetMs < 40 ? "Excellent" : stats.internetMs < 100 ? "Good" : "Slow";
            return q + " · " + stats.internetMs + " ms" + (stats.dnsMs >= 0 ? " · DNS " + stats.dnsMs + " ms" : "");
        } });

        section("System");
        row("model", "Model", TvStats.model(), false, null);
        row("android", "Android", Build.VERSION.RELEASE + " · security " + Build.VERSION.SECURITY_PATCH, false, null);
        live(row("uptime", "On for", null, false, null), new Val() { @Override public String get() { return duration(stats.uptimeMs); } });
        live(row("disk", "Storage", null, false, null), new Val() { @Override public String get() {
            long[] ft = Storage.freeTotal(); return Storage.size(ft[0]) + " free of " + Storage.size(ft[1]); } });

        section("Bedroom TV");
        bedroomRow("com.homeswitch.tv", "Home Switch", "Remote buttons, app switcher and Control Center.");
        bedroomRow("com.homeswitch.launcher", "Home", "The home screen.");
        final Row appsButton = row("remoteApps", "All Apps button → Haven Apps", null, true,
                new Runnable() { @Override public void run() {
                    RemoteButtons.toggle(ApexActivity.this);
                    refreshBinders();
                    work.execute(new Runnable() { @Override public void run() {
                        RemoteButtons.sync(ApexActivity.this, sh);
                        runOnUiThread(new Runnable() { @Override public void run() { refreshBinders(); } });
                    } });
                } });
        binders.add(new Runnable() { @Override public void run() {
            appsButton.value(RemoteButtons.enabled(ApexActivity.this) ? "On" : "Off");
            String status = RemoteButtons.status();
            appsButton.about(status).about.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
        } });
        Row ap = bedroomRow("com.homeswitch.airplay", "AirPlay", "“Bedroom TV” for iPhone, iPad and Mac. OK restarts it.");
        ap.action = new Runnable() { @Override public void run() {
            sendBroadcast(new Intent("com.homeswitch.airplay.START").setClassName("com.homeswitch.airplay", "com.homeswitch.airplay.BootReceiver"));
            toast("Starting AirPlay…");
        } };
        Row hr = row("helper", "Apex Helper", null, true, new Runnable() { @Override public void run() { connectHelper(); } });
        final Row hrr = hr;
        binders.add(new Runnable() { @Override public void run() { hrr.value(helperLine()); hrr.dot(sh.ready() ? Ui.GREEN : Ui.ORANGE); } });

        section("Latest crashes");
        crashRow("com.homeswitch.launcher", "Home");
        crashRow("com.homeswitch.tv", "Home Switch");
        crashRow("com.homeswitch.airplay", "Screen Mirroring");
        crashRow(getPackageName(), "Apex");

    }

    private void crashRow(String pkg, String name) {
        final Row report = row("crash:" + pkg, name, "No recorded crash", true, null);
        Intent request = new Intent(com.homeswitch.reliability.CrashReportReceiver.ACTION)
                .setClassName(pkg, com.homeswitch.reliability.CrashReportReceiver.class.getName())
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        sendOrderedBroadcast(request, com.homeswitch.reliability.CrashReportReceiver.CONTROL,
                new android.content.BroadcastReceiver() {
                    @Override public void onReceive(Context context, Intent intent) {
                        String crash = getResultData();
                        if (crash == null || isDestroyed()) return;
                        int last = crash.lastIndexOf('\n');
                        String latest = crash.substring(last + 1);
                        int frame = latest.indexOf('\t');
                        report.value(frame < 0 ? latest : latest.substring(0, frame));
                        report.action = new Runnable() {
                            @Override public void run() {
                                new AlertDialog.Builder(ApexActivity.this)
                                        .setTitle(name + " crash history")
                                        .setMessage(crash.replace("\n", "\n\n").replace('\t', '\n'))
                                        .setPositiveButton("Close", null).show();
                            }
                        };
                    }
                }, null, 0, null, null);
    }

    private Row bedroomRow(final String pkg, String name, String about) {
        final Row r = row("app:" + pkg, name, null, true, null);
        r.about(about);
        binders.add(new Runnable() { @Override public void run() {
            boolean installed;
            try { getPackageManager().getPackageInfo(pkg, 0); installed = true; } catch (Exception e) { installed = false; }
            if (!installed) { r.value("Not installed"); r.dot(Ui.GRAY); return; }
            if (!sh.ready()) { r.value("Installed"); r.dot(Ui.GRAY); return; }
            boolean run = stats.isRunning(pkg);
            String v = run ? "Running" : "Stopped";
            if (pkg.equals("com.homeswitch.tv")) v += stats.switchServiceOn ? " · buttons on" : " · buttons off";
            r.value(v);
            r.dot(run && (!pkg.equals("com.homeswitch.tv") || stats.switchServiceOn) ? Ui.GREEN : Ui.ORANGE);
        } });
        return r;
    }

    private View metricCard(String title, final TvStats.Series series, final float max, final int color, final Val value, final Val sub) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(14), dp(18), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(Ui.CARD);
        c.setBackground(bg);
        TextView t = label(title.toUpperCase(Locale.ROOT), 11, Ui.TEXT3, true);
        t.setLetterSpacing(0.08f);
        c.addView(t);
        // Big number, then one quiet line of detail under it (never wraps into the number).
        final TextView v = label("", 26, Color.WHITE, true);
        v.setMaxLines(1);
        final TextView s = label("", 12, Ui.TEXT2, false);
        s.setMaxLines(1);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        c.addView(v);
        c.addView(s);
        final Ui.Spark sp = new Ui.Spark(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = dp(6);
        c.addView(sp, lp);
        binders.add(new Runnable() { @Override public void run() {
            v.setText(value.get());
            s.setText(sub.get());
            int col = color == Ui.GREEN ? tempColor(stats.temp) : color;
            sp.set(series.snapshot(), max, col);
        } });
        return c;
    }

    // ---- pages: Servers ----------------------------------------------------------------

    private void serversPage() {
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, 0, 0, dp(6));
        final TextView when = label("", 14, Ui.TEXT2, false);
        top.addView(when, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(button("check", "Check Now", new Runnable() { @Override public void run() { checkServers(); } }));
        content.addView(top);
        binders.add(new Runnable() { @Override public void run() {
            when.setText(watch.checking ? "Checking now…" : watch.checkedAt == 0 ? "Not checked yet" : "Checked " + Watch.ago(watch.checkedAt) + " · every 15 minutes in the background");
        } });

        section("CyberNet Labs website");
        List<Watch.Check> site = watch.group("site");
        if (site.isEmpty()) row("site-none", watch.sites().isEmpty() ? "No website set" : Watch.Uri.host(watch.sites().get(0)), "Not checked yet", false, null);
        for (Watch.Check c : site) checkRow(c, null);
        for (Watch.Check c : site) if (c.id.startsWith("site:")) uptimeRow(c.id);

        section("Plex Media Server");
        List<Watch.Check> plex = watch.group("plex");
        if (plex.isEmpty()) {
            Row r = row("plex-none", watch.plexNote.isEmpty() ? "Not checked yet" : "Plex", null, false, null);
            if (!watch.plexNote.isEmpty()) r.about(watch.plexNote);
        }
        for (Watch.Check c : plex) checkRow(c, null);

        List<Watch.Check> ts = watch.group("ts");
        sectionWithNote("Tailscale machines", watch.tsSource);
        if (ts.isEmpty()) {
            Row r = row("ts-none", "No machines yet", "Set up", true, new Runnable() { @Override public void run() { tailscaleHelp(); } });
            r.about("Apex needs your machine list once. See how to connect it.");
        }
        for (final Watch.Check c : ts) {
            checkRow(c, new Runnable() { @Override public void run() { machineActions(c); } });
        }

        section("Settings");
        row("alerts", "Alerts on the TV", WatchReceiver.alertsOn(this) ? "On" : "Off", true, new Runnable() { @Override public void run() {
            WatchReceiver.setAlerts(ApexActivity.this, !WatchReceiver.alertsOn(ApexActivity.this)); rebuild(); } })
                .about("A small notice in the corner when a watched server goes down or comes back. It also appears in Control Center's Notifications.");
        row("tshelp", "Tailscale live status", watch.hasTailscaleApi() ? "Connected" : "Set up", true,
                new Runnable() { @Override public void run() { tailscaleHelp(); } })
                .about(watch.hasTailscaleApi() ? "Machine list and online status come straight from Tailscale."
                        : "Optional: with a Tailscale API key Apex also knows last-seen times and key expiry.");
    }

    private void checkRow(final Watch.Check c, Runnable action) {
        Row r = row("check:" + c.id, c.name, c.value, action != null, action);
        if (c.detail != null && !c.detail.isEmpty()) r.about(c.detail);
        if (c.state != Watch.INFO) r.dot(Ui.stateColor(c.state));
        if (c.group.equals("ts") && c.important) r.title.setText("★  " + c.name);
    }

    private void uptimeRow(String id) {
        List<long[]> h = watch.history(id);
        if (h.size() < 2) return;
        int up = 0, n = 0; long sum = 0;
        float[] ms = new float[h.size()];
        for (int i = 0; i < h.size(); i++) {
            long[] x = h.get(i);
            ms[i] = Math.max(0, x[1]);
            if (x[2] != Watch.DOWN) { up++; if (x[1] > 0) { sum += x[1]; n++; } }
        }
        Row r = row("uptime:" + id, "Last " + (h.size() >= 90 ? "24 hours" : duration(h.get(h.size() - 1)[0] - h.get(0)[0])),
                String.format(Locale.US, "%.1f%% up · avg %d ms", 100f * up / h.size(), n == 0 ? 0 : sum / n), false, null);
        Ui.Spark sp = new Ui.Spark(this);
        sp.set(ms, 0, Ui.BLUE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(120), dp(26));
        lp.leftMargin = dp(14);
        ((LinearLayout) r.view).addView(sp, lp);
    }

    private void machineActions(final Watch.Check c) {
        final boolean on = watch.watched().contains(c.machine);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(c.name)
                .setMessage((c.value == null ? "" : c.value) + (c.detail == null ? "" : "\n" + c.detail)
                        + "\n\n" + (on ? "Apex alerts you when this machine goes offline." : "Watch it to get an alert when it goes offline."))
                .setPositiveButton(on ? "Stop Watching" : "Watch", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        watch.setWatched(c.machine, !on);
                        checkServers();
                    }
                })
                .setNegativeButton("Close", null).show();
    }

    private void tailscaleHelp() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Tailscale live status")
                .setMessage("Apex checks each machine from this TV (ping, SSH, web, Proxmox, Plex…). For the full picture — "
                        + "online status, last seen and key expiry — create a read-only API key or OAuth client at "
                        + "login.tailscale.com → Settings → Keys, then ask Claude on your Mac to send it to Apex. "
                        + "Nothing needs typing on the TV.")
                .setPositiveButton("OK", null).show();
    }

    // ---- rows & bits -------------------------------------------------------------------

    interface Val { String get(); }

    /** A settings-style row: title left, value right, optional dot and caption. */
    final class Row {
        final View view;
        final TextView title, value;
        TextView about;
        final Ui.Dot dot;
        Runnable action;
        final LinearLayout texts;
        Row(View view, TextView title, TextView value, Ui.Dot dot, LinearLayout texts) {
            this.view = view; this.title = title; this.value = value; this.dot = dot; this.texts = texts;
        }
        Row about(String s) {
            if (about == null) {
                about = label("", 12, Ui.TEXT3, false);
                about.setPadding(0, dp(2), 0, 0);
                about.setMaxLines(2);
                texts.addView(about);
            }
            about.setText(s);
            return this;
        }
        void value(String s) { value.setText(s == null ? "" : s); }
        void dot(int color) { dot.set(color); dot.setVisibility(View.VISIBLE); }
    }

    private Row live(final Row r, final Val v) {
        binders.add(new Runnable() { @Override public void run() { r.value(v.get()); } });
        return r;
    }

    private Row row(String id, String title, String value, final boolean actionable, Runnable action) {
        final LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setFocusable(true);
        v.setTag(id);
        v.setPadding(dp(18), dp(12), dp(18), dp(12));
        final GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(Color.TRANSPARENT);
        v.setBackground(bg);
        final Ui.Dot dot = new Ui.Dot(this);
        dot.setVisibility(View.GONE);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(10), dp(10));
        dl.rightMargin = dp(12);
        v.addView(dot, dl);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView t = label(title, 16, Ui.TEXT, false);
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        v.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView val = label(value == null ? "" : value, 14, Ui.TEXT2, false);
        val.setMaxLines(1);
        val.setMaxWidth(dp(300));
        val.setPadding(dp(12), 0, 0, 0);
        v.addView(val);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(3);
        v.setLayoutParams(lp);
        final Row r = new Row(v, t, val, dot, texts);
        r.action = action;
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean has) {
                boolean act = r.action != null;
                bg.setColor(has ? Color.argb(act ? 245 : 46, 255, 255, 255) : Color.TRANSPARENT);
                t.setTextColor(has && act ? Color.BLACK : Ui.TEXT);
                val.setTextColor(has && act ? Color.argb(160, 0, 0, 0) : Ui.TEXT2);
                if (r.about != null) r.about.setTextColor(has && act ? Color.argb(130, 0, 0, 0) : Ui.TEXT3);
                view.animate().scaleX(has ? 1.03f : 1f).scaleY(has ? 1.03f : 1f).translationZ(has ? dp(8) : 0).setDuration(160)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
        });
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { if (r.action != null) r.action.run(); }
        });
        content.addView(v);
        return r;
    }

    private TextView button(String id, String text, final Runnable action) {
        final TextView b = label(text, 15, Color.WHITE, true);
        b.setTag("btn:" + id);
        b.setFocusable(true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(26), dp(11), dp(26), dp(11));
        final GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(22));
        bg.setColor(Color.argb(46, 255, 255, 255));
        b.setBackground(bg);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                bg.setColor(has ? Color.argb(250, 255, 255, 255) : Color.argb(46, 255, 255, 255));
                b.setTextColor(has ? Color.BLACK : Color.WHITE);
                v.animate().scaleX(has ? 1.07f : 1f).scaleY(has ? 1.07f : 1f).translationZ(has ? dp(10) : 0).setDuration(160).start();
            }
        });
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { action.run(); } });
        return b;
    }

    private void section(String title) { sectionWithNote(title, null); }

    private void sectionWithNote(String title, String note) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.BOTTOM);
        l.setPadding(dp(18), dp(26), dp(18), dp(8));
        TextView t = label(title, 13, Ui.TEXT3, true);
        l.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (note != null && !note.isEmpty()) l.addView(label(note, 12, Ui.TEXT3, false));
        content.addView(l);
    }

    private TextView label(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return t;
    }

    private String appLabel(String pkg) {
        try { PackageManager pm = getPackageManager(); return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); }
        catch (Exception e) { return pkg; }
    }

    private static String duration(long ms) {
        long m = ms / 60_000, d = m / 1440, hh = (m % 1440) / 60, mm = m % 60;
        if (d > 0) return d + (d == 1 ? " day " : " days ") + hh + " h";
        if (hh > 0) return hh + " h " + mm + " min";
        return mm + " min";
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) { if (b.length() > 0) b.append(", "); b.append(s); }
        return b.toString();
    }

    private void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show(); }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
