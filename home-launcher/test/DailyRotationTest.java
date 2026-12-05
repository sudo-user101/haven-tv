package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.List;

/** Off-device checks for the daily preview rotation (run by scripts/test.sh). */
public final class DailyRotationTest {
    private static int checks;
    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        List<String> pool = new ArrayList<>();
        for (int i = 0; i < 60; i++) pool.add("v" + i);
        DailyRotation r = new DailyRotation();
        check(r.needsSet("2026-11-19"), "a new rotation needs a set");
        r.startDay("2026-11-19", pool);
        check(!r.needsSet("2026-11-19"), "set chosen for today");
        check(r.needsSet("2026-11-20"), "a new day needs a new set");
        check(r.inSet("v0") && r.inSet("v39") && !r.inSet("v40"), "keeps exactly 40");

        long t = 1_000_000L;
        check(r.eligible("v0", t), "fresh item is eligible");
        r.shown("v0", t);
        check(!r.eligible("v0", t + 60_000), "not again a minute later");
        check(r.eligible("v0", t + DailyRotation.SPACING_MS), "again after 2 hours");
        for (int i = 1; i <= DailyRotation.SPACING_ITEMS; i++) r.shown("v" + i, t + i);
        check(r.eligible("v0", t + 60_000), "again after 15 other previews");
        r.shown("v0", t + DailyRotation.SPACING_MS);
        r.shown("v0", t + 2 * DailyRotation.SPACING_MS);
        check(r.shownCount("v0") == 3, "counted three showings");
        check(!r.eligible("v0", t + 9 * DailyRotation.SPACING_MS), "never a fourth time");

        r.skippedFast("v20");
        check(!r.eligible("v20", t), "a quick skip doesn't come back today");
        r.watchedInFull("v21");
        check(!r.eligible("v21", t), "watched in full doesn't come back today");
        check(!r.eligible("v50", t), "items outside today's set are not eligible");

        DailyRotation back = DailyRotation.load(r.save());
        check(!back.needsSet("2026-11-19"), "day survives save/load");
        check(back.shownCount("v0") == 3 && !back.eligible("v20", t) && !back.eligible("v21", t), "history survives save/load");
        check(back.inSet("v39") && !back.inSet("v40"), "set survives save/load");
        check(DailyRotation.load("garbage\nshown\tx\tnotanumber").needsSet("2026-11-19"), "damaged text doesn't crash");
        System.out.println("DailyRotationTest: ALL PASSED (" + checks + " checks)");
    }
}
