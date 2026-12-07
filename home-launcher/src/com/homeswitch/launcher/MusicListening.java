package com.homeswitch.launcher;

import java.time.LocalDate;
import java.util.EnumMap;

final class MusicListening {
    static final long DAY = 86_400_000L;

    static boolean seedAllowed(VibeSeed seed, long lastPlayed, long now) {
        return seed == null || seed.play == VibeSeed.Play.NORMAL
                || seed.play == VibeSeed.Play.RARE && (lastPlayed == 0 || now - lastPlayed >= 7 * DAY);
    }

    static boolean qualifies(double fraction, boolean earlySkip, boolean disliked, FullPlayback.Reason reason) {
        return fraction >= .1 && fraction <= .7 && !earlySkip && !disliked
                && reason != FullPlayback.Reason.ERROR;
    }

    static final class Chance {
        long at;
        final String day;
        boolean used;

        Chance(long at, String day, boolean used) {
            this.at = at;
            this.day = day;
            this.used = used;
        }

        boolean due(String musicDay) {
            LocalDate first = LocalDate.parse(day), today = LocalDate.parse(musicDay);
            return !used && today.isAfter(first) && !today.isAfter(first.plusDays(2));
        }

        boolean coolingDown(long now) { return now - at < 30 * DAY; }
    }

    static DayPart part(long at) {
        java.time.ZonedDateTime time = java.time.Instant.ofEpochMilli(at).atZone(MusicSequence.ZONE);
        DayPart part = DayPart.clock(time.getDayOfWeek().getValue() % 7 + 1, time.getHour() * 60 + time.getMinute());
        return part == DayPart.LATE || part == DayPart.WEEKEND_NIGHT ? DayPart.NIGHT : part;
    }

    static final class SessionTaste {
        static final long WINDOW_MS = 25 * 60_000L;
        private final java.util.LinkedHashMap<String, Signal> signals = new java.util.LinkedHashMap<>();

        void record(String recording, MusicSequence.Song song, double fraction, boolean liked, boolean skip, long now) {
            if (recording == null || song == null || song.genreFamily == MusicGenre.Family.OTHER) return;
            if (!skip && fraction < .7) return;
            signals.values().removeIf(new java.util.function.Predicate<Signal>() {
                @Override public boolean test(Signal signal) { return now - signal.at >= WINDOW_MS; }
            });
            Signal existing = signals.get(recording);
            // One vote per recording. A successful replay can correct an earlier skip.
            if (existing != null) {
                if (existing.weight >= 0 || skip) return;
                signals.remove(recording);
            }
            signals.put(recording, new Signal(song, skip ? -.45 : liked ? 1 : .65, now));
            if (signals.size() > 5) signals.remove(signals.keySet().iterator().next());
        }

        double score(MusicSequence.Song song, long now) {
            int evidence = 0;
            double score = 0;
            for (Signal signal : signals.values()) {
                if (now - signal.at >= WINDOW_MS) continue;
                evidence++;
                if (signal.song.genreFamily != song.genreFamily) continue;
                int gap = Math.abs(signal.song.band - song.band);
                if (gap <= 1) score += signal.weight * (gap == 0 ? 1 : .45);
            }
            return evidence < 2 ? 0 : Math.max(-.8, Math.min(1.5, score));
        }

        boolean changedSince(long at, long now) {
            int evidence = 0;
            long latest = 0;
            for (Signal signal : signals.values()) {
                if (now - signal.at >= WINDOW_MS) continue;
                evidence++;
                latest = Math.max(latest, signal.at);
            }
            return evidence >= 2 && latest > at;
        }

        void clear() { signals.clear(); }

        private static final class Signal {
            final MusicSequence.Song song;
            final double weight;
            final long at;

            Signal(MusicSequence.Song song, double weight, long at) {
                this.song = song;
                this.weight = weight;
                this.at = at;
            }
        }
    }

    static final class Play {
        final long started, played, duration;
        final boolean completed, earlySkip;

        Play(long started, long played, long duration, boolean completed, boolean earlySkip) {
            this.started = started;
            this.played = played;
            this.duration = duration;
            this.completed = completed;
            this.earlySkip = earlySkip;
        }

        void addTo(Love love, long now) { love.played(started, now, played, duration, completed, earlySkip); }
    }

    static final class Love {
        final long firstLike, latestLike;
        final EnumMap<DayPart, Double> byPart = new EnumMap<>(DayPart.class);
        final EnumMap<DayPart, java.util.Set<Long>> positiveDates = new EnumMap<>(DayPart.class);
        double total, fractions;
        int plays, measured, skips;

        Love(long firstLike, long latestLike) {
            this.firstLike = firstLike;
            this.latestLike = latestLike;
        }

        void played(long started, long now, long played, long duration, boolean completed, boolean earlySkip) {
            played(started, now, played, duration, completed, earlySkip, part(started));
        }

        void played(long started, long now, long played, long duration, boolean completed, boolean earlySkip,
                    DayPart part) {
            if (started < latestLike) return;
            plays++;
            if (earlySkip) skips++;
            double fraction = duration > 0 ? Math.max(0, Math.min(1, played / (double) duration)) : 0;
            if (duration > 0) {
                fractions += fraction;
                measured++;
            }
            double change = earlySkip ? -.6 : completed ? 1.2 : fraction >= .7 ? fraction
                    : fraction >= .1 && fraction <= .5 ? -.2 : 0;
            double weighted = change * Math.pow(.5, Math.max(0, now - started) / (21.0 * DAY));
            if (change > 0 && started <= now && now - started < 42 * DAY) {
                DayPart clock = MusicListening.part(started);
                long date = java.time.Instant.ofEpochMilli(started).atZone(MusicSequence.ZONE).toLocalDate().toEpochDay();
                java.util.Set<Long> dates = positiveDates.get(clock);
                if (dates == null) {
                    dates = new java.util.HashSet<>();
                    positiveDates.put(clock, dates);
                }
                dates.add(date);
            }
            total += weighted;
            byPart.put(part, byPart.getOrDefault(part, 0.0) + weighted);
        }

        boolean liveReady() { return measured >= 2 && fractions >= 1.4 && total > 0; }

        double timeAffinity(DayPart clock) {
            java.util.Set<Long> dates = positiveDates.get(clock);
            return dates == null ? 0 : Math.min(1.5, Math.max(0, (dates.size() - 1) * .5));
        }

        double score(DayPart part) {
            return Math.min(6, Math.max(-3, 1 + .35 * total + .65 * byPart.getOrDefault(part, 0.0)));
        }
    }
}
