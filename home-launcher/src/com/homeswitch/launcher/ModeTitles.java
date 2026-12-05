package com.homeswitch.launcher;

import com.homeswitch.ui.KindGlyph;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Title search and verified ZA streaming previews, used only on workers. */
final class ModeTitles {
    // TMDB's movie and TV genre lists differ. A zero means the catalogue has no corresponding genre.
    static final String[] GENRES = {"Romance", "Drama", "Comedy", "Thriller", "Crime", "Mystery",
            "Documentary", "Reality", "Family", "Animation", "Action", "Sci-Fi", "Horror", "Musical"};
    private static final int[] MOVIE_GENRES = {10749, 18, 35, 53, 80, 9648, 99, 0, 10751, 16, 28, 878, 27, 10402};
    private static final int[] TV_GENRES = {0, 18, 35, 0, 80, 9648, 99, 10764, 10751, 16, 10759, 10765, 0, 0};
    private static final String[] WAYS_TO_WATCH = {"flatrate", "free", "ads", "rent", "buy"};

    static final class Result {
        final ModeTastes.Title title;
        final String poster;

        Result(int tmdbId, int tvmazeId, String name, String date, String poster) {
            title = new ModeTastes.Title(tmdbId, tvmazeId, name, Credits.year(date), null);
            this.poster = poster;
        }
    }

    static List<Result> search(String key, String query, boolean tv) throws Exception {
        List<Result> hits = new ArrayList<>();
        if (key.isEmpty()) {
            if (!tv) return hits;
            JSONArray rows = new JSONArray(Net.get("https://api.tvmaze.com/search/shows?q=" + Net.enc(query), null));
            for (int i = 0; i < rows.length() && hits.size() < 20; i++) {
                JSONObject show = rows.getJSONObject(i).getJSONObject("show"), image = show.optJSONObject("image");
                if (show.optInt("id") <= 0 || show.optString("name").isEmpty()) continue;
                hits.add(new Result(0, show.getInt("id"), show.getString("name"), show.optString("premiered"),
                        image == null ? null : image.optString("medium", null)));
            }
        } else {
            JSONArray rows = get(key, "/search/" + type(tv), "&query=" + Net.enc(query)).getJSONArray("results");
            for (int i = 0; i < rows.length() && hits.size() < 20; i++) {
                JSONObject row = rows.getJSONObject(i);
                if (row.optInt("id") <= 0 || name(row, tv).isEmpty()) continue;
                hits.add(new Result(row.getInt("id"), 0, name(row, tv), date(row, tv), image(row, "poster_path", "w342")));
            }
        }
        return hits;
    }

    private final String key;
    private final ModeTastes tastes;
    private final BooleanSupplier active;
    private final Map<String, JSONObject> details = new HashMap<>(), regionalProviders = new HashMap<>();
    private final Map<Integer, Integer> external = new HashMap<>();

    ModeTitles(String key, ModeTastes tastes, BooleanSupplier active) {
        this.key = key;
        this.tastes = tastes;
        this.active = active;
    }

    List<ShelfItem> collect(String pkg, Providers.Provider provider) {
        Map<String, ShelfItem> previews = new LinkedHashMap<>();
        if (key.isEmpty() || provider.watchNames.length == 0) return new ArrayList<>();
        Set<Integer> movies = new LinkedHashSet<>(), shows = new LinkedHashSet<>();
        favourites(previews, movies, false, pkg, provider);
        favourites(previews, shows, true, pkg, provider);
        recommendations(previews, movies, false, pkg, provider);
        recommendations(previews, shows, true, pkg, provider);
        genres(previews, false, pkg, provider);
        genres(previews, true, pkg, provider);
        return new ArrayList<>(previews.values());
    }

