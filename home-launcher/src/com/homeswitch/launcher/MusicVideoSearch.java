package com.homeswitch.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Resolves a recording and keeps the studio and live choices independently reusable. */
final class MusicVideoSearch {
    final ShelfItem source;
    final String artist, title, recording, cacheKey;
    final boolean topic;

    MusicVideoSearch(ShelfItem source) {
        this(source, source.channelName == null ? "" : source.channelName.replaceFirst("(?i)\\s*[-–—]\\s*topic$", ""),
                null, source.musicRecordingKey);
    }

    MusicVideoSearch(MusicRadio.Track track) {
        this(new ShelfItem(), track.artist.name, track.title, track.key);
        source.channelName = artist;
        source.title = title;
        source.musicGenre = track.genre;
        source.musicExplicit = track.explicit;
        source.musicSeconds = track.seconds;
        source.musicWeight = 2;
    }

    private MusicVideoSearch(ShelfItem source, String artist, String title, String key) {
        this.source = source;
        topic = SongVideo.isTopic(source.musicVideoChannel) || SongVideo.isTopic(source.channelName);
        this.artist = artist;
        this.title = title == null ? SongVideo.title(source.title, artist) : title;
        recording = key == null ? SongVideo.recordingKey(artist, this.title) : key;
        String canonical = SongVideo.recordingKey(artist, this.title);
        cacheKey = canonical == null ? null : "music-track|" + canonical;
    }

    static boolean allowed(ShelfItem item, boolean mixesEnabled) {
        if (!item.music()) return true;
        String upload = upload(item);
        return MusicRules.videoId(item.youtubeId) && (item.mix()
                ? mixesEnabled && SongVideo.mixTitle(upload, item.musicSeconds)
                : SongVideo.trackTitle(upload) && item.musicSeconds <= SongVideo.MAX_SECONDS);
    }

    static boolean live(ShelfItem item) {
        return item != null && item.music() && !item.mix() && SongVideo.live(upload(item));
    }

    static boolean ready(ShelfItem item, boolean liveDue) {
        if (item.mix()) return true;
        String upload = upload(item);
        if (!item.musicTrackVerified || !SongVideo.track(upload, item.musicSeconds)) return false;
        if (live(item)) return liveDue;
        return SongVideo.officialTier(upload) == SongVideo.Tier.VIDEO && officialIdentity(item);
    }

    static boolean officialIdentity(ShelfItem item) {
        return item.channelId != null && !item.channelId.isEmpty()
                && (item.channelId.equals(SongVideo.knownOfficialChannel(item.channelName))
                    || !SongVideo.FAN.equals(item.musicVersion) && item.channelId.equals(item.musicArtistChannel));
    }

    static boolean needed(ShelfItem item) {
        return item != null && item.music() && !item.mix() && !ready(item, false);
    }

    static boolean explicitUpload(ShelfItem item) {
        return item.musicExplicitUpload || SongVideo.explicitUpload(upload(item));
    }

    static String upload(ShelfItem item) {
        return item.musicUploadTitle == null ? item.title : item.musicUploadTitle;
    }

    ShelfItem resolve(Context app, TrendingClient trending, List<ShelfItem> pool, boolean liveDue) {
        return resolve(app, trending, pool, liveDue, null);
    }

    ShelfItem resolve(Context app, TrendingClient trending, List<ShelfItem> pool, boolean liveDue,
                      Predicate<ShelfItem> eligible) {
        return resolve(app, trending, pool, liveDue, false, eligible);
    }

