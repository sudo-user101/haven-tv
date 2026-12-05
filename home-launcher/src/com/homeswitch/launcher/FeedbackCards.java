package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** The current feedback in one profile and mode, organized for Settings. */
final class FeedbackCards {
    enum Kind {
        SONGS("Songs", "song"), FILMS("Films & Shows", "film"), VIDEOS("Videos", "video");

        final String label, noun;

        Kind(String label, String noun) {
            this.label = label;
            this.noun = noun;
        }
    }

    static final class Vote {
        final String provider, id, title, creator;
        final int value;
        final long at;
        final Kind kind;

        Vote(String provider, String id, String title, String creator, int value, long at,
             String savedKind, String playbackKind, String feedbackKind, boolean titleParent) {
            this.provider = provider;
            this.id = id;
            this.title = title;
            this.creator = creator;
            this.value = value;
            this.at = at;
            if (savedKind != null) kind = "song".equals(savedKind) ? Kind.SONGS
                    : film(savedKind) ? Kind.FILMS : Kind.VIDEOS;
            else if ("music".equals(feedbackKind) || "song".equals(playbackKind)) kind = Kind.SONGS;
            else if (titleParent || "trailer".equals(feedbackKind) || "show".equals(feedbackKind)
                    || film(playbackKind)) kind = Kind.FILMS;
            else kind = Kind.VIDEOS;
        }

        private static boolean film(String kind) { return "movie".equals(kind) || "tv".equals(kind); }

        String rankingId() { return "youtube".equals(provider) ? provider + ":" + id : id; }
    }

    static List<Vote> row(List<Vote> votes, int value, Kind kind) {
        List<Vote> cards = new ArrayList<>();
        for (Vote vote : votes) if (vote.kind == kind && vote.value == value) cards.add(vote);
        Collections.sort(cards, new Comparator<Vote>() {
            @Override public int compare(Vote a, Vote b) {
                int order = Long.compare(b.at, a.at);
                if (order == 0) order = a.provider.compareTo(b.provider);
                return order == 0 ? a.id.compareTo(b.id) : order;
            }
        });
        return cards;
    }

    static ForYou.Vote change(ForYou feed, Vote displayed, boolean likeInstead, ForYou.Item entry, long now) {
        return feed.changeVote(displayed.rankingId(), displayed.value, displayed.at, likeInstead ? 1 : 0, entry, now);
    }
}
