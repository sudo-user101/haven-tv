package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Search terms, inferred energy and the two acceptance gates for music mixes. */
final class MixRules {
    static final String KIND = "mix";
    static final long TTL = 30 * 24 * 60 * 60_000L;
    static final int MAX_MIXES = 500, MAX_TRACKS = 15_000, MIN_SUBSCRIBERS = 10_000;
    private static final Pattern MIX = Pattern.compile("\\b(?:mix|playlist|set|megamix)\\b");
    private static final Pattern OTHER = Pattern.compile(
            "\\b(?:reactions?|reacts?|reacted|reacting|podcasts?|shorts|compilation of short (?:videos?|clips?))\\b");

    static boolean mixTitle(String title, int seconds) {
        if (seconds < 20 * 60 || seconds > 150 * 60) return false;
        String words = SongMatch.normalize(title);
        return MIX.matcher(words).find() && !OTHER.matcher(words).find();
    }

    static boolean candidate(AreaFinder.Video video) {
        return MusicRules.videoId(video.id) && video.channelId.matches("UC[A-Za-z0-9_-]{22}")
                && mixTitle(video.title, video.duration);
    }

    static boolean trusted(AreaFinder.Video video, long subscribers) {
        return video.verified || video.artist || subscribers >= MIN_SUBSCRIBERS;
    }

    static final class Taste {
        final List<String> genres;
        final List<String[]> artists;
        final Map<String, String> genreTerms = new LinkedHashMap<>();
        final Set<String> artistTerms = new LinkedHashSet<>();

        Taste(List<String> genres, List<String[]> artists) {
            this.genres = genres;
            this.artists = artists;
            for (String[] artist : artists) {
                String term = words(artist[1]);
                if (!term.isEmpty()) artistTerms.add(term);
            }
            for (String genre : genres) {
                genreTerms.put(words(genre), genre);
                if ("South African Gospel".equals(genre)) genreTerms.put("sa gospel", genre);
                if ("Private School Piano".equals(genre)) genreTerms.put("private school amapiano", genre);
            }
        }

        /** Returns the matched genre, or the query genre if only an artist is evidenced. */
        String match(String title, List<MixTracklist.Track> tracks, String queryGenre) {
            String genre = genreIn(words(title));
            if (genre != null) return genre;
            boolean artist = artistIn(words(title));
            for (MixTracklist.Track track : tracks) {
                String credited = words(track.artist), name = words(track.title);
                genre = genreIn(credited);
                if (genre == null) genre = genreIn(name);
                if (genre != null) return genre;
                artist |= artistIn(credited) || artistIn(name);
            }
            return artist ? queryGenre : null;
        }

        private String genreIn(String label) {
            String match = null;
            int longest = 0;
            for (Map.Entry<String, String> term : genreTerms.entrySet()) {
                if (term.getKey().length() > longest && contains(label, term.getKey())) {
                    longest = term.getKey().length();
                    match = term.getValue();
                }
            }
            return match;
        }

        private boolean artistIn(String label) {
            for (String artist : artistTerms) if (contains(label, artist)) return true;
            return false;
        }
    }

    static boolean djVisual(String title) {
        String label = words(title == null ? "" : title);
        return contains(label, "dj set") || contains(label, "live dj")
                || contains(label, "live mixing") || contains(label, "dj mix live");
    }

    static List<MusicDiscovery.Query> partyDjQueries(Taste taste) {
        List<MusicDiscovery.Query> queries = new ArrayList<>();
        for (String genre : taste.genres)
            queries.add(new MusicDiscovery.Query("smooth " + genre + " live DJ set tracklist",
                    null, null, genre, true));
        return queries;
    }

