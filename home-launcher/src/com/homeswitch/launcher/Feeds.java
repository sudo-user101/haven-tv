package com.homeswitch.launcher;

import com.homeswitch.ui.KindGlyph;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Background content for the home screen, plus the user's choices.
 * Lists are cached so the screen is instant at boot, then refreshed every 30 minutes.
 */
final class Feeds {

    interface Listener { void onFeedsChanged(); void onArtworkProgress(); void onModeTileChanged(String pkg); void onMusicDiscoveryChanged(); }

    static final String MIXED = "mixed", NONE = "none";
    static final String PREVIEW_AFTER = "after", PREVIEW_OFF = "off", PREVIEW_ALWAYS = "always";

    private static Feeds instance;
    static synchronized Feeds get(Context c) {
        if (instance == null) instance = new Feeds(c.getApplicationContext());
        return instance;
    }

    final PlexClient plex;
    final YouTubeClient youtube;
    final TrendingClient trending;
    final ContentCatalogue catalogue;
    private final SharedPreferences prefs;
    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile List<ShelfItem> plexItems = new ArrayList<>(), youtubeItems = new ArrayList<>();
    private volatile java.util.Map<String, List<ShelfItem>> trend = new java.util.HashMap<>();
    private volatile List<ShelfItem> trailers = new ArrayList<>();
    /** Streamed videos for "channel" providers (Netflix, Showmax, Xiaomi TV+, ...), by app package. */
    private final java.util.Map<String, List<ShelfItem>> provItems = new java.util.concurrent.ConcurrentHashMap<>();

    private static final class ChannelRefresh {
        String channelId;
        long checkedAt, failedAt;
        int failures;
    }

    private final java.util.Map<String, ChannelRefresh> channelRefreshes = new java.util.HashMap<>();

    /** Refresh service channels on the feed workers, serializing overlapping refresh rounds. */
    private synchronized int refreshProviders(int level) {
        int added = 0;
        Providers reg = Providers.get(appContext);
        android.content.pm.PackageManager pm = appContext.getPackageManager();
        String key = trending.key("youtube_api_key");
        for (String pkg : AppPrefs.dock(appContext)) {
            if (pkg.equals(AppPrefs.SETTINGS_TILE)) continue;
            try {
                Providers.Provider p = reg.forPackage(pkg);
                if (!reg.registered(pkg)) {
                    android.content.pm.ApplicationInfo app = pm.getApplicationInfo(pkg, 0);
                    String label = pm.getApplicationLabel(app).toString();
                    if (!Providers.isMediaApp(pm, app, label)) continue;
                    p = reg.discover(pkg, label, key);
                }
                if (p == null || !p.kind.equals("channel")) {
                    provItems.remove(pkg);
                    channelRefreshes.remove(pkg);
                    continue;
                }
                if (p.auto) {
                    added += refreshAutoChannel(pkg, p);
                } else {
                    List<ShelfItem> l = trending.fetchProvider(p, Math.min(MAX_LINKS, 30 + PER_ROUND * level));
                    if (!l.isEmpty()) {
                        added += catalogue.write(ContentCatalogue.APP + pkg, "", "", l);
                        provItems.put(pkg, l);
                    }
                }
            } catch (Exception e) {
                Log.w(PlexClient.TAG, "Provider refresh failed (" + e.getClass().getSimpleName() + ")");
            }
        }
        return added;
    }

    private int refreshAutoChannel(String pkg, Providers.Provider provider) {
        String id = provider.channels[0][0];
        ChannelRefresh refresh = channelRefreshes.get(pkg);
        if (refresh == null || !id.equals(refresh.channelId)) {
            refresh = new ChannelRefresh();
            refresh.channelId = id;
            channelRefreshes.put(pkg, refresh);
            provItems.remove(pkg);
        }
        long now = System.currentTimeMillis();
        if ((now >= refresh.checkedAt && now - refresh.checkedAt < 30 * 60_000L)
                || !Backoff.mayRetry(refresh.failedAt, refresh.failures, now)) return 0;
        List<ShelfItem> items = trending.fetchProvider(provider, 15);
        if (items.isEmpty()) {
            refresh.failedAt = now;
            refresh.failures++;
            return 0;
        }
        refresh.checkedAt = now;
        refresh.failures = 0;
        provItems.put(pkg, items);
        return catalogue.write(ContentCatalogue.APP + pkg, "", "", items);
    }

