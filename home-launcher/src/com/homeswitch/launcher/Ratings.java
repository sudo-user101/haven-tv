package com.homeswitch.launcher;

import java.util.Locale;

final class Ratings {
    static final String KEY = "omdb_api_key";

    private Ratings() { }

    static RatingValues from(Credits.Details details, long revision) {
        if (details == null || details.rating <= 0 && details.tomatoes < 0) return null;
        String score = details.rating > 0 ? String.format(Locale.US, "%.1f", details.rating) : null;
        return new RatingValues(details.tomatoes, score, details.imdb, details.checkedAt + Credits.TTL, revision);
    }
}
