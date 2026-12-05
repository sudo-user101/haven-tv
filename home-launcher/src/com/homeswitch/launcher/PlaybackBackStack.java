package com.homeswitch.launcher;

import java.util.ArrayDeque;

final class PlaybackBackStack<T> {
    static final int LIMIT = 3;
    private static final long RESTART_AFTER_MS = 3_000;
    private static final long QUICK_REPLAY_MS = 10_000;

    static final class Entry<T> {
        final T item;
        final long position;

        Entry(T item, long position) {
            this.item = item;
            this.position = Math.max(0, position);
        }
    }

    private final ArrayDeque<Entry<T>> entries = new ArrayDeque<>();
    private Entry<T> forward;
    static boolean restartCurrent(long position) { return position > RESTART_AFTER_MS; }

    void revisitFrom(T item, long position) {
        forward = new Entry<>(item, position);
    }

    Entry<T> takeQuickReturn(long playedMs) {
        Entry<T> result = playedMs <= QUICK_REPLAY_MS ? forward : null;
        cancelReturn();
        return result;
    }

    void cancelReturn() {
        forward = null;
    }

    void push(T item, long position) {
        if (entries.size() == LIMIT) entries.removeFirst();
        entries.addLast(new Entry<>(item, position));
    }

    Entry<T> pop() { return entries.pollLast(); }

    void clear() { entries.clear(); cancelReturn(); }

    String alert() {
        return entries.isEmpty() ? "No more back" : entries.size() + " back left";
    }
}
