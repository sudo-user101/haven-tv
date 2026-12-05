package com.homeswitch.launcher;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Owns each profile's JSON and JPEG copies. Changes publish only after the JSON write succeeds. */
final class WatchlistStore {
    private static final Map<String, WatchlistStore> PROFILES = new HashMap<>();
    private final File folder;
    private final AtomicFile file;
    private Watchlist list;
    private boolean retired;
    private long lastSavedAt;

    static synchronized WatchlistStore get(Context context, String profile) {
        WatchlistStore store = PROFILES.get(profile);
        if (store == null) {
            store = new WatchlistStore(context, profile);
            PROFILES.put(profile, store);
        }
        return store;
    }

    static synchronized void deleteProfile(Context context, String profile) {
        WatchlistStore store = get(context, profile);
        synchronized (store) {
            store.retired = true;
            store.file.delete();
            File[] images = store.folder.listFiles();
            if (images != null) for (File image : images) image.delete();
            store.folder.delete();
        }
        PROFILES.remove(profile);
    }

    private WatchlistStore(Context context, String profile) {
        folder = new File(context.getFilesDir(), "watchlist-" + profile);
        file = new AtomicFile(new File(folder, "entries.json"));
        try {
            list = Watchlist.load(new String(file.readFully(), StandardCharsets.UTF_8));
        } catch (IOException | IllegalArgumentException e) {
            if (!file.getBaseFile().exists()) list = new Watchlist();
            else {
                Log.w("HomeLauncher", "Could not read watchlist", e);
                list = new Watchlist();
                retired = true;
            }
        }
        if (!retired) trimOrphans();
        List<Watchlist.Entry> saved = list.entries();
        if (!saved.isEmpty()) lastSavedAt = saved.get(0).savedAt;
    }

    synchronized int size() { return list.size(); }

    synchronized List<Watchlist.Entry> entries() { return list.entries(); }

    synchronized Watchlist.Entry find(LookupTitle title, int year) {
        return list.findPlaybackTitle(title.name, year);
    }

    synchronized Watchlist.Entry add(LookupTitle title, int year, String source) {
        if (retired || title.name.trim().isEmpty() || list.find(title.name, year) != null) return null;
        Watchlist.Entry entry = new Watchlist.Entry(title.name, year, Collections.<Watchlist.Actor>emptyList(),
                null, source, Math.max(System.currentTimeMillis(), lastSavedAt + 1));
        Watchlist.Entry displaced = list.add(entry);
        if (!persist()) {
            list.remove(entry);
            if (displaced != null && displaced != entry) list.add(displaced);
            return null;
        }
        lastSavedAt = entry.savedAt;
        deleteArtwork(displaced);
        return entry;
    }

    synchronized boolean remove(Watchlist.Entry selected) {
        if (retired) return false;
        Watchlist.Entry current = list.findPlaybackTitle(selected.title, selected.year);
        if (current == null || current.savedAt != selected.savedAt || !list.remove(current)) return false;
        if (!persist()) {
            list.add(current);
            return false;
        }
        deleteArtwork(current);
        return true;
    }

    void enrich(Context context, ShelfItem item, Watchlist.Entry pending) {
        String prefix = UUID.randomUUID().toString().replace("-", "");
        synchronized (this) {
            if (retired || list.find(pending.title, pending.year) != pending) return;
        }
        Credits.Details details = Credits.lookup(context, item);
        String poster = ArtworkStorage.saveWatchlistImage(folder, prefix + "-poster.jpg",
                item.posterUrl != null ? item.posterUrl : details.poster, 500);
        if (poster == null && item.posterUrl != null)
            poster = ArtworkStorage.saveWatchlistImage(folder, prefix + "-poster.jpg", details.poster, 500);
        if (poster == null && details.poster == null)
            poster = ArtworkStorage.saveWatchlistImage(folder, prefix + "-poster.jpg", Credits.fallbackPoster(item), 500);

        List<Watchlist.Actor> cast = new ArrayList<>();
        for (Credits.Person person : details.cast) {
            if (person.name.trim().isEmpty()) continue;
            String url = person.photo == null ? Credits.imdbPhoto(person.name) : person.photo;
            String photo = ArtworkStorage.saveWatchlistImage(folder, prefix + "-cast" + cast.size() + ".jpg", url, 185);
            cast.add(new Watchlist.Actor(person.name, photo));
            if (cast.size() == Watchlist.CAST_LIMIT) break;
        }
        Watchlist.Entry complete = pending.withDetails(pending.year > 0 ? pending.year : details.startYear, cast, poster);
        synchronized (this) {
            if (retired || !list.remove(pending)) {
                deleteArtwork(complete);
                return;
            }
            // Metadata may identify a known-year copy of this title saved while enrichment ran.
            if (list.find(complete.title, complete.year) != null) {
                if (!persist()) list.add(pending);
                deleteArtwork(complete);
                return;
            }
            list.add(complete);
            if (!persist()) {
                list.remove(complete);
                list.add(pending);
                deleteArtwork(complete);
            }
        }
    }

    File image(String name) {
        return name == null ? null : new File(folder, name);
    }

    private boolean persist() {
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(list.save().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
            return true;
        } catch (IOException e) {
            file.failWrite(out);
            Log.w("HomeLauncher", "Could not write watchlist", e);
            return false;
        }
    }

    private void deleteArtwork(Watchlist.Entry entry) {
        if (entry == null) return;
        if (entry.posterFile != null) image(entry.posterFile).delete();
        for (Watchlist.Actor actor : entry.cast) if (actor.photoFile != null) image(actor.photoFile).delete();
    }

    private void trimOrphans() {
        File[] files = folder.listFiles();
        if (files == null) return;
        Set<String> used = new HashSet<>();
        for (Watchlist.Entry entry : list.entries()) {
            used.add(entry.posterFile);
            for (Watchlist.Actor actor : entry.cast) used.add(actor.photoFile);
        }
        for (File candidate : files) {
            String name = candidate.getName();
            if (name.endsWith(".jpg") && !used.contains(name)) candidate.delete();
        }
    }
}
