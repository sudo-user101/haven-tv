package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class MusicFlowTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final String SCOPE = "p1:person_1";
    private static final MusicSequence.Window WINDOW = MusicSequence.window(NOW, false, false);
    private static final MixTracklist TRACKS = new MixTracklist(Arrays.asList(
            new MixTracklist.Track(10_000, "Alpha", "One", .8),
            new MixTracklist.Track(40_000, null, "Unidentified", .9),
            new MixTracklist.Track(70_000, "Beta", "Two", .9),
            new MixTracklist.Track(90_000, "Gamma", "Three", .79),
            new MixTracklist.Track(120_000, "Gamma", "Four", .9)), .9);

    public static void main(String[] args) {
        slots();
        votesAndCompletion();
        check(TRACKS.upcoming(0, 130_000) == TRACKS.tracks.get(0), "Warm the first identified mix track at startup");
        check(TRACKS.upcoming(10_000, 130_000) == null, "Do not warm a distant boundary");
        check(TRACKS.upcoming(49_999, 130_000) == null
                && TRACKS.upcoming(50_000, 130_000) == TRACKS.tracks.get(2), "Warm the next track 20 seconds ahead");
        check(TRACKS.upcoming(10_000, 39_999) == null, "Do not warm a track outside the playback range");
        spans();
        ownerRotation();
        videos();
        System.out.println("Music flow, mix feedback, track spans, owner rotation and song videos passed.");
    }

    private static void slots() {
        boolean two = false, three = false;
        for (int seed = 0; seed < 12; seed++) {
            MusicSequence.Session session = new MusicSequence.Session(SCOPE, WINDOW.day, seed);
            int relatedCount = session.thirdRelated ? 3 : 2;
            two |= relatedCount == 2;
            three |= relatedCount == 3;
            ForYou feed = new ForYou();
            List<ForYou.Item> pool = new ArrayList<>(Arrays.asList(mix("mix 1"), mix("mix 2"),
                    song("a", "Alpha", "Other song", "R&B", true),
                    song("b", "Beta", "Other song", "R&B", true),
                    song("c", "Gamma", "Other song", "R&B", true),
                    song("fan", "Alpha", "Fan video", "R&B", false),
                    song("new", "New Artist", "New Song", "R&B", true)));
            // The fan upload is familiar, so the NEW slot also has an eligible unfamiliar song.
            feed.full.songPlayed(pool.get(5), NOW);
            ForYou.Item prior = next(feed, pool, null, seed, 0, SCOPE);
            check(prior.mix, "MIX first");
            for (int n = 0; n < relatedCount; n++) {
                prior = next(feed, pool, prior, seed, n + 1, SCOPE);
                check(prior.verifiedSong && TRACKS.artists().contains(prior.recording.artist), "Verified related slot");
            }
            prior = next(feed, pool, prior, seed, relatedCount + 1, SCOPE);
            check(prior.recording.artist.equals("new artist")
                    || relatedCount == 2 && TRACKS.artists().contains(prior.recording.artist), "New recording follows");
            check(next(feed, pool, prior, seed, relatedCount + 2, SCOPE).mix, "Another mix follows");
        }
        check(two && three, "Seed selects both related lengths");
        MusicSequence.Flow flow = new MusicSequence.Flow();
        flow.pickedMix("mix", TRACKS, true);
        MusicSequence.Song alpha = song("x", "Alpha", "Title", "R&B", true).song;
        flow.skipped();
        flow.pickedSong(alpha, true);
        flow.pickedSong(alpha, true);
        check(flow.slot() == MusicSequence.Flow.Slot.NEW, "A skip shortens related playback");
    }

    private static ForYou.Item next(ForYou feed, List<ForYou.Item> pool, ForYou.Item prior, long seed, int n, String scope) {
        long now = NOW + n * 1000L;
        FullRotation.Choice choice = feed.full.pickMusic(pool, prior, now, scope, seed, WINDOW, true, false, null);
        check(choice.item != null, "Expected an eligible music item");
        feed.full.promoteMusic(choice, prior, WINDOW, now, scope, seed);
        return choice.item;
    }

    private static ForYou.Item mix(String id) {
        return new ForYou.Item(id, "channel", "R&B", MixRules.KIND, MusicRules.PACKAGE, 0, 0, 1, 1,
                null, null, 0, MusicSequence.mix(2, "R&B"), null, false, TRACKS, false);
    }

    private static ForYou.Item song(String id, String artist, String title, String genre, boolean verified) {
        MusicRules.Recording recording = MusicRules.knownRecording(title, artist, null, null);
        MusicSequence.Song song = new MusicSequence.Song(2, genre, null, recording.artist, title);
        return new ForYou.Item(id, artist, genre, "music", MusicRules.PACKAGE, 0, 0, 1, 1,
                recording.key, recording, 0, song, null, false, null, verified);
    }

    private static void votesAndCompletion() {
        ForYou feed = new ForYou();
        ForYou.Item mix = mix("mix");
        check(feed.full.shown(mix, "attempt", NOW) && !feed.full.shown(mix, "attempt", NOW), "One playback attempt");
        ForYou.Vote vote = feed.toggleVote(mix, 1, NOW);
        feed.applyVote(vote);
        check(vote.deltas.size() == 4 && vote.deltas.containsKey("channel:channel"), "Channel and unique artists");
        check(vote.deltas.get("artist:alpha").affinity == .25 * vote.deltas.get("channel:channel").affinity,
                "Artist signal is one quarter");
        feed.full.heardInMix(TRACKS.tracks.get(0).recordingKey, NOW);
        check(feed.vote("mix") == 1 && feed.vote(TRACKS.tracks.get(0).recordingKey) == 0
                && feed.history.size() == 1, "Track exposure creates no separate votes or playback");
        feed.applyVote(feed.toggleVote(mix, 1, NOW));
        check(feed.affinity("artist:alpha", NOW) == 0, "Removing the vote removes artist affinity");

        FullPlayback playback = new FullPlayback(0, 60 * 60_000);
        playback.playedMs = 20 * 60_000 - 1;
        check(playback.completion(FullPlayback.Reason.ENDED, false, true) == FullPlayback.Completion.PARTIAL,
                "Mix end after a seek does not count as complete");
        playback.playedMs++;
        check(playback.completion(FullPlayback.Reason.EXIT, false, true) == FullPlayback.Completion.MOSTLY,
                "Mix is mostly played at twenty minutes");
        playback.playedMs = 48 * 60_000;
        check(playback.completion(FullPlayback.Reason.EXIT, false, true) == FullPlayback.Completion.COMPLETED,
                "Mix is complete at eighty percent");
    }

    private static void spans() {
        long duration = 180_000;
        check(TRACKS.heading(9999, duration, "Mix").equals("Mix"), "Before first marker");
        MixTracklist.Track first = TRACKS.at(10_000, duration);
        for (long time = 10_000; time < 40_000; time += 250)
            check(TRACKS.at(time, duration) == first && TRACKS.heading(time, duration, "Mix") == first.heading,
                    "Stable track and title across playback samples");
        check(first.heading.equals("Alpha — One"), "Resolved heading");
        check(TRACKS.heading(40_000, duration, "Mix").equals("Mix"), "Unresolved span uses mix title");
        check(TRACKS.heading(70_000, duration, "Mix").equals("Beta — Two"), "Switch at the boundary");
        check(TRACKS.heading(90_000, duration, "Mix").equals("Mix"), "Low confidence uses mix title");
        check(TRACKS.at(duration - 1, duration).title.equals("Four") && TRACKS.at(duration, duration) == null,
                "Last span is end-exclusive");
    }

    private static void ownerRotation() {
        ForYou feed = new ForYou();
        List<ForYou.Item> pool = new ArrayList<>();
        for (String genre : OwnerMusic.GENRES) for (int n = 0; n < 20; n++)
            pool.add(song(genre + n, genre + n, "Song " + n, genre, true));
        java.util.Set<String> genres = new java.util.HashSet<>();
        int hipHop = 0;
        ForYou.Item current = null;
        for (int n = 1; n <= 30; n++) {
            current = next(feed, pool, current, 21, n, OwnerMusic.SCOPE);
            genres.add(current.genre);
            if (current.genre.endsWith("hip-hop")) hipHop++;
        }
        System.out.println("Owner genre rotation: " + genres + ", hip-hop " + hipHop + "/30");
        check(genres.size() >= 4, "Compatible lanes still give the owner a varied rotation");
        check(hipHop >= 12, "Hip-hop retains owner priority as the matrix permits");
    }

    private static void videos() {
        AreaFinder.Video official = video("a", "Alpha — One (Official Music Video)", "Alpha", 5000, 200, true, false);
        AreaFinder.Video live = video("b", "Alpha — One (Live at Home)", "Alpha", 5000, 200, true, false);
        AreaFinder.Video lyric = video("c", "Alpha — One (Official Lyric Video)", "Alpha", 5000, 200, true, false);
        AreaFinder.Video fan = video("d", "Alpha — One (fan video)", "Fan", 5000, 230, false, false);
        AreaFinder.Video topic = video("e", "One", "Alpha - Topic", 5000, 200, false, false);
        List<SongVideo.Match> ranked = SongVideo.rank(Arrays.asList(fan, lyric, live, topic, official),
                "Alpha", "One", null, 0);
        check(ranked.size() == 5, "Topic supplies the reference duration and last-resort audio");
        check(ranked.get(0).tier == SongVideo.Tier.VIDEO && ranked.get(1).tier == SongVideo.Tier.VISUALIZER
                && ranked.get(2).tier == SongVideo.Tier.AUDIO && ranked.get(3).tier == SongVideo.Tier.FAN
                && ranked.get(4).tier == SongVideo.Tier.LIVE, "Official video, visualizer, audio, then fan; live separate");
        AreaFinder.Video audio = video("f", "Alpha — One (Official Audio)", "Alpha", 5000, 200, true, false);
        check(SongVideo.rank(Arrays.asList(audio, fan), "Alpha", "One", null, 200).get(0).tier
                == SongVideo.Tier.AUDIO, "Official audio comes before a fan video");
        AreaFinder.Video clean = video("g", "Alpha — One (Clean) [Official Video]", "Alpha", 5000, 200, true, false);
        AreaFinder.Video uncut = video("h", "Alpha — One (Official Audio)", "Alpha", 5000, 200, true, false);
        check(SongVideo.rank(Arrays.asList(clean, uncut), "Alpha", "One", null, 200).get(0).video == uncut
                && SongVideo.rank(Collections.singletonList(clean), "Alpha", "One", null, 200).size() == 1
                && !SongVideo.censored("One (Clean Version)", SongMatch.normalize("One (Clean Version)")),
                "Explicit songs play uncut; a clean edit only when it is all there is or was asked for");
        check(SongVideo.explicitUpload("One (Explicit Video)") && SongVideo.explicitUpload("One (Uncensored)")
                && !SongVideo.explicitUpload("One (Official Music Video)")
                && !SongVideo.explicitUpload("One (Non-Explicit)")
                && !SongVideo.explicitUpload("One (Explicit) [Radio Edit]"),
                "Explicit-only playback needs an affirmative label and rejects clean edits");
        check(SongVideo.cleanUpload("Alpha — One (Clean) [Official Music Video]", "One")
                && SongVideo.cleanUpload("Alpha — One (Radio Edit)", "One")
                && !SongVideo.cleanUpload("Alpha — One (Official Music Video)", "One")
                && !SongVideo.cleanUpload("Alpha — Clean", "Clean")
                && !SongVideo.cleanUpload("Alpha — One (Explicit) [Radio Edit]", "One"),
                "Only affirmative clean evidence can label an upload non-explicit");
        check(AreaFinder.explicitLyricsBadge(Collections.singletonList(Collections.singletonMap(
                "metadataBadgeRenderer", Collections.singletonMap("label", "Explicit Lyrics"))))
                && !AreaFinder.explicitLyricsBadge(Collections.singletonList(Collections.singletonMap(
                "metadataBadgeRenderer", Collections.singletonMap("label", "Age-restricted")))),
                "Only the lyrics badge confirms explicit content");
        AreaFinder.Video migos = new AreaFinder.Video("Migos000001", "Migos - One (Official Video)",
                "UC9YcTIQuhwgoOQqYMKYqW9A", "Migos ATL", 100_000, 195);
        check(SongVideo.rank(Collections.singletonList(migos), "Migos", "One", null, 195).get(0).tier
                == SongVideo.Tier.VIDEO, "The official Migos ATL channel is recognized by ID");
        MusicListening.Love replayEvidence = new MusicListening.Love(1, 1);
        replayEvidence.played(10, 100, 80_000, 100_000, false, false);
        check(!replayEvidence.liveReady(), "One strong play isn't enough to suggest a live take");
        replayEvidence.played(20, 100, 85_000, 100_000, false, false);
        check(replayEvidence.liveReady(), "Repeat strong listens can unlock live eligibility");
        check(SongVideo.officialTier("One (Live at Home) [Official Music Video]") == SongVideo.Tier.LIVE,
                "Live labels take precedence");
        check(SongVideo.officialTier("One (Audio)") == SongVideo.Tier.AUDIO
                && SongVideo.officialTier("Concert for Aliens (Official Music Video)") == SongVideo.Tier.VIDEO,
                "Recognize official audio labels without misreading the song title");
        check(SongVideo.rank(Collections.singletonList(video("c", "One More Song", "Alpha - Topic", 5000,
                200, false, false)), "Alpha", "One", null, 200).isEmpty(), "Match the exact Topic recording");
        check(SongVideo.track("One", 600) && !SongVideo.track("One", 601) && !SongVideo.track("One", 0),
                "Tracks must have a verified duration of ten minutes or less");
        for (String label : Arrays.asList("full album", "album stream", "(full album)", "compilation", "1 hour",
                "hour of music", "playlist", "megamix", "club mix", "trailer", "teaser", "album trailer",
                "official trailer", "announcement", "behind-the-scenes", "interview", "documentary", "out now")) {
            String title = "Alpha One Official Music Video " + label;
            check(!MusicRules.musicUpload(title, null) && SongVideo.rank(Collections.singletonList(
                    video("g", title, "Alpha", 10_000, 200, true, false)), "Alpha", "One", null, 200).isEmpty(),
                    "Reject an upload titled " + label);
        }
        check(SongVideo.rank(Collections.singletonList(video("h", "Alpha One (EP Visualizer)", "Alpha", 5000,
                601, true, false)), "Alpha", "One", null, 200).isEmpty(), "Reject long visualizer streams");
        String watch = "var ytInitialPlayerResponse = {\"videoDetails\":{\"videoId\":\"aaaaaaaaaaa\","
                + "\"title\":\"Song\",\"lengthSeconds\":\"600\"},\"playabilityStatus\":{\"status\":\"OK\"}}";
        check(MixYouTube.playableTrackSeconds(watch, "aaaaaaaaaaa") == 600
                && MixYouTube.playableTrackSeconds(watch.replace("600", "601"), "aaaaaaaaaaa") == 0
                && MixYouTube.playableTrackSeconds(watch.replace("Song", "Song teaser"), "aaaaaaaaaaa") == 0,
                "Check authoritative watch-page title and duration");
        check(SongVideo.mixTitle("DJ Amapiano Mix", 3600) && !SongVideo.track("DJ Amapiano Mix", 3600)
                && !SongVideo.mixTitle("DJ Amapiano Mix teaser", 3600)
                && !SongVideo.mixTitle("DJ Amapiano Mix full album", 3600), "Keep only eligible BK mixes");
        liveCadence();
        for (String label : Arrays.asList("sped up", "slowed", "reverb", "8D", "nightcore", "karaoke", "cover",
                "reaction", "1 hour", "loop", "remix"))
            check(!SongVideo.fan(video("d", "Alpha One " + label, "Fan", 5000, 200, false, false),
                    "Alpha", "One", 200), "Reject fan version " + label);
        check(SongVideo.fan(video("d", "Alpha One Remix", "Fan", 5000, 200, false, false),
                "Alpha", "One Remix", 200), "Allow fan video for a recording that is itself a remix");
        check(!SongVideo.fan(fan, "Other", "One", 200) && !SongVideo.fan(fan, "Alpha", "Two", 200),
                "Artist and song are both required");
        check(!SongVideo.fan(fan, "Alpha", "One", 199) && !SongVideo.fan(fan, "Alpha", "One", 0),
                "Positive reference length and 15 percent tolerance");
        check(!SongVideo.fan(video("d", fan.title, "Re-upload Archive", 5000, 200, false, false), "Alpha", "One", 200)
                && !SongVideo.fan(video("d", fan.title, "Fan", 4999, 200, false, false), "Alpha", "One", 200)
                && !SongVideo.fan(video("d", fan.title, "Fan", 5000, 200, false, true), "Alpha", "One", 200),
                "Reject spam channels, too few views and age restrictions");
        String unreleased = SongVideo.unreleasedTitle(video("d", "Alpha — One [Unreleased]", "Fan", 5000, 90, false, false),
                "Alpha");
        check("One".equals(unreleased), "Strip artist, brackets and unreleased marker");
        for (String label : Arrays.asList("leak", "snippet", "sped up", "slowed", "8D", "nightcore", "loop",
                "remix", "AI", "ft. AI", "ai cover"))
            check(SongVideo.unreleasedTitle(video("d", "Alpha One unreleased " + label, "Fan", 5000, 200, false, false),
                    "Alpha") == null, "Reject unreleased version " + label);
        check(SongVideo.recordingKey("Alpha", unreleased).equals(TRACKS.tracks.get(0).recordingKey)
                && MusicRules.recording(official.title, "Alpha", null).key.equals(TRACKS.tracks.get(0).recordingKey),
                "Fan and unreleased videos use the original recording key across uploads");
        check(SongVideo.title("Live Your Life (Official Music Video)", "Alpha").equals("Live Your Life")
                && SongVideo.officialTier("Live Your Life (Official Music Video)") == SongVideo.Tier.VIDEO
                && SongVideo.title("One (Live at Home)", "Alpha").equals("One"), "Remove version markers only");
        check(!SongVideo.channelPhase(4999) && SongVideo.channelPhase(5000) && !SongVideo.channelPhase(11000),
                "Source label has a bounded channel phase");
        check(!MixYouTube.playable("var ytInitialPlayerResponse = {\"videoDetails\":{\"videoId\":\"aaaaaaaaaaa\"},"
                + "\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\"}}", "aaaaaaaaaaa"), "Reject age/login gates");
    }

    private static void liveCadence() {
        SongVideo.LiveCadence cadence = new SongVideo.LiveCadence();
        int liveCount = 0;
        boolean previousLive = false;
        for (int song = 1; song <= 60; song++) {
            boolean live = cadence.due();
            check(live == (song % 6 == 0) && (!live || !previousLive), "One live in six when available");
            if (live) liveCount++;
            cadence.started(live);
            previousLive = live;
        }
        check(liveCount == 10, "Live ratio");
        for (int song = 0; song < 10; song++) cadence.started(false);
        check(cadence.due(), "Keep the live opportunity when a studio version plays");
        cadence.reset();
        check(!cadence.due(), "No live opening in a new session");
    }

    private static AreaFinder.Video video(String id, String title, String channel, long views, int seconds,
                                         boolean verified, boolean ageRestricted) {
        return new AreaFinder.Video(String.join("", Collections.nCopies(11, id)), title, "UC1234567890123456789012",
                channel, views, seconds, verified, verified, ageRestricted);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
