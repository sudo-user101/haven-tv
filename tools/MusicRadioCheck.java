package com.homeswitch.launcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class MusicRadioCheck {
    public static void main(String[] args) throws Exception {
        try {
            check(args);
        } catch (IOException e) {
            System.err.println("Deezer check failed: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void check(String[] args) throws IOException {
        String artist = args[0], genre = args[1];
        final String fixture = args[2];
        int requested = Integer.parseInt(args[3]);
        long now = fixture.isEmpty() ? System.currentTimeMillis() : MusicRadio.date("2026-11-20") + 12 * 3_600_000L;
        MusicRadio.Source source = new Live();
        if (!fixture.isEmpty()) {
            final Object data = new JsonValue(new String(Files.readAllBytes(Paths.get(fixture)), StandardCharsets.UTF_8), 0).value(0);
            source = new MusicRadio.Source() {
                @Override public Object read(String path) { return MusicRadio.field(data, path); }
            };
        }
        MusicRadio.Station station = MusicRadio.load(source, Collections.singletonList(artist),
                Collections.<String>emptySet(), genre.isEmpty() ? Collections.<String>emptyList()
                        : Collections.singletonList(genre), now);
        if (station.seeds.isEmpty()) throw new IOException("No exact Deezer artist match for " + artist);
        System.out.println("Seeds");
        Set<String> seedKeys = new HashSet<>();
        for (MusicRadio.Artist seed : station.seeds) {
            System.out.printf("  %s (%d)%n", seed.name, seed.id);
            seedKeys.add(MusicRules.artistKey(seed.name));
        }
        for (MusicRadio.Shelf shelf : MusicRadio.Shelf.values()) {
            List<MusicRadio.Track> tracks = station.shelves.get(shelf);
            System.out.printf("%s (%d)%n", shelf, tracks.size());
            for (MusicRadio.Track track : tracks) System.out.println("  " + track.artist.name + " — " + track.title);
        }
        System.out.printf("Simulated session (up to %d songs, starting familiar/discovery share 60/40)%n", requested);
        ForYou feed = new ForYou();
        feed.full.favouriteArtists(Collections.singletonList("|" + artist));
        Map<String, ForYou.Item> candidates = new LinkedHashMap<>();
        Map<String, Integer> shares = new LinkedHashMap<>();
        List<List<Integer>> bursts = new ArrayList<>();
        Map<String, MusicRadio.Neighbourhood> followed = new HashMap<>();
        for (MusicRadio.Track track : station.interleaved()) candidates.put(track.key, feature(track));
        MusicSequence.Burst lastBurst = null;
        ForYou.Item previous = null;
        int played = 0, matrix = 0, sacred = 0, coherence = 0, burstViolations = 0, sacredRun = 0;
        List<MusicSequence.Song> songs = new ArrayList<>();
        for (int i = 1; i <= requested; i++, now += 180_000) {
            MusicSequence.Window window = MusicSequence.window(now, false, false);
            FullRotation.Choice choice = feed.full.pickMusic(new ArrayList<>(candidates.values()), previous, now, "radio-check", 22,
                    window, true, false, null);
            if (choice.item == null) {
                System.out.println("  Eligible recordings exhausted after " + (i - 1) + " songs.");
                break;
            }
            MusicRadio.Track track = choice.item.radio;
            Discovery.Tag tag = choice.burstTag == null ? MusicRadio.tag(track, now, null, seedKeys) : choice.burstTag;
            if (choice.burst != null) {
                if (choice.burst != lastBurst) bursts.add(new ArrayList<Integer>());
                bursts.get(bursts.size() - 1).add(i);
            }
            lastBurst = choice.burst;
            MusicSequence.Song song = choice.item.song;
            System.out.printf(Locale.ROOT, "%2d  band=%d genre=%s family=%s explicit=%s familiar=%s %s — %s%s%n", i,
                    song.band, track.genre == null ? "unknown" : track.genre, song.genreFamily, song.explicit, choice.familiar,
                    track.artist.name, track.title, tag == null ? "" : "  [" + tag.explanation() + "]");
            MusicSequence.Song prior = previous == null ? null : previous.song;
            boolean isSacred = song.genreFamily == MusicGenre.Family.SACRED;
            if (prior != null && MusicGenre.score(prior, song) == MusicGenre.BLOCKED) {
                matrix++;
                System.out.println("    VIOLATION: incompatible transition");
            }
            if (isSacred) {
                if (++sacredRun > 4 || song.explicit || sacredRun == 1 && prior != null
                        && prior.genreFamily != MusicGenre.Family.SOUL) {
                    sacred++;
                    System.out.println("    VIOLATION: sacred block entry or length");
                }
                if (choice.burst != null) {
                    burstViolations++;
                    System.out.println("    VIOLATION: sacred track in a discovery burst");
                }
            } else if (sacredRun > 0) {
                // A session-opening block can contain one track if there is no eligible second track.
                if (song.genreFamily != MusicGenre.Family.SOUL || sacredRun == 1 && songs.size() > 1) {
                    sacred++;
                    System.out.println("    VIOLATION: sacred block exit or length");
                }
                sacredRun = 0;
            }
            songs.add(song);
            int changes = 0;
            for (int j = Math.max(i - 4, 1); j < i; j++)
                if (songs.get(j - 1).genreFamily != songs.get(j).genreFamily) changes++;
            if (i >= 5 && changes > 2 || i >= 3 && song.genreFamily == songs.get(i - 3).genreFamily
                    && song.genreFamily != prior.genreFamily) {
                coherence++;
                System.out.println("    VIOLATION: family changes or ping-pong");
            }
            feed.full.promoteMusic(choice, previous, window, now, "radio-check", 22);
            String attempt = "track-" + i;
            feed.full.shown(choice.item, attempt, now);
            String key = MusicRules.artistKey(track.artist.name);
            if (!followed.containsKey(key))
                followed.put(key, MusicRadio.neighbourhood(source, track.artist.name, track.artist, track.genre));
            MusicRadio.Neighbourhood area = followed.get(key);
            feed.full.musicNeighbourhood(key, area);
            if (area != null) for (MusicRadio.Track neighbour : area.tracks)
                candidates.putIfAbsent(neighbour.key, feature(neighbour));
            feed.full.musicProgress(choice.item, now + 130_000, false, .75);
            feed.full.settled(choice.item, attempt, now + 179_000, FullPlayback.Completion.COMPLETED, false, 179_000);
            previous = choice.item;
            shares.put(track.artist.name, shares.getOrDefault(track.artist.name, 0) + 1);
            played++;
        }
        System.out.printf("Artist shares (%d songs)%n", played);
        List<Map.Entry<String, Integer>> ranked = new ArrayList<>(shares.entrySet());
        ranked.sort(new java.util.Comparator<Map.Entry<String, Integer>>() {
            @Override public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                int count = Integer.compare(b.getValue(), a.getValue());
                return count == 0 ? a.getKey().compareTo(b.getKey()) : count;
            }
        });
        for (Map.Entry<String, Integer> entry : ranked)
            System.out.printf(Locale.ROOT, "  %s | %d | %.1f%%%n",
                    entry.getKey(), entry.getValue(), 100.0 * entry.getValue() / played);
        System.out.println("Burst positions (1-based): " + bursts);
        System.out.printf("Violations | matrix=%d sacred=%d coherence=%d burst=%d%n", matrix, sacred, coherence, burstViolations);
        if (matrix + sacred + coherence + burstViolations > 0) System.exit(1);
    }

    private static ForYou.Item feature(MusicRadio.Track track) {
        MusicRules.Recording recording = MusicRules.knownRecording(track.title, track.artist.name, track.albumTitle,
                track.album == 0 ? null : "deezer:album:" + track.album);
        ForYou.Item item = new ForYou.Item(track.key, "deezer:artist:" + track.artist.id, track.genre, "music",
                MusicRules.PACKAGE, 0, 0, 0, 1, track.key, recording, 0,
                MusicSequence.infer(track.genre, 0, track.genre, 0, null, recording.artist, track.title, null, track.explicit));
        item.radio = track;
        return item;
    }

    static final class Live implements MusicRadio.Source {
        private final Map<String, Object> responses = new HashMap<>();

        @Override public Object read(String path) throws IOException {
            if (responses.containsKey(path)) return responses.get(path);
            Object response = fetch(path);
            responses.put(path, response);
            return response;
        }

        private Object fetch(String path) throws IOException {
            HttpURLConnection connection = (HttpURLConnection) new URL("https://api.deezer.com" + path).openConnection();
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(10_000);
            try {
                if (connection.getResponseCode() == 404) return null;
                try (InputStream in = connection.getInputStream()) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] buffer = new byte[4096];
                    for (int count; (count = in.read(buffer)) != -1; ) {
                        if (bytes.size() + count > 2 * 1024 * 1024) throw new IOException("Response too large");
                        bytes.write(buffer, 0, count);
                    }
                    Object response = new JsonValue(new String(bytes.toByteArray(), StandardCharsets.UTF_8), 0).value(0);
                    Object error = MusicRadio.field(response, "error");
                    if (error == null || Long.valueOf(800).equals(MusicRadio.field(error, "code"))) return response;
                    throw new IOException(path + " returned " + error);
                }
            } finally {
                connection.disconnect();
                try { Thread.sleep(105); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted", e);
                }
            }
        }
    }
}
