package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class MixTracklist {
    private static final Pattern LINE = Pattern.compile(
            "^\\s*(?:[-•]\\s*)?[\\[(]?(?:(\\d{1,2}):)?(\\d{1,3}):(\\d{2})[\\])]?(?:\\s+|\\s*(?=[-–—|]))"
                    + "[-–—|]?\\s*(\\S.*)$");
    private static final Pattern SEPARATOR = Pattern.compile("[-–—]");
    private static final Pattern BY = Pattern.compile("(?i)\\s+by\\s+");
    private static final Pattern TOPIC = Pattern.compile("(?i)\\s+[-–—]\\s+topic$");

    static final class Marker {
        final long startMs;
        final String label;

        Marker(long startMs, String label) {
            this.startMs = startMs;
            this.label = label;
        }
    }

    static final class Track {
        final long startMs;
        final String artist, title, recordingKey, heading;
        final double confidence;

        Track(long startMs, String artist, String title, double confidence) {
            this(startMs, artist, title, artist == null ? null : MusicRules.knownRecording(title, artist, null, null).key,
                    confidence);
        }

        Track(long startMs, String artist, String title, String recordingKey, double confidence) {
            this.startMs = startMs;
            this.artist = artist;
            this.title = title;
            this.recordingKey = recordingKey;
            this.heading = artist == null ? title : artist + " — " + title;
            this.confidence = confidence;
        }
    }

    static final class Artists {
        private final Map<String, String> names = new LinkedHashMap<>();

        void add(String artist) {
            String name = TOPIC.matcher(artist.trim()).replaceFirst("");
            String key = MusicRules.artistKey(name);
            if (!key.isEmpty()) names.putIfAbsent(key, name);
        }

        String lookup(String name) {
            String canonical = names.get(MusicRules.artistKey(name));
            return canonical != null && SharedLikes.hasFeaturedCredit(name) ? name.trim() : canonical;
        }
    }

    final List<Track> tracks;
    final double confidence;

    MixTracklist(List<Track> tracks, double confidence) {
        this.tracks = Collections.unmodifiableList(new ArrayList<>(tracks));
        this.confidence = confidence;
    }

    java.util.Set<String> artists() {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (Track track : tracks) if (reliable(track)) names.add(MusicRules.artistKey(track.artist));
        return names;
    }

    Track at(long position, long duration) {
        if (position < 0 || position >= duration) return null;
        int first = nextIndex(position);
        Track track = first == 0 ? null : tracks.get(first - 1);
        return reliable(track) ? track : null;
    }

    Track upcoming(long position, long duration) {
        if (position < 0 || position >= duration) return null;
        int index = nextIndex(position);
        if (index >= tracks.size()) return null;
        Track track = tracks.get(index);
        return reliable(track) && track.startMs < duration && track.startMs - position <= 20_000 ? track : null;
    }

    private int nextIndex(long position) {
        int first = 0, last = tracks.size();
        while (first < last) {
            int middle = (first + last) >>> 1;
            if (tracks.get(middle).startMs <= position) first = middle + 1;
            else last = middle;
        }
        return first;
    }

    String heading(long position, long duration, String mixTitle) {
        Track track = at(position, duration);
        return track == null ? mixTitle : track.heading;
    }

    private static boolean reliable(Track track) {
        return track != null && track.confidence >= .8 && track.artist != null && track.recordingKey != null;
    }

    static MixTracklist parse(String description, List<Marker> chapters, long durationMs, Artists artists) {
        if (!chapters.isEmpty() && ascending(chapters, durationMs)) return resolve(chapters, .9, artists);
        List<Marker> lines = new ArrayList<>();
        for (String line : description.split("\\R")) {
            Matcher matcher = LINE.matcher(line);
            if (!matcher.matches()) continue;
            int hours = matcher.group(1) == null ? 0 : Integer.parseInt(matcher.group(1));
            int minutes = Integer.parseInt(matcher.group(2)), seconds = Integer.parseInt(matcher.group(3));
            if (seconds >= 60 || matcher.group(1) != null && minutes >= 60) continue;
            String label = matcher.group(4).trim();
            if (label.matches("[-–—|]+")) continue;
            lines.add(new Marker((hours * 3600L + minutes * 60L + seconds) * 1000, label));
        }
        if (!ascending(lines, durationMs)) return new MixTracklist(Collections.<Track>emptyList(), 0);
        return resolve(lines, lines.size() >= 3 ? .8 : .5, artists);
    }

    private static boolean ascending(List<Marker> markers, long durationMs) {
        if (markers.isEmpty() || markers.size() > MixRules.MAX_TRACKS) return false;
        long previous = -1;
        for (Marker marker : markers) {
            if (marker.startMs <= previous || marker.startMs >= durationMs || marker.label.trim().isEmpty()) return false;
            previous = marker.startMs;
        }
        return true;
    }

    private static final Pattern SPACED = Pattern.compile("\\s+[-–—]\\s+");

    private static MixTracklist resolve(List<Marker> markers, double confidence, Artists artists) {
        List<Track> tracks = new ArrayList<>();
        for (Marker marker : markers) tracks.add(resolve(marker.startMs, marker.label.trim(), confidence, artists));
        // DJs write a whole list one way round ("Song - Artist" or "Artist - Song"). Learn the side from the lines
        // whose artist we recognise, then read the remaining "A - B" lines the same way (seen 2026-11-19: "NOKIA - Drake").
        int left = 0, right = 0;
        for (Marker marker : markers) {
            String[] parts = SPACED.split(marker.label.trim());
            if (parts.length < 2) continue;
            if (artists.lookup(parts[0].trim()) != null) left++;
            if (artists.lookup(parts[parts.length - 1].trim()) != null) right++;
        }
        boolean artistRight = right >= 2 && right >= 2 * left, artistLeft = left >= 2 && left >= 2 * right;
        if (artistRight || artistLeft) {
            for (int i = 0; i < tracks.size(); i++) {
                if (tracks.get(i).artist != null) continue;
                String label = markers.get(i).label.trim();
                String[] parts = SPACED.split(label);
                if (parts.length < 2) continue;
                String artist = (artistRight ? parts[parts.length - 1] : parts[0]).trim();
                Matcher split = SPACED.matcher(label);
                int cut = -1, cutEnd = -1;
                while (split.find()) { if (artistLeft && cut >= 0) break; cut = split.start(); cutEnd = split.end(); }
                String title = (artistRight ? label.substring(0, cut) : label.substring(cutEnd)).trim();
                if (artist.isEmpty() || title.isEmpty() || artist.length() > 60) continue;
                tracks.set(i, new Track(markers.get(i).startMs, artist, title, Math.min(confidence, .8)));
            }
        }
        return new MixTracklist(tracks, confidence);
    }

    MixTracklist eligible(java.util.function.Predicate<Track> allowed) {
        List<Track> filtered = new ArrayList<>();
        for (Track track : tracks) if (allowed.test(track)) filtered.add(track);
        return filtered.size() == tracks.size() ? this : new MixTracklist(filtered, confidence);
    }

    MixTracklist withArtists(Artists artists) {
        List<Track> resolved = new ArrayList<>();
        boolean changed = false;
        for (Track track : tracks) {
            Track updated = track.artist == null ? resolve(track.startMs, track.title, confidence, artists) : track;
            changed |= updated.artist != null && track.artist == null;
            resolved.add(updated);
        }
        return changed ? new MixTracklist(resolved, confidence) : this;
    }

    private static Track resolve(long startMs, String label, double confidence, Artists artists) {
        Matcher by = BY.matcher(label);
        while (by.find()) {
            String artist = artists.lookup(label.substring(by.end()));
            if (artist != null) return new Track(startMs, artist, label.substring(0, by.start()).trim(), confidence);
        }
        Matcher delimiter = SEPARATOR.matcher(label);
        Track match = null;
        while (delimiter.find()) {
            String left = label.substring(0, delimiter.start()).trim(), right = label.substring(delimiter.end()).trim();
            if (left.isEmpty() || right.isEmpty()) continue;
            String leftArtist = artists.lookup(left), rightArtist = artists.lookup(right);
            if (leftArtist == null && rightArtist == null) continue;
            if (match != null || leftArtist != null && rightArtist != null)
                return new Track(startMs, null, label, .5);
            match = leftArtist != null ? new Track(startMs, leftArtist, right, confidence)
                    : new Track(startMs, rightArtist, left, confidence);
        }
        return match == null ? new Track(startMs, null, label, .5) : match;
    }
}
