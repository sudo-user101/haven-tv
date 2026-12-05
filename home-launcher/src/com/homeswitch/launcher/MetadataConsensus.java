package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Votes are ordered by the source ladder, so ties never depend on network completion order. */
final class MetadataConsensus {
    static final String MOVIE = "movie", TV = "tv";
    static final int CONTEXT = 1, CATALOGUE = 2, KEYED = 3;
    private static final Pattern SERIES = Pattern.compile(
            "(?i)\\b(?:season\\s+\\d+|episode\\s+\\d+|s\\d+\\s*e\\d+|limited series|mini[ -]?series|"
                    + "tv series|television series|original series|new series|series premiere|series trailer)\\b");
    private static final Pattern FILM = Pattern.compile(
            "(?i)\\b(?:feature film|original (?:film|movie)|the movie|in (?:theaters|theatres|cinemas))\\b");

    static final class Vote {
        final String group, kind, genres, rating, ratingSource, titleId;
        final int confidence, year, ratingPriority;

        Vote(String group, String kind, int confidence, int year, String genres,
             String rating, String ratingSource, int ratingPriority) {
            this(group, kind, confidence, year, genres, rating, ratingSource, ratingPriority, null);
        }

        Vote(String group, String kind, int confidence, int year, String genres,
             String rating, String ratingSource, int ratingPriority, String titleId) {
            this.titleId = titleId;
            this.group = group;
            this.kind = kind;
            this.confidence = confidence;
            this.year = year;
            this.genres = genres;
            this.rating = rating;
            this.ratingSource = ratingSource;
            this.ratingPriority = ratingPriority;
        }
    }

    static final class Result {
        String kind, genres, rating, ratingSource;
        int kindSources, movieSources, tvSources, year, yearSources, genreSources;
        boolean disagreement;
        String titleId;
    }

    static boolean matches(String name, int year, String candidate, int candidateYear) {
        return MetadataMerge.titleMatches(name, 0, candidate, 0)
                && (year <= 0 || candidateYear > 0 && Math.abs(year - candidateYear) <= 1);
    }

    static int matchRank(int hint, int year) {
        return hint > 0 && year > 0 ? 2 - Math.abs(hint - year) : 0;
    }

    static String titleKind(String title, String description) {
        boolean tv = title != null && SERIES.matcher(title).find();
        boolean movie = title != null && FILM.matcher(title).find();
        if (tv || movie) return tv == movie ? null : tv ? TV : MOVIE;
        if (description == null) return null;
        String intro = description.substring(0, Math.min(400, description.length()));
        tv = SERIES.matcher(intro).find();
        movie = FILM.matcher(intro).find();
        return tv == movie ? null : tv ? TV : MOVIE;
    }

    static Result resolve(List<Vote> votes, int yearHint, String titleEvidence) {
        Result out = new Result();
        List<Vote> eligible = new ArrayList<>();
        Set<String> movies = new LinkedHashSet<>(), shows = new LinkedHashSet<>();
        for (Vote vote : votes) {
            if (vote.confidence < CATALOGUE) continue;
            if (yearHint > 0 && vote.year > 0 && Math.abs(vote.year - yearHint) > 1) continue;
            eligible.add(vote);
            if (MOVIE.equals(vote.kind)) movies.add(vote.group);
            else if (TV.equals(vote.kind)) shows.add(vote.group);
        }
        out.movieSources = movies.size();
        out.tvSources = shows.size();
        // Count independent sources for disputed kinds. A keyed source cannot break a 1–1 tie.
        boolean movie = out.movieSources > out.tvSources;
        String leading = movie ? MOVIE : TV;
        int sources = movie ? out.movieSources : out.tvSources;
        int opposing = movie ? out.tvSources : out.movieSources;
        boolean majority = sources >= 2 && sources >= 2 * opposing;
        boolean contextConflict = sources > 0 && titleEvidence != null && !leading.equals(titleEvidence);
        for (Vote vote : votes)
            if (sources > 0 && vote.confidence == CONTEXT && !leading.equals(vote.kind)) contextConflict = true;
        List<Vote> fields = new ArrayList<>();
        int oldest = Integer.MAX_VALUE, newest = 0;
        boolean keyed = false;
        for (Vote vote : eligible) if (leading.equals(vote.kind)) {
            fields.add(vote);
            keyed |= vote.confidence >= KEYED;
            if (vote.year > 0) {
                oldest = Math.min(oldest, vote.year);
                newest = Math.max(newest, vote.year);
            }
        }
        out.disagreement = !majority && (opposing > 0 || contextConflict)
                || yearHint == 0 && newest - oldest > 1;
        if (out.disagreement) return out;

        out.kindSources = sources;
        if (majority || keyed && leading.equals(titleEvidence)) out.kind = leading;

        resolveYear(out, fields, yearHint);
        resolveGenres(out, fields);
        int priority = Integer.MAX_VALUE;
        for (Vote vote : fields) {
            if (out.kind != null && vote.titleId != null && (out.year == 0 || vote.year == out.year)
                    && (out.titleId == null || out.titleId.startsWith("imdb:") && vote.titleId.startsWith("tmdb:"))) {
                out.titleId = vote.titleId;
            }
            if (vote.rating != null && vote.ratingPriority < priority) {
                out.rating = vote.rating;
                out.ratingSource = vote.ratingSource;
                priority = vote.ratingPriority;
            }
        }
        return out;
    }

