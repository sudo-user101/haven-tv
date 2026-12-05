package com.homeswitch.launcher;

import com.homeswitch.ui.KindGlyph;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Locale;

/** Genre shown in the pill, with the trailer or YouTube category as a fallback. */
final class Genres {
    private Genres() { }

    static String cached(Context context, ShelfItem item) {
        if (film(item)) {
            String genre = Credits.character(Credits.cachedTitle(context, item), "genre");
            if (genre != null) return genre;
        }
        String cached = context.getSharedPreferences("genres2", Context.MODE_PRIVATE).getString(cacheKey(item), null);
        return cached == null || cached.startsWith("|") ? null : cached;
    }

    static int cachedRuntime(Context context, ShelfItem item) {
        if (!film(item)) return 0;
        JSONObject title = Credits.cachedTitle(context, item);
        int minutes = title == null ? 0 : title.optInt("minutes");
        if (minutes > 0) return minutes;
        SharedPreferences facts = context.getSharedPreferences("genre_facts", Context.MODE_PRIVATE);
        String key = cacheKey(item);
        return facts.getInt(key + "|minutes", ShelfItem.runtimeFromFacts(facts.getString(key, null)));
    }

    static boolean film(ShelfItem item) {
        return KindGlyph.MOVIE.equals(item.kind()) || KindGlyph.TV.equals(item.kind());
    }

    private static String cacheKey(ShelfItem item) {
        String kind = item.kind();
        if (item.youtubeId != null && KindGlyph.VIDEO.equals(kind)) return kind + "|" + item.youtubeId;
        LookupTitle title = LookupTitle.parse(item.title);
        int year = item.lookupYear(title);
        return kind + "|" + title.name.toLowerCase(Locale.ROOT) + (year > 0 ? "|" + year : "");
    }

    /** Blocking (call off the main thread). Returns e.g. "Drama · Crime", or null if unknown. */
    static String lookup(Context c, ShelfItem it, Credits.Details details) {
        if (details != null && details.genre != null) return details.genre;
        String key = cacheKey(it);
        SharedPreferences prefs = c.getSharedPreferences("genres2", Context.MODE_PRIVATE);
        String cached = prefs.getString(key, null);
        if (cached != null && !cached.startsWith("|")) return cached;
        if (cached != null && cached.startsWith("|")) {
            try {
                if (System.currentTimeMillis() - Long.parseLong(cached.substring(1)) < 86_400_000L) return null;
            } catch (NumberFormatException ignored) { }
        }
        if (it.youtubeId == null || Net.offline()) return null;
        try {
            String genre = youtube(it.youtubeId, film(it));
            prefs.edit().putString(key, genre == null ? "|" + System.currentTimeMillis() : genre).apply();
            return genre;
        } catch (Exception e) {
            android.util.Log.d("HomeLauncher", "YouTube genre lookup failed", e);
            return null;
        }
    }

    /** Genre words, in the order they're checked, and how they're shown. */
    private static final String[][] WORDS = {
            {"sci-fi|science fiction|sci fi", "Sci-Fi"}, {"horror|terrifying|haunted|demonic", "Horror"},
            {"thriller|suspense|psychological", "Thriller"}, {"comedy|comedic|hilarious|funny", "Comedy"},
            {"romance|romantic|love story|rom-com", "Romance"}, {"animated|animation|pixar|dreamworks", "Animation"},
            {"documentary|docuseries|true story", "Documentary"}, {"superhero|marvel|dc studios", "Superhero"},
            {"fantasy|magic|dragon|wizard", "Fantasy"}, {"crime|mafia|heist|gangster|cartel|detective", "Crime"},
            {"mystery|whodunit|murder", "Mystery"}, {"war film|wartime|soldiers|world war", "War"},
            {"action|explosive|fight|mission", "Action"}, {"adventure|journey|quest|expedition", "Adventure"},
            {"family film|family movie|family-friendly|for the whole family|kids movie", "Family"}, {"musical|music|concert", "Music"}, {"biopic|biography|based on the life", "Biography"},
            {"drama|dramatic|deeply felt|emotional", "Drama"}, {"reality|competition|contestants", "Reality"}};

    /**
     * From the trailer itself: genre words in its title, tags and description (e.g. "an intense
     * drama … the Russian mafia" → "Drama · Crime"); otherwise YouTube's own category, except
     * the uninformative "Film & Animation" for films.
     */
    private static String youtube(String id, boolean film) throws Exception {
        String page = Net.html("https://www.youtube.com/watch?v=" + id, Providers.browserHeaders(), true);
        StringBuilder text = new StringBuilder();
        for (String re : new String[]{"\"title\":\"([^\"]{0,200})", "\"keywords\":\\[([^\\]]{0,600})", "\"shortDescription\":\"([^\"]{0,1200})"}) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(re).matcher(page);
            if (m.find()) text.append(' ').append(m.group(1));
        }
        String t = film ? text.toString().toLowerCase(Locale.ROOT) : "";   // word-matching only for films/shows
        java.util.List<int[]> hits = new java.util.ArrayList<>();          // {position, word index}
        for (int i = 0; film && i < WORDS.length; i++) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b(" + WORDS[i][0] + ")\\b").matcher(t);
            if (m.find()) hits.add(new int[]{m.start(), i});
        }
        if (!hits.isEmpty()) {
            // first-mentioned genres win; at most two, like "Drama · Crime"
            java.util.Collections.sort(hits, new java.util.Comparator<int[]>() { @Override public int compare(int[] a, int[] b) { return a[0] - b[0]; } });
            String a = WORDS[hits.get(0)[1]][1];
            return hits.size() > 1 ? a + " · " + WORDS[hits.get(1)[1]][1] : a;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"category\":\"([^\"]{2,40})\"").matcher(page);
        if (!m.find()) return null;
        String cat = m.group(1).replace("\\u0026", "&");
        return film && cat.startsWith("Film") ? null : cat;
    }

    static String kindLabel(String kind) {
        if (KindGlyph.TV.equals(kind)) return "TV Show";
        if (KindGlyph.MOVIE.equals(kind)) return "Movie";
        if (KindGlyph.PODCAST.equals(kind)) return "Podcast";
        return "Video";
    }
}
