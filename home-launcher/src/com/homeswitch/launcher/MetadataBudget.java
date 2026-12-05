package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

final class MetadataBudget {
    static final int COUNT = 400;
    static final long AGE = 30L * 24 * 60 * 60_000;

    static List<String> evict(final Map<String, Long> timestamps, long now) {
        List<String> remove = new ArrayList<>();
        List<String> keep = new ArrayList<>();
        for (Map.Entry<String, Long> entry : timestamps.entrySet()) {
            long time = entry.getValue();
            (time > 0 && time <= now && now - time <= AGE ? keep : remove).add(entry.getKey());
        }
        Collections.sort(keep, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                int time = Long.compare(timestamps.get(b), timestamps.get(a));
                return time == 0 ? a.compareTo(b) : time;
            }
        });
        if (keep.size() > COUNT) remove.addAll(keep.subList(COUNT, keep.size()));
        return remove;
    }
}
