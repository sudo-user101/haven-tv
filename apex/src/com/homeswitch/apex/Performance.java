package com.homeswitch.apex;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Performance {
    static final String HOME = "com.homeswitch.launcher";
    static final String SWITCH = "com.homeswitch.tv";
    static final List<String> HAVEN = Arrays.asList(HOME, SWITCH, "com.homeswitch.apex", "com.homeswitch.airplay");
    private static final String CONTROL = "com.homeswitch.permission.CONTROL";
    private static final String HOME_WINDOW = HOME + "/" + HOME + ".HomeActivity";
    private static final String EXIT = "\n__APEX_EXIT__";
    static final long WARN_BYTES = 500L * 1024 * 1024;
    private static final long TRIM_BYTES = 300L * 1024 * 1024;
    static final long MINUTE = 60_000;
    private static final int LOG_LIMIT = 250;
    private static final Pattern FOCUS_LINE = Pattern.compile("(?m)^\\s*mCurrentFocus\\s*=\\s*(.*)$");
    private static final Pattern COMPONENT = Pattern.compile("\\bu0 ([A-Za-z0-9_.]+)/(\\.?[A-Za-z0-9_.$]+)\\}");
    private static final Pattern DEX_PACKAGE = Pattern.compile("\\[([A-Za-z0-9_.]+)\\]");
    private static final Pattern DEX_STATUS = Pattern.compile("\\[status=([^\\]]+)\\]");
    private static final Pattern PLAYBACK = Pattern.compile("(?m)^\\s*state=PlaybackState \\{state=(3|4|5|6|8|9|10|11),");

    private final Context ctx;
    private final AdbShell sh;
    private final SharedPreferences prefs;

    Performance(Context ctx, AdbShell sh) {
        this.ctx = ctx;
        this.sh = sh;
        prefs = prefs(ctx);
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("performance", Context.MODE_PRIVATE); }

    static boolean screenOff(Context c) {
        PowerManager power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return power != null && !power.isInteractive();
    }

    static boolean probe(Context c, AdbShell sh) {
        boolean connected = "ready".equals(dump(sh, "echo ready"));
        SharedPreferences p = prefs(c);
        if (!p.contains("adb") || p.getBoolean("adb", false) != connected) {
            p.edit().putBoolean("adb", connected).apply();
            log(c, "Performance helper", connected ? "Network ADB connected" : "Needs network ADB");
        }
        return connected;
    }

    static String focus(AdbShell sh) {
        String dump = dump(sh, "dumpsys -t 2 window displays");
        if (dump == null) return null;
        Matcher line = FOCUS_LINE.matcher(dump);
        String focus = null;
        while (line.find()) {
            String window = line.group(1).trim();
            if ("null".equals(window)) continue;
            Matcher component = COMPONENT.matcher(window);
            if (!component.find() || focus != null) return null;
            String pkg = component.group(1), cls = component.group(2);
            focus = pkg + "/" + (cls.startsWith(".") ? pkg + cls : cls);
        }
        return focus;
    }

    static boolean guardWindow(String focus) {
        return HOME_WINDOW.equals(focus) || (HOME + "/" + HOME + ".AppsActivity").equals(focus)
                || (SWITCH + "/" + SWITCH + ".SwitcherActivity").equals(focus)
                || (SWITCH + "/" + SWITCH + ".ControlCenterActivity").equals(focus);
    }

    static String ask(Context c, Intent intent, long timeout) {
        final CountDownLatch done = new CountDownLatch(1);
        final String[] reply = {null};
        c.sendOrderedBroadcast(intent, CONTROL, new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent i) {
                if (getResultCode() == Activity.RESULT_OK) {
                    reply[0] = getResultData() == null ? "" : getResultData();
                }
                done.countDown();
            }
        }, new Handler(Looper.getMainLooper()), Activity.RESULT_CANCELED, null, null);
        try {
            return done.await(timeout, TimeUnit.MILLISECONDS) ? reply[0] : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static Intent homeRequest(String action) {
        return new Intent(HOME + "." + action).setClassName(HOME, HOME + ".ApexReceiver");
    }

    private boolean idleHome() {
        return !screenOff(ctx) && HOME_WINDOW.equals(focus(sh))
                && ask(ctx, homeRequest("APEX_IDLE"), 1500) != null && !screenOff(ctx);
    }

    private boolean playbackQuiet() {
        AudioManager audio = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null || audio.isMusicActive() || !audio.getActivePlaybackConfigurations().isEmpty()) return false;
        String media = dump(sh, "dumpsys -t 3 media_session");
        return MemoryGuard.sessions(media) != null && !PLAYBACK.matcher(media).find();
    }

    private boolean quiet(boolean offOnly) {
        if (Thread.currentThread().isInterrupted() || !playbackQuiet()) return false;
        return screenOff(ctx) || (!offOnly && idleHome());
    }

    void maintain() {
        if (!quiet(false)) return;
        trimArtwork();
        runQueuedTrim("clean_caches", "Android app-cache trim", "pm trim-caches " + (1L << 40));
        runQueuedTrim("flash_trim", "Flash TRIM", "sm fstrim");
        backgroundDexopt();
        if (quiet(false)) compileHaven();
    }

    private void backgroundDexopt() {
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date());
        if (!today.equals(prefs.getString("dex_job_day", "")) && screenOff(ctx)) {
            int before = speedCount(dump(sh, "dumpsys -t 4 package dexopt"));
            long free = Storage.freeTotal()[0];
            if (!quiet(true) || !prefs.edit().putString("dex_job_day", today).commit()) return;
            if (!screenOff(ctx)) {
                prefs.edit().remove("dex_job_day").apply();
                return;
            }
            String output = mutate(sh, "cmd package bg-dexopt-job", 600_000);
            int after = speedCount(dump(sh, "dumpsys -t 4 package dexopt"));
            log(ctx, "Android background dexopt", outcome(output) + " · Haven packages at speed "
                    + countChange(before, after) + " · free storage " + change(free, Storage.freeTotal()[0], 1));
        }
    }

    private void compileHaven() {
        String before = dump(sh, "dumpsys -t 4 package dexopt");
        for (String pkg : HAVEN) {
            String state = dexState(before, pkg);
            if (state == null || "speed".equals(state)) continue;
            if (!quiet(false)) return;
            long free = Storage.freeTotal()[0];
            String output = mutate(sh, "cmd package compile -m speed -f " + pkg, 240_000);
            String after = dexState(dump(sh, "dumpsys -t 4 package dexopt"), pkg);
            log(ctx, "Speed compile for " + pkg, outcome(output) + " · dexopt " + state + " → "
                    + (after == null ? "unavailable" : after) + " · free storage " + change(free, Storage.freeTotal()[0], 1));
            if (output == null) return;
        }
    }

    private void trimArtwork() {
        if (!Storage.autoClean(ctx) || Storage.freeTotal()[0] >= TRIM_BYTES || !quiet(false)) return;
        String result = ask(ctx, homeRequest("APEX_TRIM_ARTWORK"), 9_000);
        if (result == null || !result.matches("\\d+,\\d+")) {
            log(ctx, "Haven artwork trim", "No measured result from Home");
            return;
        }
        String[] values = result.split(",");
        long before = Long.parseLong(values[0]), after = Long.parseLong(values[1]);
        log(ctx, "Haven artwork trim", "Free storage " + change(before, after, 1));
        Storage.record(ctx, Math.max(0, after - before), true);
    }

    private void runQueuedTrim(String key, String title, String command) {
        if (!prefs.getBoolean(key, false) || !quiet(false)) return;
        if (!prefs.edit().remove(key).commit()) return;
        long before = Storage.freeTotal()[0];
        String output = mutate(sh, command, 120_000);
        long after = Storage.freeTotal()[0];
        log(ctx, title, outcome(output) + " · free storage " + change(before, after, 1));
        if ("clean_caches".equals(key) && succeeded(output)) Storage.record(ctx, Math.max(0, after - before), false);
    }

    static boolean queueTrim(Context c, AdbShell sh, String key, String title) {
        if (!probe(c, sh)) return false;
        prefs(c).edit().putBoolean(key, true).apply();
        log(c, title, "Queued for the next quiet period");
        PerformanceService.start(c);
        return true;
    }

    private static String dexState(String dump, String pkg) {
        if (dump == null || !dump.contains("Dexopt state:")) return null;
        java.util.Set<String> states = new java.util.LinkedHashSet<>();
        boolean matching = false;
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            Matcher header = DEX_PACKAGE.matcher(line);
            if (header.matches()) {
                if (matching) break;
                matching = pkg.equals(header.group(1));
            } else if (matching) {
                Matcher status = DEX_STATUS.matcher(line);
                if (status.find()) states.add(status.group(1));
            }
        }
        return states.isEmpty() ? null : String.join(", ", states);
    }

    private static int speedCount(String dump) {
        if (dump == null || !dump.contains("Dexopt state:")) return -1;
        int count = 0;
        for (String pkg : HAVEN) if ("speed".equals(dexState(dump, pkg))) count++;
        return count;
    }

    static synchronized void log(Context c, String action, String effect) {
        SharedPreferences p = prefs(c);
        JSONArray a = array(p.getString("log", "[]"));
        a.put(new JSONArray().put(System.currentTimeMillis()).put(action).put(effect));
        while (a.length() > LOG_LIMIT) a.remove(0);
        p.edit().putString("log", a.toString()).putString("latest_activity", action).apply();
        Log.i("Apex", action + " · " + effect);
    }

    static List<String[]> activity(Context c) {
        JSONArray a = array(prefs(c).getString("log", "[]"));
        List<String[]> entries = new ArrayList<>();
        for (int i = a.length() - 1; i >= 0; i--) {
            JSONArray entry = a.optJSONArray(i);
            if (entry != null) entries.add(new String[]{entry.optString(1), Watch.ago(entry.optLong(0)) + " · " + entry.optString(2)});
        }
        return entries;
    }

    private static JSONArray array(String input) {
        try { return new JSONArray(input); }
        catch (org.json.JSONException e) { return new JSONArray(); }
    }

    static long readLong(Pattern pattern, String dump) {
        if (dump == null) return -1;
        Matcher matcher = pattern.matcher(dump);
        return matcher.find() ? Long.parseLong(matcher.group(1).replace(",", "")) : -1;
    }

    static String dump(AdbShell sh, String cmd) {
        String output = sh.quiet(cmd + "; printf '\\n__APEX_EXIT__%s\\n' \"$?\"", 5500);
        if (!succeeded(output) || output.contains("DUMP TIMEOUT") || output.contains("Permission Denial")) return null;
        return output.substring(0, output.lastIndexOf(EXIT)).trim();
    }

    static String mutate(AdbShell sh, String cmd, int timeout) {
        return sh.once(cmd + "; printf '\\n__APEX_EXIT__%s\\n' \"$?\"", timeout);
    }

    static boolean succeeded(String output) {
        return output != null && output.trim().endsWith(EXIT.trim() + "0");
    }

    static String outcome(String output) {
        if (succeeded(output)) return "Android accepted";
        String details = output == null ? "" : output.split("\n", 2)[0].trim();
        if (details.isEmpty() || details.startsWith(EXIT.trim())) return "Result unavailable or rejected";
        return "Android rejected · " + details.substring(0, Math.min(120, details.length()));
    }

    static String change(long before, long after, int multiplier) {
        return (before < 0 ? "unavailable" : Storage.size(before * multiplier)) + " → "
                + (after < 0 ? "unavailable" : Storage.size(after * multiplier));
    }

    private static String countChange(int before, int after) {
        return (before < 0 ? "unavailable" : Integer.toString(before)) + " → "
                + (after < 0 ? "unavailable" : Integer.toString(after));
    }
}
