package com.homeswitch.launcher;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.regex.Pattern;

/** Verified catalogue fields for one recording. Zero year and null text fields mean unknown. */
final class SongDetails {
    enum ReleaseType {
        ALBUM("Album"), MIXTAPE("Mixtape"), EP("EP"), SINGLE("Single"),
        COMPILATION("Compilation"), UNKNOWN(null);

        final String display;
        ReleaseType(String display) { this.display = display; }
    }

    enum Source { MUSICBRAINZ, DEEZER, ITUNES }

    private static final String DOT = " · ";
    private static final Pattern MIX = Pattern.compile(
            "(?i)\\b(?:dj[- ]?(?:mix|set)|live set|continuous mix|megamix|non[- ]?stop mix|"
                    + "music playlist|mix vol(?:ume)?|mix (?:19|20)\\d{2})\\b"
                    + "|\\b(?:full|hour|hours|minute|minutes) (?:music |dj )?mix\\b"
                    + "|\\b(?:amapiano|house|afrobeats|gospel|hip[- ]hop|r&b|dancehall|reggae|party) mix\\b(?!\\s*[)\\]])");

    final String artist, title, releaseTitle, label, genre;
    final ReleaseType releaseType;
    final int year;
    final Set<Source> sources;

    SongDetails(String artist, String title, ReleaseType releaseType, String releaseTitle,
                String label, int year, String genre, Set<Source> sources) {
        this.artist = clean(artist);
        this.title = clean(title);
        this.releaseType = releaseType == null ? ReleaseType.UNKNOWN : releaseType;
        this.releaseTitle = clean(releaseTitle);
        this.label = clean(label);
        this.year = year;
        this.genre = clean(genre);
        this.sources = sources.isEmpty() ? Collections.<Source>emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(sources));
    }

    static boolean unidentifiedMix(String title, String upload) {
        return (title != null && MIX.matcher(title).find()) || (upload != null && MIX.matcher(upload).find());
    }

    static String heading(String artist, String title, boolean mix) {
        artist = clean(artist);
        title = clean(title);
        if (artist == null) return title == null ? "" : title;
        if (title == null) return artist;
        return mix ? title + DOT + artist : artist + " — " + title;
    }

    static SongDetails merge(String artist, String title, Map<Source, SongDetails> evidence) {
        String type = choose(evidence, new Function<SongDetails, String>() {
            @Override public String apply(SongDetails d) {
                return d.releaseType == ReleaseType.UNKNOWN ? null : d.releaseType.name();
            }
        }, Source.MUSICBRAINZ);
        String release = choose(evidence, new Function<SongDetails, String>() {
            @Override public String apply(SongDetails d) { return d.releaseTitle; }
        }, Source.MUSICBRAINZ);
        String label = choose(evidence, new Function<SongDetails, String>() {
            @Override public String apply(SongDetails d) { return d.label; }
        }, Source.MUSICBRAINZ);
        String genre = choose(evidence, new Function<SongDetails, String>() {
            @Override public String apply(SongDetails d) { return d.genre; }
        }, Source.DEEZER);
        String year = choose(evidence, new Function<SongDetails, String>() {
            @Override public String apply(SongDetails d) { return d.year > 0 ? Integer.toString(d.year) : null; }
        }, null, true);
        return new SongDetails(artist, title, type == null ? ReleaseType.UNKNOWN : ReleaseType.valueOf(type), release, label,
                year == null ? 0 : Integer.parseInt(year), genre, evidence.keySet());
    }

    private static String choose(Map<Source, SongDetails> evidence, Function<SongDetails, String> field,
                                 Source preferred) {
        return choose(evidence, field, preferred, false);
    }

    private static String choose(Map<Source, SongDetails> evidence, Function<SongDetails, String> field,
                                 Source preferred, boolean earliest) {
        Map<Source, String> values = new EnumMap<>(Source.class);
        for (Map.Entry<Source, SongDetails> entry : evidence.entrySet()) {
            String value = field.apply(entry.getValue());
            if (value != null && !SongMatch.normalize(value).isEmpty()) values.put(entry.getKey(), value);
        }
        String best = null;
        int count = 0;
        for (Map.Entry<Source, String> entry : values.entrySet()) {
            String value = entry.getValue();
            int votes = 0;
            for (String other : values.values()) if (same(value, other)) votes++;
            if (votes > count || votes == count
                    && (entry.getKey() == preferred || earliest && value.compareTo(best) < 0)) {
                best = value;
                count = votes;
            }
        }
        return best;
    }

    static boolean same(String a, String b) {
        return a != null && b != null && SongMatch.normalize(a).equals(SongMatch.normalize(b));
    }

    static String clean(String value) {
        if (value == null) return null;
        value = value.trim().replaceAll("\\s+", " ");
        return value.isEmpty() || "null".equalsIgnoreCase(value) || "unknown".equalsIgnoreCase(value)
                || "[unknown]".equalsIgnoreCase(value) || "-".equals(value) ? null : value;
    }

    static final class Line {
        final String text;
        final int releaseStart, releaseEnd;
        final double width;

        Line(String text, int releaseStart, int releaseEnd, double width) {
            this.text = text;
            this.releaseStart = releaseStart;
            this.releaseEnd = releaseEnd;
            this.width = width;
        }
    }

    Line line(double width, ToDoubleFunction<String> regular, ToDoubleFunction<String> italic) {
        String type = releaseType.display;
        String release = releaseTitle;
        String yearText = year > 0 ? Integer.toString(year) : null;
        String labelText = label, genreText = genre;
        if (releaseType == ReleaseType.SINGLE && (same(release, title) || same(release, title + " - Single")))
            release = null;
        Line line = line(type, release, labelText, yearText, genreText, regular, italic);
        if (line.width <= width) return line;
        line = line(type, release, labelText, yearText, null, regular, italic);
        if (line.width <= width) return line;
        line = line(type, release, null, yearText, null, regular, italic);
        if (line.width <= width) return line;
        line = line(type, release, null, null, null, regular, italic);
        if (line.width <= width) return line;
        if (release != null) {
            double prefix = type == null ? 0 : regular.applyAsDouble(type + DOT);
            String fitted = ellipsize(release, width - prefix, italic, true);
            if (!fitted.isEmpty()) return line(type, fitted, null, null, null, regular, italic);
        }
        String fitted = type == null ? "" : ellipsize(type, width, regular, false);
        return new Line(fitted, 0, 0, regular.applyAsDouble(fitted));
    }

    private static Line line(String type, String release, String label, String year, String genre,
                             ToDoubleFunction<String> regular, ToDoubleFunction<String> italic) {
        StringBuilder text = new StringBuilder();
        append(text, type);
        int start = release == null || type == null ? 0 : text.length() + DOT.length();
        append(text, release);
        int end = release == null ? 0 : text.length();
        append(text, label);
        append(text, year);
        append(text, genre);
        String value = text.toString();
        double width = release == null ? regular.applyAsDouble(value)
                : regular.applyAsDouble(value.substring(0, start)) + italic.applyAsDouble(release)
                    + regular.applyAsDouble(value.substring(end));
        return new Line(value, start, end, width);
    }

    private static void append(StringBuilder text, String field) {
        if (field == null) return;
        if (text.length() > 0) text.append(DOT);
        text.append(field);
    }

    private static String ellipsize(String text, double width, ToDoubleFunction<String> measure, boolean middle) {
        if (width < 0) return "";
        if (measure.applyAsDouble(text) <= width) return text;
        String ellipsis = "…";
        if (measure.applyAsDouble(ellipsis) > width) return "";
        int size = text.codePointCount(0, text.length());
        for (int kept = size - 1; kept > 0; kept--) {
            int tail = middle ? kept / 2 : 0;
            int start = text.offsetByCodePoints(0, kept - tail);
            int end = text.offsetByCodePoints(text.length(), -tail);
            String shortened = text.substring(0, start).trim() + ellipsis + text.substring(end).trim();
            if (measure.applyAsDouble(shortened) <= width) return shortened;
        }
        return ellipsis;
    }
}
