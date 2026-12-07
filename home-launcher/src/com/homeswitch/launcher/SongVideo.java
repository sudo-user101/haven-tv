package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Classifies search results for a single recording. Watch-page checks are done by the caller. */
final class SongVideo {
    static final String FAN = "Fan video", UNRELEASED = "Unreleased";
    private static final Pattern ALTERED = Pattern.compile(
            "\\b(?:sped(?:\\s+up)?|speed\\s+up|slowed(?:\\s+down)?|8d|nightcore|loops?|looped)\\b");
    private static final Pattern FAN_EXCLUDED = Pattern.compile(
            "\\b(?:reverb|karaoke|covers?|reactions?|(?:1|one)\\s*(?:hours?|hr|h))\\b");
    private static final Pattern SPAM = Pattern.compile(
            "\\b(?:re\\s*uploads?|music\\s+(?:archive|dump)|leak\\s+(?:hub|archive)|stolen content|spam)\\b");
    private static final Pattern BRACKETS = Pattern.compile("\\([^)]*\\)|\\[[^\\]]*\\]|\\{[^}]*\\}");
    private static final Pattern UNRELEASED_MARKER = Pattern.compile("(?i)\\bunreleased\\b");

    private static final Pattern PROMO = Pattern.compile(
            "\\b(?:trailers?|teasers?|announcements?|behind the scenes|making of|interviews?|"
                    + "documentar(?:y|ies)|out now|acceptance speech|"
                    + "(?:accepts?|wins?|performs?) .*\\b(?:grammys?|bet awards|vmas?|amas|brit awards|brits))\\b");
    private static final Pattern ALBUM_STREAM = Pattern.compile("\\b(?:full album|album stream|compilations?)\\b");
    private static final Pattern MULTI_TRACK = Pattern.compile(
            "\\b(?:(?:1|one) hours?|hours? of|playlists?|megamix|mix)\\b");
    private static final Pattern AUDIO_LABEL = Pattern.compile(
            "(?i)(?:[\\[(]\\s*audio\\s*[\\])]|[-–—]\\s*audio\\s*$)");
    private static final Pattern CONCERT_LABEL = Pattern.compile("(?i)(?:[\\[(]\\s*|[-–—]\\s*)concert\\b");
    // Owner: explicit songs are wanted as released, so censored edits are a last resort, never preferred.
    private static final Pattern CENSORED = Pattern.compile(
            "\\b(?:clean(?:\\s+(?:version|edit))?|censored|radio\\s+(?:edit|version)|no\\s+swearing|kidz?\\s+bop)\\b");
    private static final Pattern UNCENSORED = Pattern.compile("\\b(?:explicit|uncensored|uncut|dirty version|dirty edit)\\b");
    private static final Pattern NON_EXPLICIT = Pattern.compile("\\b(?:non explicit|not explicit|no explicit)\\b");

    static boolean explicitUpload(String title) {
        String normalized = SongMatch.normalize(title);
        return UNCENSORED.matcher(normalized).find() && !NON_EXPLICIT.matcher(normalized).find()
                && !CENSORED.matcher(normalized).find();
    }

    private static final Pattern CLEAN_EDITION = Pattern.compile(
            "\\b(?:clean(?: (?:version|edit))?|censored|radio (?:edit|version)|non explicit|no swearing|edited version)\\b");
    private static final Pattern CLEAN_SUFFIX = Pattern.compile(
            "(?i)(?:[\\[(]\\s*(?:clean|censored)\\s*[\\])]|[-–—]\\s*(?:clean|censored)\\s*$)");

    static boolean cleanUpload(String upload, String recordingTitle) {
        if (upload == null) return false;
        String title = SongMatch.normalize(upload), recording = SongMatch.normalize(recordingTitle);
        if (title.equals(recording)) return false;
        if (NON_EXPLICIT.matcher(title).find()) return !NON_EXPLICIT.matcher(recording).find();
        if (UNCENSORED.matcher(title).find()) return false;
        boolean labeled = title.contains("clean version") || title.contains("clean edit") || title.contains("radio edit")
                || title.contains("radio version") || title.contains("no swearing") || title.contains("edited version");
        return (labeled || CLEAN_SUFFIX.matcher(upload).find())
                && !CLEAN_EDITION.matcher(recording).find();
    }

    static final int MAX_SECONDS = 600;

    // Order = preference. Fan uploads are the last resort: they can be 144p re-uploads (seen 2026-11-20: a 144p
    // "Post To Be" re-upload played instead of Omarion's own), while official audio is always clean.
    enum Tier { VIDEO, VISUALIZER, AUDIO, FAN, LIVE }

