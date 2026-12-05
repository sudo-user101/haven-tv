package com.homeswitch.launcher;

import com.homeswitch.ui.PillSlotState;

import static com.homeswitch.ui.PillSlotState.Content.*;
import static com.homeswitch.ui.PillSlotState.Context.*;
import static com.homeswitch.ui.PillSlotState.Preview.*;

public final class PillSlotStateTest {
    private static void expect(PillSlotState.Content expected, PillSlotState.Context context,
                               PillSlotState.Preview preview, boolean sleep) {
        PillSlotState.Content actual = PillSlotState.content(context, preview, sleep);
        if (actual != expected) throw new AssertionError(context + " / " + preview + " / " + sleep
                + ": expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) {
        previewLabels();

        expect(PROFILE, AMBIENT, INACTIVE, false);
        expect(PLAY, AMBIENT, PLAYING, false);
        expect(PAUSE, AMBIENT, LOADING, false);
        expect(PLAY, AMBIENT, PAUSED, false);
        expect(KIND, GENRE, INACTIVE, false);
        expect(PLAY, GENRE, PLAYING, false);
        expect(PAUSE, GENRE, LOADING, false);
        expect(PLAY, GENRE, IMMINENT, false);
        expect(PAUSE, GENRE, OPENING, false);
        expect(PLAY, GENRE, PAUSED, false);
        expect(PROFILE, AMBIENT, OPENING, false);
        expect(PERSON, CAST, PLAYING, false);
        expect(COVER, NOW_PLAYING, PAUSED, false);
        expect(THUMBNAIL, CAMERA, PLAYING, false);
        expect(PillSlotState.Content.ALERT, PillSlotState.Context.ALERT, PLAYING, false);
        for (PillSlotState.Context context : PillSlotState.Context.values()) {
            for (PillSlotState.Preview preview : PillSlotState.Preview.values()) {
                expect(COUNTDOWN, context, preview, true);
            }
        }
        expect(PROFILE, AMBIENT, INACTIVE, false);
        System.out.println("Pill slot state mapping passed.");
    }
    private static void previewLabels() {
        String kind = "Movie", genre = "Drama · Comedy";
        if (!kind.equals(PillSlotState.previewLabel(kind, genre, .499f))
                || !genre.equals(PillSlotState.previewLabel(kind, genre, .5f))
                || !genre.equals(PillSlotState.previewLabel(kind, genre, .85f))
                || !kind.equals(PillSlotState.previewLabel(kind, null, 1f))) {
            throw new AssertionError("Choose the genre at halfway if it is known");
        }

        Island island = new Island();
        Island.Activity first = new Island.Activity("kind", Island.Kind.CONTEXT, 0, null,
                kind, null, null, 0, Long.MAX_VALUE, PillSlotState.PREVIEW_LABEL_MIN_MS);
        Island.Activity second = new Island.Activity("genre", Island.Kind.CONTEXT, 0, null,
                genre, null, null, 0, Long.MAX_VALUE, PillSlotState.PREVIEW_LABEL_MIN_MS);
        island.put(first);
        if (island.update(0, true) != null || island.update(3300) != first)
            throw new AssertionError("Start the label when the time state ends");
        island.remove(first.id);
        island.put(second);
        if (island.update(4199) != first || island.wake() != 4200 || island.update(4200) != second)
            throw new AssertionError("Keep the visible label for at least 900 ms");
    }
}
