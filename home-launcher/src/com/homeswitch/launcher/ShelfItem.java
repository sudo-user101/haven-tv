package com.homeswitch.launcher;

import com.homeswitch.ui.KindGlyph;

import org.json.JSONObject;

/** One piece of background content: artwork, title, optional muted preview, and what OK opens. */
final class ShelfItem {

    static final String PLEX = "plex", YOUTUBE = "youtube";

    String source, musicGenre, musicUploadTitle;
    int musicWeight, musicBand, musicSeconds;
    String musicVersion, musicVideoChannel, musicRecordingKey, musicArtistChannel;
    // Mode-specific listener evidence is attached in memory by MusicFeeds.
    boolean musicTrackVerified;
    MusicRadio.Track musicRadio;
    String musicSharedFrom;
    long musicDeezerArtist;
    boolean musicExplicit, musicExplicitUpload, musicVersionChecked;
    private boolean musicCleanUpload;
    volatile MixTracklist mixTracklist;
    volatile long mixFetched;
    YouTubeTileRules.Extra youtubeExtra;
    String youtubeSubject, youtubeDescription;
    boolean youtubeMusicChannel, youtubeMusicCategory;

    boolean youtubeMusicExtra() { return youtubeExtra != null && youtubeExtra.music(); }

    String youtubePillLabel() { return youtubeExtra == null ? null : youtubeExtra.label(youtubeSubject); }

    String feedbackProvider, feedbackContentId; // Original vote identity for playback from Settings.
    String facts, channelId, channelName, previewFallbackUrl, catalogueId;
    long previewFallbackStartMs;
    long views, published;
    int minutes, trailerYear;
    boolean modeUpload, musicDiscovered, plexTrailer, fromCatalogue;
    String modeInterest;   // interest that produced an area finder result
    int modePriority;      // verified streaming tiers; only used by in-memory mode feeds

    int runtimeMinutes() {
        return minutes > 0 ? minutes : runtimeFromFacts(facts);
    }

    // Existing shelf and genre caches may only have the formatted facts line.
    static int runtimeFromFacts(String facts) {
        if (facts == null) return 0;
        for (String field : facts.split(" · ")) {
            java.util.regex.Matcher match = RUNTIME.matcher(field);
            if (match.matches()) {
                int hours = match.group(1) == null ? 0 : Integer.parseInt(match.group(1));
                int minutes = match.group(2) == null ? 0 : Integer.parseInt(match.group(2));
                return hours * 60 + minutes;
            }
        }
        return 0;
    }

    private static final java.util.regex.Pattern RUNTIME =
            java.util.regex.Pattern.compile("(?:(\\d{1,4})h(?: |$))?(?:(\\d{1,4})m)?");

