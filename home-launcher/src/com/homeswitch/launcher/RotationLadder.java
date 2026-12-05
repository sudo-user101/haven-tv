package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.List;

/** Orders the cache, catalogue and cooldown stages for automatic full-screen picks. */
final class RotationLadder {
    interface Sources {
        List<List<ForYou.Item>> catalogue();
        FullRotation.Choice pick(List<ForYou.Item> items, FullRotation.Relaxed stage);
        int unseen(List<ForYou.Item> items);
        void refill();
        FullRotation.Choice replay(List<ForYou.Item> items);
    }

    static final class Result {
        final FullRotation.Choice choice;
        final ForYou.Item item;
        final int tier;
        final boolean replay;

        Result(FullRotation.Choice choice, ForYou.Item item, int tier, boolean replay) {
            this.choice = choice;
            this.item = item;
            this.tier = tier;
            this.replay = replay;
        }
    }

    static Result pick(List<ForYou.Item> cached, Sources sources) {
        FullRotation.Choice first = sources.pick(cached, FullRotation.Relaxed.NONE);
        if (first.item != null && sources.unseen(cached) >= FullRotation.REFILL_BELOW)
            return new Result(first, first.item, 0, false);

        List<List<ForYou.Item>> tiers = new ArrayList<>();
        tiers.add(cached);
        tiers.addAll(sources.catalogue());
        Result strict = first.item == null ? null : new Result(first, first.item, 0, false);
        for (int i = 1; strict == null && i < tiers.size(); i++) {
            if (tiers.get(i).isEmpty()) continue;
            FullRotation.Choice next = sources.pick(tiers.get(i), FullRotation.Relaxed.NONE);
            if (next.item != null) strict = new Result(next, next.item, i, false);
        }
        List<ForYou.Item> all = new ArrayList<>();
        for (List<ForYou.Item> tier : tiers) all.addAll(tier);
        if (strict == null || sources.unseen(all) < FullRotation.REFILL_BELOW) sources.refill();
        if (strict != null) return strict;
        for (FullRotation.Relaxed stage : new FullRotation.Relaxed[]{
                FullRotation.Relaxed.SHOWN_48H, FullRotation.Relaxed.SKIP}) {
            for (int i = 0; i < tiers.size(); i++) {
                if (tiers.get(i).isEmpty()) continue;
                FullRotation.Choice next = sources.pick(tiers.get(i), stage);
                if (next.item != null) return new Result(next, next.item, i, false);
            }
        }
        FullRotation.Choice replay = sources.replay(all);
        return new Result(replay, replay.item, -1, true);
    }
}
