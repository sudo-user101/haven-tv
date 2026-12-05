package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Provider credits in billing order, independent of the pill's short rotation. */
final class CreditMetadata {
    static final int CAST_LIMIT = 20;

    static final class Entry {
        final String name, role, photo, character;

        Entry(String name, String role, String photo, String character) {
            this.name = name;
            this.role = role;
            this.photo = photo;
            this.character = character;
        }
    }

    final List<Entry> cast = new ArrayList<>(), crew = new ArrayList<>();
    final String overview;
    final List<String> tmdbCreators = new ArrayList<>(), tvmazeCreators = new ArrayList<>();

    private CreditMetadata(String overview) { this.overview = overview; }

    static CreditMetadata tmdb(String response) {
        Map<?, ?> title = object(new JsonValue(response, 0).value(0));
        Map<?, ?> credits = object(title.get("credits"));
        CreditMetadata result = new CreditMetadata(text(title, "overview"));
        for (Object item : list(credits.get("cast"))) {
            Map<?, ?> actor = object(item);
            String character = text(actor, "character").replaceAll(
                    "(?i)\\s*\\((?:voice|uncredited|credited as [^()]+|as [^()]+|archive footage|archive sound)(?:\\s*[,;/]\\s*(?:voice|uncredited))*\\)", "").trim();
            add(result.cast, text(actor, "name"), "Starring", tmdbPhoto(actor), character);
            if (result.cast.size() == CAST_LIMIT) break;
        }
        for (Object item : list(credits.get("crew"))) {
            Map<?, ?> person = object(item);
            if ("Director".equals(text(person, "job"))) creator(result.tmdbCreators, "tmdb", person);
            add(result.crew, text(person, "name"), role(text(person, "job")), tmdbPhoto(person), "");
        }
        for (Object item : list(title.get("created_by"))) {
            Map<?, ?> person = object(item);
            creator(result.tmdbCreators, "tmdb", person);
            add(result.crew, text(person, "name"), "Created by", tmdbPhoto(person), "");
        }
        return result;
    }

    private static void creator(List<String> creators, String provider, Map<?, ?> person) {
        Object id = person.get("id");
        if (!(id instanceof Long) || (Long) id <= 0 || creators.size() >= 10) return;
        String key = provider + ":person:" + id;
        if (!creators.contains(key)) creators.add(key);
    }

    static CreditMetadata tvmaze(String response) {
        Map<?, ?> title = object(new JsonValue(response, 0).value(0));
        Map<?, ?> embedded = object(title.get("_embedded"));
        CreditMetadata result = new CreditMetadata(text(title, "summary"));
        for (Object item : list(embedded.get("cast"))) {
            Map<?, ?> credit = object(item), actor = object(credit.get("person"));
            add(result.cast, text(actor, "name"), "Starring", mazePhoto(actor),
                    text(object(credit.get("character")), "name"));
            if (result.cast.size() == CAST_LIMIT) break;
        }
        for (Object item : list(embedded.get("crew"))) {
            Map<?, ?> credit = object(item), person = object(credit.get("person"));
            String type = text(credit, "type");
            if ("Director".equals(type) || "Creator".equals(type)) creator(result.tvmazeCreators, "tvmaze", person);
            add(result.crew, text(person, "name"), role(type), mazePhoto(person), "");
        }
        return result;
    }

    private static void add(List<Entry> list, String name, String role, String photo, String character) {
        if (!name.isEmpty() && role != null)
            list.add(new Entry(name, role, photo, character.isEmpty() ? null : character));
    }

    static String role(String job) {
        switch (job) {
            case "Director": return "Directed by";
            case "Creator": return "Created by";
            case "Writer":
            case "Screenplay":
            case "Teleplay":
            case "Co-Writer":
            case "Story": return "Written by";
            case "Executive Producer":
            case "Producer": return "Produced by";
            default: return null;
        }
    }

    private static String tmdbPhoto(Map<?, ?> person) {
        String path = text(person, "profile_path");
        return path.isEmpty() ? null : "https://image.tmdb.org/t/p/w185" + path;
    }

    private static String mazePhoto(Map<?, ?> person) {
        Map<?, ?> image = object(person.get("image"));
        String medium = text(image, "medium");
        String url = medium.isEmpty() ? text(image, "original") : medium;
        return url.isEmpty() ? null : url;
    }

    private static Map<?, ?> object(Object value) {
        return value instanceof Map ? (Map<?, ?>) value : Collections.emptyMap();
    }

    private static List<?> list(Object value) {
        return value instanceof List ? (List<?>) value : Collections.emptyList();
    }

    private static String text(Map<?, ?> object, String key) {
        Object value = object.get(key);
        return value instanceof String ? ((String) value).trim() : "";
    }
}
