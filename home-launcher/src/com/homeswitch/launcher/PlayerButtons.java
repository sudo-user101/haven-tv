package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;
import com.homeswitch.ui.Glyph;
import com.homeswitch.ui.PillMetrics;

/** The button strip shares the pill's layout and content transition. */
final class PlayerButtons extends LinearLayout {
    interface Action { void run(int button); }

    private static final android.view.animation.Interpolator SHAKE = new android.view.animation.Interpolator() {
        @Override public float getInterpolation(float input) {
            return 1 - (1 - input) * (float) Math.cos(input * Math.PI * 3);
        }
    };

    private final ImageView[] buttons = new ImageView[PlayerButtonFocus.LIKED + 1];
    private final Drawable[] glass = new Drawable[buttons.length], white = new Drawable[buttons.length];
    private final Glyph[][] glyphs;
    private int focus = PlayerButtonFocus.NONE, press = PlayerButtonFocus.NONE;
    private boolean muted, captions, available, canSave, saved, canVote, showCaptions = true;
    private final boolean card;
    private boolean infoLoading;
    private final InfoSpinner infoSpinner = new InfoSpinner();
    // Player tray order (Previous and Next live outside the strip, either side of the progress bar).
    private static final int[] TRAY = {PlayerButtonFocus.LIKE, PlayerButtonFocus.DISLIKE, PlayerButtonFocus.MODE, PlayerButtonFocus.LIKED, PlayerButtonFocus.MORE,
            PlayerButtonFocus.MUTE, PlayerButtonFocus.CAPTIONS, PlayerButtonFocus.BOOKMARK};
    private int vote;
    private LinearLayout listeningModes;
    private android.widget.TextView[] modeChips;
    private int modeCursor = -1, modeSelected = -1;
    private String[] choiceLabels;
    private java.util.function.IntConsumer choiceClick;

    PlayerButtons(Context context, final Action action) {
        this(context, action, false);
    }

    PlayerButtons(Context context, final Action action, boolean card) {
        super(context);
        this.card = card;
        setGravity(Gravity.CENTER_HORIZONTAL);
        setClipChildren(false);
        setClipToPadding(false);
        int[] types = {Glyph.SPEAKER, Glyph.SPEAKER_SLASH, Glyph.CAPTIONS, Glyph.CAPTIONS_ON, Glyph.INFO,
                Glyph.BOOKMARK, Glyph.BOOKMARK_FILLED, Glyph.THUMB_UP, Glyph.THUMB_UP_FILLED,
                Glyph.THUMB_DOWN, Glyph.THUMB_DOWN_FILLED, Glyph.TRACK_PREVIOUS, Glyph.TRACK_NEXT, Glyph.LISTENING_MODE, Glyph.HEART, Glyph.QUEUE};
        glyphs = new Glyph[2][types.length];
        for (int i = 0; i < types.length; i++) {
            glyphs[0][i] = new Glyph(types[i], null);
            glyphs[1][i] = new Glyph(types[i], null).tint(0xff1c1c1e);
        }
        int first = card ? PlayerButtonFocus.BOOKMARK : PlayerButtonFocus.PREVIOUS;
        for (int i = 0; i < buttons.length; i++) {
            final int button = i;
            ImageView view = new ImageView(context);
            buttons[i] = view;
            glass[i] = new ButtonGlass(false);
            white[i] = new ButtonGlass(true);
            view.setPadding(dp(6), dp(6), dp(6), dp(6));
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            view.setOnClickListener(new OnClickListener() {
                @Override public void onClick(android.view.View v) { action.run(button); }
            });
            // The activity owns remote navigation. Click actions are also exposed to accessibility.
            view.setFocusable(false);
            view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            if (card) {
                LayoutParams size = new LayoutParams(dp(PillMetrics.PLAYER_BUTTON_DP), dp(PillMetrics.PLAYER_BUTTON_DP));
                if (i > first) size.leftMargin = dp(PillMetrics.PLAYER_BUTTON_GAP_DP);
                addView(view, size);
                if (i < first) view.setVisibility(GONE);
            }
        }
        if (!card) for (int button : TRAY)
            addView(buttons[button], new LayoutParams(dp(PillMetrics.PLAYER_BUTTON_DP), dp(PillMetrics.PLAYER_BUTTON_DP)));
        paint();
    }

