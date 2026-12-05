package com.homeswitch.launcher;

import java.io.IOException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.function.ToDoubleFunction;

import static com.homeswitch.launcher.SongDetails.ReleaseType;
import static com.homeswitch.launcher.SongDetails.Source;

public final class SongDetailsTest {
    private static final ToDoubleFunction<String> WIDTH = new ToDoubleFunction<String>() {
        @Override public double applyAsDouble(String value) { return value.codePointCount(0, value.length()); }
    };

    public static void main(String[] args) {
        merge();
        catalogue();
        lines();
        System.out.println("SongDetailsTest OK");
    }

    private static void merge() {
        Map<Source, SongDetails> evidence = new EnumMap<>(Source.class);
        evidence.put(Source.MUSICBRAINZ, details(ReleaseType.MIXTAPE, "Old Title", "Brainz", 2021, "Pop"));
        evidence.put(Source.DEEZER, details(ReleaseType.ALBUM, "Jóurney", "Studio", 2019, "R&B"));
        evidence.put(Source.ITUNES, details(ReleaseType.ALBUM, "Journey", "studio", 2021, null));
        SongDetails agreed = SongDetails.merge("Artist", "Song", evidence);
        expect(ReleaseType.ALBUM, agreed.releaseType);
        expect("Jóurney", agreed.releaseTitle);
        expect("Studio", agreed.label);
        expect(2021, agreed.year);
        expect("R&B", agreed.genre);
        expect(EnumSet.allOf(Source.class), agreed.sources);

        evidence.remove(Source.ITUNES);
        SongDetails conflict = SongDetails.merge("Artist", "Song", evidence);
        expect(ReleaseType.MIXTAPE, conflict.releaseType);
        expect("Brainz", conflict.label);
        expect("R&B", conflict.genre);
        expect(2019, conflict.year);
    }

    private static void catalogue() {
        SongDetailsSources.Result result = new SongDetailsSources.Result("Beyoncé", "Beyoncé — Song (Official Video)",
                new SongDetailsSources.Http() {
            @Override public String get(String url) throws IOException {
                if (url.contains("api.deezer.com/search")) return "{\"data\":["
                        + "{\"title\":\"Song\",\"artist\":{\"name\":\"Copycat\"},\"album\":{\"id\":1}},"
                        + "{\"title\":\"Song (Live)\",\"artist\":{\"name\":\"Beyonce\"},\"album\":{\"id\":2}},"
                        + "{\"title\":\"Song\",\"artist\":{\"name\":\"Beyonce\"},\"explicit_lyrics\":true,\"album\":{\"id\":3}}]}";
                if (url.endsWith("/album/3")) return "{\"record_type\":\"album\",\"title\":\"Debut\","
                        + "\"release_date\":\"2020-01-02\",\"genres\":{\"data\":[{}, {\"name\":\"R&B\"}]}}";
                if (url.contains("itunes.apple.com")) return "{\"results\":["
                        + "{\"artistName\":\"Copycat\",\"trackName\":\"Song\",\"collectionName\":\"Wrong\"},"
                        + "{\"artistName\":\"Beyonce\",\"trackName\":\"Song\",\"collectionName\":\"Debut\","
                        + "\"releaseDate\":\"2020-06-01T00:00:00Z\"}]}";
                if (url.contains("/recording?")) return "{\"recordings\":[{\"title\":\"Song\","
                        + "\"artist-credit\":[{\"artist\":{\"name\":\"Beyoncé\"}}],\"first-release-date\":\"2019-12\","
                        + "\"releases\":[{\"title\":\"Hits\",\"date\":\"2019\",\"release-group\":"
                        + "{\"primary-type\":\"Album\",\"secondary-types\":[\"Compilation\"]}},"
                        + "{\"id\":\"12345678-abcd-abcd-abcd-123456789abc\",\"title\":\"Debut\",\"release-group\":"
                        + "{\"primary-type\":\"Album\",\"secondary-types\":[\"Mixtape/Street\"]}}]}]}";
                if (url.contains("/release/12345678-abcd-abcd-abcd-123456789abc?") && url.contains("inc=labels"))
                    return "{\"label-info\":[{\"label\":{\"name\":\"[no label]\"}},{\"label\":{\"name\":\"Verified\"}}]}";
                throw new AssertionError("Unexpected request: " + url);
            }
        });
        expect(0, result.failures.size());
        expect(true, result.explicit);
        expect(ReleaseType.MIXTAPE, result.details.releaseType);
        expect("Debut", result.details.releaseTitle);
        expect("Verified", result.details.label);
        expect("R&B", result.details.genre);
        expect(2020, result.details.year);
        expect("Song", SongDetailsSources.apple("{\"results\":[{\"artistName\":\"Artist\",\"trackName\":\"Song\","
                + "\"collectionName\":\"Song - Single\"}]}", "Artist", "Song").details.releaseTitle);
        expect(null, SongDetailsSources.apple("{\"results\":[{\"artistName\":\"Wrong\",\"trackName\":\"Song\"}]}",
                "Artist", "Song"));
        SongDetailsSources.BrainzMatch compilation = SongDetailsSources.musicBrainz(
                "{\"recordings\":[{\"title\":\"Song\",\"artist-credit\":[{\"name\":\"Artist\"}],"
                        + "\"releases\":[{\"title\":\"Hits\",\"release-group\":{\"primary-type\":\"Album\","
                        + "\"secondary-types\":[\"Compilation\"]}}]}]}", "Artist", "Song",
                new EnumMap<Source, SongDetails>(Source.class));
        expect(ReleaseType.COMPILATION, compilation.details.releaseType);
    }

