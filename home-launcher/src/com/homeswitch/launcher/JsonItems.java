package com.homeswitch.launcher;

import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;

final class JsonItems {
    static JSONObject object(JSONArray entries, int index, String source) {
        JSONObject value = entries == null ? null : entries.optJSONObject(index);
        if (value == null) skip(source, index);
        return value;
    }

    static void skip(String source, int index) {
        Log.w("HomeLauncher", "Skipping malformed " + source + " item at " + index);
    }
}