    /** Previous or Next, sized to sit in the pill's circle position or mirror it on the right. */
    ImageView transport(int button, int size) {
        ImageView view = buttons[button];
        int pad = Math.round(size * .27f);
        view.setPadding(pad, pad, pad, pad);
        return view;
    }

    void infoLoading(boolean loading) {
        if (infoLoading == loading) return;
        infoLoading = loading;
        style(PlayerButtonFocus.MORE, focus == PlayerButtonFocus.MORE ? 1 : 0, 4, "View More");
    }

    void update(PlayerButtonFocus state, boolean muted, boolean captions, boolean available,
                boolean canSave, boolean saved, boolean canVote, int vote) {
        update(state, muted, captions, available, true, canSave, saved, canVote, vote);
    }

    void update(PlayerButtonFocus state, boolean muted, boolean captions, boolean available, boolean showCaptions,
                boolean canSave, boolean saved, boolean canVote, int vote) {
        int focused = state.focused(), pressed = state.pressed();
        if (press != pressed) {
            if (press != PlayerButtonFocus.NONE) Motion.press(buttons[press], false);
            if (pressed != PlayerButtonFocus.NONE && (pressed != PlayerButtonFocus.CAPTIONS || available
                    || !Motion.reduced(getContext()))) Motion.press(buttons[pressed], true);
            press = pressed;
        }
        if (focus == focused && this.muted == muted && this.captions == captions && this.available == available
                && this.showCaptions == showCaptions
                && this.canSave == canSave && this.saved == saved && this.canVote == canVote && this.vote == vote) return;
        if (focus != focused) {
            if (focus != PlayerButtonFocus.NONE) Motion.focus(buttons[focus], 1, 0, Spring.FOCUS, false);
            if (focused != PlayerButtonFocus.NONE) Motion.focus(buttons[focused], 1.12f, 0, Spring.FOCUS, false);
            focus = focused;
        }
        this.muted = muted;
        this.captions = captions;
        this.available = available;
        if (!card && this.showCaptions != showCaptions) {
            ImageView muteOrQueue = buttons[PlayerButtonFocus.MUTE];
            removeView(muteOrQueue);
            int anchor = showCaptions ? PlayerButtonFocus.MORE : PlayerButtonFocus.LIKED;
            addView(muteOrQueue, indexOfChild(buttons[anchor]) + (showCaptions ? 1 : 0));
        }
        this.showCaptions = showCaptions;
        this.canSave = canSave;
        this.saved = saved;
        this.canVote = canVote;
        this.vote = vote;
        paint();
    }

