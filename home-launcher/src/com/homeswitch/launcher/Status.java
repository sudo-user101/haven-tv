package com.homeswitch.launcher;

import android.content.Context;
import android.content.Intent;

/**
 * Tells Home Switch about things worth a line in Control Center's notifications
 * (signature-protected broadcast). Only sends when something actually changes.
 */
final class Status {
    private static int lastArtwork = -2;

    /** Artwork download percentage, or -1 when finished/idle. */
    static void artwork(Context c, int pct) {
        if (pct == lastArtwork || (pct >= 0 && lastArtwork >= 0 && Math.abs(pct - lastArtwork) < 5 && pct != 99)) return;
        lastArtwork = pct;
        Intent i = new Intent("com.homeswitch.tv.STATUS").setPackage("com.homeswitch.tv")
                .putExtra("key", "artwork")
                .putExtra("source", "Home");
        if (pct < 0) i.putExtra("clear", true);
        else i.putExtra("title", "Updating artwork").putExtra("text", pct + "% · new pictures for your home screen").putExtra("progress", pct);
        c.sendBroadcast(i, "com.homeswitch.permission.CONTROL");
    }
}
