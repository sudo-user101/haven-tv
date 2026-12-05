package com.homeswitch.launcher;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Function;

final class MetadataMerge {
    static class Fields {
        String genre, overview, poster, availability;
        int startYear, endYear, minutes, tomatoes = -1;
        double rating;
        boolean imdb, ended, statusKnown;

        void fillGaps(Fields next) {
            genre = first(genre, next.genre);
            overview = first(overview, next.overview);
            poster = first(poster, next.poster);
            availability = first(availability, next.availability);
            startYear = positive(startYear, next.startYear);
            minutes = positive(minutes, next.minutes);
            if (!statusKnown && next.statusKnown) {
                statusKnown = true;
                ended = next.ended;
            }
            if (ended) endYear = positive(endYear, next.endYear);
            if (rating == 0 && next.rating > 0 && next.rating <= 10) imdb = next.imdb;
            rating = rating(rating, next.rating);
            if (tomatoes < 0 && next.tomatoes >= 0 && next.tomatoes <= 100) tomatoes = next.tomatoes;
        }
    }

    static <T> T first(T preferred, T fallback) { return preferred != null ? preferred : fallback; }

    static int positive(int preferred, int fallback) { return preferred > 0 ? preferred : Math.max(0, fallback); }

    static double rating(double preferred, double fallback) {
        if (preferred > 0 && preferred <= 10) return preferred;
        return fallback > 0 && fallback <= 10 ? fallback : 0;
    }

    static <T> void append(List<T> group, T item, int limit, Function<T, String> key, BiConsumer<T, T> fillGaps) {
        String id = key.apply(item);
        for (T existing : group) {
            if (!id.equals(key.apply(existing))) continue;
            fillGaps.accept(existing, item);
            return;
        }
        if (group.size() < limit) group.add(item);
    }

    static String name(String name) {
        if (name == null) return "";
        return Normalizer.normalize(name, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                .replaceAll("\\p{M}", "").replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    static boolean titleMatches(String title, int year, String candidate, int candidateYear) {
        String key = name(title);
        return !key.isEmpty() && key.equals(name(candidate)) && (year <= 0 || year == candidateYear);
    }
}
