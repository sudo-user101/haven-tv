package com.homeswitch.airplay;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Reports connection state to the signature-protected Apex watchdog. */
public final class SessionReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!isOrderedBroadcast() || !"com.homeswitch.airplay.APEX_SESSION".equals(intent.getAction())) return;
        setResult(Activity.RESULT_OK, ReceiverService.activeSession() ? "active" : "idle", null);
    }
}
