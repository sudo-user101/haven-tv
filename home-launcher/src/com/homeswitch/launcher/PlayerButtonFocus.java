package com.homeswitch.launcher;

/**
 * Remote focus and OK ownership for the full-screen pill.
 *
 * Player: the expanded pill keeps one quiet row — Previous (in the circle) and Next. ▲ raises a tray above it
 * with Like, Dislike, Info and Mute (plus CC on videos and Bookmark on titles); ▼ tucks the tray away.
 * End card ({@code first == BOOKMARK}): a single row of Bookmark, Like and Dislike.
 */
final class PlayerButtonFocus {
    static final int NONE = -1, PREVIOUS = 0, NEXT = 1, MUTE = 2, CAPTIONS = 3, MORE = 4, BOOKMARK = 5;
    static final int LIKE = 6, DISLIKE = 7, MODE = 8, LIKED = 9;
    private boolean modeAvailable;
    static final long HOLD_MS = 5000;

    private final int first;

    PlayerButtonFocus() { this(PREVIOUS); }

    PlayerButtonFocus(int first) { this.first = first; }

    private int focused = NONE, pressed = NONE;
    private boolean ownsOk, bookmarkAvailable, feedbackAvailable, captionsShown = true, tray;

    private boolean card() { return first == BOOKMARK; }

    /** The buttons the remote can reach right now, left to right. */
    int[] row() {
        int[] out = new int[8];
        int n = 0;
        if (card()) {
            if (bookmarkAvailable) out[n++] = BOOKMARK;
            out[n++] = LIKE;
            out[n++] = DISLIKE;
        } else if (!tray) {
            out[n++] = PREVIOUS;
            out[n++] = NEXT;
        } else {
            if (feedbackAvailable) { out[n++] = LIKE; out[n++] = DISLIKE; }
            if (modeAvailable) out[n++] = MODE;
            if (!captionsShown) out[n++] = MUTE; // Queue in music
            if (modeAvailable) out[n++] = LIKED;
            out[n++] = MORE;
            if (captionsShown) out[n++] = MUTE;
            if (captionsShown) out[n++] = CAPTIONS;
            if (bookmarkAvailable) out[n++] = BOOKMARK;
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /** The tray's buttons in display order, whether or not it is open. */
    int[] trayButtons() {
        boolean open = tray;
        tray = true;
        int[] out = card() ? new int[0] : row();
        tray = open;
        return out;
    }

    boolean trayOpen() { return tray; }

    private void keepReachable() {
        if (focused == NONE) return;
        int[] row = row();
        for (int button : row) if (button == focused) return;
        focused = row.length == 0 ? NONE : row[0];
        pressed = NONE;
    }

    /** Music has no captions, so its tray leaves the CC button out entirely. */
    void captionsShown(boolean shown) {
        captionsShown = shown;
        keepReachable();
    }

    void modeAvailable(boolean available) {
        modeAvailable = available;
        keepReachable();
    }

    void bookmarkAvailable(boolean available) {
        bookmarkAvailable = available;
        keepReachable();
    }

    void feedbackAvailable(boolean available) {
        feedbackAvailable = available;
        keepReachable();
    }

    int focused() { return focused; }
    int pressed() { return pressed; }
    boolean ownsOk() { return ownsOk; }
    boolean routesOk() { return focused != NONE || ownsOk; }

    /** Focus the main row (Previous first; Bookmark or Like on the end card). */
    void enter() {
        if (focused != NONE) return;
        tray = false;
        focused = row()[0];
    }

    /** Focus a specific button, opening the tray when it lives there. */
    void focus(int button) {
        if (!card()) tray = button != PREVIOUS && button != NEXT;
        focused = button;
        pressed = NONE;
        keepReachable();
    }

    enum Vertical { SHOW, HIDE, OPEN_TRAY, CLOSE_TRAY, EXIT }

    Vertical vertical(boolean up, boolean playerVisible) {
        if (!playerVisible && focused == NONE) return up ? Vertical.SHOW : Vertical.EXIT;
        if (up) {
            if (tray) return Vertical.OPEN_TRAY;          // already up: nothing further above
            tray = true;
            focused = row()[0];
            pressed = NONE;
            return Vertical.OPEN_TRAY;
        }
        if (tray) {
            tray = false;
            focused = pressed = NONE;
            return Vertical.CLOSE_TRAY;
        }
        leave();
        return Vertical.HIDE;
    }

    void move(int direction) {
        if (focused == NONE) return;
        int[] row = row();
        int at = 0;
        while (at < row.length && row[at] != focused) at++;
        int next = at == row.length ? row[0] : row[Math.max(0, Math.min(row.length - 1, at + direction))];
        if (next != focused) pressed = NONE;
        focused = next;
    }

    void leave() {
        focused = pressed = NONE;
        tray = false;
    }

    void reset() {
        leave();
        ownsOk = false;
    }

    void okDown(boolean repeat) {
        if (repeat || focused == NONE || ownsOk) return;
        ownsOk = true;
        pressed = focused;
    }

    int okUp(boolean cancelled) {
        int action = ownsOk && !cancelled && focused == pressed ? pressed : NONE;
        pressed = NONE;
        ownsOk = false;
        return action;
    }
}
