package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Each app's previews for the day: a fixed set of {@link #DAY_SET} picked from its pool, where every
 * item may come back up to {@link #MAX_SHOWS} times (spaced apart) so people see a trailer again and
 * wonder about it. Items skipped quickly or already watched in full don't come back that day.
 * Android-free (plain strings for storage) so it can be unit-tested off-device.
 */
final class DailyRotation {
    static final int DAY_SET = 40, MAX_SHOWS = 3, SPACING_ITEMS = 15;
    static final long SPACING_MS = 2 * 3_600_000L;

    private static final class Shown { int count; long last; int seq; }

    private String day = "", youtubePicks = "";
    private boolean youtubeSet;
    private final Set<String> youtubeExtras = new HashSet<>();
    private final List<String> set = new ArrayList<>();
    private final Map<String, Shown> shown = new HashMap<>();
    private final Set<String> skipped = new HashSet<>(), done = new HashSet<>();
    private int seq;
    private final Map<String, Long> musicSeen = new HashMap<>();

    /** True when today's set still has to be chosen (a new day, or nothing chosen yet). */
    boolean needsSet(String today) { return !today.equals(day) || set.isEmpty(); }

    /** Starts a new day with these items (already ranked best first); keeps at most DAY_SET. */
    void startDay(String today, List<String> ranked) {
        day = today;
        set.clear();
        shown.clear();
        skipped.clear();
        done.clear();
        seq = 0;
        for (String id : ranked) {
            if (set.size() >= DAY_SET) break;
            if (!set.contains(id)) set.add(id);
        }
    }

    boolean needsYouTubeSet(String today) { return !youtubeSet || needsSet(today); }

    void startYouTubeDay(String today, List<String> ranked, Set<String> music) {
        List<String> selected = new ArrayList<>();
        Set<String> unique = new java.util.LinkedHashSet<>(ranked);
        int availableMusic = 0;
        for (String id : unique) if (music.contains(id)) availableMusic++;
        int regular = unique.size() - availableMusic;
        int extras = Math.min(availableMusic, Math.min(YouTubeTileRules.musicLimit(DAY_SET), regular * 15 / 85));
        int nonMusic = DAY_SET - extras;
        for (String id : unique) {
            if (music.contains(id)) {
                if (extras > 0) {
                    selected.add(id);
                    extras--;
                }
            } else if (nonMusic > 0) {
                selected.add(id);
                nonMusic--;
            }
        }
        // Re-ranking a migrated set on the same day preserves existing watch/skip records.
        if (!today.equals(day)) startDay(today, selected);
        else {
            set.clear();
            set.addAll(selected);
        }
        youtubeExtras.clear();
        for (String id : selected) if (music.contains(id)) youtubeExtras.add(id);
        youtubeSet = true;
    }

    /** Give late discoveries room in the fixed-size set without recycling today's music slots. */
    boolean addYouTubeExtras(List<String> ranked, Set<String> music) {
        boolean changed = false;
        for (String id : ranked) {
            if (set.size() >= DAY_SET) break;
            if (!music.contains(id) && !set.contains(id)) changed |= set.add(id);
        }
        int limit = YouTubeTileRules.musicLimit(set.size());
        for (String id : ranked) {
            if (youtubeExtras.size() >= limit) break;
            if (!music.contains(id) || set.contains(id)) continue;
            for (int i = set.size() - 1; i >= 0; i--) {
                String replace = set.get(i);
                if (youtubeExtras.contains(replace) || shown.containsKey(replace)) continue;
                set.set(i, id);
                youtubeExtras.add(id);
                changed = true;
                break;
            }
        }
        return changed;
    }

    /** Admit a newly found film extra in its parent's slot, or an unused regular slot. */
    boolean addYouTubeFilm(String id, String parentInSet, Set<String> filmExtras) {
        if (set.contains(id)) return false;
        if (parentInSet != null) {
            if (shown.containsKey(parentInSet) || filmExtras.contains(parentInSet)) return false;
            set.set(set.indexOf(parentInSet), id);
            return true;
        }
        for (int i = set.size() - 1; i >= 0; i--) {
            String replace = set.get(i);
            if (youtubeExtras.contains(replace) || filmExtras.contains(replace) || shown.containsKey(replace)) continue;
            set.set(i, id);
            return true;
        }
        return false;
    }

    boolean youtubeMusicAllowed() { return YouTubeTileRules.nextMusicAllowed(youtubePicks); }

    void youtubePicked(boolean music) { youtubePicks = YouTubeTileRules.nextPick(youtubePicks, music); }

    boolean inSet(String id) { return set.contains(id); }

    /** May this item show now? Up to MAX_SHOWS a day, ≥ 2 h or ≥ 15 other previews apart. */
    boolean eligible(String id, long now) { return eligible(id, now, false); }

    boolean eligible(String id, long now, boolean discovered) {
        if ((!discovered && !set.contains(id)) || skipped.contains(id) || done.contains(id)) return false;
        Shown s = shown.get(id);
        if (s == null) return true;
        if (s.count >= MAX_SHOWS) return false;
        return now - s.last >= SPACING_MS || seq - s.seq >= SPACING_ITEMS;
    }

    /** Items seen once or twice get a gentle boost, so the repeat actually happens later in the day. */
    double repeatBonus(String id) {
        Shown s = shown.get(id);
        return s == null ? 0 : s.count == 1 ? .6 : s.count == 2 ? .3 : 0;
    }

    void shown(String id, long now) {
        Shown s = shown.get(id);
        if (s == null) { s = new Shown(); shown.put(id, s); }
        s.count++;
        s.last = now;
        s.seq = ++seq;
    }

    void musicSeen(String id, long now) {
        long cutoff = now - MusicDiscovery.RECENT_MS;
        Iterator<Map.Entry<String, Long>> entries = musicSeen.entrySet().iterator();
        while (entries.hasNext()) if (entries.next().getValue() < cutoff) entries.remove();
        musicSeen.put(id, now);
    }

    Set<String> musicSeenSince(long since) {
        Set<String> ids = new HashSet<>();
        for (Map.Entry<String, Long> entry : musicSeen.entrySet())
            if (entry.getValue() >= since) ids.add(entry.getKey());
        // Include the current day's impressions saved before music had a 14-day window.
        for (Map.Entry<String, Shown> entry : shown.entrySet())
            if (entry.getValue().last >= since && entry.getKey().startsWith("youtube:"))
                ids.add(entry.getKey().substring("youtube:".length()));
        return ids;
    }

    void skippedFast(String id) { skipped.add(id); }

    void watchedInFull(String id) { done.add(id); }

    int shownCount(String id) { Shown s = shown.get(id); return s == null ? 0 : s.count; }

    // ---- storage: a few lines of plain text (no org.json, so tests run on the JDK) ----

    String save() {
        StringBuilder out = new StringBuilder();
        out.append("day\t").append(day).append('\n').append("seq\t").append(seq).append('\n');
        if (youtubeSet) out.append("youtubeSet\t1\n");
        if (!youtubePicks.isEmpty()) out.append("youtubePicks\t").append(youtubePicks).append('\n');
        for (String id : youtubeExtras) out.append("youtubeExtra\t").append(id).append('\n');
        for (String id : set) out.append("set\t").append(id).append('\n');
        for (Map.Entry<String, Shown> e : shown.entrySet())
            out.append("shown\t").append(e.getKey()).append('\t').append(e.getValue().count).append('\t')
                    .append(e.getValue().last).append('\t').append(e.getValue().seq).append('\n');
        for (Map.Entry<String, Long> entry : musicSeen.entrySet())
            out.append("music\t").append(entry.getKey()).append('\t').append(entry.getValue()).append('\n');
        for (String id : skipped) out.append("skip\t").append(id).append('\n');
        for (String id : done) out.append("done\t").append(id).append('\n');
        return out.toString();
    }

    static DailyRotation load(String text) {
        DailyRotation r = new DailyRotation();
        if (text == null) return r;
        for (String line : text.split("\n")) {
            String[] f = line.split("\t");
            try {
                switch (f[0]) {
                    case "day": r.day = f.length > 1 ? f[1] : ""; break;
                    case "seq": r.seq = Integer.parseInt(f[1]); break;
                    case "youtubeExtra": r.youtubeExtras.add(f[1]); break;
                    case "youtubeSet": r.youtubeSet = true; break;
                    case "youtubePicks": if (f[1].matches("[01]{1,50}")) r.youtubePicks = f[1]; break;
                    case "set": r.set.add(f[1]); break;
                    case "music": r.musicSeen.put(f[1], Long.parseLong(f[2])); break;
                    case "skip": r.skipped.add(f[1]); break;
                    case "done": r.done.add(f[1]); break;
                    case "shown": {
                        Shown s = new Shown();
                        s.count = Integer.parseInt(f[2]);
                        s.last = Long.parseLong(f[3]);
                        s.seq = Integer.parseInt(f[4]);
                        r.shown.put(f[1], s);
                        break;
                    }
                    default: break;
                }
            } catch (RuntimeException ignored) { /* ignore: a damaged line just drops that entry */ }
        }
        return r;
    }
}
