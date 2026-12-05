package com.homeswitch.launcher;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ModeCatalogue {
    static final class Card {
        final String id, title, description, photo;
        final String[][] channels;
        final double share;
        final int maxSeconds, energy;
        final Map<String, MusicTag> musicTags = new LinkedHashMap<>();
        /** Optional area finder: searches to rotate through, and words a title needs to count. */
        final String[] queries, words;

        Card(JSONObject row) throws Exception {
            id = row.getString("id");
            title = row.getString("title");
            description = row.optString("description");
            photo = row.optString("photo");
            double fraction = row.optDouble("share", 1);
            share = Double.isNaN(fraction) ? 1 : Math.max(0, Math.min(1, fraction));
            maxSeconds = Math.max(0, row.optInt("maxSeconds"));
            energy = energy(row);
            JSONArray verified = row.getJSONArray("channels");
            List<String[]> entries = new ArrayList<>();
            for (int i = 0; i < verified.length(); i++) {
                JSONObject channel = verified.getJSONObject(i);
                String channelId = channel.getString("id"), name = channel.getString("name");
                if (channelId.matches("UC[A-Za-z0-9_-]{22}") && !name.isEmpty()) {
                    entries.add(new String[]{channelId, name});
                    int band = energy(channel);
                    String family = channel.optString("family", null);
                    musicTags.put(channelId, new MusicTag(this, band, family));
                }
            }
            channels = entries.toArray(new String[0][]);
            JSONObject finder = row.optJSONObject("finder");
            queries = strings(finder == null ? null : finder.optJSONArray("queries"));
            words = strings(finder == null ? null : finder.optJSONArray("words"));
        }

        private static String[] strings(JSONArray a) {
            if (a == null) return new String[0];
            String[] out = new String[a.length()];
            for (int i = 0; i < out.length; i++) out[i] = a.optString(i);
            return out;
        }
    }

    private static final class MusicTag {
        final Card card;
        final int energy;
        final String family;

        MusicTag(Card card, int energy, String family) {
            this.card = card;
            this.energy = energy;
            this.family = family;
        }
    }

    private static int energy(JSONObject row) {
        int band = row.optInt("energy");
        return band >= 1 && band <= 4 ? band : 0;
    }

    final List<Card> interests = new ArrayList<>(), discover = new ArrayList<>(), musicGenres = new ArrayList<>();
    final java.util.Set<String> deepTech = new java.util.HashSet<>();
    private final java.util.Map<String, List<Card>> interestsByChannel = new java.util.HashMap<>();
    private final Map<String, Card> musicByGenre = new LinkedHashMap<>();
    private final Map<String, MusicTag> musicByChannel = new LinkedHashMap<>();
    private final Map<String, Card> musicByArtist = new LinkedHashMap<>();
    boolean musicChannel(String id) { return musicByChannel.containsKey(id); }

    private static ModeCatalogue instance;

    int musicGenreBand(String genre) {
        Card card = musicByGenre.get(MusicSequence.genreKey(genre));
        if (card != null && card.energy > 0) return card.energy;
        return MusicSequence.infer(genre, 0, null, 0, null, null, null, null).band;
    }

    MusicSequence.Song music(ShelfItem item, String genre, JSONObject details, String artist) {
        MusicTag channel = musicByChannel.get(item.channelId);
        Card card = musicByGenre.get(MusicSequence.genreKey(genre));
        if (channel != null && (genre == null || genre.isEmpty())) {
            card = channel.card;
            genre = card.title;
        }
        MusicRadio.Track radio = item.musicRadio;
        String detailsGenre = details == null ? null : SongDetails.clean(details.optString("genre", null));
        if (radio != null) detailsGenre = detailsGenre == null ? radio.genre : MusicRadio.sacredGenre(detailsGenre, radio.genre);
        return MusicSequence.infer(card == null ? genre : card.id, card == null ? 0 : card.energy, detailsGenre,
                channel == null ? 0 : channel.energy, channel == null ? null : channel.family,
                artist, item.title, item.musicUploadTitle,
                item.musicExplicit || radio != null && radio.explicit || details != null && details.optBoolean("explicit"));
    }

    MusicSequence.Song musicMix(Context context, ShelfItem item, String genre) {
        final android.content.SharedPreferences cache = MusicArtwork.cache(context);
        int band = item.musicBand > 0 ? item.musicBand : musicGenreBand(genre);
        return MusicSequence.mix(band, genre, item.title, item.mixTracklist,
                new java.util.function.Function<MixTracklist.Track, MusicSequence.Song>() {
                    @Override public MusicSequence.Song apply(MixTracklist.Track track) {
                        Card card = track.artist == null ? null : musicByArtist.get(MusicRules.artistKey(track.artist));
                        String catalogue = card == null ? OwnerMusic.genre(track.artist == null ? "" : track.artist) : card.id;
                        JSONObject details = track.artist == null ? null
                                : SongDetailsCache.cachedMusic(cache, track.artist, track.title);
                        return MusicSequence.infer(catalogue, 0, details == null ? null : details.optString("genre", null),
                                0, null, null, track.title, null, details != null && details.optBoolean("explicit"));
                    }
                });
    }

    List<Card> interestsFor(String channel) {
        List<Card> cards = interestsByChannel.get(channel);
        return cards == null ? java.util.Collections.<Card>emptyList() : cards;
    }

    static synchronized ModeCatalogue get(Context context) {
        if (instance == null) instance = new ModeCatalogue(context);
        return instance;
    }

    private ModeCatalogue(Context context) {
        try (InputStream in = context.getAssets().open("mode_catalogue.json")) {
            JSONObject catalogue = new JSONObject(new String(Net.readAll(in), StandardCharsets.UTF_8));
            read(catalogue.getJSONArray("interests"), interests);
            for (Card card : interests) for (String[] channel : card.channels)
                interestsByChannel.computeIfAbsent(channel[0], new java.util.function.Function<String, List<Card>>() {
                    @Override public List<Card> apply(String id) { return new ArrayList<>(); }
                }).add(card);
            read(catalogue.getJSONArray("discover"), discover);
            read(catalogue.getJSONArray("music_genres"), musicGenres);
            for (Card card : musicGenres) {
                musicByGenre.put(MusicSequence.genreKey(card.id), card);
                musicByGenre.put(MusicSequence.genreKey(card.title), card);
                for (String[] channel : card.channels)
                    musicByArtist.putIfAbsent(MusicRules.artistKey(channel[1].replaceFirst("(?i)\\s*[-–—]\\s*topic$", "")), card);
                for (Map.Entry<String, MusicTag> tag : card.musicTags.entrySet())
                    musicByChannel.putIfAbsent(tag.getKey(), tag.getValue());
            }
            List<Card> tech = new ArrayList<>();
            JSONArray blocked = catalogue.optJSONArray("deep_tech");
            if (blocked != null) read(blocked, tech);
            for (Card card : tech) for (String[] channel : card.channels) deepTech.add(channel[0]);
        } catch (Exception e) {
            Log.w(TrendingClient.TAG, "Could not load mode catalogue", e);
        }
    }

    private static void read(JSONArray rows, List<Card> into) throws Exception {
        for (int i = 0; i < rows.length(); i++) into.add(new Card(rows.getJSONObject(i)));
    }

    /** The picked interests that run an area finder. */
    List<Card> finders(ModeTastes tastes) {
        List<Card> out = new ArrayList<>();
        for (Card card : interests) if (tastes.interests.contains(card.id) && card.queries.length > 0 && card.words.length > 0) out.add(card);
        return out;
    }

    List<Card> limitedCards(ModeTastes tastes) {
        List<Card> out = new ArrayList<>();
        for (Card card : interests)
            if (tastes.interests.contains(card.id) && (card.share < 1 || card.maxSeconds > 0)) out.add(card);
        for (Card card : discover)
            if (tastes.discover.contains(card.id) && (card.share < 1 || card.maxSeconds > 0)) out.add(card);
        return out;
    }

    String[][] channels(ModeTastes tastes) {
        Map<String, String[]> unique = new LinkedHashMap<>();
        for (Card card : interests) if (tastes.interests.contains(card.id))
            for (String[] channel : card.channels) unique.put(channel[0], channel);
        for (Card card : discover) if (tastes.discover.contains(card.id))
            for (String[] channel : card.channels) unique.put(channel[0], channel);
        for (String artist : tastes.artists) {
            int bar = artist.indexOf('|');
            String id = bar < 0 ? artist : artist.substring(0, bar);
            if (id.matches("UC[A-Za-z0-9_-]{22}")) unique.put(id, new String[]{id, bar < 0 ? "" : artist.substring(bar + 1)});
        }
        return unique.values().toArray(new String[0][]);
    }
}
