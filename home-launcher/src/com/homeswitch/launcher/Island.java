package com.homeswitch.launcher;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** All times use the same monotonic clock. */
final class Island {
    enum Kind { AMBIENT, CONTEXT, LIVE, ALERT }
    static final int DOORBELL_PRIORITY = Integer.MAX_VALUE;
    static final long MORPH_MS = 350, EXPAND_MS = 5000;
    static final int FADE_IN_MS = 250, FADE_OUT_MS = 180;

    static final class Activity {
        final String id, compact, title, subtitle;
        final Object icon;
        final Kind kind;
        final int priority;
        final long start, expiry, minimum, cameraUntil, alertDuration;

        Activity(String id, Kind kind, int priority, Object icon, String compact, String title,
                 String subtitle, long start, long expiry, long minimum) {
            this(id, kind, priority, icon, compact, title, subtitle, start, expiry, minimum, 0);
        }

        Activity(String id, Kind kind, int priority, Object icon, String compact, String title,
                 String subtitle, long start, long expiry, long minimum, long cameraUntil) {
            this(id, kind, priority, icon, compact, title, subtitle, start, expiry, minimum, cameraUntil, 0);
        }

        private Activity(String id, Kind kind, int priority, Object icon, String compact, String title,
                         String subtitle, long start, long expiry, long minimum, long cameraUntil, long alertDuration) {
            this.id = id;
            this.kind = kind;
            this.priority = priority;
            this.icon = icon;
            this.compact = compact;
            this.title = title;
            this.subtitle = subtitle;
            this.start = start;
            this.expiry = expiry;
            this.minimum = minimum;
            this.cameraUntil = cameraUntil;
            this.alertDuration = alertDuration;
        }
    }

    static Activity briefAlert(String id, Object icon, String title, long now, long duration) {
        return new Activity(id, Kind.ALERT, 1, icon, title, title, null, now, now + 30_000, 0, 0, duration);
    }

    private final Map<String, Activity> activities = new LinkedHashMap<>();
    private final java.util.Set<String> introduced = new java.util.HashSet<>();
    private Activity shown;
    private long since, changed, wake;
    private boolean expanded;

    Activity get(String id) { return activities.get(id); }
    void put(Activity activity) { activities.put(activity.id, activity); }
    void putLive(Activity activity, boolean expand) {
        put(activity);
        if (expand) introduced.remove(activity.id);
    }

    void putCamera(Activity activity) {
        put(activity);
        if (shown == null || !shown.id.equals(activity.id) || !expanded) introduced.remove(activity.id);
    }

    void clearTransient() {
        Iterator<Activity> iterator = activities.values().iterator();
        while (iterator.hasNext()) {
            Activity activity = iterator.next();
            if (activity.kind == Kind.LIVE || "airplay-code".equals(activity.id)) continue;
            iterator.remove();
            introduced.remove(activity.id);
        }
        shown = null;
        expanded = false;
        changed = 0;
    }

    void remove(String id) { activities.remove(id); introduced.remove(id); }
    void clear() { activities.clear(); introduced.clear(); shown = null; expanded = false; changed = 0; }
    String shownAlertId() { return expanded && shown != null && shown.kind == Kind.ALERT ? shown.id : null; }
    boolean expanded() { return expanded; }
    long wake() { return wake; }

    Activity update(long now) {
        return update(now, false);
    }

