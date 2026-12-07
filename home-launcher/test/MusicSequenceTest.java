package com.homeswitch.launcher;

import java.time.ZonedDateTime;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class MusicSequenceTest {
    private static final long SALT = 91502520;
    private static final String SCOPE = "home/person_1";
    private static final String[][] SUBGENRES = {
            {"Slow R&B", "Neo Soul", "Soulful Amapiano", "Gospel Worship", "Slow R&B", "Private School Piano"},
            {"Chill Hip-Hop", "R&B", "Deep Amapiano", "Chill Hip-Hop", "R&B", "Deep Amapiano"},
            {"Mainstream Hip-Hop", "Log Drum Amapiano", "Gospel Praise", "Upbeat R&B", "Mainstream Hip-Hop", "Log Drum Amapiano"},
            {"Trap", "Party Amapiano", "Trap", "Party Amapiano", "Bacardi", "Trap"}
    };

    public static void main(String[] args) {
        long late = java.time.ZonedDateTime.of(2026, 12, 5, 23, 0, 0, 0, MusicSequence.ZONE)
                .toInstant().toEpochMilli();
        long hour = 3_600_000L;
        check(!MusicSequence.partyWindow(late, late - hour).partyDj, "A short late-night Party starts with singles");
        check(MusicSequence.partyWindow(late, late - 14 * hour).partyDj, "A long Party can serve DJ sets at night");
        check(!MusicSequence.partyWindow(late - 5 * hour, late - 14 * hour).partyDj, "Evening cannot trigger late DJ sets");
        check(!MusicSequence.partyWindow(late, 0).partyDj, "Old settings do not invent a Party start");
        check(MusicSequence.partyEnergyBias(3, late) > MusicSequence.partyEnergyBias(4, late),
                "Late Party favours a groove over nonstop hype");
        check(MixRules.djVisual("Smooth R&B Live DJ Set") && !MixRules.djVisual("R&B playlist"),
                "Late Party only seeks videos advertised as live DJ sets");
        MusicSequence.Song acoustic = MusicSequence.infer("Trap", 4, null, 4, null,
                "Example", "Same Song", "Same Song (Acoustic Version)");
        check(MusicSequence.Target.CHILL.accepts(acoustic) && !MusicSequence.Target.PARTY.accepts(acoustic),
                "A calm take outweighs a hype genre");
        MusicSequence.Song afro = new MusicSequence.Song(3, "Afrobeats", null, "davido", "With You");
        MusicSequence.Song rnb = new MusicSequence.Song(3, "R&B", null, "artist", "Dance track");
        MusicSequence.Song quiet = new MusicSequence.Song(1, "R&B", null, "artist", "Quiet track");
        check(MusicSequence.coupleTransition(2, 1, afro, rnb, MusicSequence.Target.PARTY) > 0,
                "compatible crossover songs from opposite libraries receive a bonus");
        check(MusicSequence.coupleTransition(2, 1, afro, quiet, MusicSequence.Target.PARTY) == 0,
                "library balance cannot bypass party energy");
        check(MusicSequence.coupleTransition(2, 2, afro, rnb, MusicSequence.Target.PARTY) == 0,
                "same-library songs do not receive the crossover bonus");

        inference();
        modeAndStationEligibility();
        quotasAndFeedback();
        List<ForYou.Item> pool = pool(120);
        activation("08:00 activation", pool, at(19, 8, 0), MusicSequence.Target.MORNING, false);
        activation("13:00 activation", pool, at(19, 13, 0), MusicSequence.Target.EARLY_AFTERNOON, false);
        activation("17:00 wind-down", pool, at(19, 17, 0), MusicSequence.Target.WIND_DOWN, true);
        lateSession("17:00 late afternoon", pool, at(19, 17, 0));
        lateSession("19:00 evening", pool, at(20, 19, 0));
        adjacentGenre(pool);
        afternoons(pool);
        resetWhilePlaying(pool);
        resetWhileClosed(pool);
        twentyNexts(pool);
        mixedGenres(pool);
        likedRecurrence(pool);
        smallCatalogue();
        switchModes(pool);
        midnight(pool);
    }

    private static void modeAndStationEligibility() {
        MusicSequence.Song mellow = infer("Amapiano", 0, "Deep Amapiano", 0, "Song");
        MusicSequence.Song hype = infer("Amapiano", 0, "Party Amapiano", 0, "Song");
        check(MusicSequence.Target.CHILL.accepts(mellow) && !MusicSequence.Target.CHILL.accepts(hype),
                "Switching to Chill excludes Party tracks even within the same genre");
        check(MusicSequence.Target.PARTY.accepts(hype) && !MusicSequence.Target.PARTY.accepts(mellow),
                "Switching to Party excludes low-energy tracks even within the same genre");
        check(MusicSequence.Target.WIND_DOWN.accepts(mellow) && !MusicSequence.Target.WIND_DOWN.accepts(hype),
                "Wind-down rejects hype before fallback ranking");
        check(MusicSequence.Target.DISCOVER.accepts(mellow) && MusicSequence.Target.DISCOVER.accepts(hype),
                "Discover can explore across energy levels");

        check(MusicSequence.Target.DISCOVER.accepts(mellow) && MusicSequence.Target.DISCOVER.accepts(hype),
                "Discover retains both energy ranges");
        MusicSequence.Song lucid = MusicSequence.infer("Hip-Hop", 3, null, 0, null,
                "Juice WRLD", "Lucid Dreams", "Lucid Dreams (Live)");
        MusicSequence.Song genericRap = MusicSequence.infer("Hip-Hop", 3, null, 0, null, "Artist", "Track", null);
        check(MusicSequence.Target.CHILL.accepts(lucid) && !MusicSequence.Target.PARTY.accepts(lucid),
                "Lucid Dreams fits Chill");
        check(!MusicSequence.Target.PARTY.accepts(genericRap), "Broad Hip-Hop alone is insufficient for Party");
        check(MusicSequence.Channel.HIP_HOP.accepts("South African Hip-Hop")
                && !MusicSequence.Channel.HIP_HOP.accepts("Amapiano"), "Hip-Hop stays in genre");
        check(MusicSequence.Channel.AMAPIANO.accepts("Private School Piano", true)
                && !MusicSequence.Channel.AMAPIANO.accepts("Hip-Hop", true)
                && !MusicSequence.Channel.HIP_HOP.accepts("Hip-Hop", true),
                "Amapiano allows matching mixes while other named stations keep their single-track rule");
        check(MusicSequence.Channel.HOUSE.accepts("Deep House")
                && !MusicSequence.Channel.HOUSE.accepts("Soulful Amapiano"), "House stays in genre");
    }

    private static void inference() {
        check(infer("Hip-Hop", 3, "Neo Soul", 0, "Song").band == 1, "BG cache can add a subgenre");
        check(infer("Amapiano", 3, "Deep Amapiano", 0, "Song").band == 2, "Deep piano is mellow");
        check(infer("Amapiano", 3, "Log Drum Amapiano", 0, "Song").band == 3, "Log drum is lively");
        check(infer("South African Gospel", 1, "Gospel", 3, "Song").band == 3, "Channel praise tag wins over broad genre");
        check(infer("Hip-Hop", 3, "Hip Hop/Rap", 4, "Song (Slowed)").band == 3, "Slowed title lowers tagged energy once");
        check(infer("Worship", 1, null, 0, "Song (Acoustic)").band == 1, "Band clamps low");
        check(infer("Trap", 0, null, 0, "Song (Club Remix)").band == 4, "Band clamps high");
        check(infer("R&B", 2, null, 0, "Nightclub").band == 2, "Title cues use word boundaries");
        MusicSequence.Song first = infer("Amapiano", 3, null, 0, "Song (feat. Guest One & Guest Two)");
        MusicSequence.Song guest = MusicSequence.infer("Hip-Hop", 3, null, 0, null, "guest two", "Other", null);
        MusicSequence.Song other = MusicSequence.infer("Hip-Hop", 3, null, 0, null, "stranger", "Other", null);
        check(MusicSequence.transition(first, guest) > MusicSequence.transition(first, other), "Featured artist adds continuity");
    }

    private static MusicSequence.Song infer(String genre, int band, String details, int tagged, String title) {
        return MusicSequence.infer(genre, band, details, tagged, null, "artist", title, null);
    }

    private static void quotasAndFeedback() {
        MusicSequence.Session session = new MusicSequence.Session(SCOPE, "2026-11-19", SALT);
        MusicSequence.Target late = MusicSequence.Target.LATE_AFTERNOON;
        MusicSequence.Song calm = infer("Worship", 1, null, 0, "Song"), mellow = infer("R&B", 2, null, 0, "Song");
        MusicSequence.Song lively = infer("Hip-Hop", 3, null, 0, "Song"), hype = infer("Trap", 4, null, 0, "Song");
        for (int i = 0; i < 7; i++) {
            check(session.allows(lively, hype, late) == (i >= 4), "Hype needs four other late picks");
            check(!session.allows(calm, lively, late), "A two-band jump needs seven ordinary transitions");
            session.picked("regular", mellow, lively, late, false);
        }
        check(session.allows(mellow, hype, late), "Both quotas can be used together");
        session.picked("exception", mellow, hype, late, false);
        check(!session.allows(mellow, hype, late), "An allowance is used on promotion");
        check(!session.allows(calm, hype, MusicSequence.Target.ANY), "Just Me also blocks three-band jumps");
        check(!session.allows(lively, lively, MusicSequence.Target.WIND_DOWN), "Wind-down caps energy");
        check(MusicRadio.feedback(60, false, true) == 55, "Discovery completion increases discovery share");
        check(MusicRadio.feedback(60, false, false) == 65, "A discovery skip increases familiar share");
        check(MusicRadio.feedback(60, true, true) == 60, "Familiar feedback leaves discovery share alone");
    }

    private static void activation(String name, List<ForYou.Item> pool, long now, MusicSequence.Target target,
                                   boolean visit) {
        Simulation sim = new Simulation(pool, SCOPE);
        Stats stats = new Stats(name, pool.size());
        boolean windDown = visit && DayPart.visit(17 * 60, 8 * 60, 17 * 60 + 30) == DayPart.WIND_DOWN;
        for (int i = 0; i < 10; i++) {
            long start = now + i * 120_000L;
            MusicSequence.Window window = MusicSequence.window(start, true, windDown);
            check(window.target == target, "Activation uses the expected SAST target");
            ForYou.Item next = sim.next(stats, start, window, i % 2 == 0);
            check(next.song.band >= target.low && next.song.band <= target.high, "Activation stays on target");
        }
        stats.checkFamiliarMix();
        stats.print();
    }

    private static void lateSession(String name, List<ForYou.Item> pool, long now) {
        Simulation sim = new Simulation(pool, SCOPE);
        Stats stats = new Stats(name, pool.size());
        for (int i = 0; i < 20; i++) {
            long start = now + i * 120_000L;
            MusicSequence.Window window = MusicSequence.window(start, true, false);
            check(window.target == MusicSequence.Target.LATE_AFTERNOON, "Late-afternoon and evening share a target");
            sim.next(stats, start, window, i == 0);
            check(stats.hype * 5 <= stats.picks, "Hype is capped throughout the session");
        }
        check(stats.hype > 0 && stats.hype <= 4, "Compatible hype uses available late-day slots");
        check(stats.genres.size() >= 2, "A healthy pool serves both a star genre and a compatible guest");
        stats.checkFamiliarMix();
        stats.print();
    }

    private static void adjacentGenre(List<ForYou.Item> pool) {
        List<ForYou.Item> options = new ArrayList<>();
        for (ForYou.Item item : pool) {
            String genre = item.song.genre;
            if (item.song.band == 1 && (genre.equals("gospel") || item.song.genreFamily == MusicGenre.Family.SOUL)
                    || item.song.band == 2 && (genre.equals("hip-hop") || genre.equals("r&b"))) options.add(item);
        }
        Simulation sim = new Simulation(options, SCOPE);
        Stats stats = new Stats("adjacent genre", options.size());
        for (int i = 0; i < 20; i++) {
            long now = at(19, 17, 0) + i * 120_000L;
            sim.next(stats, now, MusicSequence.window(now, true, false), false);
        }
        check(stats.genres.size() >= 2, "A compatible guest plays alongside the star");
    }

    private static void afternoons(List<ForYou.Item> pool) {
        Simulation sim = new Simulation(pool, SCOPE);
        Stats stats = new Stats("3 afternoons", pool.size());
        Set<String> firstPicks = new HashSet<>();
        for (int day = 19; day <= 21; day++) {
            Stats visit = new Stats("visit", pool.size());
            sim.current = null;
            long now = at(day, 15, 30);
            for (int i = 0; i < 10; i++) {
                long start = now + i * 120_000L;
                ForYou.Item next = sim.next(stats, start, MusicSequence.window(start, true, false), false);
                visit.ids.add(next.id);
                if (i == 0) firstPicks.add(next.id);
            }
            check(visit.ids.size() == 10, "No duplicate within an afternoon");
        }
        check(firstPicks.size() > 1, "Different dates change the day's choices");
        check(stats.hype * 5 <= stats.picks, "Late-afternoon hype share stays within the cap");
        stats.checkFamiliarMix();
        stats.print();
    }

    private static void resetWhilePlaying(List<ForYou.Item> pool) {
        Simulation sim = new Simulation(pool, SCOPE);
        Stats stats = new Stats("06:00 playing", pool.size());
        long before = at(20, 5, 58), after = at(20, 6, 0);
        MusicSequence.Window old = MusicSequence.window(before, true, false);
        ForYou.Item current = sim.next(stats, before, old, false);
        String oldId = sim.session(old);
        FullRotation.Choice queued = sim.pick(before, old, false);
        check(queued.item != null && sim.session(old).equals(oldId), "Planning leaves the current session intact");
        sim.feed.record(current, ForYou.Signal.FULL_SKIP, 1, before);
        String key = current.keys[0];
        double prior = sim.feed.affinity(key, before);
        sim.feed.full.active(after, true);
        check(sim.session(old).equals(oldId), "Crossing 06:00 while playing does not reset");
        MusicSequence.Window fresh = MusicSequence.window(after, true, false);
        check(!fresh.matches(old), "Queued next is stale at the boundary");
        sim.next(stats, after, fresh, false);
        check(!sim.session(fresh).equals(oldId), "First new selection gives the day a fresh session ID");
        check(sim.feed.affinity(key, after) > prior && sim.feed.history.get(current.id).musicPlayedAt == before,
                "Reset clears boosts and preserves playback history");
        stats.print();
    }

    private static void resetWhileClosed(List<ForYou.Item> pool) {
        Simulation before = new Simulation(pool, SCOPE);
        Stats stats = new Stats("06:00 closed", pool.size());
        long early = at(20, 5, 55), later = at(20, 8, 0);
        MusicSequence.Window old = MusicSequence.window(early, true, false);
        before.next(stats, early, old, true);
        String oldId = before.session(old);
        Simulation reopened = new Simulation(pool, SCOPE);
        reopened.feed.history.putAll(before.feed.history);
        MusicSequence.Window fresh = MusicSequence.window(later, true, false);
        Simulation secondLaunch = new Simulation(pool, SCOPE);
        secondLaunch.feed.history.putAll(before.feed.history);
        ForYou.Item expected = secondLaunch.pick(later, fresh, true).item;
        check(secondLaunch.session(fresh).equals(reopened.session(fresh)), "Same-day cold starts share a logical ID");
        ForYou.Item after = reopened.next(stats, later, fresh, true);
        check(after == expected, "Cold start has the day's deterministic seed");
        check(!oldId.equals(reopened.session(fresh)), "Next-day cold start has a new session ID");
        stats.print();
    }

    private static void twentyNexts(List<ForYou.Item> pool) {
        Simulation sim = new Simulation(pool, SCOPE);
        Stats stats = new Stats("20 Nexts + opener", pool.size());
        long now = at(19, 16, 0);
        for (int i = 0; i <= 20; i++) {
            long start = now + i * 3_000L;
            if (i > 0) {
                sim.feed.full.userNext(start);
                if (i % 3 == 0) sim.feed.full.musicFeedback(sim.current, start, false);
            }
            sim.next(stats, start, MusicSequence.window(start, true, false), false);
        }
        check(stats.ids.size() == 21, "Twenty quick Nexts keep all recordings unique");
        check(stats.hype * 5 <= stats.picks, "Rapid Next preserves the hype cap");
        check(stats.familiar * 100 >= stats.picks * 55 && stats.familiar * 100 <= stats.picks * 80,
                "Rapid discovery skips retain a bounded familiar share");
        stats.print();
    }

    private static void mixedGenres(List<ForYou.Item> pool) {
        Simulation sim = new Simulation(pool, ViewingModes.DEFAULT);
        Stats stats = new Stats("mixed genres / Just Me", pool.size());
        long now = at(19, 8, 0);
        check(MusicSequence.window(now, false, true).matches(MusicSequence.window(at(19, 17, 0), false, false)),
                "Just Me has no clock or visit target");
        for (int i = 0; i < 24; i++) {
            long start = now + i * 120_000L;
            sim.next(stats, start, MusicSequence.window(start, false, false), false);
        }
        check(stats.genres.size() >= 3 && stats.artists.size() >= 8, "The playlist mixes genres and artists");
        stats.checkFamiliarMix();
        stats.print();
    }

    private static void likedRecurrence(List<ForYou.Item> pool) {
        Simulation sim = new Simulation(pool, SCOPE);
        Stats stats = new Stats("liked recurrence", pool.size());
        long now = at(19, 13, 0);
        ForYou.Item liked = pool.get(2);
        sim.feed.applyVote(sim.feed.toggleVote(liked, 1, now));
        VibeSeed anchor = new VibeSeed("Anchor", "Song");
        sim.feed.full.musicEvidence(Collections.singletonList(new MusicVibe(anchor, liked.song,
                Collections.<String>emptySet(), 0, Double.NaN, Double.NaN, null)),
                Collections.<String, MusicListening.Love>emptyMap());
        int recurrences = 0;
        for (int day = 19; day <= 21; day++) {
            long start = at(day, 13, 0);
            MusicSequence.Window window = MusicSequence.window(start, true, false);
            sim.current = null;
            for (int i = 0; i < 10; i++) {
                long later = start + i * 120_000L;
                if (sim.next(stats, later, window, false) != liked) continue;
                recurrences++;
                sim.feed.full.settled(liked, "test-" + sim.attempt, later + 60_000,
                        FullPlayback.Completion.COMPLETED, false, 60_000);
                check(sim.pick(later + 60_000, window, false, Collections.singletonList(liked)).item == null,
                        "Liked songs still obey within-session spacing");
            }
        }
        check(recurrences >= 2 && sim.feed.vote(liked.id) == 1,
                "A liked completed song recurs during later visits");
        System.out.println("Liked recording appeared on " + recurrences + "/3 visits");
        stats.checkFamiliarMix();
        stats.print();
    }

    private static void smallCatalogue() {
        List<ForYou.Item> pool = new ArrayList<>();
        for (ForYou.Item item : pool(120)) {
            if (item.song.band == 2 && item.song.genreFamily == MusicGenre.Family.RNB) pool.add(item);
            if (pool.size() == 5) break;
        }
        check(pool.size() == 5, "Small compatible catalogue fixture");
        Simulation sim = new Simulation(pool, SCOPE);
        Stats stats = new Stats("small catalogue", pool.size());
        long now = at(19, 8, 0);
        for (int i = 0; i < pool.size(); i++) {
            long start = now + i * 120_000L;
            sim.next(stats, start, MusicSequence.window(start, true, false), i % 2 == 0);
        }
        check(sim.pick(now + 600_000, MusicSequence.window(now, true, false), false).item == null && sim.refills > 0,
                "A small pool requests discovery and gracefully exhausts");
        stats.print();
    }

    private static void switchModes(List<ForYou.Item> pool) {
        Simulation guest = new Simulation(pool, SCOPE), owner = new Simulation(pool, ViewingModes.DEFAULT);
        long now = at(19, 13, 0);
        MusicSequence.Window active = MusicSequence.window(now, true, false), neutral = MusicSequence.window(now, false, false);
        Stats stats = new Stats("switch away/back", pool.size());
        Stats away = new Stats("away", pool.size());
        ForYou.Item first = guest.next(stats, now, active, true);
        String id = guest.session(active);
        for (int i = 1; i <= 5; i++) owner.next(away, now + i * 120_000L, neutral, false);
        ForYou.Seen ownerHistory = owner.feed.history.get(first.id);
        check(!id.equals(owner.session(neutral)) && (ownerHistory != null && ownerHistory.fullShown > 0)
                == away.ids.contains(first.id), "Session IDs and playback history are scoped");
        guest.current = null;
        for (int i = 6; i <= 10; i++) guest.next(stats, now + i * 120_000L, active, false);
        check(guest.session(active).equals(id) && stats.ids.size() == 6, "Returning keeps the same guest session");
        stats.print();
    }

    private static void midnight(List<ForYou.Item> pool) {
        Simulation sim = new Simulation(pool, SCOPE);
        Stats stats = new Stats("midnight", pool.size());
        long before = at(19, 23, 56), after = at(20, 0, 0);
        MusicSequence.Window old = MusicSequence.window(before, true, false);
        MusicSequence.Window fresh = MusicSequence.window(after, true, false);
        check(old.matches(fresh), "Midnight retains the same day and night target");
        sim.next(stats, before, old, false);
        String id = sim.session(old);
        for (int i = 0; i < 5; i++) sim.next(stats, after + i * 120_000L, fresh, false);
        check(id.equals(sim.session(fresh)), "Midnight retains the session ID");
        stats.print();
    }

    private static List<ForYou.Item> pool(int size) {
        List<ForYou.Item> result = new ArrayList<>();
        for (int i = 0; i < size; i++) result.add(track(i, i % 10 < 2 ? 1 : i % 10 < 5 ? 2 : i % 10 < 8 ? 3 : 4));
        return result;
    }

    private static ForYou.Item track(int i, int band) {
        String[] styles = SUBGENRES[band - 1];
        String style = styles[(i / 10 + i % 10) % styles.length];
        String title = "Track " + i;
        MusicSequence.Song tags = MusicSequence.infer(style, band, null, 0, null, null, title, null);
        String artist = tags.genre + " artist " + i % 11;
        MusicRules.Recording recording = MusicRules.recording(title, artist, null);
        MusicSequence.Song song = MusicSequence.infer(style, band, null, 0, null, recording.artist, title, null);
        return new ForYou.Item("song-" + i, artist, song.genre, "music", "music", 100 + 20 * i, 0,
                1 + i % 3, 1, recording.key, recording, 0, song);
    }

    private static long at(int day, int hour, int minute) {
        return ZonedDateTime.of(LocalDateTime.of(2026, 11, day, hour, minute), MusicSequence.ZONE)
                .toInstant().toEpochMilli();
    }

    private static final class Simulation {
        final ForYou feed = new ForYou();
        final List<ForYou.Item> pool;
        final String scope;
        ForYou.Item current;
        int attempt, refills;

        Simulation(List<ForYou.Item> pool, String scope) {
            this.pool = pool;
            this.scope = scope;
            for (int i = 0; i < pool.size(); i++)
                if (i % 12 < 8)
                    feed.full.songPlayed(pool.get(i), at(10, 13, 0));
        }

        String session(MusicSequence.Window window) { return feed.full.beginMusic(scope, window.day, SALT); }

        FullRotation.Choice pick(long now, MusicSequence.Window window, boolean dock) {
            return pick(now, window, dock, pool);
        }

        FullRotation.Choice pick(long now, MusicSequence.Window window, boolean dock, List<ForYou.Item> options) {
            return feed.full.pickMusic(options, current, now, scope, SALT, window, true, dock, new Runnable() {
                @Override public void run() { refills++; }
            });
        }

        ForYou.Item next(Stats stats, long now, MusicSequence.Window window, boolean dock) {
            return next(stats, now, window, dock, pool);
        }

        ForYou.Item next(Stats stats, long now, MusicSequence.Window window, boolean dock, List<ForYou.Item> options) {
            FullRotation.Choice choice = pick(now, window, dock, options);
            check(choice.item != null, stats.name + " unexpectedly ran out of eligible songs after " + stats.picks);
            stats.add(current, choice);
            feed.full.promoteMusic(choice, current, window, now, scope, SALT);
            feed.full.picked(choice.item, now, choice.temperature == 1);
            feed.full.shown(choice.item, "test-" + ++attempt, now);
            feed.full.songPlayed(choice.item, now);
            current = choice.item;
            return current;
        }
    }

    private static final class Stats {
        final String name;
        final int pool;
        final Set<String> ids = new HashSet<>(), artists = new HashSet<>(), genres = new HashSet<>();
        int picks, jumps, hype, familiar, transitions;

        Stats(String name, int pool) { this.name = name; this.pool = pool; }

        void add(ForYou.Item previous, FullRotation.Choice choice) {
            ForYou.Item next = choice.item;
            picks++;
            ids.add(next.id);
            genres.add(next.song.genre);
            artists.add(next.recording.artist);
            if (next.song.band == 4) hype++;
            if (choice.familiar) familiar++;
            if (previous == null) return;
            transitions++;
            int jump = MusicSequence.jump(previous.song, next.song);
            if (jump >= 2) jumps++;
            check(jump <= 2 && jumps * 8 <= transitions, name + " exceeds the band jump limit");
            check(!previous.recording.artist.equals(next.recording.artist), "Consecutive lead artists differ");
        }

        void checkFamiliarMix() {
            check(familiar * 100 >= picks * 50 && familiar * 100 <= picks * 65, name + " familiar share " + familiar + "/" + picks);
        }

        void print() {
            System.out.printf(Locale.ROOT,
                    "%s | pool=%d picks=%d unique=%d repeats=%d jumps=%d/%d band4=%d/%d familiar=%d/%d genres=%d artists=%d%n",
                    name, pool, picks, ids.size(), picks - ids.size(), jumps, transitions, hype, picks,
                    familiar, picks, genres.size(), artists.size());
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