    static List<MusicDiscovery.Query> queries(Taste taste, MusicSequence.Target target, DayPart part) {
        List<MusicDiscovery.Query> queries = new ArrayList<>();
        if (taste.genres.isEmpty()) return queries;
        String mood = mood(target, part);
        if (taste.genreTerms.containsKey("amapiano") && taste.genreTerms.containsKey("private school piano")) {
            if (target != MusicSequence.Target.PARTY)
                queries.add(new MusicDiscovery.Query("soulful private school piano mix tracklist",
                        null, null, "Private School Piano", true));
            if (target != MusicSequence.Target.CHILL && target != MusicSequence.Target.WIND_DOWN
                    && target != MusicSequence.Target.NIGHT && target != MusicSequence.Target.MORNING)
                queries.add(new MusicDiscovery.Query("party amapiano log drum mix tracklist",
                        null, null, "Amapiano", true));
        }
        for (int i = 0; i < Math.max(taste.genres.size(), taste.artists.size()); i++) {
            if (i < taste.genres.size()) {
                String genre = taste.genres.get(i);
                if (target != MusicSequence.Target.PARTY || !"Private School Piano".equals(genre)) {
                    String label = "South African Gospel".equals(genre) ? "SA gospel" : genre;
                    queries.add(new MusicDiscovery.Query(mood + label + " mix", null, null, genre, true));
                }
            }
            if (i < taste.artists.size() && i % 2 == 0) {
                String[] artist = taste.artists.get(i);
                String name = artist[1];
                if (i + 1 < taste.artists.size()) name += " & " + taste.artists.get(i + 1)[1];
                String genre = taste.genres.contains(artist[2]) ? artist[2] : taste.genres.get(0);
                queries.add(new MusicDiscovery.Query(mood + name + " mix", null, null, genre, true));
            }
        }
        if (taste.genreTerms.containsKey("rnb") && taste.genreTerms.containsKey("hip hop"))
            queries.add(new MusicDiscovery.Query(mood + "R&B hip hop throwback mix", null, null,
                    taste.genreTerms.get("rnb"), true));
        return queries;
    }

    private static String mood(MusicSequence.Target target, DayPart part) {
        if (target == MusicSequence.Target.CHILL) return "chill ";
        if (target == MusicSequence.Target.PARTY) return "upbeat ";
        if (target == MusicSequence.Target.WIND_DOWN) return "relaxed ";
        if (target == MusicSequence.Target.NIGHT) return "late night ";
        if (target == MusicSequence.Target.MORNING) return "chill ";
        if (target == MusicSequence.Target.EARLY_AFTERNOON) return "mellow ";
        if (target == MusicSequence.Target.LATE_AFTERNOON)
            return part == DayPart.VISIT_SOCIAL ? "feel good " : "upbeat ";
        return "";
    }

    static int band(String title, String genre, int catalogueBand) {
        String words = words(title);
        if (contains(words, "worship") || contains(words, "slow") || contains(words, "relaxed")
                || contains(words, "late night") || contains(words, "soulful amapiano")) return 1;
        if (contains(words, "chill") || contains(words, "smooth") || contains(words, "mellow")
                || contains(words, "deep amapiano")) return 2;
        if (contains(words, "hype") || contains(words, "trap") || contains(words, "bacardi")
                || contains(words, "party amapiano")) return 4;
        if (contains(words, "upbeat") || contains(words, "praise") || contains(words, "log drum")) return 3;
        return MusicSequence.infer(genre, catalogueBand, null, 0, null, null, title, null).band;
    }

    private static boolean contains(String words, String term) {
        return (" " + words + " ").contains(" " + term + " ");
    }

    private static final Pattern HIP_HOP = Pattern.compile("(?iu)\\bhip[\\s_-]*hop\\b");
    private static final Pattern RNB = Pattern.compile("(?iu)\\b(?:r\\s*(?:&|and|n|['’])\\s*b|rhythm and blues)\\b");
    private static String words(String text) {
        if (text == null) return "";
        String rnb = RNB.matcher(text).replaceAll("rnb");
        return SongMatch.normalize(HIP_HOP.matcher(rnb).replaceAll("hip hop"));
    }
}
