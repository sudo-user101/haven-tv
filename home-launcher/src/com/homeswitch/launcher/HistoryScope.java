package com.homeswitch.launcher;

/** A mode, all modes of one profile, or all profiles. */
final class HistoryScope {
    final String profile, mode;

    HistoryScope(String profile, String mode) {
        if (profile == null && mode != null) throw new IllegalArgumentException("A mode needs a profile");
        this.profile = profile;
        this.mode = mode;
    }

    String where() {
        return profile == null ? null : mode == null ? "profile=?" : "profile=? AND mode=?";
    }

    String[] args() {
        return profile == null ? null : mode == null ? new String[]{profile} : new String[]{profile, mode};
    }

    boolean matches(String candidateProfile, String candidateMode) {
        return profile == null || profile.equals(candidateProfile) && (mode == null || mode.equals(candidateMode));
    }

    boolean matchesRanking(String key) {
        int colon = key.indexOf(':');
        return colon < 0 ? matches(key, ViewingModes.DEFAULT)
                : matches(key.substring(0, colon), key.substring(colon + 1));
    }

    boolean matchesFinder(String key) {
        int first = key.indexOf(':'), last = key.lastIndexOf(':');
        return first >= 0 && last > first && matches(key.substring(0, first), key.substring(first + 1, last));
    }
}
