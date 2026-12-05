package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.homeswitch.launcher.PillTimeline.Kind.*;
import static com.homeswitch.launcher.PillTimeline.Slot.*;

final class PillTimelineTest {
    private static final RatingValues BOTH = new RatingValues(91, "7.5", true, 0, 0);
    private static final PillTimeline.Person CHANNEL = new PillTimeline.Person("Channel One", null);
    private static final List<PillTimeline.Person> ACTORS = Arrays.asList(
            new PillTimeline.Person("First Actor", "First Role"),
            new PillTimeline.Person("Second Actor", "Second Role"));
    private static final List<PillTimeline.Person> NONE = Collections.emptyList();

    public static void main(String[] args) {
        PillTimeline.Data film = data(FILM, "2h", BOTH, null, ACTORS, 0);
        PillTimeline timeline = new PillTimeline();
        expect(timeline.loading(film, 3_299, true, .8f, 2_000), TIME, null);
        expect(timeline.loading(film, 3_300, true, .49f, 3_001), KIND, "Movie");
        expect(timeline.loading(film, 3_500, true, .49f, 3_000), KIND, "Movie");
        expect(timeline.loading(film, 5_799, true, .60f, 3_001), KIND, "Movie");
        expect(timeline.loading(film, 5_800, true, .60f, 3_001), KIND, "Drama");
        expect(timeline.loading(film, 5_801, true, .60f, 3_000), KIND, "Drama");
        expect(timeline.loading(film, 7_300, true, .60f, 3_000), PLAY, "Drama");

        PillTimeline slow = new PillTimeline();
        expect(slow.loading(film, 3_299, true, 0f, -1), TIME, null);
        expect(slow.loading(film, 3_300, true, 0f, -1), KIND, "Movie");
        expect(slow.loading(film, 15_000, true, .49f, -1), KIND, "Drama");
        expect(slow.loading(film, 27_000, true, .95f, 3_000), PLAY, "Drama");
        timeline.reveal(6_300);
        expect(timeline.playback(film, 0, true, 100_000, Long.MAX_VALUE, false, 6_300), PLAY, "Movie");
        expect(timeline.playback(film, 0, false, 100_000, Long.MAX_VALUE, false, 6_899), PLAY, "Movie");
        expect(timeline.playback(film, 0, false, 100_000, Long.MAX_VALUE, false, 6_900), KIND, "Movie");
        at(timeline, film, 3_099, 100_000, KIND, "Movie");
        at(timeline, film, 3_100, 100_000, KIND, "Drama");
        at(timeline, film, 4_599, 100_000, KIND, "Drama");
        at(timeline, film, 4_600, 100_000, RUNTIME, "Runtime");
        at(timeline, film, 7_599, 100_000, RUNTIME, "Runtime");
        at(timeline, film, 7_600, 100_000, TIME, null);
        at(timeline, film, 10_600, 100_000, CRITICS, "Critics");
        at(timeline, film, 17_100, 100_000, SCORE, "IMDb");
        at(timeline, film, 23_600, 100_000, PERSON, "First Role");
        at(timeline, film, 31_100, 100_000, PERSON, "First Actor");
        at(timeline, film, 38_400, 100_000, PERSON, "Second Role");
        at(timeline, film, 45_900, 100_000, PERSON, "Second Actor");
        at(timeline, film, 53_200, 100_000, TIME, null);
        at(timeline, film, 70_000, 100_000, CRITICS, "Critics");
        at(timeline, film, 76_500, 100_000, SCORE, "IMDb");
        at(timeline, film, 83_000, 100_000, TIME, null); // Both actor phases need 14.8 s, with 14.5 s available.
        at(timeline, film, 97_500, 100_000, TIME, null);

        timeline.reset();
        at(timeline, film, 23_000, 60_000, PERSON, "First Role");
        at(timeline, film, 30_000, 60_000, PERSON, "First Role");
        timeline.reset();
        at(timeline, film, 23_000, 59_999, PERSON, "First Role");
        at(timeline, film, 45_000, 59_999, TIME, null);

        PillTimeline.Data collapsed = data(FILM, null, new RatingValues(-1, "8.2"), null, ACTORS, 0);
        timeline.reset();
        at(timeline, collapsed, 4_000, 90_000, SCORE, "Rating");
        at(timeline, collapsed, 10_500, 90_000, PERSON, "First Role");
        at(timeline, collapsed, 60_000, 90_000, SCORE, "Rating");
        at(timeline, collapsed, 66_500, 90_000, TIME, null);
        at(timeline, collapsed, 81_300, 90_000, TIME, null);

        timeline.reset();
        at(timeline, film, 4_000, 25_000, RUNTIME, "Runtime");
        expect(timeline.playback(film, 15_000, false, 25_000, Long.MAX_VALUE, false, 20_000), RUNTIME, "Runtime");
        expect(timeline.playback(film, 5_000, true, 25_000, Long.MAX_VALUE, true, 20_000), ALERT, null);
        at(timeline, film, 6_000, 25_000, RUNTIME, "Runtime");
        expect(timeline.playback(film, 17_000, true, 25_000, Long.MAX_VALUE, true, 20_000), ALERT, null);
        at(timeline, film, 17_000, 25_000, TIME, null); // The incomplete score was dropped.
        at(timeline, film, 22_500, 25_000, TIME, null);

        PillTimeline.Data creator = data(CREATOR, "2h", BOTH, CHANNEL, ACTORS, 1_200_000);
        timeline.reset();
        at(timeline, creator, 5_999, 200_000, KIND, "Drama");
        at(timeline, creator, 6_000, 200_000, PERSON, "Channel One");
        at(timeline, creator, 13_500, 200_000, PERSON, "First Actor");
        at(timeline, creator, 21_000, 200_000, PERSON, "Second Actor");
        at(timeline, creator, 28_500, 200_000, VIEWS, "1.2M views");
        at(timeline, creator, 33_500, 200_000, TIME, null);
        expect(timeline.playback(creator, 60_000, true, 200_000, 90_000, false, 60_000), PERSON, "Channel One");

        timeline.reset();
        PillTimeline.Data clip = data(CLIP, "2h", BOTH, CHANNEL, ACTORS, 1_200_000);
        expect(timeline.loading(clip, 3_300, true, .9f, -1), PAUSE, "Clip · Channel One");
        expect(timeline.loading(clip, 4_200, true, .9f, -1), KIND, "Clip · Channel One");
        at(timeline, clip, 0, 90_000, KIND, "Clip · Channel One");
        at(timeline, clip, 4_000, 90_000, TIME, null);
        at(timeline, clip, 60_000, 90_000, TIME, null);

        timeline.reset();
        PillTimeline.Data missing = data(FILM, null, null, null, NONE, 0);
        at(timeline, missing, 0, 90_000, KIND, "Movie");
        at(timeline, collapsed, 4_000, 90_000, SCORE, "Rating");
        at(timeline, film, 5_000, 90_000, SCORE, "Rating"); // A late runtime cannot reorder that score.
        timeline.reset();
        expect(timeline.loading(film, 3_300, true, .1f, -1), KIND, "Movie");
        timeline.reveal(3_500);
        expect(timeline.playback(film, 0, true, 100_000, Long.MAX_VALUE, false, 3_500), PLAY, "Movie");
        expect(timeline.playback(film, 600, true, 100_000, Long.MAX_VALUE, false, 4_100), KIND, "Movie");
        expect(timeline.playback(film, 700, true, 100_000, Long.MAX_VALUE, false, 4_200), KIND, "Movie");
        filmCredits();
        expandedFilmCredits();
        genreFallback();
        System.out.println("Pill loading, playback, fitting, alerts and buffering passed.");
    }

