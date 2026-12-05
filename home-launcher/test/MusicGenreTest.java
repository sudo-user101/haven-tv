package com.homeswitch.launcher;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Function;

import static com.homeswitch.launcher.MusicGenre.Family;

public final class MusicGenreTest {
    private static final long MORNING = at(8), AFTERNOON = at(16);
    private static final String GUEST = "guest";
    private static final String[] GUEST_GENRES = {"Hip-Hop", "Chill Hip-Hop", "R&B", "SA Gospel",
            "Soulful Amapiano", "Deep Amapiano", "Trap", "Upbeat R&B"};
    private static final String[] OWNER_GENRES = {"Hip-Hop", "Old-School Hip-Hop", "R&B",
            "Private School Piano", "Rock", "Country"};
    private static final int[] GUEST_BANDS = {3, 2, 2, 1, 1, 2, 4, 3};
    private static final int[] OWNER_BANDS = {3, 2, 2, 1, 3, 2};

    public static void main(String[] args) {
        inference();
        compatibility();
        sacredAndReplay();
        mixesAndShortBlocks();
        burstLookahead();
        int played = 0;
        for (int seed = 1; seed <= 10; seed++) {
            played += simulate(GUEST, seed, GUEST_GENRES, GUEST_BANDS);
            played += simulate(OwnerMusic.SCOPE, seed, OWNER_GENRES, OWNER_BANDS);
        }
        check(played == 1000, "Expected 1,000 seeded picks");
        System.out.println("1,000 seeded songs: matrix=0, sacred=0, coherence=0, burst=0");
    }

    private static void inference() {
        expect(Family.SACRED, "sa-gospel", "Gospel", "Recording");
        expect(Family.SOUL, "amapiano", "Soulful Amapiano", "Recording");
        expect(Family.SOUL, "private-school-piano", "Dance", "Recording");
        expect(Family.SOUL, "rnb", "R&B", "Recording (Slow R&B)");
        expect(Family.SOUL, "jazz", null, "Recording");
        expect(Family.RNB, "rnb", "R&B", "Recording");
        expect(Family.HIPHOP_CHILL, "old-school-hip-hop", "Rap/Hip Hop", "Recording");
        expect(Family.HIPHOP, "hip-hop", "Rap/Hip Hop", "Recording");
        expect(Family.HYPE, "hip-hop", "Rap/Hip Hop", "Recording (UK Drill)");
        expect(Family.HYPE, "amapiano", null, "Amapiano Party");
        expect(Family.HYPE, "amapiano", null, "Bacardi Session");
        expect(Family.AMAPIANO, "amapiano", null, "Log Drum");
        expect(Family.POP, "afro-pop", null, "Recording");
        expect(Family.ROCK, "rock", null, "Recording");
        expect(Family.COUNTRY, null, "Country", "Recording");
        expect(Family.OTHER, "maskandi", null, "Recording");
        check(MusicSequence.infer("Soul", 1, null, 0, null, null, "Song", "Upload [Explicit]").explicit,
                "The original upload may supply the explicit flag");

        MixTracklist tracks = new MixTracklist(Arrays.asList(
                new MixTracklist.Track(0, "A", "Song (Neo Soul)", .9),
                new MixTracklist.Track(1, "B", "Song (Slow R&B) [Explicit]", .9),
                new MixTracklist.Track(2, "C", "Song (Trap)", .9)), .9);
        MusicSequence.Song mix = MusicSequence.mix(2, "Hip-Hop", "Hip-Hop Mix", tracks,
                new Function<MixTracklist.Track, MusicSequence.Song>() {
                    @Override public MusicSequence.Song apply(MixTracklist.Track track) {
                        return MusicSequence.infer(null, 0, null, 0, null, track.artist, track.title, null);
                    }
                });
        check(mix.genreFamily == Family.SOUL && mix.explicit, "Mix majority overrides the title and carries explicit tracks");
        check(MusicSequence.mix(2, "Amapiano", "Gospel Mix", null, null).genreFamily == Family.SACRED,
                "A mix without a tracklist uses its title");
    }

    private static void expect(Family expected, String catalogue, String deezer, String title) {
        MusicSequence.Song song = MusicSequence.infer(catalogue, 0, deezer, 0, null, null, title, null);
        check(song.genreFamily == expected, "Family for " + catalogue + "/" + deezer + "/" + title);
    }

