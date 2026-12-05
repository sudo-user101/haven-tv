package com.homeswitch.launcher;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ArtistTopSongs {
    private static final int PER_SERVICE = 10;
    private static final String APPLE = "https://music.apple.com/za/artist/";
    private static final String SPOTIFY = "https://open.spotify.com/";
    private static final Pattern SPOTIFY_ARTIST = Pattern.compile("https?://open\\.spotify\\.com/artist/([0-9A-Za-z]{22})/?");
    private static final Pattern COLLABORATION = Pattern.compile("(?i)\\s*\\(with [^)]+\\)");
    private static final Pattern SOUNDTRACK = Pattern.compile("(?i)\\s+[-–—]\\s+from\\s+.+$");

    private static final Pattern FEATURE = Pattern.compile(
            "(?i)\\s*(?:[\\[(]\\s*)?\\b(?:feat\\.?|ft\\.?|featuring)\\s+([^\\])]+)[\\])]?$");

    static final class Song {
        final String title, key;
        String lead, featured, additionalArtists, appleId;
        final List<String> sources = new ArrayList<>();
        double score;
        long youtubeViews;

        Song(String rawTitle, String lead, String additionalArtists) {
            String normalized = SOUNDTRACK.matcher(rawTitle.trim()).replaceFirst("");
            Matcher feature = FEATURE.matcher(normalized);
            featured = feature.find() ? feature.group(1).trim() : "";
            title = featured.isEmpty() ? normalized : normalized.substring(0, feature.start()).trim();
            key = SongMatch.normalize(COLLABORATION.matcher(title).replaceAll(""));
            this.lead = lead;
            this.additionalArtists = additionalArtists;
        }

        String credits() {
            if (!featured.isEmpty()) return lead.isEmpty() ? "Featuring " + featured : lead + " · Featuring " + featured;
            if (additionalArtists.isEmpty()) return lead;
            return lead.isEmpty() ? additionalArtists : lead + " · With " + additionalArtists;
        }
    }

    private ArtistTopSongs() {}

    static List<Song> load(String artist, List<Song> deezer) {
        Map<String, List<Song>> ranks = deezerRanks(deezer);
        Net.titleTimeouts(true);
        try {
            ranks.put("Apple Music", apple(artist));
            ranks.put("Spotify", spotify(artist));
        } finally {
            Net.titleTimeouts(false);
        }
        return combine(ranks);
    }

    static Map<String, List<Song>> deezerRanks(List<Song> deezer) {
        Map<String, List<Song>> ranks = new LinkedHashMap<>();
        ranks.put("Deezer", deezer);
        return ranks;
    }

    static List<Song> combine(Map<String, List<Song>> ranks) {
        Map<String, Song> songs = new LinkedHashMap<>();
        for (Map.Entry<String, List<Song>> source : ranks.entrySet()) {
            int position = 0;
            for (Song credit : source.getValue()) {
                String artist = SongMatch.normalize(credit.lead);
                if (credit.key.isEmpty() || artist.isEmpty()) continue;
                String recording = artist + "|" + credit.key;
                Song song = songs.get(recording);
                if (song == null) {
                    song = new Song(credit.title, credit.lead, credit.additionalArtists);
                    song.featured = credit.featured;
                    songs.put(recording, song);
                } else {
                    if (song.featured.isEmpty()) song.featured = credit.featured;
                    if (song.additionalArtists.isEmpty()) song.additionalArtists = credit.additionalArtists;
                }
                if (song.sources.contains(source.getKey())) continue;
                song.sources.add(source.getKey());
                song.score += 1.0 / (4 + position++);
                if (position == PER_SERVICE) break;
            }
        }
        List<Song> ordered = new ArrayList<>(songs.values());
        Collections.sort(ordered, new Comparator<Song>() {
            @Override public int compare(Song a, Song b) { return Double.compare(b.score, a.score); }
        });
        return new ArrayList<>(ordered.subList(0, Math.min(ordered.size(), 4)));
    }

    private static List<Song> apple(String artist) {
        try {
            Object search = new JsonValue(Net.get("https://itunes.apple.com/search?country=ZA&media=music"
                    + "&entity=musicArtist&attribute=artistTerm&limit=10&term=" + encode(artist), null), 0).value(0);
            long id = 0;
            for (Object row : list(field(search, "results"))) {
                if (!sameArtist(artist, string(row, "artistName"))) continue;
                long candidate = MusicRadio.number(row, "artistId");
                if (id != 0 && candidate != id) return Collections.emptyList();
                id = candidate;
            }
            if (id == 0) return Collections.emptyList();
            List<Song> songs = applePage(Net.html(APPLE + id, null, true), artist);
            Map<String, Song> byId = new LinkedHashMap<>();
            for (Song song : songs) if (song.appleId != null && song.appleId.matches("[0-9]+"))
                byId.put(song.appleId, song);
            if (!byId.isEmpty()) {
                Object tracks = new JsonValue(Net.get("https://itunes.apple.com/lookup?country=ZA&entity=song&id="
                        + String.join(",", byId.keySet()), null), 0).value(0);
                for (Object row : list(field(tracks, "results"))) {
                    Song song = byId.get(Long.toString(MusicRadio.number(row, "trackId")));
                    if (song == null) continue;
                    Song credited = new Song(string(row, "trackName"), string(row, "artistName"), "");
                    if (!credited.key.equals(song.key)) continue;
                    song.lead = credited.lead;
                    if (song.featured.isEmpty()) song.featured = credited.featured;
                }
            }
            return songs;
        } catch (IOException | IllegalArgumentException e) {
            return Collections.emptyList();
        }
    }

    static List<Song> applePage(String page, String artist) {
        Object root = script(page, "serialized-server-data");
        for (Object entry : list(field(root, "data"))) {
            Object data = field(entry, "data");
            if (!sameArtist(artist, string(field(field(data, "pageMetrics"), "pageFields"), "pageDetails"))) continue;
            for (Object section : list(field(data, "sections"))) {
                if (string(section, "id").contains(".marker.TopSongs-"))
                    return titles(field(section, "items"), false);
            }
        }
        return Collections.emptyList();
    }

    private static List<Song> spotify(String artist) {
        try {
            Object result = new JsonValue(Net.get(SongDetailsSources.MUSICBRAINZ + "artist/?fmt=json&limit=5&query="
                    + encode("artist:\"" + artist.replace("\"", " ") + "\""), null), 0).value(0);
            String id = "";
            for (Object row : list(field(result, "artists"))) {
                if (!sameArtist(artist, string(row, "name"))) continue;
                if (!id.isEmpty()) return Collections.emptyList();
                id = string(row, "id");
            }
            if (!id.matches("[a-f0-9-]{36}")) return Collections.emptyList();
            Object entry = new JsonValue(Net.get(SongDetailsSources.MUSICBRAINZ + "artist/" + id
                    + "?fmt=json&inc=url-rels", null), 0).value(0);
            String spotifyId = "";
            for (Object relation : list(field(entry, "relations"))) {
                Matcher link = SPOTIFY_ARTIST.matcher(string(field(relation, "url"), "resource"));
                if (!link.matches()) continue;
                if (!spotifyId.isEmpty() && !spotifyId.equals(link.group(1))) return Collections.emptyList();
                spotifyId = link.group(1);
            }
            if (spotifyId.isEmpty()) return Collections.emptyList();
            return spotifyPage(Net.html(SPOTIFY + "embed/artist/" + spotifyId, null, true), artist);
        } catch (IOException | IllegalArgumentException e) {
            return Collections.emptyList();
        }
    }

    static List<Song> spotifyPage(String page, String artist) {
        Object root = script(page, "__NEXT_DATA__");
        Object props = field(field(root, "props"), "pageProps");
        Object entity = field(field(field(props, "state"), "data"), "entity");
        if (!sameArtist(artist, string(entity, "name"))) return Collections.emptyList();
        return titles(field(entity, "trackList"), true);
    }

    private static List<Song> titles(Object rows, boolean spotify) {
        List<Song> songs = new ArrayList<>();
        for (Object row : list(rows)) {
            String title = string(row, "title");
            String[] credits = (spotify ? string(row, "subtitle") : "").split(",", 2);
            if (!title.isEmpty()) {
                Song song = new Song(title, credits[0].trim(), credits.length > 1 ? credits[1].trim() : "");
                if (!spotify) song.appleId = string(row, "id");
                songs.add(song);
            }
            if (songs.size() == PER_SERVICE) break;
        }
        return songs;
    }

    static void addVideoViews(List<Song> songs, List<ShelfItem> pool) {
        for (Song song : songs) {
            if (song.lead.isEmpty()) continue;
            for (ShelfItem item : pool) {
                if (item.views <= song.youtubeViews || !item.music()
                        || !MusicVideoSearch.ready(item, false) || item.mix()
                        || !SongMatch.matches(song.lead, song.title, item.channelName, item.title)) continue;
                song.youtubeViews = item.views;
            }
        }
    }

    private static boolean sameArtist(String a, String b) {
        String key = SongMatch.normalize(a);
        return !key.isEmpty() && key.equals(SongMatch.normalize(b));
    }

    private static Object script(String html, String id) {
        Matcher start = Pattern.compile("<script\\s[^>]*\\bid=[\"']" + id + "[\"'][^>]*>").matcher(html);
        if (!start.find()) return null;
        int end = html.indexOf("</script>", start.end());
        return end < 0 ? null : new JsonValue(html.substring(start.end(), end), 0).value(0);
    }

    private static List<?> list(Object value) {
        return value instanceof List ? (List<?>) value : Collections.emptyList();
    }

    private static Object field(Object value, String key) { return MusicRadio.field(value, key); }
    private static String string(Object value, String key) { return MusicRadio.string(value, key); }
    private static String encode(String value) throws IOException { return URLEncoder.encode(value, "UTF-8"); }
}
