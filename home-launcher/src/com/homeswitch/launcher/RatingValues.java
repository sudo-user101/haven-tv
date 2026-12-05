package com.homeswitch.launcher;

import java.util.Locale;

/** OMDb rating entries and the score fallback order. */
final class RatingValues {
    static final String TOMATOES = "Rotten Tomatoes", IMDB = "Internet Movie Database";
    final int tomatoes;
    final String score;
    final boolean imdb;
    final long expires, revision;

    RatingValues(int tomatoes, String score) { this(tomatoes, score, 0, 0); }

    RatingValues(int tomatoes, String score, long expires, long revision) {
        this(tomatoes, score, false, expires, revision);
    }

    RatingValues(int tomatoes, String score, boolean imdb, long expires, long revision) {
        this.imdb = imdb;
        this.expires = expires;
        this.revision = revision;
        this.tomatoes = tomatoes;
        this.score = score;
    }

    boolean fresh(long now, long revision) { return expires > now && this.revision == revision; }

    static final class Omdb {
        private int tomatoes = -1;
        private double imdb;

        void add(String source, String value) {
            if (TOMATOES.equals(source) && value.matches("[0-9]{1,3}%")) {
                int percent = Integer.parseInt(value.substring(0, value.length() - 1));
                if (percent <= 100) tomatoes = percent;
            } else if (IMDB.equals(source) && value.matches("[0-9]{1,2}(\\.[0-9]+)?/10")) {
                double score = Double.parseDouble(value.substring(0, value.length() - 3));
                if (valid(score)) imdb = score;
            }
        }

        RatingValues withFallback(double tmdb, double tvmaze) {
            double value = valid(imdb) ? imdb : valid(tmdb) ? tmdb : tvmaze;
            return new RatingValues(tomatoes, valid(value) ? String.format(Locale.US, "%.1f", value) : null,
                    valid(imdb), 0, 0);
        }
    }

    private static boolean valid(double value) { return value > 0 && value <= 10; }
}