    private volatile List<ShelfItem> ytMore = new ArrayList<>();
    /** Each discovery round (every 10 min on the home screen) adds 20 links per app, up to 150 each. */
    static final int PER_ROUND = 20, MAX_LINKS = 150;
    /** Grows every 10 minutes you spend on the home screen; reset at midnight. */
    private volatile int discovery = 0;
    private final RefillGate refill = new RefillGate();

    /** Long session on the home screen: look further — more trailers, more channel videos, more creators. */
    void discoverMore() { discoverMore(null, null); }

    void discoverMore(final String profile, final String source) {
        if (!online() || !refill.start(android.os.SystemClock.elapsedRealtime())) return;
        final int level = discovery = Math.min(discovery + 1, MAX_LINKS / PER_ROUND);
        Workers.bulk(new Runnable() { @Override public void run() {
            int added = 0;
            try {
                if (ShelfItem.PLEX.equals(source) || ShelfItem.YOUTUBE.equals(source)) {
                    added += refreshPersonalSource(profile, source);
                    return;
                }
                List<ShelfItem> t = trending.fetchTrailers(Math.min(MAX_LINKS, 50 + PER_ROUND * level));
                added += catalogue.write(TrendingClient.TRAILERS, "", "", t);
                if (!t.isEmpty()) trailers = mergeRefreshed(t, trailers);
                added += refreshProviders(level);
                List<ShelfItem> y = trending.fetchCreators(Math.min(MAX_LINKS, 15 + PER_ROUND * level));
                added += catalogue.write(TrendingClient.TOP15, "", "", y);
                java.util.Set<String> have = new java.util.HashSet<>();
                List<ShelfItem> base = trend.get(TrendingClient.TOP15);
                if (base != null) for (ShelfItem i : base) have.add(i.youtubeId);
                List<ShelfItem> extra = new ArrayList<>();
                for (ShelfItem i : y) if (!have.contains(i.youtubeId)) extra.add(i);
                ytMore = extra;
                Log.i(PlexClient.TAG, "discovery level " + level + ": trailers=" + trailers.size() + " providers=" + provItems.size() + " yt+=" + extra.size());
            } catch (Throwable e) {
                Log.w(PlexClient.TAG, "discovery: " + e);
            } finally {
                refill.finish(android.os.SystemClock.elapsedRealtime(), added > 0);
                main.post(new Runnable() { @Override public void run() { if (listener != null) listener.onFeedsChanged(); } });
            }
        } });
    }
    private volatile long trailersAt;
    private volatile boolean trailersLoading;

    /** The midnight job (also runs later if the TV was offline or off at midnight). */
    void dailyRefresh() {
        if (!online() || dailyRunning) return;
        dailyRunning = true;
        discovery = 0;                                              // a fresh day starts from the top lists
        ytMore = new ArrayList<>();
        try {
            List<ShelfItem> t = trending.fetchTrailers();                 // brand-new trailer links
            catalogue.write(TrendingClient.TRAILERS, "", "", t);
            if (!t.isEmpty()) { trailers = t; trailersAt = System.currentTimeMillis(); }
            refreshProviders(0);                                          // and every service's own channel
            if (!refreshing && trending.refreshDaily()) loadTrending();   // new SABC + YouTube videos
        } catch (Throwable e) {
            Log.w(PlexClient.TAG, "daily refresh: " + e);
        } finally {
            dailyRunning = false;
            main.post(new Runnable() { @Override public void run() { if (listener != null) listener.onFeedsChanged(); } });
        }
    }

    private volatile boolean dailyRunning;