    private static void genreFallback() {
        PillTimeline.Data movie = new PillTimeline.Data(FILM, "Movie", null, null, null, null,
                NONE, 0, null, null, null, null, 2027, null);
        PillTimeline timeline = new PillTimeline();
        at(timeline, movie, 0, 90_000, KIND, "Movie · 2027");

        timeline.reset();
        PillTimeline.Data tv = new PillTimeline.Data(FILM, "TV Show", null, null, null, null,
                NONE, 0, "Breaking Bad", null, null, null, 2008, null);
        at(timeline, tv, 4_999, 90_000, TITLE, "Breaking Bad");
        at(timeline, tv, 5_000, 90_000, KIND, "TV Show · 2008");
        PillTimeline.Data resolved = new PillTimeline.Data(FILM, "TV Show", "Drama · Crime", null, null,
                null, NONE, 0, "Breaking Bad", null, null, null, 2008, null);
        at(timeline, resolved, 7_499, 90_000, KIND, "TV Show · 2008");
        at(timeline, tv, 7_500, 90_000, KIND, "TV Show · 2008");
        at(timeline, resolved, 7_700, 90_000, KIND, "Drama · Crime");
        expect(timeline.loading(movie, 3_300, true, .2f, -1), KIND, "Movie · 2027");
        expect(timeline.loading(movie, 6_300, true, .2f, -1), KIND, "Movie · 2027");
        expect(timeline.loading(resolved, 6_400, true, .2f, -1), KIND, "Drama · Crime");
        if (!"Drama · Crime".equals(PillTimeline.filmGenres("Movie, Drama · Crime / Mystery", "Movie · 2027")))
            throw new AssertionError("Expected at most two genres");
    }

