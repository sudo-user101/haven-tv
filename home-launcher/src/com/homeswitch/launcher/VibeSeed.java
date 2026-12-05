package com.homeswitch.launcher;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

final class VibeSeed {
    enum Play { NORMAL, RARE, NEVER }

    final String artist, title, key;
    final Set<String> youtubeIds = new LinkedHashSet<>(), dayParts = new LinkedHashSet<>();
    long deezerTrackId;
    Play play = Play.NORMAL;
    int energy;

    VibeSeed(String artist, String title) {
        this.artist = artist.trim();
        this.title = title.trim();
        String recording = SongVideo.recordingKey(this.artist, this.title);
        key = recording == null ? null : MusicVariety.songKey(recording);
    }

    boolean matches(String recording, String upload) {
        return youtubeIds.contains(upload) || key != null && recording != null
                && key.equals(MusicVariety.songKey(recording));
    }

    java.util.List<String> uploadsAfter(String id) {
        java.util.List<String> uploads = new java.util.ArrayList<>();
        boolean include = id == null;
        for (String candidate : youtubeIds) {
            if (include) uploads.add(candidate);
            else if (candidate.equals(id)) include = true;
        }
        return uploads;
    }

    static VibeSeed read(Map<?, ?> row) {
        VibeSeed song = new VibeSeed(string(row.get("artist")), string(row.get("title")));
        if (song.key == null) return null;
        Object track = row.get("deezerTrackId"), energy = row.get("energy");
        if (track instanceof Long && (Long) track > 0) song.deezerTrackId = (Long) track;
        if (energy instanceof Long && (Long) energy >= 1 && (Long) energy <= 4)
            song.energy = ((Long) energy).intValue();
        switch (string(row.get("play"))) {
            case "never": song.play = Play.NEVER; break;
            case "rare": song.play = Play.RARE; break;
            default: break;
        }
        song.youtubeIds.add(string(row.get("youtubeId")));
        ModeTastes.readIds(row.get("youtubeIds"), song.youtubeIds);
        song.youtubeIds.removeIf(new java.util.function.Predicate<String>() {
            @Override public boolean test(String id) { return !MusicRules.videoId(id); }
        });
        ModeTastes.readIds(row.get("dayParts"), song.dayParts);
        return song;
    }

    void write(StringBuilder out) {
        Watchlist.quote(out.append("{\"artist\":"), artist);
        Watchlist.quote(out.append(",\"title\":"), title);
        if (deezerTrackId > 0) out.append(",\"deezerTrackId\":").append(deezerTrackId);
        if (!youtubeIds.isEmpty()) {
            Watchlist.quote(out.append(",\"youtubeId\":"), youtubeIds.iterator().next());
            ModeTastes.writeIds(out.append(",\"youtubeIds\":"), youtubeIds);
        }
        Watchlist.quote(out.append(",\"play\":"), play.name().toLowerCase(java.util.Locale.ROOT));
        if (energy > 0) out.append(",\"energy\":").append(energy);
        if (!dayParts.isEmpty()) ModeTastes.writeIds(out.append(",\"dayParts\":"), dayParts);
        out.append('}');
    }

    private static String string(Object value) { return value instanceof String ? (String) value : ""; }
}
