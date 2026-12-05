package com.homeswitch.launcher;

import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;

/** Shared persistence and learning for the player and Settings. Work runs on the For You worker. */
final class PlaybackFeedback {
    static final String PLAY = "com.homeswitch.launcher.PLAY_FEEDBACK";
    private static Play pendingPlay;

    static final class Play {
        final String profile, mode, tile;
        final ShelfItem item;

        Play(String profile, String mode, String tile, ShelfItem item) {
            this.profile = profile;
            this.mode = mode;
            this.tile = tile;
            this.item = item;
        }
    }

    static void play(Context context, String profile, String mode, String tile, ShelfItem item) {
        AppPrefs.switchTo(context, profile);
        ModePrefs.select(context, profile, mode);
        pendingPlay = new Play(profile, mode, tile, item);
        context.startActivity(new Intent(context, HomeActivity.class).setAction(PLAY));
    }

    static Play takePlayRequest() {
        Play request = pendingPlay;
        pendingPlay = null;
        return request;
    }

    static final class Result {
        final boolean saved, rerankMusic;

        Result(boolean saved, boolean rerankMusic) {
            this.saved = saved;
            this.rerankMusic = rerankMusic;
        }
    }

    static void describeMusic(Context context, ShelfItem item, ForYou.Item entry, ForYou.Vote vote) {
        if (entry.recording == null || vote.value == 0) return;
        vote.musicArtist = item.channelName;
        vote.musicTitle = item.title;
        vote.musicRecordingKey = entry.recording.key == null ? null : MusicVariety.songKey(entry.recording.key);
        vote.musicGenre = entry.genre;
        vote.musicFamily = entry.song.genreFamily;
        vote.musicArtistId = MusicFeeds.deezerArtist(context, item);
        vote.musicUpload = item.musicUploadTitle;
        if (item.musicRadio != null && !item.musicRadio.contributors.isEmpty()) {
            vote.musicCredits = new ArrayList<>();
            for (MusicRadio.Artist artist : item.musicRadio.contributors.values())
                vote.musicCredits.add(artist.id + "|" + artist.name);
        }
    }

    static Result commit(Context context, String profile, String mode, String tile, ShelfItem item,
                         ForYou feed, ForYou.Vote vote, ForYou.Item entry, boolean personalized, String attempt) {
        boolean familiar = entry != null && entry.recording != null && feed.full.familiarMusic(entry, attempt);
        if (!HistoryDb.get(context).writeVote(profile, mode, item, tile, vote)) return new Result(false, false);
        feed.applyVote(vote);
        if (vote.value <= 0) return new Result(true, false);
        LikedArtwork.prefetch(context, item);
        if (!item.music() || !MusicRules.privatePlayback(mode))
            feed.discovery.remember(entry.id, entry.discoveryIdentity);
        if (entry.recording != null && personalized) feed.full.musicFeedback(entry, vote.at, true, familiar);
        return new Result(true, feed.full.musicProgress(entry, vote.at, true, 0));
    }
}
