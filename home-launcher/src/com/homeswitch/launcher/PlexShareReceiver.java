package com.homeswitch.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;

/**
 * Apex (the activity manager) asks for the Plex sign-in so it can watch the server without
 * a second plex.tv/link. Signature-protected: only apps signed with our key can ask.
 */
public class PlexShareReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        SharedPreferences p = c.getSharedPreferences("plex", Context.MODE_PRIVATE);
        Bundle b = new Bundle();
        for (String k : new String[]{"token", "server", "serverToken", "serverName", "clientId"}) {
            String v = p.getString(k, null);
            if (v != null) b.putString(k, v);
        }
        setResultExtras(b);
        setResultCode(p.getString("token", null) != null ? 1 : 0);
    }
}
