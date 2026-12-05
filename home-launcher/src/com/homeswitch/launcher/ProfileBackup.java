package com.homeswitch.launcher;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.JsonWriter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Portable backup of profile-owned data and playback history. */
final class ProfileBackup {
    private static final int VERSION = 1, MAX_BYTES = 32 * 1024 * 1024;
    private static final String[] TABLES = {"playback", "feedback", "feedback_delta", "feedback_event"};
    private static final Set<String> PROFILE_KEYS = new HashSet<>(Arrays.asList(
            "dock", "hidden", "musicLyrics", "forYou", "previewMode", "musicDockMigrated"));

    private ProfileBackup() { }

    static void write(Context context, OutputStream output) throws Exception {
        List<AppPrefs.Profile> profiles = AppPrefs.profiles(context);
        SQLiteDatabase db = HistoryDb.get(context).getReadableDatabase();
        OutputStream limited = new OutputStream() {
            private int remaining = MAX_BYTES;
            @Override public void write(int value) throws IOException {
                if (remaining == 0) throw new IOException("Profile backup exceeds its size limit");
                output.write(value);
                remaining--;
            }
            @Override public void write(byte[] data, int start, int length) throws IOException {
                if (length > remaining) throw new IOException("Profile backup exceeds its size limit");
                output.write(data, start, length);
                remaining -= length;
            }
            @Override public void flush() throws IOException { output.flush(); }
        };
        try (JsonWriter json = new JsonWriter(new OutputStreamWriter(limited, StandardCharsets.UTF_8))) {
            json.beginObject().name("havenProfileBackup").value(VERSION).name("profiles").beginArray();
            for (AppPrefs.Profile profile : profiles) {
                json.beginObject().name("id").value(profile.id).name("name").value(profile.name)
                        .name("color").value(profile.color).name("settings");
                writePrefs(json, AppPrefs.p(context, profile.id), PROFILE_KEYS);
                json.name("modes");
                writePrefs(json, modes(context, profile.id), null);
                json.endObject();
            }
            json.endArray().name("history").beginObject();
            db.beginTransactionNonExclusive();
            try {
                for (String table : TABLES) {
                    json.name(table).beginArray();
                    for (AppPrefs.Profile profile : profiles) try (Cursor cursor = db.query(table, null,
                            "profile=?", new String[]{profile.id}, null, null, null)) {
                        while (cursor.moveToNext()) {
                            json.beginObject();
                            for (int i = 0; i < cursor.getColumnCount(); i++) {
                                String key = cursor.getColumnName(i);
                                if ("feedback_event".equals(table) && "id".equals(key)) continue;
                                json.name(key);
                                switch (cursor.getType(i)) {
                                    case Cursor.FIELD_TYPE_INTEGER: json.value(cursor.getLong(i)); break;
                                    case Cursor.FIELD_TYPE_FLOAT: json.value(cursor.getDouble(i)); break;
                                    case Cursor.FIELD_TYPE_STRING: json.value(cursor.getString(i)); break;
                                    default: json.nullValue();
                                }
                            }
                            json.endObject();
                        }
                    }
                    json.endArray();
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            json.endObject().endObject();
        }
    }

    static int restore(Context context, InputStream input) throws Exception {
        JSONObject backup = new JSONObject(new String(Net.readAll(input, MAX_BYTES), StandardCharsets.UTF_8));
        if (backup.getInt("havenProfileBackup") != VERSION) throw new IOException("Unsupported backup version");
        JSONArray profiles = backup.getJSONArray("profiles");
        if (profiles.length() == 0 || profiles.length() > 32) throw new IOException("Invalid profile count");
        JSONObject history = backup.getJSONObject("history");
        List<AppPrefs.Profile> merged = AppPrefs.profiles(context);
        Map<String, String> remap = new HashMap<>();
        int next = 1;
        for (AppPrefs.Profile existing : merged) next = Math.max(next, Integer.parseInt(existing.id.substring(1)) + 1);
        List<SharedPreferences.Editor> edits = new ArrayList<>();
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject original = profiles.getJSONObject(i);
            String oldId = original.getString("id"), name = original.getString("name");
            if (!oldId.matches("p[0-9]+") || remap.containsKey(oldId) || name.length() == 0 || name.length() > 100)
                throw new IOException("Invalid profile");
            String newId = "p" + next++;
            remap.put(oldId, newId);
            merged.add(new AppPrefs.Profile(newId, name + " (Restored)", original.getInt("color")));
            edits.add(preparePrefs(AppPrefs.p(context, newId), original.getJSONObject("settings"), PROFILE_KEYS));
            edits.add(preparePrefs(modes(context, newId), original.getJSONObject("modes"), null));
        }
        SQLiteDatabase db = HistoryDb.get(context).getWritableDatabase();
        db.beginTransaction();
        try {
            for (String table : TABLES) {
                String[] columns;
                try (Cursor cursor = db.query(table, null, "0", null, null, null, null)) {
                    columns = cursor.getColumnNames();
                }
                JSONArray rows = history.getJSONArray(table);
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.getJSONObject(i);
                    String profile = remap.get(row.getString("profile"));
                    if (profile == null) throw new IOException("History belongs to an unknown profile");
                    ContentValues values = new ContentValues();
                    for (String column : columns) {
                        if ("profile".equals(column) || "id".equals(column)) continue;
                        Object value = row.opt(column);
                        if (value == null || value == JSONObject.NULL) continue;
                        if (value instanceof Double) values.put(column, (Double) value);
                        else if (value instanceof Number) values.put(column, ((Number) value).longValue());
                        else if (value instanceof String) values.put(column, (String) value);
                        else throw new IOException("Invalid history value");
                    }
                    values.put("profile", profile);
                    if ("playback".equals(table)) values.put("id", UUID.randomUUID().toString());
                    db.insertOrThrow(table, null, values);
                }
            }
            for (SharedPreferences.Editor edit : edits)
                if (!edit.commit()) throw new IOException("Could not save profile settings");
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        AppPrefs.saveProfiles(context, merged);
        return remap.size();
    }

    private static SharedPreferences modes(Context context, String profile) {
        return context.getSharedPreferences("viewing_modes_" + profile, Context.MODE_PRIVATE);
    }

    private static void writePrefs(JsonWriter json, SharedPreferences prefs, Set<String> keys) throws IOException {
        json.beginObject();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (keys != null && !keys.contains(entry.getKey())) continue;
            Object value = entry.getValue();
            json.name(entry.getKey());
            if (value instanceof Boolean) json.value((Boolean) value);
            else if (value instanceof Number) json.value((Number) value);
            else if (value instanceof Set) {
                json.beginArray();
                for (Object element : (Set<?>) value) json.value((String) element);
                json.endArray();
            } else json.value((String) value);
        }
        json.endObject();
    }

