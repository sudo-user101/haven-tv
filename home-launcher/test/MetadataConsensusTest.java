package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Objects;

final class MetadataConsensusTest {
    private static final String MOVIE = MetadataConsensus.MOVIE, TV = MetadataConsensus.TV;

    public static void main(String[] args) {
        MetadataConsensus.Vote imdb = vote("imdb", MOVIE, 2, 2021, "Sci-Fi · Adventure", "IMDb 8.0", 1);
        MetadataConsensus.Vote suggest = vote("imdb", MOVIE, 2, 2021, null, null, 99);
        MetadataConsensus.Vote apple = vote("apple", MOVIE, 2, 2020, "Science Fiction · Drama", null, 99);
        MetadataConsensus.Vote rt = vote("rt", MOVIE, 2, 2021, "Adventure · Action", "🍅 90%", 2);
        MetadataConsensus.Vote youtube = vote("youtube", MOVIE, 1, 0, null, null, 99);
        MetadataConsensus.Vote remake = vote("old", MOVIE, 2, 1984, "Drama", null, 99);
        MetadataConsensus.Vote series = vote("tvmaze", TV, 2, 2021, "Drama", null, 99);
        MetadataConsensus.Vote keyed = vote("tmdb", MOVIE, 3, 2021, "Action", "TMDB 8.1", 5);

        MetadataConsensus.Result result = resolve(2021, null, imdb, suggest, apple, rt, remake);
        equal(MOVIE, result.kind);
        equal(3, result.kindSources);
        equal(2021, result.year);
        equal(3, result.yearSources);
        equal("Sci-Fi · Adventure", result.genres);
        equal(3, result.genreSources);
        equal("IMDb 8.0", result.rating);
        equal("imdb", result.ratingSource);

        equal(null, resolve(2021, MOVIE, imdb, suggest, youtube).kind);
        equal(null, resolve(2021, null, keyed).kind);
        equal(MOVIE, resolve(2021, MOVIE, keyed).kind);
        equal(null, resolve(2021, TV, keyed).kind);
        equal(MOVIE, resolve(2021, TV, imdb, rt).kind);
        equal(null, resolve(2021, MOVIE, youtube).kind);
        result = resolve(2021, MOVIE, keyed, imdb, series);
        equal(MOVIE, result.kind);
        equal(false, result.disagreement);
        equal(2, result.movieSources);
        equal(1, result.tvSources);
        equal(null, resolve(2021, MOVIE, keyed, series).kind);
        equal(true, resolve(2021, null, imdb, suggest, series).disagreement);

        MetadataConsensus.Vote tvId = new MetadataConsensus.Vote("tmdb", TV, 3, 2021,
                "Drama", "TMDB 8.2", "TMDB", 5, "tmdb:tv:12345");
        MetadataConsensus.Vote filmId = new MetadataConsensus.Vote("imdb", MOVIE, 3, 2021,
                "Action", "IMDb 9.0", "IMDb", 1, "imdb:tt123");
        result = resolve(2021, MOVIE, filmId, series, tvId);
        equal(TV, result.kind);
        equal("Drama", result.genres);
        equal("TMDB 8.2", result.rating);
        equal("tmdb:tv:12345", result.titleId);
        equal(null, resolve(2021, null, filmId, tvId).titleId);
        equal(null, resolve(2021, null, filmId, apple, rt, series, tvId).kind);

        equal(true, resolve(0, null, suggest, remake).disagreement);
        equal(null, resolve(0, null, suggest, remake).kind);
        equal(1984, resolve(1984, null, suggest, remake).year);
        MetadataConsensus.Vote older = vote("festival", MOVIE, 2, 2019, null, null, 99);
        equal(2020, resolve(2020, null, older, apple, imdb).year);
        result = resolve(2020, null, older, apple, imdb, rt);
        equal(2021, result.year);
        equal(3, result.yearSources);
        equal("Action · Adventure", resolve(2021, null, vote("iTunes", MOVIE, 2, 2021,
                "Action & Adventure", null, 99)).genres);
        equal(true, MetadataConsensus.matches("Les Misérables", 2012, "Les Miserables", 2013));
        equal(false, MetadataConsensus.matches("Dune", 1984, "Dune", 2021));
        equal(false, MetadataConsensus.matches("Dune", 1984, "Dune", 0));
        equal(TV, MetadataConsensus.titleKind("The Last of Us | Season 2 | Official Trailer", null));
        equal(TV, MetadataConsensus.titleKind("Chernobyl | Official Trailer", "A five-part limited series"));
        equal(TV, MetadataConsensus.titleKind(null, "A five-part limited series"));
        equal(TV, MetadataConsensus.titleKind("Fixture | S2 E1", null));
        equal(MOVIE, MetadataConsensus.titleKind("Dune | Official Trailer | In Cinemas", null));
        equal(null, MetadataConsensus.titleKind("Dune | Official Trailer", null));
        equal(null, MetadataConsensus.titleKind("Trailer | Season 1 | In Theaters", null));
        System.out.println("MetadataConsensusTest passed");
    }

    private static MetadataConsensus.Result resolve(int year, String title, MetadataConsensus.Vote... sources) {
        return MetadataConsensus.resolve(Arrays.asList(sources), year, title);
    }

    private static MetadataConsensus.Vote vote(String group, String kind, int confidence, int year,
                                               String genre, String rating, int ratingPriority) {
        return new MetadataConsensus.Vote(group, kind, confidence, year, genre, rating, group, ratingPriority);
    }

    private static void equal(Object want, Object got) {
        if (!Objects.equals(want, got)) throw new AssertionError(want + " != " + got);
    }
}