    private static void filmCredits() {
        PillTimeline.Person director = new PillTimeline.Person("Director Name", null);
        PillTimeline.Person producer = new PillTimeline.Person("Producer Name", null);
        PillTimeline.Data film = new PillTimeline.Data(FILM, "Movie", "Drama", "2h", BOTH, null,
                ACTORS, 0, null, director, producer, "PRODUCER", 2025, "Released 2025");
        PillTimeline timeline = new PillTimeline();
        at(timeline, film, 45_300, 120_000, PERSON, "Second Actor");
        creditAt(timeline, film, 52_600, 120_000, PERSON, "Director Name", "DIRECTOR");
        creditAt(timeline, film, 60_100, 120_000, PERSON, "Producer Name", "PRODUCER");
        creditAt(timeline, film, 67_600, 120_000, YEAR, "Released 2025", "2025");
        at(timeline, film, 72_600, 120_000, TIME, null);
        at(timeline, film, 90_000, 120_000, CRITICS, "Critics");
        at(timeline, film, 96_500, 120_000, SCORE, "IMDb");

        timeline.reset();
        PillTimeline.Data tv = new PillTimeline.Data(FILM, "TV show", "Drama", null, null, null,
                NONE, 0, "The Show", null, producer, "CREATED BY", 2008, "2008–2014");
        at(timeline, tv, 0, 120_000, PLAY, "The Show");
        at(timeline, tv, 4_999, 120_000, TITLE, "The Show");
        at(timeline, tv, 5_000, 120_000, KIND, "TV show · 2008");
        creditAt(timeline, tv, 9_000, 120_000, PERSON, "Producer Name", "CREATED BY");
        creditAt(timeline, tv, 16_500, 120_000, YEAR, "2008–2014", "2008");

        timeline.reset();
        at(timeline, film, 30_500, 74_999, PERSON, "First Actor");
        creditAt(timeline, film, 37_800, 74_999, PERSON, "Director Name", "DIRECTOR");
        at(timeline, film, 45_300, 74_999, TIME, null);
        at(timeline, film, 60_000, 74_999, TIME, null);
        timeline.reset();
        creditAt(timeline, film, 37_800, 75_000, YEAR, "Released 2025", "2025");
        at(timeline, film, 45_000, 75_000, CRITICS, "Critics");
    }

    private static void expandedFilmCredits() {
        List<PillTimeline.Person> actors = new java.util.ArrayList<>();
        List<PillTimeline.Crew> crew = new java.util.ArrayList<>();
        for (int i = 1; i <= 5; i++) actors.add(new PillTimeline.Person("Actor " + i, "Character " + i));
        for (String role : Arrays.asList("DIRECTOR", "PRODUCER", "WRITER"))
            for (int i = 1; i <= 2; i++) crew.add(new PillTimeline.Crew(new PillTimeline.Person(role + " " + i, null), role));
        PillTimeline.Data film = new PillTimeline.Data(FILM, "Movie", "Drama", null, BOTH, null, actors, 0,
                "Title", crew, 2025, null);
        PillTimeline timeline = new PillTimeline();
        java.util.Set<PillTimeline.Person> shown = new java.util.HashSet<>();
        for (int time = 0; time < 74_000; time += 500) {
            PillTimeline.State state = timeline.playback(film, time, true, 75_000, Long.MAX_VALUE, false, time);
            if (state.slot == PERSON) shown.add(state.person);
        }
        if (shown.size() != 11 || !shown.containsAll(actors)) throw new AssertionError("Expected five actors and six crew");
        for (PillTimeline.Crew credit : crew)
            if (!shown.contains(credit.person)) throw new AssertionError("Missing " + credit.person.name);
    }

    private static void creditAt(PillTimeline timeline, PillTimeline.Data data, long position, long duration,
            PillTimeline.Slot slot, String text, String value) {
        PillTimeline.State state = timeline.playback(data, position, true, duration,
                Long.MAX_VALUE, false, 10_000 + position);
        expect(state, slot, text);
        if (!value.equals(state.value)) throw new AssertionError("Expected " + value + ", got " + state.value);
    }

    private static PillTimeline.Data data(PillTimeline.Kind kind, String runtime, RatingValues ratings,
            PillTimeline.Person channel, List<PillTimeline.Person> people, long views) {
        String label = kind == FILM ? "Movie" : kind == CLIP ? "Clip" : "Video";
        return new PillTimeline.Data(kind, label, "Drama", runtime, ratings, channel, people, views);
    }

    private static void at(PillTimeline timeline, PillTimeline.Data data, long position, long duration,
            PillTimeline.Slot slot, String text) {
        expect(timeline.playback(data, position, true, duration, Long.MAX_VALUE, false, 10_000 + position), slot, text);
    }

    private static void expect(PillTimeline.State state, PillTimeline.Slot slot, String text) {
        if (state.slot != slot || !java.util.Objects.equals(state.text, text))
            throw new AssertionError("Expected " + slot + " " + text + ", got " + state.slot + " " + state.text);
    }
}
