package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.text.DateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class LikedSongsPanel extends LinearLayout {
    private final TextView[] tabs = new TextView[2];
    private final TextView status;
    private final ListView list;
    private final ArrayAdapter<String> rows;
    private List<HistoryDb.FeedbackCard> songs;
    private boolean loaded, playing;
    private final List<HistoryDb.FeedbackCard> visibleSongs = new ArrayList<>();
    private final TextView playbackStatus;
    private int section, position;

    LikedSongsPanel(Context context, Typeface regular, boolean couple,
                    java.util.function.Consumer<HistoryDb.FeedbackCard> play) {
        super(context);
        setOrientation(VERTICAL);
        section = couple ? 1 : 0;
        setPadding(dp(4), dp(16), dp(4), dp(10));
        TextView title = new TextView(context);
        title.setText(couple ? "Together · Liked Songs" : "Liked Songs");
        title.setTextSize(18);
        title.setTextColor(Color.WHITE);
        title.setTypeface(regular, Typeface.BOLD);
        addView(title);
        LinearLayout choices = new LinearLayout(context);
        choices.setPadding(0, dp(8), 0, dp(8));
        addView(choices);
        String[] labels = {"Today", "All Liked Songs"};
        for (int i = 0; i < tabs.length; i++) {
            final int target = i;
            TextView tab = new TextView(context);
            tab.setText(labels[i]);
            tab.setGravity(Gravity.CENTER);
            tab.setTypeface(regular, Typeface.BOLD);
            tab.setOnClickListener(new OnClickListener() {
                @Override public void onClick(android.view.View view) { select(target); }
            });
            tabs[i] = tab;
            LayoutParams size = new LayoutParams(0, dp(32), 1);
            if (i != 0) size.leftMargin = dp(8);
            choices.addView(tab, size);
        }
        playbackStatus = new TextView(context);
        playbackStatus.setTextColor(0xffdbdce5);
        playbackStatus.setTextSize(12);
        playbackStatus.setVisibility(GONE);
        addView(playbackStatus);
        status = new TextView(context);
        status.setTextColor(0xffdbdce5);
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        addView(status, new LayoutParams(-1, 0, 1));
        list = new ListView(context);
        list.setItemsCanFocus(false);
        list.setFocusable(false);
        list.setDividerHeight(0);
        rows = new ArrayAdapter<String>(context, android.R.layout.simple_list_item_2, android.R.id.text1) {
            @Override public android.view.View getView(int index, android.view.View recycled, android.view.ViewGroup parent) {
                LinearLayout row = (LinearLayout) recycled;
                android.widget.ImageView artwork;
                if (row == null) {
                    row = new LinearLayout(context);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(6), 0, dp(4), 0);
                    artwork = new android.widget.ImageView(context);
                    artwork.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    artwork.setBackground(surface(0x22ffffff, 6));
                    artwork.setClipToOutline(true);
                    row.addView(artwork, new LayoutParams(dp(40), dp(40)));
                    row.addView(super.getView(index, null, parent), new LayoutParams(0, -2, 1));
                } else artwork = (android.widget.ImageView) row.getChildAt(0);
                TextView songTitle = row.findViewById(android.R.id.text1);
                TextView details = row.findViewById(android.R.id.text2);
                String text = getItem(index);
                int split = text.lastIndexOf('\n');
                songTitle.setText(text.substring(0, split));
                details.setText(text.substring(split + 1));
                songTitle.setTextColor(Color.WHITE);
                songTitle.setTextSize(15);
                songTitle.setTypeface(regular, Typeface.BOLD);
                details.setTextColor(0xffdedfe8);
                details.setTextSize(13);
                details.setTypeface(regular);
                songTitle.setSingleLine(true);
                songTitle.setEllipsize(TextUtils.TruncateAt.END);
                details.setSingleLine(true);
                details.setEllipsize(TextUtils.TruncateAt.START);
                LikedArtwork.bind(artwork, visibleSongs.get(index).item);
                row.setBackground(index == position ? surface(0x37ffffff, 10) : null);
                return row;
            }
        };
        list.setAdapter(rows);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        list.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override public void onItemClick(android.widget.AdapterView<?> parent, android.view.View view, int index, long id) {
                highlight(index);
                if (!playing && index < visibleSongs.size()) play.accept(visibleSongs.get(index));
            }
        });
        addView(list, new LayoutParams(-1, 0, 1));
        render();
    }

    void setSongs(List<HistoryDb.FeedbackCard> result) {
        loaded = true;
        if (result != null) {
            result.sort(new Comparator<HistoryDb.FeedbackCard>() {
                @Override public int compare(HistoryDb.FeedbackCard a, HistoryDb.FeedbackCard b) {
                    return Long.compare(b.vote.at, a.vote.at);
                }
            });
            songs = result;
        }
        render();
    }

    HistoryDb.FeedbackCard selectedSong() {
        return playing || position >= visibleSongs.size() ? null : visibleSongs.get(position);
    }

    void playbackMessage(String message, boolean busy) {
        playing = busy;
        playbackStatus.setText(message);
        playbackStatus.setVisibility(message == null ? GONE : VISIBLE);
    }

    void navigate(int key) {
        if (key == KeyEvent.KEYCODE_DPAD_LEFT) select(0);
        else if (key == KeyEvent.KEYCODE_DPAD_RIGHT) select(1);
        else if ((key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) && !rows.isEmpty()) {
            int next = Math.max(0, Math.min(rows.getCount() - 1,
                    position + (key == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1)));
            highlight(next);
        }
    }

    private void highlight(int next) {
        int first = list.getFirstVisiblePosition();
        android.view.View previous = list.getChildAt(position - first);
        android.view.View row = list.getChildAt(next - first);
        if (previous != null && previous != row) previous.setBackground(null);
        position = next;
        list.setItemChecked(position, true);

        int top = list.getListPaddingTop();
        int bottom = list.getHeight() - list.getListPaddingBottom();
        if (row == null || row.getTop() < top) {
            list.setSelectionFromTop(position, 0);
        } else {
            row.setBackground(surface(0x37ffffff, 10));
            if (row.getBottom() > bottom)
                list.setSelectionFromTop(position, Math.max(0, bottom - top - row.getHeight()));
        }
    }

    private void select(int target) {
        if (section == target) return;
        section = target;
        render();
    }

    private void render() {
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setBackground(surface(i == section ? 0xffe9eaf0 : 0x26ffffff, 16));
            tabs[i].setTextColor(i == section ? 0xff22232a : Color.WHITE);
            tabs[i].setSelected(i == section);
        }
        rows.setNotifyOnChange(false);
        rows.clear();
        visibleSongs.clear();
        if (songs != null) {
            DateFormat dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM);
            ZoneId zone = ZoneId.systemDefault();
            LocalDate today = LocalDate.now(zone);
            Set<String> seen = new HashSet<>();
            for (HistoryDb.FeedbackCard card : songs) {
                long likedAt = card.vote.at;
                if (section == 0 && !Instant.ofEpochMilli(likedAt).atZone(zone).toLocalDate().equals(today)) continue;
                String key = HistoryDb.recordingKey(card.item);
                if (key == null) key = card.vote.rankingId();
                if (!seen.add(key)) continue;
                visibleSongs.add(card);
                String artist = card.item.pillChannelName();
                String date = likedAt > 0 ? dateFormat.format(new Date(likedAt)) : "Date unavailable";
                rows.add(card.item.musicDisplayTitle(card.item.title) + "\n"
                        + (TextUtils.isEmpty(artist) ? date : artist + "  ·  " + date));
            }
        }
        position = 0;
        rows.notifyDataSetChanged();
        list.clearChoices();
        if (!rows.isEmpty()) {
            list.setSelection(0);
            list.setItemChecked(0, true);
        }
        list.setVisibility(rows.isEmpty() ? GONE : VISIBLE);
        status.setVisibility(rows.isEmpty() ? VISIBLE : GONE);
        status.setText(!loaded ? "Loading liked songs" : songs == null ? "Liked songs unavailable"
                : section == 0 ? "No songs liked today" : "No liked songs yet");
    }

    private GradientDrawable surface(int color, int radius) {
        GradientDrawable glass = new GradientDrawable();
        glass.setColor(color);
        glass.setCornerRadius(dp(radius));
        glass.setStroke(dp(1), 0x24ffffff);
        return glass;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