    static boolean trackTitle(String uploadTitle) {
        String title = SongMatch.normalize(uploadTitle);
        return !title.isEmpty() && !PROMO.matcher(title).find() && !ALBUM_STREAM.matcher(title).find()
                && !MULTI_TRACK.matcher(title).find();
    }

    static boolean track(String title, int seconds) {
        return seconds > 0 && seconds <= MAX_SECONDS && trackTitle(title);
    }

    static boolean mixTitle(String uploadTitle, int seconds) {
        String title = SongMatch.normalize(uploadTitle);
        return !PROMO.matcher(title).find() && !ALBUM_STREAM.matcher(title).find()
                && MixRules.mixTitle(uploadTitle, seconds);
    }

    static final class LiveCadence {
        private static final int STUDIO_BETWEEN_LIVE = 5;
        private int studioSongs;

        boolean due() { return studioSongs >= STUDIO_BETWEEN_LIVE; }

        void started(boolean live) {
            studioSongs = live ? 0 : Math.min(STUDIO_BETWEEN_LIVE, studioSongs + 1);
        }

        void reset() { studioSongs = 0; }
    }

    static final class Match {
        final AreaFinder.Video video;
        final Tier tier;

        Match(AreaFinder.Video video, Tier tier) {
            this.video = video;
            this.tier = tier;
        }
    }

    static List<Match> rank(List<AreaFinder.Video> videos, String artist, String title, String officialChannel,
                            int songSeconds) {
        if (songSeconds <= 0) for (AreaFinder.Video video : videos) {
            if (topic(video, artist) && SongMatch.matches(artist, title, artist, video.title)
                    && track(video.title, video.duration) && !video.ageRestricted) {
                songSeconds = video.duration;
                break;
            }
        }
        List<Match> selected = new ArrayList<>();
        for (AreaFinder.Video video : videos) {
            boolean official = official(video, artist, officialChannel);
            boolean topic = topic(video, artist);
            if (isTopic(video.channel) && !topic) continue;
            if (!MusicRules.videoId(video.id) || video.ageRestricted || !trackTitle(video.title)
                    || video.duration > MAX_SECONDS || !matches(video.title, artist, title, official || topic)) continue;
            Tier tier;
            if (topic) tier = !live(video.title) && SongMatch.matches(artist, title, artist, video.title)
                    ? Tier.AUDIO : null;
            else if (official) {
                tier = officialTier(video.title);
                // An official upload with no label is the song itself (many SA artists never write "Official Video").
                if (tier == null && trackTitle(video.title)) tier = Tier.VIDEO;
            }
            else tier = fan(video, artist, title, songSeconds) ? Tier.FAN : null;
            if (tier != null) selected.add(new Match(video, tier));
        }
        final String wanted = SongMatch.normalize(title);
        Collections.sort(selected, new Comparator<Match>() {
            @Override public int compare(Match a, Match b) {
                int edit = Boolean.compare(censored(a.video.title, wanted), censored(b.video.title, wanted));
                return edit != 0 ? edit : a.tier.compareTo(b.tier);
            }
        });
        return selected;
    }

    /** A censored edit, unless that edit is the song that was asked for. */
    static boolean censored(String uploadTitle, String wantedTitle) {
        String upload = SongMatch.normalize(uploadTitle);
        return CENSORED.matcher(upload).find() && !CENSORED.matcher(wantedTitle == null ? "" : wantedTitle).find();
    }

    static String title(String title, String artist) {
        return SongMatch.title(title, artist).replaceFirst(
                "(?i)\\s*(?:[\\[({]|[-–—]\\s*)(?:official\\s+)?(?:live(?:\\s+.*)?|visuali[sz]er|lyric video|audio)[\\])}]?\\s*$",
                "").replaceFirst("(?i)\\s+[–—-]?\\s*(?:official (?:music )?video|official audio|music video|visuali[sz]er|lyric video)$",
                        "").trim();
    }

    static boolean isTopic(String channel) {
        return channel != null && channel.matches("(?i).*\\s*[-–—]\\s*topic$");
    }

    static Tier officialTier(String uploadTitle) {
        String title = SongMatch.normalize(uploadTitle);
        if (!trackTitle(uploadTitle) || ALTERED.matcher(title).find() || FAN_EXCLUDED.matcher(title).find()) return null;
        if (word(title, "official audio") || word(title, "audio only") || word(title, "audio with picture")
                || AUDIO_LABEL.matcher(uploadTitle).find()) return live(uploadTitle) ? null : Tier.AUDIO;
        if (live(uploadTitle)) return Tier.LIVE;
        if (word(title, "music video") || word(title, "official video")) return Tier.VIDEO;
        if (word(title, "visualizer") || word(title, "visualiser") || word(title, "lyric video")
                || word(title, "lyrics")) return Tier.VISUALIZER;
        return null;
    }