    ShelfItem resolve(Context app, TrendingClient trending, List<ShelfItem> pool, boolean liveDue,
                      boolean explicitOnly, Predicate<ShelfItem> eligible) {
        if (SongVideo.UNRELEASED.equals(source.musicVersion) && ready(source, false))
            return eligible == null || eligible.test(source) ? source : null;
        SharedPreferences cache = MusicArtwork.cache(app);
        JSONObject saved = cacheKey == null ? null : MusicArtwork.cached(cache, cacheKey);
        ShelfItem studio = restore(saved, "studio"), live = restore(saved, "live");
        if (eligible != null) {
            if (studio != null && !eligible.test(studio)) studio = null;
            if (live != null && !eligible.test(live)) live = null;
        }
        if (liveDue && live != null) return live;
        if (studio != null && (!liveDue || saved.optBoolean("searchedLive"))) return studio;

        String channel = topic ? null : source.musicArtistChannel;
        List<AreaFinder.Video> known = new ArrayList<>();
        addKnown(known, source);
        for (ShelfItem item : pool) if (item != source) addKnown(known, item);
        int duration = SongDetailsCache.cachedDuration(app, artist, title);
        if (duration <= 0 && (topic || source.youtubeId == null)) duration = source.musicSeconds;
        Set<String> checked = new HashSet<>();
        List<SongVideo.Match> ranked = SongVideo.rank(known, artist, title, channel, duration);
        if (studio == null && ready(source, false) && (eligible == null || eligible.test(source))) studio = source;
        if (studio == null) studio = select(ranked, checked, SongVideo.Tier.VIDEO, eligible);
        boolean searchedLive = saved != null && saved.optBoolean("searchedLive");
        if (recording != null && (studio == null || liveDue && !searchedLive)) {
            String page = trending.searchPage(artist + " " + title + " official music video"
                    + (explicitOnly ? " explicit" : ""));
            if (page != null) known.addAll(AreaFinder.parse(page));
            if (liveDue && !searchedLive) {
                String performances = trending.searchPage(artist + " " + title + " live");
                if (performances != null) {
                    known.addAll(AreaFinder.parse(performances));
                    searchedLive = true;
                }
            }
            ranked = SongVideo.rank(known, artist, title, channel, duration);
        }
        if (studio == null) studio = select(ranked, checked, SongVideo.Tier.VIDEO, eligible);
        if (studio == null && channel == null && !known.isEmpty()) {
            String officialChannel = Feeds.get(app).music.officialChannel(app, artist);
            if (officialChannel != null) {
                ranked = SongVideo.rank(known, artist, title, officialChannel, duration);
                studio = select(ranked, checked, SongVideo.Tier.VIDEO, eligible);
            }
        }
        if (live == null && liveDue) live = select(ranked, new HashSet<String>(), SongVideo.Tier.LIVE, eligible);
        if (eligible == null && cacheKey != null && (studio != null || live != null)) try {
            JSONObject entry = new JSONObject().put("at", System.currentTimeMillis())
                    .put("studio", studio == null ? JSONObject.NULL : studio.toJson())
                    .put("live", live == null ? JSONObject.NULL : live.toJson())
                    .put("searchedLive", searchedLive);
            MetadataPrefs.save(cache, MetadataPrefs.MUSIC_ARTWORK, cache.edit().putString(cacheKey, entry.toString()));
        } catch (Exception e) {
            android.util.Log.d(TrendingClient.TAG, "Could not cache video selection", e);
        }
        return liveDue && live != null ? live : studio;
    }

    private ShelfItem select(List<SongVideo.Match> ranked, Set<String> checked, SongVideo.Tier tier,
                             Predicate<ShelfItem> eligible) {
        int attempted = 0;
        for (SongVideo.Match match : ranked) {
            if (attempted == 8) break;
            if (match.tier != tier || tier == SongVideo.Tier.VIDEO
                    && SongVideo.officialTier(match.video.title) != SongVideo.Tier.VIDEO
                    || !checked.add(match.video.id)) continue;
            ShelfItem song = MusicFeeds.searchSong(match.video, source.musicGenre, artist);
            song.title = title;
            song.musicRecordingKey = recording;
            song.musicExplicit = source.musicExplicit;
            song.musicRadio = source.musicRadio;
            song.musicSharedFrom = source.musicSharedFrom;
            song.musicDeezerArtist = source.musicDeezerArtist;
            song.musicWeight = source.musicWeight;
            song.musicArtistChannel = match.video.channelId;
            if (eligible != null && !eligible.test(song)) continue;
            attempted++;
            int seconds = MusicFeeds.playableTrackSeconds(match.video.id);
            if (seconds <= 0) continue;
            song.musicSeconds = seconds;
            song.musicTrackVerified = true;
            return song;
        }
        return null;
    }

    private void addKnown(List<AreaFinder.Video> known, ShelfItem item) {
        if (!item.music() || item.mix() || item.musicVersion != null || item.channelId == null
                || item.musicUploadTitle == null || item.channelName == null
                || !SongMatch.matches(artist, title,
                        item.channelName.replaceFirst("(?i)\\s*[-–—]\\s*topic$", ""), SongVideo.title(item.title, artist)))
            return;
        String uploader = item.musicVideoChannel == null ? item.channelName : item.musicVideoChannel;
        boolean trusted = item.musicArtistChannel != null && item.musicArtistChannel.equals(item.channelId);
        known.add(new AreaFinder.Video(item.youtubeId, item.musicUploadTitle, item.channelId,
                uploader, item.views, item.musicSeconds, trusted, trusted, false, item.musicExplicitUpload));
    }

    private ShelfItem restore(JSONObject saved, String key) {
        JSONObject video = saved == null ? null : saved.optJSONObject(key);
        if (video == null) return null;
        ShelfItem item = ShelfItem.fromJson(video);
        if (!SongMatch.matches(artist, title, item.channelName, item.title)
                || !allowed(item, false) || !ready(item, "live".equals(key))) return null;
        item.musicGenre = source.musicGenre;
        item.musicWeight = source.musicWeight;
        item.musicExplicit |= source.musicExplicit;
        item.musicRadio = source.musicRadio;
        item.musicSharedFrom = source.musicSharedFrom;
        if (source.musicDeezerArtist > 0) item.musicDeezerArtist = source.musicDeezerArtist;
        return item;
    }
}
