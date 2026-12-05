package com.homeswitch.launcher;

/** A still may be hidden only by a completed, covering reveal. */
final class StillVisibility {
    private boolean fadeComplete;

    void revealed() { fadeComplete = true; }

    boolean restore() {
        boolean wasRevealed = fadeComplete;
        fadeComplete = false;
        return wasRevealed;
    }

    boolean hideLayers(boolean videoRevealed, boolean covers) {
        return fadeComplete && videoRevealed && covers;
    }

    boolean needsGuard(boolean videoRevealed, boolean hasArtwork, boolean visible) {
        return !videoRevealed && hasArtwork && (fadeComplete || !visible);
    }
}