    private static void lines() {
        expect("Artist — Song", SongDetails.heading("Artist", "Song", false));
        expect("Night Drive Mix 2025 · Channel", SongDetails.heading("Channel", "Night Drive Mix 2025", true));
        expect(true, SongDetails.unidentifiedMix("Night Drive Mix 2025", null));
        expect(true, SongDetails.unidentifiedMix("Title", "DJ Set Live"));
        expect(false, SongDetails.unidentifiedMix("Song (Extended Mix)", null));
        expect(false, SongDetails.unidentifiedMix("Song (House Mix)", null));
        expect(false, SongDetails.unidentifiedMix("Best of You", null));
        expect(false, SongDetails.unidentifiedMix("Song from a Mixtape", null));
        expect("", details(null, null, "unknown", 0, null).line(100, WIDTH, WIDTH).text);
        expect("2022 · R&B", details(null, null, null, 2022, "R&B").line(100, WIDTH, WIDTH).text);
        expect("Single · Label · 2023 · Hip-Hop", details(ReleaseType.SINGLE, "Song - Single", "Label", 2023,
                "Hip-Hop").line(100, WIDTH, WIDTH).text);
        String release = "WHEN WE ALL FALL ASLEEP, WHERE DO WE GO?";
        String label = "Cash Money Records/Young Money Ent./Universal Rec.";
        SongDetails album = details(ReleaseType.ALBUM, release, label, 2022, "Alternative Pop");
        String albumTitle = "Album · " + release, dated = albumTitle + " · 2022";
        String withLabel = albumTitle + " · " + label + " · 2022";
        String full = withLabel + " · Alternative Pop";
        expect(full, album.line(full.length(), WIDTH, WIDTH).text);
        expect(withLabel, album.line(withLabel.length(), WIDTH, WIDTH).text);
        expect(dated, album.line(dated.length(), WIDTH, WIDTH).text);
        expect(albumTitle, album.line(albumTitle.length(), WIDTH, WIDTH).text);
        SongDetails.Line shortLine = album.line("Album · WHEN…GO?".length(), WIDTH, WIDTH);
        expect("Album · WHEN…GO?", shortLine.text);
        expect("WHEN…GO?", shortLine.text.substring(shortLine.releaseStart, shortLine.releaseEnd));
        expect("Album", album.line(5, WIDTH, WIDTH).text);
        expect("", album.line(0, WIDTH, WIDTH).text);
    }

    private static SongDetails details(ReleaseType type, String release, String label, int year, String genre) {
        return new SongDetails("Artist", "Song", type, release, label, year, genre, EnumSet.noneOf(Source.class));
    }

    private static void expect(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual))
            throw new AssertionError("Expected <" + expected + "> but got <" + actual + ">");
    }
}
