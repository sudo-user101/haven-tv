package com.homeswitch.launcher;

import com.homeswitch.ui.Glyph;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.homeswitch.launcher.IslandInfoRules.HOUR;
import static com.homeswitch.launcher.IslandInfoRules.MINUTE;

final class IslandInfo {
    static final String LOAD = "island.load", AREA = "island.area", TOKEN = "island.espToken",
            SPORTS = "island.sports", TEAMS = "island.teams", EPISODES = "island.episodes",
            SHOWS = "island.shows", RAIN = "island.rain";
    private static final Pattern STAGE = Pattern.compile("stage\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final String PREFIX = "info:";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private final Context context;
    private final Island island;
    private final IslandCache cache;
    private final Runnable changed;
    private final Map<String, Acknowledge> queued = new HashMap<>();
    private final Map<String, Badge> badges = new HashMap<>();
    private final Set<String> active = new HashSet<>(), next = new HashSet<>();
    private final Glyph bolt = new Glyph(Glyph.BOLT, null), ball = new Glyph(Glyph.BALL, null),
            tv = new Glyph(Glyph.PLAY, null), rain = new Glyph(Glyph.RAIN, null);
    private SharedPreferences prefs;
    private String profile, today;
    private long now, tick, midnight, morning, noon;
    private ZoneId zone;
    private boolean publish;

    private interface Acknowledge { void save(SharedPreferences.Editor edit); }

    private static final class Badge {
        Bitmap bitmap;
        boolean busy;
        int failures;
        long failed;
    }

    IslandInfo(Context context, Island island, Runnable changed) {
        this.context = context.getApplicationContext();
        this.island = island;
        this.changed = changed;
        cache = new IslandCache(context);
    }

    void update(Set<String> history, IslandWeather weather) {
        update(history, weather, true);
    }

    void prefetch(Set<String> history) {
        update(history, null, false);
    }

    boolean pending() { return cache.awaiting(changed); }

    void hide() {
        for (String id : active) island.remove(id);
        active.clear();
        queued.clear();
    }

    private void update(Set<String> history, IslandWeather weather, boolean publish) {
        this.publish = publish;
        String current = AppPrefs.currentId(context);
        if (!current.equals(profile)) {
            hide();
            profile = current;
        }
        prefs = AppPrefs.p(context);
        now = System.currentTimeMillis();
        tick = SystemClock.uptimeMillis();
        zone = ZoneId.systemDefault();
        LocalDate date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        today = date.toString();
        midnight = date.atStartOfDay(zone).toInstant().toEpochMilli();
        morning = date.atTime(8, 0).atZone(zone).toInstant().toEpochMilli();
        noon = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli();
        next.clear();
        if (prefs.getBoolean(LOAD, false)) load();
        if (prefs.getBoolean(SPORTS, false)) sports();
        if (prefs.getBoolean(EPISODES, false)) episodes(history);
        if (prefs.getBoolean(RAIN, false) && weather != null) rain(weather);
        for (String id : active) if (!next.contains(id)) {
            if (!id.equals(island.shownAlertId()) || queued.containsKey(id)) island.remove(id);
            queued.remove(id);
        }
        active.clear();
        active.addAll(next);
    }

    private void load() {
        final String token = prefs.getString(TOKEN, "");
        final String area = prefs.getString(AREA, "");
        if (area.isEmpty() || token.isEmpty()) return;
        String key = "load." + profile + "." + area + "." + prefs.getLong(TOKEN + ".revision", 0);
        JSONObject data = cache.read(key, now, 2 * HOUR, now - 2 * HOUR + 1,
                new IslandCache.Fetch() { @Override public JSONObject get(JSONObject previous) throws Exception {
                    return IslandSources.area(token, area);
                } }, changed);
        if (data == null || !publish) return;
        JSONArray events = data.optJSONArray("events");
        if (events == null) return;
        JSONObject event = null;
        long start = Long.MAX_VALUE, end = 0;
        for (int i = 0; i < events.length(); i++) {
            JSONObject item = JsonItems.object(events, i, "load-shedding event");
            if (item == null) continue;
            long from = IslandSources.timestamp(item.optString("start"));
            long until = IslandSources.timestamp(item.optString("end"));
            if (from > 0 && until > now && until > from && from < start) {
                event = item;
                start = from;
                end = until;
            }
        }
        final String stageKey = LOAD + ".stage." + area;
        if (event == null) {
            if (events.length() == 0 && prefs.getInt(stageKey, -1) != 0) prefs.edit().putInt(stageKey, 0).apply();
            return;
        }
        Matcher matcher = STAGE.matcher(event.optString("note"));
        final int stage = matcher.find() && matcher.group(1).length() < 3 ? Integer.parseInt(matcher.group(1)) : 0;
        int previousStage = prefs.getInt(stageKey, -1);
        if (previousStage < 0 && stage > 0) prefs.edit().putInt(stageKey, stage).apply();
        if (previousStage >= 0 && stage > 0 && stage != previousStage) {
            alert("stage:" + area + ":" + stage + ":" + start,
                    "Load-shedding Stage " + stage + " from " + time(start), bolt, new Acknowledge() {
                        @Override public void save(SharedPreferences.Editor edit) { edit.putInt(stageKey, stage); }
                    });
        }
        String text = IslandInfoRules.loadShedding(now, start, end, stage, time(end));
        if (text != null) live("load", text, bolt, end, 2);
    }

    private void sports() {
        Set<String> seen = new HashSet<>();
        Set<String> teams = IslandSources.selection(prefs.getString(TEAMS, "")).keySet();
        for (final boolean results : new boolean[]{true, false}) {
            for (final String team : teams) {
                JSONObject data = cache.read("sports." + team + "." + results, now, 3 * HOUR,
                        now - 3 * HOUR + 1, new IslandCache.Fetch() {
                    @Override public JSONObject get(JSONObject previous) throws Exception {
                        JSONArray fixtures = IslandSources.fixtures(team, results);
                        if (!results && previous != null) retainStarted(fixtures, previous.optJSONArray("events"));
                        return new JSONObject().put("events", fixtures);
                    }
                }, changed);
                if (data == null || !publish) continue;
                JSONArray events = data.optJSONArray("events");
                for (int i = 0; events != null && i < events.length(); i++)
                    sportEvent(JsonItems.object(events, i, "sports event"), team, results, seen);
            }
        }
    }

    private static void retainStarted(JSONArray fresh, JSONArray old) {
        long now = System.currentTimeMillis();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < fresh.length(); i++) {
            JSONObject event = fresh.optJSONObject(i);
            if (event != null) ids.add(event.optString("idEvent"));
        }
        for (int i = 0; old != null && i < old.length(); i++) {
            JSONObject event = old.optJSONObject(i);
            if (event == null) continue;
            long start = kickoff(event);
            if (start <= now && start + 2 * HOUR > now && ids.add(event.optString("idEvent"))) fresh.put(event);
        }
    }

