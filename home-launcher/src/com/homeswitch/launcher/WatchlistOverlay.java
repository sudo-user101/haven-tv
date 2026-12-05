package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;

import java.io.File;
import java.util.Collections;
import java.util.List;

/** Remote-first overlay with a virtualized poster grid and a scrollable detail card. */
final class WatchlistOverlay extends FrameLayout {
    private final WatchlistStore store;
    private final Runnable changed;
    private final Typeface semibold, regular;
    private final GridView grid;
    private final TextView empty;
    private final Posters posters = new Posters();
    private final FrameLayout body;
    private final int posterWidth, detailWidth;
    private List<Watchlist.Entry> entries = Collections.emptyList();
    private Watchlist.Entry selected;
    private ScrollView detail;
    private View selectedCard;
    private int gridPosition;

    WatchlistOverlay(Context context, WatchlistStore store, int width, Runnable changed) {
        super(context);
        this.store = store;
        this.changed = changed;
        semibold = Typeface.createFromAsset(context.getAssets(), "fonts/Inter-SemiBold.ttf");
        regular = Typeface.createFromAsset(context.getAssets(), "fonts/Inter-Regular.ttf");

        setFocusable(true);
        setBackgroundColor(0xf2101117);
        setElevation(dp(24));
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(34), dp(20), dp(34), dp(12));
        addView(content, new LayoutParams(-1, -1));

        TextView header = label("Watchlist", 25, true);
        header.setPadding(dp(18), dp(10), dp(18), dp(10));
        header.setBackground(glass(22));
        content.addView(header, new LinearLayout.LayoutParams(-2, -2));

        body = new FrameLayout(context);
        LinearLayout.LayoutParams bodyLayout = new LinearLayout.LayoutParams(-1, 0, 1);
        bodyLayout.topMargin = dp(9);
        content.addView(body, bodyLayout);