    /** Catch up on a missed midnight refresh (TV was off or offline). */
    void dailyCatchUp() {
        if (dailyRunning || !trending.dailyDue() || !online()) return;
        Workers.bulk(new Runnable() { @Override public void run() { dailyRefresh(); } });
    }

    /** Re-check the top 50 trailers every 3 hours while online (just a list — nothing downloaded). */
    private void refreshTrailers(boolean refreshDock) {
        final boolean trailersDue = System.currentTimeMillis() - trailersAt >= 3 * 3600_000L;
        if (trailersLoading || !online() || (!trailersDue && !refreshDock)) return;
        trailersLoading = true;
        Workers.bulk(new Runnable() { @Override public void run() {
            try {
                if (trailersDue) {
                    List<ShelfItem> t = trending.fetchTrailers();
                    catalogue.write(TrendingClient.TRAILERS, "", "", t);
                    if (!t.isEmpty()) { trailers = t; trailersAt = System.currentTimeMillis(); }
                }
                refreshProviders(discovery);
            } catch (Throwable e) {
                Log.w(PlexClient.TAG, "streams: " + e);
            } finally {
                trailersLoading = false;
                main.post(new Runnable() { @Override public void run() { if (listener != null) listener.onFeedsChanged(); } });
            }
        } });
    }

