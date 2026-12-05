package com.homeswitch.launcher;

public final class PlayerButtonFocusTest {
    public static void main(String[] args) {
        PlayerButtonFocus row = new PlayerButtonFocus();
        row.feedbackAvailable(true);
        row.move(1);
        row.okDown(false);
        check(row.focused() == PlayerButtonFocus.NONE && !row.ownsOk(), "unfocused keys belong to playback");

        check(row.vertical(false, false) == PlayerButtonFocus.Vertical.EXIT, "Down with controls hidden exits");
        check(row.vertical(true, false) == PlayerButtonFocus.Vertical.SHOW && row.focused() == PlayerButtonFocus.NONE,
                "Up with controls hidden opens the player");

        // Main row: Previous (in the circle) and Next.
        row.focus(PlayerButtonFocus.PREVIOUS);
        check(!row.trayOpen() && row.focused() == PlayerButtonFocus.PREVIOUS, "Left lands on Previous");
        row.move(-1);
        check(row.focused() == PlayerButtonFocus.PREVIOUS, "Left clamps at Previous");
        row.okDown(false);
        row.okDown(true);
        check(row.pressed() == PlayerButtonFocus.PREVIOUS && row.ownsOk(), "OK holds the focused button");
        check(row.okUp(false) == PlayerButtonFocus.PREVIOUS, "OK release activates Previous once");
        check(row.okUp(false) == PlayerButtonFocus.NONE, "extra release does not activate");
        row.move(1);
        check(row.focused() == PlayerButtonFocus.NEXT, "Right moves to Next");
        row.move(1);
        check(row.focused() == PlayerButtonFocus.NEXT, "the main row is only Previous and Next");
        row.okDown(false);
        check(row.okUp(false) == PlayerButtonFocus.NEXT, "OK activates Next");

        // ▲ raises the tray: Like, Dislike, Info, Mute, CC.
        check(row.vertical(true, true) == PlayerButtonFocus.Vertical.OPEN_TRAY && row.trayOpen()
                && row.focused() == PlayerButtonFocus.LIKE, "Up opens the tray at Like");
        int[] order = {PlayerButtonFocus.LIKE, PlayerButtonFocus.DISLIKE, PlayerButtonFocus.MORE,
                PlayerButtonFocus.MUTE, PlayerButtonFocus.CAPTIONS};
        for (int i = 1; i < order.length; i++) {
            row.move(1);
            check(row.focused() == order[i], "tray order " + i);
        }
        row.move(1);
        check(row.focused() == PlayerButtonFocus.CAPTIONS, "Right clamps at the end of the tray");
        check(row.vertical(true, true) == PlayerButtonFocus.Vertical.OPEN_TRAY && row.trayOpen(),
                "Up in the tray stays put");
        row.okDown(false);
        check(row.vertical(false, true) == PlayerButtonFocus.Vertical.CLOSE_TRAY && !row.trayOpen()
                && row.focused() == PlayerButtonFocus.NONE, "Down returns to the middle of the player");
        check(row.okUp(false) == PlayerButtonFocus.NONE, "closing the tray cancels a held OK");
        check(row.vertical(false, true) == PlayerButtonFocus.Vertical.HIDE && row.focused() == PlayerButtonFocus.NONE,
                "Down from the main row hides the controls");
        check(row.vertical(true, true) == PlayerButtonFocus.Vertical.OPEN_TRAY && row.focused() == PlayerButtonFocus.LIKE,
                "Up from the open player goes straight to the tray");
        row.okDown(false);
        row.move(1);
        check(row.okUp(false) == PlayerButtonFocus.NONE, "moving invalidates a pending OK");

        row.modeAvailable(true);
        row.focus(PlayerButtonFocus.DISLIKE);
        row.move(1);
        check(row.focused() == PlayerButtonFocus.MODE, "Listening mode sits beside Dislike");
        row.okDown(false);
        check(row.okUp(false) == PlayerButtonFocus.MODE, "OK opens the music mode picker");
        row.move(1);
        check(row.focused() == PlayerButtonFocus.LIKED, "Liked songs sits beside the combined control when captions are shown");
        row.okDown(false);
        check(row.okUp(false) == PlayerButtonFocus.LIKED, "OK opens Liked Songs");
        row.modeAvailable(false);
        row.focus(PlayerButtonFocus.DISLIKE);

        // Availability changes keep focus on a reachable button.
        row.feedbackAvailable(false);
        check(row.row()[0] == PlayerButtonFocus.MORE && row.focused() == PlayerButtonFocus.MORE,
                "without Like/Dislike the tray starts at Info");
        row.bookmarkAvailable(true);
        for (int i = 0; i < 5; i++) row.move(1);
        check(row.focused() == PlayerButtonFocus.BOOKMARK, "titles end the tray with Bookmark");
        row.bookmarkAvailable(false);
        check(row.focused() == PlayerButtonFocus.MORE, "an unavailable Bookmark moves focus to the tray start");
        row.focus(PlayerButtonFocus.MORE);
        check(row.trayOpen() && row.focused() == PlayerButtonFocus.MORE, "closing the info sheet returns to Info");
        row.reset();
        check(!row.routesOk() && row.focused() == PlayerButtonFocus.NONE && !row.trayOpen(),
                "leaving full screen resets the controls");

        PlayerButtonFocus card = new PlayerButtonFocus(PlayerButtonFocus.BOOKMARK);
        card.feedbackAvailable(true);
        card.bookmarkAvailable(true);
        card.enter();
        card.move(-1);
        check(card.focused() == PlayerButtonFocus.BOOKMARK, "The end card starts at Bookmark and Left clamps");
        card.move(1);
        card.okDown(false);
        check(card.okUp(false) == PlayerButtonFocus.LIKE, "The end card activates Like from the feedback row");
        card.bookmarkAvailable(false);
        card.move(-1);
        check(card.focused() == PlayerButtonFocus.LIKE, "The end card skips an unavailable Bookmark");

        PlayerButtonFocus song = new PlayerButtonFocus();
        song.feedbackAvailable(true);
        song.captionsShown(false);
        song.modeAvailable(true);
        song.vertical(true, true);
        song.focus(PlayerButtonFocus.MODE);
        song.move(1);
        check(song.focused() == PlayerButtonFocus.MUTE, "Queue sits immediately after Station and Mood");
        song.move(1);
        check(song.focused() == PlayerButtonFocus.LIKED, "Liked Songs follows Queue");
        for (int i = 0; i < 6; i++) song.move(1);
        check(song.focused() == PlayerButtonFocus.MORE, "Music tray ends at Info, no CC");
        check(song.trayButtons().length == 6, "Music tray: Like, Dislike, Station and Mood, Queue, Liked Songs, Info");
        PlayerButtonFocus switched = new PlayerButtonFocus();
        switched.focus(PlayerButtonFocus.CAPTIONS);
        check(switched.focused() == PlayerButtonFocus.CAPTIONS, "Videos keep CC");
        switched.captionsShown(false);
        check(switched.focused() == PlayerButtonFocus.MUTE, "Focus moves to Queue when a song starts");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
