package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A profile's choices for one viewing mode. Poster files are owned by that mode. */
final class ModeTastes {
    final Set<String> interests = new LinkedHashSet<>();
    final List<Title> favouriteShows = new ArrayList<>(), favouriteMovies = new ArrayList<>();
    final Set<String> genres = new LinkedHashSet<>(), discover = new LinkedHashSet<>();
    /** Film genres this mode doesn't want (e.g. Comedy): such movies are left out while it's on. */
    final Set<String> avoid = new LinkedHashSet<>();
    /** Favourite artists' verified YouTube channels, stored as "UC…|Name". */
    final Set<String> artists = new LinkedHashSet<>(), musicGenres = new LinkedHashSet<>();

    final List<VibeSeed> songs = new ArrayList<>();

    boolean addSong(VibeSeed song) {
        if (song.key == null || song(song.key, null) != null) return false;
        return songs.add(song);
    }

    VibeSeed song(String recording, String upload) {
        VibeSeed match = null;
        for (VibeSeed song : songs) if (song.matches(recording, upload)) {
            if (song.play == VibeSeed.Play.NEVER) return song;
            match = song;
        }
        return match;
    }

    String shareFrom = "";
    String couplePartner;
    final Set<String> shareGenres = new LinkedHashSet<>(), shareExclude = new LinkedHashSet<>(),
            avoidArtists = new LinkedHashSet<>();
    /** Artists whose liked songs are always shared into this mode, whatever genres it takes. */
    final Set<String> shareArtists = new LinkedHashSet<>();

    boolean livesWithMe = true;
    int leavesAt = -1;

    static final class Title {
        final int tmdbId, tvmazeId, year;
        final String title, posterFile;

        Title(int tmdbId, int tvmazeId, String title, int year, String posterFile) {
            this.tmdbId = tmdbId;
            this.tvmazeId = tvmazeId;
            this.title = title;
            this.year = year;
            this.posterFile = posterFile != null && posterFile.matches("[a-f0-9-]{36}\\.jpg")
                    ? posterFile : null;
        }

        boolean sameTitle(Title other) {
            return tmdbId > 0 ? tmdbId == other.tmdbId : tvmazeId > 0 && tvmazeId == other.tvmazeId;
        }
    }

    List<Title> favourites(boolean tv) { return tv ? favouriteShows : favouriteMovies; }

    boolean add(boolean tv, Title title) {
        if (title.title.trim().isEmpty() || (title.tmdbId <= 0 && (!tv || title.tvmazeId <= 0))) return false;
        for (Title saved : favourites(tv)) if (saved.sameTitle(title)) return false;
        return favourites(tv).add(title);
    }

    boolean empty() {
        return interests.isEmpty() && favouriteShows.isEmpty() && favouriteMovies.isEmpty() && avoid.isEmpty() && artists.isEmpty()
                && musicGenres.isEmpty() && songs.isEmpty() && genres.isEmpty() && discover.isEmpty()
                && shareFrom.isEmpty() && shareGenres.isEmpty() && shareExclude.isEmpty() && avoidArtists.isEmpty()
                && shareArtists.isEmpty();
    }

    static ModeTastes load(String json) {
        ModeTastes tastes = new ModeTastes();
        Object value;
        try { value = json == null ? null : new JsonValue(json, 0).value(0); }
        catch (IllegalArgumentException e) { return tastes; }
        if (!(value instanceof Map)) return tastes;
        Map<?, ?> fields = (Map<?, ?>) value;
        tastes.livesWithMe = !Boolean.FALSE.equals(fields.get("livesWithMe"));
        Object leavesAt = fields.get("leavesAt");
        if (leavesAt instanceof Long && (Long) leavesAt >= 0 && (Long) leavesAt < DayPart.MINUTES_PER_DAY)
            tastes.leavesAt = ((Long) leavesAt).intValue();
        readIds(fields.get("interests"), tastes.interests);
        readIds(fields.get("genres"), tastes.genres);
        readIds(fields.get("discover"), tastes.discover);
        readIds(fields.get("avoid"), tastes.avoid);
        readIds(fields.get("artists"), tastes.artists);
        readIds(fields.get("musicGenres"), tastes.musicGenres);
        Object partner = fields.get("couplePartner");
        if (partner instanceof String) tastes.couplePartner = (String) partner;
        Object from = fields.get("shareFrom");
        if (from instanceof String) tastes.shareFrom = ((String) from).trim();
        readIds(fields.get("shareGenres"), tastes.shareGenres);
        readIds(fields.get("shareExclude"), tastes.shareExclude);
        readIds(fields.get("shareArtists"), tastes.shareArtists);
        readIds(fields.get("avoidArtists"), tastes.avoidArtists);
        Object songs = fields.get("songs");
        if (songs instanceof List) for (Object row : (List<?>) songs) if (row instanceof Map) {
            VibeSeed song = VibeSeed.read((Map<?, ?>) row);
            if (song != null) tastes.addSong(song);
        }
        tastes.readTitles(fields.get("favouriteShows"), true);
        tastes.readTitles(fields.get("favouriteMovies"), false);
        return tastes;
    }

