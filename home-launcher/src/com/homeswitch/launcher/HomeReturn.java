package com.homeswitch.launcher;

/** Tracks whether an overlay pause can preserve the running home session. */
final class HomeReturn {
    private boolean soft, stopped;

    void pause(boolean overlay) { soft = overlay; }
    void overlayOpened() { if (!stopped) soft = true; }
    boolean soft() { return soft && !stopped; }

    void stop() {
        soft = false;
        stopped = true;
    }

    boolean resume() {
        boolean enter = stopped;
        stopped = soft = false;
        return enter;
    }

    static float remaining(float progress, boolean finished) {
        return finished ? 0f : 1f - progress;
    }
}
