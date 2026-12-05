package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.homeswitch.ui.PillSlotState;

/** The underlying pill keeps following the preview while an alert owns the display. */
final class PillTimeline {
    static final long ARRIVAL_MS = 3_300, END_LEAD_MS = 2_500;
    static final long REVEAL_PLAY_MS = 600;
    static final long KIND_MS = 2_500;
    private static final long MIN_MS = 4_000, REPLAY_LEAD_MS = 30_000;
    private static final long RATING_MS = 6_500, PERSON_MS = 7_500, ACTOR_MS = 7_300;

    enum Kind { FILM, CREATOR, CLIP, OTHER }
    enum Slot { TIME, PAUSE, TITLE, KIND, PLAY, RUNTIME, CRITICS, SCORE, PERSON, YEAR, VIEWS, ALERT }

    static class Person {
        final String name, character;
        Person(String name, String character) {
            this.name = name;
            this.character = character;
        }
    }

    static final class Crew {
        final Person person;
        final String role;

        Crew(Person person, String role) {
            this.person = person;
            this.role = role;
        }
    }

    static final class Data {
        final Kind kind;
        final String label, genre, runtime;
        final RatingValues ratings;
        final Person channel, director, maker;
        final String title, makerRole, yearText;
        final int startYear;
        final List<Person> people;
        final List<Crew> crew;
        final long views;

        Data(Kind kind, String label, String genre, String runtime, RatingValues ratings,
                Person channel, List<Person> people, long views) {
            this(kind, label, genre, runtime, ratings, channel, people, views, null, null, null, null, 0, null);
        }

        Data(Kind kind, String label, String genre, String runtime, RatingValues ratings,
                Person channel, List<Person> people, long views, String title, Person director,
                Person maker, String makerRole, int startYear, String yearText) {
            this(kind, label, genre, runtime, ratings, channel, people, views, title, director, maker,
                    makerRole, startYear, yearText, null);
        }

        Data(Kind kind, String label, String genre, String runtime, RatingValues ratings,
                Person channel, List<Person> people, long views, String title, List<Crew> crew,
                int startYear, String yearText) {
            this(kind, label, genre, runtime, ratings, channel, people, views, title, null, null,
                    null, startYear, yearText, crew);
        }

        private Data(Kind kind, String label, String genre, String runtime, RatingValues ratings,
                Person channel, List<Person> people, long views, String title, Person director,
                Person maker, String makerRole, int startYear, String yearText, List<Crew> crew) {
            this.crew = crew;
            this.title = title;
            this.director = director;
            this.maker = maker;
            this.makerRole = makerRole;
            this.startYear = startYear;
            this.yearText = yearText;
            this.kind = kind;
            this.label = label;
            this.genre = genre;
            this.runtime = runtime;
            this.ratings = ratings;
            this.channel = channel;
            this.people = people;
            this.views = views;
        }
    }

    static final class State {
        final Slot slot;
        final String text, value;
        final Person person;

        State(Slot slot, String text, String value, Person person) {
            this.slot = slot;
            this.text = text;
            this.value = value;
            this.person = person;
        }

        boolean same(State other) {
            return other != null && slot == other.slot && Objects.equals(text, other.text)
                    && Objects.equals(value, other.value)
                    && Objects.equals(person == null ? null : person.name,
                            other.person == null ? null : other.person.name);
        }
    }

    private static final State TIME = new State(Slot.TIME, null, null, null);
    private static final State ALERT = new State(Slot.ALERT, null, null, null);
    private long position = -1, revealedAt = -1;
    private long labelUntil, loadingKindAt = -1, loadingGenreAt = -1;
    private String previewLabel;
    private boolean loadingIntroduced;
    private Plan opening, ending;

    void reset() {
        position = revealedAt = -1;
        previewLabel = null;
        loadingIntroduced = false;
        labelUntil = 0;
        loadingKindAt = loadingGenreAt = -1;
        opening = ending = null;
    }

    State loading(Data data, long sinceFocus, boolean loading, float progress, long eta) {
        if (!loading || sinceFocus < ARRIVAL_MS) return TIME;
        boolean halfway = loadingIntroduced && progress >= .5f;
        loadingIntroduced = true;
        boolean imminent = eta >= 0 && eta <= 3_000;
        if (data.kind == Kind.FILM) {
            if (loadingKindAt < 0) loadingKindAt = sinceFocus;
            long phase = sinceFocus - loadingKindAt;
            String label = filmLabel(data, phase);
            boolean hasGenre = phase >= KIND_MS && !label.equals(kindLabel(data));
            if (hasGenre && loadingGenreAt < 0) loadingGenreAt = sinceFocus;
            labelUntil = loadingGenreAt < 0 ? loadingKindAt + KIND_MS : loadingGenreAt + MIN_MS - KIND_MS;
            boolean allowPlay = !hasGenre || sinceFocus >= labelUntil;
            return new State(phase >= KIND_MS && imminent && allowPlay ? Slot.PLAY : Slot.KIND,
                    label, null, null);
        }
        Slot slot = halfway ? (imminent ? Slot.PLAY : Slot.KIND) : Slot.PAUSE;
        return new State(slot, holdLabel(halfway ? genre(data) : loadingLabel(data), sinceFocus), null, null);
    }