    private void favourites(Map<String, ShelfItem> out, Set<Integer> seeds, boolean tv,
                            String pkg, Providers.Provider provider) {
        for (ModeTastes.Title title : tastes.favourites(tv)) {
            if (!active.getAsBoolean() || out.size() >= Feeds.MAX_LINKS) break;
            int id = title.tmdbId > 0 ? title.tmdbId : tmdbShow(title.tvmazeId);
            JSONObject row = verified(id, tv, provider);
            if (row == null) continue;
            seeds.add(id);
            add(out, row, tv, pkg, provider, ModeRanking.FAVOURITE);
        }
    }

    private void recommendations(Map<String, ShelfItem> out, Set<Integer> seeds, boolean tv,
                                 String pkg, Providers.Provider provider) {
        int remaining = 30;
        for (int id : seeds) {
            JSONObject favourite = details.get(type(tv) + "/" + id);
            JSONObject suggested = favourite.optJSONObject("recommendations");
            JSONArray rows = suggested == null ? null : suggested.optJSONArray("results");
            if (rows == null) continue;
            for (int i = 0; i < rows.length() && i < 5 && remaining > 0; i++) {
                if (!active.getAsBoolean() || out.size() >= Feeds.MAX_LINKS) return;
                JSONObject recommendation = rows.optJSONObject(i);
                if (recommendation == null || seeds.contains(recommendation.optInt("id"))) continue;
                remaining--;
                add(out, verified(recommendation.optInt("id"), tv, provider), tv, pkg, provider, ModeRanking.RECOMMENDATION);
            }
        }
    }

