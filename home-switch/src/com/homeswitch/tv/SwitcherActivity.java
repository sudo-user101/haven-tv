package com.homeswitch.tv;

import com.homeswitch.performance.SwitchFrames;

import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;

import android.animation.Animator;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import com.homeswitch.ui.PillMetrics;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Apple TV-style app switcher that floats over whatever is playing.
 *
 * The video stays visible: only a soft gradient "shelf" darkens the bottom of the
 * screen where the cards sit, so the UI is readable without hiding the picture.
 * Cards have a glass edge and a sheen when selected; the selected card stays centred.
 * OK opens, hold OK closes the app, Back dismisses.
 */
public class SwitcherActivity extends Activity {

    // Sizes in dp. The screen is 960 x 540 dp on a 1080p TV.
    static final int CARD_W = 288;
    static final int CARD_H = 162;   // 16:9
    private static final int GAP = 44;
    private static final float FOCUS_SCALE = 1.10f;
    private static final float DIM_ALPHA = 0.62f;

    private SharedPreferences prefs;
    private FrameLayout root;
    private SwitcherPill clock;
    private boolean launching = false;
    private HorizontalScrollView scroller;
    private SwitchFrames frames;
    private LinearLayout row;
    private TextView hint;
    private View veil, shelf;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        frames = new SwitchFrames(getWindow());
        frames.mark("switcher open");
        prefs = getSharedPreferences(HomeKeyService.PREFS, MODE_PRIVATE);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

        root = new FrameLayout(this);

        // 1. Very light veil over the whole picture so the video recedes a little.
        veil = new View(this);
        veil.forceHasOverlappingRendering(false);
        veil.setBackgroundColor(Color.argb(56, 0, 0, 0));
        root.addView(veil, match());

