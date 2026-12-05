package com.homeswitch.launcher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bounded discovery for the YouTube dock tile, scoped to the active profile and mode. */
final class YouTubeTile {
    static final String RSS = "youtube-tile-rss";
    private static final int MAX_EXTRAS = 20;
    private static final String[] ARTIST_QUERIES = {
            " music video behind the scenes", " album official trailer", " awards speech performance",
            " interview documentary clip"
    };
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private volatile Batch active;
    private final Map<String, String> officialIds = new HashMap<>();
    private final Set<String> labelIds = Collections.synchronizedSet(new HashSet<String>());

    static boolean allowed(Context app, ShelfItem item) {
        return item.youtubeExtra != null || !item.music() && (item.youtubeId == null
                || !(YouTubeTileRules.filmCue(item.title) && (HomeActivity.filmTrailer(item)
                        || Providers.get(app).officialFilmChannel(item.channelId)))
                && !YouTubeTileRules.musicUpload(item.title, item.youtubeDescription, item.pillChannelName(),
                        item.youtubeMusicChannel || ModeCatalogue.get(app).musicChannel(item.channelId),
                        item.youtubeMusicCategory));
    }

    boolean allowedInMode(Context app, ModeTastes tastes, ShelfItem item) {
        if (item.youtubeExtra != null || !allowed(app, item)) return false;
        Batch batch = active;
        if (labelIds.contains(item.channelId) || batch != null && batch.artistIds.contains(item.channelId)) return false;
        for (String saved : tastes.artists) if (saved.startsWith(item.channelId + "|")) return false;
        return true;
    }

    List<ShelfItem> items(Context app, String profile, String mode, ModeTastes tastes, List<ShelfItem> regular) {
        Batch batch = active;
        List<ShelfItem> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<String> artists = new HashSet<>(labelIds);
        for (String saved : tastes.artists) {
            int delimiter = saved.indexOf('|');
            if (delimiter > 0) artists.add(saved.substring(0, delimiter));
        }
        if (batch != null && batch.matches(profile, mode, tastes)) artists.addAll(batch.artistIds);
        for (ShelfItem item : regular)
            if (allowed(app, item) && !artists.contains(item.channelId) && ids.add(HomeActivity.feedId(item))) out.add(item);
        if (batch == null || !batch.matches(profile, mode, tastes)) return out;
        for (ShelfItem item : batch.extras)
            if (ids.add(HomeActivity.feedId(item))) out.add(item);
        return out;
    }

    void sync(Context app, Feeds feeds, String profile, String mode, ModeTastes tastes) {
        if (Feeds.NONE.equals(feeds.sourceFor(YouTubeTileRules.PACKAGE))) {
            active = null;
            return;
        }
        if (active != null && active.matches(profile, mode, tastes)) return;
        Batch batch = new Batch(profile, mode, tastes);
        active = batch;
        schedule(app, feeds, batch, ModeEffects.FINDER_FIRST);
    }

