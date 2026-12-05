package com.homeswitch.launcher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Refreshes the active mode's additions on feed workers, one tile at a time. */
final class ModeEffects {
    private static final long RECHECK = 30 * 60_000L;
    private static final long STAGGER = 350;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicReference<Batch> ACTIVE = new AtomicReference<>();
    private static final Object FINDER_WRITES = new Object();

    private ModeEffects() { }

    static void onChanged(Context context, String profile, ViewingModes.Mode mode) {
        Feeds feeds = Feeds.get(context);
        sync(context, feeds, profile, mode.id);
    }

    static void sync(Context context, final Feeds feeds, final String profile, final String mode) {
        final Context app = context.getApplicationContext();
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(new Runnable() { @Override public void run() { sync(app, feeds, profile, mode); } });
            return;
        }
        if (!profile.equals(AppPrefs.currentId(app)) || !mode.equals(ModePrefs.get(app, profile).active.id)) return;
        ModeTastes tastes = ModePrefs.videoTastes(app, profile, mode);
        feeds.music.sync(app, feeds, profile, mode, tastes);
        feeds.youtubeTile.sync(app, feeds, profile, mode, tastes);
        // Just Me with no tastes set behaves exactly as before; with tastes it uses them like any mode.
        if (ViewingModes.DEFAULT.equals(mode) && tastes.empty()) {
            ACTIVE.set(null);
            return;
        }
        List<String> dock = AppPrefs.dock(app);
        Batch before = ACTIVE.get();
        String key = tastes.empty() ? "" : feeds.trending.key("tmdb_api_key");
        String signature = tastes.save();
        long now = SystemClock.elapsedRealtime();
        boolean same = before != null && profile.equals(before.profile) && mode.equals(before.mode)
                && signature.equals(before.signature) && dock.equals(before.dock) && key.equals(before.key);
        if (same && (before.running || before.started && now - before.checkedAt < RECHECK)) return;
        if (same && !feeds.online()) return;

