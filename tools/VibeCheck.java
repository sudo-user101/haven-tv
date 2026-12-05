package com.homeswitch.launcher;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class VibeCheck {
    public static void main(String[] args) throws Exception {
        final boolean offline = !args[0].isEmpty();
        MusicRadio.Source source;
        if (offline) {
            final Object fixture = new JsonValue(new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(args[0])), java.nio.charset.StandardCharsets.UTF_8), 0).value(0);
            source = new MusicRadio.Source() {
                @Override public Object read(String path) { return MusicRadio.field(fixture, path); }
            };
        } else source = new MusicRadioCheck.Live();
        boolean failed = false;
        for (int i = 1; i < args.length; i++) {
            String query = args[i];
            String[] pair = query.split("\\s+[—–-]\\s+", 2);
            if (pair.length != 2 || pair[0].trim().isEmpty() || pair[1].trim().isEmpty()) {
                System.err.println("Use Artist — Song: " + query);
                failed = true;
                continue;
            }
            VibeSeed seed = new VibeSeed(pair[0], pair[1]);
            String channel = null, title = null;
            MusicVibeSource.Result result;
            try {
                result = MusicVibeSource.resolve(source, seed, null, null);
                if (!offline && result.recording == null) {
                    AreaFinder.Video video = youtube(seed);
                    if (video != null) {
                        seed.youtubeIds.add(video.id);
                        channel = video.channel;
                        title = video.title;
                        result = MusicVibeSource.resolve(source, seed, channel, title);
                    }
                }
                result.enrich(source, 10);
            } catch (IOException | IllegalArgumentException e) {
                System.err.println(query + ": " + e.getMessage());
                failed = true;
                continue;
            }
            MusicVibe vibe = result.vibe;
            System.out.println(query);
            if (result.recording != null) System.out.println("  Deezer artist: " + result.recording.artist.name
                    + " · album genres: " + (result.genres.isEmpty() ? "unknown" : String.join(", ", result.genres)));
            else if (channel != null) System.out.println("  YouTube channel: " + channel + " · title: " + title);
            else System.out.println("  Exact recording unavailable. Using artist and title cues.");
            System.out.printf("  Inferred family and energy band: %s / %d%n", vibe.song.genreFamily, vibe.song.band);
            System.out.printf("  Reported BPM: %s · Gain (dB): %s · Release year: %s · Explicit: %s%n",
                    field(vibe.bpm), field(vibe.gain), vibe.year > 0 ? Integer.toString(vibe.year) : "unknown",
                    vibe.explicit == null ? "unknown" : vibe.explicit.toString());
            List<String> placement = new ArrayList<>();
            for (MusicSequence.Target target : MusicSequence.Target.values())
                if (target != MusicSequence.Target.ANY && vibe.placed(target))
                    placement.add(target.name().toLowerCase(Locale.ROOT).replace('_', ' '));
            System.out.println("  Mood timeline: " + String.join(", ", placement));
            List<MusicRadio.Track> ranked = result.ranked();
            if (ranked.isEmpty()) System.out.println("  No similar candidates returned.");
            for (int position = 0; position < Math.min(10, ranked.size()); position++) {
                MusicRadio.Track track = ranked.get(position);
                System.out.printf(Locale.ROOT, "  %2d. %s — %s (%.2f; %s)%n",
                        position + 1, track.artist.name, track.title, result.score(track), result.reasons(track));
            }
        }
        if (failed) System.exit(1);
    }

    private static String field(double value) {
        return Double.isNaN(value) ? "unknown" : String.format(Locale.ROOT, "%.1f", value);
    }

    private static AreaFinder.Video youtube(VibeSeed seed) {
        try {
            String query = URLEncoder.encode(seed.artist + " " + seed.title, "UTF-8");
            java.net.HttpURLConnection connection = (java.net.HttpURLConnection) new java.net.URL(
                    "https://www.youtube.com/results?search_query=" + query).openConnection();
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(10_000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            String page;
            try (java.io.InputStream in = connection.getInputStream();
                 java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) != -1; ) {
                    if (bytes.size() + n > 8 * 1024 * 1024) return null;
                    bytes.write(buffer, 0, n);
                }
                page = bytes.toString("UTF-8");
            } finally {
                connection.disconnect();
            }
            return MusicVibeSource.youtubeMatch(page, seed);
        } catch (IOException | IllegalArgumentException ignored) { }
        return null;
    }
}
