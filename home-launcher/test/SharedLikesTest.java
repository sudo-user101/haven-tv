package com.homeswitch.launcher;

import java.util.Collections;

public final class SharedLikesTest {
    private static final long NOW = MusicRadio.date("2026-11-20") + 12 * 3_600_000L;
    private static final String MODE = "wife";
    private static final String GENRE = "R&B";

    public static void main(String[] args) {
        ModeTastes tastes = ModeTastes.load("{\"shareFrom\":\"just_me\",\"shareGenres\":[\"rnb\"],"
                + "\"shareExclude\":[\"Tory Lanez\"],\"avoidArtists\":[\"765|Guest Artist\"]}");
        ModeTastes saved = ModeTastes.load(tastes.save());
        check(saved.shareFrom.equals(tastes.shareFrom) && saved.shareGenres.equals(tastes.shareGenres)
                && saved.shareExclude.equals(tastes.shareExclude) && saved.avoidArtists.equals(tastes.avoidArtists)
                && !saved.empty(), "Share source, genres and both artist lists round-trip");
        ViewingModes modes = ViewingModes.load(Collections.<String, Object>emptyMap());
        check(SharedLikes.source(modes, MODE, saved).id.equals("just_me"), "Guest reads Just Me likes");
        check(SharedLikes.source(modes, "just_me", new ModeTastes()) == null,
                "Just Me does not receive likes from Guest");
        check(SharedLikes.source(modes, "just_me", saved) == null, "Self-sharing cannot read votes");

        SharedLikes.Artists exceptions = new SharedLikes.Artists(saved.shareExclude);
        ForYou.Vote rnb = vote("Singer", "Evening Song", GENRE, NOW);
        check(SharedLikes.eligible(rnb, saved, exceptions, NOW), "A recent R&B like crosses");
        check(!SharedLikes.eligible(vote("Singer", "Rap Song", "Hip-Hop", NOW), saved, exceptions, NOW),
                "A hip-hop like stays in its own mode");
        check(!SharedLikes.eligible(vote("Tory Lanez", "Evening Song", GENRE, NOW), saved, exceptions, NOW),
                "An excepted R&B artist does not cross");
        check(!SharedLikes.eligible(vote("Singer", "Evening Song", GENRE, NOW - SharedLikes.WINDOW - 1),
                saved, exceptions, NOW), "A like older than 90 days does not cross");

        SharedLikes.Artists avoid = new SharedLikes.Artists(saved.avoidArtists);
        check(avoid.matches(765, "Alternate Credit", "Evening Song", null), "A resolved Deezer ID takes precedence");
        check(!avoid.matches(766, "Guest Artist", "Evening Song", null), "Do not exclude another artist with the same name");
        check(avoid.matches(0, "Singer feat. Guést Artist", "Evening Song", null), "Featured artist credit is excluded");
        check(avoid.matches(23, "Singer", "Evening Song", "Singer - Evening Song (ft Guest Artist)"),
                "Raw video credits are checked for featured artists");
        check(!avoid.matches(23, "Singer", "An Ode to Guest Artist", null), "A title mention is not a feature");
        MixTracklist.Artists known = new MixTracklist.Artists();
        known.add("Singer");
        MixTracklist list = MixTracklist.parse("", Collections.singletonList(
                new MixTracklist.Marker(0, "Singer feat. Guest Artist — Evening Song")), 180_000, known);
        MixTracklist.Track track = list.at(0, 180_000);
        check(track != null && avoid.matches(0, track.artist, track.title, null), "Mix track parsing preserves feature credits");
        check(!SharedLikes.eligible(vote("Singer feat. Guest Artist", "Evening Song", GENRE, NOW), saved, avoid, NOW),
                "The recipient's avoid list applies to source likes");

        alwaysShareArtists();
        cadenceAndLearning();
        System.out.println("Shared likes, artist filters, cadence and learning passed.");
    }