    private static List<ShelfItem> mergeRefreshed(List<ShelfItem> fresh, List<ShelfItem> previous) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        List<ShelfItem> merged = new ArrayList<>();
        for (List<ShelfItem> list : java.util.Arrays.asList(fresh, previous))
            for (ShelfItem item : list) {
                if (merged.size() == MAX_LINKS) return merged;
                if (ids.add(HomeActivity.feedId(item))) merged.add(item);
            }
        return merged;
    }

    private static List<ShelfItem> interleave(List<ShelfItem> a, List<ShelfItem> b) {
        List<ShelfItem> out = new ArrayList<>();
        a = a == null ? new ArrayList<ShelfItem>() : a;
        b = b == null ? new ArrayList<ShelfItem>() : b;
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            if (i < a.size()) out.add(a.get(i));
            if (i < b.size()) out.add(b.get(i));
        }
        return out;
    }
    private volatile Providers providers;
    private volatile boolean cacheReady;

    boolean cacheReady() { return cacheReady; }
    private Listener listener;
    private volatile boolean refreshing;
    private volatile long lastRefresh;

    private Feeds(Context c) {
        plex = new PlexClient(c);
        catalogue = new ContentCatalogue(c, plex);
        youtube = new YouTubeClient(c);
        trending = new TrendingClient(c);
        // While a download runs, pick up new pictures as they arrive (a few at a time).
        trending.setOnUpdate(new Runnable() { @Override public void run() {
            loadTrending();
            main.post(new Runnable() { @Override public void run() { if (listener != null) listener.onFeedsChanged(); } });
        } });
        trending.setOnProgress(new Runnable() { @Override public void run() {
            main.removeCallbacks(artworkProgress);
            main.post(artworkProgress);
        } });
        appContext = c;
        prefs = c.getSharedPreferences("home", Context.MODE_PRIVATE);
        Workers.IO.execute(new Runnable() { @Override public void run() {
            plexItems = load("plexItems");
            youtubeItems = load("youtubeItems");
            seedPrivateCatalogue(AppPrefs.currentId(c));
            loadTrending();
            providers = Providers.get(appContext);
            cacheReady = true;
            main.post(new Runnable() { @Override public void run() {
                watchNetwork();
                if (listener != null) listener.onFeedsChanged();
            } });
        } });
    }

    private final Runnable artworkProgress = new Runnable() {
        @Override public void run() { if (listener != null) listener.onArtworkProgress(); }
    };

    void musicDiscoveryChanged() { if (listener != null) listener.onMusicDiscoveryChanged(); }

    void modeTileChanged(String pkg) { if (listener != null) listener.onModeTileChanged(pkg); }

    void setListener(Listener l) { listener = l; }

    /** True when the TV has a working internet connection. */
    boolean online() {
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        android.net.NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        return nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    /** If a refresh was due while offline, run it the moment the connection returns. */
    private void watchNetwork() {
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return;
        cm.registerDefaultNetworkCallback(new android.net.ConnectivityManager.NetworkCallback() {
            private boolean validated;
            // Capabilities change constantly (e.g. Wi-Fi signal strength); act only when internet comes back.
            @Override public void onCapabilitiesChanged(android.net.Network n, android.net.NetworkCapabilities c) {
                boolean now = c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                if (now && !validated) {
                    Log.i(PlexClient.TAG, "internet is back; catching up on refreshes");
                    main.post(new Runnable() { @Override public void run() {
                        refresh(false);
                        dailyCatchUp();
                    } });
                }
                validated = now;
            }
            @Override public void onLost(android.net.Network n) { validated = false; }
        });
    }

    // ---- settings ----

    /** What a dock tile's background shows: youtube, plex, mixed or none. */
    /** Sources a tile can show, in the order Settings cycles through them. */
    static final String YT_ALL = "ytall";
    /** Default for every tile: whatever the app's provider says (YouTube creators, trailers, its own channel...). */
    static final String APP = "app";
    static final String[] SOURCES = {APP, TrendingClient.TOP15, TrendingClient.TRAILERS, TrendingClient.SABC,
            TrendingClient.POPULAR, MIXED, ShelfItem.PLEX, ShelfItem.YOUTUBE, NONE};

    String sourceFor(String pkg) {
        String def = pkg.equals("settings") ? NONE : APP;      // Settings: plain black
        return prefs.getString("src4:" + AppPrefs.profileKey(appContext) + pkg, def);
    }

    void setSourceFor(String pkg, String src) { prefs.edit().putString("src4:" + AppPrefs.profileKey(appContext) + pkg, src).apply(); }

    String previewMode() { return prefs.getString("preview" + AppPrefs.profileKey(appContext), PREVIEW_AFTER); }

    void setPreviewMode(String m) { prefs.edit().putString("preview" + AppPrefs.profileKey(appContext), m).apply(); }

    // ---- items ----

    boolean creatorSource(String pkg) {
        String src = sourceFor(pkg);
        if (APP.equals(src)) {
            Providers.Provider provider = Providers.get(appContext).forPackage(pkg);
            return provider != null && "creators".equals(provider.kind);
        }
        return TrendingClient.TOP15.equals(src) || ShelfItem.YOUTUBE.equals(src) || YT_ALL.equals(src);
    }

    final MusicFeeds music = new MusicFeeds();
    final YouTubeTile youtubeTile = new YouTubeTile();

    // Building a video tile's list runs the mode and YouTube-tile rules over every saved video (~0.6 s on the TV for
    // YouTube), so doing it on each dock focus made swiping lag. Lists are cached per (tile, profile, mode) until the
    // feeds change or a minute passes (the time-of-day mood). Music keeps only 15 s and is dropped on every music change.
    private static final long ITEMS_TTL_MS = 60_000, MUSIC_TTL_MS = 15_000;
    private final Map<String, List<ShelfItem>> itemsCache = new HashMap<>();
    private final Map<String, Long> itemsCachedAt = new HashMap<>();

    void invalidateItems() {
        itemsCache.clear();
        itemsCachedAt.clear();
    }

    void invalidateItems(String pkg) {
        if (pkg == null) {
            invalidateItems();
            return;
        }
        String prefix = pkg + '|';
        java.util.function.Predicate<String> belongsToTile = new java.util.function.Predicate<String>() {
            @Override public boolean test(String key) { return key.startsWith(prefix); }
        };
        itemsCache.keySet().removeIf(belongsToTile);
        itemsCachedAt.keySet().removeIf(belongsToTile);
    }

    boolean itemsCached(String pkg) {
        String profile = AppPrefs.currentId(appContext);
        Long at = itemsCachedAt.get(pkg + '|' + profile + '|' + ModePrefs.get(appContext, profile).active.id);
        return at != null && android.os.SystemClock.uptimeMillis() - at < ttl(pkg);
    }

    private static long ttl(String pkg) { return MusicRules.PACKAGE.equals(pkg) ? MUSIC_TTL_MS : ITEMS_TTL_MS; }

    List<ShelfItem> itemsFor(String pkg) {
        String profile = AppPrefs.currentId(appContext);
        String key = pkg + '|' + profile + '|' + ModePrefs.get(appContext, profile).active.id;
        long now = android.os.SystemClock.uptimeMillis();
        Long at = itemsCachedAt.get(key);
        List<ShelfItem> cached = itemsCache.get(key);
        if (cached == null || at == null || now - at >= ttl(pkg)) {
            cached = buildItems(pkg);
            itemsCache.put(key, cached);
            itemsCachedAt.put(key, now);
        }
        return new ArrayList<>(cached);
    }

    private List<ShelfItem> buildItems(String pkg) {
        if (MusicRules.PACKAGE.equals(pkg)) {
            if (NONE.equals(sourceFor(pkg))) return Collections.emptyList();
            String profile = AppPrefs.currentId(appContext);
            return musicItems(profile, ModePrefs.get(appContext, profile).active.id);
        }
        List<ShelfItem> normal = normalItemsFor(pkg);
        if (NONE.equals(sourceFor(pkg))) return normal;
        String profile = AppPrefs.currentId(appContext);
        String mode = ModePrefs.get(appContext, profile).active.id;
        ModeTastes tastes = ModePrefs.videoTastes(appContext, profile, mode);
        boolean nonDefault = !ViewingModes.DEFAULT.equals(mode);
        boolean creators = creatorSource(pkg);
        if (creators && (nonDefault || !tastes.interests.isEmpty())
                && java.util.Collections.disjoint(tastes.interests, java.util.Arrays.asList("tech", "technology", "deep-tech"))) {
            java.util.Set<String> blocked = ModeCatalogue.get(appContext).deepTech;
            List<ShelfItem> kept = new ArrayList<>();
            for (ShelfItem item : normal)
                if (!ModeVideoPolicy.deepTech(item.channelId, item.title, blocked)) kept.add(item);
            normal = kept;
        }
        int modeRun = creators && nonDefault && !tastes.interests.isEmpty() ? 4 : 1;
        List<ShelfItem> allowed = ModeEffects.withoutAvoided(appContext, tastes.avoid,
                ModeEffects.itemsFor(profile, pkg, normal, modeRun));
        if (YouTubeTileRules.PACKAGE.equals(pkg)) allowed = youtubeTile.items(appContext, profile, mode, tastes, allowed);
        return ModeEffects.moodOrder(appContext, allowed, ModePrefs.mood(appContext, profile, mode, tastes,
                System.currentTimeMillis()));
    }

    List<ShelfItem> musicItems(String profile, String mode) {
        List<ShelfItem> pool = music.items(profile, mode);
        if (ViewingModes.DEFAULT.equals(mode)) return pool;
        DayPart mood = ModePrefs.mood(appContext, profile, mode, ModePrefs.tastes(appContext, profile, mode),
                System.currentTimeMillis());
        return ModeEffects.moodOrder(appContext, pool, mood);
    }

    private List<ShelfItem> normalItemsFor(String pkg) {
        String src = sourceFor(pkg);
        if (src.equals(NONE)) return Collections.emptyList();
        if (src.equals(APP)) {
            Providers registry = providers;
            Providers.Provider p = registry == null ? null : registry.forPackage(pkg);
            if (p == null) return Collections.emptyList();          // unknown app: calm colour wash
            switch (p.kind) {
                case "creators": src = TrendingClient.TOP15; break;
                case "trailers": src = TrendingClient.TRAILERS; break;
                case "shows": src = TrendingClient.SABC; break;
                default: {                                          // the service's own YouTube channel
                    List<ShelfItem> mine = provItems.get(pkg);
                    if (p.auto && (mine == null || mine.isEmpty())) return Collections.emptyList();
                    if (!online() || mine == null || mine.isEmpty()) {
                        List<ShelfItem> pop = trend.get(TrendingClient.POPULAR);
                        return pop == null ? Collections.<ShelfItem>emptyList() : pop;   // offline: saved artwork
                    }
                    if (!p.mixTrailers || trailers.isEmpty()) return mine;
                    List<ShelfItem> tr = new ArrayList<>(trailers);
                    Collections.reverse(tr);                        // far end of the list, so it never mirrors Plex
                    return interleave(mine, tr);
                }
            }
        }
        if (src.equals(TrendingClient.TOP15) && online() && !ytMore.isEmpty()) {
            List<ShelfItem> all = new ArrayList<>(trend.get(TrendingClient.TOP15) == null ? new ArrayList<ShelfItem>() : trend.get(TrendingClient.TOP15));
            all.addAll(ytMore);                                     // found during a long session
            return all;
        }
        // Trailers stream, so they only show while online; offline the saved popular titles stand in.
        if (src.equals(TrendingClient.TRAILERS)) {
            List<ShelfItem> t = trailers;
            if (online() && !t.isEmpty()) return t;
            src = TrendingClient.POPULAR;
        }
        List<ShelfItem> chosen = src.equals(ShelfItem.PLEX) ? plexItems : src.equals(ShelfItem.YOUTUBE) ? youtubeItems
                : src.equals(YT_ALL) ? interleave(trend.get(TrendingClient.FEATURED), trend.get(TrendingClient.CREATORS))
                : trend.containsKey(src) ? trend.get(src) : null;
        if (chosen != null && !chosen.isEmpty()) return chosen;
        // Chosen source is empty (no key / not signed in): show everything that is available instead.
        // Everything: take turns from each list that has content.
        List<List<ShelfItem>> lists = new ArrayList<>();
        for (List<ShelfItem> l : java.util.Arrays.asList(trend.get(TrendingClient.POPULAR), trend.get(TrendingClient.FEATURED),
                trend.get(TrendingClient.CREATORS), trend.get(TrendingClient.MOVIES), trend.get(TrendingClient.SABC),
                trend.get(TrendingClient.YOUTUBE), trend.get(TrendingClient.TV), trend.get(TrendingClient.MITV),
                plexItems, youtubeItems)) if (l != null && !l.isEmpty()) lists.add(l);
        List<ShelfItem> mix = new ArrayList<>();
        for (int i = 0; ; i++) {
            boolean any = false;
            for (List<ShelfItem> l : lists) if (i < l.size()) { mix.add(l.get(i)); any = true; }
            if (!any) break;
        }
        return mix;
    }

    /** Refreshes in the background if the content is older than 30 minutes (or if forced). */
    void refresh(boolean force) {
        String profile = AppPrefs.currentId(appContext);
        ModeEffects.sync(appContext, this, profile, ModePrefs.get(appContext, profile).active.id);
        refreshTrailers(force);
        if (refreshing || !online()) return;   // offline: the network callback retries later
        if (!force && !trending.due() && System.currentTimeMillis() - lastRefresh < 30 * 60_000L) return;
        refreshing = true;
        Workers.bulk(new Runnable() {
            @Override public void run() {
                try {
                    // A failed or empty fetch never replaces what is cached: the screen keeps its last good content.
                    refreshPersonalSource(profile, ShelfItem.PLEX);
                    refreshPersonalSource(profile, ShelfItem.YOUTUBE);
                    // Weekly: a fresh set of trending artwork (the old set is deleted once the new one is in).
                    // trending.due() includes the retry backoff after a failed attempt.
                    if (force || trending.due()) { if (trending.refresh()) loadTrending(); }
                    lastRefresh = System.currentTimeMillis();
                } catch (Throwable e) {
                    Log.e(PlexClient.TAG, "feeds refresh failed", e);
                    lastRefresh = System.currentTimeMillis();          // don't retry immediately
                } finally {
                    refreshing = false;
                    main.post(new Runnable() { @Override public void run() { if (listener != null) listener.onFeedsChanged(); } });
                }
            }
        });
    }

    private int refreshPersonalSource(String profile, String source) {
        boolean nativeSource = ShelfItem.PLEX.equals(source);
        if (nativeSource ? !plex.signedIn() : !youtube.signedIn()) {
            if (nativeSource) plexItems = new ArrayList<>();
            else youtubeItems = new ArrayList<>();
            return 0;
        }
        try {
            List<ShelfItem> found = nativeSource ? plex.fetchItems(16) : youtube.fetchItems(16);
            if (found.isEmpty()) return 0;
            if (nativeSource) plexItems = found;
            else youtubeItems = found;
            save(nativeSource ? "plexItems" : "youtubeItems", found);
            return catalogue.write(source, profile, "", found);
        } catch (Exception error) {
            Log.w(PlexClient.TAG, source + " refresh failed, keeping cached content", error);
            return 0;
        }
    }

    java.util.Map<String, String> cachedShowTitles() {
        java.util.List<List<ShelfItem>> lists = new ArrayList<>(trend.values());
        lists.add(plexItems);
        lists.addAll(provItems.values());
        java.util.Map<String, String> titles = new java.util.HashMap<>();
        for (List<ShelfItem> list : lists) {
            for (ShelfItem item : list) {
                if (KindGlyph.TV.equals(item.kind()) && item.title != null)
                    titles.put(HomeActivity.feedId(item), item.title);
            }
        }
        return titles;
    }

    private void loadTrending() {
        java.util.Map<String, List<ShelfItem>> t = new java.util.HashMap<>();
        for (String l : TrendingClient.LISTS) {
            List<ShelfItem> items = trending.items(l);
            t.put(l, items);
            catalogue.write(l, "", "", items);
        }
        trend = t;
    }

    private void seedPrivateCatalogue(String profile) {
        if (plex.signedIn()) catalogue.write(ShelfItem.PLEX, profile, "", plexItems);
        if (youtube.signedIn()) catalogue.write(ShelfItem.YOUTUBE, profile, "", youtubeItems);
    }

    java.util.Set<String> catalogueRoutes(String pkg, String src) {
        java.util.Set<String> routes = new java.util.LinkedHashSet<>();
        if (NONE.equals(src)) return routes;
        if (MusicRules.PACKAGE.equals(pkg)) {
            routes.add(ContentCatalogue.MUSIC);
            return routes;
        }
        routes.add(ContentCatalogue.MODE + pkg + ":" + src);
        if (APP.equals(src)) {
            Providers.Provider provider = Providers.get(appContext).forPackage(pkg);
            if (provider == null) return Collections.emptySet();
            switch (provider.kind) {
                case "creators": src = TrendingClient.TOP15; break;
                case "trailers": src = TrendingClient.TRAILERS; break;
                case "shows": src = TrendingClient.SABC; break;
                default:
                    routes.add(ContentCatalogue.APP + pkg);
                    if (provider.mixTrailers) routes.add(TrendingClient.TRAILERS);
                    return routes;
            }
        }
        if (MIXED.equals(src)) routes.addAll(java.util.Arrays.asList(TrendingClient.LISTS));
        else if (YT_ALL.equals(src)) {
            routes.add(TrendingClient.FEATURED);
            routes.add(TrendingClient.CREATORS);
        } else if (ShelfItem.PLEX.equals(src) ? plex.signedIn()
                : !ShelfItem.YOUTUBE.equals(src) || youtube.signedIn()) routes.add(src);
        return routes;
    }

    private List<ShelfItem> load(String key) {
        List<ShelfItem> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) {
                try { out.add(ShelfItem.fromJson(a.getJSONObject(i))); }
                catch (Exception error) { JsonItems.skip("shelf cache", i); }
            }
        } catch (Exception e) {
            Log.w(PlexClient.TAG, "cached " + key + " unreadable: " + e.getMessage());
        }
        return out;
    }

    private void save(String key, List<ShelfItem> items) {
        try {
            JSONArray a = new JSONArray();
            for (ShelfItem i : items) a.put(i.toJson());
            prefs.edit().putString(key, a.toString()).apply();
        } catch (Exception e) {
            Log.w(PlexClient.TAG, "could not cache " + key + ": " + e.getMessage());
        }
    }
}
