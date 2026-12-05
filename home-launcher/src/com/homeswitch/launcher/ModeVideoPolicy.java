package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import java.util.Set;
import java.util.regex.Pattern;

final class ModeVideoPolicy {
    private static final Pattern DEEP_TECH = Pattern.compile(
            "\\b(?:benchmarks?|unbox(?:ing|ed)?|gpus?|cpus?|coding|linux|teardowns?|specs|overclock(?:ing)?|"
                    + "firmware|motherboards?)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static boolean deepTech(String channel, String title, Set<String> channels) {
        return channel != null && channels.contains(channel) || deepTechTitle(title);
    }

    static boolean deepTechTitle(String title) {
        return title != null && DEEP_TECH.matcher(title).find();
    }

    static boolean withinDuration(int seconds, int max) {
        return max <= 0 || seconds <= max;
    }

    static <T> List<T> mix(List<T> mode, List<T> normal, int modeRun, int limit, Function<T, String> key) {
        List<T> result = new ArrayList<>();
        Set<String> modeIds = new HashSet<>(), seen = new HashSet<>();
        for (T item : mode) modeIds.add(key.apply(item));
        // When mode picks are available, keep the normal pool from swamping the requested mix.
        int normalLimit = modeRun > 1 && !modeIds.isEmpty() ? (modeIds.size() + modeRun - 1) / modeRun : limit;
        int m = 0, n = 0, normalAdded = 0;
        while (result.size() < limit && (m < mode.size() || n < normal.size() && normalAdded < normalLimit)) {
            for (int added = 0; added < modeRun && m < mode.size() && result.size() < limit; ) {
                T item = mode.get(m++);
                if (seen.add(key.apply(item))) {
                    result.add(item);
                    added++;
                }
            }
            while (n < normal.size() && result.size() < limit && normalAdded < normalLimit) {
                T item = normal.get(n++);
                String id = key.apply(item);
                if (!modeIds.contains(id) && seen.add(id)) {
                    result.add(item);
                    normalAdded++;
                    break;
                }
            }
        }
        return result;
    }

    /** Consume a limited card only when the fraction permits it, spreading it through the pool. */
    static <T> List<T> spread(List<List<T>> groups, double[] shares, int limit) {
        int[] offsets = new int[groups.size()];
        List<T> result = new ArrayList<>();
        while (result.size() < limit) {
            int next = result.size() + 1, selected = -1;
            // Give an eligible capped card priority, then consume unrestricted items in order.
            for (int i = 0; i < groups.size(); i++) {
                if (offsets[i] >= groups.get(i).size() || offsets[i] + 1 > Math.floor(next * shares[i])) continue;
                if (selected < 0 || shares[i] < shares[selected]) selected = i;
            }
            if (selected < 0) break;
            result.add(groups.get(selected).get(offsets[selected]++));
        }
        return result;
    }
}
