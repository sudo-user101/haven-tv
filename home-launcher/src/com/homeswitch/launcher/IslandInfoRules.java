package com.homeswitch.launcher;

final class IslandInfoRules {
    static final long MINUTE = 60_000L, HOUR = 60 * MINUTE;

    static long minutesUntil(long time, long now) {
        return Math.max(1, (time - now + MINUTE - 1) / MINUTE);
    }

    static String loadShedding(long now, long start, long end, int stage, String endTime) {
        if (now >= end || now < start - HOUR || end <= start) return null;
        if (now >= start) return "Off until " + endTime;
        return stage > 0 ? "Stage " + stage + " in " + minutesUntil(start, now) + " min" : null;
    }

    /** Forecast timestamps end their accumulation interval. Return the first wet interval's start. */
    static long rainOnset(long now, boolean raining, long interval, long[] ends, double[] precipitation) {
        if (raining) return -1;
        for (int i = 0; i < Math.min(ends.length, precipitation.length); i++) {
            if (ends[i] <= now || !(precipitation[i] >= .3)) continue;
            long start = ends[i] - interval;
            if (start <= now) return -1;
            return start - now <= HOUR ? start : -1;
        }
        return -1;
    }

    static long rainEnd(long onset, long interval, long[] ends, double[] precipitation) {
        long end = onset;
        for (int i = 0; i < Math.min(ends.length, precipitation.length); i++) {
            if (ends[i] <= end) continue;
            if (ends[i] != end + interval || !(precipitation[i] >= .3)) break;
            end = ends[i];
        }
        return end;
    }
}
