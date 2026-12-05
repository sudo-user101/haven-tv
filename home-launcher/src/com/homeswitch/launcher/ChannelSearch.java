package com.homeswitch.launcher;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ranking and extraction for YouTube channel search results. */
final class ChannelSearch {
    private static final Pattern INITIAL_DATA = Pattern.compile(
            "(?:\\bytInitialData\\b\\s*(?:['\"]\\s*\\])?\\s*=|['\"]ytInitialData['\"]\\s*:)"
                    + "\\s*(?:JSON\\.parse\\(\\s*)?(?=[{\\x27\"])");
    private static final Pattern DATA_SCRIPT = Pattern.compile(
            "<script\\b[^>]*\\bid\\s*=\\s*['\"](?:ytInitialData|yt-initial-data)['\"][^>]*>\\s*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern COUNT = Pattern.compile("([0-9][0-9,.]*)\\s*([KMB])?", Pattern.CASE_INSENSITIVE);

    static final class Candidate {
        final String id, title;
        final boolean verified, artist;
        final long subscribers;

        Candidate(String id, String title, boolean verified, long subscribers) {
            this(id, title, verified, false, subscribers);
        }

        private Candidate(String id, String title, boolean verified, boolean artist, long subscribers) {
            this.artist = artist;
            this.id = id;
            this.title = title;
            this.verified = verified;
            this.subscribers = subscribers;
        }
    }

    static String normalize(String title) {
        String words = Normalizer.normalize(title, Normalizer.Form.NFKD).replaceAll("\\p{M}", "")
                .replaceAll("([a-z0-9])([A-Z][A-Z]+(?:\\b|(?=[A-Z][a-z])))", "$1 $2")
                .replaceAll("([a-z0-9])([A-Z][a-z])", "$1 $2")
                .toLowerCase(Locale.ROOT).replaceAll("\\b(tv|app|official)\\b", "");
        return words.replaceAll("[^\\p{L}\\p{N}]", "");
    }

    static int nameMatch(String label, String channel) {
        String name = normalize(label), title = normalize(channel);
        if (name.isEmpty()) return 0;
        if (name.equals(title)) return 80;
        return Math.min(name.length(), title.length()) >= 4 && (title.contains(name) || name.contains(title)) ? 40 : 0;
    }

    static Candidate best(String label, List<Candidate> candidates) {
        Candidate best = null;
        double high = 65;
        for (Candidate c : candidates) {
            if (!c.id.matches("UC[\\w-]{22}")) continue;
            int match = nameMatch(label, c.title);
            double score = match + (c.verified ? 24 : 0) + Math.min(18, Math.log10(1.0 + Math.max(0, c.subscribers)) * 3);
            if (score > high) {
                high = score;
                best = c;
            }
        }
        return best;
    }

    static List<Candidate> extract(String page) {
        return renderers(initialData(page));
    }

    private static List<Candidate> renderers(Object root) {
        if (!(root instanceof Map)) throw new IllegalArgumentException("Missing search data");
        List<Candidate> out = new ArrayList<>();
        collect(root, out);
        return out;
    }

    private static void collect(Object value, List<Candidate> out) {
        if (value instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) value;
            Object renderer = map.get("channelRenderer");
            if (renderer == null) renderer = map.get("gridChannelRenderer");
            if (renderer instanceof Map) {
                Map<?, ?> channel = (Map<?, ?>) renderer;
                String id = string(channel.get("channelId")), title = text(channel.get("title"));
                Object badges = channel.get("ownerBadges");
                if (badges == null) badges = channel.get("badges");
                if (id.matches("UC[A-Za-z0-9_-]{22}") && !title.isEmpty()) {
                    boolean artist = verified(badges, true);
                    out.add(new Candidate(id, title, artist || verified(badges, false), artist,
                            subscribers(text(channel.get("subscriberCountText")))));
                }
                return;
            }
            for (Object child : map.values()) collect(child, out);
        } else if (value instanceof List) {
            for (Object child : (List<?>) value) collect(child, out);
        }
    }

