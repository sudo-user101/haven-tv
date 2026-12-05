package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;
import com.homeswitch.ui.Glyph;
import com.homeswitch.ui.KindGlyph;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Details over the current video, with a remote-navigable cast carousel. */
final class PlayerInfoSheet extends FrameLayout {
    private final ShelfItem item;
    private final boolean creator;
    private final View dim;
    private final ScrollView sheet;
    private final LinearLayout cards;
    private final HorizontalScrollView carousel;
    private final TextView facts, synopsis, directors, writers, producers, availability, sourceLink, castLabel;
    private final Typeface semibold;
    private final int portraitSize, sheetTravel;
    private final List<CastCard> cast = new ArrayList<>();
    private int selected = -1, relatedSelected;
    private boolean relatedFocused;
    private final List<CastCard> related = new ArrayList<>();
    private final TextView title, awards, relatedLabel, status;
    private final HorizontalScrollView relatedScroll;
    private final LinearLayout relatedCards, topSongs;
    private boolean closing;
    private final Runnable visiblePortraits = new Runnable() {
        @Override public void run() { loadVisiblePortraits(); }
    };

    PlayerInfoSheet(Context context, ShelfItem item, boolean creator, int screenWidth) {
        super(context);
        this.item = item;
        this.creator = creator;
        portraitSize = dp(96);
        semibold = Typeface.createFromAsset(context.getAssets(), "fonts/Inter-SemiBold.ttf");

        dim = new View(context);
        dim.setBackgroundColor(0x59000000);
        addView(dim, new LayoutParams(-1, -1));

        sheet = new ScrollView(context);
        sheet.setFillViewport(true);
        sheet.setClipToPadding(false);
        sheet.setVerticalScrollBarEnabled(false);
        GradientDrawable material = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xee373840, 0xe51d1d25, 0xf216161c});
        material.setCornerRadius(dp(26));
        material.setStroke(Math.max(1, dp(1)), 0x45ffffff);
        sheet.setBackground(material);
        LayoutParams anchor = new LayoutParams(Math.round(screenWidth * .46f), -1, Gravity.RIGHT);
        anchor.setMargins(0, dp(18), dp(16), dp(18));
        sheetTravel = anchor.width + anchor.rightMargin;
        addView(sheet, anchor);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(25), dp(24), dp(20));
        sheet.addView(content, new ScrollView.LayoutParams(-1, -2));

        title = addLabel(content, 30, true, 0, 2);
        title.setText(item.title);
        facts = addLabel(content, 13, false, 10, 2);
        synopsis = addLabel(content, 15, false, 16, 4);
        synopsis.setLineSpacing(dp(2), 1);
        directors = addLabel(content, 14, false, 16, 2);
        writers = addLabel(content, 14, false, 5, 2);
        producers = addLabel(content, 14, false, 5, 3);
        availability = addLabel(content, 14, false, 5, 2);
        sourceLink = addLabel(content, 14, false, 5, 2);
        linkify(availability);
        linkify(sourceLink);
        topSongs = new LinearLayout(context);
        topSongs.setOrientation(LinearLayout.VERTICAL);
        content.addView(topSongs, new LinearLayout.LayoutParams(-1, -2));
        castLabel = addLabel(content, 19, true, 20, 1);
        castLabel.setText(item.music() ? "Track Artists" : "Top Cast");
        castLabel.setVisibility(GONE);
        carousel = new HorizontalScrollView(context);
        carousel.setHorizontalScrollBarEnabled(false);
        carousel.setClipToPadding(false);
        carousel.setVisibility(GONE);
        content.addView(carousel, new LinearLayout.LayoutParams(-1, -2));
        cards = new LinearLayout(context);
        cards.setPadding(dp(7), dp(10), dp(7), dp(6));
        cards.setClipChildren(false);
        cards.setClipToPadding(false);
        carousel.addView(cards, new HorizontalScrollView.LayoutParams(-2, -2));
        carousel.addOnLayoutChangeListener(new OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                loadVisiblePortraits();
            }
        });
        carousel.setOnScrollChangeListener(new OnScrollChangeListener() {
            @Override public void onScrollChange(View view, int x, int y, int oldX, int oldY) {
                loadVisiblePortraits();
            }
        });
        awards = addLabel(content, 14, false, 12, Integer.MAX_VALUE);
        status = addLabel(content, 13, false, 8, 2);
        relatedLabel = addLabel(content, 19, true, 20, 1);
        relatedLabel.setText("Artists You Might Like");
        relatedScroll = new HorizontalScrollView(context);
        relatedScroll.setHorizontalScrollBarEnabled(false);
        content.addView(relatedScroll, new LinearLayout.LayoutParams(-1, -2));
        relatedCards = new LinearLayout(context);
        relatedCards.setPadding(dp(7), dp(10), dp(7), dp(10));
        relatedScroll.addView(relatedCards, new HorizontalScrollView.LayoutParams(-2, -2));
        for (View view : new View[]{topSongs, awards, status, relatedLabel, relatedScroll}) view.setVisibility(GONE);
    }

    void show() {
        boolean reduced = Motion.reduced(getContext());
        if (!reduced) Motion.place(sheet, sheetTravel, 0, 1);
        dim.setAlpha(0);
        Motion.transform(sheet, 0, 0, 1, Spring.SHEET, reduced);
        Motion.fadeDirect(dim, 1, reduced ? Motion.REDUCED : Spring.SHEET, null);
    }

    void close(Runnable end) {
        if (closing) return;
        closing = true;
        removeCallbacks(visiblePortraits);
        if (!isAttachedToWindow() || !isShown() || getWindowVisibility() != VISIBLE) {
            end.run();
            return;
        }
        boolean reduced = Motion.reduced(getContext());
        Motion.transform(sheet, sheetTravel, 0, 1, Spring.SHEET, reduced);
        Motion.fadeDirect(dim, 0, reduced ? Motion.REDUCED : Spring.SHEET, end);
        if (reduced) Motion.fadeDirect(sheet, 0, Motion.REDUCED, null);
    }

    @Override protected void onDetachedFromWindow() {
        closing = true;
        removeCallbacks(visiblePortraits);
        Motion.cancelFade(dim);
        Motion.cancelFade(sheet);
        Motion.place(sheet, 0, 0, 1);
        super.onDetachedFromWindow();
    }

    void populate(String genre, int runtime, RatingValues ratings, Credits.Details details) {
        if (closing) return;
        List<String> parts = new ArrayList<>();
        if (creator) {
            String channel = item.pillChannelName();
            if (TextUtils.isEmpty(channel) && details != null) {
                for (Credits.Person person : details.people) {
                    if ("Channel".equals(person.role)) { channel = person.name; break; }
                }
            }
            add(parts, channel);
            add(parts, details != null && details.uploadDate != null ? details.uploadDate
                    : item.published > 0 ? android.text.format.DateFormat.getMediumDateFormat(getContext()).format(new java.util.Date(item.published)) : null);
            long views = item.views > 0 ? item.views : details == null ? 0 : details.views;
            if (views > 0) add(parts, String.format(Locale.getDefault(), "%,d views", views));
        } else {
            int year = details != null && details.startYear > 0 ? details.startYear
                    : item.lookupYear(LookupTitle.parse(item.title));
            if (year > 0) add(parts, Integer.toString(year));
            add(parts, genre);
            int minutes = runtime > 0 ? runtime : item.runtimeMinutes();
            if (minutes > 0) add(parts, ShelfItem.runtimeLabel(minutes));
            if (ratings != null && ratings.score != null) add(parts, "★ " + ratings.score);
            else if (item.facts() != null) {
                for (String fact : item.facts().split(" · ")) if (fact.startsWith("★ ")) { add(parts, fact); break; }
            }
            if (ratings != null && ratings.tomatoes >= 0) add(parts, "🍅 " + ratings.tomatoes + "%");
        }
        line(facts, TextUtils.join(" · ", parts));
        line(synopsis, details == null ? null : details.overview);
        if (creator || details == null) return;

        line(directors, names(details, "Directed by", "Directed by "));
        line(writers, names(details, Credits.WRITER, "Written by "));
        line(producers, names(details, "Produced by", "Producers "));
        line(availability, details.availability);
        line(sourceLink, details.simklLink);
        if (!sameCast(details.cast)) setCast(details.cast);
    }

    void music(SongDetailsCache.Recording recording, MusicArtistInfo info, int seconds, String genre) {
        if (closing) return;
        SongDetails details = info == null ? null : info.details;
        title.setText(item.musicDisplayTitle(details == null || details.title == null ? recording.title : details.title));
        List<String> parts = new ArrayList<>();
        add(parts, details == null || details.artist == null ? recording.artist : details.artist);
        add(parts, details == null || details.genre == null ? genre : details.genre);
        if (seconds > 0) add(parts, PlaybackTime.clockLength(seconds * 1_000L));
        line(facts, TextUtils.join(" · ", parts));
        List<String> release = new ArrayList<>();
        if (details != null) {
            add(release, details.releaseTitle);
            if (details.year > 0) add(release, Integer.toString(details.year));
        }
        line(synopsis, TextUtils.join(" · ", release));
        line(directors, details == null || details.label == null ? null : "Release label  ·  " + details.label);
        if (info == null) return;
        List<String> catalogue = new ArrayList<>();
        if (info.albums > 0) add(catalogue, String.format(Locale.getDefault(), "%,d releases", info.albums));
        line(writers, TextUtils.join(" · ", catalogue));
        if (!sameCast(info.credits)) setCast(info.credits);
        topSongs(ArtistTopSongs.combine(ArtistTopSongs.deezerRanks(info.top)));
        related.clear();
        relatedCards.removeAllViews();
        relatedSelected = 0;
        relatedFocused = false;
        relatedLabel.setVisibility(info.suggested.isEmpty() ? GONE : VISIBLE);
        relatedScroll.setVisibility(info.suggested.isEmpty() ? GONE : VISIBLE);
        for (Credits.Person person : info.suggested) {
            CastCard card = new CastCard(person);
            related.add(card);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(108), -2);
            lp.rightMargin = dp(10);
            relatedCards.addView(card, lp);
            if (related.size() <= 3) card.load();
        }
    }

    void topSongs(List<ArtistTopSongs.Song> songs) {
        topSongs.removeAllViews();
        topSongs.setVisibility(songs.isEmpty() ? GONE : VISIBLE);
        if (songs.isEmpty()) return;
        addLabel(topSongs, 19, true, 18, 1).setText("Top Songs");
        int rank = 1;
        for (ArtistTopSongs.Song song : songs) {
            LinearLayout row = new LinearLayout(getContext());
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            GradientDrawable surface = new GradientDrawable();
            surface.setColor(0x13ffffff);
            surface.setCornerRadius(dp(11));
            row.setBackground(surface);
            LinearLayout.LayoutParams rowLayout = new LinearLayout.LayoutParams(-1, -2);
            rowLayout.topMargin = dp(5);
            topSongs.addView(row, rowLayout);

            TextView number = new TextView(getContext());
            number.setTextSize(14);
            number.setTextColor(0xaaffffff);
            number.setText(Integer.toString(rank++));
            row.addView(number, new LinearLayout.LayoutParams(dp(28), -2));

            LinearLayout details = new LinearLayout(getContext());
            details.setOrientation(LinearLayout.VERTICAL);
            row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
            addLabel(details, 15, true, 0, 2).setText(song.title);
            String credits = song.credits();
            if (!credits.isEmpty()) addLabel(details, 12, false, 2, 2).setText(credits);
            if (song.youtubeViews > 0) addLabel(details, 12, false, 2, 1).setText(
                    String.format(Locale.getDefault(), "%,d YouTube video views", song.youtubeViews));
        }
    }

    void grammys(MusicArtistInfo.GrammyCounts counts) {
        if (closing || counts == null) return;
        line(awards, "🏆  Grammys  ·  " + counts.wins + (counts.wins == 1 ? " win" : " wins")
                + "  ·  " + counts.nominations + (counts.nominations == 1 ? " nomination" : " nominations"));
    }

    void artistStatus(String message) { if (!closing) line(status, message); }

    String suggestedArtist() { return relatedFocused ? related.get(relatedSelected).person.name : null; }

    private boolean sameCast(List<Credits.Person> people) {
        if (cast.size() != people.size()) return false;
        for (int i = 0; i < cast.size(); i++) {
            Credits.Person current = cast.get(i).person, next = people.get(i);
            if (!java.util.Objects.equals(current.name, next.name)
                    || !java.util.Objects.equals(current.character, next.character)
                    || !java.util.Objects.equals(current.photo, next.photo)) return false;
        }
        return true;
    }

    private void setCast(List<Credits.Person> people) {
        int previousSelection = selected;
        cast.clear();
        cards.removeAllViews();
        selected = -1;
        if (people.isEmpty()) {
            castLabel.setVisibility(GONE);
            carousel.setVisibility(GONE);
            return;
        }
        castLabel.setVisibility(VISIBLE);
        carousel.setVisibility(VISIBLE);
        for (Credits.Person person : people) {
            if (cast.size() == Credits.CAST_LIMIT) break;
            CastCard card = new CastCard(person);
            cast.add(card);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(108), -2);
            size.rightMargin = dp(10);
            cards.addView(card, size);
        }
        select(Math.max(0, Math.min(previousSelection, cast.size() - 1)), false);
        post(visiblePortraits);
    }

    void move(int direction) {
        if (closing) return;
        if (relatedFocused) {
            related.get(relatedSelected).highlight(false);
            relatedSelected = Math.max(0, Math.min(related.size() - 1, relatedSelected + direction));
            focusRelated();
        } else if (selected >= 0) select(Math.max(0, Math.min(cast.size() - 1, selected + direction)), true);
    }

    void scroll(int direction) {
        if (closing) return;
        if (direction > 0 && !relatedFocused && !related.isEmpty()
                && sheet.getScrollY() + sheet.getHeight() >= relatedLabel.getTop()) {
            if (selected >= 0) cast.get(selected).highlight(false);
            relatedFocused = true;
            focusRelated();
        } else if (direction < 0 && relatedFocused) {
            related.get(relatedSelected).highlight(false);
            relatedFocused = false;
            if (selected >= 0) cast.get(selected).highlight(true);
            sheet.smoothScrollBy(0, -dp(180));
        } else sheet.smoothScrollBy(0, dp(120) * direction);
    }

    private void focusRelated() {
        CastCard card = related.get(relatedSelected);
        card.highlight(true);
        card.requestRectangleOnScreen(new android.graphics.Rect(0, 0, card.getWidth(), card.getHeight()), false);
        card.load();
    }

    private void select(int index, boolean reveal) {
        if (index == selected) return;
        if (selected >= 0) cast.get(selected).highlight(false);
        selected = index;
        CastCard card = cast.get(index);
        card.highlight(true);
        if (reveal) {
            card.requestRectangleOnScreen(new android.graphics.Rect(0, 0, card.getWidth(), card.getHeight()), false);
            card.load();
        }
    }

    private void loadVisiblePortraits() {
        if (closing || !isAttachedToWindow() || carousel.getWidth() == 0) return;
        int left = carousel.getScrollX(), right = left + carousel.getWidth();
        for (int i = 0; i < cast.size(); i++) {
            CastCard card = cast.get(i);
            if (card.getRight() > left && card.getLeft() < right) card.load();
        }
    }

    private final class CastCard extends LinearLayout {
        private final Credits.Person person;
        private final ImageView portrait;
        private boolean requested;

        CastCard(Credits.Person person) {
            super(PlayerInfoSheet.this.getContext());
            this.person = person;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            portrait = new ImageView(getContext());
            GradientDrawable plate = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xff595b66, 0xff363742});
            plate.setShape(GradientDrawable.OVAL);
            portrait.setBackground(plate);
            portrait.setClipToOutline(true);
            portrait.setScaleType(ImageView.ScaleType.CENTER_CROP);
            portrait.setImageDrawable(new Glyph(Glyph.PERSON, null).tint(0x7affffff));
            insetPortrait(true);
            addView(portrait, new LinearLayout.LayoutParams(portraitSize, portraitSize));
            TextView name = addLabel(this, 13, true, 7, 2);
            name.setGravity(Gravity.CENTER);
            name.setText(person.name);
            TextView character = addLabel(this, 12, false, 2, 2);
            character.setGravity(Gravity.CENTER);
            line(character, person.character == null ? (item.music() ? person.role : null) : "as " + person.character);
        }

        void highlight(boolean focused) {
            setSelected(focused);
            Motion.focus(this, focused ? 1.08f : 1, focused ? -dp(3) : 0, Spring.FOCUS, false);
        }

        @Override protected void onDetachedFromWindow() {
            Motion.focus(this, 1, 0, Spring.FOCUS, true);
            super.onDetachedFromWindow();
        }

        void load() {
            if (requested || person.photo == null) return;
            requested = true;
            Images.get(getContext()).loadPortrait(person.photo, portraitSize, new Images.Callback() {
                @Override public void onLoaded(Bitmap bitmap) {
                    if (bitmap != null && isAttachedToWindow() && !closing) {
                        insetPortrait(false);
                        portrait.setImageBitmap(bitmap);
                    }
                }
            });
        }

        private void insetPortrait(boolean placeholder) {
            int inset = placeholder ? dp(30) : 0;
            portrait.setPadding(inset, inset, inset, inset);
        }
    }

    private static String names(Credits.Details details, String role, String prefix) {
        List<String> names = new ArrayList<>();
        for (Credits.Person person : details.crew) if (role.equals(person.role)) names.add(person.name);
        return names.isEmpty() ? null : prefix + TextUtils.join(", ", names);
    }

    private static void add(List<String> parts, String value) {
        if (!TextUtils.isEmpty(value)) parts.add(value);
    }

    private static void linkify(TextView view) {
        view.setAutoLinkMask(android.text.util.Linkify.WEB_URLS);
        view.setLinksClickable(true);
    }

    private static void line(TextView view, String text) {
        view.setText(text);
        view.setVisibility(TextUtils.isEmpty(text) ? GONE : VISIBLE);
    }

    private TextView addLabel(LinearLayout parent, int size, boolean strong, int top, int maxLines) {
        TextView view = new TextView(getContext());
        view.setTextSize(size);
        view.setTextColor(strong ? Color.WHITE : 0xdbffffff);
        if (strong) view.setTypeface(semibold);
        view.setMaxLines(maxLines);
        view.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(top);
        parent.addView(view, layout);
        return view;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
