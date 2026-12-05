package com.homeswitch.launcher;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.homeswitch.apps.AppsPress;
import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;
import com.homeswitch.ui.Avatar;

import java.util.ArrayList;
import java.util.List;

/** Transient global viewing mode picker. */
public final class ModePickerActivity extends Activity {
    private static final int IDLE_MS = 6000, CLOSE_MS = 250, STAGGER_MS = 40;
    private static ModePickerActivity active;

    private final List<Card> cards = new ArrayList<>();
    private final Runnable timeout = new Runnable() {
        @Override public void run() { close(); }
    };
    private FrameLayout root;
    private View scrim;
    private HorizontalScrollView scroll;
    private Card current;
    private AppPrefs.Profile profile;
    private ViewingModes modes;
    private Typeface semibold, regular;
    private int focus;
    private boolean expanded, closing, reduced;

    static boolean advanceOpenPicker() {
        if (active == null || active.closing) return false;
        active.expand();
        return true;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        active = this;
        HomeActivity.prepareForModePicker();
        AppsActivity.dismissForModePicker();

        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        getWindow().setWindowAnimations(0);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        reduced = Motion.reduced(this);
        semibold = Typeface.createFromAsset(getAssets(), "fonts/Inter-SemiBold.ttf");
        regular = Typeface.createFromAsset(getAssets(), "fonts/Inter-Regular.ttf");
        profile = AppPrefs.current(this);
        modes = ModePrefs.get(this, profile.id);
        root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setFocusableInTouchMode(true);
        scrim = new View(this);
        scrim.setBackgroundColor(0x66000000);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        current = new Card(modes.active, true);
        cards.add(current);
        root.addView(current, new FrameLayout.LayoutParams(dp(360), dp(220), Gravity.CENTER));
        setContentView(root);
        root.requestFocus();
        show(current, 0, 0);
        scrim.setAlpha(0);
        Motion.fadeDirect(scrim, 1f, reduced ? Motion.REDUCED : CLOSE_MS, null);
        resetTimeout();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.hasExtra("overlayId")) setIntent(intent);
        if (!closing) expand();
    }

    private void show(Card card, float x, int delay) {
        card.setAlpha(0);
        Motion.place(card, x, 0, reduced ? 1f : .92f);
        card.postDelayed(new Runnable() {
            @Override public void run() {
                if (closing) return;
                Motion.transform(card, 0, 0, 1, Spring.PILL, false);
                Motion.fadeDirect(card, 1, reduced ? Motion.REDUCED : Spring.PILL_COLLAPSE, null);
            }
        }, reduced ? 0 : delay);
    }

    private void expand() {
        resetTimeout();
        if (expanded) return;
        expanded = true;
        root.removeView(current);
        current.hint.setVisibility(View.INVISIBLE);
        current.content.setContentDescription(modes.active.name + ", current mode");
        current.content.setFocusable(true);
        for (ViewingModes.Mode mode : modes.modes)
            if (!mode.id.equals(modes.active.id)) cards.add(new Card(mode, false));

        int screen = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int cardWidth = dp(360), gap = dp(18), padding = dp(24);
        int width = Math.max(dp(148), Math.min(dp(204), (screen - 2 * padding - cardWidth - 3 * gap) / 3));
        int rowWidth = Math.min(screen, 2 * padding + cardWidth + (cards.size() - 1) * (width + gap));

        scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(padding, 0, padding, 0);
        scroll.addView(row, new FrameLayout.LayoutParams(-2, -1));
        root.addView(scroll, new FrameLayout.LayoutParams(rowWidth, dp(280), Gravity.CENTER));
        for (int i = 0; i < cards.size(); i++) {
            Card card = cards.get(i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(i == 0 ? cardWidth : width, dp(220));
            lp.leftMargin = i == 0 ? 0 : gap;
            row.addView(card, lp);
            if (i > 0) show(card, -dp(36), i * STAGGER_MS);
        }
        // The current card starts at the screen centre even though its row slot is on the left.
        Motion.place(current, reduced ? 0 : (rowWidth - cardWidth) / 2f - padding, 0, current.getScaleX());
        Motion.transform(current, 0, 0, 1, Spring.PILL, false);
        Motion.fadeDirect(current, 1, reduced ? Motion.REDUCED : CLOSE_MS, null);
        selectFocus(0);
    }

    private void selectFocus(int index) {
        focus = Math.max(0, Math.min(cards.size() - 1, index));
        cards.get(focus).content.requestFocus();
    }

    private final class Card extends FrameLayout {
        final LinearLayout content;
        final TextView hint;

        Card(ViewingModes.Mode mode, boolean isCurrent) {
            super(ModePickerActivity.this);
            setClipChildren(false);
            content = new LinearLayout(ModePickerActivity.this);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setGravity(Gravity.CENTER);
            content.setPadding(dp(12), 0, dp(12), 0);
            GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xdc45454b, 0xe41a1a1e});
            glass.setCornerRadius(dp(30));
            glass.setStroke(dp(1), 0x55ffffff);
            content.setBackground(glass);
            addView(content, new FrameLayout.LayoutParams(-1, -1));

            FrameLayout circle = new FrameLayout(ModePickerActivity.this);
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(Color.TRANSPARENT);
            ring.setStroke(dp(2), mode.color);
            circle.setBackground(ring);
            ImageView avatar = new ImageView(ModePickerActivity.this);
            avatar.setImageDrawable(new Avatar(profile.name, profile.color));
            circle.addView(avatar, new FrameLayout.LayoutParams(dp(62), dp(62), Gravity.CENTER));
            content.addView(circle, new LinearLayout.LayoutParams(dp(72), dp(72)));

            TextView name = label(mode.name, isCurrent ? 28 : 21, Color.WHITE, semibold);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
            nameParams.topMargin = dp(12);
            content.addView(name, nameParams);
            if (isCurrent) content.addView(label("Current mode", 15, 0xcfffffff, regular));
            hint = isCurrent ? label("Press Back for other modes", 13, 0x99ffffff, regular) : null;
            if (hint != null) {
                LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
                hintParams.topMargin = dp(8);
                content.addView(hint, hintParams);
            }
            content.setContentDescription(isCurrent ? mode.name + ", current mode. Press Back for other modes" : mode.name);
            content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            content.setOnFocusChangeListener(new OnFocusChangeListener() {
                @Override public void onFocusChange(View view, boolean focused) {
                    glass.setStroke(dp(focused ? 2 : 1), focused ? 0xe6ffffff : 0x55ffffff);
                    Motion.focus(view, focused ? 1.08f : 1, focused ? -dp(6) : 0, Spring.FOCUS, false);
                }
            });
            content.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View view) {
                    if (!expanded) expand();
                    else if (!closing) {
                        ModePrefs.switchTo(ModePickerActivity.this, profile.id, mode.id);
                        close();
                    }
                }
            });
            content.setFocusable(!isCurrent);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        boolean direction = key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT
                || key == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean confirm = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean plus = key == KeyEvent.KEYCODE_ALL_APPS;
        if (!direction && !confirm && !plus && key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_DPAD_UP)
            return super.dispatchKeyEvent(event);
        if (closing || event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() != 0) return true;
        resetTimeout();
        if (key == KeyEvent.KEYCODE_BACK) onBackPressed();
        else if (!expanded && (direction || plus)) expand();
        else if (expanded && key == KeyEvent.KEYCODE_DPAD_LEFT) selectFocus(focus - 1);
        else if (expanded && key == KeyEvent.KEYCODE_DPAD_RIGHT) selectFocus(focus + 1);
        else if (expanded && confirm) cards.get(focus).content.performClick();
        return true;
    }

    @Override public void onBackPressed() {
        if (closing) return;
        if (expanded) close();
        else expand();
    }

    private void resetTimeout() {
        root.removeCallbacks(timeout);
        root.postDelayed(timeout, IDLE_MS);
    }

    private void close() {
        if (closing) return;
        closing = true;
        root.removeCallbacks(timeout);
        int duration = reduced ? Motion.REDUCED : CLOSE_MS;
        Motion.fadeDirect(scrim, 0, duration, new Runnable() {
            @Override public void run() { finish(); }
        });
        View panel = expanded ? scroll : current;
        Motion.transform(panel, 0, 0, .92f, duration, false);
        Motion.fadeDirect(panel, 0, duration, null);
    }

    @Override protected void onStop() {
        super.onStop();
        if (!isFinishing() && !isChangingConfigurations()) finish();
    }

    @Override public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    @Override protected void onDestroy() {
        if (active == this) active = null;
        root.removeCallbacks(timeout);
        long overlayId = getIntent().getLongExtra("overlayId", 0);
        if (overlayId != 0) {
            sendBroadcast(new Intent("com.homeswitch.launcher.OVERLAY").setPackage(getPackageName())
                    .putExtra("which", "modes").putExtra("state", "close")
                    .putExtra("overlayId", overlayId), AppsPress.CONTROL);
        }
        super.onDestroy();
    }

    private TextView label(String value, int size, int color, Typeface font) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(font);
        text.setGravity(Gravity.CENTER);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return text;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
