package com.homeswitch.launcher;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Builds music pools from verified RSS channels and the active mode's For You history. */
final class MusicFeeds {
    private static final int RADIO_POOL = 60, DISCOVERY_POOL = 48, SHARED_POOL = 24;
    private static final long RECHECK_MS = 30 * 60_000L;
    private static final Function<ShelfItem, String> VIDEO_ID = new Function<ShelfItem, String>() {
        @Override public String apply(ShelfItem item) { return item.youtubeId; }
    };

    private static final Object MIX_CACHE_LOCK = new Object();
    private final LruCache<String, Curator> curators = new LruCache<>(100);
    private volatile Batch active;
    private List<ShelfItem> normal = Collections.emptyList();
    private long normalCheckedAt;
    private final LruCache<String, Discovery> discoveries = new LruCache<>(12);
    private Discovery discovering;
    private boolean resolvingVideo;
    private boolean radioTurn = true;
    private org.json.JSONArray fanCatalogue;
    private final Handler main = new Handler(Looper.getMainLooper());

    List<ShelfItem> items(String profile, String mode) {
        Batch batch = active;
        boolean scoped = batch != null && batch.matches(profile, mode);
        List<ShelfItem> pool = scoped && !batch.items.isEmpty() ? batch.items : normal;
        List<ShelfItem> allowed = new ArrayList<>();
        for (ShelfItem item : pool)
            if (MusicVideoSearch.allowed(item, scoped && (mixDiscoveryEnabled(batch) || item.mix() && MixRules.djVisual(item.title)))
                    && (!scoped || !avoided(item, batch.discovery.avoid)
                        && !vibeOnly(item, batch.tastes))) allowed.add(item);
        return allowed;
    }

    List<MusicVibe> vibes(String profile, String mode) {
        Batch batch = active;
        return batch != null && batch.matches(profile, mode) ? batch.vibes : Collections.<MusicVibe>emptyList();
    }

    static boolean vibeOnly(ShelfItem item, ModeTastes tastes) {
        VibeSeed seed = seed(item, tastes);
        return seed != null && seed.play == VibeSeed.Play.NEVER;
    }

    static VibeSeed seed(ShelfItem item, ModeTastes tastes) {
        VibeSeed match = tastes.song(item.musicRecordingKey, item.youtubeId);
        if (match != null && match.play == VibeSeed.Play.NEVER || !item.music() || item.mix()) return match;
        SongMatch.Upload upload = new SongMatch.Upload(item.channelName, item.title, MusicVideoSearch.upload(item));
        VibeSeed alternate = tastes.song(SongVideo.recordingKey(upload.artist, upload.title), item.youtubeId);
        return alternate == null ? match : alternate;
    }

    static List<VibeSeed> searchSongs(Context app, String query) throws IOException {
        List<VibeSeed> songs = new ArrayList<>();
        try {
            for (MusicRadio.Track track : MusicVibeSource.search(new Deezer(app, new java.util.function.BooleanSupplier() {
                @Override public boolean getAsBoolean() { return !Net.offline(); }
            }), query)) {
                VibeSeed song = new VibeSeed(track.artist.name, track.title);
                song.deezerTrackId = track.deezerId;
                songs.add(song);
            }
        } catch (IOException | IllegalArgumentException ignored) { }
        String page = Feeds.get(app).trending.searchPage(query);
        if (page == null) return songs;
        Set<String> keys = new HashSet<>();
        for (VibeSeed song : songs) keys.add(song.key);
        List<AreaFinder.Video> videos;
        try { videos = AreaFinder.parse(page, 1); }
        catch (IllegalArgumentException ignored) { return songs; }
        for (AreaFinder.Video video : videos) {
            if ((!SongVideo.isTopic(video.channel) && !video.artist
                    && !(video.verified && SongVideo.officialTier(video.title) != null))
                    || video.ageRestricted || !SongVideo.track(video.title, video.duration)) continue;
            String artist = SongVideo.isTopic(video.channel)
                    ? video.channel.replaceFirst("(?i)\\s*[-–—]\\s*topic$", "") : video.channel;
            VibeSeed song = new VibeSeed(artist, SongVideo.title(video.title, artist));
            if (song.key == null || !keys.add(song.key)) continue;
            song.youtubeIds.add(video.id);
            songs.add(song);
            if (songs.size() >= 20) break;
        }
        return songs;
    }

    private void loadVibes(final Context app, final Feeds feeds, final Batch batch, List<ShelfItem> known) {
        final List<MusicVibe> vibes = new ArrayList<>();
        final List<ShelfItem> songs = new ArrayList<>();
        Deezer source = new Deezer(app, new java.util.function.BooleanSupplier() {
            @Override public boolean getAsBoolean() { return active == batch && feeds.online(); }
        }, MusicVibeSource.TTL);
        for (VibeSeed seed : batch.tastes.songs) {
            if (active != batch) return;
            MusicVibe vibe = MusicVibe.fallback(seed);
            ShelfItem video = null;
            AreaFinder.Video upload = null;
            for (String id : seed.youtubeIds) {
                upload = cachedSeedUpload(app, id);
                if (upload == null) continue;
                if (seed.play != VibeSeed.Play.NEVER) video = explicitSeedVideo(seed, upload, vibe.song.genre);
                break;
            }
            try {
                MusicVibeSource.Result result = MusicVibeSource.resolve(source, seed,
                        upload == null ? null : upload.channel, upload == null ? seed.title : upload.title);
                vibe = result.vibe;
                if (result.recording == null && seed.youtubeIds.isEmpty()) {
                    AreaFinder.Video match = MusicVibeSource.youtubeMatch(
                            feeds.trending.searchPage(seed.artist + " " + seed.title), seed);
                    if (match != null) {
                        vibe = MusicVibe.youtube(seed, vibe.song.genre, match.channel, match.title, vibe.neighbours);
                        if (seed.play != VibeSeed.Play.NEVER) {
                            AreaFinder.Video verified = seedUpload(match.id);
                            if (verified != null) video = explicitSeedVideo(seed, verified, vibe.song.genre);
                        }
                    }
                }
                try { result.enrich(source, 6); }
                catch (IOException ignored) { }
                if (seed.play != VibeSeed.Play.NEVER && video == null && seed.youtubeIds.isEmpty()
                        && result.recording != null)
                    video = new MusicVideoSearch(result.recording).resolve(app, feeds.trending, known, false);
                int count = 0, checked = 0;
                for (MusicRadio.Track candidate : result.ranked()) {
                    if (count >= 3 || checked >= 8 || active != batch || result.score(candidate) <= 0) break;
                    if (batch.tastes.song(candidate.key, null) != null || MusicRadio.avoided(candidate, batch.discovery.avoid))
                        continue;
                    checked++;
                    ShelfItem similar = resolveRadioTrack(app, feeds, known, Collections.<String>emptySet(), candidate);
                    if (similar != null) {
                        songs.add(similar);
                        count++;
                    }
                }
            } catch (IOException | RuntimeException e) {
                android.util.Log.d(TrendingClient.TAG, "Song vibe unavailable for " + seed.title, e);
            }
            vibes.add(vibe);
            if (video != null) {
                video.musicRecordingKey = seed.key;
                video.musicGenre = vibe.song.genre;
                video.musicExplicit = vibe.song.explicit;
                songs.add(0, video);
            }
        }
        main.post(new Runnable() { @Override public void run() {
            if (active != batch) return;
            batch.vibes = vibes;
            batch.seedSongs = songs;
            batch.items = combine(batch);
            feeds.musicDiscoveryChanged();
        } });
    }

    private static AreaFinder.Video cachedSeedUpload(Context app, String id) {
        android.content.SharedPreferences cache = MusicArtwork.cache(app);
        String key = "seed-upload|" + id;
        JSONObject saved = MusicArtwork.cached(cache, key);
        if (saved != null) return new AreaFinder.Video(id, saved.optString("title"),
                saved.optString("channelId"), saved.optString("channel"), 0, saved.optInt("seconds"), false, false);
        AreaFinder.Video upload = seedUpload(id);
        if (upload != null) try {
            JSONObject entry = new JSONObject().put("at", System.currentTimeMillis()).put("title", upload.title)
                    .put("channel", upload.channel).put("channelId", upload.channelId).put("seconds", upload.duration);
            MetadataPrefs.save(cache, MetadataPrefs.MUSIC_ARTWORK, cache.edit().putString(key, entry.toString()));
        } catch (org.json.JSONException ignored) { }
        return upload;
    }

    private static AreaFinder.Video seedUpload(String id) {
        try {
            return MixYouTube.playableTrack(Net.html("https://www.youtube.com/watch?v=" + id,
                    Providers.browserHeaders(), true), id);
        } catch (IOException | IllegalArgumentException ignored) {
            return null;
        }
    }

    private static ShelfItem explicitSeedVideo(VibeSeed seed, AreaFinder.Video upload, String genre) {
        ShelfItem video = searchSong(upload, genre, seed.artist);
        video.title = seed.title;
        video.musicRecordingKey = seed.key;
        video.musicTrackVerified = true;
        if (upload.artist || upload.verified || upload.channelId != null
                && upload.channelId.equals(SongVideo.knownOfficialChannel(seed.artist)))
            video.musicArtistChannel = upload.channelId;
        if (SongVideo.unreleasedTitle(upload, seed.artist) != null) video.musicVersion = SongVideo.UNRELEASED;
        return video;
    }

