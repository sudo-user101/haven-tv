package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

final class ModeVideoPolicyTest {
    public static void main(String[] args) {
        check(ModeVideoPolicy.deepTech("blocked", "Weekend update", Collections.singleton("blocked")), "channel block");
        check(ModeVideoPolicy.deepTech("unknown", "A new GPU benchmark", Collections.<String>emptySet()), "deep tech words");
        check(ModeVideoPolicy.deepTech(null, "LINUX: What changed?", Collections.<String>emptySet()), "case and punctuation");
        check(!ModeVideoPolicy.deepTech(null, "Scuba, hairdos and codington", Collections.<String>emptySet()), "whole words");
        check(ModeVideoPolicy.withinDuration(0, 600) && ModeVideoPolicy.withinDuration(600, 600), "unknown and ten minutes");
        check(!ModeVideoPolicy.withinDuration(601, 600) && ModeVideoPolicy.withinDuration(601, 0), "duration limit");
        List<String> general = new ArrayList<>(), tech = new ArrayList<>();
        for (int i = 0; i < 30; i++) { general.add("general" + i); tech.add("tech" + i); }
        List<String> pool = ModeVideoPolicy.spread(Arrays.asList(tech, general), new double[]{.15, 1}, 20);
        int count = 0;
        for (int i = 0; i < pool.size(); i++) {
            if (pool.get(i).startsWith("tech")) count++;
            check(count <= Math.floor((i + 1) * .15), "maximum share for truncated additions");
        }
        check(pool.size() == 20 && count == 3 && "tech0".equals(pool.get(6))
                && "tech1".equals(pool.get(13)), "limited items spread through additions");
        check(ModeVideoPolicy.spread(Arrays.asList(tech, Collections.<String>emptyList()), new double[]{.15, 1}, 20).isEmpty(),
                "normal fallback can fill a mode with only a capped card");
        Function<String, String> identity = new Function<String, String>() {
            @Override public String apply(String item) { return item; }
        };
        List<String> mixed = ModeVideoPolicy.mix(Arrays.asList("a", "b", "c", "d", "e", "f", "g", "h"),
                Arrays.asList("b", "x", "x", "y", "extra 1", "extra 2"), 4, 15, identity);
        check(mixed.equals(Arrays.asList("a", "b", "c", "d", "x", "e", "f", "g", "h", "y")), "4 to 1 after deduping");
        check(ModeVideoPolicy.mix(Collections.<String>emptyList(), general, 4, 10, identity).size() == 10,
                "fallback when the mode has no picks");
        System.out.println("Mode video filtering and mix passed.");
    }

    private static void check(boolean ok, String text) {
        if (!ok) throw new AssertionError(text);
    }
}
