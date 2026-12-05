package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

final class OwnerMusic {
    static final String SCOPE = "p1";
    static final Set<String> GENRES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "hip-hop", "old-school-hip-hop", "r&b", "rock", "country", "private-school-piano")));
    static final String[] GENRE_IDS = {"hip-hop", "old-school-hip-hop", "rnb", "rock", "country", "private-school-piano"};
    static final String[][] ARTISTS = {
            {"Lil Uzi Vert", "Hip-Hop"}, {"Juice WRLD", "Hip-Hop"},
            {"The Weeknd", "R&B"}, {"Tory Lanez", "Hip-Hop"}
    };

    static String genre(String name) {
        for (String[] artist : ARTISTS) if (MusicRules.artistKey(name).equals(MusicRules.artistKey(artist[0])))
            return artist[1];
        return null;
    }
}