        final Batch next = new Batch(profile, mode, signature, key, dock, feeds.online() && !tastes.empty(), now);
        if (same && ACTIVE.get() == before) next.results.putAll(before.results);
        ACTIVE.set(next);
        if (!next.running) return;
        final Providers providers = Providers.get(app);
        final ModeTitles titles = new ModeTitles(key, tastes, new BooleanSupplier() {
            @Override public boolean getAsBoolean() { return ACTIVE.get() == next; }
        });
        final ModeCatalogue catalogue = ModeCatalogue.get(app);
        next.finders.addAll(catalogue.finders(tastes));
        next.limited.addAll(catalogue.limitedCards(tastes));
        // Saved finds show at once; creators the finder now follows join the channel uploads.
        java.util.Map<String, String[]> all = new java.util.LinkedHashMap<>();
        for (String[] c : catalogue.channels(tastes)) all.put(c[0], c);
        for (ModeCatalogue.Card card : next.finders) {
            AreaFinder f = finder(app, next, card);
            next.found.put(card.id, foundVideos(f, card));
            for (String[] c : f.creators()) if (!all.containsKey(c[0])) all.put(c[0], c);
        }
        final String[][] channels = all.values().toArray(new String[0][]);
        if (!next.finders.isEmpty()) scheduleFinder(app, feeds, next, FINDER_FIRST);
        refresh(next, feeds, providers, titles, channels, 0);
    }

    private static void refresh(final Batch next, final Feeds feeds, final Providers providers,
                                final ModeTitles titles, final String[][] channels, final int index) {
        if (ACTIVE.get() != next) return;
        if (index >= next.dock.size()) {
            next.running = false;
            return;
        }
        final String pkg = next.dock.get(index);
        final Providers.Provider provider = providers.forPackage(pkg);
        final boolean creators = feeds.creatorSource(pkg);
        final String source = feeds.sourceFor(pkg);
        if (MusicRules.PACKAGE.equals(pkg) || Feeds.NONE.equals(source) || (creators ? channels.length == 0
                : provider == null || provider.watchNames.length == 0 || next.key.isEmpty())) {
            refresh(next, feeds, providers, titles, channels, index + 1);
            return;
        }
        Workers.bulk(new Runnable() { @Override public void run() {
            if (ACTIVE.get() != next) return;
            List<ShelfItem> items = Collections.emptyList();
            try {
                if (creators) {
                    if (next.uploads == null) {
                        next.uploads = feeds.trending.fetchModeChannels(channels, Feeds.MAX_LINKS + 15 * channels.length, new BooleanSupplier() {
                            @Override public boolean getAsBoolean() { return ACTIVE.get() == next; }
                        });
                        for (ShelfItem upload : next.uploads) {
                            ModeCatalogue.Card card = limitedCard(next, upload);
                            if (card == null || card.maxSeconds == 0 || next.durations.containsKey(upload.channelId)) continue;
                            if (ACTIVE.get() != next) return;
                            next.durations.put(upload.channelId, feeds.trending.channelDurations(upload.channelId));
                        }
                    }
                    items = mixFound(next, next.uploads);
                } else items = titles.collect(pkg, provider);
            } catch (RuntimeException e) {
                android.util.Log.w(TrendingClient.TAG, "Mode preview refresh failed", e);
            }
            final List<ShelfItem> result = items;
            if (ACTIVE.get() == next)
                feeds.catalogue.write(ContentCatalogue.MODE + pkg + ":" + source, next.profile, next.mode, result);
            MAIN.post(new Runnable() { @Override public void run() {
                if (ACTIVE.get() != next) return;
                next.results.put(pkg, result);
                feeds.modeTileChanged(pkg);
                MAIN.postDelayed(new Runnable() { @Override public void run() {
                    refresh(next, feeds, providers, titles, channels, index + 1);
                } }, STAGGER);
            } });
        } });
    }

    // ---- area finder: one search every 10 minutes while a finder interest is on ----------------

    static final long FINDER_EVERY = 10 * 60_000L, FINDER_FIRST = 20_000L;
    private static final int FOUND_MAX = 60;
    /** Set by Home: no searches while it's hidden or the box is idling in low power. */
    static volatile boolean paused;

    private static AreaFinder finder(Context app, Batch next, ModeCatalogue.Card card) {
        return AreaFinder.load(app.getSharedPreferences("mode_finder", Context.MODE_PRIVATE)
                .getString(next.profile + ":" + next.mode + ":" + card.id, null));
    }

    static boolean clearFinder(Context app, HistoryScope scope) {
        synchronized (FINDER_WRITES) {
            android.content.SharedPreferences prefs = app.getSharedPreferences("mode_finder", Context.MODE_PRIVATE);
            android.content.SharedPreferences.Editor edit = prefs.edit();
            for (String key : prefs.getAll().keySet()) if (scope.matchesFinder(key)) edit.remove(key);
            Batch current;
            do {
                current = ACTIVE.get();
                if (current == null || !scope.matches(current.profile, current.mode)) break;
            } while (!ACTIVE.compareAndSet(current, null));
            return edit.commit();
        }
    }

    private static void scheduleFinder(final Context app, final Feeds feeds, final Batch next, long delay) {
        MAIN.postDelayed(new Runnable() { @Override public void run() {
            if (ACTIVE.get() != next) return;
            if (paused || !feeds.online()) { scheduleFinder(app, feeds, next, FINDER_EVERY); return; }
            final ModeCatalogue.Card card = next.finders.get(next.finderTurn++ % next.finders.size());
            final Map<String, String> routes = new java.util.LinkedHashMap<>();
            for (String pkg : next.dock) if (feeds.creatorSource(pkg))
                routes.put(pkg, feeds.sourceFor(pkg));
            Workers.bulk(new Runnable() { @Override public void run() {
                if (ACTIVE.get() != next) return;
                AreaFinder f = finder(app, next, card);
                String query = f.nextQuery(card.queries);
                String page = feeds.trending.searchPage(query);
                int fresh = 0;
                if (page != null) {
                    try { fresh = f.add(AreaFinder.parse(page), card.words).size(); }
                    catch (RuntimeException e) { android.util.Log.d(TrendingClient.TAG, "area finder: unreadable page"); }
                }
                synchronized (FINDER_WRITES) {
                    if (ACTIVE.get() != next) return;
                    app.getSharedPreferences("mode_finder", Context.MODE_PRIVATE).edit()
                            .putString(next.profile + ":" + next.mode + ":" + card.id, f.save()).apply();
                }
                final List<ShelfItem> found = foundVideos(f, card);
                if (ACTIVE.get() == next) for (Map.Entry<String, String> route : routes.entrySet())
                    feeds.catalogue.write(ContentCatalogue.MODE + route.getKey() + ":" + route.getValue(),
                            next.profile, next.mode, found);
                android.util.Log.i(TrendingClient.TAG, "area finder: " + card.id + " \"" + query + "\" new=" + fresh
                        + " videos=" + found.size() + " following=" + f.creators().length);
                MAIN.post(new Runnable() { @Override public void run() {
                    if (ACTIVE.get() != next) return;
                    next.found.put(card.id, found);
                    if (next.uploads != null) for (Map.Entry<String, List<ShelfItem>> e : next.results.entrySet()) {
                        if (!feeds.creatorSource(e.getKey())) continue;
                        e.setValue(mixFound(next, next.uploads));
                        feeds.modeTileChanged(e.getKey());
                    }
                    scheduleFinder(app, feeds, next, FINDER_EVERY);
                } });
            } });
        } }, delay);
    }

    private static List<ShelfItem> foundVideos(AreaFinder finder, ModeCatalogue.Card card) {
        List<ShelfItem> items = TrendingClient.modeVideos(finder.videos(), FOUND_MAX);
        for (ShelfItem item : items) item.modeInterest = card.id;
        return items;
    }

    /** Two local finds for every channel upload, so the area leads without crowding everything else out. */
    private static List<ShelfItem> mixFound(Batch next, List<ShelfItem> uploads) {
        List<ShelfItem> found = new ArrayList<>();
        for (List<ShelfItem> list : next.found.values()) found.addAll(list);

        List<ShelfItem> out = new ArrayList<>();
        int u = 0;
        for (int i = 0; i < found.size() || uploads != null && u < uploads.size(); i++) {
            if (i < found.size()) out.add(found.get(i));
            if (i % 2 == 1 && uploads != null && u < uploads.size()) out.add(uploads.get(u++));
            if (i >= found.size() && uploads != null && u < uploads.size()) out.add(uploads.get(u++));
        }
        List<List<ShelfItem>> groups = new ArrayList<>();
        double[] shares = new double[next.limited.size() + 1];
        for (ModeCatalogue.Card card : next.limited) {
            shares[groups.size()] = card.share;
            groups.add(new ArrayList<ShelfItem>());
        }
        shares[groups.size()] = 1;
        List<ShelfItem> regular = new ArrayList<>();
        groups.add(regular);
        Set<String> seen = new HashSet<>();
        for (ShelfItem item : out) {
            if (!seen.add(HomeActivity.feedId(item))) continue;
            ModeCatalogue.Card card = limitedCard(next, item);
            if (card == null) regular.add(item);
            else {
                Map<String, Integer> durations = next.durations.get(item.channelId);
                Integer seconds = durations == null ? null : durations.get(item.youtubeId);
                if (ModeVideoPolicy.withinDuration(seconds == null ? 0 : seconds, card.maxSeconds)
                        && (!"everyday-tech".equals(card.id) || !ModeVideoPolicy.deepTechTitle(item.title)))
                    groups.get(next.limited.indexOf(card)).add(item);
            }
        }
        return ModeVideoPolicy.spread(groups, shares, Feeds.MAX_LINKS);
    }

    private static ModeCatalogue.Card limitedCard(Batch batch, ShelfItem item) {
        ModeCatalogue.Card selected = null;
        for (ModeCatalogue.Card card : batch.limited)
            for (String[] channel : card.channels)
                if (channel[0].equals(item.channelId) && (selected == null || card.share < selected.share))
                    selected = card;
        return selected;
    }

    static List<ShelfItem> itemsFor(String profile, String pkg, List<ShelfItem> normal, int modeRun) {
        Batch current = ACTIVE.get();
        if (current == null || !current.profile.equals(profile)) return normal;
        List<ShelfItem> additions = current.results.get(pkg);
        if (additions == null || additions.isEmpty()) return normal.size() <= Feeds.MAX_LINKS
                ? normal : new ArrayList<>(normal.subList(0, Feeds.MAX_LINKS));
        boolean creators = additions.get(0).modePriority == ModeRanking.NORMAL;
        if (creators) return ModeVideoPolicy.mix(additions, normal, modeRun, Feeds.MAX_LINKS,
                new java.util.function.Function<ShelfItem, String>() {
                    @Override public String apply(ShelfItem item) { return HomeActivity.feedId(item); }
                });
        List<ShelfItem> combined = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ShelfItem item : additions) append(combined, seen, item);
        for (ShelfItem item : normal) append(combined, seen, item);
        return combined;
    }

    /** Leaves out movies in genres the active mode avoids (only when the genre is known). */
    static List<ShelfItem> withoutAvoided(Context context, Set<String> avoid, List<ShelfItem> items) {
        if (avoid.isEmpty()) return items;
        List<ShelfItem> kept = new ArrayList<>(items.size());
        for (ShelfItem item : items) if (allowed(context, avoid, item)) kept.add(item);
        return kept;
    }

    static boolean allowed(Context context, Set<String> avoid, ShelfItem item) {
        return avoid.isEmpty() || !(Genres.film(item) || TrendingClient.TRAILERS.equals(item.source))
                || !ModeRanking.avoids(avoid, Genres.cached(context, item));
    }

    static List<ShelfItem> moodOrder(Context context, List<ShelfItem> items, DayPart mood) {
        if (mood == DayPart.NEUTRAL || items.size() < 2) return items;
        final Map<ShelfItem, Double> scores = new java.util.IdentityHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            ShelfItem item = items.get(i);
            scores.put(item, (items.size() - i) * moodWeight(context, mood, item));
        }
        List<ShelfItem> ordered = new ArrayList<>(items);
        Collections.sort(ordered, new java.util.Comparator<ShelfItem>() {
            @Override public int compare(ShelfItem a, ShelfItem b) { return Double.compare(scores.get(b), scores.get(a)); }
        });
        return ordered;
    }

    static double moodWeight(Context context, DayPart mood, ShelfItem item) {
        if (mood == DayPart.NEUTRAL) return 1;
        if (item.music()) return mood.withRuntime(mood.music(item.musicGenre), item.runtimeMinutes());
        if (Genres.film(item) || TrendingClient.TRAILERS.equals(item.source)) {
            int minutes = item.runtimeMinutes();
            if (minutes == 0 && mood == DayPart.WIND_DOWN) minutes = Genres.cachedRuntime(context, item);
            return mood.withRuntime(mood.film(Genres.cached(context, item)), minutes);
        }
        double weight = mood.interest(item.modeInterest);
        if (item.channelId != null) for (ModeCatalogue.Card card : ModeCatalogue.get(context).interestsFor(item.channelId))
            weight = Math.max(weight, mood.interest(card.id));
        return mood.withRuntime(weight, item.runtimeMinutes());
    }

    private static void append(List<ShelfItem> into, Set<String> seen, ShelfItem item) {
        if (into.size() < Feeds.MAX_LINKS && seen.add(HomeActivity.feedId(item))) into.add(item);
    }

    private static final class Batch {
        final String profile, mode, signature, key;
        final List<String> dock;
        final boolean started;
        final long checkedAt;
        final Map<String, List<ShelfItem>> results = new ConcurrentHashMap<>();
        boolean running;
        List<ShelfItem> uploads;
        final List<ModeCatalogue.Card> finders = new ArrayList<>(), limited = new ArrayList<>();
        final Map<String, Map<String, Integer>> durations = new ConcurrentHashMap<>();
        final Map<String, List<ShelfItem>> found = new ConcurrentHashMap<>();
        int finderTurn;

        Batch(String profile, String mode, String signature, String key, List<String> dock, boolean online, long now) {
            this.profile = profile;
            this.mode = mode;
            this.signature = signature;
            this.key = key;
            this.dock = new ArrayList<>(new java.util.LinkedHashSet<>(dock));
            started = running = online;
            checkedAt = now;
        }
    }
}
