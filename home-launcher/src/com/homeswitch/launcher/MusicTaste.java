package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class MusicTaste {
    private final List<String> names = new ArrayList<>();
    final Set<String> seeds = new HashSet<>(), heard = new HashSet<>();
    final List<ForYou.Vote> liked;

    MusicTaste(Iterable<String> favourites, ForYou feed, boolean personalized, long now) {
        List<String> favouriteNames = new ArrayList<>(), likedNames = new ArrayList<>(), completedNames = new ArrayList<>();
        for (String favourite : favourites) {
            int separator = favourite.indexOf('|');
            if (separator >= 0) favouriteNames.add(favourite.substring(separator + 1));
        }
        liked = personalized ? feed.likedSongs() : Collections.<ForYou.Vote>emptyList();
        for (ForYou.Vote vote : liked) likedNames.add(vote.musicArtist);
        if (!personalized) {
            for (String favourite : favouriteNames) add(favourite);
            return;
        }
        heard.addAll(heardArtists(feed, liked));

        Map<String, Completion> recordings = new LinkedHashMap<>();
        for (ForYou.Seen seen : feed.history.values()) {
            String artist = recordingArtist(seen.recording);
            if (artist == null) continue;
            if (!MusicRadio.recent(seen.lastComplete, now, 30)) continue;
            Completion completion = recordings.get(seen.recording);
            if (completion == null) {
                completion = new Completion(seen.musicArtist == null ? artist : seen.musicArtist);
                recordings.put(seen.recording, completion);
            }
            completion.add(seen.lastComplete);
            if (MusicRadio.recent(seen.previousMusicComplete, now, 30)) completion.add(seen.previousMusicComplete);
        }
        List<Completion> completed = new ArrayList<>(recordings.values());
        Collections.sort(completed, new Comparator<Completion>() {
            @Override public int compare(Completion a, Completion b) { return Long.compare(b.second, a.second); }
        });
        for (Completion completion : completed) {
            if (completion.second == 0) break;
            completedNames.add(completion.artist);
        }
        int size = Math.max(favouriteNames.size(), Math.max(likedNames.size(), completedNames.size()));
        for (int i = 0; i < size; i++) {
            if (i < favouriteNames.size()) add(favouriteNames.get(i));
            if (i < likedNames.size()) add(likedNames.get(i));
            if (i < completedNames.size()) add(completedNames.get(i));
        }
    }

    static Set<String> heardArtists(ForYou feed, List<ForYou.Vote> liked) {
        Set<String> heard = new HashSet<>(feed.heardArtists);
        for (ForYou.Vote vote : liked) heard.add(MusicRules.artistKey(vote.musicArtist));
        for (ForYou.Seen seen : feed.history.values()) {
            String artist = recordingArtist(seen.recording);
            if (artist != null && (seen.musicPlayedAt > 0 || seen.played > 0 || seen.lastComplete > 0)) heard.add(artist);
        }
        for (String recording : feed.full.mixHeard.keySet()) {
            String artist = recordingArtist(recording);
            if (artist != null) heard.add(artist);
        }
        return heard;
    }

    static Set<String> knownArtists(ForYou feed, Set<String> seeds, long now) {
        Set<String> known = heardArtists(feed, feed.likedSongs());
        known.addAll(seeds);
        for (ForYou.Seen seen : feed.history.values()) {
            long lastShown = Math.max(seen.lastFull, seen.impressed);
            if (!MusicRadio.recent(Math.max(Math.max(lastShown, seen.watched), seen.lastSkip), now, 30)) continue;
            String artist = recordingArtist(seen.recording);
            if (artist != null) known.add(artist);
        }
        return known;
    }

    List<String> queries() { return names.subList(0, Math.min(names.size(), MusicRadio.SEED_LIMIT)); }

    private void add(String name) {
        String key = MusicRules.artistKey(name);
        if (!key.isEmpty() && seeds.add(key)) names.add(name.trim());
    }

    static String recordingArtist(String recording) {
        int separator = recording == null ? -1 : recording.indexOf('|');
        return separator <= 0 ? null : recording.substring(0, separator);
    }

    private static final class Completion {
        final String artist;
        long latest, second;

        Completion(String artist) { this.artist = artist; }

        void add(long time) {
            if (time >= latest) {
                second = latest;
                latest = time;
            } else if (time > second) second = time;
        }
    }
}
