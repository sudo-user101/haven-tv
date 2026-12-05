package com.homeswitch.launcher;

import org.json.JSONArray;
import org.json.JSONObject;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class IslandSources {
    private static final String ESP = "https://developer.sepush.co.za/business/2.0/";
    private static final String SPORTS = "https://www.thesportsdb.com/api/v1/json/123/";
    private static final String MAZE = "https://api.tvmaze.com/";
    private static long lastMazeRequest;

    private static String maze(String path) throws Exception {
        synchronized (IslandSources.class) {
            long remaining = 550 - (android.os.SystemClock.elapsedRealtime() - lastMazeRequest);
            if (remaining > 0) Thread.sleep(remaining);
            lastMazeRequest = android.os.SystemClock.elapsedRealtime();
        }
        return Net.get(MAZE + path, null);
    }

    static final class Choice {
        final String id, name, detail, badge;
        Choice(String id, String name, String detail) {
            this(id, name, detail, "");
        }

        Choice(String id, String name, String detail, String badge) {
            this.id = id;
            this.name = name;
            this.detail = detail;
            this.badge = badge;
        }
    }

    static JSONObject area(String token, String id) throws Exception {
        JSONObject area = esp(token, "area?id=" + Net.enc(id));
        area.getJSONArray("events");
        return area;
    }

    private static JSONObject esp(String token, String path) throws Exception {
        return new JSONObject(Net.getWithoutRedirects(ESP + path, Collections.singletonMap("Token", token)));
    }

    static JSONArray fixtures(String team, boolean results) throws Exception {
        JSONObject response = new JSONObject(Net.get(SPORTS
                + (results ? "eventslast" : "eventsnext") + ".php?id=" + Net.enc(team), null));
        String field = results ? "results" : "events";
        if (response.has(field) && response.isNull(field)) return new JSONArray();
        return response.getJSONArray(field);
    }

    static JSONObject nextEpisode(String show) throws Exception {
        JSONObject response = new JSONObject(maze("shows/" + Net.enc(show) + "?embed=nextepisode"));
        JSONObject embedded = response.optJSONObject("_embedded");
        JSONObject episode = embedded == null ? null : embedded.optJSONObject("nextepisode");
        return episode == null ? new JSONObject() : new JSONObject()
                .put("name", response.getString("name")).put("id", episode.getInt("id"))
                .put("date", episode.optString("airdate")).put("time", timestamp(episode.optString("airstamp")))
                .put("airtime", episode.optString("airtime"));
    }

    static List<Choice> search(String type, String query, String token) throws Exception {
        JSONArray rows;
        List<Choice> choices = new ArrayList<>();
        if ("area".equals(type)) {
            rows = esp(token, "areas_search?text=" + Net.enc(query)).getJSONArray("areas");
        } else if ("teams".equals(type)) {
            rows = new JSONObject(Net.get(SPORTS + "searchteams.php?t=" + Net.enc(query), null)).optJSONArray("teams");
        } else {
            rows = new JSONArray(maze("search/shows?q=" + Net.enc(query)));
        }
        if (rows == null) return choices;
        for (int i = 0; i < rows.length(); i++) {
            try {
                JSONObject row = rows.getJSONObject(i);
                if ("area".equals(type)) {
                    choices.add(new Choice(row.getString("id"), row.getString("name"), row.optString("region")));
                } else if ("teams".equals(type)) {
                    choices.add(new Choice(row.getString("idTeam"), row.getString("strTeam"),
                            label(row.optString("strSport"), row.optString("strCountry")), row.optString("strBadge", "")));
                } else {
                    JSONObject show = row.getJSONObject("show");
                    String premiered = show.optString("premiered");
                    JSONObject network = show.optJSONObject("network");
                    if (network == null) network = show.optJSONObject("webChannel");
                    choices.add(new Choice(show.getString("id"), show.getString("name"), label(
                            premiered.length() >= 4 ? premiered.substring(0, 4) : "",
                            network == null ? "" : network.optString("name"))));
                }
            } catch (org.json.JSONException error) {
                JsonItems.skip("Island search", i);
            }
        }
        return choices;
    }

    static Map<String, String> selection(String json) {
        Map<String, String> entries = new LinkedHashMap<>();
        try {
            JSONArray rows = new JSONArray(json);
            for (int i = 0; i < rows.length(); i++) {
                try {
                    JSONArray row = rows.getJSONArray(i);
                    entries.put(row.getString(0), row.getString(1));
                } catch (org.json.JSONException error) {
                    JsonItems.skip("Island selection", i);
                }
            }
        } catch (Exception ignored) {}
        return entries;
    }

    static String selection(Map<String, String> entries) {
        JSONArray rows = new JSONArray();
        for (Map.Entry<String, String> entry : entries.entrySet())
            rows.put(new JSONArray().put(entry.getKey()).put(entry.getValue()));
        return rows.toString();
    }

    static String label(String name, String detail) {
        return detail.isEmpty() || "null".equals(detail) ? name : name.isEmpty() ? detail : name + " · " + detail;
    }

    static long timestamp(String value) {
        try { return Instant.parse(value).toEpochMilli(); }
        catch (Exception ignored) {
            try { return LocalDateTime.parse(value).toInstant(ZoneOffset.UTC).toEpochMilli(); }
            catch (Exception invalid) { return -1; }
        }
    }
}