    private static SharedPreferences.Editor preparePrefs(SharedPreferences prefs, JSONObject data, Set<String> allowed)
            throws Exception {
        SharedPreferences.Editor edit = prefs.edit().clear();
        Iterator<String> keys = data.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (allowed != null && !allowed.contains(key)) continue;
            Object value = data.get(key);
            if ("dock".equals(key) || "musicLyrics".equals(key) || "previewMode".equals(key)
                    || key.endsWith(".musicChannel") || key.endsWith(".listeningMode") || key.endsWith(".tastes")) {
                if (!(value instanceof String)) throw new IOException("Invalid setting: " + key);
            } else if ("forYou".equals(key) || "musicDockMigrated".equals(key) || "ownerMusicSeeded".equals(key)) {
                if (!(value instanceof Boolean)) throw new IOException("Invalid setting: " + key);
            }
            if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
            else if (value instanceof String) edit.putString(key, (String) value);
            else if (value instanceof Number) {
                if (key.endsWith(".visitStart")) edit.putLong(key, ((Number) value).longValue());
                else if (value instanceof Integer) edit.putInt(key, (Integer) value);
                else throw new IOException("Invalid preference number");
            } else if (value instanceof JSONArray && "hidden".equals(key)) {
                Set<String> set = new HashSet<>();
                JSONArray array = (JSONArray) value;
                for (int i = 0; i < array.length(); i++) set.add(array.getString(i));
                edit.putStringSet(key, set);
            } else throw new IOException("Invalid preference");
        }
        return edit;
    }
}
