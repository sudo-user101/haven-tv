package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;
import com.homeswitch.ui.Glyph;

final class WatchlistCircle extends FrameLayout {
    private static final int COUNT_MOTION = 300;
    private final ImageView symbol, poster;
    private final TextView number;
    private final Glyph bookmark = new Glyph(Glyph.BOOKMARK, null);
    private final GradientDrawable disc = new GradientDrawable(), selection = new GradientDrawable();
    private int count, tint = Color.WHITE;

    WatchlistCircle(Context context) {
        super(context);
        setFocusable(true);
        setClipChildren(false);
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(0x24ffffff);
        disc.setStroke(dp(1), 0x26ffffff);
        selection.setShape(GradientDrawable.OVAL);
        selection.setColor(0xfff5f5f7);
        setBackground(disc);
        setClipToOutline(true);

        symbol = new ImageView(context);
        symbol.setImageDrawable(bookmark);
        addView(symbol, new LayoutParams(dp(13), dp(13), Gravity.CENTER));

        number = new TextView(context);
        number.setIncludeFontPadding(false);
        number.setGravity(Gravity.CENTER);
        number.setTypeface(Typeface.createFromAsset(context.getAssets(), "fonts/Inter-SemiBold.ttf"));
        number.setFontFeatureSettings("tnum");
        number.setAlpha(0f);
        addView(number, new LayoutParams(-1, -1));

        poster = new ImageView(context);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setVisibility(GONE);
        addView(poster, new LayoutParams(-1, -1));
        setVisibility(GONE);
        applyTint();

        setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                setBackground(hasFocus ? selection : disc);
                applyTint();
                Motion.focus(v, hasFocus ? 1.08f : 1f, 0, Spring.FOCUS, false);
            }
        });
    }

    void embed(int diameter) {
        int glyph = Math.round(diameter * .4f);
        symbol.setLayoutParams(new LayoutParams(glyph, glyph, Gravity.CENTER));
        number.setTextSize(TypedValue.COMPLEX_UNIT_PX, diameter * .45f);
    }

    void tint(int color) {
        if (tint == color) return;
        tint = color;
        applyTint();
    }

    private void applyTint() {
        int ink = hasFocus() ? 0xff1c1c1e : tint;
        bookmark.tint(ink);
        number.setTextColor(ink);
    }

    void count(int value, boolean visible, Bitmap artwork, String title) {
        boolean showing = visible && value > 0;
        boolean wasShowing = getVisibility() == VISIBLE, wasPoster = poster.getVisibility() == VISIBLE;
        boolean changed = count != value || !wasShowing || wasPoster;
        if (count != value) {
            count = value;
            number.setText(Integer.toString(count));
        }
        if (changed || title != null) {
            String description = title == null ? "Watchlist, " + count + (count == 1 ? " title" : " titles") : title;
            if (!description.contentEquals(getContentDescription() == null ? "" : getContentDescription()))
                setContentDescription(description);
        }
        setVisibility(showing ? VISIBLE : GONE);
        if (showing && title != null) {
            if (poster.getTag() != artwork) {
                poster.setTag(artwork);
                poster.setImageBitmap(artwork);
            }
            poster.setVisibility(VISIBLE);
            if (!wasPoster) resetCount();
            return;
        }
        if (wasPoster) {
            poster.setImageDrawable(null);
            poster.setTag(null);
            poster.setVisibility(GONE);
        }
        if (!showing) {
            if (wasShowing) resetCount();
        } else if (changed) {
            resetCount();
            postDelayed(reveal, 150);
        }
    }

    private final Runnable reveal = new Runnable() {
        @Override public void run() {
            animateCount(true);
            postDelayed(restore, COUNT_MOTION + 2_000);
        }
    };
    private final Runnable restore = new Runnable() {
        @Override public void run() { animateCount(false); }
    };

    private void animateCount(boolean show) {
        boolean reduced = Motion.reduced(getContext());
        Motion.transform(symbol, 0, 0, show ? .82f : 1f, COUNT_MOTION, reduced);
        Motion.transform(number, 0, 0, show ? 1f : .82f, COUNT_MOTION, reduced);
        Motion.fadeDirect(symbol, show ? 0f : 1f, COUNT_MOTION, null);
        Motion.fadeDirect(number, show ? 1f : 0f, COUNT_MOTION, null);
    }

    private void resetCount() {
        removeCallbacks(reveal);
        removeCallbacks(restore);
        Motion.cancelFade(symbol);
        Motion.cancelFade(number);
        Motion.transform(symbol, 0, 0, 1f, COUNT_MOTION, true);
        Motion.transform(number, 0, 0, .82f, COUNT_MOTION, true);
        symbol.setAlpha(1f);
        number.setAlpha(0f);
    }

    @Override protected void onDetachedFromWindow() {
        resetCount();
        super.onDetachedFromWindow();
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
