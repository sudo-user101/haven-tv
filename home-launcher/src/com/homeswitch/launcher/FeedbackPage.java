package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;
import com.homeswitch.ui.Glyph;

import java.util.ArrayList;
import java.util.List;

/** The mode's feedback shelves. Only the cards near each viewport have views and artwork requests. */
final class FeedbackPage extends FrameLayout {
    private final SettingsActivity activity;
    private final String profile, mode;
    private final int value;
    private final Runnable changed;
    private final Typeface regular, semibold;
    private final LinearLayout shelves;
    private final List<Shelf> rows = new ArrayList<>();
    private final TextView status;
    private TextView sort;
    private boolean mostLoved;
    private FrameLayout sheet;
    private Artwork hero;
    private TextView detailText, actionStatus;
    private Card detailCard;
    private boolean busy;
    private final boolean[] loadingDetails = new boolean[FeedbackCards.Kind.values().length];
    private int selectedRow;

    FeedbackPage(SettingsActivity activity, String profile, String mode, String modeName, int value, Runnable changed) {
        super(activity);
        this.activity = activity;
        this.profile = profile;
        this.mode = mode;
        this.value = value;
        this.changed = changed;
        regular = Typeface.createFromAsset(activity.getAssets(), "fonts/Inter-Regular.ttf");
        semibold = Typeface.createFromAsset(activity.getAssets(), "fonts/Inter-SemiBold.ttf");
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff202128, 0xff101015, 0xff08080b}));
        setElevation(dp(20));
        setFocusable(true);
        setClickable(true);
        shelves = new LinearLayout(activity);
        shelves.setOrientation(LinearLayout.VERTICAL);
        shelves.setPadding(dp(28), dp(14), dp(28), dp(10));
        addView(shelves, new LayoutParams(-1, -1));
        TextView heading = label((value > 0 ? "Liked" : "Disliked") + "  ·  " + modeName, 25, true);
        heading.setGravity(Gravity.CENTER);
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(heading, new LinearLayout.LayoutParams(0, dp(42), 1));
        if (value > 0) {
            sort = label("Recently liked ▾", 15, true);
            sort.setPadding(dp(12), 0, dp(12), 0);
            sort.setGravity(Gravity.CENTER_VERTICAL);
            sort.setFocusable(true);
            sort.setOnFocusChangeListener(new OnFocusChangeListener() {
                @Override public void onFocusChange(View view, boolean focused) {
                    sort.setBackground(focused ? glass(12) : null);
                }
            });
            sort.setOnClickListener(new OnClickListener() { @Override public void onClick(View view) {
                mostLoved = !mostLoved;
                sort.setText(mostLoved ? "Most loved now ▾" : "Recently liked ▾");
                load();
            } });
            header.addView(sort, new LinearLayout.LayoutParams(-2, dp(38)));
        }
        shelves.addView(header, new LinearLayout.LayoutParams(-1, dp(42)));
        status = label("Loading…", 16, false);
        status.setGravity(Gravity.CENTER);
        shelves.addView(status, new LinearLayout.LayoutParams(-1, 0, 1));
        requestFocus();
        load();

        final GestureDetector gestures = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }

            @Override public boolean onFling(MotionEvent start, MotionEvent end, float vx, float vy) {
                if (start == null || sheet != null) return false;
                float dx = end.getX() - start.getX(), dy = end.getY() - start.getY();
                if (Math.max(Math.abs(dx), Math.abs(dy)) < dp(32)) return false;
                if (Math.abs(dx) > Math.abs(dy)) move(dx < 0 ? 1 : -1, 0);
                else move(0, dy < 0 ? 1 : -1);
                return true;
            }
        });
        gestureDetector = gestures;
    }

    private final GestureDetector gestureDetector;

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        boolean detected = sheet == null && gestureDetector.onTouchEvent(event);
        if (detected && event.getActionMasked() == MotionEvent.ACTION_UP) {
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    private void load() {
        ForYouStore.submit(activity, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
            final List<HistoryDb.FeedbackCard> result = HistoryDb.get(activity).feedbackCards(profile, mode);
            if (result != null && MusicRules.privatePlayback(mode)) {
                long now = System.currentTimeMillis();
                for (HistoryDb.FeedbackCard card : result) if (card.love != null)
                    feed.full.privateLove(HistoryDb.recordingKey(card.item), card.love, now);
            }
            activity.runOnUiThread(new Runnable() { @Override public void run() {
                if (!isAttachedToWindow()) return;
                if (result == null) {
                    if (status.getParent() != null) status.setText("Couldn’t load feedback");
                    else message("Couldn’t load feedback");
                    return;
                }
                render(result);
            } });
        } });
    }

    private void render(List<HistoryDb.FeedbackCard> result) {
        shelves.removeViews(1, shelves.getChildCount() - 1);
        rows.clear();
        List<FeedbackCards.Vote> votes = new ArrayList<>();
        java.util.Map<FeedbackCards.Vote, HistoryDb.FeedbackCard> cards = new java.util.HashMap<>();
        for (HistoryDb.FeedbackCard card : result) {
            votes.add(card.vote);
            cards.put(card.vote, card);
        }
        for (FeedbackCards.Kind kind : FeedbackCards.Kind.values()) {
            if (value > 0 && kind == FeedbackCards.Kind.VIDEOS) continue;
            Shelf row = new Shelf(kind);
            for (FeedbackCards.Vote vote : FeedbackCards.row(votes, value, kind)) row.cards.add(new Card(cards.get(vote)));
            if (mostLoved && kind == FeedbackCards.Kind.SONGS) {
                final DayPart part = MusicListening.part(System.currentTimeMillis());
                java.util.Collections.sort(row.cards, new java.util.Comparator<Card>() {
                    @Override public int compare(Card a, Card b) {
                        double first = a.source.love == null ? 1 : a.source.love.score(part);
                        double second = b.source.love == null ? 1 : b.source.love.score(part);
                        return Double.compare(second, first);
                    }
                });
            }
            rows.add(row);
            shelves.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        selectedRow = Math.min(selectedRow, rows.size() - 1);
        if (rows.get(selectedRow).cards.isEmpty()) {
            for (int i = 0; i < rows.size(); i++) if (!rows.get(i).cards.isEmpty()) {
                selectedRow = i;
                break;
            }
        }
        post(new Runnable() { @Override public void run() { if (isAttachedToWindow()) move(0, 0); } });
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (sheet != null) {
                    if (busy) return true;
                    super.dispatchKeyEvent(event);
                    return true;
                }
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    int key = event.getKeyCode();
                    if (sort != null && sort.hasFocus()) {
                        if (key == KeyEvent.KEYCODE_DPAD_DOWN) move(0, 0);
                        return true;
                    }
                    if (sort != null && key == KeyEvent.KEYCODE_DPAD_UP && selectedRow == 0) {
                        sort.requestFocus();
                        return true;
                    }
                    move(key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0,
                            key == KeyEvent.KEYCODE_DPAD_UP ? -1 : key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0);
                }
                return true;
            default: return super.dispatchKeyEvent(event);
        }
    }

    private void move(int dx, int dy) {
        if (rows.isEmpty()) return;
        selectedRow = Math.max(0, Math.min(rows.size() - 1, selectedRow + dy));
        rows.get(selectedRow).select(dx);
    }

    private final class Shelf extends LinearLayout {
        final FeedbackCards.Kind kind;
        final List<Card> cards = new ArrayList<>();
        final SparseArray<CardView> visible = new SparseArray<>();
        final FrameLayout lane, track;
        final TextView empty;
        final Motion.Driver scroll;
        int index, artWidth, artHeight, cardWidth, step;
        boolean removing;
        float offset;

        Shelf(FeedbackCards.Kind kind) {
            super(activity);
            this.kind = kind;
            setOrientation(VERTICAL);
            TextView title = label(kind.label, 17, true);
            title.setPadding(dp(12), 0, 0, 0);
            addView(title, new LinearLayout.LayoutParams(-1, dp(24)));
            lane = new FrameLayout(activity);
            lane.setClipChildren(true);
            addView(lane, new LinearLayout.LayoutParams(-1, 0, 1));
            track = new FrameLayout(activity);
            track.setClipChildren(false);
            track.setClipToPadding(false);
            lane.addView(track, new LayoutParams(-1, -1));
            empty = label(value > 0
                    ? kind == FeedbackCards.Kind.SONGS ? "Like songs with 👍 while they play" : "Like films and shows with 👍 while they play"
                    : kind == FeedbackCards.Kind.SONGS ? "Songs you dislike will appear here"
                    : kind == FeedbackCards.Kind.FILMS ? "Films and shows you dislike will appear here"
                    : "Creator videos you dislike will appear here", 15, false);
            empty.setFocusable(true);
            empty.setGravity(Gravity.CENTER_VERTICAL);
            empty.setPadding(dp(16), 0, dp(16), 0);
            empty.setOnFocusChangeListener(new OnFocusChangeListener() {
                @Override public void onFocusChange(View view, boolean focused) {
                    empty.setBackground(focused ? glass(16) : null);
                }
            });
            lane.addView(empty, new LayoutParams(-1, -1));
            scroll = new Motion.Driver(0, Spring.PILL_DAMPING) {
                @Override protected void apply(float position) {
                    offset = Math.max(0, position);
                    track.setTranslationX(-offset);
                    if (!removing) bindVisible();
                }
            };
            lane.addOnLayoutChangeListener(new OnLayoutChangeListener() {
                @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                                      int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    if (right - left == oldRight - oldLeft && bottom - top == oldBottom - oldTop) return;
                    artHeight = Math.max(dp(24), lane.getHeight() - dp(value > 0 && kind == FeedbackCards.Kind.SONGS ? 82 : 53));
                    artWidth = kind == FeedbackCards.Kind.FILMS ? artHeight * 2 / 3
                            : kind == FeedbackCards.Kind.VIDEOS ? artHeight * 16 / 9 : artHeight;
                    cardWidth = Math.max(artWidth, dp(150));
                    step = cardWidth + dp(20);
                    reset();
                    if (rows.indexOf(Shelf.this) == selectedRow && sheet == null) select(0);
                }
            });
        }

        void reset() {
            visible.clear();
            track.removeAllViews();
            LayoutParams layout = (LayoutParams) track.getLayoutParams();
            layout.width = Math.max(lane.getWidth(), extent());
            track.setLayoutParams(layout);
            empty.setVisibility(cards.isEmpty() ? VISIBLE : GONE);
            scroll.snap(target());
        }

        void select(int delta) {
            if (removing) return;
            if (cards.isEmpty()) { empty.requestFocus(); return; }
            if (step == 0) return;
            index = Math.max(0, Math.min(cards.size() - 1, index + delta));
            show(index).requestFocus();
            if (Motion.reduced(activity)) scroll.snap(target());
            else scroll.to(target(), Spring.FOCUS);
        }

        private int extent() { return dp(12) + cards.size() * step; }

        private int target() {
            int max = Math.max(0, extent() - lane.getWidth());
            return Math.min(max, Math.max(0, (index - 1) * step));
        }

        private void bindVisible() {
            if (step == 0 || cards.isEmpty()) return;
            int first = Math.max(0, (int) offset / step - 1);
            int last = Math.min(cards.size() - 1, (int) (offset + lane.getWidth()) / step + 1);
            for (int i = visible.size() - 1; i >= 0; i--) {
                int position = visible.keyAt(i);
                if (position == index || position >= first && position <= last) continue;
                track.removeView(visible.valueAt(i));
                visible.removeAt(i);
            }
            for (int i = first; i <= last; i++) show(i);
            scheduleDetails();
        }

        private CardView show(final int position) {
            CardView view = visible.get(position);
            if (view != null) return view;
            final Card card = cards.get(position);
            view = new CardView(card, artWidth, artHeight, cardWidth);
            visible.put(position, view);
            LayoutParams params = new LayoutParams(cardWidth, -1);
            params.leftMargin = dp(12) + position * step;
            track.addView(view, params);
            view.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View pressed) {
                    selectedRow = rows.indexOf(Shelf.this);
                    index = position;
                    pressed.requestFocus();
                    openDetail(Shelf.this, card);
                }
            });
            return view;
        }

        void remove(final Card card) {
            removing = true;
            scroll.stop();
            final CardView view = visible.get(cards.indexOf(card));
            Runnable finish = new Runnable() { @Override public void run() {
                cards.remove(card);
                index = Math.max(0, Math.min(index, cards.size() - 1));
                removing = false;
                reset();
                if (isAttachedToWindow() && sheet == null && rows.indexOf(Shelf.this) == selectedRow) select(0);
            } };
            if (view == null) { finish.run(); return; }
            Motion.transform(view, 0, dp(12), .90f, 240, Motion.reduced(activity));
            Motion.fade(view, 0, Motion.reduced(activity) ? Motion.REDUCED : 240, finish);
        }

        @Override protected void onDetachedFromWindow() {
            scroll.stop();
            super.onDetachedFromWindow();
        }
    }

    private final class Card {
        final HistoryDb.FeedbackCard source;
        final String title;
        String art;
        SongDetails song;
        Credits.Details film;
        boolean requested;

        Card(HistoryDb.FeedbackCard source) {
            this.source = source;
            title = FeedbackDetails.title(source);
            art = FeedbackDetails.artwork(source);
        }

        void request() {
            final FeedbackCards.Kind kind = source.vote.kind;
            if (requested || kind == FeedbackCards.Kind.VIDEOS || loadingDetails[kind.ordinal()]) return;
            requested = true;
            loadingDetails[kind.ordinal()] = true;
            (kind == FeedbackCards.Kind.SONGS ? Workers.NETWORK : Workers.TRAILERS)
                    .execute(new Runnable() { @Override public void run() {
                try {
                    if (!pageOpen) return;
                    if (kind == FeedbackCards.Kind.SONGS) loadSong();
                    else loadFilm();
                } catch (RuntimeException e) {
                    android.util.Log.w("HomeLauncher", "Could not load feedback details", e);
                } finally {
                    activity.runOnUiThread(new Runnable() { @Override public void run() {
                        loadingDetails[kind.ordinal()] = false;
                        scheduleDetails();
                    } });
                }
            } });
        }

        private void loadSong() {
            Context app = activity.getApplicationContext();
            final String cover = FeedbackDetails.songArtwork(app, source.item);
            activity.runOnUiThread(new Runnable() { @Override public void run() {
                art = cover;
                update(Card.this);
            } });
            SongDetailsCache.Recording recording = new SongDetailsCache.Recording(source.item);
            if (!pageOpen || recording.key == null) return;
            final SongDetails details = SongDetailsCache.lookup(app, recording).details;
            activity.runOnUiThread(new Runnable() { @Override public void run() {
                song = details;
                update(Card.this);
            } });
        }

        private void loadFilm() {
            final Credits.Details details = Credits.lookupTrailer(activity.getApplicationContext(), source.item, null);
            activity.runOnUiThread(new Runnable() { @Override public void run() {
                film = details;
                if (details.poster != null) art = details.poster;
                update(Card.this);
            } });
        }
    }

    private final Runnable prepareVisible = new Runnable() { @Override public void run() {
        if (!pageOpen) return;
        if (detailCard != null) detailCard.request();
        for (Shelf row : rows) {
            CardView focused = row.visible.get(row.index);
            if (focused != null) focused.card.request();
            for (int i = 0; i < row.visible.size(); i++) row.visible.valueAt(i).card.request();
        }
    } };

    private void scheduleDetails() {
        removeCallbacks(prepareVisible);
        post(prepareVisible);
    }

    private volatile boolean pageOpen;

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        pageOpen = true;
    }

    @Override protected void onDetachedFromWindow() {
        pageOpen = false;
        removeCallbacks(prepareVisible);
        super.onDetachedFromWindow();
    }

    private void update(Card card) {
        if (!isAttachedToWindow()) return;
        for (Shelf row : rows) for (int i = 0; i < row.visible.size(); i++) {
            CardView view = row.visible.valueAt(i);
            if (view.card == card) view.refresh();
        }
        if (detailCard == card) refreshDetail(card);
    }

    private final class CardView extends LinearLayout {
        final Card card;
        final Artwork art;
        final TextView subtitle;
        final int captionWidth;

        CardView(Card card, int width, int height, int cardWidth) {
            super(activity);
            this.card = card;
            captionWidth = cardWidth;
            setGravity(Gravity.CENTER_HORIZONTAL);
            setOrientation(VERTICAL);
            setClipChildren(false);
            setClipToPadding(false);
            setPadding(0, dp(12), 0, 0);
            setFocusable(true);
            art = new Artwork(card, width, height);
            addView(art, new LinearLayout.LayoutParams(width, height));
            TextView title = label(card.title, 13, true);
            caption(title);
            title.setPadding(0, dp(4), 0, 0);
            addView(title, new LinearLayout.LayoutParams(cardWidth, -2));
            subtitle = label("", 11, false);
            caption(subtitle);
            addView(subtitle, new LinearLayout.LayoutParams(cardWidth, -2));
            setOnFocusChangeListener(new OnFocusChangeListener() {
                @Override public void onFocusChange(View view, boolean focused) {
                    GradientDrawable ring = focused ? rounded(Color.TRANSPARENT, 12) : null;
                    if (ring != null) ring.setStroke(dp(1), 0xccffffff);
                    art.setForeground(ring);
                    setElevation(focused ? dp(8) : 0);
                    Motion.focus(art, focused ? 1.08f : 1f, focused ? -dp(4) : 0, Spring.FOCUS, Motion.reduced(activity));
                    if (focused) card.request();
                }
            });
            refresh();
        }

        void refresh() {
            art.load(card.art);
            CharSequence line = FeedbackDetails.facts(card.source, card.film);
            if (card.song != null) {
                final android.text.TextPaint italic = new android.text.TextPaint(subtitle.getPaint());
                italic.setTypeface(Typeface.create(regular, Typeface.ITALIC));
                SongDetails.Line fitted = card.song.line(captionWidth,
                        new java.util.function.ToDoubleFunction<String>() {
                            @Override public double applyAsDouble(String text) { return subtitle.getPaint().measureText(text); }
                        }, new java.util.function.ToDoubleFunction<String>() {
                            @Override public double applyAsDouble(String text) { return italic.measureText(text); }
                        });
                SpannableString styled = new SpannableString(fitted.text);
                if (fitted.releaseEnd > fitted.releaseStart)
                    styled.setSpan(new StyleSpan(Typeface.ITALIC), fitted.releaseStart, fitted.releaseEnd,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (styled.length() > 0) line = styled;
            }
            subtitle.setText(line);
            if (value > 0 && card.source.vote.kind == FeedbackCards.Kind.SONGS) {
                MusicListening.Love love = card.source.love;
                long at = love == null ? card.source.vote.at : love.latestLike;
                String date = java.time.format.DateTimeFormatter.ofPattern("d MMM uuuu '·' HH:mm", java.util.Locale.ENGLISH)
                        .withZone(MusicSequence.ZONE).format(java.time.Instant.ofEpochMilli(at));
                subtitle.setMaxLines(3);
                subtitle.append("\nLiked " + date + "\n" + (love == null ? 0 : love.plays) + " plays since");
                if (love != null && love.measured > 0)
                    subtitle.append(" · " + Math.round(100 * love.fractions / love.measured) + "% avg listened");
            }
        }
    }

    private final class Artwork extends FrameLayout {
        final ImageView image;
        final int cardWidth, cardHeight;
        String url;

        Artwork(Card card, int width, int height) {
            super(activity);
            cardWidth = width;
            cardHeight = height;
            setBackground(glass(12));
            setClipToOutline(true);
            ImageView glyph = new ImageView(activity);
            if (card.source.vote.kind == FeedbackCards.Kind.SONGS) glyph.setImageDrawable(new Glyph(Glyph.SPEAKER, null));
            else glyph.setImageDrawable(new Glyph(Glyph.PLAY, null));
            glyph.setAlpha(.6f);
            addView(glyph, new LayoutParams(dp(34), dp(34), Gravity.CENTER));
            image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setAlpha(value < 0 ? .73f : 1f);
            addView(image, new LayoutParams(-1, -1));
            if (value < 0) {
                ImageView badge = new ImageView(activity);
                badge.setImageDrawable(new Glyph(Glyph.THUMB_DOWN_FILLED, null));
                badge.setPadding(dp(5), dp(5), dp(5), dp(5));
                badge.setBackground(rounded(0xd0202028, 9));
                LayoutParams badgeLayout = new LayoutParams(dp(24), dp(24), Gravity.TOP | Gravity.RIGHT);
                badgeLayout.setMargins(0, dp(6), dp(6), 0);
                addView(badge, badgeLayout);
            }
        }

        void load(final String next) {
            if (next == null || next.equals(url)) return;
            url = next;
            Images.get(activity).loadCard(next, cardWidth, cardHeight, new Images.Callback() {
                @Override public void onLoaded(Bitmap bitmap) {
                    if (bitmap != null && next.equals(url)) image.setImageBitmap(bitmap);
                }
            });
        }
    }

    private void openDetail(final Shelf row, final Card card) {
        if (sheet != null || row.removing) return;
        detailCard = card;
        sheet = new FrameLayout(activity);
        sheet.setBackgroundColor(0xc0000000);
        sheet.setClickable(true);
        sheet.setClipChildren(false);
        shelves.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);

        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24), dp(20), dp(24), dp(18));
        panel.setClipChildren(false);
        panel.setBackground(glass(24));
        int width = Math.min(getWidth() - dp(48), dp(740));
        sheet.addView(panel, new LayoutParams(width, -2, Gravity.CENTER));

        LinearLayout main = new LinearLayout(activity);
        main.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(main, new LinearLayout.LayoutParams(-1, -2));
        float ratio = row.kind == FeedbackCards.Kind.FILMS ? 2f / 3 : row.kind == FeedbackCards.Kind.VIDEOS ? 16f / 9 : 1f;
        int artHeight = Math.min(Math.min(dp(306), getHeight() - dp(142)), (int) (width * .4f / ratio));
        int artWidth = Math.round(artHeight * ratio);
        hero = new Artwork(card, artWidth, artHeight);
        main.addView(hero, new LinearLayout.LayoutParams(artWidth, artHeight));

        ScrollView textScroll = new ScrollView(activity);
        textScroll.setFocusable(true);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, artHeight, 1);
        textParams.leftMargin = dp(24);
        main.addView(textScroll, textParams);
        LinearLayout text = new LinearLayout(activity);
        text.setOrientation(LinearLayout.VERTICAL);
        textScroll.addView(text, new ScrollView.LayoutParams(-1, -2));
        TextView title = label(card.title, 25, true);
        text.addView(title);
        detailText = label("", 15, false);
        detailText.setPadding(0, dp(12), dp(8), 0);
        detailText.setLineSpacing(dp(3), 1f);
        text.addView(detailText);

        LinearLayout actions = new LinearLayout(activity);
        actions.setPadding(0, dp(14), 0, 0);
        actions.setClipChildren(false);
        panel.addView(actions);
        TextView first;
        if (value > 0) {
            first = button(actions, "Play", new Runnable() {
                @Override public void run() { play(card); }
            });
            button(actions, "Unlike", new Runnable() {
                @Override public void run() { change(row, card, false); }
            });
        } else {
            first = button(actions, "Remove dislike", new Runnable() {
                @Override public void run() { change(row, card, false); }
            });
            button(actions, "Like instead", new Runnable() {
                @Override public void run() { change(row, card, true); }
            });
        }
        actionStatus = label("", 14, false);
        actionStatus.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        actions.addView(actionStatus, new LinearLayout.LayoutParams(0, dp(46), 1f));
        addView(sheet, new LayoutParams(-1, -1));
        refreshDetail(card);
        card.request();
        Motion.transform(panel, 0, dp(12), .97f, Spring.SHEET, true);
        Motion.transform(panel, 0, 0, 1, Spring.SHEET, Motion.reduced(activity));
        sheet.setAlpha(0);
        Motion.fade(sheet, 1, Motion.reduced(activity) ? Motion.REDUCED : Spring.SHEET, null);
        first.requestFocus();
    }

    boolean closeDetail() {
        if (sheet == null) return false;
        final FrameLayout outgoing = sheet;
        sheet = null;
        detailCard = null;
        hero = null;
        detailText = null;
        actionStatus = null;
        busy = false;
        outgoing.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        shelves.setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        move(0, 0);
        Motion.fade(outgoing, 0, Motion.reduced(activity) ? Motion.REDUCED : 195, new Runnable() {
            @Override public void run() { removeView(outgoing); }
        });
        return true;
    }

    private void refreshDetail(Card card) {
        hero.load(card.art);
        String info;
        if (card.source.vote.kind == FeedbackCards.Kind.SONGS) {
            info = FeedbackDetails.songInfo(card.song);
            if (info.isEmpty()) info = card.source.item.musicGenre;
        } else if (card.source.vote.kind == FeedbackCards.Kind.FILMS) info = FeedbackDetails.filmInfo(card.source, card.film);
        else info = card.source.item.pillChannelName();
        detailText.setText(info);
    }

    private void change(final Shelf row, final Card card, final boolean likeInstead) {
        if (busy) return;
        busy = true;
        actionStatus.setText("Saving…");
        final Context app = activity.getApplicationContext();
        ForYouStore.submit(app, profile, mode, true, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                ForYou.Item entry = likeInstead ? HomeActivity.feedbackFeatures(app, card.source, profile, mode) : null;
                ForYou.Vote vote = FeedbackCards.change(feed, card.source.vote, likeInstead, entry, System.currentTimeMillis());
                final boolean stale = vote == null;
                final boolean saved = !stale && PlaybackFeedback.commit(app, profile, mode, card.source.tile,
                        card.source.item, feed, vote, entry, AppPrefs.p(app, profile).getBoolean("forYou", true), null).saved;
                activity.runOnUiThread(new Runnable() { @Override public void run() {
                    if (saved) {
                        Feeds feeds = Feeds.get(app);
                        if (card.source.vote.kind == FeedbackCards.Kind.SONGS) feeds.music.tasteChanged(app, feeds, profile, mode);
                        if (card.source.vote.kind == FeedbackCards.Kind.FILMS) feeds.youtubeTile.titlesChanged(app, feeds, profile, mode);
                    }
                    changed.run();
                    if (!isAttachedToWindow()) return;
                    if (detailCard == card) {
                        busy = false;
                        actionStatus.setText("");
                    }
                    if (saved || stale) {
                        if (detailCard == card) closeDetail();
                        if (saved) row.remove(card);
                        else load();
                    } else if (detailCard == card) message("Couldn’t save feedback");
                } });
            }
        });
    }

    private void play(final Card card) {
        if (busy) return;
        busy = true;
        actionStatus.setText("Finding playback…");
        final FrameLayout requestSheet = sheet;
        final Context app = activity.getApplicationContext();
        ForYouStore.submit(app, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                final java.util.Set<String> excluded = feed.dislikedVideos();
                if (!feed.full.songAllowed(HomeActivity.feedbackFeatures(app, card.source, profile, mode),
                        System.currentTimeMillis())) {
                    activity.runOnUiThread(new Runnable() { @Override public void run() {
                        if (!isAttachedToWindow() || sheet != requestSheet) return;
                        busy = false;
                        actionStatus.setText("Playback is limited by Favourite songs settings");
                    } });
                    return;
                }
                Workers.NETWORK.execute(new Runnable() { @Override public void run() {
                    if (!pageOpen) return;
                    final ShelfItem playable = findPlayback(app, card, excluded);
                    activity.runOnUiThread(new Runnable() { @Override public void run() {
                        if (!isAttachedToWindow() || sheet != requestSheet) return;
                        busy = false;
                        actionStatus.setText("");
                        if (playable == null) message(card.source.vote.kind == FeedbackCards.Kind.SONGS
                                ? "Song unavailable" : "Trailer unavailable");
                        else PlaybackFeedback.play(activity, profile, mode, card.source.tile, playable);
                    } });
                } });
            }
        });
    }

    private ShelfItem findPlayback(Context app, Card card, java.util.Set<String> excluded) {
        try {
            VibeSeed seed = MusicFeeds.seed(card.source.item, ModePrefs.tastes(app, profile, mode));
            if (seed != null && !seed.youtubeIds.isEmpty()) {
                ShelfItem preferred = MusicFeeds.preferredSeedUpload(card.source.item, seed, null, excluded);
                if (preferred != null || seed.deezerTrackId <= 0) return preferred;
            }
            return FeedbackDetails.playable(app, card.source, profile, mode, excluded);
        } catch (RuntimeException e) {
            android.util.Log.w("HomeLauncher", "Could not resolve saved playback", e);
            return null;
        }
    }

    private void message(String text) {
        android.widget.Toast.makeText(activity, text, android.widget.Toast.LENGTH_SHORT).show();
    }

    private TextView button(LinearLayout parent, String text, final Runnable action) {
        final TextView button = label(text, 16, true);
        button.setFocusable(true);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(18), 0, dp(18), 0);
        button.setBackground(glass(14));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, dp(46));
        layout.rightMargin = dp(12);
        parent.addView(button, layout);
        button.setOnFocusChangeListener(new OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean focused) {
                button.setBackground(focused ? rounded(0xfff5f5f7, 14) : glass(14));
                button.setTextColor(focused ? 0xff202025 : Color.WHITE);
                Motion.focus(button, focused ? 1.05f : 1f, 0, Spring.FOCUS, Motion.reduced(activity));
            }
        });
        button.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View view) { if (!busy && sheet != null) action.run(); }
        });
        return button;
    }

    private TextView label(String text, int size, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(bold ? Color.WHITE : 0xbaffffff);
        view.setTypeface(bold ? semibold : regular);
        view.setIncludeFontPadding(false);
        return view;
    }

    private void caption(TextView view) {
        view.setGravity(Gravity.CENTER);
        view.setSingleLine();
        view.setEllipsize(TextUtils.TruncateAt.END);
    }

    private GradientDrawable glass(int radius) {
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff343540, 0xff25252d});
        background.setCornerRadius(dp(radius));
        background.setStroke(dp(1), 0x24ffffff);
        return background;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