    static boolean live(String uploadTitle) {
        String title = SongMatch.normalize(uploadTitle);
        return uploadTitle != null && (MusicRules.liveRecording(uploadTitle) || word(title, "live performance")
                || word(title, "performed live") || word(title, "official live video") || word(title, "full concert")
                || CONCERT_LABEL.matcher(uploadTitle).find());
    }

    static String knownOfficialChannel(String artist) {
        return "migos".equals(MusicRules.artistKey(artist)) ? "UC9YcTIQuhwgoOQqYMKYqW9A" : null;
    }

    static boolean official(AreaFinder.Video video, String artist, String channel) {
        String known = knownOfficialChannel(artist);
        if (known != null && known.equals(video.channelId)) return true;
        if (channel != null && channel.equals(video.channelId)) return true;
        String name = video.channel.replaceFirst("(?i)\\s*vevo$", "");
        boolean trusted = video.artist || video.verified || !name.equals(video.channel);
        if (!trusted) return false;
        String key = MusicRules.artistKey(name);
        // The song's own artist, or any artist credited on the upload (collaborations are often posted on a
        // co-artist's channel: "Piano City, Kelvin Momo & Thatohatsi - Amalanga (ft. Major League DJz)").
        return MusicRules.artistKey(artist).equals(key) || credited(video.title).contains(key)
                || video.artist && ChannelSearch.nameMatch(artist, name) == 80;
    }

    static java.util.Set<String> credited(String uploadTitle) {
        java.util.Set<String> keys = new java.util.HashSet<>();
        if (uploadTitle == null) return keys;
        String head = uploadTitle.split("\\s+[-–—]\\s+", 2)[0];
        java.util.regex.Matcher feat = java.util.regex.Pattern.compile("(?i)\\b(?:ft|feat|featuring)\\.?\\s+([^)\\]]+)").matcher(uploadTitle);
        StringBuilder names = new StringBuilder(head);
        while (feat.find()) names.append(',').append(feat.group(1));
        for (String part : names.toString().split("(?i)\\s*(?:,|&|\\band\\b|\\bx\\b)\\s*")) {
            String key = MusicRules.artistKey(part.trim());
            if (!key.isEmpty()) keys.add(key);
        }
        return keys;
    }

    private static boolean topic(AreaFinder.Video video, String artist) {
        String name = video.channel.replaceFirst("(?i)\\s*[-–—]\\s*topic$", "");
        return !name.equals(video.channel) && MusicRules.artistKey(artist).equals(MusicRules.artistKey(name));
    }

    static boolean savedIdentity(String upload, String uploader, String artist, String title,
                                 boolean knownOfficialChannel) {
        if (upload == null || artist == null || title == null) return false;
        String channel = uploader == null ? "" : MusicRules.artistKey(uploader.replaceFirst(
                "(?i)(?:\\s*[-–—]\\s*topic|vevo)$", ""));
        boolean verified = knownOfficialChannel || !channel.isEmpty() && channel.equals(MusicRules.artistKey(artist));
        return matches(upload, artist, title, verified);
    }

    private static final Pattern CREDIT_SEPARATOR = Pattern.compile("\\s+[-–—|:]\\s+");
    private static final Pattern CREDIT_JOIN = Pattern.compile("(?i)\\s*(?:,|&|\\+|\\band\\b|\\bx\\b)\\s*");

    private static boolean matches(String upload, String artist, String title, boolean trustedChannel) {
        String wanted = SongMatch.normalize(SongMatch.title(SongMatch.stripUpload(title), artist));
        String creditedUpload = SongMatch.stripUpload(upload);
        if (wanted.isEmpty() || MusicRules.artistKey(artist).isEmpty()) return false;
        if (trustedChannel && wanted.equals(SongMatch.normalize(SongMatch.title(creditedUpload, "")))) return true;
        String[] parts = CREDIT_SEPARATOR.split(creditedUpload, 2);
        if (parts.length == 2) {
            return creditMatches(parts[0], artist) && sameUploadTitle(parts[1], wanted)
                    || creditMatches(parts[1], artist) && sameUploadTitle(parts[0], wanted);
        }
        // Some uploads omit the separator between the artist and song.
        String owner = SongMatch.normalize(artist);
        String normalized = SongMatch.normalize(SongMatch.title(creditedUpload, ""));
        return normalized.equals(owner + " " + wanted);
    }

    private static boolean sameUploadTitle(String candidate, String wanted) {
        return wanted.equals(SongMatch.normalize(SongMatch.title(SongMatch.stripUpload(candidate), "")));
    }

