package com.homeswitch.launcher;

import java.util.regex.Pattern;

final class TrailerParent {
    private static final Pattern ID = Pattern.compile("tmdb:(?:movie|tv):[1-9][0-9]*|imdb:tt[0-9]+|tvmaze:[1-9][0-9]*");
    private static final Pattern EXTRA = Pattern.compile("(?i)(?:"
            + "\\s*[|:]\\s*|\\s+[-–—]\\s+|\\s+(?=(?:official|exclusive|cast|sneak peek)\\s))"
            + "(?:(?:official|exclusive|cast|sneak peek)\\s+)*(?:clip|interview|featurette|behind the scenes)\\b.*$");

    static String verified(String id) { return id != null && ID.matcher(id).matches() ? id : null; }

    static String namespace(String id) {
        return verified(id) == null ? "" : id.substring(0, id.indexOf(':'));
    }

    static boolean extra(String upload) { return upload != null && EXTRA.matcher(upload).find(); }

    static LookupTitle lookup(String upload) {
        if (upload == null) return LookupTitle.parse(null);
        return LookupTitle.parse(EXTRA.matcher(upload).replaceFirst(""));
    }
}
