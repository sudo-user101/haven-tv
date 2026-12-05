package com.homeswitch.launcher;

import java.util.Locale;

final class PlaybackTime {
    private PlaybackTime() {}

    static long elapsed(long position, long duration) {
        return Math.max(0, Math.min(position, duration)) / 1000;
    }

    static long remaining(long position, long duration) {
        long left = Math.max(0, duration) - Math.max(0, Math.min(position, duration));
        return left / 1000 + (left % 1000 == 0 ? 0 : 1);
    }

    static String clockLength(long ms) {
        long seconds = ms / 1000, hours = seconds / 3600, minutes = seconds / 60 % 60;
        return hours > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d", minutes, seconds % 60);
    }
}
