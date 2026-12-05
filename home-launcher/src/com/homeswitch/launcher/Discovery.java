package com.homeswitch.launcher;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Locale;
import java.util.Set;

final class Discovery {
    static final int ANCHOR_LIMIT = 64;
    enum Strategy { PERSONAL, RELATED, EXPLORE }
    enum Reason { LIKED, COMPLETED, BOOKMARKED, CREATOR, FAVOURITE_ARTISTS, NEW, TASTE, MUSIC_SEED, MUSIC_RELEASE, MUSIC_BURST }
    private static final Strategy[] SLOTS = {Strategy.PERSONAL, Strategy.RELATED, Strategy.PERSONAL, Strategy.EXPLORE};

    private static final java.util.regex.Pattern VERIFIED_RELATION = java.util.regex.Pattern.compile(
            "(?:tmdb:collection|(?:tmdb|tvmaze):person):[1-9][0-9]*|imdb:person:nm[0-9]+"
                    + "|mb:artist:[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}"
                    + "|youtube:creator:UC[A-Za-z0-9_-]{22}");

    static final class Identity {
        final String id, title;
        final Set<String> credits;

        Identity(String id, String title, Set<String> credits) {
            this.id = id;
            this.title = title;
            Set<String> verified = new LinkedHashSet<>();
            for (String key : credits) if (VERIFIED_RELATION.matcher(key).matches()) verified.add(key);
            this.credits = Collections.unmodifiableSet(verified);
        }

        String relation(Identity other) {
            if (other == null || id.equals(other.id)) return null;
            for (String key : credits) if (other.credits.contains(key)) return key;
            return null;
        }
    }

    static boolean quiet(long now, long lastKeyAt) { return now - lastKeyAt >= 30_000; }

    static final class Tag {
        final Strategy strategy;
        final Reason reasonType;
        final String relatedId, relatedTitle, evidence, anchorId;

        Tag(Strategy strategy, Reason reasonType, String relatedId, String relatedTitle, String evidence, String anchorId) {
            this.strategy = strategy;
            this.reasonType = reasonType;
            this.relatedId = relatedId;
            this.relatedTitle = relatedTitle;
            this.evidence = evidence;
            this.anchorId = anchorId;
        }

        String explanation() {
            if (reasonType == null || evidence == null || evidence.isEmpty()) return null;
            return explanationFor(reasonType, relatedTitle);
        }
    }

    static Tag related(Identity candidate, Identity anchor, String anchorId, Reason reason) {
        if (candidate == null || reason == null) return null;
        String evidence = candidate.relation(anchor);
        return evidence == null ? null : new Tag(Strategy.RELATED, reason, anchor.id, anchor.title, evidence, anchorId);
    }

    private static String explanationFor(Reason reason, String title) {
        switch (reason) {
            case LIKED: return label("Because you liked ", title);
            case COMPLETED: return label("You finished ", title);
            case CREATOR: return label("More from ", title);
            case FAVOURITE_ARTISTS: return "From your favourite artists";
            case MUSIC_SEED: return label("Because you like ", title);
            case MUSIC_RELEASE: return label("New from ", title);
            case MUSIC_BURST: return title == null || title.trim().isEmpty() ? null : "New to you · similar to " + title.trim();
            default: return null;
        }
    }

    static String freshMusicLabel(String artist, long published, long now) {
        return published > 0 && published <= now && now - published < 14 * ForYou.DAY
                ? label("New from ", artist) : null;
    }

    private static String label(String prefix, String title) {
        if (title == null || title.trim().isEmpty()) return null;
        String name = title.trim();
        int limit = 34 - prefix.length();
        if (name.codePointCount(0, name.length()) > limit)
            name = name.substring(0, name.offsetByCodePoints(0, limit - 1)).trim() + "…";
        return prefix + name;
    }

    static String name(Enum<?> value) {
        return value == null ? null : value.name().toLowerCase(Locale.ROOT);
    }

    static final class Decision {
        final Strategy requested, served;
        final int slot, offset;
        final Tag tag;

        Decision(int slot, int offset, Strategy served, Tag tag) {
            this.slot = slot;
            this.offset = offset;
            this.tag = tag;
            requested = SLOTS[slot];
            this.served = served;
        }

        Decision tagged(Tag tag) { return new Decision(slot, offset, served, tag); }

        boolean fallback() { return offset != 0; }
    }

    static final class Rotation {
        private int slot;

        Decision choose(Set<Strategy> available) {
            for (int i = 0; i < SLOTS.length; i++) {
                Strategy strategy = SLOTS[(slot + i) % SLOTS.length];
                if (available.contains(strategy)) return new Decision(slot, i, strategy, null);
            }
            return new Decision(slot, SLOTS.length, null, null);
        }

        void promote(Decision decision) {
            if (decision != null && slot == decision.slot)
                slot = (slot + (decision.served == null ? 1 : decision.offset + 1)) % SLOTS.length;
        }

        void reset() { slot = 0; }
    }

    static Map<Strategy, Tag> tags() { return new EnumMap<>(Strategy.class); }

    static final class ExplanationSlots {
        private int remaining = 3;

        boolean next() {
            if (remaining > 0) {
                remaining--;
                return false;
            }
            remaining = 3;
            return true;
        }
    }

    enum MusicType { PERFORMANCE, OTHER, UNKNOWN }

    private static final java.util.regex.Pattern OTHER = java.util.regex.Pattern.compile(
            "\\b(?:interview|behind the scenes|making of|reaction|tutorial|review|documentary|trailer|teaser|fan edit|remix|cover|lyrics|lyric video|visualizer|visualiser|karaoke)\\b");

    static MusicType musicType(String upload, String channel) {
        String title = SongMatch.normalize(upload);
        if (OTHER.matcher(title).find()) return MusicType.OTHER;
        SongVideo.Tier tier = SongVideo.officialTier(upload);
        if (tier == SongVideo.Tier.VIDEO || tier == SongVideo.Tier.LIVE || tier == SongVideo.Tier.AUDIO
                || SongVideo.isTopic(channel)) return MusicType.PERFORMANCE;
        return MusicType.UNKNOWN;
    }
}