    private String holdLabel(String text, long sinceFocus) {
        if (sinceFocus >= labelUntil && !Objects.equals(previewLabel, text)) {
            previewLabel = text;
            labelUntil = sinceFocus + PillSlotState.PREVIEW_LABEL_MIN_MS;
        }
        return previewLabel;
    }

    long labelUntil() { return labelUntil; }

    void reveal(long sinceFocus) { revealedAt = sinceFocus; }

    State playback(Data data, long sample, boolean playing, long duration, long limit, boolean alert,
            long sinceFocus) {
        if (playing) position = Math.max(position, sample);
        if (position < 0) return alert ? ALERT : TIME;
        long cutoff = Math.min(limit, Math.max(0, duration - END_LEAD_MS));
        if (position >= cutoff) return alert ? ALERT : TIME;

        long endPosition = limit < duration - END_LEAD_MS ? limit : duration;
        long replay = endPosition - REPLAY_LEAD_MS;
        boolean shortFilm = data.kind == Kind.FILM && endPosition < 75_000;
        boolean repeat = replay < cutoff && (data.kind == Kind.FILM && !shortFilm
                && (data.crew == null || endPosition >= 95_000)
                || data.kind == Kind.CREATOR && endPosition >= 60_000);
        Plan end = new Plan(replay, cutoff);
        if (repeat) {
            if (data.kind == Kind.FILM) {
                ratings(end, data.ratings);
            } else {
                person(end, data.channel, "CHANNEL");
            }
            ending = accept(ending, end);
            if (position >= replay && !ending.entries.isEmpty()) return alert ? ALERT : ending.at(position);
        }

        Plan first = new Plan(0, !repeat || ending.entries.isEmpty() ? cutoff : replay);
        long revealLead = data.kind == Kind.FILM && data.title == null && revealedAt >= 0 ? REVEAL_PLAY_MS : 0;
        long intro = data.kind == Kind.CREATOR && data.channel != null ? 6_000 : MIN_MS + revealLead;
        if (data.title != null) first.add(new State(Slot.TITLE, data.title, null, null), 5_000);
        long genreEnd = first.next + intro;
        first.add(new State(Slot.KIND, null, null, null), Math.min(intro, first.limit - first.next));
        first.next = genreEnd;
        if (data.kind == Kind.FILM) {
            if (data.runtime != null && first.add(new State(Slot.RUNTIME, "Runtime", data.runtime, null), 3_000))
                first.next += 3_000;
            ratings(first, data.ratings);
            if (data.crew != null) {
                filmPeople(first, data);
                if (data.yearText != null)
                    first.add(new State(Slot.YEAR, data.yearText, Integer.toString(data.startYear), null), 5_000);
            } else {
                actors(first, data.people, shortFilm ? 1 : 2);
                person(first, data.director, "DIRECTOR");
                if (!shortFilm) {
                    person(first, data.maker, data.makerRole);
                    if (data.yearText != null)
                        first.add(new State(Slot.YEAR, data.yearText, Integer.toString(data.startYear), null), 5_000);
                }
            }
        } else if (data.kind == Kind.CREATOR) {
            person(first, data.channel, "CHANNEL");
            for (int i = 0; i < Math.min(2, data.people.size()); i++) person(first, data.people.get(i), "WITH");
            if (data.views > 0) first.add(new State(Slot.VIEWS, compactViews(data.views) + " views", null, null), 5_000);
        }
        opening = accept(opening, first);
        if (alert) return ALERT;
        State state = opening.at(position);
        if (state.slot == Slot.TITLE)
            return position < REVEAL_PLAY_MS ? new State(Slot.PLAY, state.text, null, null) : state;
        if (state.slot != Slot.KIND) return state;
        if (data.kind == Kind.FILM) {
            long phase = position - (data.title == null ? revealLead : 5_000);
            return filmIntro(data, phase, sinceFocus);
        }
        return intro(data, sinceFocus);
    }

    State intro(Data data, long sinceFocus) {
        if (data.kind == Kind.FILM) return filmIntro(data, 0, sinceFocus);
        boolean revealPlay = revealedAt >= 0 && sinceFocus - revealedAt < REVEAL_PLAY_MS;
        return new State(revealPlay ? Slot.PLAY : Slot.KIND, holdLabel(genre(data), sinceFocus), null, null);
    }

    private State filmIntro(Data data, long phase, long sinceFocus) {
        boolean revealPlay = revealedAt >= 0 && sinceFocus - revealedAt < REVEAL_PLAY_MS;
        return new State(revealPlay ? Slot.PLAY : Slot.KIND, filmLabel(data, phase), null, null);
    }

    private static String filmLabel(Data data, long phase) {
        String genres = filmGenres(data.genre, data.label);
        if (phase >= KIND_MS && genres != null) return genres;
        return kindLabel(data);
    }

