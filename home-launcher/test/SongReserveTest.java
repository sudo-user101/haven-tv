package com.homeswitch.launcher;

final class SongReserveTest {
    private static final long H = 3600_000L;

    public static void main(String[] args) {
        check(SongReserve.refillDelay(1, 8) == 20_000, "a shortage keeps retrying after repeated misses");
        check(SongReserve.refillDelay(1, 0) < SongReserve.refillDelay(2, 0), "urgency increases below two");
        check(SongReserve.refillDelay(3, 0) == 45_000, "a full queue needs only a periodic check");
        long now = 100 * H;
        SongReserve r = new SongReserve();
        check(r.add(entry("a", "ch1", now, "EVENING")), "add first");
        check(r.add(entry("b", "ch2", now, "EVENING")), "add second");
        check(!r.add(entry("a", "ch1", now, "EVENING")), "no duplicate ids");
        check(r.add(entry("c", "ch1", now, "EVENING")), "add third");
        check(r.full() && !r.add(entry("d", "ch3", now, "EVENING")), "holds exactly three");

        SongReserve copy = SongReserve.parse(r.serialize());
        check(copy.size() == 3 && copy.ids().equals(r.ids()), "survives a restart");
        SongReserve.Entry first = SongReserve.parse(r.serialize()).next(now, "EVENING", null);
        check(first != null && "a".equals(first.id) && "ch1".equals(first.channel) && first.temperature == .5,
                "fields round-trip in order");

        // Adapts: a song that no longer fits is skipped and discarded, the next fitting one plays.
        SongReserve.Entry next = copy.next(now, "EVENING", new SongReserve.Check() {
            @Override public boolean ok(SongReserve.Entry e) { return !e.id.equals("a"); }
        });
        check(next != null && "b".equals(next.id) && copy.size() == 2, "skips songs that no longer fit");
        check(copy.next(now, "EVENING", null) == next, "asking twice hands out the same song");
        SongReserve.Entry after = copy.next(now, "EVENING", new SongReserve.Check() {
            @Override public boolean ok(SongReserve.Entry e) { return !e.id.equals("b"); } // b has now played
        });
        check(after != null && "c".equals(after.id) && copy.size() == 1, "played song leaves the plan");

        // Adapts: planned for another part of the day, or too old → re-planned.
        SongReserve day = SongReserve.parse(r.serialize());
        check(day.next(now, "MORNING", null) == null && day.size() == 0, "different part of day is dropped");
        SongReserve old = SongReserve.parse(r.serialize());
        check(old.next(now + SongReserve.MAX_AGE + 1, "EVENING", null) == null, "old plan is dropped");
        SongReserve clock = SongReserve.parse(r.serialize());
        check(clock.next(now - 1, "EVENING", null) == null, "clock moved backwards drops plan");

        // Dislike drops that artist's planned songs only.
        SongReserve dis = SongReserve.parse(r.serialize());
        check(dis.dropChannel("ch1") == 2 && dis.ids().contains("b") && dis.size() == 1, "dislike drops artist");
        check(dis.dropChannel("") == 0 && dis.dropChannel(null) == 0, "unknown channel drops nothing");

        SongReserve pr = SongReserve.parse(r.serialize());
        check(pr.prune(now, "EVENING", new SongReserve.Check() {
            @Override public boolean ok(SongReserve.Entry e) { return !e.id.equals("b"); }
        }) == 1 && pr.size() == 2, "prune removes only unfit");

        check(!new SongReserve().add(new SongReserve.Entry("x\ty", "{}", "", now, null, 1)), "rejects unsafe id");
        check(SongReserve.parse("garbage\nmore\tgarbage").size() == 0, "corrupt storage is ignored");
        check(SongReserve.parse(null).size() == 0 && SongReserve.parse("").size() == 0, "empty storage");
        SongReserve noPart = new SongReserve();
        noPart.add(new SongReserve.Entry("z", "{}", "", now, null, 1));
        check(SongReserve.parse(noPart.serialize()).next(now, null, null) != null, "no day part round-trips");
        System.out.println("Song reserve planning, adaptation and storage passed.");
    }

    private static SongReserve.Entry entry(String id, String channel, long at, String part) {
        return new SongReserve.Entry(id, "{\"title\":\"song " + id + "\\tx\"}", channel, at, part, .5);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
