package com.homeswitch.launcher;

final class RatingsTest {
    public static void main(String[] args) {
        RatingValues.Omdb parser = new RatingValues.Omdb();
        parser.add("Metacritic", "84/100");
        parser.add(RatingValues.TOMATOES, "93%");
        parser.add(RatingValues.IMDB, "7.8/10");
        parser.add(RatingValues.TOMATOES, "101%");
        parser.add(RatingValues.IMDB, "12/10");
        RatingValues both = parser.withFallback(8.6, 9.1);
        check(both.tomatoes == 93 && "7.8".equals(both.score), "valid OMDb entries take precedence");

        RatingValues.Omdb missing = new RatingValues.Omdb();
        missing.add(RatingValues.IMDB, "N/A");
        missing.add(RatingValues.TOMATOES, "N/A");
        check("8.6".equals(missing.withFallback(8.63, 9.1).score), "TMDB precedes TVmaze");
        RatingValues scoreOnly = missing.withFallback(Double.NaN, 9.1);
        check("9.1".equals(scoreOnly.score) && scoreOnly.tomatoes == -1, "TVmaze supplies only a score");
        check(missing.withFallback(0, 11).score == null, "missing or invalid scores are omitted");

        check(new RatingValues(93, "7.8", 100, 2).fresh(99, 2)
                && !new RatingValues(93, "7.8", 100, 2).fresh(100, 2)
                && !new RatingValues(93, "7.8", 100, 2).fresh(99, 3), "expiry and key revision invalidate ratings");
        check(both.imdb && !scoreOnly.imdb, "keep the source for the score label");
        System.out.println("Rating parsing, fallbacks and expiry passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