    private static long kickoff(JSONObject event) {
        long stamp = IslandSources.timestamp(event.optString("strTimestamp"));
        return stamp > 0 ? stamp : IslandSources.timestamp(event.optString("dateEvent") + "T" + event.optString("strTime"));
    }

    private void sportEvent(JSONObject event, String team, boolean results, Set<String> seen) {
        if (event == null || "yes".equalsIgnoreCase(event.optString("strPostponed"))) return;
        long start = kickoff(event);
        String id = event.optString("idEvent"), home = event.optString("strHomeTeam"), away = event.optString("strAwayTeam");
        if (start <= 0 || id.isEmpty() || home.isEmpty() || away.isEmpty() || seen.contains(id)) return;
        int homeScore = event.optInt("intHomeScore", -1), awayScore = event.optInt("intAwayScore", -1);
        boolean finalScore = results && now >= start && now < start + 6 * HOUR && homeScore >= 0 && awayScore >= 0;
        boolean live = now >= start - HOUR && now < start + 2 * HOUR;
        if (!live && !finalScore) return;
        seen.add(id);
        String badgeUrl = event.optString(team.equals(event.optString("idHomeTeam")) ? "strHomeTeamBadge" : "strAwayTeamBadge");
        if (!badgeUrl.startsWith("https://")) badgeUrl = prefs.getString(TEAMS + ".badge." + team, "");
        Object icon = badge(badgeUrl);
        if (finalScore) alert("ft:" + id, "FT " + home + " " + homeScore + "–" + awayScore + " " + away, icon, null);
        else live("sport:" + id, home + " v " + away + " · " + (now >= start ? "Live"
                : IslandInfoRules.minutesUntil(start, now) + " min"), icon, start + 2 * HOUR, 1);
    }

    private Object badge(String url) {
        if (!url.startsWith("https://")) return ball;
        Badge state = badges.get(url);
        if (state == null) {
            state = new Badge();
            badges.put(url, state);
        }
        if (state.bitmap != null) return state.bitmap;
        if (!state.busy && Backoff.mayRetry(state.failed, state.failures, now)) {
            final Badge pending = state;
            pending.busy = true;
            Images.get(context).loadSmall(url, 48, new Images.Callback() {
                @Override public void onLoaded(Bitmap bitmap) {
                    pending.busy = false;
                    pending.bitmap = bitmap;
                    if (bitmap == null) {
                        pending.failures++;
                        pending.failed = System.currentTimeMillis();
                    } else changed.run();
                }
            });
        }
        return ball;
    }

