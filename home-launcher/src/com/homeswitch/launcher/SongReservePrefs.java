package com.homeswitch.launcher;

import android.content.Context;
import android.content.SharedPreferences;

/** Keeps each profile + mode's {@link SongReserve} across sleep, app switches and restarts. */
final class SongReservePrefs {
    private static final String PREFS = "song-reserve";

    private SongReservePrefs() {}

    static synchronized SongReserve load(Context context, String scope) {
        return SongReserve.parse(prefs(context).getString(scope, null));
    }

    static synchronized void save(Context context, String scope, SongReserve reserve) {
        prefs(context).edit().putString(scope, reserve.serialize()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
