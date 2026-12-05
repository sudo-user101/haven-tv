package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads one JSON value, including when embedded in an HTML response. */
final class JsonValue {
    private final String source;
    private int pos;

    JsonValue(String source, int pos) { this.source = source; this.pos = pos; }

    Object value(int depth) {
        if (depth > 100) throw invalid();
        space();
        if (take('{')) {
            Map<String, Object> map = new LinkedHashMap<>();
            if (!take('}')) {
                do {
                    if (!take('"')) throw invalid();
                    String key = quoted();
                    if (!take(':')) throw invalid();
                    map.put(key, value(depth + 1));
                } while (take(','));
                if (!take('}')) throw invalid();
            }
            return map;
        }
        if (take('[')) {
            List<Object> list = new ArrayList<>();
            if (!take(']')) {
                do { list.add(value(depth + 1)); } while (take(','));
                if (!take(']')) throw invalid();
            }
            return list;
        }
        if (take('"')) return quoted();
        for (String literal : new String[]{"true", "false", "null"}) {
            if (source.startsWith(literal, pos)) {
                pos += literal.length();
                return "null".equals(literal) ? null : Boolean.valueOf(literal);
            }
        }
        // Scan by hand: a regex Matcher copies the whole source (often a 1–2 MB YouTube page)
        // into native memory on every call, which ran once per number and starved the box.
        int start = pos, end = numberEnd(pos);
        if (end < 0) throw invalid();
        pos = end;
        String raw = source.substring(start, end);
        try { return Long.valueOf(raw); }
        catch (NumberFormatException ignored) { return Double.valueOf(raw); }
    }

    /** End of a JSON number starting at {@code i} (-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?), or -1. */
    private int numberEnd(int i) {
        int n = source.length();
        if (i < n && source.charAt(i) == '-') i++;
        if (i >= n || !digit(source.charAt(i))) return -1;
        if (source.charAt(i) == '0') i++;
        else while (i < n && digit(source.charAt(i))) i++;
        if (i + 1 < n && source.charAt(i) == '.' && digit(source.charAt(i + 1))) {
            i += 2;
            while (i < n && digit(source.charAt(i))) i++;
        }
        if (i < n && (source.charAt(i) == 'e' || source.charAt(i) == 'E')) {
            int j = i + 1;
            if (j < n && (source.charAt(j) == '+' || source.charAt(j) == '-')) j++;
            if (j < n && digit(source.charAt(j))) {
                while (j < n && digit(source.charAt(j))) j++;
                i = j;
            }
        }
        return i;
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    private String quoted() {
        StringBuilder out = new StringBuilder();
        while (pos < source.length()) {
            char c = source.charAt(pos++);
            if (c == '"') return out.toString();
            if (c < ' ') throw invalid();
            if (c == '\\') {
                if (pos == source.length()) throw invalid();
                c = source.charAt(pos++);
                switch (c) {
                    case '"': case '\\': case '/': break;
                    case 'b': c = '\b'; break;
                    case 'f': c = '\f'; break;
                    case 'n': c = '\n'; break;
                    case 'r': c = '\r'; break;
                    case 't': c = '\t'; break;
                    case 'u':
                        if (pos + 4 > source.length()) throw invalid();
                        c = (char) Integer.parseInt(source.substring(pos, pos + 4), 16);
                        pos += 4;
                        break;
                    default: throw invalid();
                }
            }
            out.append(c);
        }
        throw invalid();
    }

    private boolean take(char c) {
        space();
        if (pos == source.length() || source.charAt(pos) != c) return false;
        pos++;
        return true;
    }

    private void space() {
        while (pos < source.length() && Character.isWhitespace(source.charAt(pos))) pos++;
    }

    private IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid JSON at " + pos); }
}
