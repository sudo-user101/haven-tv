package com.homeswitch.launcher;

import java.util.Locale;
import java.util.regex.Pattern;

final class YouTubeTileRules {
    static final String PACKAGE = "com.google.android.youtube.tv";
    static final int UP_NEXT_WINDOW = 50;

    enum Extra {
        MUSIC_VIDEO("Behind the scenes"), ALBUM("Album trailer"), MOMENT("Iconic moment"),
        INTERVIEW("Interview"), DOCUMENTARY("Documentary"), FILM("Behind the scenes");

        final String label;

        Extra(String label) { this.label = label; }

        boolean music() { return this != FILM; }

        String label(String subject) { return label + " · " + subject; }
    }

    private static final Pattern MAKING = Pattern.compile("\\b(?:behind the scenes|making of|bts)\\b");
    private static final Pattern FILM_MAKING = Pattern.compile("\\b(?:behind the scenes|making of|featurette|set visit)\\b");
    private static final Pattern VIDEO = Pattern.compile("\\b(?:music video|official video|video shoot|mv)\\b");
    private static final Pattern NON_VIDEO_BTS = Pattern.compile("\\b(?:tour|concert|rehearsal|vlog|documentary|album recording)\\b");
    private static final Pattern ALBUM = Pattern.compile("\\b(?:visual album trailer|album trailer|ep trailer)\\b");
    private static final Pattern RELEASE = Pattern.compile("\\b(?:album|ep)\\b");
    private static final Pattern NAMED_RELEASE = Pattern.compile("(?i)[\"“'][^\"”']{2,}[\"”']|(?:[|:–—-]\\s*[^|:–—-]+[|:–—-])");
    private static final Pattern PROMO = Pattern.compile("\\b(?:out now|pre save|pre order|coming soon|announcement|sneak peek)\\b");
    private static final Pattern AWARD = Pattern.compile("\\b(?:grammys?|grammy awards|bet awards|vmas?|video music awards|amas|american music awards|brits|brit awards)\\b");
    private static final Pattern MOMENT = Pattern.compile("\\b(?:accepts?|acceptance|speech|wins?|presents?|honors?|honours?|tribute|performs?|performances?|moments?|red carpet)\\b");
    private static final Pattern INTERVIEW = Pattern.compile("\\b(?:interview|talks?|speaks?|breaks down|explains?|responds?|reacts?|reveals?|actually me|10 essentials|lie detector|hot ones|verified|appearance|with the breakfast club)\\b");
    private static final Pattern DOCUMENTARY = Pattern.compile("\\b(?:documentary (?:clip|excerpt|scene)|(?:clip|excerpt|scene) from (?:the )?documentary)\\b");
    private static final Pattern SONG = Pattern.compile("\\b(?:fan (?:video|edit|made)|unreleased|visuali[sz]er|lyric video|official audio|audio only|music video|live performance)\\b");
    private static final Pattern MUSIC_CONTEXT = Pattern.compile("\\b(?:music video|album trailer|ep trailer|visual album|official audio|lyrics|visuali[sz]er|music documentary)\\b");
    private static final Pattern SONG_NAME = Pattern.compile("\\s+[-–—]\\s+");

    static Extra musicExtra(String title, String description, String artist, boolean verified, boolean artistOrLabel) {
        if (!verified || artist == null || title == null) return null;
        String text = normalize(title);
        if (!artistOrLabel && !mentions(title, artist)) return null;
        if (MAKING.matcher(text).find() && (VIDEO.matcher(text).find()
                || artistOrLabel && !NON_VIDEO_BTS.matcher(text).find()
                && SONG_NAME.matcher(title).find() && !PROMO.matcher(text).find()))
            return Extra.MUSIC_VIDEO;
        if (ALBUM.matcher(text).find()) return Extra.ALBUM;
        if (!text.contains("official trailer")) return null;
        String details = normalize(description);
        if (RELEASE.matcher(text).find() && (SONG_NAME.matcher(title).find() || NAMED_RELEASE.matcher(title).find())
                || RELEASE.matcher(details).find() && NAMED_RELEASE.matcher(title).find()) return Extra.ALBUM;
        return null;
    }

    static Extra artistMoment(String title, int seconds, String artist, boolean verified, boolean award,
                              boolean interview, boolean documentary) {
        if (!verified || !within(seconds, 25) || !mentions(title, artist)) return null;
        String text = normalize(title);
        if (award && AWARD.matcher(text).find() && MOMENT.matcher(text).find()) return Extra.MOMENT;
        if (interview && INTERVIEW.matcher(text).find()) return Extra.INTERVIEW;
        return documentary && DOCUMENTARY.matcher(text).find() ? Extra.DOCUMENTARY : null;
    }

    static boolean filmExtra(String title, int seconds, String film, boolean savedOrLiked, boolean official) {
        if (!savedOrLiked || !official || !within(seconds, 20) || !mentions(title, film)) return false;
        String text = normalize(title), name = normalize(film);
        if (name.length() <= 3 && !text.startsWith(name + " ")
                && !text.startsWith("the making of " + name + " ") && !text.equals("the making of " + name)
                && !text.startsWith("making of " + name + " ") && !text.equals("making of " + name)) return false;
        return FILM_MAKING.matcher(text).find() && !MUSIC_CONTEXT.matcher(text).find();
    }

    static boolean filmCue(String title) { return FILM_MAKING.matcher(normalize(title)).find(); }

    static boolean musicUpload(String title, String description, String channel, boolean musicChannel, boolean musicCategory) {
        if (title == null) return false;
        String text = normalize(title);
        if (musicChannel || musicCategory || SongVideo.isTopic(channel) || MUSIC_CONTEXT.matcher(text).find()
                || SONG.matcher(text).find() || ALBUM.matcher(text).find()
                || AWARD.matcher(text).find() && MOMENT.matcher(text).find()) return true;
        return SongVideo.officialTier(title) != null || Discovery.musicType(title, channel) == Discovery.MusicType.PERFORMANCE
                || !text.contains("live stream") && MusicRules.musicUpload(title, description);
    }

    static boolean mentions(String title, String subject) {
        String name = normalize(subject);
        return !name.isEmpty() && (" " + normalize(title) + " ").contains(" " + name + " ");
    }

    static boolean within(int seconds, int minutes) { return seconds >= 60 && seconds <= minutes * 60; }

    static String normalize(String title) {
        return SongMatch.normalize(title).toLowerCase(Locale.ROOT);
    }

    static int musicLimit(int total) { return total * 15 / 100; }

    static boolean nextMusicAllowed(String recent) {
        int keep = Math.min(recent.length(), UP_NEXT_WINDOW - 1);
        int music = 0;
        for (int i = recent.length() - keep; i < recent.length(); i++) if (recent.charAt(i) == '1') music++;
        return music < musicLimit(keep + 1);
    }

    static String nextPick(String recent, boolean music) {
        int keep = Math.min(recent.length(), UP_NEXT_WINDOW - 1);
        return recent.substring(recent.length() - keep) + (music ? '1' : '0');
    }
}
