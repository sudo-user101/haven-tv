package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.List;

/** Precedence for verified streaming previews. Creator uploads stay in the weighted normal pool. */
final class ModeRanking {
    static final int NORMAL = 0, GENRE = 1, RECOMMENDATION = 2, FAVOURITE = 3;

    interface Priority<T> { int of(T item); }

    static <T> List<T> firstTier(List<T> items, Priority<T> priority) {
        List<T> first = new ArrayList<>();
        int best = NORMAL;
        for (T item : items) {
            int tier = priority.of(item);
            if (tier > best) {
                first.clear();
                best = tier;
            }
            if (tier == best) first.add(item);
        }
        return first;
    }

    /** Exact provider names and explicit registry aliases only. */
    static boolean providerMatches(String reported, String name, String[] aliases) {
        if (name.equalsIgnoreCase(reported.trim())) return true;
        for (String alias : aliases) if (alias.equalsIgnoreCase(reported.trim())) return true;
        return false;
    }

    /** True when a cached genre line ("Comedy · Romance") names any avoided genre. */
    static boolean avoids(java.util.Set<String> avoid, String genres) {
        if (genres == null || genres.isEmpty()) return false;
        for (String genre : genres.split("\\s*[·,/]\\s*"))
            for (String no : avoid) if (no.equalsIgnoreCase(genre.trim())) return true;
        return false;
    }
}