    private static void cadenceAndLearning() {
        ForYou recipient = new ForYou();
        ForYou.Item previous = null;
        int sharedPicks = 0;
        for (int i = 0; i < 12; i++) {
            long now = NOW + i * 180_000L;
            MusicSequence.Window window = MusicSequence.window(now, false, false);
            ForYou.Item shared = song("Shared Artist " + i, true);
            FullRotation.Choice choice = recipient.full.pickMusic(Collections.singletonList(shared), previous, now,
                    MODE, 22, window, true, true, null);
            if (choice.item != null) sharedPicks++;
            check((choice.item != null) == (i % 6 == 0), "The actual picker permits only one shared pick in six");
            if (choice.item == null) {
                check(recipient.full.replayMusic(Collections.singletonList(shared), previous, now, window, MODE, 22).item == null,
                        "Replay cannot bypass the cadence");
                choice = recipient.full.pickMusic(Collections.singletonList(song("Local Artist " + i, false)),
                        previous, now, MODE, 22, window, true, true, null);
            }
            check(choice.item != null, "There is an eligible song for the slot");
            recipient.full.promoteMusic(choice, previous, window, now, MODE, 22);
            previous = choice.item;
        }
        check(sharedPicks == 2, "Two Shared picks in twelve slots");

        ForYou.Item borrowed = song("Borrowed Artist", true);
        check(recipient.full.shown(borrowed, "partial", NOW), "Borrowed exposure is recorded");
        recipient.full.settled(borrowed, "partial", NOW + 40_000, FullPlayback.Completion.PARTIAL, false, 40_000);
        check(!recipient.heardArtists.contains(borrowed.recording.artist) && recipient.vote(borrowed.id) == 0,
                "A partial play adds no learned artist or vote");
        check(recipient.full.shown(borrowed, "complete", NOW + 180_000), "A later play can complete");
        recipient.full.settled(borrowed, "complete", NOW + 360_000, FullPlayback.Completion.COMPLETED, false, 180_000);
        check(recipient.heardArtists.contains(borrowed.recording.artist), "A play-through teaches the recipient");
    }

    private static void alwaysShareArtists() {
        ModeTastes guest = new ModeTastes();
        guest.shareFrom = ViewingModes.DEFAULT;
        java.util.Collections.addAll(guest.shareArtists, "Kendrick Lamar", "SiR", "Bryson Tiller");
        SharedLikes.Artists none = new SharedLikes.Artists(guest.shareExclude);
        check(SharedLikes.eligible(vote("Kendrick Lamar", "Money Trees", "Hip-Hop", NOW), guest, none, NOW),
                "An always-shared artist crosses with no genres chosen");
        check(SharedLikes.eligible(vote("SZA feat. Kendrick Lamar", "Doves in the Wind", "R&B", NOW), guest, none, NOW),
                "A featured always-shared artist crosses");
        check(SharedLikes.eligible(vote("SiR", "Hair Down", "R&B", NOW), guest, none, NOW), "SiR crosses");
        check(SharedLikes.eligible(vote("Bryson Tiller", "Exchange", "R&B", NOW), guest, none, NOW), "Bryson Tiller crosses");
        check(!SharedLikes.eligible(vote("Drake", "Passionfruit", "Hip-Hop", NOW), guest, none, NOW),
                "Other artists stay in Just Me when no genres are shared");
        guest.shareExclude.add("Bryson Tiller");
        check(!SharedLikes.eligible(vote("Bryson Tiller", "Exchange", "R&B", NOW), guest,
                new SharedLikes.Artists(guest.shareExclude), NOW), "Except artists still wins");
        ModeTastes saved = ModeTastes.load(guest.save());
        check(saved.shareArtists.size() == 3 && saved.shareArtists.contains("SiR"), "Always share survives save and load");
        check(!SharedLikes.eligible(vote("Kendrick Lamar", "Money Trees", "Hip-Hop", NOW - SharedLikes.WINDOW - 1),
                guest, none, NOW), "Old likes still stay behind");
    }

    private static ForYou.Vote vote(String artist, String title, String genre, long at) {
        ForYou.Vote vote = new ForYou.Vote("youtube:abcdefghijk", 1, at);
        vote.musicArtist = artist;
        vote.musicTitle = title;
        vote.musicGenre = genre;
        return vote;
    }

    private static ForYou.Item song(String artist, boolean shared) {
        MusicRules.Recording recording = MusicRules.knownRecording("Song", artist, null, null);
        ForYou.Item item = new ForYou.Item(recording.key, artist, GENRE, "music", MusicRules.PACKAGE, 0, 0, 1, 1,
                recording.key, recording, 0, MusicSequence.infer(GENRE, 2, null, 0, null, artist, null, null));
        item.shared = shared;
        return item;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
