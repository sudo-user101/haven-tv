package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Up to three already-resolved songs planned ahead for one profile + mode. They survive sleep, app
 * switches and restarts, so the next song is ready instantly instead of being searched and resolved
 * at the end of every track. Each one is re-checked against the current context before it plays:
 * entries that are too old, planned for a different part of the day, or no longer allowed are
 * dropped and the planner replaces them with fresh picks.
 */
final class SongReserve {
    static final int SIZE = 3, MIN_READY = 2;

    static long refillDelay(int ready, int misses) {
        if (ready >= SIZE) return 45_000;
        long base = ready < MIN_READY ? 3_000 : 8_000;
        return misses == 0 ? base : Backoff.delayAfter(misses, base, ready < MIN_READY ? 20_000 : 45_000);
    }
    static final long MAX_AGE = 12 * 3600_000L;

    interface Check { boolean ok(Entry entry); }

    static final class Entry {
        final String id, part;
        final long at;
        final double temperature;
        /** The resolved song as ShelfItem JSON (single line: JSON escapes tabs and newlines). */
        final String item;
        final String channel;

        Entry(String id, String item, String channel, long at, String part, double temperature) {
            this.id = id;
            this.item = item;
            this.at = at;
            this.part = part;
            this.temperature = temperature;
            this.channel = channel == null ? "" : channel;
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    int size() { return entries.size(); }

    boolean full() { return entries.size() >= SIZE; }

    Entry last() { return entries.isEmpty() ? null : entries.get(entries.size() - 1); }

    List<Entry> entries() { return new ArrayList<>(entries); }

    Set<String> ids() {
        Set<String> out = new HashSet<>();
        for (Entry entry : entries) out.add(entry.id);
        return out;
    }

    boolean add(Entry entry) {
        if (entry == null || entry.id == null || entry.item == null || full() || ids().contains(entry.id)
                || unsafe(entry.id) || unsafe(entry.item) || unsafe(entry.channel)
                || entry.part != null && unsafe(entry.part)) return false;
        entries.add(entry);
        return true;
    }

    /** Drops stale entries (too old, wrong part of the day, or failing the check). Returns how many went. */
    int prune(long now, String part, Check check) {
        int dropped = 0;
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
            Entry entry = it.next();
            if (stale(entry, now, part) || check != null && !check.ok(entry)) {
                it.remove();
                dropped++;
            }
        }
        return dropped;
    }

    /**
     * The first entry that is still fresh and passes the check, discarding the unfit ones before it. The entry
     * stays reserved until it has played (it then fails the check), so asking twice hands out the same song.
     */
    Entry next(long now, String part, Check check) {
        while (!entries.isEmpty()) {
            Entry entry = entries.get(0);
            if (!stale(entry, now, part) && (check == null || check.ok(entry))) return entry;
            entries.remove(0);
        }
        return null;
    }

    /** A disliked song's artist shouldn't come straight back from the plan. */
    int dropChannel(String channel) {
        if (channel == null || channel.isEmpty()) return 0;
        int dropped = 0;
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); )
            if (channel.equals(it.next().channel)) {
                it.remove();
                dropped++;
            }
        return dropped;
    }

    private static boolean stale(Entry entry, long now, String part) {
        long age = now - entry.at;
        return age < 0 || age > MAX_AGE || part != null && !part.equals(entry.part);
    }

    private static boolean unsafe(String value) { return value.indexOf('\t') >= 0 || value.indexOf('\n') >= 0; }

    /** One entry per line: id, channel, planned-at, day part, temperature, item JSON — tab separated. */
    String serialize() {
        StringBuilder out = new StringBuilder();
        for (Entry entry : entries) {
            if (out.length() > 0) out.append('\n');
            out.append(entry.id).append('\t').append(entry.channel).append('\t').append(entry.at).append('\t')
                    .append(entry.part == null ? "" : entry.part).append('\t').append(entry.temperature)
                    .append('\t').append(entry.item);
        }
        return out.toString();
    }

    static SongReserve parse(String text) {
        SongReserve reserve = new SongReserve();
        if (text == null || text.isEmpty()) return reserve;
        for (String line : text.split("\n")) {
            String[] f = line.split("\t", 6);
            if (f.length != 6 || f[0].isEmpty() || f[5].isEmpty()) continue;
            try {
                reserve.add(new Entry(f[0], f[5], f[1], Long.parseLong(f[2]), f[3].isEmpty() ? null : f[3],
                        Double.parseDouble(f[4])));
            } catch (NumberFormatException ignored) { }
        }
        return reserve;
    }
}
