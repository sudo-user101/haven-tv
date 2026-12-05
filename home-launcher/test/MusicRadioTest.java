package com.homeswitch.launcher;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class MusicRadioTest {
    private static final long NOW = MusicRadio.date("2026-11-20");
    private static final long DAY = 86_400_000L;
    private static final List<String> GENRES = Collections.singletonList("Hip-Hop");

    public static void main(String[] args) throws Exception {
        String json = new String(Files.readAllBytes(Paths.get("home-launcher/test/fixtures/deezer-radio.json")),
                StandardCharsets.UTF_8);
        final Object fixture = new JsonValue(json, 0).value(0);
        MusicRadio.Source deezer = new MusicRadio.Source() {
            @Override public Object read(String path) {
                Object response = MusicRadio.field(fixture, path);
                if (response == null) throw new AssertionError("Unexpected Deezer request " + path);
                return response;
            }
        };
        check(MusicRadio.matchArtist("Juice", deezer.read("/search/artist?q=juice+wrld&limit=8")) == null,
                "A partial name is not an artist resolution");
        List<String> names = Arrays.asList("juice wrld", "juice wrld");
        MusicRadio.Station station = MusicRadio.load(deezer, names, Collections.<String>emptySet(), GENRES, NOW);
        check(station.seeds.size() == 1 && station.seeds.get(0).id == 14456487, "An exact normalized seed beats a tribute");
        List<MusicRadio.Track> familiar = station.shelves.get(MusicRadio.Shelf.FAMILIAR);
        List<MusicRadio.Track> radio = station.shelves.get(MusicRadio.Shelf.RADIO);
        List<MusicRadio.Track> discovery = station.shelves.get(MusicRadio.Shelf.DISCOVER);
        List<MusicRadio.Track> releases = station.shelves.get(MusicRadio.Shelf.RELEASE);
        check(familiar.size() == 2 && radio.size() == 22 && discovery.size() == 2 && releases.size() == 3,
                "Four shelves use the expected artist, genre and release filters");
        check(radio.get(0) == familiar.get(0) && radio.get(1) == discovery.get(0) && radio.get(2) == familiar.get(1),
                "Overlapping shelves share recording metadata and radio order survives deduplication");
        check(radio.get(3).title.equals("Radio Fixture 01") && radio.get(3).explicit && !radio.get(0).explicit,
                "Deezer explicit_lyrics is retained alongside tracks");
        check(station.interleaved().size() == 26, "Mixed shelves offer each recording once");
        check("Depth Fixture".equals(discovery.get(1).artist.name), "Related-of-related extends discovery");
        check(MusicRadio.transition(radio.get(0), radio.get(1)) > MusicRadio.transition(radio.get(1), radio.get(0)),
                "Consecutive radio tracks gain a directed transition");
        check(MusicRadio.transition(radio.get(1), radio.get(2)) == .8, "An invalid row does not invent adjacency");
        check(MusicRadio.transition(radio.get(1), discovery.get(1)) == .8, "A shared seed gains continuity");
        check(MusicRadio.transition(familiar.get(0), releases.get(0)) == 0, "No association means no listener bonus");
        MusicRadio.Station heard = MusicRadio.load(deezer, names, Collections.singleton("trippie redd"), GENRES, NOW);
        check(heard.shelves.get(MusicRadio.Shelf.DISCOVER).size() == 1
                && heard.shelves.get(MusicRadio.Shelf.RELEASE).size() == 3, "Heard artists are excluded from Discover only");

        Set<String> seeds = Collections.singleton("juice wrld");
        check("Because you like Juice WRLD".equals(MusicRadio.tag(radio.get(1), NOW, null, seeds).explanation()),
                "Radio explanation uses its actual seed");
        check("deezer:related".equals(MusicRadio.tag(discovery.get(1), NOW, null, seeds).evidence),
                "Related-of-related uses graph evidence");
        check(MusicRadio.tag(radio.get(1), NOW, null, Collections.<String>emptySet()) == null,
                "Removing a seed removes its explanation");
        check("New from Juice WRLD".equals(MusicRadio.tag(releases.get(0), NOW, null, seeds).explanation()),
                "Release label uses the record owner's verified release date");
        check(MusicRadio.tag(releases.get(0), NOW + 9 * DAY, null, seeds) == null
                && MusicRadio.tag(releases.get(1), NOW, null, seeds) == null,
                "At 14 days a release can stay in Radar without a freshness explanation");

        taste();
        adaptive(station);
        System.out.println("Deezer seeds, four shelves, adjacency, adaptive sequencing and explanation evidence passed.");
    }

    private static void taste() {
        ForYou mode = new ForYou();
        ForYou.Vote vote = new ForYou.Vote("liked", 1, NOW);
        vote.musicArtist = "Liked Artist";
        mode.applyVote(vote);
        ForYou.Seen completed = mode.seen("video");
        completed.recording = "repeat artist|same track";
        completed.musicArtist = "Repeat Artist";
        completed.lastComplete = NOW - 2 * DAY;
        completed.previousMusicComplete = NOW - 30 * DAY;
        ForYou.Seen otherVersion = mode.seen("another video");
        otherVersion.recording = completed.recording;
        otherVersion.lastComplete = NOW - 5 * DAY;
        List<String> favourites = Collections.singletonList("|Juice WRLD");
        MusicTaste taste = new MusicTaste(favourites, mode, true, NOW);
        check(taste.queries().equals(Arrays.asList("Juice WRLD", "Liked Artist", "Repeat Artist")),
                "Favourites, thumbs-up and two completions across videos contribute mode seeds");
        otherVersion.lastComplete = NOW - 30 * DAY;
        check(!new MusicTaste(favourites, mode, true, NOW).seeds.contains("repeat artist"), "Old completions decay out");
        check(new MusicTaste(favourites, new ForYou(), true, NOW).queries().equals(favouritesNames()),
                "Another mode has only its own favourite and history");
        check(new MusicTaste(favourites, mode, false, NOW).queries().equals(favouritesNames()),
                "Taste opt-out keeps explicit favourites");
        mode.heardArtist("long ago");
        mode.prune(NOW + 40 * DAY);
        check(new MusicTaste(favourites, mode, true, NOW + 40 * DAY).heard.contains("long ago"),
                "Heard artists stay out of Discover after exposure history expires");
        mode.applyVote(new ForYou.Vote(vote.id, 0, NOW));
        check(!new MusicTaste(favourites, mode, true, NOW).seeds.contains("liked artist"), "An undone vote stops seeding");
    }

    private static List<String> favouritesNames() { return Collections.singletonList("Juice WRLD"); }

    private static void adaptive(MusicRadio.Station station) {
        ForYou feed = new ForYou();
        MusicRadio.Track discover = station.shelves.get(MusicRadio.Shelf.DISCOVER).get(0);
        MusicRadio.Track familiar = station.shelves.get(MusicRadio.Shelf.FAMILIAR).get(0);
        ForYou.Item song = feature(discover, "upload");
        String attempt = "first";
        feed.full.shown(song, attempt, NOW);
        feed.full.songPlayed(song, attempt, NOW);
        check(feed.full.settled(song, attempt, NOW, FullPlayback.Completion.COMPLETED, false, 170_000),
                "Discovery completion settles even after the recording becomes familiar");
        check(feed.familiarPercent == 55, "Discovery completion adds five points of discovery");
        feed.full.settled(song, attempt, NOW, FullPlayback.Completion.COMPLETED, false, 170_000);
        check(feed.familiarPercent == 55, "Duplicate callbacks do not adjust the share");
        ForYou.Item fresh = feature(station.shelves.get(MusicRadio.Shelf.DISCOVER).get(1), "fresh");
        feed.full.shown(fresh, "skip", NOW);
        feed.full.settled(fresh, "skip", NOW, null, true, 1_000);
        check(feed.familiarPercent == 60 && new ForYou().familiarPercent == 60,
                "An early discovery skip reduces discovery in its own mode");
        check(MusicRadio.feedback(40, false, true) == 40 && MusicRadio.feedback(80, false, false) == 80,
                "Adaptive share is bounded");
        check(MusicRadio.feedback(60, true, true) == 60, "Familiar completion keeps the starting share");

        ForYou rotation = new ForYou();
        List<ForYou.Item> pool = new ArrayList<>();
        for (MusicRadio.Track track : station.interleaved()) pool.add(feature(track, track.key));
        pool.add(feature(familiar, "alternate-upload"));
        Set<String> seen = new HashSet<>();
        ForYou.Item current = null;
        for (int i = 0; i < 20; i++) {
            MusicSequence.Window window = MusicSequence.window(NOW, false, false);
            FullRotation.Choice choice = rotation.full.pickMusic(pool, current, NOW, "test-mode", 7,
                    window, true, false, null);
            check(choice.item != null && seen.add(choice.item.recording.key), "No duplicate recording across candidate sources");
            rotation.full.promoteMusic(choice, current, window, NOW, "test-mode", 7);
            current = choice.item;
        }
    }

    static ForYou.Item feature(MusicRadio.Track track, String id) {
        MusicRules.Recording album = MusicRules.knownRecording(track.title, track.artist.name, track.albumTitle,
                track.album == 0 ? null : "deezer:album:" + track.album);
        ForYou.Item item = new ForYou.Item(id, "deezer:artist:" + track.artist.id, track.genre,
                "music", MusicRules.PACKAGE, 0, 0, 0, 1, track.key, album, 0);
        item.radio = track;
        item.creatorName = track.artist.name;
        item.musicType = Discovery.MusicType.PERFORMANCE;
        return item;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