    static String runtimeLabel(int minutes) {
        if (minutes < 60) return minutes + "m";
        return minutes / 60 + "h" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + "m");
    }

    String facts() {
        if (facts != null) return facts;
        if (subtitle == null || !(KindGlyph.MOVIE.equals(kind()) || KindGlyph.TV.equals(kind()))) return null;
        String rating = null, year = null;
        for (String field : subtitle.split(" · ")) {
            if (field.startsWith("★ ")) rating = field;
            if (field.matches("[12][0-9]{3}")) year = field;
        }
        return rating == null ? year : year == null ? rating : rating + " · " + year;
    }

    static String facts(double rating, String date, int minutes, String day) {
        java.util.List<String> fields = new java.util.ArrayList<>();
        if (rating > 0) fields.add(String.format(java.util.Locale.US, "★ %.1f", rating));
        if (date != null && !date.equals("null") && date.length() >= 4) fields.add(date.substring(0, 4));
        if (minutes > 0) fields.add(runtimeLabel(minutes));
        if (day != null) return "New episodes " + day + "s";
        if (fields.isEmpty()) return null;
        return android.text.TextUtils.join(" · ", fields);
    }
    LookupTitle catalogueTitle() {
        if (PLEX.equals(source) || TrendingClient.MOVIES.equals(source) || TrendingClient.TV.equals(source)
                || TrendingClient.POPULAR.equals(source) || TrendingClient.SABC.equals(source))
            return LookupTitle.catalogue(title);
        if (catalogueId != null && trailerTitle == null) return LookupTitle.catalogue(title);
        return TrailerParent.lookup(trailerTitle == null ? title : trailerTitle);
    }

    int lookupYear(LookupTitle lookup) {
        int year = Credits.year(facts());
        // The promo's date and the premiere of its show can be years apart.
        if (TrendingClient.SABC.equals(source) || LookupTitle.laterSeason(trailerTitle)) return year;
        if (lookup.year > 0) return lookup.year;
        if (trailerYear > 0) return trailerYear;
        return year > 0 ? year : Credits.year(subtitle);
    }

    String title;
    String trailerTitle, trailerDescription;
    String subtitle;
    String imageUrl;
    String posterUrl;      // optional portrait artwork for saving
    String logoUrl;        // optional clear-logo image
    String previewUrl;     // direct video URL (Plex)
    long previewStartMs;
    String youtubeId;      // YouTube preview + open
    String openUri;        // deep link for OK
    String openPackage;
    String kind;           // movie / tv / podcast / video — set where known (Plex), otherwise guessed

    boolean music() { return "music".equals(source); }

    boolean mix() { return music() && MixRules.KIND.equals(kind); }

    String musicChannelLabel() {
        if (musicSharedFrom != null) return "Shared from " + musicSharedFrom;
        return musicVersion == null || SongVideo.FAN.equals(musicVersion)
                && MusicVideoSearch.officialIdentity(this) ? pillChannelName() : musicVersion + " · " + musicVideoChannel;
    }

    void checkMusicVersion(boolean searched) {
        musicVersionChecked = searched;
        musicCleanUpload = searched && !musicExplicitUpload && SongVideo.cleanUpload(musicUploadTitle, title);
    }

    String musicDisplayTitle(String title) {
        return title != null && musicCleanUpload ? title + " [Non Explicit]" : title;
    }

    private String creditTitle, creditArtist, creditUpload;
    private String[] displayCredit;

    private String[] displayCredit() {
        if (creditTitle != title || creditArtist != channelName || creditUpload != musicUploadTitle) {
            creditTitle = title;
            creditArtist = channelName;
            creditUpload = musicUploadTitle;
            displayCredit = music() && !mix() ? SongVideo.collaborationDisplay(title, channelName, musicUploadTitle) : null;
        }
        return displayCredit;
    }

    String songDisplayTitle() {
        String[] credit = displayCredit();
        return musicDisplayTitle(credit == null ? title : credit[0]);
    }

    String songDisplayArtist() {
        String[] credit = displayCredit();
        return credit == null ? pillChannelName() : credit[1];
    }

    String songAndArtist() {
        String label = songDisplayTitle();
        String artist = songDisplayArtist();
        return artist == null || artist.isEmpty() ? label : label + " · " + artist;
    }

    boolean youtubeCreator() {
        return music() || YOUTUBE.equals(source) || TrendingClient.YOUTUBE.equals(source)
                || TrendingClient.CREATORS.equals(source) || TrendingClient.TOP15.equals(source);
    }

    String pillChannelName() {
        if (channelName != null && !channelName.isEmpty()) return channelName;
        if (subtitle == null || !youtubeCreator()) return null;
        // Older shelf caches only stored the channel in the subtitle.
        String[] fields = subtitle.split(" · ");
        if (TrendingClient.CREATORS.equals(source) && fields.length == 1) return subtitle;
        if (YOUTUBE.equals(source) && fields.length > 1) return fields[0];
        if (fields.length > 1 && (fields[0].equals("Trending on YouTube") || fields[0].endsWith(" this week")))
            return fields[1];
        return null;
    }

    /** Movie, TV show, podcast, or just a video: shown as an icon in the profile circle once a preview plays. */
    String kind() {
        if (kind != null && !(KindGlyph.VIDEO.equals(kind) && TrendingClient.TRAILERS.equals(source))) return kind;
        if (youtubeCreator()) return KindGlyph.VIDEO;
        String t = ((title == null ? "" : title) + " " + (subtitle == null ? "" : subtitle)).toLowerCase(java.util.Locale.ROOT);
        if (t.contains("podcast")) return KindGlyph.PODCAST;
        if (TrendingClient.SABC.equals(source) || TrendingClient.TV.equals(source) || t.contains("popular show")
                || t.contains("trending show") || t.contains("popular now") || t.matches(".*\\b(season|series|episode|s\\d+\\s?e\\d+)\\b.*"))
            return KindGlyph.TV;
        if (trailerTitle != null || TrendingClient.TRAILERS.equals(source) || TrendingClient.MOVIES.equals(source) || t.contains("movie") || t.contains("trailer") || t.contains("film"))
            return KindGlyph.MOVIE;
        return KindGlyph.VIDEO;
    }

    JSONObject toJson() throws org.json.JSONException {
        JSONObject o = new JSONObject();
        o.put("youtubeMusicChannel", youtubeMusicChannel);
        o.put("youtubeMusicCategory", youtubeMusicCategory);
        o.put("youtubeDescription", youtubeDescription);
        o.put("source", source); o.put("musicGenre", musicGenre); o.put("title", title); o.put("subtitle", subtitle);
        o.put("musicUploadTitle", musicUploadTitle);
        o.put("catalogueId", catalogueId);
        o.put("plexTrailer", plexTrailer);
        o.put("modeInterest", modeInterest);
        o.put("modeUpload", modeUpload);
        o.put("modePriority", modePriority);
        o.put("musicWeight", musicWeight);
        o.put("musicDiscovered", musicDiscovered);
        o.put("musicArtistChannel", musicArtistChannel);
        o.put("musicVersion", musicVersion); o.put("musicVideoChannel", musicVideoChannel);
        o.put("musicRecordingKey", musicRecordingKey);
        if (musicExplicit) o.put("musicExplicit", true);
        if (musicExplicitUpload) o.put("musicExplicitUpload", true);
        if (musicVersionChecked) o.put("musicVersionChecked", true);
        if (musicSeconds > 0) o.put("musicSeconds", musicSeconds);
        if (musicDeezerArtist > 0) o.put("musicDeezerArtist", musicDeezerArtist);
        if (musicTrackVerified) o.put("musicTrackVerified", true);
        if (musicBand > 0) o.put("musicBand", musicBand);
        o.put("imageUrl", imageUrl); o.put("posterUrl", posterUrl); o.put("logoUrl", logoUrl); o.put("previewUrl", previewUrl);
        o.put("previewStartMs", previewStartMs); o.put("youtubeId", youtubeId);
        o.put("openUri", openUri); o.put("openPackage", openPackage); o.put("kind", kind);
        o.put("previewFallbackUrl", previewFallbackUrl); o.put("previewFallbackStartMs", previewFallbackStartMs);
        if (trailerYear > 0) o.put("trailerYear", trailerYear);
        o.put("trailerTitle", trailerTitle); o.put("trailerDescription", trailerDescription);
        o.put("facts", facts); o.put("minutes", minutes); o.put("channelId", channelId);
        o.put("channelName", channelName); o.put("views", views); o.put("published", published);
        return o;
    }

    static ShelfItem fromJson(JSONObject o) {
        ShelfItem i = new ShelfItem();
        i.source = o.optString("source", null);
        i.musicGenre = o.optString("musicGenre", null);
        i.musicUploadTitle = o.optString("musicUploadTitle", null);
        i.musicExplicit = o.optBoolean("musicExplicit");
        i.musicExplicitUpload = o.optBoolean("musicExplicitUpload");
        i.catalogueId = Credits.character(o, "catalogueId");
        i.plexTrailer = o.optBoolean("plexTrailer") || o.has("previewFallbackUrl");
        i.modeInterest = Credits.character(o, "modeInterest");
        i.modeUpload = o.optBoolean("modeUpload");
        i.modePriority = o.optInt("modePriority");
        i.musicWeight = o.optInt("musicWeight");
        i.musicDiscovered = o.optBoolean("musicDiscovered");
        i.musicArtistChannel = o.optString("musicArtistChannel", null);
        i.musicVersion = o.optString("musicVersion", null);
        i.musicVideoChannel = o.optString("musicVideoChannel", null);
        i.musicRecordingKey = o.optString("musicRecordingKey", null);
        i.musicSeconds = o.optInt("musicSeconds");
        i.musicDeezerArtist = o.optLong("musicDeezerArtist");
        i.musicTrackVerified = o.optBoolean("musicTrackVerified");
        i.musicBand = o.optInt("musicBand");
        i.title = o.optString("title", "");
        i.checkMusicVersion(o.optBoolean("musicVersionChecked"));
        i.youtubeMusicChannel = o.optBoolean("youtubeMusicChannel");
        i.youtubeMusicCategory = o.optBoolean("youtubeMusicCategory");
        i.youtubeDescription = o.optString("youtubeDescription", null);
        i.subtitle = o.optString("subtitle", "");
        i.imageUrl = o.optString("imageUrl", null);
        i.posterUrl = o.isNull("posterUrl") ? null : o.optString("posterUrl", null);
        i.logoUrl = o.isNull("logoUrl") ? null : o.optString("logoUrl", null);
        i.previewUrl = o.isNull("previewUrl") ? null : o.optString("previewUrl", null);
        i.previewStartMs = o.optLong("previewStartMs", 0);
        i.youtubeId = o.isNull("youtubeId") ? null : o.optString("youtubeId", null);
        i.openUri = o.isNull("openUri") ? null : o.optString("openUri", null);
        i.openPackage = o.isNull("openPackage") ? null : o.optString("openPackage", null);
        i.kind = o.isNull("kind") ? null : o.optString("kind", null);
        i.minutes = o.optInt("minutes");
        i.trailerYear = o.optInt("trailerYear");
        i.trailerTitle = Credits.character(o, "trailerTitle");
        if ("prov".equals(i.source) && i.subtitle.startsWith("On ")) {
            int separator = i.subtitle.indexOf(" · ");
            if (separator >= 0) i.subtitle = (i.trailerTitle == null ? "YouTube" : "Trailer") + i.subtitle.substring(separator);
        }
        i.trailerDescription = Credits.character(o, "trailerDescription");
        i.facts = o.optString("facts", null);
        i.previewFallbackUrl = o.optString("previewFallbackUrl", null);
        i.previewFallbackStartMs = o.optLong("previewFallbackStartMs");
        i.channelId = o.optString("channelId", null);
        i.channelName = o.optString("channelName", null);
        i.views = o.optLong("views");
        i.published = o.optLong("published");
        return i;
    }
}
