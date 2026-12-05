package com.homeswitch.launcher;

import java.util.Calendar;
import java.util.Arrays;
import java.util.Random;

public final class DayPartTest {
    public static void main(String[] args) {
        check(DayPart.clock(Calendar.FRIDAY, 359) == DayPart.LATE, "late ends at 06:00");
        check(DayPart.clock(Calendar.FRIDAY, 360) == DayPart.MORNING, "morning starts at 06:00");
        check(DayPart.clock(Calendar.FRIDAY, 660) == DayPart.AFTERNOON, "afternoon starts at 11:00");
        check(DayPart.clock(Calendar.FRIDAY, 1020) == DayPart.EVENING, "evening starts at 17:00");
        check(DayPart.clock(Calendar.FRIDAY, 1260) == DayPart.WEEKEND_NIGHT, "Friday night");
        check(DayPart.clock(Calendar.SUNDAY, 119) == DayPart.WEEKEND_NIGHT, "Saturday night spans midnight");
        check(DayPart.clock(Calendar.SUNDAY, 120) == DayPart.LATE, "night ends at 02:00");
        check(DayPart.clock(Calendar.FRIDAY, 0) == DayPart.NIGHT, "early Friday is Thursday night");

        check(DayPart.visit(700, DayPart.UNKNOWN_START, 990) == DayPart.MORNING, "unknown start uses six hours");
        check(DayPart.visit(720, DayPart.UNKNOWN_START, 990) == DayPart.VISIT_SOCIAL, "end of first quarter");
        check(DayPart.visit(902, 900, 990) == DayPart.MORNING, "short visit still has a fresh start");
        check(DayPart.visit(923, 900, 990) == DayPart.VISIT_SOCIAL, "middle of a short visit");
        check(DayPart.visit(930, 900, 990) == DayPart.WIND_DOWN, "last hour takes priority");
        check(DayPart.visit(955, 950, 990) == DayPart.WIND_DOWN, "under one hour starts in wind-down");
        check(DayPart.visit(990, 900, 990) == DayPart.NEUTRAL, "at departure");
        check(DayPart.visit(1000, 900, 990) == DayPart.NEUTRAL, "after departure");
        check(DayPart.visit(-60, -120, 90) == DayPart.VISIT_SOCIAL, "middle before midnight");
        check(DayPart.visit(0, -120, 90) == DayPart.VISIT_SOCIAL, "middle continues across midnight");
        check(DayPart.visit(30, -120, 90) == DayPart.WIND_DOWN, "wind-down after midnight");
        check(DayPart.visit(-60, DayPart.UNKNOWN_START, 120) == DayPart.VISIT_SOCIAL, "estimated start crosses midnight");

        check(DayPart.MORNING.music("R&B") > DayPart.MORNING.music("Rock"), "calm morning music");
        check(DayPart.WEEKEND_NIGHT.music("Hip-Hop") > DayPart.NIGHT.music("Hip-Hop"), "weekend energy");
        check(DayPart.MORNING.film("Comedy · Horror") == .6, "scary genres take priority");
        check(DayPart.VISIT_SOCIAL.film("Thriller") > 1, "thriller in the middle of a visit");
        check(DayPart.WIND_DOWN.withRuntime(DayPart.WIND_DOWN.film("Thriller"), 30) == .6,
                "short duration never cancels the scary penalty");
        check(DayPart.WIND_DOWN.withRuntime(1, 30) > DayPart.WIND_DOWN.withRuntime(1, 90), "short wind-down content");
        check(DayPart.MORNING.interest("student-life") > DayPart.EVENING.interest("student-life"), "morning interests");
        check(DayPart.EVENING.interest("restaurants") > DayPart.MORNING.interest("restaurants"), "evening interests");

        ForYou feed = new ForYou();
        ForYou.Item drama = new ForYou.Item("drama", "a", "Drama", "trailer", "tile", 0, 0, 0, .6);
        ForYou.Item comedy = new ForYou.Item("comedy", "b", "Comedy", "trailer", "tile", 0, 0, 0, 1.5);
        check(feed.pick(Arrays.asList(drama, comedy), null, 0, new Random(1)) == comedy, "mood ranks candidates");
        feed.liked.add("drama");
        check(feed.pick(Arrays.asList(drama, comedy), null, 0, new Random(1)) == drama, "liked prior still applies");
        feed.applyVote(new ForYou.Vote("comedy", -1, 1));
        check(feed.pick(Arrays.asList(comedy), null, 1, new Random(1)) == null, "dislike stays excluded");
        System.out.println("DayPartTest: ALL PASSED");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
