package com.homeswitch.tv;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

final class OverlaySignal {
    private static final String CONTROL = "com.homeswitch.permission.CONTROL";
    private static final String ID = "overlayId";

    private OverlaySignal() {}

    static void open(Context context, Intent launch, String which) {
        long id = SystemClock.elapsedRealtimeNanos();
        launch.putExtra(ID, id);
        send(context, "open", which, id, false);
    }

    static void close(Context context, Intent launch, String which, boolean appOpened) {
        long id = launch.getLongExtra(ID, 0);
        if (id == 0) return;
        launch.removeExtra(ID);
        send(context, "close", which, id, appOpened);
    }

    private static void send(Context context, String state, String which, long id, boolean appOpened) {
        context.sendBroadcast(new Intent("com.homeswitch.launcher.OVERLAY")
                .setPackage("com.homeswitch.launcher")
                .putExtra("state", state).putExtra("which", which).putExtra(ID, id).putExtra("appOpened", appOpened), CONTROL);
    }
}
