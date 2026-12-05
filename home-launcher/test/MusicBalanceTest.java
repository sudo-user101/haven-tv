package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MusicBalanceTest {
    private static final long NOW = MusicRadio.date("2026-11-20") + 12 * 3_600_000L;
    private static final long TRACK = 3 * 60_000L;
    private static final long SALT = 22;
    private static final String GENRE = "Hip-Hop";

    public static void main(String[] args) throws Exception {
        artistShares();
        followsNewArtist();
        unknownArtists();
        List<Integer> guest = bursts("guest");
        List<Integer> owner = bursts(OwnerMusic.SCOPE);
        check(guest.equals(owner), "Identical tastes and playback get identical burst positions in both modes");
        earlySkip();
        sessionRecovery();
        System.out.println("Music balance and discovery bursts passed.");
    }

    private static void artistShares() {
        List<ForYou.Item> pool = new ArrayList<>();
        String[] artists = {"Drake", "21 Savage", "Future", "J. Cole", "Kendrick Lamar", "Lil Wayne", "Travis Scott"};
        MusicRadio.Artist drake = new MusicRadio.Artist(1, artists[0]);
        MusicRadio.Station station = new MusicRadio.Station();
        for (int a = 0; a < artists.length; a++) {
            MusicRadio.Artist artist = new MusicRadio.Artist(a + 1, artists[a]);
            for (int n = 0; n < (a == 0 ? 80 : 10); n++) {
                ForYou.Item item = song(artists[a], n, 2, a == 0 ? 500 : 1);
                MusicRadio.Track track = new MusicRadio.Track(artist, "Song " + n, 180, 0, null);
                item.radio = station.add(track, a == 0 ? MusicRadio.Shelf.FAMILIAR : MusicRadio.Shelf.RADIO,
                        a == 0 || a == artists.length - 1 ? null : drake);
                pool.add(item);
            }
        }
        ForYou feed = new ForYou();
        feed.full.favouriteArtists(Collections.singletonList("|Drake"));
        List<String> sequence = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        ForYou.Item current = null;
        for (int i = 0; i < 50; i++) {
            long now = NOW + TRACK * i;
            FullRotation.Choice choice = pick(feed, pool, current, now, "guest");
            check(choice.item != null, "The Drake-heavy pool serves all 50 songs");
            String artist = choice.item.creatorName;
            int recent = 0;
            for (int n = Math.max(0, i - 9); n < i; n++) {
                if (!artist.equals(sequence.get(n))) continue;
                check(i - n >= 5, "Four intervening songs for " + artist);
                recent++;
            }
            check(recent < 2, "At most two picks by " + artist + " in every rolling ten");
            sequence.add(artist);
            counts.put(artist, counts.getOrDefault(artist, 0) + 1);
            current = promote(feed, choice, current, now, "guest");
        }
        check(counts.get("Drake") <= 10 && counts.get("Drake") > 0, "Drake has at most 20% of 50 picks");
        check(counts.getOrDefault("Travis Scott", 0) < counts.getOrDefault("Future", 0),
                "Related radio tracks absorb picks when the favourite is capped");
        System.out.println("50-song artist shares " + counts);

        List<ForYou.Item> oneArtist = Collections.singletonList(song("Drake", 500, 2, 1));
        ForYou only = new ForYou();
        ForYou.Item first = promote(only, pick(only, oneArtist, null, NOW, "guest"), null, NOW, "guest");
        check(only.full.replayMusic(Collections.singletonList(song("Drake", 501, 2, 1)), first, NOW,
                window(NOW), "guest", SALT).item == null,
                "Exhausted full-screen replay respects the artist cap");
    }

    private static void followsNewArtist() throws Exception {
        final Map<String, String> data = new HashMap<>();
        data.put("/search/artist?q=Current+Artist&limit=8", "{\"data\":[{\"id\":1,\"name\":\"Current Artist\"}]}");
        data.put("/artist/1/related?limit=4", "{\"data\":[{\"id\":2,\"name\":\"Direct Artist\"}]}");
        data.put("/artist/2/related?limit=2", "{\"data\":[{\"id\":3,\"name\":\"Depth Artist\"}]}");
        data.put("/artist/1/radio?limit=24",
                "{\"data\":[{\"title\":\"Radio Song\",\"artist\":{\"id\":4,\"name\":\"Radio Artist\"}}]}");
        List<String> requests = new ArrayList<>();
        MusicRadio.Source source = new MusicRadio.Source() {
            @Override public Object read(String path) {
                requests.add(path);
                return new JsonValue(data.getOrDefault(path, "{}"), 0).value(0);
            }
        };
        MusicRadio.Neighbourhood currentArea = MusicRadio.neighbourhood(source, "Current Artist", null, GENRE);
        check(currentArea.related.containsAll(Arrays.asList("direct artist", "depth artist"))
                && currentArea.radio.contains("radio artist") && requests.contains("/artist/3/top?limit=4"),
                "A non-seed artist is resolved and supplies radio, direct and second-hop neighbours");
        MusicSequence.Song hipHop = song("Other", 0, 2, 1).song;
        MusicSequence.Song soul = MusicSequence.infer("Soul", 4, null, 0, null, "Other", null, null);
        check(currentArea.bonus("direct artist", hipHop, hipHop) > currentArea.bonus("direct artist", hipHop, soul)
                && currentArea.bonus("direct artist", hipHop, soul) > 2.5, "Current genre and band outrank seed similarity");
        MusicRadio.Neighbourhood otherArea = area("Previous Artist", Collections.singletonList("Old Neighbour"));
        ForYou feed = new ForYou();
        feed.full.musicNeighbourhood("previous artist", otherArea);
        feed.full.musicNeighbourhood("current artist", currentArea);
        List<ForYou.Item> pool = Arrays.asList(song("Old Neighbour", 0, 2, 1), song("Radio Artist", 0, 2, 1));
        ForYou.Item before = song("Previous Artist", 0, 2, 1), after = song("Current Artist", 0, 2, 1);
        FullRotation.Choice earlier = pick(feed, pool, before, NOW, "guest");
        feed.full.promoteMusic(earlier, before, window(NOW), NOW, "guest", SALT);
        FullRotation.Choice later = pick(feed, pool, after, NOW + TRACK, "guest");
        check(earlier.item == pool.get(0) && later.item == pool.get(1),
                "The ranking follows the new current artist mid-session");
    }

    private static void unknownArtists() {
        ForYou feed = new ForYou();
        feed.full.songStarted(song("Played Artist", 0, 2, 1));
        ForYou.Vote vote = new ForYou.Vote("voted", -1, NOW);
        vote.musicArtist = "Voted Artist";
        feed.applyVote(vote);
        feed.applyVote(new ForYou.Vote(vote.id, 0, NOW));
        ForYou.Seen recent = feed.seen("recent");
        recent.recording = "recent artist|recording";
        recent.lastFull = NOW - 29 * ForYou.DAY;
        ForYou.Seen old = feed.seen("old");
        old.recording = "old artist|recording";
        old.lastFull = NOW - 30 * ForYou.DAY;
        List<String> excluded = Arrays.asList("played artist", "voted artist", "recent artist", "seed artist");
        check(MusicTaste.knownArtists(feed, Collections.singleton("seed artist"), NOW).containsAll(excluded),
                "Played, voted, recent and seed artists are known");
        check(!MusicTaste.knownArtists(feed, Collections.singleton("seed artist"), NOW).contains("old artist"),
                "Legacy history-only exposure expires at 30 days");
        check(Collections.disjoint(MusicTaste.knownArtists(new ForYou(), Collections.<String>emptySet(), NOW), excluded),
                "Artist history is isolated to its mode");
        feed.full.rememberBurstArtist("graduate", NOW);
        ForYou.Item otherTrack = song("Graduate", 2, 2, 1);
        check(pick(feed, Collections.singletonList(otherTrack), null, NOW + 29 * ForYou.DAY, "guest").familiar,
                "Burst graduation makes the artist's other recordings familiar");
        check(!pick(feed, Collections.singletonList(otherTrack), null, NOW + 30 * ForYou.DAY, "guest").familiar,
                "The temporary familiarity decays after 30 days");
    }

    private static List<Integer> bursts(String scope) {
        List<ForYou.Item> pool = new ArrayList<>();
        List<String> artists = new ArrayList<>();
        for (int i = 0; i < 66; i++) {
            artists.add("Artist " + i);
            pool.add(song(artists.get(i), 0, 2, 1));
        }
        ForYou feed = new ForYou();
        ForYou.Item current = null;
        boolean graded = false;
        MusicSequence.Burst last = null;
        List<Integer> starts = new ArrayList<>(), lengths = new ArrayList<>(), positions = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            long now = NOW + TRACK * i;
            FullRotation.Choice choice = OwnerMusic.SCOPE.equals(scope)
                    ? feed.full.pickFullStage(pool, current, now, null, true, scope, SALT,
                            window(now), null, FullRotation.Relaxed.NONE)
                    : feed.full.pickMusic(pool, current, now, scope, SALT, window(now), true, true, null);
            if (choice.burst != null) {
                positions.add(i + 1);
                check(!choice.familiar && !feed.heardArtists.contains(choice.item.recording.artist),
                        "A burst serves an artist new to this mode and counts toward discovery");
                check(choice.burstTag.explanation().startsWith("New to you · similar to Artist "),
                        "The explanation uses the original ring of neighbours");
                if (last != choice.burst) {
                    if (!starts.isEmpty())
                        check((i + 1 - starts.get(starts.size() - 1)) * TRACK >= MusicSequence.BURST_INTERVAL, "Bursts are spaced");
                    starts.add(i + 1);
                    lengths.add(0);
                }
                lengths.set(lengths.size() - 1, lengths.get(lengths.size() - 1) + 1);
            }
            last = choice.burst;
            current = promote(feed, choice, current, now, scope);
            feed.full.musicNeighbourhood(current.recording.artist, area(current.creatorName, artists));
            if (i == 0) check(!feed.full.musicProgress(current, now + 100_000, false, .699), "Below 70% does not start a burst");
            feed.full.musicProgress(current, now + 130_000, false, .7);
            if (choice.burst != null) {
                check(feed.burstFamiliar.containsKey(current.recording.artist), "Finishing a burst track graduates its artist");
                graded = true;
            }
        }
        for (int length : lengths) check(length == 2 || length == 3, "A burst has two or three consecutive songs");
        check(graded && starts.size() == 4 && starts.get(0) == 2, "The first eligible track triggers and the session stops at four bursts");
        String id = feed.full.beginMusic(scope, window(NOW).day, SALT);
        long idle = NOW + 49 * TRACK + ForYou.SESSION;
        check(!id.equals(feed.full.beginMusic(scope, window(idle).day, SALT, idle)), "30 minutes idle starts a new session");
        long nextDay = NOW + ForYou.DAY;
        check(!id.equals(feed.full.beginMusic(scope, window(nextDay).day, SALT, nextDay)), "The 06:00 day change starts a new session");
        System.out.println(scope + " burst starts " + starts + " lengths " + lengths);
        return positions;
    }

    private static void earlySkip() {
        ForYou feed = new ForYou();
        String scope = "guest";
        List<ForYou.Item> pool = Arrays.asList(song("Anchor", 0, 2, 1), song("First", 1, 2, 1),
                song("Second", 2, 2, 1), song("Third", 3, 2, 1));
        ForYou.Item anchor = promote(feed, pick(feed, pool.subList(0, 1), null, NOW, scope), null, NOW, scope);
        feed.full.musicNeighbourhood("anchor", area("Anchor", Arrays.asList("First", "Second", "Third")));
        check(feed.full.musicProgress(anchor, NOW + 5_000, true, 0), "A thumbs-up triggers before the completion threshold");
        FullRotation.Choice choice = pick(feed, pool, anchor, NOW + TRACK, scope);
        check(choice.burst != null, "The next pick is the first burst track");
        ForYou.Item first = promote(feed, choice, anchor, NOW + TRACK, scope);
        check(pick(feed, pool, first, NOW + TRACK + 6_000, scope).burst != null, "The second burst track can be planned");
        check(feed.full.earlyBurstSkip(first, NOW + TRACK + 7_000)
                && pick(feed, pool, first, NOW + TRACK + 7_000, scope).burst == null, "An early skip cancels the saved burst");
        check(!feed.burstFamiliar.containsKey(first.recording.artist), "A skipped burst artist does not graduate");

        int normal = 0, reduced = 0;
        for (int salt = 0; salt < 256; salt++) {
            MusicSequence.Session a = new MusicSequence.Session(scope, window(NOW).day, salt);
            MusicSequence.Session b = new MusicSequence.Session(scope, a.day, salt);
            for (MusicSequence.Session session : Arrays.asList(a, b)) {
                session.discoveryOpportunity("anchor", "anchor", 2, NOW);
                session.burstPick(session.burst, 2, "first", null, NOW);
            }
            b.earlyBurstSkip("first");
            a.burstPick(a.burst, 2, "second", null, NOW + TRACK);
            long eligible = NOW + MusicSequence.BURST_INTERVAL;
            a.discoveryOpportunity("new", "new", 2, eligible);
            b.discoveryOpportunity("new", "new", 2, eligible);
            if (a.burst != null) normal++;
            if (b.burst != null) reduced++;
        }
        check(reduced > normal * .4 && reduced < normal * .6, "The seeded odds after an early skip are halved");
    }

    private static void sessionRecovery() {
        ForYou feed = new ForYou();
        ForYou.Item first = song("First", 1, 2, 1);
        ForYou.Item second = song("Second", 2, 2, 1);
        ForYou.Item third = song("Third", 3, 2, 1);
        feed.full.shown(first, "first", NOW);
        feed.full.settled(first, "first", NOW + 5_000, null, true, 5_000);
        feed.full.shown(first, "same-recording", NOW + 5_000);
        feed.full.settled(first, "same-recording", NOW + 10_000, null, true, 5_000);
        check(!feed.full.recoveringMusic(NOW + 10_000), "Repeating one skipped recording is weak evidence");
        feed.full.shown(second, "second", NOW + 10_000);
        feed.full.settled(second, "second", NOW + 15_000, null, true, 5_000);
        check(feed.full.recoveringMusic(NOW + 15_000), "Two distinct early skips trigger a temporary adjustment");
        check(!new ForYou().full.recoveringMusic(NOW + 15_000), "Recovery stays with the listening mode");
        check(!feed.full.recoveringMusic(NOW + 11 * 60_000), "Recovery has a short time limit");
        feed.full.shown(third, "third", NOW + 15_000);
        feed.full.settled(third, "third", NOW + TRACK, FullPlayback.Completion.COMPLETED, false, TRACK);
        check(!feed.full.recoveringMusic(NOW + TRACK), "Completing a song returns to normal selection");
    }

    private static MusicRadio.Neighbourhood area(String anchor, Iterable<String> related) {
        MusicRadio.Neighbourhood area = new MusicRadio.Neighbourhood(new MusicRadio.Artist(1, anchor));
        for (String artist : related)
            if (!artist.equals(anchor)) area.related.add(MusicRules.artistKey(artist));
        return area;
    }

    private static MusicSequence.Window window(long now) { return MusicSequence.window(now, false, false); }

    private static FullRotation.Choice pick(ForYou feed, List<ForYou.Item> pool, ForYou.Item current, long now, String scope) {
        return feed.full.pickMusic(pool, current, now, scope, SALT, window(now), true, false, null);
    }

    private static ForYou.Item promote(ForYou feed, FullRotation.Choice choice, ForYou.Item current, long now, String scope) {
        feed.full.promoteMusic(choice, current, window(now), now, scope, SALT);
        feed.full.shown(choice.item, choice.item.id, now);
        return choice.item;
    }

    private static ForYou.Item song(String artist, int number, int band, int weight) {
        MusicRules.Recording recording = MusicRules.knownRecording("Song " + number, artist, null, null);
        ForYou.Item item = new ForYou.Item(recording.key, artist, GENRE, "music", MusicRules.PACKAGE,
                0, 0, weight, 1, recording.key, recording, 0,
                MusicSequence.infer(GENRE, band, null, 0, null, artist, null, null));
        item.creatorName = artist;
        return item;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
