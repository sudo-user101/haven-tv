package com.homeswitch.launcher;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Saved titles and their local artwork filenames. Playback identifiers never enter this model. */
final class Watchlist {
    private static final Pattern TITLE_SPACES = Pattern.compile("[\\p{P}\\p{Z}\\s]+");
    static final int LIMIT = 200, CAST_LIMIT = 10;

    static final class Actor {
        final String name, photoFile;

        Actor(String name, String photoFile) {
            this.name = name;
            this.photoFile = filename(photoFile);
        }
    }

    static final class Entry {
        final String title, key, posterFile, source;
        final int year;
        final List<Actor> cast;
        final long savedAt;

        Entry(String title, int year, List<Actor> cast, String posterFile, String source, long savedAt) {
            this.title = title.trim();
            key = normalized(this.title);
            this.year = year;
            this.cast = Collections.unmodifiableList(new ArrayList<>(cast.subList(0, Math.min(cast.size(), CAST_LIMIT))));
            this.posterFile = filename(posterFile);
            this.source = source;
            this.savedAt = savedAt;
        }

        Entry withDetails(int year, List<Actor> cast, String posterFile) {
            return new Entry(title, year, cast, posterFile, source, savedAt);
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    int size() { return entries.size(); }

    List<Entry> entries() { return new ArrayList<>(entries); }

    private static String normalized(String title) {
        String normalized = Normalizer.normalize(title, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return TITLE_SPACES.matcher(normalized).replaceAll(" ").trim();
    }

    Entry find(String title, int year) { return find(normalized(title), year, false); }

    Entry findPlaybackTitle(String title, int year) { return find(normalized(title), year, true); }

    private Entry find(String key, int year, boolean allowUnknown) {
        Entry inferred = null;
        int candidates = 0;
        for (Entry entry : entries) {
            if (!key.equals(entry.key)) continue;
            if (year == entry.year) return entry;
            if (allowUnknown && (year == 0 || entry.year == 0)) {
                inferred = entry;
                candidates++;
            }
        }
        return candidates == 1 ? inferred : null;
    }

    /** Returns the oldest entry if it was displaced at capacity. */
    Entry add(Entry entry) {
        if (entry.title.isEmpty() || find(entry.key, entry.year, false) != null) return null;
        int at = 0;
        while (at < entries.size() && entries.get(at).savedAt > entry.savedAt) at++;
        entries.add(at, entry);
        return entries.size() > LIMIT ? entries.remove(LIMIT) : null;
    }

    boolean remove(Entry entry) { return entries.remove(entry); }

    static Watchlist load(String json) {
        Object data = new JsonValue(json, 0).value(0);
        if (!(data instanceof List)) throw new IllegalArgumentException("Expected a watchlist array");
        Watchlist result = new Watchlist();
        List<?> records = (List<?>) data;
        for (int i = records.size() - 1; i >= 0; i--) {
            if (!(records.get(i) instanceof Map)) continue;
            Map<?, ?> row = (Map<?, ?>) records.get(i);
            String title = string(row.get("title"));
            if (title == null || title.trim().isEmpty()) continue;
            List<Actor> cast = new ArrayList<>();
            Object people = row.get("cast");
            if (people instanceof List) for (Object person : (List<?>) people) {
                if (!(person instanceof Map)) continue;
                Map<?, ?> actor = (Map<?, ?>) person;
                String name = string(actor.get("name"));
                if (name != null && !name.trim().isEmpty()) cast.add(new Actor(name, string(actor.get("photoFile"))));
                if (cast.size() == CAST_LIMIT) break;
            }
            result.add(new Entry(title, (int) number(row.get("year")), cast, string(row.get("posterFile")),
                    string(row.get("source")), number(row.get("savedAt"))));
        }
        return result;
    }

    String save() {
        StringBuilder json = new StringBuilder("[");
        for (Entry entry : entries) {
            if (json.length() > 1) json.append(',');
            json.append("{\"title\":");
            quote(json, entry.title);
            json.append(",\"year\":").append(entry.year).append(",\"cast\":[");
            for (int i = 0; i < entry.cast.size(); i++) {
                Actor actor = entry.cast.get(i);
                if (i > 0) json.append(',');
                json.append("{\"name\":");
                quote(json, actor.name);
                json.append(",\"photoFile\":");
                quote(json, actor.photoFile);
                json.append('}');
            }
            json.append("],\"posterFile\":");
            quote(json, entry.posterFile);
            json.append(",\"source\":");
            quote(json, entry.source);
            json.append(",\"savedAt\":").append(entry.savedAt).append('}');
        }
        return json.append(']').toString();
    }

    private static String filename(String name) {
        return name != null && name.matches("[a-f0-9]{32}-(?:poster|cast[0-9])\\.jpg") ? name : null;
    }

    private static String string(Object value) { return value instanceof String ? (String) value : null; }
    private static long number(Object value) { return value instanceof Number ? ((Number) value).longValue() : 0; }

    static void quote(StringBuilder out, String value) {
        if (value == null) {
            out.append("null");
            return;
        }
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < ' ') out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            else out.append(c);
        }
        out.append('"');
    }
}
