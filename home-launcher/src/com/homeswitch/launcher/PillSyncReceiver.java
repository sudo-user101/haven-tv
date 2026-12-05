package com.homeswitch.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.homeswitch.ui.PillLink;

import org.json.JSONObject;

public final class PillSyncReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (PillLink.SYNC.equals(intent.getAction())) publish(context);
    }

    static void publish(Context context) {
        AppPrefs.Profile profile = AppPrefs.current(context);
        Intent state = new Intent(PillLink.STATE).setPackage("com.homeswitch.tv")
                .putExtra("profile", profile.name).putExtra("profileColor", profile.color);
        SharedPreferences settings = AppPrefs.p(context);
        if (settings.getBoolean("island.weather", false) && settings.contains("island.latitude")) {
            String key = "weather." + settings.getFloat("island.latitude", 0)
                    + ":" + settings.getFloat("island.longitude", 0)
                    + ":" + settings.getBoolean(IslandInfo.RAIN, false);
            SharedPreferences cache = context.getSharedPreferences("island-cache", Context.MODE_PRIVATE);
            long fetched = cache.getLong(key + ".success", 0);
            if (fetched > 0) try {
                IslandWeather weather = new IslandWeather(new JSONObject(cache.getString(key + ".value", "")), fetched);
                state.putExtra("weather", weather.temperature).putExtra("weatherGlyph", weather.glyph)
                        .putExtra("weatherFetched", fetched);
            } catch (Exception ignored) {}
        }
        context.sendBroadcast(state, PillLink.CONTROL);
    }
}