    private void episodes(Set<String> history) {
        final String homeKey = EPISODES + ".firstHome";
        long firstHome = prefs.getLong(homeKey, 0);
        if (firstHome < midnight || firstHome > now) {
            firstHome = 0;
            if (publish) {
                firstHome = now;
                prefs.edit().putLong(homeKey, firstHome).apply();
            }
        }
        if (now < morning && firstHome == 0) return;
        Set<String> shows = new HashSet<>(IslandSources.selection(prefs.getString(SHOWS, "")).keySet());
        for (String rawTitle : history) {
            final LookupTitle title = LookupTitle.parse(rawTitle);
            if (title.name.isEmpty()) continue;
            String key = title.name.toLowerCase(Locale.ROOT) + (title.year > 0 ? "|" + title.year : "");
            JSONObject resolved = cache.read("show-search." + key, now, MINUTE,
                    now - 7 * 24 * HOUR, new IslandCache.Fetch() {
                @Override public JSONObject get(JSONObject previous) throws Exception {
                    for (IslandSources.Choice choice : IslandSources.search("shows", title.name, "")) {
                        if (choice.name.equalsIgnoreCase(title.name)
                                && (title.year == 0 || Credits.year(choice.detail) == title.year))
                            return new JSONObject().put("id", choice.id);
                    }
                    return new JSONObject();
                }
            }, changed);
            if (resolved != null && resolved.has("id")) shows.add(resolved.optString("id"));
        }
        final String day = today;
        long refreshAfter = Math.max(firstHome, now >= morning ? morning : midnight);
        for (final String show : shows) {
            JSONObject episode = cache.read("episode." + show, now, 0, refreshAfter,
                    new IslandCache.Fetch() { @Override public JSONObject get(JSONObject previous) throws Exception {
                        JSONObject fresh = IslandSources.nextEpisode(show);
                        return previous != null && day.equals(previous.optString("date"))
                                && !day.equals(fresh.optString("date")) ? previous : fresh;
                    } }, changed);
            if (!publish || episode == null || !today.equals(episode.optString("date"))) continue;
            long at = episode.optLong("time", -1);
            if (at <= 0) {
                try { at = LocalDate.parse(today).atTime(LocalTime.parse(episode.optString("airtime")))
                        .atZone(zone).toInstant().toEpochMilli(); }
                catch (Exception ignored) { continue; }
            }
            String title = "New " + episode.optString("name") + " tonight " + time(at);
            String id = "episode:" + episode.optInt("id");
            if (now >= noon) alert(id, title, tv, null);
            if (now >= at - 15 * MINUTE && now < at) live(id,
                    "New " + episode.optString("name") + " · " + IslandInfoRules.minutesUntil(at, now) + " min", tv, at, 1);
        }
    }

    private void rain(IslandWeather weather) {
        String location = prefs.getFloat("island.latitude", 0) + ":" + prefs.getFloat("island.longitude", 0);
        long start = weather.rainStart;
        if (start <= now || start > now + HOUR) return;
        final String key = RAIN + ".end." + location;
        long previous = prefs.getLong(key, 0);
        if (previous > 0 && start <= previous) {
            if (weather.rainEnd > previous) prefs.edit().putLong(key, weather.rainEnd).apply();
            return;
        }
        final long end = weather.rainEnd;
        alert("rain:" + location + ":" + start,
                "Rain in " + IslandInfoRules.minutesUntil(start, now) + " min", rain, new Acknowledge() {
                    @Override public void save(SharedPreferences.Editor edit) { edit.putLong(key, end); }
                });
    }

    private String time(long at) {
        return TIME.format(Instant.ofEpochMilli(at).atZone(zone));
    }

    private void live(String id, String text, Object icon, long end, int priority) {
        id = PREFIX + "live:" + id;
        next.add(id);
        long expiry = tick + Math.max(1, end - now);
        Island.Activity previous = island.get(id);
        if (previous != null && text.equals(previous.compact) && previous.icon == icon) return;
        island.put(new Island.Activity(id, Island.Kind.LIVE, priority, icon, text, null, null, tick, expiry, 0));
    }

    private void alert(String event, String title, Object icon, Acknowledge acknowledge) {
        if (!prefs.getBoolean("island.alerts", true)) return;
        String id = PREFIX + "alert:" + event;
        next.add(id);
        if (prefs.getLong(id, 0) > 0) return;
        Island.Activity current = island.get(id);
        if (current == null || current.icon != icon || !title.equals(current.title)) {
            queued.put(id, acknowledge);
            island.put(new Island.Activity(id, Island.Kind.ALERT, 0, icon, title, title, null, tick, Long.MAX_VALUE, 0));
        }
    }

    void displayed(Island.Activity activity) {
        if (prefs == null || activity == null || !queued.containsKey(activity.id)) return;
        Acknowledge acknowledge = queued.remove(activity.id);
        SharedPreferences.Editor edit = prefs.edit().putLong(activity.id, now);
        if (acknowledge != null) acknowledge.save(edit);
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (entry.getKey().startsWith(PREFIX + "alert:") && entry.getValue() instanceof Long
                    && (Long) entry.getValue() < now - 7 * 24 * HOUR) edit.remove(entry.getKey());
        }
        edit.apply();
    }
}
