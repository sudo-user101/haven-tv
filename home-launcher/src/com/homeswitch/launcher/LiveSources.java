package com.homeswitch.launcher;

/** Add provider-specific evidence here when Twitch or Kick stream metadata is available. */
final class LiveSources {
    private LiveSources() {}

    static boolean cachedYouTubeLive(ShelfItem item) {
        // TrendingClient sets kind=live directly from snippet.liveBroadcastContent.
        return item != null && TrendingClient.YOUTUBE.equals(item.source) && "live".equals(item.kind);
    }

    static boolean reportsLive(ShelfItem item) {
        return false; // No Twitch or Kick metadata is supplied by the current tile feeds.
    }
}
