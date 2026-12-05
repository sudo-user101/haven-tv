package com.homeswitch.launcher;

import com.homeswitch.ui.KindGlyph;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Trending artwork for the home screen, refreshed once a week:
 *  - TMDB trending movies and TV shows (HD backdrops, title logos, trailers)
 *  - YouTube's most popular videos in South Africa
 *
 * Each refresh downloads a complete new set into its own folder, switches to it, and
 * only then deletes the previous set — a failed download never leaves the screen empty.
 * Keys come from keys.json in the app's external files folder (never from the code):
 *   {"tmdb_api_key": "...", "youtube_api_key": "..."}
 */
final class TrendingClient {

    static final String TAG = "HomeLauncher";
    static final long INTERVAL_MS = 7L * 24 * 3600 * 1000;   // weekly
    static final String MOVIES = "movies", TV = "tv", YOUTUBE = "yttrend";
    static final String SABC = "sabc", MITV = "mitv", CREATORS = "creators", FEATURED = "featured", POPULAR = "popular", TOP15 = "yttop";
    static final String[] LISTS = {MOVIES, TV, YOUTUBE, SABC, MITV, CREATORS, FEATURED, POPULAR, TOP15};
    private static final int POPULAR_MAX = 50;         // offline artwork kept on the TV (was 300)
    private static final int PER_LIST = 12;
    private static final String REGION = "ZA";

    private final Context ctx;
    private final SharedPreferences p;
    private static final long DISK_CAP = ArtworkStorage.TRENDING_CAP;
    private final File root;

    TrendingClient(Context c) {
        ctx = c;
        p = c.getSharedPreferences("trending", Context.MODE_PRIVATE);
        root = new File(c.getApplicationInfo().dataDir, "files/trending");
    }

    // ---- keys & schedule -----------------------------------------------------------------

    static final String[] TITLE_KEYS = {"tmdb_api_key", Ratings.KEY, "trakt_api_key", "tvdb_api_key", "tvdb_pin", "simkl_api_key"};

    /** Keys typed into Settings → Accounts (stored privately on the TV). */
    void setKey(String name, String value) {
        SharedPreferences.Editor edit = p.edit().putString("key:" + name, value == null ? "" : value.trim());
        if (java.util.Arrays.asList(TITLE_KEYS).contains(name))
            edit.putLong("ratingsRevision", ratingsRevision() + 1);
        edit.apply();
    }

    long ratingsRevision() { return p.getLong("ratingsRevision", 0); }

    String key(String name) { return keys().optString(name); }

    java.util.Map<String, String> titleKeys() {
        JSONObject keys = keys();
        java.util.Map<String, String> out = new java.util.HashMap<>();
        for (String key : TITLE_KEYS) out.put(key, keys.optString(key));
        return out;
    }

    private JSONObject keys() {
        JSONObject k = fileKeys();
        try {
            List<String> names = new ArrayList<>(java.util.Arrays.asList(TITLE_KEYS));
            names.add("youtube_api_key");
            for (String n : names) {
                String v = p.getString("key:" + n, "");
                if (!v.isEmpty()) k.put(n, v);
            }
        } catch (Exception e) { Log.w(TAG, "API keys unreadable: " + e.getMessage()); }
        return k;
    }

