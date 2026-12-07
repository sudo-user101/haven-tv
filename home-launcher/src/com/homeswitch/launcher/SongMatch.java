package com.homeswitch.launcher;

import java.text.Normalizer;
import java.util.Locale;

final class SongMatch {
    private static final String VIDEO = "(?:official (?:music )?video|music video|official audio|lyric video|lyrics|hd|4k|explicit)";

    static String title(String text, String artist) {
        if (text == null) return "";
        String value = MusicRules.songTitle(text, artist == null ? "" : artist.trim());
        value = TITLE_TAG.matcher(value).replaceAll("");
        value = TITLE_FEAT.matcher(value).replaceFirst("");
        return TITLE_VIDEO.matcher(value).replaceFirst("").trim();
    }

    // Compiled once: compiling these per call (\\p{..} classes especially) dominated ranking CPU.
    private static final java.util.regex.Pattern TITLE_TAG = java.util.regex.Pattern.compile(
            "(?i)\\s*[\\[(](?:" + VIDEO + "|(?:ft\\.?|feat\\.?|featuring)\\s+[^)\\]]+)[)\\]]");
    private static final java.util.regex.Pattern TITLE_FEAT = java.util.regex.Pattern.compile(
            "(?i)\\s+[-–—]?\\s*\\b(?:ft\\.?|feat\\.?|featuring)\\s+.*$");
    private static final java.util.regex.Pattern TITLE_VIDEO = java.util.regex.Pattern.compile(
            "(?i)\\s+[-–—]\\s*" + VIDEO + "$");
    private static final java.util.regex.Pattern OWNER_SUFFIX = java.util.regex.Pattern.compile(
            "(?i)(?:\\s*[-–—]\\s*topic|\\s*vevo)$");
    private static final java.util.regex.Pattern MARKS = java.util.regex.Pattern.compile("\\p{M}");
    private static final java.util.regex.Pattern APOSTROPHES = java.util.regex.Pattern.compile("[’']");
    private static final java.util.regex.Pattern NON_WORD = java.util.regex.Pattern.compile("[^\\p{L}\\p{N}]+");

    private static final String UPLOAD_LABEL = "(?:(?:official )?(?:fan music |music |fan |live )?video|"
            + "(?:official )?audio(?: only| with (?:a )?picture)?|unreleased(?: song)?|"
            + "visuali[sz]er|(?:official )?lyric video|lyrics|hd|4k|explicit(?: video)?|uncensored|uncut|"
            + "clean(?: version| edit)?|radio(?: edit| version)|non[- ]explicit|censored|performed live|"
            + "live(?: (?:at|from|in|on|session|performance)\\b[^)\\]]*)?)";
    private static final java.util.regex.Pattern UPLOAD_SUFFIX = java.util.regex.Pattern.compile(
            "(?i)\\s*(?:[-–—]\\s*)?[\\[(]\\s*" + UPLOAD_LABEL + "\\s*[)\\]]\\s*$"
                    + "|(?i)\\s+(?:[-–—]\\s*)?" + UPLOAD_LABEL + "\\s*$");
    private static final java.util.regex.Pattern CREDIT = java.util.regex.Pattern.compile("\\s+[-–—]\\s+");

    static final class Upload {
        final String artist, title;
        final boolean live;

        Upload(String suppliedArtist, String suppliedTitle, String upload) {
            String owner = suppliedArtist == null ? "" : OWNER_SUFFIX.matcher(suppliedArtist.trim()).replaceFirst("").trim();
            String fallback = stripUpload(suppliedTitle);
            String raw = stripUpload(upload == null ? suppliedTitle : upload);
            String[] split = CREDIT.split(raw, 2);
            if (split.length == 2) {
                if (normalize(split[1]).equals(normalize(owner))) raw = split[0];
                else if (normalize(split[0]).equals(normalize(owner))
                        || normalize(split[1]).equals(normalize(fallback))
                        || normalize(fallback).equals(normalize(raw)) || owner.isEmpty()) {
                    owner = split[0].trim();
                    raw = split[1];
                }
            }
            artist = owner;
            title = title(raw.isEmpty() ? fallback : raw, artist);
            live = SongVideo.live(upload == null ? suppliedTitle : upload) || SongVideo.live(suppliedTitle);
        }
    }

    static String stripUpload(String value) {
        if (value == null) return "";
        value = value.trim();
        while (true) {
            String trimmed = UPLOAD_SUFFIX.matcher(value).replaceFirst("").trim();
            if (trimmed.equals(value)) return value;
            value = trimmed;
        }
    }

    static boolean matches(String artist, String title, String foundArtist, String foundTitle) {
        String owner = normalize(artist), song = normalize(title(title, artist));
        return !owner.isEmpty() && !song.isEmpty() && owner.equals(normalize(foundArtist))
                && song.equals(normalize(title(foundTitle, foundArtist)));
    }

    static String normalize(String value) {
        if (value == null) return "";
        String folded = Normalizer.normalize(value, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        folded = MARKS.matcher(folded).replaceAll("");
        folded = APOSTROPHES.matcher(folded).replaceAll("");
        return NON_WORD.matcher(folded).replaceAll(" ").trim();
    }
}
