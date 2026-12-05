package com.homeswitch.apps;

public final class AppsPress {
    public static final String REQUEST = "com.homeswitch.tv.ALL_APPS";
    public static final String VIEW = "com.homeswitch.launcher.ALL_APPS";
    public static final String CONTROL = "com.homeswitch.permission.CONTROL";
    public static final String ID = "requestId";
    public static final String TIME = "pressedAt";
    public static final String INPUT_TIME = "inputTime";
    public static final String SOURCE = "source";
    private static final long GUARD_MS = 600, DOUBLE_MS = 400;

    public enum Gesture { SINGLE, DOUBLE, IGNORE }

    public enum Action {
        OPEN("open"), CLOSE("close"), IGNORE("ignored-duplicate");

        public final String logName;
        Action(String logName) { this.logName = logName; }
    }

    private String lastId;
    private long lastPress = -1;

    private boolean awaitingSecond;

    public Gesture gesture(String id, long pressedAt, int repeat) {
        if (repeat > 0 || id == null || id.equals(lastId) || pressedAt <= lastPress)
            return Gesture.IGNORE;
        boolean pair = awaitingSecond && pressedAt - lastPress <= DOUBLE_MS;
        lastId = id;
        lastPress = pressedAt;
        awaitingSecond = !pair;
        return pair ? Gesture.DOUBLE : Gesture.SINGLE;
    }

    public void clearPair() { awaitingSecond = false; }

    public static boolean homeBranch(String activePackage, String launcher,
            boolean overlayWindow, boolean lastWasHome) {
        if (overlayWindow) return false;
        return activePackage == null ? lastWasHome : launcher.equals(activePackage);
    }

    public static Action action(boolean viewExists, long visibleSince, long pressedAt) {
        if (!viewExists) return Action.OPEN;
        return visibleSince >= 0 && pressedAt - visibleSince >= GUARD_MS ? Action.CLOSE : Action.IGNORE;
    }
}