    private JSONObject fileKeys() {
        try {
            File f = new File(ctx.getExternalFilesDir(null), "keys.json");
            if (!f.exists()) return new JSONObject();
            return new JSONObject(new String(Net.readAll(new FileInputStream(f)), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    boolean hasTmdb() { return !keys().optString("tmdb_api_key").isEmpty(); }

    boolean hasYouTube() { return !keys().optString("youtube_api_key").isEmpty(); }

    /** Bump when the set of lists changes, so the next start downloads the new ones straight away. */
    private static final int SCHEMA = 3;

    boolean dailyDue() {
        long now = System.currentTimeMillis();
        return now - p.getLong("lastDaily", 0) > 24 * 3600_000L
                && Backoff.mayRetry(p.getLong("dailyFailAt", 0), p.getInt("dailyFails", 0), now);
    }

    /** Weekly set due — but after a failed attempt, wait (5 min doubling to 6 h) before trying again. */
    boolean due() {
        long now = System.currentTimeMillis();
        boolean scheduled = p.getInt("schema", 0) < SCHEMA || now - p.getLong("lastRun", 0) > INTERVAL_MS;
        return scheduled && Backoff.mayRetry(p.getLong("failAt", 0), p.getInt("fails", 0), now);
    }

    /** Records the outcome of a refresh for the backoff above. */
    private void outcome(boolean weekly, boolean ok) {
        String fails = weekly ? "fails" : "dailyFails", at = weekly ? "failAt" : "dailyFailAt";
        if (ok) {
            p.edit().remove(fails).remove(at).apply();
        } else {
            int n = p.getInt(fails, 0) + 1;
            p.edit().putInt(fails, n).putLong(at, System.currentTimeMillis()).apply();
            Log.w(TAG, (weekly ? "weekly" : "daily") + " refresh incomplete (attempt " + n + "); next try in "
                    + Backoff.delayAfter(n) / 60_000 + " min. Cached artwork stays in place.");
        }
    }

    // ---- progress (shown in Settings and as a small pill on the home screen) -------------
    private volatile boolean running;
    private volatile long artworkFinished;

    long artworkFinished() { return artworkFinished; }
    private volatile int done, total;
    private Runnable onUpdate, onProgress;

    void setOnProgress(Runnable r) { onProgress = r; }

    private void progressChanged() { if (onProgress != null) onProgress.run(); }


    void setOnUpdate(Runnable r) { onUpdate = r; }

    /** {done, total} while a download is running, otherwise null. */
    int[] progress() { return running ? new int[]{done, Math.max(total, done)} : null; }

    String status() {
        int[] pr = progress();
        if (pr != null) return "Downloading " + pr[0] + " of " + pr[1];
        long last = p.getLong("lastRun", 0);
        if (last == 0) return "Waiting for internet";
        long days = Math.max(0, (last + INTERVAL_MS - System.currentTimeMillis()) / (24 * 3600 * 1000L));
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(last)) + " · next in " + days + (days == 1 ? " day" : " days");
    }

    List<ShelfItem> items(String list) {
        List<ShelfItem> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString(list, "[]"));
            for (int i = 0; i < a.length(); i++) {
                try {
                    ShelfItem it = ShelfItem.fromJson(a.getJSONObject(i));
                    if (it.imageUrl != null && new File(it.imageUrl).exists()) out.add(it);
                } catch (org.json.JSONException error) {
                    JsonItems.skip("trending cache", i);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "cached list " + list + " unreadable: " + e.getMessage());
        }
        return out;
    }

    // ---- refresh -------------------------------------------------------------------------

    /**
     * Downloads this week's set gradually: each new picture goes live as soon as it's saved,
     * and one random old picture from the same list is deleted in its place. Progress is
     * saved after every picture, so an interrupted download resumes where it stopped.
     * Returns true when the whole week's set is in.
     */
    boolean refresh() {
        if (Net.offline() || ArtworkStorage.low(root)) return false;
        JSONObject k = keys();
        String tmdb = k.optString("tmdb_api_key"), yt = k.optString("youtube_api_key");
        File set = new File(root, "live");
        set.mkdirs();
        running = true;
        done = 0;
        total = (tmdb.isEmpty() ? POPULAR_MAX : POPULAR_MAX + 2 * PER_LIST) + 15 + 1;
        progressChanged();
        try {
            // Quick, small tiles first so they fill in within a minute; the big Plex list last.
            sabc(set);                                                   // SABC+: Generations
            if (yt.isEmpty()) topOfWeek(set);                            // YouTube: top 15 this week
            else for (ShelfItem it : first(retag(youtube(yt, set), TOP15), 15)) added(TOP15, it);
            List<ShelfItem> tv;
            List<JSONObject> ranked = null;
            if (!tmdb.isEmpty()) {
                tv = tmdb(tmdb, "tv", set);
            } else {
                ranked = tvmazeRanked();
                tv = retag(tvmazeItems(ranked, PER_LIST, set), TV);      // top shows (files reused below)
            }
            for (ShelfItem it : tv) added(TV, it);
            for (ShelfItem it : retag(first(tv, 4), MITV)) added(MITV, it);   // Mi TV+: top 4
            if (!tmdb.isEmpty()) {                                       // Plex: up to POPULAR_MAX (50) popular titles
                tmdb(tmdb, "movie", set);
                tmdbPopular(tmdb, set);
            } else {
                tvmazeItems(ranked, POPULAR_MAX, set);
            }
        } catch (Exception e) {
            Log.w(TAG, "trending: " + e);
        } finally {
            running = false;
            progressChanged();
        }
        boolean ok = finish();
        outcome(true, ok);
        if (ok) { artworkFinished = android.os.SystemClock.uptimeMillis(); progressChanged(); }
        return ok;
    }

    /**
     * Nightly: fresh video links for the streaming tiles (SABC top 10, YouTube top 15), swapped in
     * one by one like the weekly set. Doesn't touch the big weekly offline set.
     */
    boolean refreshDaily() {
        if (Net.offline() || ArtworkStorage.low(root)) return false;
        String yt = keys().optString("youtube_api_key");
        File set = new File(root, "live");
        set.mkdirs();
        running = true;
        done = 0;
        total = 35;
        progressChanged();
        try {
            sabc(set);
            if (yt.isEmpty()) topOfWeek(set);
            else for (ShelfItem it : first(retag(youtube(yt, set), TOP15), 15)) added(TOP15, it);
        } catch (Throwable e) {
            Log.w(TAG, "daily: " + e);
        } finally {
            running = false;
            progressChanged();
        }
        boolean ok = finish(false);
        outcome(false, ok);
        if (ok) { artworkFinished = android.os.SystemClock.uptimeMillis(); progressChanged(); }
        return ok;
    }

    private final Object swapLock = new Object();
    private final java.util.Random rnd = new java.util.Random();

    /** One new picture is in: show it, and delete one random old picture from the same list. */
    private void added(String list, ShelfItem it) {
        synchronized (swapLock) {
            try {
                JSONArray live = new JSONArray(p.getString(list, "[]"));
                java.util.Set<String> fresh = new java.util.HashSet<>(p.getStringSet("fresh:" + list, new java.util.HashSet<String>()));
                for (int i = 0; i < live.length(); i++) {
                    JSONObject cached = JsonItems.object(live, i, "trending cache");
                    if (cached != null && it.imageUrl.equals(cached.optString("imageUrl"))) { done++; progressChanged(); return; }   // already have it
                }
                live.put(it.toJson());
                fresh.add(it.imageUrl);
                List<Integer> old = new ArrayList<>();
                for (int i = 0; i < live.length(); i++) {
                    JSONObject cached = live.optJSONObject(i);
                    if (cached != null && !fresh.contains(cached.optString("imageUrl"))) old.add(i);
                }
                String gone = null;
                if (!old.isEmpty()) {
                    int r = old.get(rnd.nextInt(old.size()));
                    gone = live.getJSONObject(r).optString("imageUrl");
                    live.remove(r);
                }
                p.edit().putString(list, live.toString()).putStringSet("fresh:" + list, fresh).commit();
                if (gone != null) deleteIfUnused(gone);
                done++;
                progressChanged();
            } catch (Exception e) { Log.w(TAG, "artwork swap for " + list + " failed: " + e.getMessage()); }
        }
        if (done % 5 == 0 && onUpdate != null) onUpdate.run();
    }

    /** Deletes an old picture's file, unless another tile's list still uses it. */
    private void deleteIfUnused(String path) {
        for (String l : LISTS) if (p.getString(l, "").contains(path)) return;
        new File(path).delete();
    }

    /** End of a cycle: clear any old pictures that weren't swapped out, and note the date. */
    private boolean finish() { return finish(true); }

    private boolean finish(boolean weekly) {
        if (Net.offline() || ArtworkStorage.low(root)) return false;
        synchronized (swapLock) {
            int freshTotal = 0;
            for (String l : LISTS) freshTotal += p.getStringSet("fresh:" + l, new java.util.HashSet<String>()).size();
            if (freshTotal < (weekly ? 6 : 1)) {
                Log.w(TAG, "trending: incomplete (" + freshTotal + " new), will resume next time");
                return false;
            }
            List<String> removed = new ArrayList<>();
            SharedPreferences.Editor ed = p.edit();
            StringBuilder sb = new StringBuilder("trending:");
            for (String l : LISTS) {
                java.util.Set<String> fresh = p.getStringSet("fresh:" + l, new java.util.HashSet<String>());
                try {
                    JSONArray live = new JSONArray(p.getString(l, "[]")), keep = new JSONArray();
                    for (int i = 0; i < live.length(); i++) {
                        JSONObject cached = JsonItems.object(live, i, "trending cache");
                        if (cached == null) continue;
                        String url = cached.optString("imageUrl");
                        if (fresh.isEmpty() || fresh.contains(url)) keep.put(cached); else removed.add(url);
                    }
                    ed.putString(l, keep.toString());
                    sb.append(' ').append(l).append('=').append(keep.length());
                } catch (Exception e) { Log.w(TAG, "finishing list " + l + " failed: " + e.getMessage()); }
                ed.remove("fresh:" + l);
            }
            if (weekly) ed.putLong("lastRun", System.currentTimeMillis()).putInt("schema", SCHEMA);
            else ed.putLong("lastDaily", System.currentTimeMillis());
            ed.commit();
            for (String url : removed) deleteIfUnused(url);
            File[] dirs = root.listFiles();                    // folders from the old one-shot sets
            if (dirs != null) for (File d : dirs) if (!d.getName().equals("live")) {
                File[] kids = d.listFiles();
                boolean used = false;
                if (kids != null) for (File f : kids) for (String l : LISTS) if (p.getString(l, "").contains(f.getPath())) used = true;
                if (!used) delete(d);
            }
            Log.i(TAG, sb.toString());
            if (onUpdate != null) onUpdate.run();
            return true;
        }
    }

    private static List<ShelfItem> first(List<ShelfItem> l, int n) { return new ArrayList<>(l.subList(0, Math.min(n, l.size()))); }

    private static List<ShelfItem> retag(List<ShelfItem> l, String source) {
        List<ShelfItem> out = new ArrayList<>();
        for (ShelfItem i : l) { try { ShelfItem c = ShelfItem.fromJson(i.toJson()); c.source = source; out.add(c); } catch (Exception e) { Log.d(TAG, "retag skipped an item: " + e.getMessage()); } }
        return out;
    }

    /** TMDB popular movies and shows, alternating, up to POPULAR_MAX. */
    private List<ShelfItem> tmdbPopular(String key, File set) {
        List<ShelfItem> out = new ArrayList<>();
        List<JSONObject> movies = new ArrayList<>(), shows = new ArrayList<>();
        for (int page = 1; page <= 8; page++) {
            try {
                JSONArray m = new JSONObject(Net.get("https://api.themoviedb.org/3/movie/popular?language=en-US&page=" + page + "&api_key=" + key, null)).getJSONArray("results");
                addObjects(m, movies, "TMDB movie");
                JSONArray t = new JSONObject(Net.get("https://api.themoviedb.org/3/tv/popular?language=en-US&page=" + page + "&api_key=" + key, null)).getJSONArray("results");
                addObjects(t, shows, "TMDB show");
            } catch (Exception e) { Log.d(TAG, "TMDB popular page " + page + ": " + e.getMessage()); }
        }
        for (int i = 0; out.size() < POPULAR_MAX && (i < movies.size() || i < shows.size()); i++) {
            for (JSONObject m : new JSONObject[]{i < movies.size() ? movies.get(i) : null, i < shows.size() ? shows.get(i) : null}) {
                if (m == null || out.size() >= POPULAR_MAX) continue;
                String backdrop = m.optString("backdrop_path", "");
                if (backdrop.isEmpty() || backdrop.equals("null")) continue;
                boolean movie = m.has("title");
                File img = new File(set, "pop_" + (movie ? "m" : "t") + m.optLong("id") + ".jpg");
                if (!img.exists() && !saveHd("https://image.tmdb.org/t/p/original" + backdrop, img)) continue;
                ShelfItem it = new ShelfItem();
                it.source = POPULAR;
                it.title = movie ? m.optString("title") : m.optString("name");
                String date = movie ? m.optString("release_date") : m.optString("first_air_date");
                it.subtitle = (movie ? "Popular Movie" : "Popular Show") + (date.length() >= 4 ? " · " + date.substring(0, 4) : "");
                it.imageUrl = img.getPath();
                out.add(it);
            added(it.source, it);
            }
        }
        return out;
    }

    /**
     * SABC+: the top 10 SABC shows right now, worked out from SABC's own YouTube channels —
     * recent uploads grouped by show and ranked by total views. Each show keeps up to two
     * HD thumbnails on the TV (offline-ready, 1280×720 only — anything smaller is skipped)
     * and streams the video itself as the preview.
     */
    private List<ShelfItem> sabc(File set) {
        final java.util.Map<String, Object[]> shows = new java.util.LinkedHashMap<>();   // key -> {name, views, channel, List<Object[]{views,id,title}>}
        java.util.regex.Pattern entry = java.util.regex.Pattern.compile("<entry>(.*?)</entry>", java.util.regex.Pattern.DOTALL);
        for (String[] ch : Providers.get(ctx).channels("shows")) {
            try {
                String xml = Net.get("https://www.youtube.com/feeds/videos.xml?channel_id=" + ch[0], null);
                java.util.regex.Matcher e = entry.matcher(xml);
                while (e.find()) {
                    String b = e.group(1);
                    if (b.contains("/shorts/")) continue;
                    String title = between(b, "<title>", "</title>");
                    String id = between(b, "<yt:videoId>", "</yt:videoId>");
                    String views = between(b, "views=\"", "\"");
                    if (title == null || id == null) continue;
                    title = android.text.Html.fromHtml(title).toString();
                    String name = showName(title);
                    if (name == null) continue;
                    long v = views == null ? 0 : Long.parseLong(views);
                    Object[] g = shows.get(name.toLowerCase(java.util.Locale.US));
                    if (g == null) {
                        g = new Object[]{name, 0L, ch[1], new ArrayList<Object[]>()};
                        shows.put(name.toLowerCase(java.util.Locale.US), g);
                    }
                    g[1] = (Long) g[1] + v;
                    String published = between(b, "<published>", "</published>");
                    long date = 0;
                    if (published != null) try { date = java.time.Instant.parse(published).toEpochMilli(); }
                    catch (java.time.format.DateTimeParseException ex) { /* No publication date. */ }
                    ((List<Object[]>) g[3]).add(new Object[]{v, id, title, ch[0], date, trailerDescription(b)});
                }
            } catch (Exception ex) {
                Log.w(TAG, "sabc feed " + ch[1] + ": " + ex.getMessage());
            }
        }
        List<Object[]> ranked = new ArrayList<>(shows.values());
        java.util.Collections.sort(ranked, new java.util.Comparator<Object[]>() {
            @Override public int compare(Object[] a, Object[] b) { return Long.compare((Long) b[1], (Long) a[1]); }
        });
        List<ShelfItem> out = new ArrayList<>();
        int rank = 0;
        for (Object[] g : ranked) {
            if (rank >= 10) break;
            List<Object[]> vids = (List<Object[]>) g[3];
            java.util.Collections.sort(vids, new java.util.Comparator<Object[]>() {
                @Override public int compare(Object[] a, Object[] b) { return Long.compare((Long) b[0], (Long) a[0]); }
            });
            // The preview plays the show's own promo/teaser/trailer in full (episodes aren't trailers):
            // from SABC's feed if there is one, otherwise the top YouTube result for "<show> SABC trailer".
            String promo = null;
            Object[] promoVideo = null;
            for (Object[] v : vids) if (isTrailer(((String) v[2]).toLowerCase(java.util.Locale.US))) {
                promo = (String) v[1];
                promoVideo = v;
                break;
            }
            if (promo == null) promo = searchFirst(g[0] + " SABC trailer");
            int kept = 0;
            for (Object[] v : vids) {
                if (kept >= 2) break;
                String id = (String) v[1];
                File img = new File(set, "sabc_yt_" + id + ".jpg");
                // HD only: YouTube's full 1280×720 thumbnail, or nothing.
                if (!img.exists() && !saveHd("https://i.ytimg.com/vi/" + id + "/maxresdefault.jpg", img, 1280)) continue;
                ShelfItem it = new ShelfItem();
                it.source = SABC;
                it.title = (String) g[0];
                it.subtitle = "#" + (rank + 1) + " on SABC · " + g[2] + " · " + v[2];
                it.imageUrl = img.getPath();
                it.youtubeId = promo != null ? promo : id;
                Object[] preview = promo == null ? v : promoVideo;
                if (preview != null) {
                    it.channelId = (String) preview[3];
                    it.views = (Long) preview[0];
                    it.published = (Long) preview[4];
                    it.trailerTitle = (String) preview[2];
                    it.trailerDescription = (String) preview[5];
                }
                it.kind = KindGlyph.TV;
                it.openUri = "https://www.youtube.com/watch?v=" + id;
                it.openPackage = "com.google.android.youtube.tv";
                out.add(it);
                added(it.source, it);
                kept++;
            }
            if (kept > 0) rank++;
        }
        Log.i(TAG, "sabc: top " + rank + " shows, " + out.size() + " HD pictures");
        return out;
    }

    /** "UZALO 186 -190" -> "Uzalo", "Skeem Saam Promo 12 NOV 26" -> "Skeem Saam"; null for non-shows. */
    static String showName(String t) {
        String s = t.replaceAll("#\\S+", " ");
        s = s.split("\\s[|–—-]\\s")[0];
        s = s.replaceAll("(?i)\\b(S\\d+\\s*)?Eps?\\.?\\s*\\d+.*$", "");
        s = s.replaceAll("(?i)\\bSeason\\s*\\d+.*$", "");
        s = s.replaceAll("(?i)\\b\\d{1,3}\\s*-\\s*\\d{1,3}\\b.*$", "");
        s = s.replaceAll("(?i)\\b\\d{1,2}\\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\s+\\d{2,4}.*$", "");
        s = s.replaceAll("(?i)\\b(promo|teaser|trailer|preview|recap|on sabc ?\\d|movie|official|announcement)\\b.*$", "");
        s = s.replaceAll("\\s+\\d+\\s*$", "").replaceAll("[\\s:,.\\-]+$", "").trim();
        if (s.length() < 3) return null;
        String low = s.toLowerCase(java.util.Locale.US);
        // Events, sport, news and channel promos aren't shows.
        for (String bad : new String[]{"sabc", " vs ", "match", "foundation", "day of prayer", "afcon", "news", "road to literacy", "election", "budget"}) {
            if (low.contains(bad.trim()) && (bad.startsWith(" ") ? low.contains(bad) : true)) return null;
        }
        if (s.equals(s.toUpperCase(java.util.Locale.US))) {          // SHOUTED titles -> Title Case
            StringBuilder sb = new StringBuilder();
            for (String w : low.split(" ")) if (!w.isEmpty()) sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');
            s = sb.toString().trim();
        }
        if (low.equals("generations")) s = "Generations: The Legacy";
        return s;
    }

    /**
     * Keyless "top 15 this week": read every creator's public feed (each lists views),
     * keep videos from the last 7 days (widening to 30 if needed), take the 15 most viewed,
     * and download only those 15 thumbnails.
     */
    private List<ShelfItem> topOfWeek(File set) {
        final List<Object[]> found = java.util.Collections.synchronizedList(new ArrayList<Object[]>()); // {id,title,channel,published,views}
        final java.util.regex.Pattern entry = java.util.regex.Pattern.compile("<entry>(.*?)</entry>", java.util.regex.Pattern.DOTALL);
        for (final String[] c : Providers.get(ctx).channels("creators")) {
            try {
                String xml = Net.get("https://www.youtube.com/feeds/videos.xml?channel_id=" + c[0], null);
                java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
                iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                java.util.regex.Matcher e = entry.matcher(xml);
                while (e.find()) {
                    String b = e.group(1);
                    if (b.contains("/shorts/")) continue;
                    String id = between(b, "<yt:videoId>", "</yt:videoId>");
                    String title = between(b, "<title>", "</title>");
                    String pub = between(b, "<published>", "</published>");
                    String views = between(b, "views=\"", "\"");
                    if (id == null || title == null || pub == null) continue;
                    try {
                        found.add(new Object[]{id, android.text.Html.fromHtml(title).toString(), c[1],
                                iso.parse(pub.substring(0, 19)).getTime(), views == null ? 0L : Long.parseLong(views), c[0]});
                    } catch (java.text.ParseException | RuntimeException error) {
                        Log.w(TAG, "Skipping malformed YouTube feed entry");
                    }
                }
            } catch (Exception e) { Log.d(TAG, "channel feed skipped: " + e.getMessage()); }
        }
        long now = System.currentTimeMillis();
        List<Object[]> recent = new ArrayList<>();
        for (int days : new int[]{7, 14, 30}) {
            recent.clear();
            for (Object[] v : found) if (now - (Long) v[3] <= days * 24 * 3600 * 1000L) recent.add(v);
            if (recent.size() >= 15) break;
        }
        java.util.Collections.sort(recent, new java.util.Comparator<Object[]>() {
            @Override public int compare(Object[] a, Object[] b) { return Long.compare((Long) b[4], (Long) a[4]); }
        });
        List<ShelfItem> out = new ArrayList<>();
        for (Object[] v : recent) {
            if (out.size() >= 15) break;
            String id = (String) v[0];
            File img = new File(set, "top_" + id + ".jpg");
            if (!ytThumb(id, img)) continue;
            ShelfItem it = new ShelfItem();
            it.source = TOP15;
            it.channelId = (String) v[5];
            it.channelName = (String) v[2];
            it.published = (Long) v[3];
            it.views = (Long) v[4];
            it.title = (String) v[1];
            it.subtitle = "#" + (out.size() + 1) + " this week · " + v[2] + " · " + views((Long) v[4]);
            it.imageUrl = img.getPath();
            it.youtubeId = id;
            it.openUri = "https://www.youtube.com/watch?v=" + id;
            it.openPackage = "com.google.android.youtube.tv";
            out.add(it);
            added(it.source, it);
        }
        return out;
    }

    static final String TRAILERS = "trailers";

    /**
     * Top 50 trailers right now: the most-viewed recent trailers and teasers from the official
     * studio channels (the "trailers" provider in providers.json). Nothing is downloaded — thumbnails and trailers stream.
     */
    List<ShelfItem> fetchTrailers() { return fetchTrailers(50); }

    List<ShelfItem> fetchTrailers(int max) { return fetchChannels(Providers.get(ctx).channels("trailers"), true, TRAILERS, max, "Trailer · "); }

    /** Most-viewed recent videos from the channels Mi TV+ carries (streamed, nothing stored). */

    /** More YouTube for long sessions: the 90 creators' latest uploads, most-viewed first (streamed). */
    List<ShelfItem> fetchCreators(int max) { return fetchChannels(Providers.get(ctx).channels("creators"), false, TOP15, max, ""); }

    /** One YouTube search page (with the box's redirect workaround); null when it can't be read. */
    String searchPage(String q) {
        try {
            return Net.html("https://www.youtube.com/results?search_query=" + Net.enc(q), Providers.browserHeaders(), true);
        } catch (Exception e) {
            return String.valueOf(e.getMessage()).contains("follow-up") ? fetchWithoutFollowing(q) : null;
        }
    }

    /** Videos the area finder found, as previews for the YouTube tiles. */
    static List<ShelfItem> modeVideos(List<AreaFinder.Video> videos, int max) {
        List<ShelfItem> out = new ArrayList<>();
        for (AreaFinder.Video v : videos) {
            if (out.size() >= max) break;
            ShelfItem it = new ShelfItem();
            it.source = TOP15;
            it.channelId = v.channelId.isEmpty() ? null : v.channelId;
            it.channelName = v.channel;
            it.youtubeMusicChannel = v.artist;
            it.views = v.views;
            it.minutes = (v.duration + 59) / 60;
            it.title = v.title;
            it.subtitle = v.channel;
            it.imageUrl = "https://i.ytimg.com/vi/" + v.id + "/maxresdefault.jpg";
            it.youtubeId = v.id;
            it.openUri = "https://www.youtube.com/watch?v=" + v.id;
            it.openPackage = "com.google.android.youtube.tv";
            it.modeUpload = true;
            out.add(it);
        }
        return out;
    }

    List<ShelfItem> fetchModeChannels(String[][] channels, int max, java.util.function.BooleanSupplier active) {
        List<ShelfItem> uploads = fetchChannels(channels, false, TOP15, max, "", false, active);
        for (ShelfItem item : uploads) item.modeUpload = true;
        return uploads;
    }

    java.util.Map<String, Integer> channelDurations(String id) {
        java.util.Map<String, Integer> durations = new java.util.HashMap<>();
        try {
            String page = Net.html("https://www.youtube.com/channel/" + id + "/videos", Providers.browserHeaders(), true);
            for (AreaFinder.Video video : AreaFinder.parse(page)) durations.put(video.id, video.duration);
        } catch (Exception e) { Log.d(TAG, "Channel durations unavailable", e); }
        return durations;
    }

    private static final class MusicUploads {
        final List<ShelfItem> items;
        final long at = android.os.SystemClock.elapsedRealtime();

        MusicUploads(List<ShelfItem> items) { this.items = items; }
    }

    private final android.util.LruCache<String, MusicUploads> musicUploads = new android.util.LruCache<>(36);

    List<ShelfItem> fetchMusicChannel(String id, String name, String genre, int weight) {
        MusicUploads cached = musicUploads.get(id);
        if (cached == null || android.os.SystemClock.elapsedRealtime() - cached.at >= 30 * 60_000L) {
            List<ShelfItem> fresh = fetchChannels(new String[][]{{id, name}}, false, "music", 8, "");
            if (!fresh.isEmpty() || cached == null) cached = new MusicUploads(fresh);
            if (!fresh.isEmpty()) musicUploads.put(id, cached);
        }
        List<ShelfItem> items = new ArrayList<>();
        for (ShelfItem upload : cached.items) {
            ShelfItem item = new ShelfItem();
            item.source = upload.source;
            item.youtubeId = upload.youtubeId;
            item.imageUrl = upload.imageUrl;
            item.channelId = id;
            item.channelName = item.subtitle = name;
            item.views = upload.views;
            item.published = upload.published;
            item.musicUploadTitle = upload.title;
            item.musicArtistChannel = id;
            item.title = MusicRules.songTitle(upload.title, name);
            item.musicGenre = genre;
            item.musicWeight = weight;
            item.openPackage = MusicRules.PACKAGE;
            item.openUri = "https://music.youtube.com/watch?v=" + item.youtubeId;
            items.add(item);
        }
        return items;
    }

    List<ChannelSearch.Candidate> featuredArtists(String channel) {
        try {
            String page = Net.html("https://www.youtube.com/channel/" + channel + "/featured",
                    Providers.browserHeaders(), true);
            List<ChannelSearch.Candidate> artists = new ArrayList<>();
            for (ChannelSearch.Candidate item : ChannelSearch.extract(page)) if (item.artist) artists.add(item);
            return artists;
        } catch (java.io.IOException | IllegalArgumentException e) {
            return java.util.Collections.emptyList();
        }
    }

    /** Videos from any service's own YouTube channel(s), most-viewed first (streamed). */
    List<ShelfItem> fetchProvider(Providers.Provider p, int max) {
        if (p.auto) return fetchChannels(p.channels, false, "prov", 15, "YouTube · ", true);
        // Trailers and teasers only (played in full on the home screen); if a service's own channel
        // has too few, top up with studio trailers so the tile never runs dry.
        if (p.uploads) return fetchChannels(p.channels, false, "prov", max, "YouTube · ");   // e.g. Xiaomi TV+: its channels' shows
        List<ShelfItem> out = fetchChannels(p.channels, true, "prov", max, "Trailer · ");
        if (out.size() < 4) {
            for (ShelfItem t : fetchTrailers(Math.max(8, max - out.size()))) { if (out.size() >= max) break; out.add(t); }
        }
        return out;
    }

    private static String trailerDescription(String entry) {
        String description = between(entry, "<media:description>", "</media:description>");
        return description == null ? null : android.text.Html.fromHtml(
                description.substring(0, Math.min(3_000, description.length()))).toString();
    }

    static boolean isTrailer(String low) {
        return low.contains("trailer") || low.contains("teaser") || low.contains("promo") || low.contains("preview");
    }

    /** First YouTube search result for a query (e.g. "Uzalo SABC trailer"); null if none. Cached per refresh. */
    private final java.util.Map<String, String> searchCache = new java.util.HashMap<>();
    private String searchFirst(String q) {
        if (searchCache.containsKey(q)) return searchCache.get(q);
        String id = null;
        try {
            String page = Net.html("https://www.youtube.com/results?search_query=" + Net.enc(q), Providers.browserHeaders(), true);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"videoRenderer\":\\{\"videoId\":\"([\\w-]{11})\"").matcher(page);
            if (m.find()) id = m.group(1);
        } catch (Exception e) {
            Log.w(TAG, "search " + q + ": " + e.getMessage());
            if (String.valueOf(e.getMessage()).contains("follow-up")) {             // audit FD-6
                String page = fetchWithoutFollowing(q);
                if (page != null) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"videoRenderer\":\\{\"videoId\":\"([\\w-]{11})\"").matcher(page);
                    if (m.find()) id = m.group(1);
                    Log.i(TAG, "search " + q + ": recovered without auto-follow" + (id == null ? " (no result)" : ""));
                }
            }
        }
        searchCache.put(q, id);
        return id;
    }

    /**
     * Audit FD-6: a few searches fail on the TV with OkHttp's "Too many follow-up requests", yet the identical
     * request made right afterwards without automatic following returns a plain 200 (seen on the TV, 2026-11-18).
     * So retry once that way; returns the page on 200, otherwise logs what YouTube answered and returns null.
     */
    private static String fetchWithoutFollowing(String q) {
        try {
            return Net.html("https://www.youtube.com/results?search_query=" + Net.enc(q), Providers.browserHeaders(), false);
        } catch (Exception e) {
            if (!Net.offline()) Log.w(TAG, "YouTube search without redirects failed (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }

    List<ShelfItem> fetchChannels(String[][] channels, final boolean trailersOnly, final String source, int max, String label) {
        return fetchChannels(channels, trailersOnly, source, max, label, false);
    }

    private List<ShelfItem> fetchChannels(String[][] channels, final boolean trailersOnly, final String source,
                                          int max, String label, final boolean recentUploads) {
        return fetchChannels(channels, trailersOnly, source, max, label, recentUploads, null);
    }

    /** As above; {@code active} lets a mode switch stop a long fetch between channels. */
    private List<ShelfItem> fetchChannels(String[][] channels, final boolean trailersOnly, final String source,
                                          int max, String label, final boolean recentUploads,
                                          java.util.function.BooleanSupplier active) {
        final List<Object[]> found = java.util.Collections.synchronizedList(new ArrayList<Object[]>()); // {id,title,studio,published,views}
        final java.util.regex.Pattern entry = java.util.regex.Pattern.compile("<entry>(.*?)</entry>", java.util.regex.Pattern.DOTALL);
        for (final String[] c : channels) {
            if (active != null && !active.getAsBoolean()) break;
            try {
                String xml = Net.get("https://www.youtube.com/feeds/videos.xml?channel_id=" + c[0], null);
                java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
                iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                java.util.regex.Matcher e = entry.matcher(xml);
                while (e.find()) {
                    String b = e.group(1);
                    String title = between(b, "<title>", "</title>");
                    if (title == null || (!recentUploads && b.contains("/shorts/"))) continue;
                    title = android.text.Html.fromHtml(title).toString();
                    String low = title.toLowerCase(java.util.Locale.US);
                    if (trailersOnly && !isTrailer(low) && !TrailerParent.extra(title)) continue;
                    if (("music".equals(source) || YouTubeTile.RSS.equals(source))
                            && !c[0].equals(between(b, "<yt:channelId>", "</yt:channelId>"))) continue;
                    if ("music".equals(source) && !MusicRules.musicUpload(title,
                            between(b, "<media:description>", "</media:description>"))) continue;
                    String id = between(b, "<yt:videoId>", "</yt:videoId>");
                    String pub = between(b, "<published>", "</published>");
                    String views = between(b, "views=\"", "\"");
                    if (id == null || pub == null || "music".equals(source) && !MusicRules.videoId(id)) continue;
                    try {
                        String description = trailersOnly || YouTubeTile.RSS.equals(source) ? trailerDescription(b) : null;
                        found.add(new Object[]{id, title, c[1], iso.parse(pub.substring(0, 19)).getTime(),
                                views == null ? 0L : Long.parseLong(views), c[0], description});
                    } catch (java.text.ParseException | RuntimeException error) {
                        Log.w(TAG, "Skipping malformed YouTube feed entry");
                    }
                }
            } catch (Exception e) { Log.d(TAG, "channel feed skipped: " + e.getMessage()); }
        }
        List<Object[]> sorted = new ArrayList<>(found);
        final int sortColumn = recentUploads ? 3 : 4;
        java.util.Collections.sort(sorted, new java.util.Comparator<Object[]>() {
            @Override public int compare(Object[] a, Object[] b) {
                return Long.compare((Long) b[sortColumn], (Long) a[sortColumn]);
            }
        });
        if (recentUploads) {
            sorted = sorted.subList(0, Math.min(max, sorted.size()));
            java.util.Collections.sort(sorted, new java.util.Comparator<Object[]>() {
                @Override public int compare(Object[] a, Object[] b) {
                    return Boolean.compare(isTeaserOrTrailer(b), isTeaserOrTrailer(a));
                }
            });
        }
        List<ShelfItem> out = new ArrayList<>();
        for (Object[] v : sorted) {
            if (out.size() >= max) break;
            String id = (String) v[0];
            ShelfItem it = new ShelfItem();
            it.source = source;
            it.channelId = (String) v[5];
            it.channelName = (String) v[2];
            it.published = (Long) v[3];
            it.views = (Long) v[4];
            if (YouTubeTile.RSS.equals(source)) it.youtubeDescription = (String) v[6];
            String rawTitle = (String) v[1];
            it.title = rawTitle;
            // View counts only on the YouTube tile; trailers and service channels just say where they're from.
            it.subtitle = label + v[2] + (TOP15.equals(source) ? " · " + views((Long) v[4]) : "");
            if (trailersOnly) {
                LookupTitle lookup = TrailerParent.lookup(rawTitle);
                it.trailerTitle = rawTitle;
                it.kind = it.kind();
                it.trailerDescription = (String) v[6];
                if (!lookup.name.isEmpty()) it.title = lookup.name;
                it.trailerYear = lookup.year;
            }
            it.imageUrl = "https://i.ytimg.com/vi/" + id + "/maxresdefault.jpg";   // streamed, not stored
            it.youtubeId = id;
            it.openUri = "https://www.youtube.com/watch?v=" + id;
            it.openPackage = "com.google.android.youtube.tv";
            out.add(it);
        }
        Log.i(TAG, source + ": " + out.size() + " (from " + found.size() + " found)");
        return out;
    }

    private static boolean isTeaserOrTrailer(Object[] video) {
        String title = ((String) video[1]).toLowerCase(java.util.Locale.ROOT);
        return title.contains("trailer") || title.contains("teaser");
    }

    /** "Dune: Part Three | Official Trailer | In Theaters…" -> "Dune: Part Three". */
    static String cleanTrailerTitle(String t) {
        String name = LookupTitle.parse(t).name;
        return name.isEmpty() ? t : name;
    }

    private static String between(String s, String a, String b) {
        int i = s.indexOf(a);
        if (i < 0) return null;
        int j = s.indexOf(b, i + a.length());
        return j < 0 ? null : s.substring(i + a.length(), j);
    }

    private static String views(long v) {
        if (v >= 1_000_000) return String.format(java.util.Locale.US, "%.1fM views", v / 1e6);
        if (v >= 1_000) return (v / 1000) + "K views";
        return v + " views";
    }

    /** The 20 hand-picked trailers and videos (see Curated.FEATURED). */
    private List<ShelfItem> featured(File set) {
        List<ShelfItem> out = new ArrayList<>();
        for (String[] v : Curated.FEATURED) {
            File img = new File(set, "feat_" + v[0] + ".jpg");
            if (!ytThumb(v[0], img)) continue;
            ShelfItem it = new ShelfItem();
            it.source = FEATURED;
            it.title = v[1];
            it.subtitle = (v[1].toLowerCase(java.util.Locale.US).contains("trailer") ? "Trailer" : "Featured") + " · " + v[2];
            it.imageUrl = img.getPath();
            it.youtubeId = v[0];
            it.openUri = "https://www.youtube.com/watch?v=" + v[0];
            it.openPackage = "com.google.android.youtube.tv";
            out.add(it);
            added(it.source, it);
        }
        return out;
    }

    /** Latest upload from each of the 90 creators (public channel feeds, no key), newest first. */
    private List<ShelfItem> creators(final File set) {
        final List<ShelfItem> out = java.util.Collections.synchronizedList(new ArrayList<ShelfItem>());
        final java.util.Map<ShelfItem, Long> when = new java.util.concurrent.ConcurrentHashMap<>();
        for (final String[] c : Providers.get(ctx).channels("creators")) {
            try {
                String xml = Net.get("https://www.youtube.com/feeds/videos.xml?channel_id=" + c[0], null);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                        "<entry>.*?<yt:videoId>([^<]+)</yt:videoId>.*?<title>([^<]*)</title>.*?<link rel=\"alternate\" href=\"([^\"]+)\".*?<published>([^<]+)</published>",
                        java.util.regex.Pattern.DOTALL).matcher(xml);
                while (m.find()) {
                    if (m.group(3).contains("/shorts/")) continue;          // skip Shorts
                    String id = m.group(1);
                    File img = new File(set, "yt_" + id + ".jpg");
                    if (!ytThumb(id, img)) break;
                    ShelfItem it = new ShelfItem();
                    it.source = CREATORS;
                    it.title = android.text.Html.fromHtml(m.group(2)).toString();
                    it.subtitle = c[1];
                    it.imageUrl = img.getPath();
                    it.youtubeId = id;
                    it.openUri = m.group(3);
                    it.openPackage = "com.google.android.youtube.tv";
                    java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
                    iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                    it.channelId = c[0];
                    it.channelName = c[1];
                    try { it.published = iso.parse(m.group(4).substring(0, 19)).getTime(); }
                    catch (java.text.ParseException | RuntimeException error) {
                        Log.w(TAG, "Skipping malformed YouTube creator entry");
                        continue;
                    }
                    int end = xml.indexOf("</entry>", m.end());
                    String count = end < 0 ? null : between(xml.substring(m.end(), end), "views=\"", "\"");
                    try { it.views = count == null ? 0 : Long.parseLong(count); }
                    catch (NumberFormatException error) { Log.w(TAG, "Skipping malformed YouTube view count"); }
                    when.put(it, it.published);
                    out.add(it);
        added(it.source, it);
                    break;
                }
            } catch (Exception e) { Log.d(TAG, "item skipped: " + e.getMessage()); }
        }
        List<ShelfItem> sorted = new ArrayList<>(out);
        java.util.Collections.sort(sorted, new java.util.Comparator<ShelfItem>() {
            @Override public int compare(ShelfItem a, ShelfItem b) { return Long.compare(when.get(b), when.get(a)); }
        });
        return sorted;
    }

    /** Best available YouTube thumbnail (1280×720 when the video has one). */
    private static boolean ytThumb(String id, File img) {
        if (img.exists()) return true;
        for (String q : new String[]{"maxresdefault", "sddefault"}) {
            if (saveHd("https://i.ytimg.com/vi/" + id + "/" + q + ".jpg", img)) return true;
        }
        return false;
    }

    private List<ShelfItem> tmdb(String key, String type, File set) throws Exception {
        List<ShelfItem> out = new ArrayList<>();
        JSONArray res = new JSONObject(Net.get("https://api.themoviedb.org/3/trending/" + type + "/week?language=en-US&api_key=" + key, null))
                .getJSONArray("results");
        for (int i = 0; i < res.length() && out.size() < PER_LIST; i++) {
            try {
                JSONObject m = res.getJSONObject(i);
                String backdrop = m.optString("backdrop_path", "");
                if (backdrop.isEmpty() || backdrop.equals("null")) continue;
                String id = String.valueOf(m.getLong("id"));
                ShelfItem it = new ShelfItem();
                it.source = type.equals("movie") ? MOVIES : TV;
                String poster = m.isNull("poster_path") ? "" : m.optString("poster_path");
                if (!poster.isEmpty()) it.posterUrl = "https://image.tmdb.org/t/p/w500" + poster;
                it.title = type.equals("movie") ? m.optString("title") : m.optString("name");
                String date = type.equals("movie") ? m.optString("release_date") : m.optString("first_air_date");
                double vote = m.optDouble("vote_average", 0);
                it.minutes = m.optInt("runtime");
                it.facts = ShelfItem.facts(vote, date, it.minutes, null);
                it.subtitle = (type.equals("movie") ? "Trending Movie" : "Trending Show")
                        + (date.length() >= 4 ? " · " + date.substring(0, 4) : "")
                        + (vote > 0 ? String.format(" · ★ %.1f", vote) : "");
                File img = new File(set, type + "_" + id + ".jpg");
                if (!img.exists() && !saveHd("https://image.tmdb.org/t/p/original" + backdrop, img)) continue;
                it.imageUrl = img.getPath();
                try {   // title logo (transparent PNG)
                    JSONArray logos = new JSONObject(Net.get("https://api.themoviedb.org/3/" + type + "/" + id
                            + "/images?include_image_language=en,null&api_key=" + key, null)).optJSONArray("logos");
                    if (logos != null && logos.length() > 0 && !ArtworkStorage.low(root)) {
                        File logo = new File(set, type + "_" + id + "_logo.png");
                        byte[] b = Net.image("https://image.tmdb.org/t/p/w500" + logos.getJSONObject(0).getString("file_path"));
                        try (FileOutputStream o = new FileOutputStream(logo)) { o.write(b); }
                        com.homeswitch.motion.DiskBudget.trim(root, DISK_CAP, logo);
                        it.logoUrl = logo.getPath();
                    }
                } catch (Exception e) { Log.d(TAG, "title logo skipped: " + e.getMessage()); }
                try {   // official trailer on YouTube: muted preview + what OK opens
                    JSONObject details = new JSONObject(Net.get("https://api.themoviedb.org/3/" + type + "/" + id
                            + "?append_to_response=videos&language=en-US&api_key=" + key, null));
                    if ("movie".equals(type)) {
                        it.minutes = details.optInt("runtime", it.minutes);
                        it.facts = ShelfItem.facts(vote, date, it.minutes, null);
                    }
                    JSONObject videos = details.optJSONObject("videos");
                    JSONArray vids = videos == null ? null : videos.optJSONArray("results");
                    String best = null;
                    if (vids != null) for (int j = 0; j < vids.length(); j++) {
                        try {
                            JSONObject v = vids.getJSONObject(j);
                            if (!"YouTube".equals(v.optString("site"))) continue;
                            boolean trailer = "Trailer".equals(v.optString("type"));
                            if (trailer && v.optBoolean("official")) { best = v.getString("key"); break; }
                            if (trailer && best == null) best = v.getString("key");
                        } catch (org.json.JSONException error) {
                            JsonItems.skip("TMDB video", j);
                        }
                    }
                    if (best != null) {
                        it.youtubeId = best;
                        it.openUri = "https://www.youtube.com/watch?v=" + best;
                        it.openPackage = "com.google.android.youtube.tv";
                    }
                } catch (Exception e) { Log.d(TAG, "trailer lookup failed: " + e.getMessage()); }
                out.add(it);
                added(it.source, it);
            } catch (org.json.JSONException error) {
                JsonItems.skip("TMDB trending", i);
            }
        }
        return out;
    }

    /** Keyless popularity ranking: every show on TVmaze's schedules (streaming, US, UK, ZA) over two weeks, by weight. */
    private List<JSONObject> tvmazeRanked() {
        java.util.Map<Long, JSONObject> shows = new java.util.HashMap<>();
        java.text.SimpleDateFormat day = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
        long now = System.currentTimeMillis();
        for (int d = 0; d < 14; d++) {
            String date = day.format(new Date(now - d * 24 * 3600 * 1000L));
            for (String url : new String[]{"https://api.tvmaze.com/schedule/web?date=" + date,
                    "https://api.tvmaze.com/schedule?country=US&date=" + date,
                    "https://api.tvmaze.com/schedule?country=GB&date=" + date,
                    "https://api.tvmaze.com/schedule?country=ZA&date=" + date}) {
                try {
                    Thread.sleep(550);                              // stay inside TVmaze's rate limit
                    JSONArray eps = new JSONArray(Net.get(url, null));
                    for (int i = 0; i < eps.length(); i++) {
                        JSONObject ep = eps.getJSONObject(i);
                        JSONObject show = ep.optJSONObject("show");
                        if (show == null && ep.optJSONObject("_embedded") != null) show = ep.getJSONObject("_embedded").optJSONObject("show");
                        if (show != null) shows.put(show.getLong("id"), show);
                    }
                } catch (Exception e) { Log.d(TAG, "TVmaze schedule day skipped: " + e.getMessage()); }
            }
        }
        List<JSONObject> ranked = new ArrayList<>(shows.values());
        java.util.Collections.sort(ranked, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return b.optInt("weight") - a.optInt("weight"); }
        });
        return ranked;
    }

    /** HD backgrounds for the top-ranked shows, up to max. */
    private List<ShelfItem> tvmazeItems(List<JSONObject> ranked, int max, File set) {
        List<ShelfItem> out = new ArrayList<>();
        for (JSONObject show : ranked) {
            if (out.size() >= max) break;
            try {
                Thread.sleep(550);
                JSONArray imgs = new JSONArray(Net.get("https://api.tvmaze.com/shows/" + show.getLong("id") + "/images", null));
                String best = null;
                int bestW = 0;
                for (int i = 0; i < imgs.length(); i++) {
                    try {
                        JSONObject im = imgs.getJSONObject(i);
                        if (!"background".equals(im.optString("type"))) continue;
                        JSONObject orig = im.getJSONObject("resolutions").getJSONObject("original");
                        int w = orig.optInt("width") + (im.optBoolean("main") ? 10000 : 0);
                        if (orig.optInt("width") >= 1280 && w > bestW) { bestW = w; best = orig.getString("url"); }
                    } catch (org.json.JSONException error) {
                        JsonItems.skip("TVmaze image", i);
                    }
                }
                if (best == null) continue;
                File img = new File(set, "tvm_" + show.getLong("id") + ".jpg");
                if (!img.exists() && !saveHd(best, img)) continue;
                ShelfItem it = new ShelfItem();
                it.source = POPULAR;
                it.title = show.optString("name");
                String channel = show.optJSONObject("webChannel") != null ? show.getJSONObject("webChannel").optString("name")
                        : show.optJSONObject("network") != null ? show.getJSONObject("network").optString("name") : "";
                double rating = show.optJSONObject("rating") != null ? show.getJSONObject("rating").optDouble("average", 0) : 0;
                JSONObject schedule = show.optJSONObject("schedule");
                JSONArray days = schedule == null ? null : schedule.optJSONArray("days");
                String day = "Running".equals(show.optString("status")) && days != null && days.length() == 1
                        ? days.optString(0, null) : null;
                it.minutes = show.optInt("averageRuntime", show.optInt("runtime"));
                it.facts = ShelfItem.facts(rating, show.optString("premiered", null), it.minutes, day);
                it.subtitle = "Popular now" + (channel.isEmpty() ? "" : " · " + channel)
                        + (rating > 0 ? String.format(java.util.Locale.US, " · ★ %.1f", rating) : "");
                it.imageUrl = img.getPath();
                out.add(it);
            added(it.source, it);
            } catch (Exception e) { Log.d(TAG, "TVmaze show skipped: " + e.getMessage()); }
        }
        return out;
    }

    private List<ShelfItem> youtube(String key, File set) throws Exception {
        List<ShelfItem> out = new ArrayList<>();
        JSONArray items = new JSONObject(Net.get("https://www.googleapis.com/youtube/v3/videos?part=snippet,statistics&chart=mostPopular&maxResults=20&regionCode="
                + REGION + "&key=" + key, null)).getJSONArray("items");
        for (int i = 0; i < items.length() && out.size() < 15; i++) {
            try {
                JSONObject v = items.getJSONObject(i);
                JSONObject sn = v.getJSONObject("snippet");
                JSONObject th = sn.optJSONObject("thumbnails");
                String url = null;
                for (String q : new String[]{"maxres", "standard", "high"}) {
                    if (th != null && th.optJSONObject(q) != null) { url = th.getJSONObject(q).getString("url"); break; }
                }
                if (url == null) continue;
                String id = v.getString("id");
                File img = new File(set, "yt_" + id + ".jpg");
                if (!img.exists() && !saveHd(url, img)) continue;
                ShelfItem it = new ShelfItem();
                it.source = YOUTUBE;
                it.channelId = sn.optString("channelId", null);
                it.channelName = sn.optString("channelTitle", null);
                if ("live".equals(sn.optString("liveBroadcastContent"))) it.kind = "live";
                JSONObject stats = v.optJSONObject("statistics");
                it.views = stats == null ? 0 : stats.optLong("viewCount");
                try { it.published = java.time.Instant.parse(sn.optString("publishedAt")).toEpochMilli(); }
                catch (java.time.format.DateTimeParseException e) { /* No publication date. */ }
                it.title = sn.optString("title");
                it.subtitle = "Trending on YouTube · " + sn.optString("channelTitle");
                it.youtubeMusicCategory = "10".equals(sn.optString("categoryId"));
                it.imageUrl = img.getPath();
                it.youtubeId = id;
                it.openUri = "https://www.youtube.com/watch?v=" + id;
                it.openPackage = "com.google.android.youtube.tv";
                out.add(it);
                added(it.source, it);
            } catch (org.json.JSONException error) {
                JsonItems.skip("YouTube trending", i);
            }
        }
        return out;
    }

    /** Downloads an image and stores it as a 1920-wide JPEG: full HD, without 4K-sized files. */
    private static boolean saveHd(String url, File out) { return saveHd(url, out, 640); }

    private static boolean saveHd(String url, File out, int minWidth) {
        try {
            File cache = out.getParentFile().getParentFile();
            if (ArtworkStorage.low(cache)) return false;
            byte[] b = Net.image(url);
            if (ArtworkStorage.low(cache)) return false;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(b, 0, b.length, o);
            if (o.outWidth < minWidth || o.outHeight <= 0) return false;               // not HD enough for a backdrop
            int sample = 1;
            while (o.outWidth / (long) sample > 3840 || o.outHeight / (long) sample > 2160) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(b, 0, b.length, o);
            if (bmp == null) return false;
            if (bmp.getWidth() > 1920) {
                Bitmap s = Bitmap.createScaledBitmap(bmp, 1920, Math.round(bmp.getHeight() * 1920f / bmp.getWidth()), true);
                bmp.recycle();
                bmp = s;
            }
            try (FileOutputStream f = new FileOutputStream(out)) {
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, 82, f)) return false;
            } finally { bmp.recycle(); }
            com.homeswitch.motion.DiskBudget.trim(out.getParentFile().getParentFile(), DISK_CAP, out);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void addObjects(JSONArray entries, List<JSONObject> out, String source) {
        for (int i = 0; i < entries.length(); i++) {
            JSONObject item = JsonItems.object(entries, i, source);
            if (item != null) out.add(item);
        }
    }

    private static String json(List<ShelfItem> items) {
        JSONArray a = new JSONArray();
        for (ShelfItem i : items) { try { a.put(i.toJson()); } catch (Exception e) { Log.d(TAG, "cache write skipped an item: " + e.getMessage()); } }
        return a.toString();
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        f.delete();
    }
}