    private static String kindLabel(Data data) {
        if (data.startYear > 0 && !data.label.endsWith(" · " + data.startYear))
            return data.label + " · " + data.startYear;
        return data.label;
    }

    static String filmGenres(String genre, String label) {
        if (genre == null || genre.isEmpty()) return null;
        String first = null;
        for (String part : genre.split("\\s*[·,/]\\s*")) {
            String value = part.trim();
            if (value.isEmpty() || value.equalsIgnoreCase("Movie") || value.equalsIgnoreCase("TV Show")
                    || value.equalsIgnoreCase(label)) continue;
            if (first == null) first = value;
            else if (!first.equalsIgnoreCase(value)) return first + " · " + value;
        }
        return first;
    }

    /** Late metadata can fill future slots without rearranging content already on the clock. */
    private Plan accept(Plan previous, Plan candidate) {
        if (previous == null || previous.limit != candidate.limit) return candidate;
        int i = 0;
        while (i < previous.entries.size() || i < candidate.entries.size()) {
            Entry before = i < previous.entries.size() ? previous.entries.get(i) : null;
            Entry after = i < candidate.entries.size() ? candidate.entries.get(i) : null;
            if ((before == null || before.start >= position) && (after == null || after.start >= position)) break;
            if (before == null || after == null || before.start != after.start || before.end != after.end
                    || !before.state.same(after.state)) return previous;
            i++;
        }
        return candidate;
    }

    private static String loadingLabel(Data data) {
        return data.kind == Kind.CLIP && data.channel != null
                ? data.label + " · " + data.channel.name : data.label;
    }

    private static String genre(Data data) {
        if (data.kind != Kind.CLIP && data.genre != null && !data.genre.isEmpty()) return data.genre;
        return loadingLabel(data);
    }

    private static void ratings(Plan plan, RatingValues ratings) {
        if (ratings == null) return;
        if (ratings.tomatoes >= 0)
            plan.add(new State(Slot.CRITICS, "Critics", ratings.tomatoes + "%", null), RATING_MS);
        if (ratings.score != null)
            plan.add(new State(Slot.SCORE, ratings.imdb ? "IMDb" : "Rating", ratings.score, null), RATING_MS);
    }

    /** Interleave billed actors and crew so a short preview can show several roles. */
    private static void filmPeople(Plan plan, Data data) {
        List<Crew> directors = new ArrayList<>(), producers = new ArrayList<>(), writers = new ArrayList<>();
        for (Crew credit : data.crew) {
            if ("DIRECTOR".equals(credit.role)) directors.add(credit);
            else if ("PRODUCER".equals(credit.role)) producers.add(credit);
            else writers.add(credit);
        }
        List<List<Crew>> roles = java.util.Arrays.asList(directors, producers, writers);
        for (int i = 0; i < 5; i++) {
            if (i < data.people.size()) {
                Person actor = data.people.get(i);
                plan.add(new State(Slot.PERSON, actor.name, "ACTOR", actor), 3_000);
            }
            if (i >= 2) continue;
            for (List<Crew> group : roles) if (i < group.size()) {
                Crew credit = group.get(i);
                plan.add(new State(Slot.PERSON, credit.person.name, credit.role, credit.person), 3_000);
            }
        }
    }

    private static void actors(Plan plan, List<Person> actors, int max) {
        for (int i = 0; i < Math.min(max, actors.size()); i++) {
            Person actor = actors.get(i);
            long duration = actor.character == null ? ACTOR_MS : PERSON_MS + ACTOR_MS;
            if (plan.next + duration > plan.limit) break;
            if (actor.character != null) plan.add(new State(Slot.PERSON, actor.character, "AS", actor), PERSON_MS);
            plan.add(new State(Slot.PERSON, actor.name, "ACTOR", actor), ACTOR_MS);
        }
    }

    private static void person(Plan plan, Person person, String label) {
        if (person != null) plan.add(new State(Slot.PERSON, person.name, label, person), PERSON_MS);
    }

    private static String compactViews(long count) {
        if (count < 1_000) return Long.toString(count);
        double value = count;
        String[] units = {"", "K", "M", "B", "T"};
        int unit = 0;
        while (value >= 999.95 && unit < units.length - 1) {
            value /= 1_000;
            unit++;
        }
        String rounded = String.format(Locale.US, "%.1f", value);
        if (rounded.endsWith(".0")) rounded = rounded.substring(0, rounded.length() - 2);
        return rounded + units[unit];
    }

    private static final class Entry {
        final long start, end;
        final State state;
        Entry(long start, long end, State state) {
            this.start = start;
            this.end = end;
            this.state = state;
        }
    }

    private static final class Plan {
        final long limit;
        final List<Entry> entries = new ArrayList<>();
        long next;

        Plan(long start, long limit) {
            next = start;
            this.limit = limit;
        }

        boolean add(State state, long duration) {
            if (next + duration > limit) return false;
            entries.add(new Entry(next, next + duration, state));
            next += duration;
            return true;
        }

        State at(long position) {
            for (Entry entry : entries) {
                if (position >= entry.start && position < entry.end) return entry.state;
            }
            return TIME;
        }
    }
}
