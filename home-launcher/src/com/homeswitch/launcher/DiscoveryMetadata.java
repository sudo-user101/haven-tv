package com.homeswitch.launcher;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Reads verified catalogue evidence from the existing bounded metadata stores. */
final class DiscoveryMetadata {
    static String titleParent(ShelfItem item, JSONObject consensus) {
        String direct = TrailerParent.verified(item.catalogueId);
        if (direct != null) return direct;
        if (consensus == null || consensus.optBoolean("disagreement") || Credits.character(consensus, "kind") == null
                || ShelfItem.PLEX.equals(item.source) && !item.kind().equals(consensus.optString("kind"))) return null;
        return TrailerParent.verified(Credits.character(consensus, "titleId"));
    }

    static Discovery.Identity title(ShelfItem item, JSONObject cached, JSONObject consensus) {
        if (consensus == null || consensus.optBoolean("disagreement") || Credits.character(consensus, "kind") == null)
            return null;
        String id = Credits.character(consensus, "titleId");
        if (id == null || !id.matches("tmdb:(?:movie|tv):[1-9][0-9]*|imdb:tt[0-9]+|tvmaze:[1-9][0-9]*"))
            return null;
        if (item.catalogueId != null && !item.catalogueId.equals(id) && item.catalogueId.startsWith("tmdb:")
                && id.startsWith("tmdb:")) return null;
        int year = item.lookupYear(item.catalogueTitle());
        if (year > 0 && consensus.optInt("year") > 0 && consensus.optInt("year") != year) return null;
        Set<String> keys = new LinkedHashSet<>();
        long collection = cached.optLong("tmdbCollection");
        if (id.startsWith("tmdb:movie:") && collection > 0) keys.add("tmdb:collection:" + collection);
        add(keys, cached.optJSONArray("creditedCreators"), "(?:tmdb|tvmaze):person:[1-9][0-9]*|imdb:person:nm[0-9]+");
        return new Discovery.Identity(id, item.title, keys);
    }

    static void music(Context app, ShelfItem item, ForYou.Item feature) {
        String upload = item.musicUploadTitle == null ? item.title : item.musicUploadTitle;
        String channel = item.musicVideoChannel == null ? item.channelName : item.musicVideoChannel;
        feature.musicType = item.musicVersion != null ? Discovery.MusicType.OTHER : Discovery.musicType(upload, channel);
        if (feature.musicType == Discovery.MusicType.OTHER) return;
        Set<String> keys = new LinkedHashSet<>();
        add(keys, SongDetailsCache.cachedArtistCredits(app, new SongDetailsCache.Recording(item)), "mb:artist:[0-9a-f-]{36}");
        if (!keys.isEmpty()) feature.artistId = keys.iterator().next();
        if (channelId(item.musicArtistChannel)) {
            feature.verifiedArtistChannel = item.musicArtistChannel;
            if (feature.artistId == null) feature.artistId = "youtube:artist:" + item.musicArtistChannel;
        }
        if (!keys.isEmpty()) feature.discoveryIdentity = new Discovery.Identity("recording:" + feature.recording.key,
                item.songAndArtist(), keys);
    }

    static Discovery.Identity creator(ShelfItem item) {
        return !channelId(item.channelId) ? null : new Discovery.Identity(HomeActivity.feedId(item), item.title,
                Collections.singleton("youtube:creator:" + item.channelId));
    }

    static boolean channelId(String id) { return id != null && id.matches("UC[A-Za-z0-9_-]{22}"); }

    private static void add(Set<String> keys, JSONArray entries, String pattern) {
        for (int i = 0; entries != null && i < entries.length() && i < 10; i++) {
            String id = entries.optString(i);
            if (id.matches(pattern)) keys.add(id);
        }
    }
}
