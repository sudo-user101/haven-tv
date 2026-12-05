package com.homeswitch.launcher;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Catalogue name and release-year hint from a video title. */
final class LookupTitle {
    private static final Pattern YEAR = Pattern.compile("\\(\\s*(\\d{4})\\s*\\)");
    private static final Pattern PROMO = Pattern.compile("(?i)\\b(?:"
            + "(?:season\\s+\\d+\\s+|episode\\s+\\d+\\s+)?"
            + "(?:official\\s+)?(?:(?:final|new)\\s+)?(?:trailer|teaser|preview|promo)"
            + "|creator\\s+deep\\s+dive)\\b.*$");
    private static final Pattern PIPE = Pattern.compile("\\s*\\|\\s*");
    private static final Pattern SEPARATOR = Pattern.compile("\\s*\\|\\s*|\\s+[-–—]\\s+");
    private static final Pattern EDGES = Pattern.compile("^[\\s\"“”‘]+|[\\s:\"“”’|–—-]+$");

    private static final Pattern LATER_SEASON = Pattern.compile(
            "\\b(?:season\\s+(?:[2-9]|[1-9]\\d+)|s(?:[2-9]|[1-9]\\d+)e\\d+|episode\\s+\\d+)\\b", Pattern.CASE_INSENSITIVE);

    final String name;
    final int year;

    private LookupTitle(String name, int year) {
        this.name = name;
        this.year = year;
    }

    static LookupTitle catalogue(String title) {
        return new LookupTitle(title == null ? "" : title.trim(), 0);
    }

    static boolean laterSeason(String title) {
        return title != null && LATER_SEASON.matcher(title).find();
    }

    static LookupTitle parse(String title) {
        if (title == null) return new LookupTitle("", 0);
        Matcher years = YEAR.matcher(title);
        int year = years.find() ? Integer.parseInt(years.group(1)) : 0;
        String name = years.replaceAll(" ").replaceAll("#\\d+\\b", " ").trim();
        Matcher promo = PROMO.matcher(name);
        if (promo.find() && (promo.start() > 0 || name.matches("(?i)trailer|teaser|preview|promo")))
            name = PIPE.split(name.substring(0, promo.start()), 2)[0];
        else name = SEPARATOR.split(name, 2)[0];
        name = name.replaceFirst("(?i)\\s*[:,]?\\s+(?:(?:season|episode)\\s+\\d+|limited series|miniseries)\\s*$", "");
        name = name.replaceAll("(?i)^official\\s+|\\bofficial\\s*$", "");
        name = EDGES.matcher(name).replaceAll("").trim();
        if (name.length() >= 2 && name.startsWith("'") && name.endsWith("'"))
            name = name.substring(1, name.length() - 1);
        return new LookupTitle(name.replaceAll("\\s+", " ").trim(), year);
    }
}