        grid = new GridView(context) {
            @Override protected void layoutChildren() {
                super.layoutChildren();
                highlight(getSelectedView());
            }
        };
        int usable = width - dp(68);
        int gap = dp(14);
        int columns = Math.max(2, Math.min(7, (usable + gap) / (dp(110) + gap)));
        posterWidth = Math.max(dp(60), (usable - dp(16) - gap * (columns - 1)) / columns);
        detailWidth = Math.max(dp(100), Math.min(dp(172), usable / 4));
        grid.setNumColumns(columns);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(gap);
        grid.setVerticalSpacing(dp(16));
        grid.setPadding(dp(8), dp(12), dp(8), dp(14));
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        grid.setVerticalScrollBarEnabled(false);
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setAdapter(posters);
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                highlight(view);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { highlight(null); }
        });
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                gridPosition = position;
                showDetail(entries.get(position));
            }
        });
        body.addView(grid, new LayoutParams(-1, -1));

        empty = label("Save trailers you like with the bookmark button.", 17, false);
        empty.setTextColor(0xb3ffffff);
        empty.setGravity(Gravity.CENTER);
        body.addView(empty, new LayoutParams(-1, -1));
        refresh();
    }

    private void highlight(View card) {
        if (selectedCard == card) return;
        if (selectedCard != null) ((PosterCard) selectedCard).highlight(false);
        selectedCard = card;
        if (card != null) ((PosterCard) card).highlight(true);
    }

    void refresh() {
        entries = store.entries();
        if (selected != null) {
            for (Watchlist.Entry entry : entries) {
                if (entry.savedAt == selected.savedAt && entry.title.equals(selected.title)) {
                    if (entry != selected) showDetail(entry);
                    return;
                }
            }
            backToGrid();
            return;
        }
        if (grid.getSelectedItemPosition() >= 0) gridPosition = grid.getSelectedItemPosition();
        renderGrid();
    }

    void focusContent() {
        if (entries.isEmpty()) requestFocus();
        else grid.requestFocus();
    }

    private void renderGrid() {
        boolean hasTitles = !entries.isEmpty();
        grid.setVisibility(hasTitles ? VISIBLE : GONE);
        empty.setVisibility(hasTitles ? GONE : VISIBLE);
        highlight(null);
        posters.notifyDataSetChanged();
        if (hasTitles) {
            focusContent();
            grid.setSelection(Math.min(gridPosition, entries.size() - 1));
        } else requestFocus();
    }

    boolean closeDetail() {
        if (detail == null) return false;
        backToGrid();
        return true;
    }

    private void backToGrid() {
        body.removeView(detail);
        detail = null;
        selected = null;
        entries = store.entries();
        renderGrid();
    }

    private void showDetail(final Watchlist.Entry entry) {
        int scrollY = detail == null ? 0 : detail.getScrollY();
        if (detail != null) body.removeView(detail);
        selected = entry;
        grid.setVisibility(INVISIBLE);
        empty.setVisibility(GONE);

        Context context = getContext();
        detail = new ScrollView(context);
        detail.setVerticalScrollBarEnabled(false);
        detail.setBackground(glass(22));
        body.addView(detail, new LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(16), dp(20), dp(14));
        detail.addView(panel, new ScrollView.LayoutParams(-1, -2));
        LinearLayout hero = new LinearLayout(context);
        panel.addView(hero, new LinearLayout.LayoutParams(-1, -2));
        ImageView poster = imageView(12);
        hero.addView(poster, new LinearLayout.LayoutParams(detailWidth, detailWidth * 3 / 2));
        loadImage(poster, entry.posterFile, detailWidth);

        LinearLayout text = new LinearLayout(context);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams textLayout = new LinearLayout.LayoutParams(0, -1, 1);
        textLayout.leftMargin = dp(22);
        hero.addView(text, textLayout);
        TextView title = label(entry.title, 34, true);
        text.addView(title);
        if (entry.year > 0) text.addView(mutedLabel(Integer.toString(entry.year), 16), below(4));
        if (entry.source != null)
            text.addView(mutedLabel("Trailer found from " + entry.source, 15), below(10));

        TextView remove = label("Remove", 14, true);
        remove.setFocusable(true);
        remove.setPadding(dp(15), dp(8), dp(15), dp(8));
        remove.setBackground(glass(14));
        remove.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean focused) {
                remove.setTextColor(focused ? 0xff24242a : Color.WHITE);
                remove.setBackground(focused ? rounded(0xfff5f5f7, 14) : glass(14));
                Motion.focus(remove, focused ? 1.05f : 1f, 0, Spring.FOCUS, false);
            }
        });
        remove.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                if (store.remove(entry)) {
                    backToGrid();
                    changed.run();
                }
            }
        });
        text.addView(remove, below(16));
        if (!entry.cast.isEmpty()) addCast(panel, entry.cast);
        remove.requestFocus();
        detail.scrollTo(0, scrollY);
    }

    private void addCast(LinearLayout panel, List<Watchlist.Actor> cast) {
        Context context = getContext();
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        panel.addView(scroll, below(13));
        LinearLayout row = new LinearLayout(context);
        row.setClipChildren(false);
        row.setPadding(dp(4), dp(4), dp(4), dp(5));
        scroll.addView(row, new HorizontalScrollView.LayoutParams(-2, -2));
        for (Watchlist.Actor actor : cast) {
            LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setFocusable(true);
            card.setContentDescription(actor.name);
            LinearLayout.LayoutParams cardLayout = new LinearLayout.LayoutParams(dp(72), -2);
            cardLayout.rightMargin = dp(5);
            row.addView(card, cardLayout);
            ImageView headshot = imageView(28);
            card.addView(headshot, new LinearLayout.LayoutParams(dp(56), dp(56)));
            loadImage(headshot, actor.photoFile, dp(56));
            TextView name = label(actor.name, 11, true);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(name, below(4));
            card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View view, boolean focused) {
                    Motion.focus(view, focused ? 1.08f : 1f, 0, Spring.FOCUS, false);
                    view.setBackground(focused ? glass(12) : null);
                }
            });
        }
    }

    private final class Posters extends BaseAdapter {
        @Override public int getCount() { return entries.size(); }
        @Override public Watchlist.Entry getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return getItem(position).savedAt; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            PosterCard card = recycled == null ? new PosterCard() : (PosterCard) recycled;
            Watchlist.Entry entry = getItem(position);
            card.title.setText(entry.title);
            card.year.setText(entry.year > 0 ? Integer.toString(entry.year) : "");
            loadImage(card.poster, entry.posterFile, posterWidth);
            return card;
        }
    }

    private final class PosterCard extends LinearLayout {
        final ImageView poster;
        final TextView title, year;

        PosterCard() {
            super(WatchlistOverlay.this.getContext());
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setClipChildren(false);
            poster = imageView(12);
            poster.setElevation(dp(3));
            addView(poster, new LinearLayout.LayoutParams(posterWidth, posterWidth * 3 / 2));
            title = label("", 13, true);
            title.setMaxLines(1);
            title.setGravity(Gravity.CENTER);
            title.setEllipsize(TextUtils.TruncateAt.END);
            addView(title, new LinearLayout.LayoutParams(posterWidth, -2));
            title.setPadding(0, dp(6), 0, 0);
            year = mutedLabel("", 11);
            addView(year, new LinearLayout.LayoutParams(-2, -2));
        }

        void highlight(boolean focused) {
            Motion.focus(this, focused ? 1.08f : 1f, 0, Spring.FOCUS, false);
            setElevation(focused ? dp(9) : 0);
            poster.setElevation(dp(focused ? 9 : 3));
            GradientDrawable ring = focused ? rounded(Color.TRANSPARENT, 12) : null;
            if (ring != null) ring.setStroke(dp(1), 0xaaffffff);
            poster.setForeground(ring);
        }
    }

    private ImageView imageView(int radius) {
        ImageView image = new ImageView(getContext());
        image.setBackground(rounded(0xff33343e, radius));
        image.setClipToOutline(true);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return image;
    }

    private void loadImage(final ImageView view, String name, final int width) {
        final File file = store.image(name);
        if (file != null && file.equals(view.getTag())) return;
        view.setTag(file);
        view.setImageDrawable(null);
        if (file == null) return;
        Workers.IO.execute(new Runnable() {
            @Override public void run() {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getPath(), options);
                options.inJustDecodeBounds = false;
                options.inSampleSize = 1;
                while (options.outWidth / options.inSampleSize / 2 >= width) options.inSampleSize *= 2;
                final Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
                if (bitmap == null) return;
                view.post(new Runnable() {
                    @Override public void run() {
                        if (file.equals(view.getTag())) view.setImageBitmap(bitmap);
                    }
                });
            }
        });
    }

    private TextView label(String text, int size, boolean strong) {
        TextView label = new TextView(getContext());
        label.setText(text);
        label.setTextColor(Color.WHITE);
        label.setTextSize(size);
        label.setTypeface(strong ? semibold : regular);
        return label;
    }

    private TextView mutedLabel(String text, int size) {
        TextView label = label(text, size, false);
        label.setTextColor(0xb3ffffff);
        return label;
    }

    private LinearLayout.LayoutParams below(int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = dp(gap);
        return lp;
    }

    private GradientDrawable glass(int radius) {
        GradientDrawable material = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xee373840, 0xe51d1d25, 0xf216161c});
        material.setCornerRadius(dp(radius));
        material.setStroke(dp(1), 0x45ffffff);
        return material;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(radius));
        background.setColor(color);
        return background;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