    private static void resolveYear(Result out, List<Vote> fields, int hint) {
        int exactBest = 0;
        Set<Integer> years = new LinkedHashSet<>();
        for (Vote vote : fields) if (vote.year > 0) years.add(vote.year);
        for (int year : years) {
            Set<String> close = new LinkedHashSet<>(), exact = new LinkedHashSet<>();
            for (Vote vote : fields) {
                if (Math.abs(vote.year - year) <= 1) close.add(vote.group);
                if (vote.year == year) exact.add(vote.group);
            }
            if (exact.size() > exactBest || exact.size() == exactBest &&
                    (close.size() > out.yearSources || close.size() == out.yearSources
                            && matchRank(hint, year) > matchRank(hint, out.year))) {
                out.year = year;
                out.yearSources = close.size();
                exactBest = exact.size();
            }
        }
    }

    private static void resolveGenres(Result out, List<Vote> fields) {
        final Map<String, Set<String>> counts = new LinkedHashMap<>();
        for (Vote vote : fields) {
            if (vote.genres == null) continue;
            String labels = vote.genres.replaceAll("(?i)\\b(action)\\s*(?:&|and)\\s*(adventure)\\b", "$1 · $2")
                    .replaceAll("(?i)\\b(sci[- ]fi|science fiction)\\s*(?:&|and)\\s*(fantasy)\\b", "$1 · $2");
            for (String raw : labels.split("\\s*[·,/|]\\s*")) {
                String genre = genreName(raw);
                if (genre.isEmpty()) continue;
                if (!counts.containsKey(genre)) counts.put(genre, new LinkedHashSet<String>());
                counts.get(genre).add(vote.group);
            }
        }
        List<String> ranked = new ArrayList<>(counts.keySet());
        Collections.sort(ranked, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                return Integer.compare(counts.get(b).size(), counts.get(a).size());
            }
        });
        Set<String> sources = new LinkedHashSet<>();
        for (String key : ranked.subList(0, Math.min(2, ranked.size()))) {
            String label = key.equals("sci fi") ? "Sci-Fi" : key.equals("film noir") ? "Film Noir"
                    : Character.toUpperCase(key.charAt(0)) + key.substring(1);
            out.genres = out.genres == null ? label : out.genres + " · " + label;
            sources.addAll(counts.get(key));
        }
        out.genreSources = sources.size();
    }

    static String genreName(String raw) {
        String value = MetadataMerge.name(raw);
        String root = value.replaceFirst(" (?:television series|tv series|film|movie)$", "");
        switch (root) {
            case "science fiction": case "scifi": return "sci fi";
            case "romantic comedy": case "rom com": return "comedy";
            case "sitcom": return "comedy";
            case "docuseries": case "docu series": return "documentary";
            case "reality tv": case "reality television": case "reality show": return "reality";
            case "soap": case "telenovela": case "soap opera": return "soap opera";
            case "biographical": case "biopic": return "biography";
            case "animated": return "animation";
            case "kids family": case "kids and family": return "family";
            case "": case "tv": case "movie": case "film": case "series": case "tv series":
            case "television": case "tv show": case "scripted": case "variety": return "";
            default: return root;
        }
    }
}
