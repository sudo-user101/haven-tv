package com.homeswitch.launcher;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public final class MusicVibeTest {
    private static final long MORNING = LocalDate.of(2026, 11, 20).atTime(8, 0)
            .atZone(MusicSequence.ZONE).toInstant().toEpochMilli();

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "--sql".equals(args[0])) {
            for (String statement : ListeningSchema.UPGRADE) System.out.println(statement);
            for (String statement : ListeningSchema.INDEXES) System.out.println(statement);
            System.out.println(ListeningSchema.ADD_RECOMMENDED_AT);
            System.out.println(ListeningSchema.PLAYS);
            return;
        }
        placementAndProfiles();
        seedPolicies();
        hypeSeedCanPlay();
        secondChance();
        love();
        sessionTaste();
        star(ViewingModes.DEFAULT);
        star("guest");
        System.out.println("Vibe profiles, scoped playback policies, second chances, love and star sessions passed.");
    }

    private static void placementAndProfiles() throws Exception {
        for (int band = 1; band <= 4; band++) {
            VibeSeed seed = new VibeSeed("Artist", "Song");
            seed.energy = band;
            MusicVibe vibe = MusicVibe.youtube(seed, "R&B", "Artist - Topic", "Song (Slowed)", Collections.singleton("peer"));
            check(vibe.song.band == band, "Owner override wins over title and genre heuristics");
            check(vibe.placed(MusicSequence.Target.MORNING) == (band <= 2), "Morning placement");
            check(vibe.placed(MusicSequence.Target.EARLY_AFTERNOON) == (band == 2 || band == 3), "Afternoon placement");
            check(vibe.placed(MusicSequence.Target.LATE_AFTERNOON) == (band >= 3), "Late afternoon placement");
            seed.dayParts.add("night");
            check(vibe.placed(MusicSequence.Target.NIGHT) && !vibe.placed(MusicSequence.Target.MORNING), "Explicit placement");
        }
        String dir = "home-launcher/test/fixtures/";
        final Object fixture = new JsonValue(new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(dir + "deezer-radio.json")), StandardCharsets.UTF_8), 0).value(0);
        MusicRadio.Source source = new MusicRadio.Source() {
            @Override public Object read(String path) { return MusicRadio.field(fixture, path); }
        };
        VibeSeed seed = new VibeSeed("juice wrld", "Unreleased fixture");
        seed.youtubeIds.add("gnH2n-Lg7Z8");
        MusicVibeSource.Result result = MusicVibeSource.resolve(source, seed, "Juice WRLD - Topic", seed.title);
        check(result.recording == null && !result.vibe.neighbours.isEmpty(), "YouTube-only seed still resolves its neighbours");
        MusicVibe vibe = result.vibe;
        check(Double.isNaN(vibe.bpm) && Double.isNaN(vibe.gain) && vibe.explicit == null, "Absent evidence stays absent");
        MusicVibe metadata = new MusicVibe(seed, vibe.song, Collections.singleton("peer"), 2020, 0, -8, false);
        check(Double.isNaN(metadata.bpm), "BPM zero is unknown");
        double near = metadata.similarity(vibe.song, "peer", 2024, -6, false);
        double far = metadata.similarity(song("Gospel", 1), "stranger", 1990, 0, true);
        check(near > far + 4, "Related artist, family, band, era, explicit flag and gain boost similarity");
    }

    private static void seedPolicies() {
        ModeTastes tastes = ModeTastes.load("{\"songs\":[{\"artist\":\"Lil Uzi Vert & Yeat\","
                + "\"title\":\"Sleep Money\",\"youtubeIds\":[\"gnH2n-Lg7Z8\",\"p6DHMNX-TO4\"],\"energy\":4,"
                + "\"dayParts\":[\"evening\"],\"play\":\"rare\"}]}");
        VibeSeed seed = ModeTastes.load(tastes.save()).songs.get(0);
        check(new ArrayList<>(seed.youtubeIds).equals(java.util.Arrays.asList("gnH2n-Lg7Z8", "p6DHMNX-TO4")),
                "Explicit primary and backup survive persistence in order");
        check(seed.uploadsAfter("gnH2n-Lg7Z8").equals(Collections.singletonList("p6DHMNX-TO4")),
                "A failed primary leaves the configured backup");
        check(seed.energy == 4 && seed.play == VibeSeed.Play.RARE && seed.dayParts.contains("evening"), "Options round trip");
        ForYou first = new ForYou(), second = new ForYou();
        first.full.songTastes(tastes);
        ForYou.Item original = item("youtube:gnH2n-Lg7Z8", seed.artist, seed.title, "Hip-Hop", 4);
        ForYou.Item alternate = item("youtube:p6DHMNX-TO4", seed.artist, seed.title, "Hip-Hop", 4);
        check(first.full.songAllowed(original, MORNING), "Rare seed is eligible before it plays");
        first.full.musicStarted(original, MORNING);
        check(!first.full.songAllowed(alternate, MORNING + 6 * MusicListening.DAY), "Rare cadence spans uploads");
        check(first.full.songAllowed(alternate, MORNING + 7 * MusicListening.DAY), "Eligible after seven days");
        check(second.full.songAllowed(alternate, MORNING + 1), "Rare history stays in its mode");
        tastes.songs.get(0).play = VibeSeed.Play.NEVER;
        ForYou.Item unknownUpload = item("youtube:abcdefghijk", seed.artist, seed.title + " (Live)", "Hip-Hop", 4);
        check(!first.full.songAllowed(unknownUpload, MORNING + 8 * MusicListening.DAY), "Vibe-only excludes any upload or version");
        check(first.full.replayMusic(Collections.singletonList(unknownUpload), null, MORNING,
                MusicSequence.window(MORNING, true, false), "mode", 1).item == null, "Replay also excludes it");
    }

    private static void hypeSeedCanPlay() {
        ForYou feed = new ForYou();
        ModeTastes tastes = new ModeTastes();
        VibeSeed seed = new VibeSeed("Artist", "Favourite Hype");
        seed.energy = 4;
        tastes.addSong(seed);
        feed.full.songTastes(tastes);
        long late = MORNING + 8 * 3_600_000L;
        MusicSequence.Window window = MusicSequence.window(late, true, false);
        ForYou.Item hype = item("hype", seed.artist, seed.title, "Trap", 4);
        ForYou.Item previous = null;
        for (int i = 0; i < 5; i++) {
            ForYou.Item steady = item("lively" + i, "Band " + i, "Track", "Hip-Hop", 3);
            List<ForYou.Item> pool = java.util.Arrays.asList(steady, hype);
            FullRotation.Choice choice = feed.full.pickMusic(pool, previous, late, "mode", 3,
                    window, false, true, null);
            check(choice.item == steady, "Hype favourite waits for its liked slot and the hype cap");
            feed.full.promoteMusic(choice, previous, window, late, "mode", 3);
            previous = steady;
            late += 180_000;
        }
        check(feed.full.pickMusic(java.util.Arrays.asList(hype, item("lively5", "Band Five", "Track", "Hip-Hop", 3)),
                previous, late, "mode", 3, window, false, true, null).item == hype,
                "Hype favourite can use a paced late-day liked slot");
    }

    private static void secondChance() {
        ForYou feed = new ForYou();
        ForYou.Item song = item("track", "Artist", "Title", "R&B", 2);
        long tomorrow = MORNING + MusicListening.DAY;
        MusicSequence.Window first = MusicSequence.window(MORNING, true, false);
        feed.full.musicInterrupted(song, MORNING, .4, true, false, FullPlayback.Reason.NEXT);
        feed.full.musicInterrupted(song, MORNING, .4, false, true, FullPlayback.Reason.EXIT);
        check(feed.full.chances.isEmpty(), "Early skip and dislike never qualify");
        feed.full.musicHeard(song, first);
        feed.full.musicInterrupted(song, MORNING, .4, false, false, FullPlayback.Reason.EXIT);
        String key = MusicVariety.songKey(song.recording.key);
        MusicListening.Chance chance = feed.full.chances.get(key);
        MusicSequence.Window next = MusicSequence.window(tomorrow, true, false);
        check(!chance.due(first.day) && chance.due(next.day)
                && chance.due(MusicSequence.day(tomorrow + MusicListening.DAY))
                && !chance.due(MusicSequence.day(tomorrow + 2 * MusicListening.DAY)), "Only the next two music days");
        check(feed.full.pickMusic(Collections.singletonList(song), song, tomorrow, "mode", 1, next,
                true, true, null).item == null, "Never immediately after the first play");
        check(feed.full.pickMusic(Collections.singletonList(song), null, tomorrow, "mode", 1, next,
                true, true, null).item == song, "Chance overrides recent day-part spacing when the target fits");
        feed.full.musicStarted(song, tomorrow);
        feed.full.musicInterrupted(song, tomorrow, .4, false, false, FullPlayback.Reason.EXIT);
        check(chance.used && feed.full.chances.get(key) == chance, "Used once and cannot re-arm during 30 days");
    }

    private static void sessionTaste() {
        MusicListening.SessionTaste taste = new MusicListening.SessionTaste();
        MusicSequence.Song rap = MusicSequence.infer("Hype Hip-Hop", 4, null, 0, null, "Artist", "Track", null);
        MusicSequence.Song soul = MusicSequence.infer("R&B", 2, null, 0, null, "Other", "Track", null);
        taste.record("artist|track", rap, .8, true, false, MORNING);
        taste.record("artist|track", rap, 1, true, false, MORNING + 1);
        check(taste.score(rap, MORNING + 1) == 0, "Progress and completion of one recording count once");
        taste.record("other|track", soul, .8, false, false, MORNING + 2);
        check(taste.score(rap, MORNING + 2) > taste.score(soul, MORNING + 2), "A liked long listen carries more weight");
        check(taste.changedSince(MORNING, MORNING + 2), "A queued song can be rechecked after new session evidence");
        check(taste.score(rap, MORNING + MusicListening.SessionTaste.WINDOW_MS + 2) == 0,
                "Session preference expires");
        taste.clear();
        taste.record("artist|track", rap, .05, false, true, MORNING);
        taste.record("other|track", soul, .8, false, false, MORNING + 1);
        check(taste.score(rap, MORNING + 1) < 0, "An early skip reduces session affinity");
        taste.record("artist|track", rap, .2, false, false, MORNING + 2);
        check(taste.score(rap, MORNING + 2) < 0, "A short replay does not erase a skip");
        taste.record("artist|track", rap, .95, false, false, MORNING + 3);
        check(taste.score(rap, MORNING + 3) > 0, "A sustained replay can correct an earlier skip");
        check(taste.changedSince(MORNING + 1, MORNING + 3), "Recheck the queue after the correction");
        taste.clear();
        check(!taste.changedSince(0, MORNING + 2), "A new session has no inherited listening signals");
    }

    private static void love() {
        long now = MORNING + 42 * MusicListening.DAY;
        MusicListening.Love positive = new MusicListening.Love(MORNING, MORNING);
        MusicListening.Love skipped = new MusicListening.Love(MORNING, MORNING);
        MusicListening.Love old = new MusicListening.Love(MORNING, MORNING);
        positive.played(now, now, 200_000, 200_000, true, false);
        skipped.played(now, now, 10_000, 200_000, false, true);
        old.played(now - 21 * MusicListening.DAY, now, 200_000, 200_000, true, false);
        check(positive.score(DayPart.MORNING) > old.score(DayPart.MORNING)
                && old.score(DayPart.MORNING) > skipped.score(DayPart.MORNING), "Recent completions rank above old listens and skips");
        check(positive.score(DayPart.MORNING) > positive.score(DayPart.NIGHT)
                && skipped.score(DayPart.MORNING) < skipped.score(DayPart.NIGHT), "Day-part behaviour stays local");
        check(Math.abs(old.score(DayPart.MORNING) - 1.6) < .001 && skipped.skips == 1 && positive.measured == 1,
                "Half-life and measured play counts");
        positive.played(now, now, 200_000, 200_000, true, false);
        check(positive.timeAffinity(DayPart.MORNING) == 0, "Same-day replays do not establish a time habit");
        positive.played(now - MusicListening.DAY, now, 200_000, 200_000, true, false);
        check(positive.timeAffinity(DayPart.MORNING) > 0 && positive.timeAffinity(DayPart.NIGHT) == 0,
                "Repeated completions across dates support a matching time window");
        check(skipped.timeAffinity(DayPart.MORNING) == 0, "Early skips do not create a listening habit");
    }

    private static void star(String scope) {
        ForYou feed = new ForYou();
        List<ForYou.Item> pool = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            pool.add(item("star" + i, "Star " + i, "Song", "R&B", 2));
            pool.add(item("guest" + i, "Guest " + i, "Song", "Chill Hip-Hop", 2));
            pool.add(item("hype" + i, "Hype " + i, "Song", "Trap", 4));
            pool.add(item("wrong" + i, "Wrong " + i, "Song", "Rock", 3));
        }
        VibeSeed seed = new VibeSeed("Artist", "Seed");
        feed.full.musicEvidence(Collections.singletonList(MusicVibe.youtube(seed, "R&B", null, null,
                Collections.<String>emptySet())), Collections.<String, MusicListening.Love>emptyMap());
        MusicSequence.Window morning = MusicSequence.window(MORNING, true, false);
        ForYou.Item previous = null;
        int stars = 0, run = 0;
        for (int i = 0; i < 22; i++) {
            long now = MORNING + i * 90_000L;
            FullRotation.Choice choice = feed.full.pickMusic(pool, previous, now, scope, 2, morning,
                    false, true, null);
            check(choice.item != null, "Star and guests are available in " + scope);
            if (choice.item.song.genreFamily == MusicGenre.Family.RNB) {
                stars++;
                run = 0;
            } else {
                check(++run <= 2 && choice.item.song.band == 2
                        && choice.item.song.genreFamily == MusicGenre.Family.HIPHOP_CHILL,
                        "Guests stay compatible, same band, and in runs of one or two");
            }
            feed.full.promoteMusic(choice, previous, morning, now, scope, 2);
            previous = choice.item;
        }
        check(stars * 100 >= 22 * 65 && stars * 100 <= 22 * 80, "Star share in " + scope + ": " + stars);
    }

    private static ForYou.Item item(String id, String artist, String title, String genre, int band) {
        MusicRules.Recording recording = MusicRules.knownRecording(title, artist, null, null);
        return new ForYou.Item(id, artist, genre, "music", MusicRules.PACKAGE, 0, 0, 1, 1,
                recording.key, recording, 0, song(genre, band));
    }

    private static MusicSequence.Song song(String genre, int band) {
        return new MusicSequence.Song(band, genre, null, null, null);
    }

    private static void check(boolean good, String message) {
        if (!good) throw new AssertionError(message);
    }
}