        // 2. The shelf: transparent at the top, deep smoky black at the bottom.
        shelf = new View(this);
        shelf.forceHasOverlappingRendering(false);
        shelf.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{
                Color.argb(238, 5, 5, 7),
                Color.argb(214, 5, 5, 7),
                Color.argb(150, 5, 5, 7),
                Color.argb(0, 5, 5, 7)}));
        int screenH = getResources().getDisplayMetrics().heightPixels;
        root.addView(shelf, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (screenH * 0.66f), Gravity.BOTTOM));

        // 3. A soft top fade so the clock reads over bright scenes.
        View topFade = new View(this);
        topFade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                Color.argb(120, 0, 0, 0), Color.argb(0, 0, 0, 0)}));
        root.addView(topFade, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(110), Gravity.TOP));

        if (getIntent().getStringExtra(HomeKeyService.EXTRA_CURRENT) != null) {
            clock = new SwitcherPill(this);
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            cp.topMargin = dp(PillMetrics.TOP_DP) - dp(24);
            cp.rightMargin = dp(PillMetrics.RIGHT_DP) - dp(24);
            root.addView(clock, cp);
        }

        // The card row, sitting on the shelf.
        scroller = new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipChildren(false);
        scroller.setClipToPadding(false);
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        int side = (getResources().getDisplayMetrics().widthPixels - dp(CARD_W)) / 2;
        row.setPadding(side, dp(36), side, dp(24));
        scroller.addView(row);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        sp.bottomMargin = dp(58);
        root.addView(scroller, sp);

        hint = new TextView(this);
        style(hint, 12, Color.argb(130, 255, 255, 255), false);
        hint.setText("OK  Open      ·      Hold OK  Close      ·      Back  Dismiss");
        hint.setLetterSpacing(0.04f);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hp.bottomMargin = dp(26);
        root.addView(hint, hp);

        setContentView(root);

        boolean reduced = Motion.reduced(this);
        int fade = reduced ? Motion.REDUCED : 220;
        veil.setAlpha(0f);
        shelf.setAlpha(0f);
        scroller.setAlpha(0f);
        Motion.fadeDirect(veil, 1, fade, null);
        Motion.fadeDirect(shelf, 1, fade, null);
        Motion.fade(scroller, 1, fade, null);
        if (clock != null) clock.enter(fade);
        buildCards();

    }

    private static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newFixedThreadPool(2);
    private final java.util.Map<String, Intent> launches = new java.util.HashMap<>();
    private int cardGeneration;

    private static final class Card {
        final String pkg, label;
        final Intent intent;
        final Drawable icon, banner;
        final Bitmap thumbnail;

        Card(String pkg, String label, Intent intent, Drawable icon, Drawable banner, Bitmap thumbnail) {
            this.pkg = pkg;
            this.label = label;
            this.intent = intent;
            this.icon = icon;
            this.banner = banner;
            this.thumbnail = thumbnail;
        }
    }

    private void buildCards() {
        final int generation = ++cardGeneration;
        IO.execute(new Runnable() {
            @Override public void run() {
                PackageManager pm = getPackageManager();
                final List<Card> cards = new ArrayList<>();
                for (String pkg : HomeKeyService.load(prefs)) {
                    Intent intent = HomeKeyService.launchIntent(pm, pkg);
                    if (intent == null) continue;
                    Bitmap thumb = thumbnail(pkg);
                    Drawable icon = null;
                    try { icon = pm.getApplicationIcon(pkg); }
                    catch (PackageManager.NameNotFoundException ignored) {}
                    cards.add(new Card(pkg, label(pm, pkg), intent, icon, thumb == null ? banner(pm, pkg) : null, thumb));
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!isFinishing() && !isDestroyed() && generation == cardGeneration) renderCards(cards);
                    }
                });
            }
        });
    }

    private void renderCards(List<Card> cards) {
        frames.mark("switcher cards");
        row.removeAllViews();
        cardViews.clear();
        launches.clear();
        List<String> valid = new ArrayList<>();
        if (cards.isEmpty()) {
            TextView empty = new TextView(this);
            style(empty, 20, Color.argb(200, 255, 255, 255), true);
            empty.setText("No recent apps");
            empty.setGravity(Gravity.CENTER);
            row.addView(empty, new LinearLayout.LayoutParams(dp(CARD_W), dp(CARD_H)));
            hint.setText("Back  Dismiss");
            return;
        }
        for (int i = 0; i < cards.size(); i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(CARD_W),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = i == 0 ? 0 : dp(GAP);
            Card model = cards.get(i);
            valid.add(model.pkg);
            launches.put(model.pkg, model.intent);
            row.addView(card(model), lp);
        }
        // Land on the app you came from (or the most recent one when opened from home).
        String current = getIntent().getStringExtra(HomeKeyService.EXTRA_CURRENT);
        int start = current != null ? Math.max(0, valid.indexOf(current)) : 0;
        focusAt(start, false);
        if (current != null && cardViews.containsKey(current) && !Motion.reduced(this)) {
            final FrameLayout tile = (FrameLayout) cardViews.get(current)[0];
            tile.post(new Runnable() {
                @Override public void run() {
                    if (launching || tile.getWidth() == 0 || tile.getHeight() == 0) return;
                    zoomFromApp(tile);
                }
            });
        }
    }

    private boolean initialCardFocus;

    private void focusAt(final int index, final boolean smooth) {
        final View v = row.getChildAt(Math.max(0, Math.min(index, row.getChildCount() - 1)));
        if (v == null) return;
        v.post(new Runnable() {
            @Override public void run() {
                boolean alreadyFocused = v.hasFocus();
                initialCardFocus = !smooth;
                boolean focused = v.requestFocus();
                initialCardFocus = false;
                if (!smooth || alreadyFocused || !focused) centre(v, smooth);
            }
        });
    }

    /** Keep the selected card in the middle of the screen. */
    private final Motion.Driver cardScroll = new Motion.Driver(0, Spring.FOCUS_DAMPING) {
        @Override protected void apply(float value) { scroller.scrollTo(Math.round(value), 0); }
    };

    private void centre(View v, boolean smooth) {
        int x = Math.max(0, v.getLeft() + v.getWidth() / 2 - scroller.getWidth() / 2);
        if (smooth && !Motion.reduced(this)) cardScroll.to(x, remote.settle(v));
        else cardScroll.snap(x);
    }

    /** pkg → {tile, card}, so Back can zoom the app you came from back to full screen. */
    private final java.util.Map<String, View[]> cardViews = new java.util.HashMap<>();

    private View card(Card model) {
        final String pkg = model.pkg;
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusable(true);
        card.setClipChildren(false);
        card.setClipToPadding(false);

        // Icon + name above the card.
        final LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(model.icon);
        header.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView name = new TextView(this);
        style(name, 15, Color.WHITE, true);
        name.setText(model.label);
        name.setSingleLine(true);
        name.setPadding(dp(9), 0, 0, 0);
        header.addView(name);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(18);
        card.addView(header, hlp);

        // The card: rounded, with a fine glass edge.
        final FrameLayout tile = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(Color.argb(200, 30, 30, 34));
        tile.setBackground(bg);
        tile.setClipToOutline(true);
        tile.setElevation(0);

        ImageView art = new ImageView(this);
        Bitmap thumb = model.thumbnail;
        Drawable banner = model.banner;
        if (thumb != null) {
            art.setImageBitmap(thumb);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(art, match());
        } else if (banner != null) {
            art.setImageDrawable(banner);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(art, match());
        } else {
            if (model.icon != null && model.icon.getConstantState() != null) {
                art.setImageDrawable(model.icon.getConstantState().newDrawable());
            }
            art.setScaleType(ImageView.ScaleType.FIT_CENTER);
            tile.addView(art, new FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER));
        }

        // Sheen: a soft light from the top edge, shown only on the selected card.
        final View sheen = new View(this);
        sheen.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                Color.argb(70, 255, 255, 255), Color.argb(14, 255, 255, 255), Color.argb(0, 255, 255, 255)}));
        sheen.setAlpha(0f);
        tile.addView(sheen, match());

        // Glass edge drawn on top of the artwork.
        GradientDrawable edge = new GradientDrawable();
        edge.setCornerRadius(dp(16));
        edge.setColor(Color.TRANSPARENT);
        edge.setStroke(Math.max(1, dp(1)), Color.argb(60, 255, 255, 255));
        tile.setForeground(edge);

        card.addView(tile, new LinearLayout.LayoutParams(dp(CARD_W), dp(CARD_H)));

        card.setAlpha(DIM_ALPHA);
        card.setPivotX(dp(CARD_W) / 2f);
        card.setPivotY(dp(CARD_H) + dp(40));
        header.setAlpha(0.8f);

        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                boolean reduced = Motion.reduced(SwitcherActivity.this);
                Motion.focus(v, has ? FOCUS_SCALE : 1f, has ? -dp(6) : 0, remote.settle(v), false);
                Motion.fade(v, has ? 1f : DIM_ALPHA, reduced ? Motion.REDUCED : 180, null);
                tile.setElevation(has && !remote.fast() && !reduced ? dp(6) : 0);
                if (has && !initialCardFocus) frames.mark("switcher focus");
                sheen.animate().alpha(has ? 1f : 0f).setDuration(200).start();
                header.animate().alpha(has ? 1f : 0.8f).setDuration(200).start();
                if (has && !initialCardFocus) centre(v, true);
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launch(pkg, tile, card); }
        });
        cardViews.put(pkg, new View[]{tile, card});
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { close(pkg, v); return true; }
        });
        return card;
    }

    private View entranceGhost;
    private Motion.Driver zoom;

    private ImageView ghost(FrameLayout tile, float width, float height) {
        ImageView copy = new ImageView(this);
        ImageView artwork = (ImageView) tile.getChildAt(0);
        Drawable image = artwork.getDrawable();
        if (image != null && image.getConstantState() != null) {
            copy.setImageDrawable(image.getConstantState().newDrawable());
        }
        copy.setScaleType(artwork.getScaleType());
        copy.setBackground(tile.getBackground().getConstantState().newDrawable());
        copy.setClipToOutline(true);
        copy.setElevation(dp(24));
        root.addView(copy, new FrameLayout.LayoutParams(Math.round(width), Math.round(height)));
        return copy;
    }

    private void zoomFromApp(final FrameLayout tile) {
        final ImageView copy = ghost(tile, tile.getWidth(), tile.getHeight());
        entranceGhost = copy;
        frames.mark("switcher zoom in");
        animateZoom(copy, tile, true);
        copy.animate().alpha(0f).setStartDelay(220).setDuration(200).withLayer()
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (entranceGhost == copy) entranceGhost = null;
                        root.removeView(copy);
                    }
                }).start();
    }

    private void animateZoom(final ImageView copy, View tile, boolean entering) {
        int[] loc = new int[2];
        tile.getLocationInWindow(loc);
        FrameLayout.LayoutParams size = (FrameLayout.LayoutParams) copy.getLayoutParams();
        final float x = loc[0], y = loc[1];
        final float dx = (root.getWidth() - size.width) / 2f - x;
        final float dy = (root.getHeight() - size.height) / 2f - y;
        final float scale = Math.max(root.getWidth() / (float) size.width, root.getHeight() / (float) size.height);
        if (zoom != null) zoom.stop();
        zoom = new Motion.Driver(entering ? 1 : 0, Spring.SHEET_DAMPING) {
            @Override protected void apply(float fraction) {
                float size = 1 + (scale - 1) * fraction;
                copy.setScaleX(size);
                copy.setScaleY(size);
                copy.setTranslationX(x + dx * fraction);
                copy.setTranslationY(y + dy * fraction);
            }
        };
        zoom.snap(entering ? 1 : 0);
        zoom.to(entering ? 0 : 1, 420);
    }

    private void launch(final String pkg, final FrameLayout tile, final View card) {
        if (launching) return;
        launching = true;
        frames.mark("switcher launch");
        if (Motion.reduced(this) || tile.getWidth() == 0 || tile.getHeight() == 0) {
            Motion.fade(scroller, 0, Motion.REDUCED, new Runnable() {
                @Override public void run() { open(pkg); }
            });
            return;
        }
        ImageView copy;
        if (entranceGhost != null && pkg.equals(getIntent().getStringExtra(HomeKeyService.EXTRA_CURRENT))) {
            copy = (ImageView) entranceGhost;
            entranceGhost = null;
            copy.animate().cancel();
            zoom.to(1, 420);
        } else {
            copy = ghost(tile, tile.getWidth() * card.getScaleX(), tile.getHeight() * card.getScaleY());
            animateZoom(copy, tile, false);
        }
        copy.animate().alpha(1f).setStartDelay(0).setDuration(420).withLayer()
                .withEndAction(new Runnable() { @Override public void run() { open(pkg); } }).start();
        scroller.animate().alpha(0f).setDuration(220).withLayer().start();
        hint.animate().alpha(0f).setDuration(220).start();
        if (clock != null) Motion.fade(clock, 0, 220, null);
    }

    /** Back over the home screen: the row dips, then springs outward and fades as the veil lifts. */
    private void dismissOutward() {
        if (launching) return;
        launching = true;
        frames.mark("switcher dismiss");
        int duration = Motion.reduced(this) ? Motion.REDUCED : 420;
        scroller.setPivotX(scroller.getWidth() / 2f);
        scroller.setPivotY(scroller.getHeight() / 2f);
        Motion.transform(scroller, 0, -dp(14), 1.14f, 420, false);
        Motion.fade(scroller, 0, duration, new Runnable() {
            @Override public void run() { finish(); overridePendingTransition(0, 0); }
        });
        Motion.fadeDirect(veil, 0, duration, null);
        Motion.fadeDirect(shelf, 0, duration, null);
        Motion.fade(hint, 0, duration, null);
        if (clock != null) Motion.fade(clock, 0, duration, null);
    }

    private void open(String pkg) {
        Intent cached = launches.get(pkg);
        Intent i = cached == null ? null : new Intent(cached);
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try {
                startActivity(i);
                appOpened = true;
            } catch (android.content.ActivityNotFoundException | SecurityException e) {
                android.util.Log.d("HomeSwitch", "Could not open switcher app", e);
            }
        }
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    /** Card floats up and away (like swiping an app closed on tvOS), then the app is stopped. */
    private void close(final String pkg, final View v) {
        final int idx = row.indexOfChild(v);
        Motion.transform(v, 0, -dp(220), .92f, 320, false);
        v.animate().alpha(0f).setDuration(Motion.reduced(this) ? Motion.REDUCED : 320).withLayer()
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        row.removeView(v);
                        cardViews.remove(pkg);
                        launches.remove(pkg);
                        IO.execute(new Runnable() {
                            @Override public void run() {
                                List<String> list = HomeKeyService.load(prefs);
                                list.remove(pkg);
                                HomeKeyService.save(prefs, list);
                                HomeKeyService.thumbFile(SwitcherActivity.this, pkg).delete();
                                ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).killBackgroundProcesses(pkg);
                            }
                        });
                        if (row.getChildCount() == 0) {
                            ++cardGeneration;
                            renderCards(java.util.Collections.<Card>emptyList());
                        } else {
                            LinearLayout.LayoutParams first = (LinearLayout.LayoutParams) row.getChildAt(0).getLayoutParams();
                            first.leftMargin = 0;
                            row.getChildAt(0).setLayoutParams(first);
                            focusAt(idx, true);
                        }
                    }
                }).start();
    }

    private static final android.util.LruCache<String, Thumbnail> THUMBNAILS =
            new android.util.LruCache<String, Thumbnail>(2 * 1024 * 1024) {
                @Override protected int sizeOf(String key, Thumbnail value) {
                    return value.bitmap.getAllocationByteCount();
                }
            };

    private static final class Thumbnail {
        final long modified, bytes;
        final Bitmap bitmap;

        Thumbnail(long modified, long bytes, Bitmap bitmap) {
            this.modified = modified;
            this.bytes = bytes;
            this.bitmap = bitmap;
        }
    }

    static int cacheBytes() { return THUMBNAILS.size() + com.homeswitch.ui.Glyph.cacheBytes(); }

    static void trimCaches(boolean clear) {
        THUMBNAILS.trimToSize(clear ? 0 : THUMBNAILS.maxSize() / 2);
        if (clear) com.homeswitch.ui.Glyph.trimCache();
        else com.homeswitch.ui.Glyph.trimCacheHalf();
    }

    /** Last good screenshot of the app, saved by HomeKeyService. */
    private Bitmap thumbnail(String pkg) {
        File file = HomeKeyService.thumbFile(this, pkg);
        long modified = file.lastModified(), bytes = file.length();
        if (modified == 0 || bytes == 0) {
            THUMBNAILS.remove(pkg);
            return null;
        }
        Thumbnail cached = THUMBNAILS.get(pkg);
        if (cached != null && cached.modified == modified && cached.bytes == bytes) return cached.bitmap;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap != null) THUMBNAILS.put(pkg, new Thumbnail(modified, bytes, bitmap));
        return bitmap;
    }

    private Drawable banner(PackageManager pm, String pkg) {
        try {
            Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i != null && i.getComponent() != null) {
                Drawable d = pm.getActivityBanner(i.getComponent());
                if (d != null) return d;
            }
            return pm.getApplicationBanner(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    private String label(PackageManager pm, String pkg) {
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return pm.getApplicationLabel(ai).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    private final Motion.Input remote = new Motion.Input();

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        HomeKeyService.noteInput();
        View previous = getCurrentFocus();
        remote.key(event, previous);
        boolean handled = super.dispatchKeyEvent(event);
        remote.afterDirection(event, previous, getCurrentFocus());
        return handled;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (launching) return true; // ignore keys while the launch animation plays
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            String current = getIntent().getStringExtra(HomeKeyService.EXTRA_CURRENT);
            View[] cv = current == null ? null : cardViews.get(current);
            if (cv != null) launch(current, (FrameLayout) cv[0], cv[1]);   // zoom back into the app you came from
            else dismissOutward();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private boolean appOpened;

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        OverlaySignal.close(this, getIntent(), "switcher", appOpened);
        setIntent(intent);
        appOpened = false;
    }

    @Override public void finish() {
        if (!isFinishing()) OverlaySignal.close(this, getIntent(), "switcher", appOpened);
        super.finish();
    }

    @Override protected void onDestroy() {
        if (isFinishing()) OverlaySignal.close(this, getIntent(), "switcher", appOpened);
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        remote.clear();
        frames.stop();
        cardScroll.stop();
        if (zoom != null) zoom.stop();
        super.onPause();
        finish(); // never linger behind other apps
    }

    /** Text style with a soft shadow so it stays readable over any video. */
    private void style(TextView t, int sp, int color, boolean medium) {
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        t.setShadowLayer(dp(6), 0, dp(1), Color.argb(170, 0, 0, 0));
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }
}