    static void readIds(Object field, Set<String> into) {
        if (field instanceof List) for (Object id : (List<?>) field) {
            if (id instanceof String && !((String) id).trim().isEmpty()) into.add((String) id);
        }
    }

    private void readTitles(Object field, boolean tv) {
        if (field instanceof List) for (Object value : (List<?>) field) {
            if (!(value instanceof Map)) continue;
            Map<?, ?> row = (Map<?, ?>) value;
            Object title = row.get("title"), poster = row.get("posterFile");
            if (title instanceof String) add(tv, new Title(number(row.get("tmdbId")), number(row.get("tvmazeId")),
                    (String) title, number(row.get("year")), poster instanceof String ? (String) poster : null));
        }
    }

    private static int number(Object value) {
        if (!(value instanceof Long)) return 0;
        long n = (Long) value;
        return n > 0 && n <= Integer.MAX_VALUE ? (int) n : 0;
    }

    String save() {
        StringBuilder out = new StringBuilder("{\"interests\":");
        writeIds(out, interests);
        writeTitles(out.append(",\"favouriteShows\":"), favouriteShows);
        writeTitles(out.append(",\"favouriteMovies\":"), favouriteMovies);
        writeIds(out.append(",\"genres\":"), genres);
        writeIds(out.append(",\"discover\":"), discover);
        writeIds(out.append(",\"avoid\":"), avoid);
        writeIds(out.append(",\"artists\":"), artists);
        writeIds(out.append(",\"musicGenres\":"), musicGenres);
        out.append(",\"songs\":[");
        for (int i = 0; i < songs.size(); i++) {
            if (i > 0) out.append(',');
            songs.get(i).write(out);
        }
        Watchlist.quote(out.append("],\"shareFrom\":"), shareFrom);
        if (couplePartner != null) Watchlist.quote(out.append(",\"couplePartner\":"), couplePartner);
        writeIds(out.append(",\"shareGenres\":"), shareGenres);
        writeIds(out.append(",\"shareExclude\":"), shareExclude);
        writeIds(out.append(",\"shareArtists\":"), shareArtists);
        writeIds(out.append(",\"avoidArtists\":"), avoidArtists);
        return out.append(",\"livesWithMe\":").append(livesWithMe)
                .append(",\"leavesAt\":").append(leavesAt).append('}').toString();
    }

    static void writeIds(StringBuilder out, Set<String> values) {
        out.append('[');
        boolean first = true;
        for (String value : values) {
            if (!first) out.append(',');
            Watchlist.quote(out, value);
            first = false;
        }
        out.append(']');
    }

    private static void writeTitles(StringBuilder out, List<Title> titles) {
        out.append('[');
        for (int i = 0; i < titles.size(); i++) {
            Title title = titles.get(i);
            if (i > 0) out.append(',');
            out.append('{');
            if (title.tmdbId > 0) out.append("\"tmdbId\":").append(title.tmdbId);
            else out.append("\"tvmazeId\":").append(title.tvmazeId);
            out.append(",\"title\":");
            Watchlist.quote(out, title.title);
            out.append(",\"year\":").append(title.year).append(",\"posterFile\":");
            Watchlist.quote(out, title.posterFile);
            out.append('}');
        }
        out.append(']');
    }

    static String scope(String profile, String mode) {
        return ViewingModes.DEFAULT.equals(mode) ? profile : profile + ":" + mode;
    }
}