    private void genres(Map<String, ShelfItem> out, boolean tv, String pkg, Providers.Provider provider) {
        if (tastes.genres.isEmpty() || !active.getAsBoolean() || out.size() >= Feeds.MAX_LINKS) return;
        List<String> genres = new ArrayList<>(), ids = new ArrayList<>();
        for (int i = 0; i < GENRES.length; i++) {
            int id = (tv ? TV_GENRES : MOVIE_GENRES)[i];
            if (id > 0 && tastes.genres.contains(GENRES[i])) genres.add(Integer.toString(id));
        }
        if (genres.isEmpty()) return;
        try {
            String type = type(tv);
            JSONObject catalogue = regionalProviders.get(type);
            if (catalogue == null) {
                catalogue = get(key, "/watch/providers/" + type, "&watch_region=ZA");
                regionalProviders.put(type, catalogue);
            }
            JSONArray rows = catalogue.getJSONArray("results");
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                if (matches(row, provider) && row.optInt("provider_id") > 0)
                    ids.add(row.getString("provider_id"));
            }
            if (ids.isEmpty()) return;
            rows = get(key, "/discover/" + type, "&watch_region=ZA&with_watch_providers="
                    + Net.enc(String.join("|", ids)) + "&with_genres=" + Net.enc(String.join("|", genres)))
                    .getJSONArray("results");
            for (int i = 0; i < rows.length() && i < 12; i++) {
                if (!active.getAsBoolean() || out.size() >= Feeds.MAX_LINKS) break;
                add(out, verified(rows.getJSONObject(i).optInt("id"), tv, provider), tv, pkg, provider, ModeRanking.GENRE);
            }
        } catch (Exception e) {
            android.util.Log.d(TrendingClient.TAG, "Mode genre discovery unavailable");
        }
    }

    private int tmdbShow(int tvmazeId) {
        if (tvmazeId <= 0 || !active.getAsBoolean()) return 0;
        if (external.containsKey(tvmazeId)) return external.get(tvmazeId);
        try {
            JSONObject ids = new JSONObject(Net.get("https://api.tvmaze.com/shows/" + tvmazeId, null)).optJSONObject("externals");
            String imdb = ids == null ? "" : ids.optString("imdb");
            if (!imdb.matches("tt[0-9]+")) return 0;
            JSONArray matches = get(key, "/find/" + imdb, "&external_source=imdb_id").getJSONArray("tv_results");
            int id = matches.length() == 1 ? matches.getJSONObject(0).optInt("id") : 0;
            external.put(tvmazeId, id);
            return id;
        } catch (Exception e) { return 0; }
    }

    private JSONObject verified(int id, boolean tv, Providers.Provider provider) {
        if (id <= 0 || !active.getAsBoolean()) return null;
        String path = type(tv) + "/" + id;
        JSONObject row = details.get(path);
        if (!details.containsKey(path)) {
            try { row = get(key, "/" + path, "&append_to_response=watch%2Fproviders,videos,recommendations"); }
            catch (Exception e) { android.util.Log.d(TrendingClient.TAG, "Mode title details unavailable"); }
            details.put(path, row);
        }
        JSONObject listing = row == null ? null : row.optJSONObject("watch/providers");
        JSONObject regions = listing == null ? null : listing.optJSONObject("results");
        JSONObject za = regions == null ? null : regions.optJSONObject("ZA");
        if (za == null) return null;
        for (String way : WAYS_TO_WATCH) {
            JSONArray sources = za.optJSONArray(way);
            if (sources == null) continue;
            for (int i = 0; i < sources.length(); i++) if (matches(sources.optJSONObject(i), provider)) return row;
        }
        return null;
    }

    private static boolean matches(JSONObject source, Providers.Provider provider) {
        return source != null && ModeRanking.providerMatches(source.optString("provider_name"), provider.name, provider.watchNames);
    }

    private static void add(Map<String, ShelfItem> out, JSONObject row, boolean tv, String pkg,
                            Providers.Provider provider, int priority) {
        if (row == null || name(row, tv).isEmpty()) return;
        JSONObject videos = row.optJSONObject("videos");
        JSONArray entries = videos == null ? null : videos.optJSONArray("results");
        if (entries == null) return;
        String best = null;
        int score = 0;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject video = entries.optJSONObject(i);
            if (video == null || !video.optBoolean("official") || !"YouTube".equals(video.optString("site"))) continue;
            String type = video.optString("type"), id = video.optString("key");
            int order = "Trailer".equals(type) ? 3 : "Clip".equals(type) ? 2 : "Teaser".equals(type) ? 1 : 0;
            if (order > score && id.matches("[A-Za-z0-9_-]{11}")) {
                score = order;
                best = id;
            }
        }
        if (best == null || out.containsKey(best)) return;
        ShelfItem item = new ShelfItem();
        item.modePriority = priority;
        item.source = TrendingClient.TRAILERS;
        item.kind = tv ? KindGlyph.TV : KindGlyph.MOVIE;
        item.title = name(row, tv);
        item.catalogueId = "tmdb:" + type(tv) + ":" + row.optInt("id");
        item.subtitle = "On " + provider.name;
        item.facts = ShelfItem.facts(row.optDouble("vote_average", 0), date(row, tv), 0, null);
        item.posterUrl = image(row, "poster_path", "w500");
        item.imageUrl = image(row, "backdrop_path", "w1280");
        if (item.imageUrl == null) item.imageUrl = "https://i.ytimg.com/vi/" + best + "/maxresdefault.jpg";
        item.youtubeId = best;
        item.openPackage = pkg;
        item.openUri = "app:";
        out.put(best, item);
    }

    private static JSONObject get(String key, String path, String query) throws Exception {
        return new JSONObject(Net.get("https://api.themoviedb.org/3" + path + "?api_key=" + Net.enc(key) + query, null));
    }

    private static String type(boolean tv) { return tv ? "tv" : "movie"; }
    private static String name(JSONObject row, boolean tv) { return row.optString(tv ? "name" : "title"); }
    private static String date(JSONObject row, boolean tv) { return row.optString(tv ? "first_air_date" : "release_date"); }

    private static String image(JSONObject row, String field, String size) {
        String path = row.optString(field);
        return path.startsWith("/") ? "https://image.tmdb.org/t/p/" + size + path : null;
    }
}
