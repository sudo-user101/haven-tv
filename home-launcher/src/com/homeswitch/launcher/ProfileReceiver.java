package com.homeswitch.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Signature-protected profile requests from Control Center. */
public class ProfileReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        String id = i.getStringExtra("switch");
        if (id != null) AppPrefs.switchTo(c, id);
        else AppPrefs.syncProfiles(c);
    }
}
