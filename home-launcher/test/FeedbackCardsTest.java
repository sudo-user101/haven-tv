package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public final class FeedbackCardsTest {
    private static final long NOW = 200 * ForYou.DAY;

    public static void main(String[] args) {
        rows();
        actions();
        System.out.println("Feedback shelves, ordering and vote actions passed.");
    }

    private static void rows() {
        FeedbackCards.Vote olderSong = card("b", 1, 100, "song", null, false);
        FeedbackCards.Vote newestSong = card("c", 1, 200, null, "music", false);
        FeedbackCards.Vote tiedSong = card("a", 1, 200, null, "music", false);
        FeedbackCards.Vote nativeFilm = new FeedbackCards.Vote("plex", "plex:film", "Film", null,
                1, 250, null, "movie", null, false);
        FeedbackCards.Vote show = card("show", 1, 300, null, null, true);
        FeedbackCards.Vote dislikedFilm = card("film", -1, 400, null, "trailer", false);
        FeedbackCards.Vote dislikedSong = card("song", -1, 500, "song", "music", false);
        FeedbackCards.Vote dislikedVideo = card("creator", -1, 300, "video", "creator", false);
        FeedbackCards.Vote olderVideo = card("clip", -1, 100, null, "clip", false);
        FeedbackCards.Vote likedVideo = card("other", 1, 600, "video", "creator", false);
        FeedbackCards.Vote mix = card("mix", -1, 50, "mix", "mix", false);
        FeedbackCards.Vote savedVideo = new FeedbackCards.Vote("youtube", "featurette", "Featurette", "Creator",
                -1, 75, "video", "movie", "trailer", false);
        List<FeedbackCards.Vote> votes = Arrays.asList(olderSong, nativeFilm, dislikedVideo, show, newestSong,
                tiedSong, dislikedFilm, dislikedSong, olderVideo, likedVideo, mix, savedVideo);
        check(FeedbackCards.row(votes, 1, FeedbackCards.Kind.SONGS).equals(Arrays.asList(tiedSong, newestSong, olderSong)),
                "Songs are separated and sorted newest first with a stable tie break");
        check(FeedbackCards.row(votes, 1, FeedbackCards.Kind.FILMS).equals(Arrays.asList(show, nativeFilm)),
                "Films and shows work with either legacy playback or saved title metadata");
        check(FeedbackCards.row(votes, -1, FeedbackCards.Kind.SONGS).equals(Collections.singletonList(dislikedSong)),
                "Disliked songs have their own row");
        check(FeedbackCards.row(votes, -1, FeedbackCards.Kind.FILMS).equals(Collections.singletonList(dislikedFilm)),
                "Films disliked before playback history was recorded still appear");
        check(FeedbackCards.row(votes, -1, FeedbackCards.Kind.VIDEOS).equals(Arrays.asList(dislikedVideo, olderVideo, savedVideo, mix)),
                "Creator videos and non-song music uploads stay out of the song and film rows");
        check(FeedbackCards.row(Collections.<FeedbackCards.Vote>emptyList(), 1, FeedbackCards.Kind.SONGS).isEmpty(),
                "An empty mode has no cards");
        check("plex:film".equals(nativeFilm.rankingId()) && "youtube:c".equals(newestSong.rankingId()),
                "Stored provider IDs resolve to the same identities used in playback");
    }

    private static void actions() {
        ForYou.Item original = new ForYou.Item("youtube:video", "channel", "Drama", "creator", "tile", 0, 0);
        ForYou.Item current = new ForYou.Item(original.id, "changed", null, "creator", null, 0, 0);
        ForYou feed = new ForYou();
        ForYou otherMode = new ForYou();
        ForYou.Vote dislike = feed.toggleVote(original, -1, NOW);
        feed.applyVote(dislike);
        otherMode.applyVote(dislike);
        FeedbackCards.Vote displayed = card("video", -1, NOW, "video", "creator", false);
        check(feed.dislikedVideos().contains("video") && feed.affinity(original.keys[0], NOW) == -6,
                "Dislike excludes the upload and applies a negative delta");
        ForYou.Vote clear = FeedbackCards.change(feed, displayed, false, null, NOW + 1);
        feed.applyVote(clear);
        check(feed.vote(original.id) == 0 && !feed.dislikedVideos().contains("video"), "Remove dislike restores eligibility");
        check(feed.affinity(original.keys[0], NOW + 1) == 0
                && feed.pick(Collections.singletonList(original), null, NOW + 1, new Random(1)) == original,
                "Remove dislike reverses learning and makes the video pickable");
        check(otherMode.vote(original.id) == -1, "Changing feedback touches only the selected mode");
        check(FeedbackCards.change(feed, displayed, true, current, NOW + 2) == null, "A stale sheet cannot replace a cleared vote");

        feed.applyVote(dislike);
        ForYou.Vote like = FeedbackCards.change(feed, displayed, true, current, NOW + 2);
        feed.applyVote(like);
        ForYou clean = new ForYou();
        clean.applyVote(clean.toggleVote(original, 1, NOW + 2));
        check(feed.vote(original.id) == 1 && !feed.dislikedVideos().contains("video"), "Like instead replaces the dislike");
        for (String key : original.keys) {
            check(feed.affinity(key, NOW + 2) == clean.affinity(key, NOW + 2),
                    "Replacement has the exact effect of a like on " + key);
        }
        check(feed.affinity(current.keys[0], NOW + 2) == 0, "Replacement uses the original vote features");
        check(FeedbackCards.change(feed, card("video", 1, NOW, "video", "creator", false), false, null, NOW + 3) == null,
                "A sheet cannot clear a newer vote with the same polarity");
        ForYou.Vote unlike = FeedbackCards.change(feed,
                card("video", 1, NOW + 2, "video", "creator", false), false, null, NOW + 3);
        feed.applyVote(unlike);
        check(feed.vote(original.id) == 0 && feed.affinity(original.keys[0], NOW + 3) == 0,
                "Unlike clears the current like and its learning");
    }

    private static FeedbackCards.Vote card(String id, int value, long at, String played, String kind, boolean title) {
        return new FeedbackCards.Vote("youtube", id, id, null, value, at, null, played, kind, title);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
