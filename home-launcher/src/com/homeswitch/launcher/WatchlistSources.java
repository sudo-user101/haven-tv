package com.homeswitch.launcher;

import java.util.HashMap;
import java.util.Map;

/** Only channels explicitly marked as official streaming-service accounts in the packaged registry. */
final class WatchlistSources {
    private final Map<String, String> services = new HashMap<>();

    void register(String service, String kind, String id, String channel, String[] officialChannels) {
        if (!"channel".equals(kind) || !id.matches("UC[\\w-]{22}")) return;
        for (String official : officialChannels) {
            if (official.equals(channel)) services.put(id, service);
        }
    }

    String source(boolean youtube, String channelId) {
        return youtube ? services.get(channelId) : null;
    }
}