    static Object initialData(String page) {
        if (page == null) return null;
        if (page.trim().startsWith("{")) return unwrap(new JsonValue(page, 0).value(0));
        Object fallback = null;
        for (Pattern form : new Pattern[]{INITIAL_DATA, DATA_SCRIPT}) {
            Matcher match = form.matcher(page);
            while (match.find()) {
                try {
                    Object data = unwrap(dataValue(page, match.end()));
                    if (!(data instanceof Map)) continue;
                    Map<?, ?> root = (Map<?, ?>) data;
                    if (root.containsKey("contents") || root.containsKey("metadata")
                            || root.containsKey("onResponseReceivedCommands")) return root;
                    if (!root.isEmpty()) fallback = root;
                } catch (IllegalArgumentException ignored) { }
            }
        }
        return fallback;
    }

    private static Object dataValue(String page, int start) {
        if (start >= page.length() || page.charAt(start) != '\'') return new JsonValue(page, start).value(0);
        StringBuilder quoted = new StringBuilder("\"");
        for (int i = start + 1; i < page.length(); i++) {
            char c = page.charAt(i);
            if (c == '\'') return new JsonValue(quoted.append('"').toString(), 0).value(0);
            if (c == '"') quoted.append('\\');
            if (c == '\\' && i + 1 < page.length()) {
                char escaped = page.charAt(++i);
                if (escaped == 'x') quoted.append("\\u00");
                else {
                    if (escaped != '\'') quoted.append('\\');
                    quoted.append(escaped);
                }
            } else quoted.append(c);
        }
        throw new IllegalArgumentException("Unterminated search data");
    }

    private static Object unwrap(Object value) {
        if (value instanceof String) return new JsonValue((String) value, 0).value(0);
        if (value instanceof Map && ((Map<?, ?>) value).containsKey("ytInitialData"))
            return unwrap(((Map<?, ?>) value).get("ytInitialData"));
        return value;
    }

    static String officialPageId(String page, String expected) {
        Object root = initialData(page);
        if (!(root instanceof Map)) return null;
        Object metadata = ((Map<?, ?>) root).get("metadata");
        Object channel = metadata instanceof Map ? ((Map<?, ?>) metadata).get("channelMetadataRenderer") : null;
        if (!(channel instanceof Map)) return null;
        String id = string(((Map<?, ?>) channel).get("externalId"));
        String title = string(((Map<?, ?>) channel).get("title"));
        return id.matches("UC[A-Za-z0-9_-]{22}") && nameMatch(expected, title) == 80 ? id : null;
    }

    static boolean verified(Object badges, boolean artistOnly) {
        if (!(badges instanceof List)) return false;
        for (Object badge : (List<?>) badges) {
            if (!(badge instanceof Map)) continue;
            Object metadata = ((Map<?, ?>) badge).get("metadataBadgeRenderer");
            if (!(metadata instanceof Map)) continue;
            String style = string(((Map<?, ?>) metadata).get("style"));
            if (style.equals("BADGE_STYLE_TYPE_VERIFIED_ARTIST") || !artistOnly && style.equals("BADGE_STYLE_TYPE_VERIFIED")) return true;
        }
        return false;
    }

    static String text(Object value) {
        if (!(value instanceof Map)) return "";
        Map<?, ?> map = (Map<?, ?>) value;
        if (map.containsKey("simpleText")) return string(map.get("simpleText"));
        StringBuilder out = new StringBuilder();
        Object runs = map.get("runs");
        if (runs instanceof List) for (Object run : (List<?>) runs) {
            if (run instanceof Map) out.append(string(((Map<?, ?>) run).get("text")));
        }
        return out.toString();
    }

    private static String string(Object value) { return value instanceof String ? (String) value : ""; }

    static long subscribers(String text) {
        Matcher match = COUNT.matcher(text.trim());
        if (!match.lookingAt()) return 0;
        double count = Double.parseDouble(match.group(1).replace(",", ""));
        String suffix = match.group(2);
        if (suffix == null) return (long) count;
        switch (suffix.toUpperCase(Locale.ROOT)) {
            case "K": return (long) (count * 1_000);
            case "M": return (long) (count * 1_000_000);
            case "B": return (long) (count * 1_000_000_000);
            default: return (long) count;
        }
    }
}