    static ShelfItem preferredSeedUpload(ShelfItem source, VibeSeed seed, String after, Set<String> excluded) {
        if (seed.play == VibeSeed.Play.NEVER) return null;
        for (String id : seed.uploadsAfter(after)) {
            if (excluded.contains(id)) continue;
            AreaFinder.Video upload = seedUpload(id);
            if (upload == null) continue;
            ShelfItem found = explicitSeedVideo(seed, upload, source.musicGenre);
            found.musicExplicit = source.musicExplicit;
            return found;
        }
        return null;
    }

    void resolveSeedUpload(final ShelfItem source, final VibeSeed seed, final String after,
                           final Set<String> excluded, final VideoReady ready) {
        Workers.NETWORK.execute(new Runnable() { @Override public void run() {
            final ShelfItem found = preferredSeedUpload(source, seed, after, excluded);
            main.post(new Runnable() { @Override public void run() { ready.ready(found); } });
        } });
    }

    boolean loading(String profile, String mode) {
        Batch batch = active;
        return batch != null && batch.matches(profile, mode) && batch.loading;
    }

    void sync(final Context app, final Feeds feeds, final String profile, final String mode, final ModeTastes preferences) {
        final boolean couple = ViewingModes.COUPLE.equals(mode);
        final String partner = couple ? ModePrefs.couplePartner(app, profile) : "";
        final ModeTastes tastes = couple ? ModeTastes.load(preferences.save()) : preferences;
        if (couple) {
            tastes.musicGenres.add("rnb");
            if (!partner.isEmpty()) {
                ModeTastes other = ModePrefs.tastes(app, profile, partner);
                tastes.musicGenres.addAll(other.musicGenres);
                tastes.artists.addAll(other.artists);
                for (VibeSeed song : other.songs) tastes.addSong(song);
            }
        }
        android.content.pm.PackageManager pm = app.getPackageManager();
        if (pm.getLeanbackLaunchIntentForPackage(MusicRules.PACKAGE) == null
                && pm.getLaunchIntentForPackage(MusicRules.PACKAGE) == null) {
            active = null;
            return;
        }
        final boolean forYou = AppPrefs.p(app).getBoolean("forYou", true);
        final ViewingModes.Mode source = SharedLikes.source(ModePrefs.get(app, profile), mode, tastes);
        final MusicSequence.Channel station = ModePrefs.channel(app, profile, mode);
        String signature = tastes.artists.toString() + tastes.musicGenres + forYou + "|" + station.name()
                + "|" + tastes.shareFrom + "|" + tastes.shareGenres + "|" + tastes.shareExclude + "|" + tastes.shareArtists
                + "|" + tastes.avoidArtists + "|" + (source == null ? "" : source.name) + "|" + partner;
        StringBuilder songSignature = new StringBuilder(signature);
        for (VibeSeed song : tastes.songs) song.write(songSignature);
        signature = songSignature.toString();
        long now = SystemClock.elapsedRealtime();
        boolean online = feeds.online();
        Batch previous = active;
        boolean same = previous != null && previous.matches(profile, mode) && signature.equals(previous.signature);
        if (same && (previous.loading || previous.online == online && now - previous.checkedAt < RECHECK_MS)) {
            if (online) maybeDiscover(app, feeds, previous);
            return;
        }

        String scope = ModeTastes.scope(profile, mode);
        Discovery discovery = discoveries.get(scope);
        if (discovery == null || !signature.equals(discovery.signature)) {
            discovery = new Discovery(signature, tastes);
            discoveries.put(scope, discovery);
        }
        final Batch batch = new Batch(profile, mode, signature, online, now, tastes, discovery, station);
        if (same) {
            batch.items = previous.items;
            batch.base = previous.base;
            batch.shared = previous.shared;
            batch.coupleSources = previous.coupleSources;
            batch.seedSongs = previous.seedSongs;
            batch.vibes = previous.vibes;
        }
        else if (!discovery.items.isEmpty() || !discovery.radioItems.isEmpty() || !discovery.followItems.isEmpty()) {
            batch.base = stationSongs(normal, station);
            batch.items = combine(batch);
        }
        active = batch;
        if (online) maybeDiscover(app, feeds, batch);
        final ModeCatalogue catalogue = ModeCatalogue.get(app);
        final boolean refreshNormal = online && (normal.isEmpty() || now - normalCheckedAt >= RECHECK_MS);
        ForYouStore.submit(app, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                final Map<String, ModeCatalogue.Card> knownGenres = new LinkedHashMap<>();
                final Map<String, String[]> genres = new LinkedHashMap<>();
                final Map<String, String[]> seeds = new LinkedHashMap<>();
                long now = System.currentTimeMillis();
                for (ModeCatalogue.Card genre : catalogue.musicGenres) {
                    for (String[] channel : genre.channels) {
                        if (!knownGenres.containsKey(channel[0])) knownGenres.put(channel[0], genre);
                        String[] source = {channel[0], channel[1], genre.title};
                        if (tastes.musicGenres.contains(genre.id) || station.catalogueId.equals(genre.id))
                            genres.put(channel[0], source);
                        if (forYou && tastes.artists.isEmpty() && seeds.size() < 4   // same cold start for every mode
                                && (feed.affinity("channel:" + channel[0], now) > 0
                                        || feed.affinity("genre:" + genre.title, now) > 0)) seeds.put(channel[0], source);
                    }
                }
                final Map<String, String[]> favourites = new LinkedHashMap<>();
                for (String saved : tastes.artists) {
                    String[] artist = saved.split("\\|", 2);
                    if (artist.length != 2 || artist[1].isEmpty()) continue;
                    if (artist[0].isEmpty()) continue; // Resolve the owner's seeded names on the network worker.
                    if (!artist[0].matches("UC[A-Za-z0-9_-]{22}")) continue;
                    ModeCatalogue.Card genre = knownGenres.get(artist[0]);
                    String title = genre == null ? OwnerMusic.genre(artist[1]) : genre.title;
                    favourites.put(artist[0], new String[]{artist[0], artist[1], title});
                }
                for (String[] seed : seeds.values()) if (!genres.containsKey(seed[0])) genres.put(seed[0], seed);

                final List<ShelfItem> played = new ArrayList<>();
                for (Map.Entry<String, String> entry : feed.music.entrySet()) {
                    if (feed.vote(entry.getKey()) < 0) continue;
                    try {
                        ShelfItem item = ShelfItem.fromJson(new JSONObject(entry.getValue()));
                        String recording = HistoryDb.recordingKey(item);
                        MusicListening.Chance chance = recording == null ? null : feed.full.chances.get(recording);
                        if ((forYou || chance != null && !chance.used && chance.coolingDown(now))
                                && item.music() && MusicRules.videoId(item.youtubeId)
                                && MusicVideoSearch.allowed(item, mixDiscoveryEnabled(batch))) played.add(item);
                    } catch (org.json.JSONException ignored) { }
                }
                Collections.reverse(played);
                if (forYou) {
                    Set<String> ids = new HashSet<>();
                    for (ShelfItem item : played) ids.add(item.youtubeId);
                    for (ForYou.Vote vote : feed.likedSongs()) {
                        ShelfItem song = likedSong(vote);
                        if (song != null && MusicVideoSearch.allowed(song, false) && ids.add(song.youtubeId)) played.add(song);
                        if (played.size() >= Feeds.MAX_LINKS) break;
                    }
                }
                final Map<String, Integer> coupleSources = new HashMap<>();
                final List<ShelfItem> shared = couple && forYou
                        ? coupleSongs(app, batch, partner, feed.dislikedVideos(), now, coupleSources)
                        : sharedSongs(app, batch, source, feed.dislikedVideos(), now);
                if (active != batch) return;
                main.post(new Runnable() { @Override public void run() {
                    if (active != batch) return;
                    batch.shared = shared;
                    batch.coupleSources = coupleSources;
                    batch.items = combine(batch);
                    if (source != null) batch.discovery.radioTasteDue = true;
                    if (!shared.isEmpty() || same && source != null) feeds.musicDiscoveryChanged();
                } });
                if (!batch.online) {
                    publish(app, feeds, batch, null, batch.base, Collections.<ShelfItem>emptyList(),
                            Collections.<ShelfItem>emptyList(), played);
                    return;
                }
                Workers.NETWORK.execute(new Runnable() { @Override public void run() {
                    List<ShelfItem> fallback = null;
                    List<ShelfItem> artists = new ArrayList<>(), genreSongs = new ArrayList<>();
                    if (active != batch) return;
                    for (String saved : batch.tastes.artists) {
                        if (active != batch) return;
                        if (!saved.startsWith("|")) continue;
                        String name = saved.substring(1);
                        String id = officialChannel(app, name);
                        if (id != null && !favourites.containsKey(id))
                            favourites.put(id, new String[]{id, name, OwnerMusic.genre(name)});
                    }
                    for (String[] artist : favourites.values()) fetch(feeds, batch, artists, artist, 2);
                    for (String[] artist : genres.values()) {
                        if (!favourites.containsKey(artist[0])) fetch(feeds, batch, genreSongs, artist, 1);
                    }
                    if (refreshNormal) {
                        fallback = new ArrayList<>();
                        Providers.Provider provider = Providers.get(app).forPackage(MusicRules.PACKAGE);
                        if (provider != null) for (String[] channel : provider.channels) {
                            ModeCatalogue.Card genre = knownGenres.get(channel[0]);
                            if (active != batch) break;
                            List<ShelfItem> found = feeds.trending.fetchMusicChannel(channel[0], channel[1],
                                    genre == null ? null : genre.title, 1);
                            feeds.catalogue.write(ContentCatalogue.MUSIC_VERIFIED, "", "", found);
                            fallback.addAll(found);
                        }
                    }
                    publish(app, feeds, batch, fallback, artists, genreSongs, Collections.<ShelfItem>emptyList(), played);
                    if (!batch.tastes.songs.isEmpty() && active == batch) {
                        List<ShelfItem> known = new ArrayList<>(artists);
                        known.addAll(genreSongs);
                        known.addAll(played);
                        loadVibes(app, feeds, batch, known);
                    }
                    if (favourites.isEmpty() || active != batch) return;
                    Map<String, String[]> related = new LinkedHashMap<>();
                    for (String[] artist : favourites.values()) {
                        if (active != batch || related.size() >= 4) break;
                        for (ChannelSearch.Candidate candidate : feeds.trending.featuredArtists(artist[0])) {
                            if (related.size() >= 4) break;
                            if (favourites.containsKey(candidate.id) || genres.containsKey(candidate.id)) continue;
                            ModeCatalogue.Card genre = knownGenres.get(candidate.id);
                            related.put(candidate.id, new String[]{candidate.id, candidate.title, genre == null ? null : genre.title});
                        }
                    }
                    // Use a new list so a main-thread publish can never see this list half-filled.
                    List<ShelfItem> relatedSongs = new ArrayList<>();
                    for (String[] artist : related.values()) fetch(feeds, batch, relatedSongs, artist, 1);
                    if (!relatedSongs.isEmpty()) publish(app, feeds, batch, null, artists, genreSongs, relatedSongs, played);
                } });
            }
        });
    }

    void clearHistory(final Context context, final Feeds feeds, final HistoryScope scope) {
        final Context app = context.getApplicationContext();
        main.post(new Runnable() { @Override public void run() {
            for (String key : discoveries.snapshot().keySet())
                if (scope.matchesRanking(key)) discoveries.remove(key);
            Batch batch = active;
            if (batch == null || !scope.matches(batch.profile, batch.mode)
                    && (batch.tastes.shareFrom.isEmpty() || !scope.matches(batch.profile, batch.tastes.shareFrom))
                    && !(ViewingModes.COUPLE.equals(batch.mode)
                        && (scope.matches(batch.profile, ViewingModes.DEFAULT)
                            || scope.matches(batch.profile, ModePrefs.couplePartner(app, batch.profile))))) return;
            active = null;
            String profile = AppPrefs.currentId(app);
            String mode = ModePrefs.get(app, profile).active.id;
            sync(app, feeds, profile, mode, ModePrefs.tastes(app, profile, mode));
        } });
    }

    static List<ChannelSearch.Candidate> channelSearch(String name) throws IOException {
        String url = "https://www.youtube.com/results?sp=EgIQAg%253D%253D&search_query=" + Net.enc(name);
        try {
            List<ChannelSearch.Candidate> results = ChannelSearch.extract(Net.get(url, null));
            if (!results.isEmpty()) return results;
        } catch (IOException | IllegalArgumentException ignored) { }
        return ChannelSearch.extract(Net.html(url, Providers.browserHeaders(), true));
    }

    String officialChannel(Context app, String name) {
        String known = SongVideo.knownOfficialChannel(name);
        if (known != null) return known;
        android.content.SharedPreferences cache = MusicArtwork.cache(app);
        String key = "official-channel|" + MusicRules.artistKey(name);
        JSONObject saved = MusicArtwork.cached(cache, key);
        if (saved != null) return saved.optString("id", null);
        try {
            for (ChannelSearch.Candidate channel : channelSearch(name)) {
                if (!channel.artist || !channel.id.matches("UC[A-Za-z0-9_-]{22}")
                        || ChannelSearch.nameMatch(name, channel.title) != 80) continue;
                JSONObject entry = new JSONObject().put("at", System.currentTimeMillis()).put("id", channel.id);
                MetadataPrefs.save(cache, MetadataPrefs.MUSIC_ARTWORK, cache.edit().putString(key, entry.toString()));
                return channel.id;
            }
        } catch (IOException | IllegalArgumentException | org.json.JSONException e) {
            android.util.Log.d(TrendingClient.TAG, "Official channel unavailable for " + name, e);
        }
        return null;
    }

    private void fetch(Feeds feeds, Batch batch, List<ShelfItem> into, String[] channel, int weight) {
        if (active != batch) return;
        List<ShelfItem> found = feeds.trending.fetchMusicChannel(channel[0], channel[1], channel[2], weight);
        feeds.catalogue.write(ContentCatalogue.MUSIC, batch.profile, batch.mode, found);
        into.addAll(found);
    }

    private void publish(final Context app, final Feeds feeds, final Batch batch, final List<ShelfItem> fallback,
                         final List<ShelfItem> favourites, final List<ShelfItem> genres,
                         final List<ShelfItem> similar, final List<ShelfItem> played) {
        main.post(new Runnable() { @Override public void run() {
            if (active != batch) return;
            if (fallback != null && !fallback.isEmpty()) {
                normal = fallback;
                normalCheckedAt = SystemClock.elapsedRealtime();
            }
            if (batch.online || batch.base.isEmpty())
                batch.base = MusicRules.pool(stationSongs(favourites, batch.station), stationSongs(genres, batch.station),
                        stationSongs(similar, batch.station), stationSongs(played, batch.station),
                        stationSongs(normal, batch.station), VIDEO_ID, Feeds.MAX_LINKS);
            batch.items = combine(batch);
            if (batch.loading) batch.discovery.radioDue = true;
            batch.loading = false;
            feeds.modeTileChanged(MusicRules.PACKAGE);
            maybeDiscover(app, feeds, batch);
        } });
    }

    void mixStarted(Context context, Feeds feeds, String profile, String mode, ShelfItem mix) {
        Batch batch = active;
        if (batch == null || !batch.matches(profile, mode) || mix.mixTracklist == null) return;
        Discovery state = batch.discovery;
        if (mix.youtubeId.equals(state.relatedMix)) return;
        state.relatedMix = mix.youtubeId;
        state.related.clear();
        Set<String> artists = new HashSet<>();
        for (MixTracklist.Track track : mix.mixTracklist.tracks) {
            if (state.related.size() >= 3) break;
            if (track.artist == null || track.confidence < .8 || state.avoid.matches(0, track.artist, track.title, null)
                    || !artists.add(MusicRules.artistKey(track.artist))) continue;
            state.related.add(new MusicDiscovery.Query(track.artist + " official music video",
                    track.artist, null, mix.musicGenre));
        }
        maybeDiscover(context.getApplicationContext(), feeds, batch);
    }

    void advanced(Context context, Feeds feeds, String profile, String mode) {
        Batch batch = active;
        if (batch == null || !batch.matches(profile, mode)) return;
        Discovery state = batch.discovery;
        state.rotation.advanced();
        if (++state.radioAdvances >= 2) {
            state.radioAdvances = 0;
            state.radioDue = true;
        }
        maybeDiscover(context.getApplicationContext(), feeds, batch);
    }

    void requestIfLow(Context context, Feeds feeds, String profile, String mode) {
        Batch batch = active;
        if (batch == null || !batch.matches(profile, mode)) return;
        Discovery state = batch.discovery;
        long now = SystemClock.elapsedRealtime();
        if (state.shortageAt > 0 && now - state.shortageAt < 8_000) return;
        state.shortageAt = now;
        if (discovering != state) state.rotation.request();
        state.radioDue = true;
        maybeDiscover(context.getApplicationContext(), feeds, batch);
    }

    private static boolean mixDiscoveryEnabled(Batch batch) {
        return mixDiscoveryEnabled(batch.mode, batch.tastes);
    }

    static boolean mixDiscoveryEnabled(String mode, ModeTastes tastes) {
        return ViewingModes.COUPLE.equals(mode) || !ViewingModes.DEFAULT.equals(mode) && !tastes.musicGenres.isEmpty();
    }

    interface VideoReady { void ready(ShelfItem item); }

    void resolveVideo(Context context, final TrendingClient trending, final ShelfItem item,
                      final List<ShelfItem> pool, final boolean liveDue,
                      final java.util.function.Predicate<ShelfItem> eligible, final VideoReady ready) {
        resolveVideo(context, trending, item, pool, liveDue, false, eligible, ready);
    }

    void resolveVideo(Context context, final TrendingClient trending, final ShelfItem item,
                      final List<ShelfItem> pool, final boolean liveDue, final boolean explicitOnly,
                      final java.util.function.Predicate<ShelfItem> eligible, final VideoReady ready) {
        if (item == null || !item.music() || item.mix()
                || eligible == null && !liveDue && !MusicVideoSearch.needed(item)) {
            ready.ready(item);
            return;
        }
        final Context app = context.getApplicationContext();
        Workers.MUSIC_VIDEO.execute(new Runnable() { @Override public void run() {
            ShelfItem resolved = null;
            try {
                resolved = new MusicVideoSearch(item).resolve(app, trending, pool, liveDue, explicitOnly, eligible);
            } catch (RuntimeException e) {
                android.util.Log.d(TrendingClient.TAG, "Music video unavailable", e);
            }
            final ShelfItem video = resolved;
            main.post(new Runnable() { @Override public void run() { ready.ready(video); } });
        } });
    }

    void tasteChanged(Context context, Feeds feeds, String profile, String mode) {
        Batch batch = active;
        if (batch == null || !batch.matches(profile, mode)) return;
        batch.discovery.radioTasteDue = true;
        maybeDiscover(context.getApplicationContext(), feeds, batch);
    }

    void followSong(Context context, Feeds feeds, String profile, String mode, ForYou.Item song) {
        Batch batch = active;
        if (batch == null || !batch.matches(profile, mode) || song.recording == null || song.song == null
                || song.recording.artist == null || song.recording.artist.isEmpty()) return;
        Discovery state = batch.discovery;
        MusicRadio.Artist artist = song.radio == null ? null : song.radio.artist;
        String key = artist == null ? song.recording.artist : MusicRules.artistKey(artist.name);
        String name = artist != null ? artist.name : song.creatorName == null ? key
                : song.creatorName.replaceFirst("(?i)(?:\\s*[-–—]\\s*topic|\\s*vevo)$", "");
        if (!key.equals(MusicRules.artistKey(name))) name = key;
        if (state.follow != null && key.equals(state.follow.key) && song.song.genre.equals(state.follow.song.genre)) return;
        state.follow = new Follow(key, name, artist, song.genre, song.song);
        state.followDue = true;
        state.followRetryAt = 0;
        maybeDiscover(context.getApplicationContext(), feeds, batch);
    }

    private void prefetchFollow(final Context app, final Feeds feeds, final Batch batch) {
        final Discovery state = batch.discovery;
        final Follow anchor = state.follow;
        final List<ShelfItem> pool = items(batch.profile, batch.mode);
        state.followDue = false;
        resolvingVideo = true;
        ForYouStore.submit(app, batch.profile, batch.mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                long now = System.currentTimeMillis();
                MusicTaste taste = new MusicTaste(batch.tastes.artists, feed, true, now);
                final Set<String> known = MusicTaste.knownArtists(feed, taste.seeds, now);
                final Set<String> disliked = feed.dislikedVideos();
                Workers.NETWORK.execute(new Runnable() { @Override public void run() {
                    MusicRadio.Neighbourhood area = null;
                    final List<ShelfItem> found = new ArrayList<>();
                    boolean failed = false;
                    try {
                        if (discovering(state) && state.follow == anchor) {
                            area = MusicRadio.neighbourhood(new Deezer(app, new java.util.function.BooleanSupplier() {
                                @Override public boolean getAsBoolean() {
                                    return discovering(state) && state.follow == anchor && feeds.online();
                                }
                            }), anchor.name, anchor.artist, anchor.genre);
                            if (area != null) resolveFollow(app, feeds, state, anchor, area, known, disliked, pool, found);
                        }
                    } catch (IOException | RuntimeException e) {
                        failed = true;
                        if (discovering(state) && state.follow == anchor)
                            android.util.Log.d(TrendingClient.TAG, "Music neighbourhood unavailable", e);
                    }
                    final MusicRadio.Neighbourhood result = area;
                    final boolean retry = failed;
                    ForYouStore.submit(app, batch.profile, batch.mode, false, new ForYouStore.Work() {
                        @Override public void run(ForYou feed) {
                            if (!retry && discovering(state)) feed.full.musicNeighbourhood(anchor.key, result);
                            main.post(new Runnable() { @Override public void run() {
                                finishFollow(app, feeds, state, anchor, retry, result, found);
                            } });
                        }
                    });
                } });
            }
        });
    }

    private void resolveFollow(Context app, Feeds feeds, Discovery state, final Follow anchor,
                               final MusicRadio.Neighbourhood area, final Set<String> known, Set<String> disliked,
                               List<ShelfItem> pool, List<ShelfItem> found) {
        final ModeCatalogue catalogue = ModeCatalogue.get(app);
        final Map<MusicRadio.Track, Double> scores = new HashMap<>();
        for (MusicRadio.Track track : area.tracks) {
            if (MusicRadio.avoided(track, state.avoid)) continue;
            String artist = MusicRules.artistKey(track.artist.name);
            MusicSequence.Song song = MusicSequence.infer(track.genre, catalogue.musicGenreBand(track.genre),
                    null, 0, null, track.artist.name, track.title, null, track.explicit);
            double compatibility = MusicGenre.score(anchor.song, song);
            if (compatibility == MusicGenre.BLOCKED) continue;
            double score = area.bonus(artist, anchor.song, song) + compatibility;
            if (area.related.contains(artist) && !known.contains(artist) && Math.abs(anchor.song.band - song.band) <= 1)
                score += 3;
            scores.put(track, score);
        }
        List<MusicRadio.Track> tracks = new ArrayList<>(area.tracks);
        tracks.retainAll(scores.keySet());
        Collections.sort(tracks, new java.util.Comparator<MusicRadio.Track>() {
            @Override public int compare(MusicRadio.Track a, MusicRadio.Track b) {
                return Double.compare(scores.get(b), scores.get(a));
            }
        });
        Set<String> available = new HashSet<>(), attempted = new HashSet<>();
        for (ShelfItem item : pool)
            if (item.musicRecordingKey != null && !disliked.contains(item.youtubeId)) available.add(item.musicRecordingKey);
        for (MusicRadio.Track track : tracks) {
            if (attempted.size() >= MusicRadio.PREFETCH || !discovering(state) || state.follow != anchor || !feeds.online()) break;
            if (available.contains(track.key) || !attempted.add(MusicRules.artistKey(track.artist.name))) continue;
            ShelfItem video = resolveRadioTrack(app, feeds, pool, disliked, track);
            if (video != null) found.add(video);
        }
    }

    private void finishFollow(final Context app, final Feeds feeds, final Discovery state, Follow anchor,
                              boolean retry, MusicRadio.Neighbourhood area, List<ShelfItem> found) {
        resolvingVideo = false;
        Batch current = active;
        if (current != null && current.discovery == state) {
            if (retry && state.follow == anchor) {
                state.followDue = true;
                state.followRetryAt = SystemClock.elapsedRealtime() + 60_000;
                main.postDelayed(new Runnable() { @Override public void run() {
                    if (discovering(state)) maybeDiscover(app, feeds, active);
                } }, 60_000);
            }
            for (ShelfItem item : found) {
                state.followItems.remove(item.youtubeId);
                state.followItems.put(item.youtubeId, item);
            }
            while (state.followItems.size() > 24) state.followItems.remove(state.followItems.keySet().iterator().next());
            if (area != null && (state.follow == anchor || !found.isEmpty())) {
                current.items = combine(current);
                feeds.musicDiscoveryChanged();
            }
        }
        maybeDiscover(app, feeds, current);
    }

    private void prefetchRadio(final Context app, final Feeds feeds, final Batch batch) {
        final Discovery state = batch.discovery;
        final boolean warm = state.radioDue || state.radioRetryAt > 0;
        state.radioDue = state.radioTasteDue = false;
        resolvingVideo = true;
        final List<ShelfItem> pool = items(batch.profile, batch.mode);
        final List<ShelfItem> resolved = state.radioItems;
        final Map<String, Long> sharedSeeds = new LinkedHashMap<>();
        for (ShelfItem item : batch.shared) {
            if (sharedSeeds.size() >= 3) break;
            sharedSeeds.putIfAbsent(item.channelName, item.musicDeezerArtist);
        }
        final List<String> selectedGenres = new ArrayList<>();
        MusicSequence.Channel station = ModePrefs.channel(app, batch.profile, batch.mode);
        for (ModeCatalogue.Card genre : ModeCatalogue.get(app).musicGenres) {
            if (station == MusicSequence.Channel.DEFAULT ? batch.tastes.musicGenres.contains(genre.id)
                    : station.accepts(genre.title)) selectedGenres.add(genre.title);
        }
        final boolean personalized = AppPrefs.p(app).getBoolean("forYou", true);
        ForYouStore.submit(app, batch.profile, batch.mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                final long now = System.currentTimeMillis();
                final MusicTaste taste = new MusicTaste(batch.tastes.artists, feed, personalized, now);
                final Set<String> disliked = feed.dislikedVideos();
                Workers.NETWORK.execute(new Runnable() { @Override public void run() {
                    final List<ShelfItem> found = new ArrayList<>();
                    boolean failed = false;
                    try {
                        if (discovering(state)) resolveRadio(app, feeds, state, pool, resolved, selectedGenres, taste, disliked, sharedSeeds, now, warm, found);
                    } catch (IOException | RuntimeException e) {
                        failed = true;
                        if (discovering(state)) android.util.Log.d(TrendingClient.TAG, "Music radio unavailable", e);
                        warmYouTube(app, feeds, state, pool, 0);
                    }
                    final boolean retry = failed;
                    main.post(new Runnable() { @Override public void run() {
                        resolvingVideo = false;
                        Batch current = active;
                        if (current != null && current.discovery == state) {
                            state.radioRetryAt = retry ? SystemClock.elapsedRealtime() + 60_000 : 0;
                            if (retry) main.postDelayed(new Runnable() { @Override public void run() {
                                Batch latest = active;
                                if (latest != null && latest.discovery == state && !Workers.lowPower())
                                    maybeDiscover(app, feeds, latest);
                            } }, 60_000);
                            Map<String, ShelfItem> updated = new LinkedHashMap<>();
                            for (ShelfItem item : state.radioItems)
                                if (state.stationKeys.contains(item.musicRadio.key)) updated.put(item.youtubeId, item);
                            for (ShelfItem item : found) updated.put(item.youtubeId, item);
                            List<ShelfItem> resolved = new ArrayList<>(updated.values());
                            if (resolved.size() > RADIO_POOL)
                                resolved = new ArrayList<>(resolved.subList(resolved.size() - RADIO_POOL, resolved.size()));
                            if (!resolved.equals(state.radioItems)) {
                                state.radioItems = resolved;
                                current.items = combine(current);
                                feeds.musicDiscoveryChanged();
                            }
                        }
                        maybeDiscover(app, feeds, current);
                    } });
                } });
            }
        });
    }

    private void resolveRadio(Context app, Feeds feeds, final Discovery state, List<ShelfItem> pool,
                              List<ShelfItem> resolved, List<String> genres, MusicTaste taste, Set<String> disliked,
                              Map<String, Long> sharedSeeds, long now, boolean warm, List<ShelfItem> found) throws IOException {
        List<String> wanted = taste.queries();
        if (!wanted.equals(state.stationSeeds) || !sharedSeeds.equals(state.sharedSeeds)
                || now - state.stationAt >= RECHECK_MS) {
            Deezer source = new Deezer(app, new java.util.function.BooleanSupplier() {
                @Override public boolean getAsBoolean() { return discovering(state) && feeds.online(); }
            });
            MusicRadio.Station station = MusicRadio.load(source, wanted, taste.heard, genres, now, sharedSeeds, state.avoid);
            addFanCandidates(app, source, station, genres, state.avoid);
            state.sharedSeeds = sharedSeeds;
            state.stationSeeds = new ArrayList<>(wanted);
            state.stationAt = now;
            state.pendingRadio.clear();
            Map<String, ShelfItem> previous = new LinkedHashMap<>();
            for (ShelfItem item : resolved) previous.put(item.musicRadio.key, item);
            Set<String> keys = new HashSet<>();
            for (MusicRadio.Track track : station.interleaved()) {
                if (MusicRadio.avoided(track, state.avoid)) continue;
                keys.add(track.key);
                ShelfItem cached = previous.get(track.key);
                if (cached != null && !disliked.contains(cached.youtubeId)) {
                    try {
                        ShelfItem updated = ShelfItem.fromJson(cached.toJson());
                        updated.musicGenre = track.genre;
                        updated.musicRadio = track;
                        updated.musicDeezerArtist = track.artist.id;
                        updated.musicExplicit |= track.explicit;
                        found.add(updated);
                        continue;
                    } catch (org.json.JSONException ignored) { }
                }
                state.pendingRadio.addLast(track);
            }
            state.stationKeys = keys;
        } else if (!warm) return;
        int attempted = 0;
        while (attempted < MusicRadio.PREFETCH && !state.pendingRadio.isEmpty() && discovering(state) && feeds.online()) {
            MusicRadio.Track track = state.pendingRadio.removeFirst();
            if (track.discoverOnly()
                    && taste.heard.contains(MusicRules.artistKey(track.artist.name))) continue;
            attempted++;
            ShelfItem video = resolveRadioTrack(app, feeds, pool, disliked, track);
            if (video != null) found.add(video);
        }
        warmYouTube(app, feeds, state, pool, attempted);
    }

    private void addFanCandidates(Context app, Deezer source, MusicRadio.Station station, List<String> genres,
                                  SharedLikes.Artists avoid) {
        if (fanCatalogue == null) {
            try (java.io.InputStream input = app.getAssets().open("artist_fan_tracks.json")) {
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[2048];
                for (int size; (size = input.read(buffer)) != -1; ) bytes.write(buffer, 0, size);
                fanCatalogue = new org.json.JSONArray(bytes.toString("UTF-8"));
            } catch (IOException | org.json.JSONException e) {
                fanCatalogue = new org.json.JSONArray();
            }
        }
        int attempts = 0;
        Map<Long, Integer> attemptedBySeed = new HashMap<>();
        for (int i = 0; i < fanCatalogue.length() && attempts < 8; i++) {
            org.json.JSONObject row = fanCatalogue.optJSONObject(i);
            if (row == null) continue;
            MusicRadio.Artist seed = null;
            for (MusicRadio.Artist artist : station.seeds)
                if (MusicRules.artistKey(artist.name).equals(MusicRules.artistKey(row.optString("seed")))) seed = artist;
            if (seed == null || attemptedBySeed.getOrDefault(seed.id, 0) >= 3) continue;
            String artistName = row.optString("artist"), title = row.optString("title");
            VibeSeed reference = new VibeSeed(artistName, title);
            if (reference.key == null || avoid.matches(0, artistName, title, null)) continue;
            attempts++;
            attemptedBySeed.put(seed.id, attemptedBySeed.getOrDefault(seed.id, 0) + 1);
            try {
                for (MusicRadio.Track track : MusicVibeSource.search(source, artistName + " " + title)) {
                    if (!reference.matches(track.key, null) || MusicRadio.avoided(track, avoid)) continue;
                    if (track.album == 0) break;
                    List<String> found = MusicRadio.genres(source.read("/album/" + track.album));
                    track.genre = MusicRadio.preferredGenre(found, genres);
                    if (track.genre == null) break;
                    boolean permitted = genres.isEmpty();
                    for (String genre : genres) permitted |= MusicSequence.genreFamily(MusicSequence.genreKey(genre))
                            .equals(MusicSequence.genreFamily(MusicSequence.genreKey(track.genre)));
                    if (!permitted) break;
                    MusicRadio.Track candidate = station.add(track, MusicRadio.Shelf.RADIO, seed);
                    candidate.fanSeed = seed;
                    break;
                }
            } catch (IOException e) {
                android.util.Log.d(TrendingClient.TAG, "Fan catalogue lookup unavailable", e);
                return;
            }
        }
    }

    static ShelfItem resolveRadioTrack(Context app, Feeds feeds, List<ShelfItem> pool, Set<String> disliked,
                                               MusicRadio.Track track) {
        try {
            ShelfItem video = new MusicVideoSearch(track).resolve(app, feeds.trending, pool, false);
            if (video != null && !disliked.contains(video.youtubeId)) {
                video.musicRadio = track;
                video.musicDeezerArtist = track.artist.id;
                return video;
            }
        } catch (RuntimeException e) {
            android.util.Log.d(TrendingClient.TAG, "Music video prefetch unavailable", e);
        }
        return null;
    }

    private void warmYouTube(Context app, Feeds feeds, Discovery state, List<ShelfItem> pool, int attempted) {
        for (ShelfItem item : pool) {
            if (attempted >= MusicRadio.PREFETCH || !discovering(state) || !feeds.online()) break;
            if (!MusicVideoSearch.needed(item)) continue;
            MusicVideoSearch search = new MusicVideoSearch(item);
            if (search.recording == null || state.warmed.get(search.recording) != null) continue;
            state.warmed.put(search.recording, Boolean.TRUE);
            attempted++;
            try {
                search.resolve(app, feeds.trending, pool, false);
            } catch (RuntimeException e) {
                android.util.Log.d(TrendingClient.TAG, "Music video prefetch unavailable", e);
            }
        }
    }

    int coupleSource(String profile, String mode, ShelfItem item) {
        Batch batch = active;
        if (!ViewingModes.COUPLE.equals(mode) || batch == null || !batch.matches(profile, mode)) return 0;
        String key = HistoryDb.recordingKey(item);
        int exact = batch.coupleSources.getOrDefault(key, 0);
        if (exact != 0 || item.channelName == null) return exact;
        return batch.coupleSources.getOrDefault("artist:" + MusicRules.artistKey(item.channelName), 0);
    }

    private static void markCoupleSource(Map<String, Integer> sources, String key, int source) {
        if (key != null) sources.put(key, sources.getOrDefault(key, 0) | source);
    }

    private static List<ShelfItem> coupleSongs(Context app, Batch batch, String partner, Set<String> disliked, long now,
                                              Map<String, Integer> sources) {
        List<ShelfItem> songs = new ArrayList<>();
        Set<String> recordings = new HashSet<>();
        SharedLikes.Artists blocked = new SharedLikes.Artists(batch.tastes.avoidArtists);
        try {
            HistoryDb db = HistoryDb.get(app);
            List<ForYou.Vote> owner = db.coupleLikes(batch.profile, ViewingModes.DEFAULT, now);
            List<ForYou.Vote> other = partner.isEmpty() ? Collections.<ForYou.Vote>emptyList()
                    : db.coupleLikes(batch.profile, partner, now);
            if (!partner.isEmpty()) for (VibeSeed seed : ModePrefs.tastes(app, batch.profile, partner).songs) {
                if (seed.play == VibeSeed.Play.NORMAL) markCoupleSource(sources, seed.key, 2);
            }
            for (int i = 0; i < Math.max(owner.size(), other.size()); i++) {
                if (i < owner.size()) addCoupleSong(owner.get(i), songs, recordings, disliked, blocked, sources, 1);
                if (i < other.size())
                    addCoupleSong(other.get(i), songs, recordings, disliked, blocked, sources, 2);
            }
        } catch (android.database.SQLException e) {
            android.util.Log.w(TrendingClient.TAG, "Could not read Couple Mode likes", e);
        }
        List<ShelfItem> stationMatches = stationSongs(songs, batch.station);
        if (stationMatches.size() <= SHARED_POOL) return stationMatches;
        // Rotate the bounded playback pool through the full library, keeping the two sources interleaved.
        long day = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault())
                .toLocalDate().toEpochDay();
        int start = (int) Math.floorMod(day * SHARED_POOL, (long) stationMatches.size());
        List<ShelfItem> window = new ArrayList<>(SHARED_POOL);
        for (int i = 0; i < SHARED_POOL; i++)
            window.add(stationMatches.get((start + i) % stationMatches.size()));
        return window;
    }

    private static void addCoupleSong(ForYou.Vote vote, List<ShelfItem> songs, Set<String> recordings,
                                      Set<String> disliked, SharedLikes.Artists blocked,
                                      Map<String, Integer> sources, int source) {
        ShelfItem item = likedSong(vote);
        if (item == null || disliked.contains(item.youtubeId) || avoided(item, blocked)
                || !MusicVideoSearch.allowed(item, false)) return;
        String key = item.musicRecordingKey == null ? item.youtubeId : item.musicRecordingKey;
        markCoupleSource(sources, HistoryDb.recordingKey(item), source);
        String artist = item.channelName == null ? "" : MusicRules.artistKey(item.channelName);
        if (!artist.isEmpty()) markCoupleSource(sources, "artist:" + artist, source);
        if (!recordings.add(key)) return;
        if (item.musicGenre == null && vote.musicFamily != null) item.musicGenre = MusicGenre.id(vote.musicFamily);
        songs.add(item);
    }

    private static List<ShelfItem> sharedSongs(Context app, Batch batch, ViewingModes.Mode source,
                                              Set<String> disliked, long now) {
        List<ShelfItem> songs = new ArrayList<>();
        if (source == null || batch.tastes.shareGenres.isEmpty() && batch.tastes.shareArtists.isEmpty()) return songs;
        Set<String> excluded = new HashSet<>(batch.tastes.shareExclude);
        excluded.addAll(batch.tastes.avoidArtists);
        SharedLikes.Artists blocked = new SharedLikes.Artists(excluded);
        SharedLikes.Artists always = new SharedLikes.Artists(batch.tastes.shareArtists);
        Set<String> seen = new HashSet<>();
        try {
            for (ForYou.Vote vote : HistoryDb.get(app).sharedLikes(batch.profile, source.id, now)) {
                if (!SharedLikes.eligible(vote, batch.tastes, blocked, always, now)) continue;
                ShelfItem item = likedSong(vote);
                if (item == null || disliked.contains(item.youtubeId) || !MusicVideoSearch.allowed(item, false)) continue;
                String key = item.musicRecordingKey == null ? item.youtubeId : item.musicRecordingKey;
                if (!seen.add(key)) continue;
                item.musicSharedFrom = source.name;
                if (item.musicGenre == null && vote.musicFamily != null) item.musicGenre = MusicGenre.id(vote.musicFamily);
                songs.add(item);
                if (songs.size() >= SHARED_POOL) break;
            }
        } catch (android.database.SQLException e) {
            android.util.Log.w(TrendingClient.TAG, "Could not read shared likes", e);
        }
        return songs;
    }

    boolean avoidMixTrack(String profile, String mode, MixTracklist.Track track, Context context) {
        Batch batch = active;
        ModeTastes tastes = batch != null && batch.matches(profile, mode) ? batch.tastes
                : ModePrefs.tastes(context, profile, mode);
        VibeSeed seed = tastes.song(track.recordingKey, null);
        if (seed != null && seed.play != VibeSeed.Play.NORMAL) return true;
        SharedLikes.Artists avoid = batch != null && batch.matches(profile, mode) ? batch.discovery.avoid
                : new SharedLikes.Artists(ModePrefs.tastes(context, profile, mode).avoidArtists);
        if (avoid.empty()) return false;
        JSONObject cached = SongDetailsCache.cachedMusic(MusicArtwork.cache(context), track.artist, track.title);
        return avoid.matches(cached == null ? 0 : cached.optLong("deezerArtistId"), track.artist, track.title, null);
    }

    static long deezerArtist(Context context, ShelfItem item) {
        if (item.musicDeezerArtist > 0) return item.musicDeezerArtist;
        if (item.mix()) return 0;
        JSONObject cached = SongDetailsCache.cachedMusic(context, item);
        return cached == null ? 0 : cached.optLong("deezerArtistId");
    }

    static boolean avoided(ShelfItem item, SharedLikes.Artists avoid) {
        return avoided(item, avoid, item.musicDeezerArtist);
    }

    static boolean avoided(ShelfItem item, SharedLikes.Artists avoid, long deezerArtist) {
        if (!item.music()) return false;
        return avoid.matches(deezerArtist, item.pillChannelName(), item.title, item.musicUploadTitle)
                || item.musicRadio != null && MusicRadio.avoided(item.musicRadio, avoid);
    }

    private static ShelfItem likedSong(ForYou.Vote vote) {
        if (!vote.id.startsWith("youtube:") || vote.musicTitle == null) return null;
        String id = vote.id.substring("youtube:".length());
        if (!MusicRules.videoId(id)) return null;
        ShelfItem item = new ShelfItem();
        item.youtubeId = id;
        item.source = "music";
        item.title = vote.musicTitle;
        item.subtitle = item.channelName = vote.musicArtist;
        item.musicGenre = vote.musicGenre;
        item.musicUploadTitle = vote.musicUpload;
        item.musicDeezerArtist = vote.musicArtistId;
        item.musicRecordingKey = vote.musicRecordingKey == null
                ? SongVideo.recordingKey(vote.musicArtist, vote.musicTitle) : vote.musicRecordingKey;
        item.imageUrl = "https://i.ytimg.com/vi/" + id + "/maxresdefault.jpg";
        item.openUri = "https://music.youtube.com/watch?v=" + id;
        item.openPackage = MusicRules.PACKAGE;
        return item;
    }

    private static List<ShelfItem> stationSongs(List<ShelfItem> songs, MusicSequence.Channel station) {
        if (station == MusicSequence.Channel.DEFAULT) return songs;
        List<ShelfItem> eligible = new ArrayList<>();
        for (ShelfItem song : songs)
            if (station.accepts(song.musicGenre, song.mix())) eligible.add(song);
        return eligible;
    }

    private static List<ShelfItem> combine(Batch batch) {
        Discovery state = batch.discovery;
        // Keep the last contribution for each video so radio evidence survives overlapping YouTube shelves.
        Map<String, ShelfItem> songs = new LinkedHashMap<>();
        for (ShelfItem item : batch.seedSongs) songs.put(item.youtubeId, item);
        for (ShelfItem item : batch.shared) songs.putIfAbsent(item.youtubeId, item);
        for (ShelfItem item : state.followItems.values())
            if (!songs.containsKey(item.youtubeId) && !avoided(item, state.avoid)) songs.put(item.youtubeId, item);
        int discoveryStart = Math.max(0, state.items.size() - DISCOVERY_POOL);
        for (int i = discoveryStart; i < state.items.size(); i++) {
            ShelfItem item = state.items.get(i);
            if (!avoided(item, state.avoid) && !sharedVideo(songs.get(item.youtubeId))) songs.put(item.youtubeId, item);
        }
        for (ShelfItem item : state.radioItems)
            if (!avoided(item, state.avoid) && !sharedVideo(songs.get(item.youtubeId))) songs.put(item.youtubeId, item);
        for (ShelfItem item : batch.base) {
            if (batch.station == MusicSequence.Channel.DEFAULT && songs.size() >= Feeds.MAX_LINKS) break;
            if (!avoided(item, state.avoid)) songs.putIfAbsent(item.youtubeId, item);
        }
        for (ShelfItem item : batch.seedSongs) songs.put(item.youtubeId, item);
        List<ShelfItem> combined = stationSongs(new ArrayList<>(songs.values()), batch.station);
        return combined.size() <= Feeds.MAX_LINKS ? combined
                : new ArrayList<>(combined.subList(0, Feeds.MAX_LINKS));
    }

    private static boolean sharedVideo(ShelfItem item) { return item != null && item.musicSharedFrom != null; }

    private void maybeDiscover(final Context app, final Feeds feeds, final Batch batch) {
        if (discovering != null || resolvingVideo) return;
        if (batch == null || !feeds.online() || Workers.lowPower()) return;
        final Discovery state = batch.discovery;
        long elapsed = SystemClock.elapsedRealtime();
        boolean shortage = state.shortageAt > 0 && elapsed - state.shortageAt < 60_000;
        long retryDelay = shortage ? Backoff.delayAfter(state.failures, 12_000, 45_000)
                : Backoff.delayAfter(state.failures);
        boolean canRetry = state.failures == 0 || elapsed >= state.failedAt + retryDelay;
        boolean youtubeDue = state.rotation.due() && canRetry;
        boolean radioDue = (state.radioDue || state.radioTasteDue || state.radioRetryAt > 0) && elapsed >= state.radioRetryAt;
        if (!batch.loading && state.followDue && elapsed >= state.followRetryAt) {
            prefetchFollow(app, feeds, batch);
            return;
        }
        if (!batch.loading && radioDue && (radioTurn || !youtubeDue)) {
            radioTurn = false;
            prefetchRadio(app, feeds, batch);
            return;
        }
        if (!state.rotation.due()) return;
        if (!canRetry) {
            if (!state.retryScheduled) {
                state.retryScheduled = true;
                main.postDelayed(new Runnable() { @Override public void run() {
                    state.retryScheduled = false;
                    Batch current = active;
                    if (current != null && current.discovery == state && !Workers.lowPower())
                        maybeDiscover(app, feeds, current);
                } }, state.failedAt + retryDelay - elapsed);
            }
            return;
        }

        final Map<String, String> channelGenres = new LinkedHashMap<>();
        final List<String> genres = new ArrayList<>(), mixGenres = new ArrayList<>();
        final Map<String, Integer> bands = new LinkedHashMap<>();
        final List<String> catalogueArtists = new ArrayList<>();
        final List<String[]> artists = new ArrayList<>();
        MusicSequence.Channel station = ModePrefs.channel(app, batch.profile, batch.mode);
        boolean specificStation = station != MusicSequence.Channel.DEFAULT;
        ModeCatalogue catalogue = ModeCatalogue.get(app);
        for (ModeCatalogue.Card genre : catalogue.musicGenres) {
            if (specificStation ? station.accepts(genre.title)
                    : batch.tastes.musicGenres.isEmpty() || batch.tastes.musicGenres.contains(genre.id))
                genres.add(genre.title);
            if (station == MusicSequence.Channel.AMAPIANO ? station.accepts(genre.title)
                    : batch.tastes.musicGenres.contains(genre.id)) {
                mixGenres.add(genre.title);
                bands.put(genre.title, genre.energy);
            }
            for (String[] channel : genre.channels) {
                channelGenres.putIfAbsent(channel[0], genre.title);
                catalogueArtists.add(channel[1]);
            }
        }
        for (String saved : batch.tastes.artists) {
            String[] artist = saved.split("\\|", 2);
            if (artist.length == 2 && !artist[1].isEmpty() && (artist[0].isEmpty()
                    || artist[0].matches("UC[A-Za-z0-9_-]{22}"))) {
                String genre = channelGenres.get(artist[0]);
                artists.add(new String[]{artist[0], artist[1], genre == null ? OwnerMusic.genre(artist[1]) : genre});
            }
        }
        if (ModePrefs.curatedGuestMode(app, batch.profile, batch.mode) && mixGenres.contains("Amapiano")
                && !mixGenres.contains("Private School Piano")) {
            mixGenres.add("Private School Piano");
            bands.put("Private School Piano", 1);
        }
        final MixRules.Taste taste = new MixRules.Taste(mixGenres, artists);
        long moodAt = System.currentTimeMillis();
        MusicSequence.Window window = ModePrefs.musicWindow(app, batch.profile, batch.mode, moodAt);
        MusicSequence.Target target = window.target;
        boolean partyShortage = shortage && target == MusicSequence.Target.PARTY;
        boolean couple = !specificStation && ViewingModes.COUPLE.equals(batch.mode);
        boolean quietCouple = couple && (target == MusicSequence.Target.CHILL || target == MusicSequence.Target.WIND_DOWN
                || target == MusicSequence.Target.NIGHT || target == MusicSequence.Target.MORNING);
        List<MusicDiscovery.Query> mixes = Collections.emptyList();
        if (!partyShortage && window.partyDj && (!specificStation || station == MusicSequence.Channel.AMAPIANO)) {
            List<String> djGenres = mixGenres.isEmpty() ? genres : mixGenres;
            mixes = MixRules.partyDjQueries(new MixRules.Taste(djGenres, artists));
        } else if (!partyShortage && target != MusicSequence.Target.PARTY
                && (!specificStation || station == MusicSequence.Channel.AMAPIANO)
                && mixDiscoveryEnabled(batch) && !mixGenres.isEmpty()) {
            mixes = MixRules.queries(taste, target, ModePrefs.musicMood(app, batch.profile, batch.mode, batch.tastes, moodAt));
            if (quietCouple) {
                mixes.add(0, new MusicDiscovery.Query("late night chill R&B slow jams mix tracklist",
                        null, null, "R&B", true));
            }
        }
        List<MusicDiscovery.Query> songs = MusicDiscovery.queries(artists, genres, java.util.Calendar.getInstance().get(java.util.Calendar.YEAR),
                target, shortage);
        if (!partyShortage && couple && (batch.tastes.musicGenres.contains("afrobeats") || batch.tastes.musicGenres.contains("congolese"))) {
            songs.add(0, new MusicDiscovery.Query("Nigerian Afrobeats R&B collaborations official music video",
                    null, null, "Afrobeats"));
            songs.add(1, new MusicDiscovery.Query("Afrobeats highlife crossover official music video",
                    null, null, "Afrobeats"));
        }
        if (quietCouple) {
            songs.add(0, new MusicDiscovery.Query("mellow R&B slow jams official music videos", null, null, "R&B"));
        }
        if (specificStation) {
            songs.removeIf(new java.util.function.Predicate<MusicDiscovery.Query>() {
                @Override public boolean test(MusicDiscovery.Query query) {
                    return !station.accepts(query.genre) || query.unreleased || query.text.endsWith(" live performance");
                }
            });
            if (songs.isEmpty()) songs.add(new MusicDiscovery.Query(
                    station.label + " official music videos", null, null, station.label));
        }
        boolean relatedTurn = !partyShortage && !specificStation && state.relatedTurn && !state.related.isEmpty();
        final MusicDiscovery.Query query = state.rotation.take(relatedTurn
                ? Collections.singletonList(state.related.peek()) : songs, mixes, relatedTurn);
        if (query != null && !query.mix) {
            if (relatedTurn) state.related.remove();
            state.relatedTurn = !state.relatedTurn;
        }
        if (query == null) {
            if (!radioTurn) {
                radioTurn = true;
                maybeDiscover(app, feeds, batch);
            }
            return;
        }
        radioTurn = true;
        final boolean mixesEnabled = !mixes.isEmpty();
        discovering = state;
        final Set<String> pool = new HashSet<>();
        for (ShelfItem item : items(batch.profile, batch.mode)) pool.add(item.youtubeId);
        ForYouStore.submit(app, batch.profile, batch.mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                long cutoff = System.currentTimeMillis() - MusicDiscovery.RECENT_MS;
                final Set<String> recent = HomeActivity.rotation(app,
                        ModeTastes.scope(batch.profile, batch.mode), MusicRules.PACKAGE).musicSeenSince(cutoff);
                final Set<String> excluded = new HashSet<>(pool);
                excluded.addAll(feed.dislikedVideos());
                for (Map.Entry<String, ForYou.Seen> entry : feed.history.entrySet()) {
                    String id = entry.getKey();
                    if (!id.startsWith("youtube:")) continue;
                    ForYou.Seen seen = entry.getValue();
                    if (Math.max(seen.impressed, Math.max(seen.watched, seen.played)) >= cutoff)
                        recent.add(id.substring("youtube:".length()));
                }
                excluded.addAll(recent);
                Workers.NETWORK.execute(new Runnable() { @Override public void run() {
                    search(app, feeds, state, query, channelGenres, taste, catalogueArtists, bands,
                            pool, recent, excluded, mixesEnabled, partyShortage);
                } });
            }
        });
    }

    private void search(final Context app, final Feeds feeds, final Discovery state, final MusicDiscovery.Query query,
                        Map<String, String> channelGenres, MixRules.Taste taste, List<String> catalogueArtists,
                        Map<String, Integer> bands, Set<String> pool, final Set<String> recent,
                        Set<String> excluded, boolean mixesEnabled, boolean partyShortage) {
        final List<ShelfItem> found = new ArrayList<>();
        boolean failed = false;
        try {
            if (discovering(state)) {
                String page = feeds.trending.searchPage(query.text);
                if (page == null) failed = true;
                else {
                    List<AreaFinder.Video> results = AreaFinder.parse(page);
                    if (mixesEnabled) for (AreaFinder.Video video : results)
                        if (MixYouTube.topic(video)) state.topics.put(video.channel, Boolean.TRUE);
                    if (query.mix) {
                        searchMixes(app, state, query, taste, catalogueArtists, bands, pool, excluded, results, found);
                    } else {
                        if (mixesEnabled) {
                            for (AreaFinder.Video video : results)
                                if (MixRules.candidate(video)) excluded.add(video.id);
                        }
                        for (AreaFinder.Video video : MusicDiscovery.select(query, results, excluded,
                                channelGenres.keySet(), MusicDiscovery.BATCH_SIZE)) {
                            String genre = query.genre == null ? channelGenres.get(video.channelId) : query.genre;
                            if (query.unreleased) {
                                String title = SongVideo.unreleasedTitle(video, query.artist);
                                if (title == null) continue;
                                int seconds = playableTrackSeconds(video.id);
                                if (seconds <= 0) continue;
                                ShelfItem song = searchSong(video, genre, query.artist);
                                song.musicSeconds = seconds;
                                song.musicTrackVerified = true;
                                song.title = title;
                                song.musicVersion = SongVideo.UNRELEASED;
                                song.musicVideoChannel = video.channel;
                                song.musicRecordingKey = SongVideo.recordingKey(query.artist, title);
                                found.add(song);
                            } else {
                                ShelfItem song = searchSong(video, genre, query.artist);
                                if (video.artist || video.verified || channelGenres.containsKey(video.channelId)
                                        || video.channelId.equals(query.channelId)) song.musicArtistChannel = video.channelId;
                                if (partyShortage && !verifyPartyUpload(song, video)) continue;
                                found.add(song);
                                if (partyShortage && found.size() >= SongReserve.SIZE) break;
                            }
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            failed = true;
            android.util.Log.d(TrendingClient.TAG, "Music search unavailable", e);
        }
        final Batch discoveredFor = active;
        if (discoveredFor != null && discoveredFor.discovery == state)
            feeds.catalogue.write(ContentCatalogue.MUSIC, discoveredFor.profile, discoveredFor.mode, found);
        final boolean failure = failed || found.isEmpty();
        main.post(new Runnable() { @Override public void run() {
            discovering = null;
            Batch current = active;
            if (current != null && current.discovery == state) {
                state.failedAt = failure ? SystemClock.elapsedRealtime() : 0;
                state.failures = failure ? state.failures + 1 : 0;
                List<ShelfItem> pool = items(current.profile, current.mode);
                Set<String> ids = new HashSet<>();
                for (ShelfItem item : pool) ids.add(item.youtubeId);
                List<ShelfItem> fresh = new ArrayList<>();
                for (ShelfItem item : found) if (ids.add(item.youtubeId)) fresh.add(item);
                if (!fresh.isEmpty()) {
                    state.recent = recent;
                    state.items = MusicDiscovery.append(state.items, fresh, recent, DISCOVERY_POOL, VIDEO_ID);
                    current.items = combine(current);
                    feeds.musicDiscoveryChanged();
                }
                android.util.Log.i(TrendingClient.TAG, "music refresh: +" + fresh.size() + " pool="
                        + items(current.profile, current.mode).size() + " query=\"" + query.text + "\"");
            }
            maybeDiscover(app, feeds, current);
        } });
    }

    private boolean discovering(Discovery state) {
        Batch current = active;
        return current != null && current.discovery == state;
    }

    private void searchMixes(Context app, Discovery state, MusicDiscovery.Query query, MixRules.Taste taste,
                             List<String> catalogueArtists, Map<String, Integer> bands, Set<String> pool,
                             Set<String> excluded, List<AreaFinder.Video> results, List<ShelfItem> found) {
        MixTracklist.Artists known = new MixTracklist.Artists();
        for (String[] artist : taste.artists) known.add(artist[1]);
        for (String artist : catalogueArtists) known.add(artist);
        for (String topic : state.topics.snapshot().keySet()) known.add(topic);
        SQLiteDatabase db = HistoryDb.get(app).getWritableDatabase();
        MixStore.expire(db, System.currentTimeMillis());
        Set<String> seen = new HashSet<>();
        int checked = 0;
        for (AreaFinder.Video video : results) {
            if (!discovering(state) || found.size() >= MusicDiscovery.BATCH_SIZE
                    || checked >= MusicDiscovery.BATCH_SIZE * 2) break;
            if (!MixRules.candidate(video) || !SongVideo.mixTitle(video.title, video.duration)
                    || excluded.contains(video.id) && !pool.contains(video.id)
                    || query.text.contains("live DJ set") && !MixRules.djVisual(video.title)
                    || !seen.add(video.id)) continue;
            checked++;
            try {
                ShelfItem item = loadMix(db, state, query, taste, bands, video, known, pool.contains(video.id));
                if (item != null) found.add(item);
            } catch (IOException | IllegalArgumentException e) {
                android.util.Log.d(TrendingClient.TAG, "Mix metadata unavailable for " + video.id, e);
            }
        }
    }

    private ShelfItem loadMix(SQLiteDatabase db, Discovery state, MusicDiscovery.Query query, MixRules.Taste taste,
                              Map<String, Integer> bands, AreaFinder.Video video, MixTracklist.Artists known,
                              boolean inPool) throws IOException {
        synchronized (MIX_CACHE_LOCK) {
            if (!discovering(state)) return null;
            long now = System.currentTimeMillis();
            MixStore.Entry cached = MixStore.read(db, video.id, now);
            if (inPool && cached != null) return null;
            if (!MixRules.trusted(video, 0) && !MixRules.trusted(video, subscribers(video.channelId, now))) return null;
            MixTracklist list = cached == null ? MixYouTube.tracklist(
                    Net.html("https://www.youtube.com/watch?v=" + video.id, Providers.browserHeaders(), true),
                    video, known) : cached.tracklist.withArtists(known);
            if (list == null) return null;
            String genre = taste.match(video.title, list.tracks, query.genre);
            if (genre == null) return null;
            int band = bands.getOrDefault(genre, 0);
            if (band == 0) band = MusicSequence.infer(genre, 0, null, 0, null, null, null, null).band;
            if (cached == null || list != cached.tracklist)
                MixStore.save(db, video, genre, band, new MixStore.Entry(cached == null ? now : cached.fetched, list));
            if (inPool) return null;
            ShelfItem mix = musicVideo(video, genre);
            mix.kind = MixRules.KIND;
            mix.musicBand = band;
            mix.mixTracklist = list;
            mix.mixFetched = cached == null ? now : cached.fetched;
            return mix;
        }
    }

    private long subscribers(String channel, long now) throws IOException {
        Curator cached = curators.get(channel);
        if (cached != null && now - cached.fetched < MixRules.TTL) return cached.subscribers;
        long count = MixYouTube.subscribers(Net.html("https://www.youtube.com/channel/" + channel,
                Providers.browserHeaders(), true), channel);
        if (count >= 0) curators.put(channel, new Curator(count, now));
        return count;
    }

    private static final class Curator {
        final long subscribers, fetched;

        Curator(long subscribers, long fetched) {
            this.subscribers = subscribers;
            this.fetched = fetched;
        }
    }

    static int playableTrackSeconds(String id) {
        try {
            return MixYouTube.playableTrackSeconds(Net.html("https://www.youtube.com/watch?v=" + id,
                    Providers.browserHeaders(), true), id);
        } catch (IOException | IllegalArgumentException e) {
            return 0;
        }
    }

    private static boolean verifyPartyUpload(ShelfItem song, AreaFinder.Video result) {
        if (!MusicVideoSearch.officialIdentity(song)
                || SongVideo.officialTier(result.title) != SongVideo.Tier.VIDEO) return false;
        AreaFinder.Video playable = seedUpload(result.id);
        if (playable == null || !result.channelId.equals(playable.channelId)
                || !SongVideo.savedIdentity(playable.title, playable.channel, song.channelName, song.title, true))
            return false;
        song.musicUploadTitle = playable.title;
        song.musicVideoChannel = playable.channel;
        song.musicSeconds = playable.duration;
        song.musicExplicitUpload |= playable.explicitLyrics;
        song.musicTrackVerified = true;
        return MusicVideoSearch.ready(song, false);
    }

    static ShelfItem searchSong(AreaFinder.Video video, String genre, String artist) {
        ShelfItem song = musicVideo(video, genre);
        song.musicVideoChannel = video.channel;
        song.channelName = song.subtitle = artist == null
                ? video.channel.replaceFirst("(?i)(?:\\s*[-–—]\\s*topic|\\s*vevo)$", "") : artist;
        song.title = MusicRules.songTitle(video.title, song.channelName);
        return song;
    }

    private static ShelfItem musicVideo(AreaFinder.Video video, String genre) {
        ShelfItem song = TrendingClient.modeVideos(Collections.singletonList(video), 1).get(0);
        song.source = "music";
        song.modeUpload = false;
        song.musicDiscovered = true;
        song.musicUploadTitle = video.title;
        song.musicExplicitUpload = video.explicitLyrics;
        song.musicSeconds = video.duration;
        song.musicGenre = genre;
        song.musicWeight = 2;
        song.openPackage = MusicRules.PACKAGE;
        song.openUri = "https://music.youtube.com/watch?v=" + video.id;
        return song;
    }

    private static final class Follow {
        final String key, name, genre;
        final MusicRadio.Artist artist;
        final MusicSequence.Song song;

        Follow(String key, String name, MusicRadio.Artist artist, String genre, MusicSequence.Song song) {
            this.key = key;
            this.name = name;
            this.artist = artist;
            this.genre = genre;
            this.song = song;
        }
    }

    private static final class Discovery {
        final String signature;
        final SharedLikes.Artists avoid;
        Map<String, Long> sharedSeeds = Collections.emptyMap();
        final MusicDiscovery rotation = new MusicDiscovery();
        final java.util.ArrayDeque<MusicDiscovery.Query> related = new java.util.ArrayDeque<>();
        String relatedMix;
        boolean relatedTurn = true;
        final LruCache<String, Boolean> topics = new LruCache<>(128), warmed = new LruCache<>(128);
        final ArrayDeque<MusicRadio.Track> pendingRadio = new ArrayDeque<>();
        final Map<String, ShelfItem> followItems = new LinkedHashMap<>();
        volatile Follow follow;
        boolean followDue;
        long followRetryAt;
        List<String> stationSeeds = Collections.emptyList();
        Set<String> stationKeys = Collections.emptySet();
        long stationAt, radioRetryAt;
        int radioAdvances;
        boolean radioDue, radioTasteDue;
        List<ShelfItem> radioItems = Collections.emptyList();
        List<ShelfItem> items = Collections.emptyList();
        Set<String> recent = Collections.emptySet();
        long failedAt, shortageAt;
        int failures;
        boolean retryScheduled;

        Discovery(String signature, ModeTastes tastes) {
            this.signature = signature;
            avoid = new SharedLikes.Artists(tastes.avoidArtists);
        }
    }

    private static final class Batch {
        final String profile, mode, signature;
        final boolean online;
        final long checkedAt;
        final ModeTastes tastes;
        final Discovery discovery;
        final MusicSequence.Channel station;
        boolean loading = true;
        volatile List<MusicVibe> vibes = Collections.emptyList();
        List<ShelfItem> seedSongs = Collections.emptyList();
        List<ShelfItem> shared = Collections.emptyList();
        Map<String, Integer> coupleSources = Collections.emptyMap();
        List<ShelfItem> base = Collections.emptyList();
        List<ShelfItem> items = Collections.emptyList();

        Batch(String profile, String mode, String signature, boolean online, long checkedAt, ModeTastes tastes, Discovery discovery,
              MusicSequence.Channel station) {
            this.profile = profile;
            this.mode = mode;
            this.signature = signature;
            this.online = online;
            this.checkedAt = checkedAt;
            this.tastes = tastes;
            this.discovery = discovery;
            this.station = station;
        }

        boolean matches(String profile, String mode) { return this.profile.equals(profile) && this.mode.equals(mode); }
    }
}