    private static void compatibility() {
        MusicSequence.Song sacred = song("Gospel", 1, 0, false).song;
        MusicSequence.Song rnb = song("R&B", 2, 1, false).song;
        MusicSequence.Song upbeat = song("R&B", 3, 2, false).song;
        MusicSequence.Song hype = song("Trap", 4, 3, false).song;
        check(MusicGenre.score(sacred, rnb) > 0 && MusicGenre.score(rnb, sacred) > 0,
                "Matrix allows clean, slow R&B in both directions");
        check(MusicGenre.score(sacred, upbeat) == MusicGenre.BLOCKED
                && MusicGenre.score(sacred, song("Soul", 1, 4, true).song) == MusicGenre.BLOCKED,
                "Sacred rejects upbeat R&B and explicit soul");
        check(MusicGenre.score(hype, rnb) == MusicGenre.BLOCKED && MusicGenre.score(hype, upbeat) > 0,
                "Only upbeat R&B can join hype");
        MusicGenre.Context context = new MusicGenre.Context().append(rnb, 0);
        check(!context.allows(sacred), "Sacred blocks use soul even when the matrix accepts slow R&B");
    }

    private static void sacredAndReplay() {
        ForYou feed = new ForYou();
        ForYou.Item start = song("Soul", 1, 1, false), second = song("Soul", 1, 2, false);
        ForYou.Item sacred = song("Gospel", 1, 3, false), sacredTwo = song("Gospel", 1, 4, false);
        ForYou.Item explicit = song("Soul", 1, 5, true), hype = song("Trap", 4, 6, false);
        MusicSequence.Window window = MusicSequence.window(MORNING, true, false);
        ForYou.Item current = promote(feed, pick(feed, Collections.singletonList(start), null, MORNING, GUEST, 1),
                null, MORNING, GUEST, 1);
        current = promote(feed, pick(feed, Collections.singletonList(sacred), current, MORNING, GUEST, 1),
                current, MORNING, GUEST, 1);
        check(!feed.full.musicProgress(current, MORNING, true, 0), "Sacred cannot trigger a discovery burst");
        check(feed.full.replayMusic(Arrays.asList(explicit, hype, second), current, MORNING, window, GUEST, 1).item
                == null, "Replay keeps explicit, hype and a one-song sacred detour out");
        current = promote(feed, pick(feed, Arrays.asList(explicit, hype, second, sacredTwo), current, MORNING, GUEST, 1),
                current, MORNING, GUEST, 1);
        check(current == sacredTwo, "The active sacred block gets a second track");
        FullRotation.Choice replay = feed.full.replayMusic(Arrays.asList(explicit, hype, second), current,
                MORNING, window, GUEST, 1);
        check(replay.item == second, "Replay exits a short block through a clean soul bridge");
        current = promote(feed, replay, current, MORNING, GUEST, 1);
        check(pick(feed, Collections.singletonList(hype), current, MORNING, GUEST, 1).item == null,
                "No compatible track leaves the queue empty");
    }

    private static void mixesAndShortBlocks() {
        ForYou feed = new ForYou();
        ForYou.Item mix = new ForYou.Item("mix", "choir", "Gospel", MixRules.KIND, MusicRules.PACKAGE,
                0, 0, 1, 1, null, null, 0, MusicSequence.mix(1, null, "Gospel Mix", null, null));
        ForYou.Item soul = song("Soul", 1, 20, false), explicit = song("Soul", 1, 21, true);
        ForYou.Item prior = promote(feed, pick(feed, Collections.singletonList(mix), null, MORNING, GUEST, 2),
                null, MORNING, GUEST, 2);
        check(prior.mix && prior.song.genreFamily == Family.SACRED, "A gospel mix starts a sacred block");
        FullRotation.Choice next = pick(feed, Arrays.asList(explicit, soul), prior, MORNING, GUEST, 2);
        check(next.item == soul, "A singleton sacred block can exit into clean soul when the pool lacks a second track");
        prior = promote(feed, next, prior, MORNING, GUEST, 2);
        check(pick(feed, Collections.singletonList(song("Gospel", 1, 22, false)), prior, MORNING, GUEST, 2).item
                == null, "The mix counts in the three-song coherence window");
    }

    private static void burstLookahead() {
        ForYou feed = new ForYou();
        ForYou.Item anchor = song("R&B", 2, 30, false);
        ForYou.Item newcomer = song("Soul", 2, 31, false), explicit = song("R&B", 2, 32, true);
        ForYou.Item other = song("Soul", 2, 33, false), gospel = song("SA Gospel", 1, 34, false);
        promote(feed, pick(feed, Collections.singletonList(anchor), null, MORNING, GUEST, 2), null, MORNING, GUEST, 2);
        MusicRadio.Neighbourhood area = new MusicRadio.Neighbourhood(new MusicRadio.Artist(1, anchor.recording.artist));
        for (ForYou.Item item : Arrays.asList(newcomer, explicit, gospel, other)) area.related.add(item.recording.artist);
        feed.full.musicNeighbourhood(anchor.recording.artist, area);
        check(feed.full.musicProgress(anchor, MORNING, true, 0), "Burst trigger");
        FullRotation.Choice first = pick(feed, Arrays.asList(newcomer, explicit, gospel, other), anchor, MORNING, GUEST, 2);
        check(first.burst != null && first.burstSize >= 2, "A playable burst is available");
        ForYou.Item current = promote(feed, first, anchor, MORNING, GUEST, 2);
        FullRotation.Choice next = pick(feed, Arrays.asList(newcomer, explicit, gospel, other), current, MORNING, GUEST, 2);
        check(next.burst == first.burst && next.item.song.genreFamily != Family.SACRED
                && !(current.song.genreFamily == Family.SOUL && next.item == explicit),
                "Burst planning excludes sacred and A-B-A even when all artists are related");
    }

