package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class MixDiscoveryTest {
    private static final long DURATION = 150 * 60_000L;
    private static final String VIDEO = "abcdefghijk", CHANNEL = "UCabcdefghijklmnopqrstuv";
    private static final List<MixTracklist.Marker> NO_CHAPTERS = Collections.emptyList();
    private static final List<String> GENRES = Arrays.asList("R&B", "Hip-Hop", "Amapiano", "South African Gospel");
    private static final MixRules.Taste TASTE = new MixRules.Taste(GENRES, Arrays.asList(
            new String[]{CHANNEL, "Brent Faiyaz", "R&B"}, new String[]{CHANNEL, "SZA", "R&B"}));

    public static void main(String[] args) {
        if (args.length > 0 && "--sql".equals(args[0])) {
            for (String statement : MixSchema.upgrade(3, MixSchema.VERSION)) System.out.println(statement + ";");
            System.out.println(MixSchema.EXPIRE);
            System.out.println(MixSchema.OVER_MIX_CAP);
            System.out.println(MixSchema.TRACK_COUNTS);
            System.out.println(MixSchema.OVER_TRACK_CAP);
            System.out.println(MixRules.TTL);
            System.out.println(MixRules.MAX_TRACKS);
            System.out.println(MixSchema.VERSION);
            System.out.println(HistoryRetention.SCOPES);
            System.out.println(HistoryRetention.PRUNE_SCOPE);
            return;
        }
        tracklists();
        watchAndChannel();
        acceptance();
        querySchedule();
        System.out.println("MixDiscoveryTest: ALL PASSED");
    }

    private static void tracklists() {
        // Five uploads observed in the design's §7. Preserve the actual timestamp/credit formats.
        MixTracklist.Track euphoric = parse("00:02:28 act x_ n da mornin").tracks.get(0);
        track(euphoric, 148_000, null, "act x_ n da mornin", null, .5);
        track(parse("02:48 - All Mine").tracks.get(0), 168_000, null, "All Mine", null, .5);
        track(parse("2:09 2AM- SZA").tracks.get(0), 129_000, "SZA", "2AM", "sza|2am", .5);
        check(parse("DJ LEX R&B + Chill Playlist\nEnjoy the vibes!").tracks.isEmpty(), "DJ LEX has no list");
        check(parse("R&B Mix · Brent Faiyaz, PartyNextDoor").tracks.isEmpty(), "video title cannot supply tracks");

        MixTracklist list = parse("[0:00] SZA – Good Days\r\n2:09 2AM- SZA\n"
                + "02:48 All Mine by Brent Faiyaz\n04:12 PARTYNEXTDOOR — Song (feat. Drake) (Remix)");
        check(list.confidence == .8 && list.tracks.size() == 4, "ordered description confidence");
        track(list.tracks.get(0), 0, "SZA", "Good Days", "sza|good days", .8);
        track(list.tracks.get(1), 129_000, "SZA", "2AM", "sza|2am", .8);
        track(list.tracks.get(2), 168_000, "Brent Faiyaz", "All Mine", "brent faiyaz|all mine", .8);
        track(list.tracks.get(3), 252_000, "PARTYNEXTDOOR", "Song (feat. Drake) (Remix)", "partynextdoor|song|remix", .8);
        track(parse("0:00 No - Artist").tracks.get(0), 0, null, "No - Artist", null, .5);
        track(parse("0:00 SZA - Brent Faiyaz").tracks.get(0), 0, null, "SZA - Brent Faiyaz", null, .5);
        track(parse("0:00 Brent Faiyaz - Trust - Official Video").tracks.get(0), 0,
                "Brent Faiyaz", "Trust - Official Video", "brent faiyaz|trust", .5);
        check(parse("0:00 First\n3:00 Next\n2:00 Previous").tracks.isEmpty(), "reject backwards sequence");
        check(parse("0:00 First\n0:00 Next").tracks.isEmpty(), "reject duplicate offsets");
        check(parse("150:00 At the end").tracks.isEmpty(), "reject offsets outside duration");
        check(parse("0:74 Invalid").tracks.isEmpty(), "reject malformed offsets");

        MixTracklist cached = MixTracklist.parse("0:00 Good Days - SZA\n1:00 Intro\n2:00 Outro", NO_CHAPTERS,
                DURATION, new MixTracklist.Artists());
        track(cached.withArtists(known()).tracks.get(0), 0, "SZA", "Good Days", "sza|good days", .8);
    }

    private static MixTracklist parse(String text) {
        return MixTracklist.parse(text, NO_CHAPTERS, DURATION, known());
    }

    private static void watchAndChannel() {
        String player = "<script>var ytInitialPlayerResponse = {\"videoDetails\":{\"videoId\":\"" + VIDEO
                + "\",\"shortDescription\":\"0:00 Description\\n1:00 Another\\n2:00 Third\"}};</script>";
        String chapter = "\"chapterRenderer\":{\"title\":{\"simpleText\":\"SZA - Good Days\"},"
                + "\"timeRangeStartMillis\":\"5000\"}";
        String overlays = "<script>window[\"ytInitialData\"] = {\"playerOverlays\":{\"chapters\":[{" + chapter + "}]}};</script>";
        AreaFinder.Video candidate = video("R&B mix", 1200, true);
        MixTracklist chapters = MixYouTube.tracklist(player + overlays, candidate, known());
        check(chapters.confidence == .9 && chapters.tracks.size() == 1, "prefer chapters to description");
        track(chapters.tracks.get(0), 5_000, "SZA", "Good Days", "sza|good days", .9);
        check(MixYouTube.tracklist(player + overlays.replace(chapter + "}", chapter + "},{" + chapter + "}"),
                candidate, known()).confidence == .8, "bad chapters fall back to valid description");
        check(MixYouTube.tracklist(player.replace(VIDEO, "other"), candidate, known()) == null, "watch page identity");
        String panels = "<script>var ytInitialData={\"engagementPanels\":[{\"engagementPanelSectionListRenderer\":{"
                + "\"targetId\":\"engagement-panel-macro-markers-description-chapters\",\"content\":[{"
                + "\"macroMarkersListItemRenderer\":{\"title\":{\"runs\":[{\"text\":\"All Mine by Brent Faiyaz\"}]},"
                + "\"onTap\":{\"watchEndpoint\":{\"startTimeSeconds\":25}}}}]}}]};</script>";
        track(MixYouTube.tracklist(player + panels, candidate, known()).tracks.get(0),
                25_000, "Brent Faiyaz", "All Mine", "brent faiyaz|all mine", .9);

        String legacy = "{\"header\":{\"c4TabbedHeaderRenderer\":{\"channelId\":\"" + CHANNEL
                + "\",\"subscriberCountText\":{\"simpleText\":\"10K subscribers\"}}}}";
        check(MixYouTube.subscribers(legacy, CHANNEL) == 10_000, "legacy channel count");
        check(MixYouTube.subscribers(legacy, "other") == -1, "ignore mismatched channel");
        String modern = "{\"metadata\":{\"channelMetadataRenderer\":{\"externalId\":\"" + CHANNEL + "\"}},"
                + "\"header\":{\"pageHeaderRenderer\":{\"content\":{\"pageHeaderViewModel\":{"
                + "\"metadata\":{\"contentMetadataViewModel\":{\"metadataRows\":[{\"metadataParts\":["
                + "{\"text\":{\"content\":\"13K videos\"}},"
                + "{\"text\":{\"content\":\"9.99K subscribers\"}}]}]}}}}}}}";
        check(MixYouTube.subscribers(modern, CHANNEL) == 9_990, "modern header ignores video count");
    }

    private static void acceptance() {
        Object[][] cases = {
            {"Chill R&B Mix", 1200, false, 10_000L, "", true},
            {"SA Gospel Set", 9000, true, 0L, "", true},
            {"Amapiano Megamix", 9000, false, 10_000L, "", true},
            {"R&B Playlist", 1199, true, 10_000L, "", false},
            {"Hip-Hop Mix", 9001, true, 10_000L, "", false},
            {"R&B Mix Podcast", 2400, true, 10_000L, "", false},
            {"SZA Reacts to a Mix", 2400, true, 10_000L, "", false},
            {"Amapiano Mix - Shorts Compilation", 2400, true, 10_000L, "", false},
            {"R&B Collection", 2400, true, 10_000L, "", false},
            {"Amapiano Mix", 2400, false, 9999L, "", false},
            {"The Sunday Set", 2400, true, 0L, "0:00 SZA - Good Days", true},
            {"The Sunday Set", 2400, true, 0L, "0:00 SZAmazing", false},
            {"Country Mix", 2400, true, 10_000L, "I love R&B", false},
            {"Best Mixtapes", 2400, true, 10_000L, "", false}
        };
        for (Object[] row : cases) {
            AreaFinder.Video video = video((String) row[0], (Integer) row[1], (Boolean) row[2]);
            boolean accepted = MixRules.candidate(video) && MixRules.trusted(video, (Long) row[3])
                    && TASTE.match(video.title, parse((String) row[4]).tracks, "R&B") != null;
            check(accepted == (Boolean) row[5], "acceptance for " + video.title + " (" + video.duration + "s)");
        }
    }

    private static void querySchedule() {
        List<MusicDiscovery.Query> mixes = MixRules.queries(TASTE, MusicSequence.Target.MORNING, DayPart.MORNING);
        List<MusicDiscovery.Query> songs = MusicDiscovery.queries(TASTE.artists, GENRES, 2026);
        List<String> expected = Arrays.asList("chill R&B mix", "chill Brent Faiyaz & SZA mix", "chill Hip-Hop mix",
                "chill Amapiano mix", "chill SA gospel mix", "chill R&B hip hop throwback mix");
        for (int i = 0; i < expected.size(); i++) check(mixes.get(i).text.equals(expected.get(i)), "mix query " + i);
        check(MixRules.queries(TASTE, MusicSequence.Target.WIND_DOWN, DayPart.WIND_DOWN)
                .get(0).text.equals("relaxed R&B mix"), "wind-down query");
        MixRules.Taste piano = new MixRules.Taste(java.util.Arrays.asList("Amapiano", "Private School Piano"),
                java.util.Collections.<String[]>emptyList());
        check("Private School Piano".equals(piano.match("Private School Amapiano Mix",
                java.util.Collections.<MixTracklist.Track>emptyList(), "Amapiano")), "Prefer the specific subgenre");
        check(MixRules.queries(piano, MusicSequence.Target.CHILL, DayPart.MORNING).get(0).text.contains("soulful")
                && MixRules.queries(piano, MusicSequence.Target.PARTY, DayPart.NEUTRAL).get(0).text.contains("log drum"),
                "Chill and Party search for different Amapiano mixes");
        check(MixRules.band("Relaxed Amapiano Mix", "Amapiano", 3) == 1, "infer calm band from mix title");
        check(MixRules.band("Amapiano Mix", "Amapiano", 3) == 3, "preserve catalogue band without mood cues");
        MusicDiscovery scheduler = new MusicDiscovery();
        for (int i = 0; i < expected.size() * 2; i++) {
            scheduler.advanced();
            check(scheduler.take(songs, mixes) == null, "no search on odd advance");
            scheduler.advanced();
            MusicDiscovery.Query next = scheduler.take(songs, mixes);
            check(next == (i % 2 == 0 ? mixes.get(i / 2) : songs.get(i / 2)), "alternate one query per slot");
            check(scheduler.take(songs, mixes) == null, "slot consumed once");
        }
    }

    private static AreaFinder.Video video(String title, int seconds, boolean verified) {
        return new AreaFinder.Video(VIDEO, title, CHANNEL, "DJ", 0, seconds, verified, false);
    }

    private static MixTracklist.Artists known() {
        MixTracklist.Artists artists = new MixTracklist.Artists();
        artists.add("SZA");
        artists.add("Brent Faiyaz");
        MixYouTube.addTopics(artists, Collections.singletonList(new AreaFinder.Video(VIDEO, "", CHANNEL,
                "PARTYNEXTDOOR - Topic", 0)));
        return artists;
    }

    private static void track(MixTracklist.Track track, long start, String artist, String title, String key,
                              double confidence) {
        check(track.startMs == start && java.util.Objects.equals(track.artist, artist) && track.title.equals(title)
                && java.util.Objects.equals(track.recordingKey, key) && track.confidence == confidence,
                "track " + track.startMs + " " + track.artist + " / " + track.title + " " + track.recordingKey);
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
