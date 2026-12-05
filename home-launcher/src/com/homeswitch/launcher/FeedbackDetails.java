package com.homeswitch.launcher;

import android.content.Context;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class FeedbackDetails {
    private FeedbackDetails() {}

    static String title(HistoryDb.FeedbackCard card) {
        return card.vote.kind == FeedbackCards.Kind.SONGS
                ? SongDetails.heading(card.item.channelName, card.item.title, false) : card.item.title;
    }

    static String artwork(HistoryDb.FeedbackCard card) {
        switch (card.vote.kind) {
            case SONGS: return null;
            case FILMS: return card.item.posterUrl;
            default: return card.item.imageUrl != null ? card.item.imageUrl : thumbnail(card.item.youtubeId);
        }
    }

    static String songArtwork(Context context, ShelfItem item) {
        String cover = MusicArtwork.lookup(context, item);
        return cover == null && !TextUtils.isEmpty(item.channelName)
                ? MusicArtwork.artistPortrait(context, item.channelName) : cover;
    }

    static String facts(HistoryDb.FeedbackCard card, Credits.Details film) {
        ShelfItem item = card.item;
        if (card.vote.kind == FeedbackCards.Kind.VIDEOS) return item.pillChannelName();
        if (card.vote.kind == FeedbackCards.Kind.SONGS) return item.musicGenre;
        List<String> fields = new ArrayList<>();
        MetadataConsensus.Result consensus = film == null ? null : film.consensus;
        int year = consensus != null && consensus.year > 0 ? consensus.year
                : film != null && film.startYear > 0 ? film.startYear : item.lookupYear(item.catalogueTitle());
        if (year > 0) fields.add(Integer.toString(year));
        String genre = consensus != null && consensus.genres != null ? consensus.genres
                : film != null && film.genre != null ? film.genre : item.musicGenre;
        if (genre != null) fields.add(genre);
        String rating = consensus == null ? null : consensus.rating;
        if (rating == null && film != null && film.rating > 0)
            rating = String.format(Locale.US, "★ %.1f", film.rating);
        if (rating == null && item.facts() != null) {
            for (String field : item.facts().split(" · ")) if (field.startsWith("★ ")) rating = field;
        }
        if (rating != null) fields.add(rating);
        return TextUtils.join(" · ", fields);
    }

    static String songInfo(SongDetails song) {
        if (song == null) return "";
        List<String> fields = new ArrayList<>();
        add(fields, "Release type", song.releaseType.display);
        add(fields, "Release", song.releaseTitle);
        add(fields, "Label", song.label);
        if (song.year > 0) add(fields, "Year", Integer.toString(song.year));
        add(fields, "Genre", song.genre);
        return TextUtils.join("\n", fields);
    }

    static String filmInfo(HistoryDb.FeedbackCard card, Credits.Details film) {
        List<String> fields = new ArrayList<>();
        add(fields, null, facts(card, film));
        if (film != null) {
            if (film.minutes > 0) add(fields, null, ShelfItem.runtimeLabel(film.minutes));
            if (film.tomatoes >= 0) add(fields, "Rotten Tomatoes", film.tomatoes + "%");
            add(fields, null, film.availability);
            add(fields, null, film.overview);
            List<String> names = new ArrayList<>();
            for (Credits.Person person : film.cast) names.add(person.name);
            add(fields, Credits.ACTOR, TextUtils.join(", ", names));
            for (Credits.Person person : film.crew) add(fields, person.role, person.name);
        }
        return TextUtils.join("\n", fields);
    }

    private static void add(List<String> fields, String label, String value) {
        if (!TextUtils.isEmpty(value)) fields.add(label == null ? value : label + " · " + value);
    }

    static String thumbnail(String youtubeId) {
        return MusicRules.videoId(youtubeId) ? "https://i.ytimg.com/vi/" + youtubeId + "/hqdefault.jpg" : null;
    }

    private static boolean savedSongMatches(ShelfItem item, SongMatch.Upload wanted) {
        String uploader = item.musicVideoChannel;
        String official = SongVideo.knownOfficialChannel(wanted.artist);
        return SongVideo.savedIdentity(item.musicUploadTitle, uploader, wanted.artist, wanted.title,
                official != null && official.equals(item.channelId));
    }

    static ShelfItem playable(Context context, HistoryDb.FeedbackCard card, String profile, String mode,
                              java.util.Set<String> excluded) {
        ShelfItem item;
        try { item = ShelfItem.fromJson(card.item.toJson()); }
        catch (org.json.JSONException e) { return null; }
        Feeds feeds = Feeds.get(context);
        if (item.music()) {
            ModeTastes tastes = ModePrefs.tastes(context, profile, mode);
            if (MusicFeeds.avoided(item, new SharedLikes.Artists(tastes.avoidArtists),
                    MusicFeeds.deezerArtist(context, item))) return null;
            final SongMatch.Upload wanted = new SongMatch.Upload(item.channelName, item.title, null);
            if (!MusicVideoSearch.ready(item, false) || !savedSongMatches(item, wanted)) {
                // Search by the saved recording; legacy upload titles can refer to a different artist.
                item.musicUploadTitle = null;
                item.musicTrackVerified = false;
                item.musicArtistChannel = null;
                item = new MusicVideoSearch(item).resolve(context, feeds.trending, feeds.musicItems(profile, mode),
                        false, new java.util.function.Predicate<ShelfItem>() {
                            @Override public boolean test(ShelfItem video) {
                                return !excluded.contains(video.youtubeId);
                            }
                        });
            }
            if (item == null || !savedSongMatches(item, wanted)) return null;
        } else if (item.youtubeId == null || TrailerParent.extra(item.trailerTitle)) {
            LookupTitle title = item.catalogueTitle();
            int year = item.lookupYear(title);
            String query = title.name + (year > 0 ? " " + year : "") + " official trailer";
            String page = feeds.trending.searchPage(query);
            if (page == null) return null;
            ShelfItem trailer = null;
            for (AreaFinder.Video video : AreaFinder.parse(page, 24)) {
                if (video.ageRestricted || excluded.contains(video.id)
                        || !TrendingClient.isTrailer(video.title.toLowerCase(Locale.ROOT))
                        || TrailerParent.extra(video.title)) continue;
                LookupTitle candidate = TrailerParent.lookup(video.title);
                if (!MetadataConsensus.matches(title.name, year, candidate.name, candidate.year)) continue;
                trailer = item;
                trailer.youtubeId = video.id;
                break;
            }
            item = trailer;
        }
        if (item == null || !MusicRules.videoId(item.youtubeId) || excluded.contains(item.youtubeId)) return null;
        item.feedbackProvider = card.vote.provider;
        item.feedbackContentId = card.vote.id;
        if (item.imageUrl == null) item.imageUrl = thumbnail(item.youtubeId);
        return item;
    }
}