    private static int simulate(String scope, int seed, String[] genres, int[] bands) {
        boolean guest = GUEST.equals(scope);
        long start = !guest || seed % 2 == 0 ? AFTERNOON : MORNING;
        ForYou feed = new ForYou();
        List<ForYou.Item> pool = new ArrayList<>();
        for (int i = 0; i < genres.length; i++) for (int j = 0; j < 18; j++)
            pool.add(song(genres[i], bands[i], 100 * i + j, i == 0 && j % 2 == 0));
        EnumSet<Family> served = EnumSet.noneOf(Family.class);
        int sacredRun = 0, closedBlocks = 0;
        List<MusicSequence.Song> history = new ArrayList<>();
        ForYou.Item current = null;
        for (int i = 0; i < 50; i++) {
            long now = start + i * 90_000L;
            FullRotation.Choice choice = pick(feed, pool, current, now, scope, seed);
            check(choice.item != null, scope + " seed " + seed + " exhausted after " + i + " tracks");
            MusicSequence.Song song = choice.item.song;
            Family family = song.genreFamily;
            served.add(family);
            if (current != null)
                check(MusicGenre.score(current.song, song) != MusicGenre.BLOCKED, "Incompatible adjacent families");
            if (family == Family.SACRED) {
                check(choice.burst == null && !song.explicit, "Sacred plays outside bursts and is clean");
                if (sacredRun++ == 0)
                    check(current == null || current.song.genreFamily == Family.SOUL && !current.song.explicit,
                            "Sacred enters through clean soul or from silence");
                check(sacredRun <= 4, "Sacred block maximum");
            } else if (sacredRun > 0) {
                check(sacredRun >= 2 && family == Family.SOUL && !song.explicit, "Sacred exits through clean soul in 2–4 tracks");
                closedBlocks++;
                sacredRun = 0;
            }
            history.add(song);
            MusicSequence.Window window = MusicSequence.window(now, true, false);
            MusicVariety.Part part = feed.full.variety.part(window.day, window.target);
            if (i >= 2 && history.get(i - 2).genreFamily == family && history.get(i - 1).genreFamily != family)
                check(family == part.lead && part.guestRun == 1
                        && MusicVariety.guest(part, history.get(i - 1), window.target)
                        || part.guestRun > 0 && family != part.lead && MusicVariety.guest(part, song, window.target)
                        || window.target.limitedHype && family == part.lead && history.get(i - 1).band == 4,
                        "Only a scheduled star return or guest transition may alternate families");
            if (i >= 4) {
                int changes = 0;
                for (int j = i - 3; j <= i; j++) if (history.get(j - 1).genreFamily != history.get(j).genreFamily) changes++;
                check(changes <= 2, "Five-song coherence");
            }
            current = promote(feed, choice, current, now, scope, seed);
        }
        check(served.size() >= 3, scope + " seed " + seed + " exercised variety");
        if (guest && start == MORNING) check(closedBlocks > 0, "Morning closes at least one sacred block");
        return history.size();
    }

    private static ForYou.Item song(String genre, int band, int id, boolean explicit) {
        String title = "Track " + id, artist = "Artist " + id;
        MusicRules.Recording recording = MusicRules.knownRecording(title, artist, null, null);
        MusicSequence.Song tags = MusicSequence.infer(genre, band, null, 0, null, recording.artist, title, null, explicit);
        return new ForYou.Item(title, artist, genre, "music", MusicRules.PACKAGE, 0, 0, 1, 1,
                recording.key, recording, 0, tags);
    }

    private static FullRotation.Choice pick(ForYou feed, List<ForYou.Item> pool, ForYou.Item current,
                                            long now, String scope, long seed) {
        MusicSequence.Window window = MusicSequence.window(now, true, false);
        if (OwnerMusic.SCOPE.equals(scope))
            return feed.full.pickFullStage(pool, current, now, null, true, scope, seed, window, null, FullRotation.Relaxed.NONE);
        return feed.full.pickMusic(pool, current, now, scope, seed, window, true, true, null);
    }

    private static ForYou.Item promote(ForYou feed, FullRotation.Choice choice, ForYou.Item current,
                                       long now, String scope, long seed) {
        check(choice.item != null, "Expected a playable selection");
        feed.full.promoteMusic(choice, current, MusicSequence.window(now, true, false), now, scope, seed);
        feed.full.songStarted(choice.item);
        return choice.item;
    }

    private static long at(int hour) {
        return LocalDateTime.of(2026, 11, 20, hour, 0).atZone(MusicSequence.ZONE).toInstant().toEpochMilli();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