    void titlesChanged(Context app, Feeds feeds, String profile, String mode) {
        Batch batch = active;
        if (batch == null || !batch.profile.equals(profile) || !batch.mode.equals(mode)) return;
        // Refresh the eligibility snapshot promptly. The normal finder cadence still owns network work.
        ++batch.titleVersion;
        ForYouStore.submit(app, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                Set<String> titles = eligibleTitles(app, batch).keySet();
                MAIN.post(new Runnable() { @Override public void run() {
                    if (active != batch) return;
                    removeFilmExtras(batch, titles);
                    feeds.modeTileChanged(YouTubeTileRules.PACKAGE);
                } });
            }
        });
    }

    private static void removeFilmExtras(Batch batch, Set<String> titles) {
        List<ShelfItem> kept = new ArrayList<>();
        for (ShelfItem item : batch.extras)
            if (item.youtubeExtra != YouTubeTileRules.Extra.FILM
                    || titles.contains(titleKey(item.youtubeSubject, item.trailerYear))) kept.add(item);
        batch.extras = kept;
    }

    private void schedule(Context app, Feeds feeds, Batch batch, long delay) {
        MAIN.postDelayed(new Runnable() { @Override public void run() {
            if (active != batch) return;
            if (ModeEffects.paused || !feeds.online()) {
                schedule(app, feeds, batch, ModeEffects.FINDER_EVERY);
                return;
            }
            final int titleVersion = batch.titleVersion;
            Workers.bulk(new Runnable() { @Override public void run() {
                if (active != batch) return;
                List<ShelfItem> found = new ArrayList<>();
                Map<String, Film> films = eligibleTitles(app, batch);
                try {
                    findFilm(app, feeds, batch, new ArrayList<>(films.values()), found);
                    if (active == batch) findArtist(app, feeds, batch, found);
                } catch (RuntimeException error) {
                    Log.d(TrendingClient.TAG, "YouTube tile discovery failed", error);
                }
                MAIN.post(new Runnable() { @Override public void run() {
                    if (active != batch) return;
                    boolean sameTitles = titleVersion == batch.titleVersion;
                    if (sameTitles) removeFilmExtras(batch, films.keySet());
                    Map<String, ShelfItem> combined = new LinkedHashMap<>();
                    for (ShelfItem item : found)
                        if (sameTitles || item.youtubeExtra.music()) combined.put(extraKey(item), item);
                    for (ShelfItem item : batch.extras)
                        if (!combined.containsKey(extraKey(item))) combined.put(extraKey(item), item);
                    List<ShelfItem> ranked = new ArrayList<>(combined.values());
                    batch.extras = new ArrayList<>(ranked.subList(0, Math.min(MAX_EXTRAS, ranked.size())));
                    feeds.modeTileChanged(YouTubeTileRules.PACKAGE);
                    schedule(app, feeds, batch, ModeEffects.FINDER_EVERY);
                } });
            } });
        } }, delay);
    }

    private static String extraKey(ShelfItem item) {
        if (item.youtubeExtra.music()) return HomeActivity.feedId(item);
        return titleKey(item.youtubeSubject, item.trailerYear);
    }

    private static String titleKey(String title, int year) {
        return YouTubeTileRules.normalize(title) + "|" + year;
    }

    private static Map<String, Film> eligibleTitles(Context app, Batch batch) {
        Map<String, Film> out = new LinkedHashMap<>();
        for (Watchlist.Entry saved : WatchlistStore.get(app, batch.profile).entries())
            out.put(titleKey(saved.title, saved.year), new Film(saved.title, saved.year, null, null));
        for (String[] row : HistoryDb.get(app).likedTitles(batch.profile, batch.mode)) {
            int year = Integer.parseInt(row[2]);
            String key = titleKey(row[0], year);
            out.put(key, new Film(row[0], year, row[1], TrailerParent.verified(row[3])));
        }
        return out;
    }

    private void findFilm(Context app, Feeds feeds, Batch batch, List<Film> films, List<ShelfItem> found) {
        if (films.isEmpty()) return;
        Film film = films.get(Math.floorMod(batch.filmTurn++, films.size()));
        ShelfItem title = new ShelfItem();
        title.title = film.title;
        title.trailerYear = film.year;
        title.kind = film.kind;
        JSONObject cached = Credits.cachedTitle(app, title);
        JSONObject consensus = cached == null ? null : cached.optJSONObject("consensus");
        String id = film.id == null ? DiscoveryMetadata.titleParent(title, consensus) : film.id;
        Set<String> studios = null;
        for (AreaFinder.Video video : search(feeds, film.title + " behind the scenes making of featurette")) {
            if (video.ageRestricted || !YouTubeTileRules.filmExtra(video.title, video.duration, film.title, true, true)) continue;
            boolean official = Providers.get(app).officialFilmChannel(video.channelId);
            if (!official && video.verified && !video.artist && DiscoveryMetadata.channelId(video.channelId)) {
                if (studios == null) studios = Credits.titleStudios(feeds.trending.key("tmdb_api_key"), id, film.title, film.year);
                official = studios.contains(YouTubeTileRules.normalize(video.channel));
            }
            if (!official) continue;
            ShelfItem item = extra(video, YouTubeTileRules.Extra.FILM, film.title);
            item.source = RSS;
            item.trailerTitle = film.title;
            item.trailerYear = film.year;
            item.catalogueId = id;
            String kind = film.kind == null ? Credits.character(consensus, "kind") : film.kind;
            item.kind = kind == null ? MetadataConsensus.MOVIE : kind;
            found.add(item);
            return;
        }
    }

    private void findArtist(Context app, Feeds feeds, Batch batch, List<ShelfItem> found) {
        if (batch.artists.isEmpty()) return;
        List<Map.Entry<String, String>> artists = new ArrayList<>(batch.artists.entrySet());
        int turn = batch.artistTurn++;
        int index = Math.floorMod(turn, artists.size());
        int query = Math.floorMod(Math.floorDiv(turn, artists.size()) + index, ARTIST_QUERIES.length);
        Map.Entry<String, String> artist = artists.get(index);
        String name = artist.getKey(), id = artist.getValue();
        if (id.isEmpty()) {
            id = feeds.music.officialChannel(app, name);
            if (id != null) {
                batch.artists.put(name, id);
                batch.artistIds.add(id);
            }
        }
        List<String[]> outlets = outlets(app, batch);
        if (query == 0 && id != null && (batch.verifiedArtists.contains(id)
                || id.equals(feeds.music.officialChannel(app, name)))) {
            batch.verifiedArtists.add(id);
            collectRss(feeds, found, name, id, name, true);
            if (batch.related < 4) {
                for (ChannelSearch.Candidate related : feeds.trending.featuredArtists(id)) {
                    if (batch.related >= 4) break;
                    if (!batch.artists.containsKey(related.title)) {
                        batch.artists.put(related.title, related.id);
                        batch.artistIds.add(related.id);
                        batch.verifiedArtists.add(related.id);
                        batch.related++;
                    }
                }
            }
        }
        if (query == 1 && !labelIds.isEmpty()) {
            List<String> labels;
            synchronized (labelIds) { labels = new ArrayList<>(labelIds); }
            collectRss(feeds, found, name, labels.get(Math.floorMod(turn, labels.size())), "", false);
        }
        int encountered = 0;
        for (AreaFinder.Video video : search(feeds, name + ARTIST_QUERIES[query])) {
            if (encountered++ >= 18) break;
            if (video.ageRestricted) continue;
            boolean artistChannel = video.artist && (video.channelId.equals(id) || ChannelSearch.nameMatch(name, video.channel) == 80);
            String role = video.verified ? officialRole(outlets, video) : "";
            boolean label = "label".equals(role);
            YouTubeTileRules.Extra kind = YouTubeTileRules.musicExtra(video.title, null, name, artistChannel || label,
                    artistChannel || label && YouTubeTileRules.mentions(video.title, name));
            if (kind == null) kind = YouTubeTileRules.artistMoment(video.title, video.duration, name, video.verified,
                    "award".equals(role), "interview".equals(role), artistChannel || !role.isEmpty());
            if (kind != null) found.add(extra(video, kind, name));
            if (found.size() >= 5) break;
        }
    }

    private void collectRss(Feeds feeds, List<ShelfItem> found, String artist, String id, String channel, boolean isArtist) {
        for (ShelfItem item : feeds.trending.fetchChannels(new String[][]{{id, channel}}, false, RSS, 15, "")) {
            if (!MusicRules.videoId(item.youtubeId) || !isArtist && !YouTubeTileRules.mentions(item.title, artist)) continue;
            YouTubeTileRules.Extra kind = YouTubeTileRules.musicExtra(item.title, item.youtubeDescription, artist, true, true);
            if (kind == null) continue;
            item.youtubeExtra = kind;
            item.youtubeSubject = artist;
            item.kind = "video";
            item.subtitle = item.youtubePillLabel();
            found.add(item);
            if (found.size() >= 3) return;
        }
    }

    private static List<AreaFinder.Video> search(Feeds feeds, String query) {
        String page = feeds.trending.searchPage(query);
        return page == null ? Collections.<AreaFinder.Video>emptyList() : AreaFinder.parse(page, 60);
    }

    private static ShelfItem extra(AreaFinder.Video video, YouTubeTileRules.Extra type, String subject) {
        ShelfItem item = TrendingClient.modeVideos(Collections.singletonList(video), 1).get(0);
        item.youtubeExtra = type;
        item.youtubeSubject = subject;
        item.subtitle = item.youtubePillLabel();
        return item;
    }

    private static List<String[]> outlets(Context app, Batch batch) {
        if (batch.outlets == null) {
            batch.outlets = new ArrayList<>();
            try (InputStream input = app.getAssets().open("youtube_tile_channels.json")) {
                JSONArray rows = new JSONArray(new String(Net.readAll(input), StandardCharsets.UTF_8));
                for (int i = 0; i < rows.length(); i++) {
                    JSONArray row = rows.getJSONArray(i);
                    batch.outlets.add(new String[]{row.getString(0), row.getString(1), row.getString(2)});
                }
            } catch (Exception error) {
                Log.w(TrendingClient.TAG, "Could not load YouTube tile channels", error);
            }
        }
        return batch.outlets;
    }

    private String officialRole(List<String[]> outlets, AreaFinder.Video video) {
        if (!DiscoveryMetadata.channelId(video.channelId)) return "";
        for (String[] outlet : outlets) {
            if (ChannelSearch.nameMatch(outlet[2], video.channel) != 80) continue;
            String id = officialIds.get(outlet[1]);
            if (id == null) {
                try {
                    String page = Net.html("https://www.youtube.com/" + outlet[1], Providers.browserHeaders(), true);
                    id = ChannelSearch.officialPageId(page, outlet[2]);
                    if (id != null) officialIds.put(outlet[1], id);
                } catch (Exception ignored) { /* Require identity evidence before accepting the result. */ }
            }
            if (video.channelId.equals(id)) {
                if ("label".equals(outlet[0])) labelIds.add(id);
                return outlet[0];
            }
        }
        return "";
    }

    private static final class Film {
        final String title, kind, id;
        final int year;

        Film(String title, int year, String kind, String id) {
            this.title = title;
            this.year = year;
            this.kind = kind;
            this.id = id;
        }
    }

    private static final class Batch {
        final String profile, mode, signature;
        final Map<String, String> artists = new LinkedHashMap<>();
        final Set<String> artistIds = Collections.synchronizedSet(new HashSet<String>());
        final Set<String> verifiedArtists = new HashSet<>();
        List<String[]> outlets;
        volatile List<ShelfItem> extras = Collections.emptyList();
        int artistTurn, filmTurn, related, titleVersion;

        Batch(String profile, String mode, ModeTastes tastes) {
            this.profile = profile;
            this.mode = mode;
            signature = tastes.artists.toString();
            for (String saved : tastes.artists) {
                String[] fields = saved.split("\\|", 2);
                if (fields.length != 2 || fields[1].isEmpty()) continue;
                artists.put(fields[1], fields[0]);
                if (DiscoveryMetadata.channelId(fields[0])) artistIds.add(fields[0]);
            }
        }

        boolean matches(String profile, String mode, ModeTastes tastes) {
            return this.profile.equals(profile) && this.mode.equals(mode) && signature.equals(tastes.artists.toString());
        }
    }
}
