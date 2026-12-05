package com.homeswitch.launcher;

import android.content.Context;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class MusicArtistInfo {
    final SongDetails details;
    final MusicRadio.Artist artist;
    final List<Credits.Person> credits = new ArrayList<>();
    final List<ArtistTopSongs.Song> top = new ArrayList<>();
    long albums;
    final List<Credits.Person> suggested = new ArrayList<>();

    private MusicArtistInfo(SongDetails details, MusicRadio.Artist artist) {
        this.details = details;
        this.artist = artist;
    }

    static Deezer source(Context app) {
        return new Deezer(app, new java.util.function.BooleanSupplier() {
            @Override public boolean getAsBoolean() { return !Net.offline(); }
        });
    }

    static MusicArtistInfo load(Context app, SongDetailsCache.Recording recording, ModeTastes tastes) {
        SongDetails details = SongDetailsCache.lookup(app, recording).details;
        Deezer source = source(app);
        SharedLikes.Artists avoid = new SharedLikes.Artists(tastes.avoidArtists);
        MusicRadio.Artist artist = null;
        try {
            artist = MusicRadio.resolve(source, recording.artist);
        } catch (IOException e) {
            android.util.Log.d("HomeLauncher", "Artist lookup unavailable", e);
        }
        MusicArtistInfo info = new MusicArtistInfo(details, artist);
        if (artist == null) {
            if (recording.artist != null && !recording.artist.trim().isEmpty()) {
                Credits.Person lead = new Credits.Person();
                lead.name = recording.artist;
                lead.role = "Lead artist";
                info.credits.add(lead);
            }
            return info;
        }
        info.credits.add(person(artist, null, "Lead artist"));
        try {
            Object profile = source.read("/artist/" + artist.id);
            info.credits.set(0, person(artist, profile, "Lead artist"));
            info.albums = MusicRadio.number(profile, "nb_album");
            for (Object row : MusicRadio.data(source.read("/artist/" + artist.id + "/top?limit=10"), 10)) {
                String title = MusicRadio.string(row, "title");
                if (!title.isEmpty()) info.top.add(new ArtistTopSongs.Song(title,
                        MusicRadio.string(MusicRadio.field(row, "artist"), "name"), ""));
            }
            for (Object row : MusicRadio.data(source.read("/artist/" + artist.id + "/related?limit=8"), 8)) {
                MusicRadio.Artist related = MusicRadio.artist(row);
                if (related != null && related.id != artist.id && !avoid.matches(related.id, related.name, null, null))
                    info.suggested.add(person(related, row, null));
            }
            for (MusicRadio.Track match : MusicVibeSource.search(source, recording.artist + " " + recording.title)) {
                if (match.deezerId <= 0 || !SongMatch.matches(recording.artist, recording.title, match.artist.name, match.title)) continue;
                Object track = source.read("/track/" + match.deezerId);
                Object contributors = MusicRadio.field(track, "contributors");
                if (contributors instanceof List) for (Object row : (List<?>) contributors) {
                    MusicRadio.Artist credited = MusicRadio.artist(row);
                    if (credited != null && credited.id != artist.id && info.credits.size() < 5)
                        info.credits.add(person(credited, row, "Featured artist"));
                }
                break;
            }
        } catch (IOException e) {
            android.util.Log.d("HomeLauncher", "Artist credits or catalogue unavailable", e);
        }
        return info;
    }

    static final class GrammyCounts {
        final int wins, nominations;

        GrammyCounts(int wins, int nominations) {
            this.wins = wins;
            this.nominations = nominations;
        }
    }

    static GrammyCounts grammys(MusicRadio.Artist artist, String title) {
        if (artist == null || title == null) return null;
        String query = "SELECT DISTINCT ?id WHERE { ?artist wdt:P2722 \"" + artist.id
                + "\"; wdt:P7303 ?id . } LIMIT 2";
        Net.titleTimeouts(true);
        try {
            String body = Net.get("https://query.wikidata.org/sparql?format=json&query=" + URLEncoder.encode(query, "UTF-8"),
                    Collections.singletonMap("User-Agent", SongDetailsSources.USER_AGENT));
            Object root = new JsonValue(body, 0).value(0);
            Object rows = MusicRadio.field(MusicRadio.field(root, "results"), "bindings");
            if (!(rows instanceof List) || ((List<?>) rows).size() != 1) return null;
            String id = MusicRadio.string(MusicRadio.field(((List<?>) rows).get(0), "id"), "value");
            if (!id.matches("[a-zA-Z0-9_-]+/[0-9]+")) return null;
            return grammyCounts(Net.html("https://www.grammy.com/artists/" + id + "/", null, true), title);
        } catch (IOException | IllegalArgumentException e) {
            android.util.Log.d("HomeLauncher", "Grammy metadata unavailable", e);
            return null;
        } finally {
            Net.titleTimeouts(false);
        }
    }

    private static final java.util.regex.Pattern AWARD_ROW = java.util.regex.Pattern.compile(
            "(?s)<tr\\b([^>]*)>(.*?)</tr>");
    private static final java.util.regex.Pattern AWARD_CELL = java.util.regex.Pattern.compile(
            "(?s)<td\\b[^>]*>(.*?)</td>");

    private static GrammyCounts grammyCounts(String html, String title) {
        java.util.Map<String, Boolean> entries = new java.util.HashMap<>();
        String target = SongMatch.normalize(SongMatch.title(title, null));
        if (target.isEmpty()) return null;
        java.util.regex.Matcher rows = AWARD_ROW.matcher(html);
        while (rows.find()) {
            String row = rows.group(2);
            if (!row.contains("/songs/")) continue;
            java.util.regex.Matcher cells = AWARD_CELL.matcher(row);
            String[] values = new String[4];
            int count = 0;
            while (count < values.length && cells.find()) values[count++] = cells.group(1);
            if (count < values.length || !values[3].contains("/songs/")) continue;
            String song = android.text.Html.fromHtml(values[3], 0).toString();
            if (!target.equals(SongMatch.normalize(SongMatch.title(song, null)))) continue;
            String key = android.text.Html.fromHtml(values[0] + " " + values[1], 0).toString().trim();
            entries.merge(key, rows.group(1).contains("winner-row"), new java.util.function.BiFunction<Boolean, Boolean, Boolean>() {
                @Override public Boolean apply(Boolean first, Boolean second) { return first || second; }
            });
        }
        if (entries.isEmpty()) return null;
        int wins = 0;
        for (boolean winner : entries.values()) if (winner) wins++;
        return new GrammyCounts(wins, entries.size());
    }

    private static Credits.Person person(MusicRadio.Artist artist, Object data, String role) {
        Credits.Person person = new Credits.Person();
        person.name = artist.name;
        person.role = role;
        String photo = MusicRadio.string(data, "picture_medium");
        person.photo = photo.isEmpty() ? null : photo;
        return person;
    }
}
