package com.homeswitch.launcher;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves the same anchor evidence for the TV and the command-line tool. */
final class MusicVibeSource {
    static final long TTL = 30 * 86_400_000L;

    static List<MusicRadio.Track> search(MusicRadio.Source source, String query) throws IOException {
        List<MusicRadio.Track> matches = new ArrayList<>();
        for (Object row : MusicRadio.data(source.read("/search/track?q=" + URLEncoder.encode(query, "UTF-8")
                + "&limit=12"), 12)) {
            MusicRadio.Track track = MusicRadio.track(row, null, null);
            if (track != null) matches.add(track);
        }
        return matches;
    }

    static final class Result {
        final MusicVibe vibe;
        final MusicRadio.Track recording;
        final List<String> genres;
        final Map<String, MusicRadio.Track> candidates;

        Result(MusicVibe vibe, MusicRadio.Track recording, List<String> genres,
               Map<String, MusicRadio.Track> candidates) {
            this.vibe = vibe;
            this.recording = recording;
            this.genres = genres;
            this.candidates = candidates;
        }

        double score(MusicRadio.Track track) {
            return vibe.similarity(song(track), MusicRules.artistKey(track.artist.name),
                    track.year, track.gain, track.reportedExplicit);
        }

        String reasons(MusicRadio.Track track) {
            return vibe.reasons(song(track), MusicRules.artistKey(track.artist.name),
                    track.year, track.gain, track.reportedExplicit);
        }

        private MusicSequence.Song song(MusicRadio.Track track) {
            return MusicSequence.infer(track.genre, 0, null, 0, null,
                    MusicRules.artistKey(track.artist.name), track.title, null, track.explicit);
        }

        void enrich(MusicRadio.Source source, int limit) throws IOException {
            int count = 0;
            for (MusicRadio.Track track : ranked()) {
                if (track.deezerId <= 0) continue;
                if (count++ >= limit) break;
                Object details = source.read("/track/" + track.deezerId);
                double gain = metric(details, "gain");
                if (!Double.isNaN(gain)) track.gain = gain;
                int year = year(MusicRadio.string(details, "release_date"));
                if (year > 0) track.year = year;
            }
        }

        List<MusicRadio.Track> ranked() {
            List<MusicRadio.Track> ordered = new ArrayList<>(candidates.values());
            Collections.sort(ordered, new Comparator<MusicRadio.Track>() {
                @Override public int compare(MusicRadio.Track a, MusicRadio.Track b) {
                    return Double.compare(score(b), score(a));
                }
            });
            return ordered;
        }
    }

    static Result resolve(MusicRadio.Source source, VibeSeed seed, String channel, String upload) throws IOException {
        long id = seed.deezerTrackId;
        if (id <= 0 && seed.youtubeIds.isEmpty()) {
            for (MusicRadio.Track match : search(source, seed.artist + " " + seed.title)) {
                if (seed.matches(match.key, null)) {
                    id = match.deezerId;
                    break;
                }
            }
        }
        MusicRadio.Track track = id <= 0 ? null : MusicRadio.track(source.read("/track/" + id), null, null);
        Object album = track == null || track.album == 0 ? null : source.read("/album/" + track.album);
        List<String> genres = MusicRadio.genres(album);
        Set<String> neighbours = new LinkedHashSet<>();
        Map<String, MusicRadio.Track> candidates = new LinkedHashMap<>();
        Map<String, MusicRadio.Artist> credits = new LinkedHashMap<>();
        String genre = genres.isEmpty() ? MusicVibe.seedGenre(seed)
                : MusicRadio.preferredGenre(genres, Collections.<String>emptyList());
        if (track != null) {
            credits.put(MusicRules.artistKey(track.artist.name), track.artist);
            for (MusicRadio.Artist artist : track.contributors.values())
                credits.put(MusicRules.artistKey(artist.name), artist);
        } else {
            for (String name : seed.artist.split("(?i)\\s*(?:&|,|\\bfeat\\.?\\s+|\\bft\\.?\\s+)\\s*")) {
                MusicRadio.Artist artist = MusicRadio.resolve(source, name);
                if (artist != null) credits.put(MusicRules.artistKey(artist.name), artist);
            }
            if (upload != null) {
                java.util.regex.Matcher featured = java.util.regex.Pattern.compile(
                        "(?i)\\b(?:feat|ft|featuring)\\.?\\s+([^)\\]]+)").matcher(upload);
                while (featured.find()) for (String name : featured.group(1).split("[,&]")) {
                    if (credits.containsKey(MusicRules.artistKey(name))) continue;
                    MusicRadio.Artist artist = MusicRadio.resolve(source, name.trim());
                    if (artist != null) credits.put(MusicRules.artistKey(artist.name), artist);
                }
            }
        }
        for (MusicRadio.Artist artist : credits.values()) {
            MusicRadio.Neighbourhood area = MusicRadio.neighbourhood(source, artist.name, artist, genre);
            neighbours.add(MusicRules.artistKey(artist.name));
            neighbours.addAll(area.related);
            neighbours.addAll(area.radio);
            for (MusicRadio.Track candidate : area.tracks)
                if (!seed.matches(candidate.key, null)) candidates.putIfAbsent(candidate.key, candidate);
            if (genre == null && !area.tracks.isEmpty()) genre = MusicRadio.artistGenre(source, artist);
        }
        if (track == null) return new Result(MusicVibe.youtube(seed, genre, channel, upload, neighbours),
                null, genres, candidates);
        track.genre = genre;
        if (track.year == 0) track.year = year(MusicRadio.string(album, "release_date"));
        MusicSequence.Song song = MusicVibe.infer(seed, genre, seed.title, null, track.explicit);
        return new Result(new MusicVibe(seed, song, neighbours, track.year, track.bpm, track.gain,
                track.reportedExplicit), track, genres, candidates);
    }

    static AreaFinder.Video youtubeMatch(String page, VibeSeed seed) {
        if (page == null) return null;
        for (SongVideo.Match match : SongVideo.rank(AreaFinder.parse(page, 1), seed.artist, seed.title, null, 0))
            if (match.tier != SongVideo.Tier.LIVE && match.tier != SongVideo.Tier.FAN) return match.video;
        return null;
    }

    static int year(String date) {
        if (date.length() < 4) return 0;
        try { return Integer.parseInt(date.substring(0, 4)); }
        catch (NumberFormatException ignored) { return 0; }
    }

    static double metric(Object row, String name) {
        Object value = MusicRadio.field(row, name);
        return value instanceof Number ? ((Number) value).doubleValue() : Double.NaN;
    }
}