    private static final Pattern PIPE_PROMO = Pattern.compile(
            "(?i)^(.+?)\\s+[-–—]\\s+(.+?)\\s*[\\[(]\\s*official\\s+(?:music\\s+)?video\\s*[\\])]\\s*\\|.+$");

    static String[] collaborationDisplay(String title, String artist, String upload) {
        if (title == null || artist == null) return null;
        String source = upload == null ? title : upload;
        Matcher promo = PIPE_PROMO.matcher(source.trim());
        if (promo.matches() && (SongMatch.normalize(title).equals(SongMatch.normalize(source))
                || sameUploadTitle(title, SongMatch.normalize(SongMatch.title(promo.group(2), "")))))
            return new String[]{promo.group(2).trim(), promo.group(1).trim()};
        String displayArtist = "kamo mphelaxx".equals(MusicRules.artistKey(artist)) ? "Kamo Mphela" : artist;
        String raw = SongMatch.stripUpload(upload == null ? title : upload);
        String[] parts = CREDIT_SEPARATOR.split(raw, 2);
        if (parts.length != 2 || CREDIT_JOIN.split(parts[0]).length < 2
                || !creditMatches(parts[0], displayArtist)) return null;
        String wanted = SongMatch.normalize(SongMatch.title(SongMatch.stripUpload(title), displayArtist));
        if (!sameUploadTitle(parts[1], wanted) && !sameUploadTitle(raw, wanted)) return null;
        return new String[]{parts[1], parts[0]};
    }

    private static boolean creditMatches(String credit, String artist) {
        String owner = MusicRules.artistKey(artist);
        if (owner.equals(MusicRules.artistKey(credit))) return true;
        for (String name : CREDIT_JOIN.split(credit))
            if (owner.equals(MusicRules.artistKey(name))) return true;
        return false;
    }

    static boolean fan(AreaFinder.Video video, String artist, String title, int songSeconds) {
        String upload = SongMatch.normalize(video.title);
        return MusicRules.videoId(video.id) && !video.ageRestricted && video.views >= 5000
                && track(video.title, video.duration) && !live(video.title)
                && songSeconds > 0 && 20L * Math.abs((long) video.duration - songSeconds) <= 3L * songSeconds
                && matches(video.title, artist, title, false) && !ALTERED.matcher(upload).find()
                && !FAN_EXCLUDED.matcher(upload).find() && !word(upload, "audio only")
                && !word(upload, "official audio") && !word(upload, "audio with picture")
                && !AUDIO_LABEL.matcher(video.title).find()
                && (!word(upload, "remix") || word(SongMatch.normalize(title), "remix"))
                && !SPAM.matcher(SongMatch.normalize(video.channel)).find() && !video.channel.trim().isEmpty();
    }

    static String unreleasedTitle(AreaFinder.Video video, String artist) {
        String upload = SongMatch.normalize(video.title);
        if (!track(video.title, video.duration) || !word(upload, SongMatch.normalize(artist)) || !word(upload, "unreleased")
                || word(upload, "leak") || word(upload, "leaks") || word(upload, "leaked")
                || word(upload, "snippet") || word(upload, "snippets")
                || ALTERED.matcher(upload).find() || word(upload, "remix") || word(upload, "ai")
                || FAN_EXCLUDED.matcher(upload).find() || video.ageRestricted || video.views < 5000
                || video.duration < 90 || video.duration > 390 || video.channel.trim().isEmpty()
                || SPAM.matcher(SongMatch.normalize(video.channel)).find()) return null;
        String title = UNRELEASED_MARKER.matcher(BRACKETS.matcher(video.title).replaceAll(" ")).replaceAll(" ");
        String credit = Pattern.quote(artist);
        title = title.trim().replaceFirst("(?i)^" + credit + "(?:\\s+|[-–—:|]+)", "")
                .replaceFirst("(?i)(?:\\s+by)?[-–—:|\\s]+" + credit + "$", "")
                .replaceAll("^[-–—:|\\s]+|[-–—:|\\s]+$", "");
        String key = SongMatch.normalize(title);
        return key.isEmpty() || key.equals(SongMatch.normalize(artist)) ? null : title;
    }

    static String recordingKey(String artist, String title) {
        return MusicRules.knownRecording(title, artist, null, null).key;
    }

    static boolean channelPhase(long position) {
        long phase = position % 30_000;
        return phase >= 5_000 && phase < 11_000;
    }

    private static boolean word(String source, String phrase) {
        return !phrase.isEmpty() && (" " + source + " ").contains(" " + phrase + " ");
    }
}
