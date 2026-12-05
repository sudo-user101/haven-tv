package com.homeswitch.launcher;

import java.util.List;
import java.util.function.Function;

/** A ranked choice can survive a refresh of the same tile and viewing scope. */
final class FullNextPlan<T> {
    final String profile, mode, tile, id;
    final int generation;
    final long recommendedAt;
    final T item;
    final boolean rapid, replay;
    final Discovery.Decision discovery;

    FullNextPlan(String profile, String mode, String tile, int generation, String id, T item) {
        this(profile, mode, tile, generation, id, item, false, false);
    }

    FullNextPlan(String profile, String mode, String tile, int generation, String id, T item,
                 boolean rapid, boolean replay) {
        this(profile, mode, tile, generation, id, item, rapid, replay, null);
    }

    FullNextPlan(String profile, String mode, String tile, int generation, String id, T item,
                 boolean rapid, boolean replay, Discovery.Decision discovery) {
        this(profile, mode, tile, generation, id, item, rapid, replay, discovery, System.currentTimeMillis());
    }

    private FullNextPlan(String profile, String mode, String tile, int generation, String id, T item,
                         boolean rapid, boolean replay, Discovery.Decision discovery, long recommendedAt) {
        this.recommendedAt = recommendedAt;
        this.discovery = discovery;
        this.profile = profile;
        this.mode = mode;
        this.tile = tile;
        this.generation = generation;
        this.id = id;
        this.item = item;
        this.rapid = rapid;
        this.replay = replay;
    }

    boolean matches(String profile, String mode, String tile) {
        return this.profile.equals(profile) && this.mode.equals(mode) && this.tile.equals(tile);
    }

    int indexIn(List<T> pool, Function<T, String> feedId) {
        if (pool != null) for (int i = 0; i < pool.size(); i++) {
            if (id.equals(feedId.apply(pool.get(i)))) return i;
        }
        return -1;
    }

    FullNextPlan<T> resolved(int generation, T item) {
        return new FullNextPlan<>(profile, mode, tile, generation, id, item, rapid, replay, discovery, recommendedAt);
    }
}
