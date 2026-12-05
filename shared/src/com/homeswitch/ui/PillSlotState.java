package com.homeswitch.ui;

public final class PillSlotState {
    public static final long PREVIEW_LABEL_MIN_MS = 900;

    public static String previewLabel(String kind, String genre, float displayedProgress) {
        return displayedProgress >= .5f && genre != null && !genre.isEmpty() ? genre : kind;
    }

    public enum Context { AMBIENT, GENRE, CAST, NOW_PLAYING, CAMERA, ALERT }
    public enum Preview { INACTIVE, OPENING, LOADING, IMMINENT, PLAYING, PAUSED }
    public enum Content { PROFILE, KIND, PERSON, COVER, THUMBNAIL, ALERT, PLAY, DRAW_PLAY, PAUSE, LENGTH, TOMATOES, SCORE, COUNTDOWN, DOTS }

    public static Content content(Context context, Preview preview, boolean sleeping) {
        if (sleeping) return Content.COUNTDOWN;
        boolean active = preview == Preview.IMMINENT || preview == Preview.PLAYING || preview == Preview.PAUSED;
        switch (context) {
            case CAST: return Content.PERSON;
            case NOW_PLAYING: return Content.COVER;
            case CAMERA: return Content.THUMBNAIL;
            case ALERT: return Content.ALERT;
            case GENRE:
                if (active) return Content.PLAY;
                if (preview == Preview.OPENING || preview == Preview.LOADING) return Content.PAUSE;
                return Content.KIND;
            default:
                if (active) return Content.PLAY;
                return preview == Preview.LOADING ? Content.PAUSE : Content.PROFILE;
        }
    }
}
