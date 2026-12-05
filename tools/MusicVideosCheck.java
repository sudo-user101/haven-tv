package com.homeswitch.launcher;

import java.io.IOException;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URLEncoder;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class MusicVideosCheck {
    public static void main(String[] args) throws IOException {
        CookieHandler.setDefault(new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        boolean unreleased = args.length > 0 && "--unreleased".equals(args[0]);
        SongVideo.LiveCadence cadence = new SongVideo.LiveCadence();
        boolean missing = false;
        for (int i = unreleased ? 1 : 0; i < args.length; i += 3) {
            String artist = args[i], song = args[i + 1];
            String heading = artist + " — " + song;
            try {
                SongVideo.Match selected = select(artist, song, Integer.parseInt(args[i + 2]), cadence.due());
                if (selected == null) {
                    System.out.println(heading + " · NO ELIGIBLE VIDEO");
                    missing = true;
                } else {
                    System.out.println(heading + " · " + selected.tier + " · " + selected.video.id
                            + " · " + selected.video.channel);
                    cadence.started(selected.tier == SongVideo.Tier.LIVE);
                }
            } catch (IOException e) {
                System.out.println(heading + " · LOOKUP FAILED (" + e.getMessage() + ")");
                missing = true;
            }
        }
        if (unreleased) checkUnreleased();
        if (missing) System.exit(1);
    }

    private static SongVideo.Match select(String artist, String song, int duration, boolean liveDue) throws IOException {
        String query = artist + " " + song;
        List<AreaFinder.Video> videos = search(query);
        if (liveDue) videos.addAll(search(query + " live"));
        List<SongVideo.Match> ranked = SongVideo.rank(videos, artist, song, null, duration);
        if (liveDue) {
            SongVideo.Match live = playable(ranked, SongVideo.Tier.LIVE, new HashSet<String>());
            if (live != null) return live;
        }
        Set<String> checked = new HashSet<>();
        for (SongVideo.Tier tier : SongVideo.Tier.values()) {
            if (tier == SongVideo.Tier.LIVE) break;
            SongVideo.Match match = playable(ranked, tier, checked);
            if (match != null) return match;
        }
        return null;
    }

    private static SongVideo.Match playable(List<SongVideo.Match> ranked, SongVideo.Tier tier, Set<String> checked)
            throws IOException {
        int attempted = 0;
        for (SongVideo.Match match : ranked) {
            if (attempted == 8) break;
            if (match.tier != tier || !checked.add(match.video.id)) continue;
            attempted++;
            if (trackSeconds(match.video) > 0) return match;
        }
        return null;
    }

    private static void checkUnreleased() throws IOException {
        for (String[] favourite : OwnerMusic.ARTISTS) {
            for (String suffix : new String[]{" unreleased", " unreleased song"}) {
                String query = favourite[0] + suffix;
                int accepted = 0;
                for (AreaFinder.Video video : search(query)) {
                    String title = SongVideo.unreleasedTitle(video, favourite[0]);
                    if (title == null || trackSeconds(video) <= 0) continue;
                    System.out.println(SongVideo.UNRELEASED + " " + video.id + " · " + video.channel + " · "
                            + SongVideo.recordingKey(favourite[0], title));
                    if (++accepted == MusicDiscovery.BATCH_SIZE) break;
                }
                System.out.println(query + " → " + accepted + " accepted");
            }
        }
    }

    private static List<AreaFinder.Video> search(String query) throws IOException {
        return AreaFinder.parse(MixesCheck.fetch("/results?search_query=" + URLEncoder.encode(query, "UTF-8")));
    }

    private static int trackSeconds(AreaFinder.Video video) throws IOException {
        return MixYouTube.playableTrackSeconds(MixesCheck.fetch("/watch?v=" + video.id), video.id);
    }
}