    void choices(String[] labels, int cursor, int selected, java.util.function.IntConsumer click) {
        if (card || cursor == modeCursor && (cursor < 0 || selected == modeSelected
                && java.util.Arrays.equals(choiceLabels, labels))) return;
        choiceClick = click;
        if (listeningModes == null) {
            listeningModes = new LinearLayout(getContext());
            listeningModes.setGravity(Gravity.CENTER);
            listeningModes.setPadding(dp(3), dp(3), dp(3), dp(3));
            listeningModes.setBackground(modeGlass(0x16e9efff, 0x07d5deef, 0x14eaf1ff));
            addView(listeningModes, new LayoutParams(-1, -2));
            modeChips = new android.widget.TextView[4];
            for (int i = 0; i < modeChips.length; i++) {
                final int option = i;
                android.widget.TextView chip = new android.widget.TextView(getContext());
                chip.setTextSize(12);
                chip.setLetterSpacing(.015f);
                chip.setPadding(dp(3), 0, dp(3), 0);
                chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
                chip.setSingleLine();
                chip.setGravity(Gravity.CENTER);
                chip.setOnClickListener(new OnClickListener() {
                    @Override public void onClick(android.view.View v) { choiceClick.accept(option); }
                });
                chip.setFocusable(false);
                LayoutParams lp = new LayoutParams(0, dp(PillMetrics.PLAYER_BUTTON_DP), 1);
                listeningModes.addView(chip, lp);
                modeChips[i] = chip;
            }
        }
        choiceLabels = labels;
        boolean opening = modeCursor < 0 && cursor >= 0;
        modeCursor = cursor;
        modeSelected = selected;
        listeningModes.setVisibility(cursor < 0 ? GONE : VISIBLE);
        if (opening && !Motion.reduced(getContext())) {
            listeningModes.animate().cancel();
            listeningModes.setAlpha(0f);
            listeningModes.setScaleX(.92f);
            listeningModes.setTranslationY(dp(5));
            listeningModes.animate().alpha(1f).scaleX(1f).translationY(0f)
                    .setDuration(260).setInterpolator(com.homeswitch.ui.Motion.EASE).start();
        }
        for (int i = 0; i < modeChips.length; i++) {
            boolean focused = i == cursor;
            boolean active = i == selected;
            android.widget.TextView chip = modeChips[i];
            boolean hasLabel = labels != null && i < labels.length;
            chip.setVisibility(hasLabel ? VISIBLE : GONE);
            if (!hasLabel) continue;
            chip.setText(labels[i]);
            chip.setBackground(focused ? modeGlass(0xffe8ebf2, 0xffcbd2e1, 0x65ffffff)
                    : active ? modeGlass(0x36e1e8fb, 0x22bdc9e0, 0x46edf2ff) : null);
            chip.setTextColor(focused ? 0xff242737 : active ? 0xfffbfcff : 0xffdde1eb);
            chip.setSelected(active);
            chip.setTypeface(Typeface.create(focused || active ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        }
        paint();
    }

    private GradientDrawable modeGlass(int top, int bottom, int outline) {
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        glass.setCornerRadius(dp(24));
        glass.setStroke(dp(1), outline);
        return glass;
    }

    void shakeCaptions() {
        if (Motion.reduced(getContext())) return;
        ImageView button = buttons[PlayerButtonFocus.CAPTIONS];
        // Horizontal motion is independent of the focus and press springs.
        button.setTranslationX(-dp(3));
        Motion.propertyAnimator(button).translationX(0).setDuration(220)
                .setInterpolator(SHAKE).start();
    }

    private void paint() {
        style(PlayerButtonFocus.PREVIOUS, focus == PlayerButtonFocus.PREVIOUS ? 1 : 0, 11, "Previous");
        style(PlayerButtonFocus.NEXT, focus == PlayerButtonFocus.NEXT ? 1 : 0, 12, "Next");
        int tint = focus == PlayerButtonFocus.MUTE ? 1 : 0;
        style(PlayerButtonFocus.MUTE, tint, showCaptions ? muted ? 1 : 0 : 15,
                showCaptions ? muted ? "Unmute" : "Mute" : "Queue");
        style(PlayerButtonFocus.CAPTIONS, focus == PlayerButtonFocus.CAPTIONS ? 1 : 0,
                captions && available ? 3 : 2, !available ? "Captions unavailable" : captions ? "Captions on" : "Captions off");
        style(PlayerButtonFocus.MORE, focus == PlayerButtonFocus.MORE ? 1 : 0, 4, "View More");
        style(PlayerButtonFocus.BOOKMARK, focus == PlayerButtonFocus.BOOKMARK ? 1 : 0,
                saved ? 6 : 5, saved ? "Remove from Watchlist" : "Add to Watchlist");
        style(PlayerButtonFocus.LIKE, focus == PlayerButtonFocus.LIKE ? 1 : 0,
                vote > 0 ? 8 : 7, vote > 0 ? "Clear Like" : "Like");
        style(PlayerButtonFocus.DISLIKE, focus == PlayerButtonFocus.DISLIKE ? 1 : 0,
                vote < 0 ? 10 : 9, vote < 0 ? "Clear Dislike" : "Dislike");
        style(PlayerButtonFocus.MODE, focus == PlayerButtonFocus.MODE ? 1 : 0, 13, "Station and mood");
        buttons[PlayerButtonFocus.MODE].setVisibility(!card && !showCaptions ? VISIBLE : GONE);
        style(PlayerButtonFocus.LIKED, focus == PlayerButtonFocus.LIKED ? 1 : 0, 14, "Liked songs");
        buttons[PlayerButtonFocus.LIKED].setVisibility(!card && !showCaptions ? VISIBLE : GONE);
        buttons[PlayerButtonFocus.BOOKMARK].setVisibility(canSave ? VISIBLE : GONE);
        buttons[PlayerButtonFocus.LIKE].setVisibility(canVote ? VISIBLE : GONE);
        buttons[PlayerButtonFocus.DISLIKE].setVisibility(canVote ? VISIBLE : GONE);
        buttons[PlayerButtonFocus.CAPTIONS].setAlpha(available ? 1f : .4f);
        if (!card) {
            buttons[PlayerButtonFocus.MORE].setVisibility(VISIBLE);
            buttons[PlayerButtonFocus.MUTE].setVisibility(VISIBLE);
            buttons[PlayerButtonFocus.CAPTIONS].setVisibility(showCaptions ? VISIBLE : GONE);
            if (modeCursor >= 0) {
                for (int button : TRAY) buttons[button].setVisibility(GONE);
                return;
            }
            boolean leading = true;
            for (int i = 0; i < getChildCount(); i++) {
                android.view.View child = getChildAt(i);
                if (child == listeningModes || child.getVisibility() == GONE) continue;
                LayoutParams lp = (LayoutParams) child.getLayoutParams();
                int margin = leading ? 0 : dp(PillMetrics.PLAYER_BUTTON_GAP_DP);
                if (lp.leftMargin != margin) { lp.leftMargin = margin; child.setLayoutParams(lp); }
                leading = false;
            }
        }
    }

    private void style(int index, int tint, int symbol, String label) {
        ImageView button = buttons[index];
        button.setBackground(tint == 1 ? white[index] : glass[index]);
        if (index == PlayerButtonFocus.MORE && infoLoading) {
            infoSpinner.setStyle(tint == 1 ? 0xff1c1c1e : Color.WHITE, Motion.reduced(getContext()));
            button.setImageDrawable(infoSpinner);
            button.setContentDescription("Loading information. Open Info");
        } else {
            button.setImageDrawable(glyphs[tint][symbol]);
            button.setContentDescription(label);
        }
        button.setSelected(tint == 1);
    }

    private final class InfoSpinner extends Drawable implements Runnable {
        private static final long STEP_MS = 80;
        private static final int SEGMENTS = 12;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int tint = Color.WHITE;
        private boolean reduced;

        void setStyle(int tint, boolean reduced) {
            this.tint = tint;
            this.reduced = reduced;
            if (reduced) unscheduleSelf(this);
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            float x = getBounds().exactCenterX(), y = getBounds().exactCenterY();
            float radius = Math.min(getBounds().width(), getBounds().height()) * .45f;
            long now = android.os.SystemClock.uptimeMillis();
            int step = reduced ? 0 : (int) ((now / STEP_MS) % SEGMENTS);
            paint.setColor(tint);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(radius * .17f);
            canvas.save();
            canvas.rotate(30f * step, x, y);
            for (int i = 0; i < SEGMENTS; i++) {
                paint.setAlpha(255 - 18 * i);
                canvas.drawLine(x, y - radius * .55f, x, y - radius, paint);
                canvas.rotate(-30f, x, y);
            }
            canvas.restore();
            if (!reduced && isVisible() && buttons[PlayerButtonFocus.MORE].isShown())
                scheduleSelf(this, now - now % STEP_MS + STEP_MS);
        }

        @Override public void run() {
            if (isVisible() && buttons[PlayerButtonFocus.MORE].isShown()) invalidateSelf();
        }

        @Override public int getIntrinsicWidth() { return dp(24); }
        @Override public int getIntrinsicHeight() { return dp(24); }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private final class ButtonGlass extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean focused;
        private Shader rim;

        ButtonGlass(boolean focused) { this.focused = focused; }

        @Override protected void onBoundsChange(android.graphics.Rect bounds) {
            // A hairline of light along the top edge only, like frosted glass catching a lamp.
            rim = new LinearGradient(0, bounds.top, 0, bounds.bottom, 0x38ffffff, 0x00ffffff,
                    Shader.TileMode.CLAMP);
        }

        @Override public void draw(Canvas canvas) {
            float x = getBounds().exactCenterX(), y = getBounds().exactCenterY();
            float radius = getBounds().width() / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(focused ? 0xfff5f5f7 : 0x1fffffff);
            if (focused) paint.setShadowLayer(dp(10), 0, dp(2), 0x40000000);
            canvas.drawCircle(x, y, radius, paint);
            if (focused) paint.clearShadowLayer();
            else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                paint.setColor(Color.WHITE);
                paint.setShader(rim);
                canvas.drawCircle(x, y, radius - dp(1) / 2f, paint);
                paint.setShader(null);
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