    Activity update(long now, boolean timeAfterMove) {
        if (timeAfterMove && shown != null && shown.kind == Kind.CONTEXT) {
            shown = null;
            expanded = false;
            changed = now;
        }
        if (shown != null && shown.alertDuration > 0 && activities.get(shown.id) != shown) {
            shown = null;
            expanded = false;
            changed = now;
        }
        Activity best = null;
        wake = Long.MAX_VALUE;
        Iterator<Activity> iterator = activities.values().iterator();
        while (iterator.hasNext()) {
            Activity a = iterator.next();
            if (a.expiry <= now) { iterator.remove(); introduced.remove(a.id); continue; }
            if (a.start > now) { wake = Math.min(wake, a.start); continue; }
            wake = Math.min(wake, a.expiry);
            if (timeAfterMove && a.kind == Kind.CONTEXT) continue;
            if (best == null || a.kind.compareTo(best.kind) > 0
                    || (a.kind == best.kind && priorityAt(a, now) > priorityAt(best, now))) best = a;
        }
        if (shown != null && shown.cameraUntil > 0) {
            shown = activities.get(shown.id);
            if (shown == null) {
                expanded = false;
                changed = now;
            } else if (best == shown && now < shown.cameraUntil && !expanded && introduced.add(shown.id)) {
                expanded = true;
                since = now;
                changed = now + MORPH_MS;
            }
        }
        if (shown != null && shown.kind == Kind.LIVE) {
            Activity current = activities.get(shown.id);
            if (current == null) {
                shown = null;
                expanded = false;
            } else {
                shown = current;
                if (best == current && !introduced.contains(current.id) && now >= changed) {
                    introduced.add(current.id);
                    expanded = current.title != null;
                    since = now;
                    changed = now + MORPH_MS;
                } else if (best == current && !introduced.contains(current.id)) {
                    wake = Math.min(wake, changed);
                }
            }
        }
        boolean doorbell = best != null && best.kind == Kind.ALERT && priorityAt(best, now) == DOORBELL_PRIORITY;
        boolean interrupt = best != null && best.kind == Kind.ALERT
                && (timeAfterMove || best.alertDuration > 0)
                && (shown == null || shown.kind != Kind.ALERT);
        if (interrupt || (doorbell && (shown == null || shown.kind != Kind.ALERT || shown.priority != DOORBELL_PRIORITY
                || (!expanded && priorityAt(shown, now) != DOORBELL_PRIORITY)))) {
            if (shown != null && shown.kind == Kind.ALERT && shown.cameraUntil == 0) remove(shown.id);
            shown = best;
            since = now;
            changed = now + MORPH_MS;
            expanded = best.cameraUntil == 0 || (best.cameraUntil > now && introduced.add(best.id));
            if (expanded) wake = Math.min(wake, collapseAt(best));
            return shown;
        }
        long allowed = shown == null ? changed : Math.max(changed, since + shown.minimum);
        if (expanded) {
            long collapse = collapseAt(shown);
            if (now < collapse) { wake = Math.min(wake, collapse); return shown; }
            if (shown.kind == Kind.ALERT && shown.cameraUntil == 0) {
                remove(shown.id);
                return chooseAgain(now, timeAfterMove);
            }
            expanded = false;
            changed = now + MORPH_MS;
            wake = Math.min(wake, changed);
            return shown;
        }
        if (best == shown) return shown;
        if (now < allowed) { wake = Math.min(wake, allowed); return shown; }
        shown = best;
        since = now;
        changed = now + MORPH_MS;
        if (best != null) {
            expanded = best.title != null && best.kind.compareTo(Kind.LIVE) >= 0
                    && (best.cameraUntil == 0 || best.cameraUntil > now) && introduced.add(best.id);
            if (expanded) wake = Math.min(wake, collapseAt(best));
        }
        return shown;
    }

    private static int priorityAt(Activity activity, long now) {
        return activity.cameraUntil > 0 && activity.cameraUntil <= now ? Integer.MIN_VALUE : activity.priority;
    }

    private long collapseAt(Activity activity) {
        if (activity.cameraUntil > 0) return activity.cameraUntil;
        long duration = activity.alertDuration > 0 ? activity.alertDuration
                : activity.kind == Kind.ALERT && activity.priority == DOORBELL_PRIORITY ? 8_000 : EXPAND_MS;
        return Math.max(changed, since + duration);
    }

    private Activity chooseAgain(long now, boolean timeAfterMove) {
        expanded = false;
        return update(now, timeAfterMove);
    }
}
