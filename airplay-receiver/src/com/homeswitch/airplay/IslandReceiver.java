package com.homeswitch.airplay;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class IslandReceiver extends BroadcastReceiver {
    private static final String CONTROL = "com.homeswitch.permission.CONTROL";
    private static String sender;
    private static boolean codeVisible;

    static synchronized void mirror(Context context, String name) {
        sender = name;
        sendMirror(context);
    }

    static synchronized void code(Context context, boolean visible) {
        if (codeVisible == visible) return;
        codeVisible = visible;
        sendCode(context);
    }

    private static Intent item(String state) {
        return new Intent("com.homeswitch.launcher.ISLAND").setPackage("com.homeswitch.launcher")
                .putExtra("id", "airplay").putExtra("state", state);
    }

    private static void sendMirror(Context context) {
        context.sendBroadcast(item(sender == null ? "end" : "start").putExtra("sender", sender), CONTROL);
    }

    private static void sendCode(Context context) {
        context.sendBroadcast(item(codeVisible ? "start" : "end").putExtra("codeVisible", true), CONTROL);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!"com.homeswitch.ISLAND_SYNC".equals(intent.getAction())) return;
        synchronized (IslandReceiver.class) {
            sendMirror(context);
            sendCode(context);
        }
    }
}
