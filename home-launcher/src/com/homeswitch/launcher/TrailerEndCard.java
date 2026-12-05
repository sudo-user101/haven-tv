package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.homeswitch.motion.Motion;

final class TrailerEndCard extends FrameLayout {
    static final int DISSOLVE_MS = 500, HOLD_MS = 4_000;
    private static final int POSTER_WIDTH_DP = 112;
    private final ImageView backdrop, poster;
    private final TextView title, facts;
    private final PlayerButtons actions;

    TrailerEndCard(Context context, PlayerButtons.Action action) {
        super(context);
        setVisibility(GONE);
        setClipChildren(false);
        setClipToPadding(false);
        backdrop = new ImageView(context);
        backdrop.setBackgroundColor(0xff15161a);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(backdrop, new LayoutParams(-1, -1));
        addView(new BackdropScrim(context), new LayoutParams(-1, -1));

        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        LayoutParams rowParams = new LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL);
        rowParams.leftMargin = dp(48);
        addView(row, rowParams);

        poster = new ImageView(context);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable outline = new GradientDrawable();
        outline.setColor(0xff28292e);
        outline.setCornerRadius(dp(12));
        poster.setBackground(outline);
        poster.setClipToOutline(true);
        poster.setElevation(dp(12));
        LinearLayout.LayoutParams posterParams = new LinearLayout.LayoutParams(dp(POSTER_WIDTH_DP), dp(POSTER_WIDTH_DP * 3 / 2));
        posterParams.rightMargin = dp(24);
        row.addView(poster, posterParams);

        LinearLayout text = new LinearLayout(context);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setClipChildren(false);
        row.addView(text, new LinearLayout.LayoutParams(-2, -2));
        Typeface semibold = Typeface.createFromAsset(context.getAssets(), "fonts/Inter-SemiBold.ttf");
        Typeface regular = Typeface.createFromAsset(context.getAssets(), "fonts/Inter-Regular.ttf");
        title = label(40, Color.WHITE, semibold, 2);
        facts = label(15, 0xb3ffffff, regular, 2);
        facts.setPadding(0, dp(6), 0, 0);
        text.addView(title);
        text.addView(facts);
        actions = new PlayerButtons(context, action, true);
        LinearLayout.LayoutParams buttons = new LinearLayout.LayoutParams(-2, -2);
        buttons.topMargin = dp(18);
        text.addView(actions, buttons);
    }

    private TextView label(int size, int color, Typeface font, int lines) {
        TextView view = new TextView(getContext());
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(font);
        view.setIncludeFontPadding(false);
        view.setMaxWidth(dp(Math.max(120, getResources().getConfiguration().screenWidthDp - 230)));
        view.setMaxLines(lines);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    int posterDecodeHeight() { return dp(POSTER_WIDTH_DP * 3 / 2); }

    void show(Bitmap art, Bitmap cover, String name, String details) {
        Motion.cancelFade(this);
        Motion.propertyAnimator(backdrop).cancel();
        backdrop.setImageBitmap(art);
        backdrop.setScaleX(1f);
        backdrop.setScaleY(1f);
        poster(cover);
        title.setText(name);
        facts.setText(details);
        actions.setVisibility(VISIBLE);
        setAlpha(0f);
        setVisibility(VISIBLE);
        Motion.fadeDirect(this, 1f, DISSOLVE_MS, null);
        if (!Motion.reduced(getContext())) {
            Motion.propertyAnimator(backdrop).scaleX(1.04f).scaleY(1.04f)
                    .setDuration(HOLD_MS + DISSOLVE_MS).setInterpolator(new LinearInterpolator()).start();
        }
    }

    void poster(Bitmap cover) {
        poster.setImageBitmap(cover);
        poster.setVisibility(cover == null ? GONE : VISIBLE);
    }

    void feedback(PlayerButtonFocus focus, boolean canSave, boolean saved, int vote) {
        actions.update(focus, false, false, false, canSave, saved, true, vote);
    }

    void dismiss(boolean animate) {
        if (getVisibility() != VISIBLE || !animate) {
            clear();
            return;
        }
        Motion.fadeDirect(this, 0f, com.homeswitch.ui.Motion.FADE, new Runnable() {
            @Override public void run() { clear(); }
        });
    }

    private void clear() {
        Motion.cancelFade(this);
        Motion.propertyAnimator(backdrop).cancel();
        setVisibility(GONE);
        backdrop.setImageDrawable(null);
        poster.setImageDrawable(null);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
