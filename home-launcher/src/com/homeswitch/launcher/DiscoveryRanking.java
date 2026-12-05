package com.homeswitch.launcher;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class DiscoveryRanking {
    private static final double CHANNEL_AFFINITY = 2;
    final Discovery.Rotation rotation = new Discovery.Rotation();
    final Map<String, Discovery.Identity> anchors = new LinkedHashMap<>();

    void remember(String id, Discovery.Identity identity) {
        if (identity == null || identity.credits.isEmpty()) return;
        anchors.remove(id);
        anchors.put(id, identity);
        while (anchors.size() > Discovery.ANCHOR_LIMIT) anchors.remove(anchors.keySet().iterator().next());
    }

    void reset() {
        rotation.reset();
        anchors.clear();
    }

    static final class Pool {
        private final ForYou feed;
        private final long now;
        private final Set<String> interests, favourites, genres, verifiedChannels, bookmarks, favouriteTitles, neighbours;
        private final Map<String, Discovery.Identity> anchors;
        private final Map<String, Integer> completed = new HashMap<>();
        private final Map<String, Long> positive = new HashMap<>();

        Pool(ForYou feed, List<ForYou.Item> items, ForYou.Item current, long now, Set<String> interests,
             Set<String> favourites, Set<String> genres, Set<String> verifiedChannels, Set<String> bookmarks,
             Set<String> favouriteTitles, Set<String> neighbours) {
            this.feed = feed;
            this.now = now;
            this.interests = interests;
            this.favourites = favourites;
            this.genres = genres;
            this.verifiedChannels = verifiedChannels;
            this.bookmarks = bookmarks;
            this.favouriteTitles = favouriteTitles;
            this.neighbours = neighbours;
            anchors = new LinkedHashMap<>(feed.discovery.anchors);
            for (Map.Entry<String, ForYou.Seen> entry : feed.history.entrySet()) {
                ForYou.Seen seen = entry.getValue();
                if (seen.lastComplete <= 0 || now - seen.lastComplete > 30 * ForYou.DAY) continue;
                positive.put(entry.getKey(), seen.lastComplete);
                for (String key : new String[] {seen.completedChannel, seen.completedGenre}) {
                    if (key != null) completed.put(key, completed.getOrDefault(key, 0) + 1);
                }
            }
            for (ForYou.Item item : items) addAnchor(item);
            if (current != null) addAnchor(current);
        }

        private void addAnchor(ForYou.Item item) {
            if (item.discoveryIdentity != null && !item.discoveryIdentity.credits.isEmpty() && (feed.vote(item.id) > 0 || positive.containsKey(item.id)
                    || bookmarks.contains(item.id))) anchors.put(item.id, item.discoveryIdentity);
        }

        Map<Discovery.Strategy, Discovery.Tag> tags(ForYou.Item item) {
            Map<Discovery.Strategy, Discovery.Tag> tags = Discovery.tags();
            if (item.radio != null) {
                if (!item.radio.seeds.isEmpty())
                    tags.put(Discovery.Strategy.RELATED, new Discovery.Tag(Discovery.Strategy.RELATED, null,
                            null, null, "deezer:listener", null));
                if (item.radio.shelves.contains(MusicRadio.Shelf.DISCOVER) || item.radio.shelves.contains(MusicRadio.Shelf.RELEASE))
                    tags.put(Discovery.Strategy.EXPLORE, new Discovery.Tag(Discovery.Strategy.EXPLORE, null,
                            null, null, "deezer:catalogue", null));
            }
            if (item.musicType == Discovery.MusicType.OTHER && item.radio == null) return tags;
            Discovery.Tag related = related(item);
            if (related != null) tags.put(Discovery.Strategy.RELATED, related);
            boolean favourite = item.verifiedArtistChannel != null && favourites.contains(item.verifiedArtistChannel);
            boolean affinity = item.channel != null && feed.affinity(item.keys[0], now) >= CHANNEL_AFFINITY;
            boolean personal = item.radio != null && item.radio.familiar() || favourite || affinity || feed.vote(item.id) > 0 || interests.contains(item.channel)
                    || item.genre != null && genres.contains(MusicSequence.genreKey(item.genre))
                    || item.discoveryIdentity != null && favouriteTitles.contains(item.discoveryIdentity.id);
            if (personal) {
                Discovery.Reason reason = favourite ? Discovery.Reason.FAVOURITE_ARTISTS
                        : affinity && item.creatorName != null && item.song == null ? Discovery.Reason.CREATOR
                        : Discovery.Reason.TASTE;
                String evidence = favourite ? item.verifiedArtistChannel : affinity ? item.keys[0] : "mode";
                tags.put(Discovery.Strategy.PERSONAL, new Discovery.Tag(Discovery.Strategy.PERSONAL, reason,
                        reason == Discovery.Reason.CREATOR ? item.channel : null,
                        reason == Discovery.Reason.CREATOR ? item.creatorName : null, evidence, null));
            }
            boolean unseen = !feed.history.containsKey(item.id) && feed.vote(item.id) == 0;
            boolean fresh = item.published > 0 && item.published <= now && now - item.published < 10 * ForYou.DAY
                    && verifiedChannels.contains(item.channel);
            boolean adjacent = completed.getOrDefault(item.keys[1], 0) >= 2 && !affinity
                    || completed.getOrDefault(item.keys[0], 0) >= 2 && completed.getOrDefault(item.keys[1], 0) == 0;
            if (unseen && !personal && (fresh || adjacent || neighbours.contains(item.channel)))
                tags.putIfAbsent(Discovery.Strategy.EXPLORE, new Discovery.Tag(Discovery.Strategy.EXPLORE, Discovery.Reason.NEW,
                        null, null, fresh ? "verified-release" : adjacent ? "completed-history" : "catalogue-neighbour", null));
            return tags;
        }

        private Discovery.Tag related(ForYou.Item item) {
            Discovery.Tag best = null;
            long bestAt = -1;
            for (Map.Entry<String, Discovery.Identity> entry : anchors.entrySet()) {
                String id = entry.getKey();
                int vote = feed.vote(id);
                if (vote < 0 || item.id.equals(id)) continue;
                long at = positive.getOrDefault(id, 0L);
                Discovery.Reason reason = vote > 0 ? Discovery.Reason.LIKED : at > 0 ? Discovery.Reason.COMPLETED
                        : bookmarks.contains(id) ? Discovery.Reason.BOOKMARKED : null;
                if (reason == null || best != null && (reason.ordinal() > best.reasonType.ordinal()
                        || reason == best.reasonType && at <= bestAt)) continue;
                Discovery.Tag match = Discovery.related(item.discoveryIdentity, entry.getValue(), id, reason);
                if (match == null) continue;
                best = match;
                bestAt = at;
            }
            return best;
        }
    }

}
