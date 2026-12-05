package com.homeswitch.launcher;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;
import com.homeswitch.ui.MorphText;

/** Full-screen controls and the end-of-video recommendation card. */
final class YouTubeOverlay extends FrameLayout {
    private static final long COUNTDOWN_MS = 10_000;
    private final LinearLayout controls, card;
    private final TextView title, channel, nextTitle, nextChannel;
    private final MorphText elapsed, remaining, feedback;
    private final ProgressBar progress;
    private final View dim;
    private final ImageView thumbnail;
    private final Button play, home;
    private final Ring ring;
    private ShelfItem next;
    private Runnable playNext;
    private long countdownLeft, countdownStarted, elapsedSecond = -1, remainingSecond = -1;
    private boolean counting;
    private final Runnable hideControls = new Runnable() {
        @Override public void run() { controls.setVisibility(GONE); }
    };

    YouTubeOverlay(Context context, final Runnable returnHome) {
        super(context);
        setFocusable(true);
        setVisibility(GONE);

        controls = column();
        controls.setPadding(dp(40), dp(48), dp(40), dp(24));
        controls.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.TRANSPARENT, 0xe8000000}));
        addView(controls, new LayoutParams(-1, -2, Gravity.BOTTOM));
        title = label(24, true);
        channel = label(15, false);
        controls.addView(title);
        controls.addView(channel);
        progress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
        LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-1, dp(5));
        bar.topMargin = dp(10);
        controls.addView(progress, bar);
        FrameLayout times = new FrameLayout(context);
        elapsed = digits(14);
        remaining = digits(14);
        times.addView(elapsed, new LayoutParams(-2, -2, Gravity.LEFT));
        times.addView(remaining, new LayoutParams(-2, -2, Gravity.RIGHT));
        controls.addView(times);
        controls.setVisibility(GONE);

        feedback = digits(52);
        feedback.setGravity(Gravity.CENTER);
        feedback.setAlpha(0);
        addView(feedback, new LayoutParams(dp(96), dp(96), Gravity.CENTER));

        dim = new View(context);
        dim.setBackgroundColor(0x4d000000);
        dim.setVisibility(GONE);
        addView(dim, new LayoutParams(-1, -1));

        card = column();
        card.setPadding(dp(16), dp(16), dp(16), dp(12));
        card.setBackground(rounded(0xf51c1c22, 20));
        LayoutParams anchor = new LayoutParams(dp(320), -2, Gravity.BOTTOM | Gravity.RIGHT);
        anchor.setMargins(dp(24), dp(24), dp(32), dp(28));
        addView(card, anchor);
        TextView heading = label(15, true);
        heading.setText("Up Next");
        card.addView(heading);
        FrameLayout picture = new FrameLayout(context);
        LinearLayout.LayoutParams pictureSize = new LinearLayout.LayoutParams(-1, dp(162));
        pictureSize.topMargin = dp(8);
        card.addView(picture, pictureSize);
        thumbnail = new ImageView(context);
        thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbnail.setBackground(rounded(0xff101014, 16));
        thumbnail.setClipToOutline(true);
        picture.addView(thumbnail, new LayoutParams(-1, -1));
        ring = new Ring(context);
        picture.addView(ring, new LayoutParams(-1, -1));
        ring.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View view) { advance(); }
        });
        ring.setFocusable(false);
        ring.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        nextTitle = label(19, true);
        nextTitle.setMaxLines(2);
        nextTitle.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(nextTitle);
        nextChannel = label(14, false);
        card.addView(nextChannel);
        LinearLayout actions = new LinearLayout(context);
        card.addView(actions);
        play = button("Play Now");
        home = button("Back to Home");
        actions.addView(play, new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(home, new LinearLayout.LayoutParams(0, -2, 1));
        play.setNextFocusRightId(home.getId());
        home.setNextFocusLeftId(play.getId());
        play.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View view) { advance(); }
        });
        home.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View view) { returnHome.run(); }
        });
        play.setOnFocusChangeListener(new OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean focused) {
                if (!focused) pauseCountdown();
                else if (hasNext() && !counting) resumeCountdown();
            }
        });
        card.setVisibility(GONE);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private TextView label(int size, boolean bold) {
        TextView text = new TextView(getContext());
        text.setTextColor(bold ? Color.WHITE : 0xffccccd3);
        text.setTextSize(size);
        text.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        return text;
    }

    private MorphText digits(int size) {
        MorphText text = new MorphText(getContext());
        text.setTextColor(Color.WHITE);
        text.setTextSize(size);
        return text;
    }

    private Button button(String label) {
        Button button = new Button(getContext());
        button.setId(View.generateViewId());
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setFocusable(true);
        return button;
    }

    void start(ShelfItem item) {
        setVisibility(VISIBLE);
        requestFocus();
        resetCard();
        hideControls.run();
        Motion.cancelFade(feedback);
        feedback.setAlpha(0);
        title.setText(item.title);
        channel.setText(item.pillChannelName());
        elapsedSecond = remainingSecond = -1;
        update(0, 0);
        bringToFront();
    }

    void clear() {
        removeCallbacks(hideControls);
        resetCard();
        controls.setVisibility(GONE);
        Motion.cancelFade(feedback);
        feedback.setAlpha(0);
        setVisibility(GONE);
    }

    void showControls() {
        if (hasNext()) return;
        controls.setVisibility(VISIBLE);
        removeCallbacks(hideControls);
        postDelayed(hideControls, 3000);
    }

    void showPause(boolean paused) {
        Motion.cancelFade(feedback);
        feedback.setText(paused ? "❚❚" : "▶");
        feedback.setAlpha(1);
        Motion.propertyAnimator(feedback).alpha(0).setStartDelay(300).setDuration(350).start();
    }

    void update(long position, long duration) {
        progress.setProgress(duration == 0 ? 0 : (int) (1000.0 * position / duration));
        long played = position / 1000;
        long left = Math.max(0, duration - position + 999) / 1000;
        if (played != elapsedSecond) { elapsedSecond = played; elapsed.setText(clock(played)); }
        if (left != remainingSecond) { remainingSecond = left; remaining.setText("−" + clock(left)); }
    }

    private static String clock(long seconds) {
        long minutes = seconds / 60, rest = seconds % 60;
        return minutes + (rest < 10 ? ":0" : ":") + rest;
    }

    boolean hasNext() { return next != null; }

    void showNext(final ShelfItem item, Runnable action) {
        if (hasNext()) return;
        next = item;
        playNext = action;
        controls.setVisibility(GONE);
        dim.setVisibility(VISIBLE);
        thumbnail.setImageDrawable(null);
        Images.get(getContext()).load("https://i.ytimg.com/vi/" + item.youtubeId + "/mqdefault.jpg",
                new Images.Callback() {
                    @Override public void onLoaded(Bitmap bitmap) {
                        if (next == item) thumbnail.setImageBitmap(bitmap);
                    }
                });
        nextTitle.setText(item.title);
        nextChannel.setText(item.pillChannelName());
        countdownLeft = COUNTDOWN_MS;
        card.setVisibility(VISIBLE);
        Motion.place(card, dp(32), dp(220), 1);
        Motion.transform(card, 0, 0, 1, Spring.SHEET, Motion.reduced(getContext()));
        play.requestFocus();
        resumeCountdown();
    }

    void focusAction(boolean playNow) { (playNow ? play : home).requestFocus(); }

    void resumeIfFocused() {
        if (hasNext() && play.hasFocus() && card.getVisibility() == VISIBLE) resumeCountdown();
    }

    boolean actionFocused() { return play.hasFocus() || home.hasFocus(); }

    boolean transitioning() { return hasNext() && playNext == null; }

    void resetCard() {
        next = null;
        playNext = null;
        counting = false;
        card.setVisibility(GONE);
        dim.setVisibility(GONE);
    }

    void pauseCountdown() {
        if (!counting) return;
        countdownLeft = left();
        counting = false;
        ring.invalidate();
    }

    private void resumeCountdown() {
        if (counting || playNext == null) return;
        countdownStarted = SystemClock.uptimeMillis();
        counting = true;
        ring.invalidate();
    }

    private long left() {
        return counting ? Math.max(0, countdownLeft - (SystemClock.uptimeMillis() - countdownStarted))
                : countdownLeft;
    }

    private void advance() {
        Runnable action = playNext;
        playNext = null;
        counting = false;
        if (action != null) action.run();
    }

    private final class Ring extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final Runnable done = new Runnable() {
            @Override public void run() { if (counting && left() == 0) advance(); }
        };

        Ring(Context context) { super(context); }

        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f, radius = dp(25);
            paint.setColor(0xd0111118);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x, y, radius, paint);
            paint.setColor(Color.WHITE);
            paint.setTextSize(dp(19));
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("▶", x + dp(1), y + dp(7), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(3));
            bounds.set(x - radius, y - radius, x + radius, y + radius);
            long left = left();
            canvas.drawArc(bounds, -90, 360f * left / COUNTDOWN_MS, false, paint);
            if (counting) {
                if (left == 0) post(done);
                else postInvalidateOnAnimation();
            }
        }
    }
}
