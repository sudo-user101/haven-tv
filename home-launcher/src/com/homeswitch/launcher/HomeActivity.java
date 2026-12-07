package com.homeswitch.launcher;

import com.homeswitch.performance.PerformanceLink;
import com.homeswitch.motion.Spring;
import com.homeswitch.apps.AppsPress;
import com.homeswitch.ui.Avatar;
import com.homeswitch.ui.GlassContrast;
import com.homeswitch.ui.Glyph;
import com.homeswitch.ui.KindGlyph;
import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.Motion;
import com.homeswitch.ui.PillGlass;
import com.homeswitch.ui.PillMetrics;
import com.homeswitch.ui.PillSlot;
import com.homeswitch.ui.PillSlotState;
import com.homeswitch.ui.PillView;
import com.homeswitch.ui.SleepAvatar;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The home screen: full-screen artwork/previews from YouTube and Plex behind a
 * frosted-glass dock of apps. ▲ = full screen (◀ ▶ browse, OK play), hold OK or
 * MENU = home screen settings.
 */
public class HomeActivity extends Activity implements Feeds.Listener {

    /** Original dock order, before profile customisations and migrations. */
    static final String[] DOCK = {
            "com.google.android.youtube.tv",
            "com.plexapp.android",
            "tv.sabcplus.vod",
            "com.mitv.tvhome.mitvplus",
            "settings"
    };

    /** All Apps: a grid of 5 per row, tiles the size of the dock's and lined up with it. */
    private static final int APPS_COLS = 5, TILE_W = 150, TILE_H = 88, TILE_GAP = 20, GRID_ROW = TILE_H + TILE_GAP,
            APPS_PAD = 18, APPS_VISIBLE_ROWS = 3, APPS_GAP = 22;
    private int appsAreaH = APPS_PAD + GRID_ROW;          // grows with the number of rows (up to 3 visible)
    /** Apps that never appear in the apps row (the dock gear already opens Android settings). */
    private static final java.util.Set<String> ALWAYS_HIDDEN = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.homeswitch.launcher", "com.homeswitch.tv", "com.homeswitch.airplay"));

    private static final long ROTATE_MS = 60_000, PREVIEW_DELAY_MS = 4_000;

    private Feeds feeds;
    private final com.homeswitch.motion.Motion.Input remote = new com.homeswitch.motion.Motion.Input();
    private Backdrop backdrop;
    private FrameLayout homeContent;
    private BackdropScrim scrim;
    private android.animation.ValueAnimator scrimFade;
    private View hint;
    private LinearLayout dock, appsRow, shelf;
    private FrameLayout pillGroup, pillIndicators, dockLayer;
    private View pillIndicatorSlot;
    private WatchlistCircle watchlistCircle;
    private TrailerEndCard endCard;
    private final PlayerButtonFocus cardFocus = new PlayerButtonFocus(PlayerButtonFocus.BOOKMARK);
    private ShelfItem cardItem, homeCardNext;
    private Bitmap cardPoster, homeCardNextImage, homeCardThumb;
    private String cardPosterUrl;
    private boolean cardCancelled, cardHandoff, cardSound, homeCardAdvancing, homeCardPill;
    private int cardVote;
    private WatchlistStore watchlistStore;
    private String watchlistProfile;
    private WatchlistOverlay watchlistOverlay;
    private int homeFocusPolicy;
    private FrameLayout root;
    private android.widget.ScrollView appsScroll;
    private FrameLayout.LayoutParams shelfLp;
    private boolean inApps = false;
    private LinearLayout titleBlock;
    private FrameLayout titleContainer;
    private TextView title, subtitle;
    private ImageView logo;
    private ShelfItem fullNext;
    private FullNextPlan<ShelfItem> fullNextPlan;
    private final java.util.Set<String> failedFullNext = new java.util.HashSet<>();
    private int poolGeneration;
    private Bitmap fullNextImage;
    private boolean nextCancelled, nextTransition, fromStartHeld, fromStartDone;
    private static final String[] LISTENING_LABELS = {"Auto", "Discover", "Chill", "Party"};
    private int listeningCursor = -1, selectedListeningMode, channelOffset;
    private List<MusicSequence.Channel> channelChoices;
    private boolean listeningSummary;
    private LikedSongsPanel likedSongsPanel;
    private String listeningProfile, listeningViewMode;
    private final java.util.function.IntConsumer choosePillMode = new java.util.function.IntConsumer() {
        @Override public void accept(int option) {
            if (listeningSummary) openMusicChoice(option);
            else if (channelChoices == null) applyListeningMode(option);
            else applyChannel(option + channelOffset);
        }
    };

    private long controlsUntil, nextDeadline, nextCountdownMs, requestedPosition, seekDisplayUntil;
    private long exitDownTime = -1;
    private int exitKey;
    private int fullPillMode = -1;
    private ShelfItem renderedFullItem;
    private long fullKeyAt;
    private PlayerContent playbackBox;
    private MorphText playbackTitle, playerTitle, pausedSongLine, nextLabel;
    private TextView elapsedLabel, remainingLabel;
    private View playerTimes, playbackTimes;
    private TextView liveLabel;
    private View pillCircle;
    private Typeface playerRegular;
    private int nextTextWidth;
    private static final int PLAYER_VEIL = GlassContrast.playerVeil();
    private PillPlayback playbackProgress, nextRing;
    private final PlayerButtonFocus playerFocus = new PlayerButtonFocus();
    private final PlaybackBackStack<ShelfItem> fullBack = new PlaybackBackStack<>();
    private long replayPosition = -1;
    private boolean manualNextWaiting;
    private long manualNextStartedAt;
    private String measuredNextId;
    private static final String MANUAL_NEXT_STATUS = "manual-next-status";
    private boolean fullItemStarted;
    private PlayerButtons playerButtons;
    private boolean playerCaptions;
    private static final String PLAYER_CAPTIONS = "player_captions";
    private MusicInfoLoad musicInfoLoad;
    private int infoApproach = PlayerButtonFocus.NONE;
    private final Runnable warmPlayerInfo = new Runnable() {
        @Override public void run() {
            if (nearPlayerInfo() && musicItem(current())) requestMusicInfo(current(), null);
        }
    };
    private android.widget.LinearLayout musicQueuePanel;
    private List<ShelfItem> queueTracks = Collections.emptyList();
    private int queueSelection;
    private boolean queueBrowsing;
    private PlayerInfoSheet playerInfoSheet;
    private String playerInfoKey;
    private final java.util.Set<String> playerInfoLoading = new java.util.HashSet<>();
    private static final int COMPACT = 0, PLAYER = 1, UP_NEXT = 2, ALERT = 3, PAUSED = 4;
    /** Full screen: the channel's picture takes the circle after this long; its name shows now and then. */
    private static final long CHANNEL_AFTER_MS = 10_000, CHANNEL_NAME_MS = 5_000;
    private ArtistScreenSaver artistScreenSaver;
    private int screenSaverWakeKey = -1;
    private final PlaybackInput.PausedRefresh pausedMusicRefresh = new PlaybackInput.PausedRefresh();
    private long fullEnteredAt, currentShownAt, listeningModeUntil;
    private String fullListeningModeLabel, renderedListeningModeLabel;
    private final Runnable listeningModeExpired = new Runnable() {
        @Override public void run() {
            if (fullscreen) renderFullscreenPill(islandShown, false);
        }
    };
    private boolean fullChannelName, pausedTitleShown;
    private int fullVariant = -1;
    private CharSequence homeTitleText, homeSubtitleText;
    private int highlightRequest;

    private static boolean artistInterview(ShelfItem item) {
        return item != null && item.youtubeExtra == YouTubeTileRules.Extra.INTERVIEW;
    }

    private static boolean musicItem(ShelfItem item) { return item != null && item.music(); }

    private static boolean creatorVideo(ShelfItem item) {
        return item != null && item.youtubeId != null && item.previewUrl == null
                && (item.youtubeCreator() || item.channelId != null
                && !KindGlyph.MOVIE.equals(item.kind()) && !KindGlyph.TV.equals(item.kind()));
    }

    private boolean fullCreatorVideo() { return fullscreen && creatorVideo(current()); }
    private PillSlot pillSlot;
    private Avatar profilePicture;
    private String profileName;

    /** Who's watching: their picture in the clock pill. */
    private int profileColor;

    private void showProfile() {
        AppPrefs.Profile me = AppPrefs.current(this);
        if (profilePicture != null && profileColor == me.color && me.name.equals(profileName)) return;
        profileColor = me.color;
        profileName = me.name;
        profilePicture = new Avatar(me.name, me.color);
        updatePillSlot();
    }
    /** The tile you chose last. Focus only ever moves when you press a button. */
    private View lastTile;
    private long lastKeyAt;

    /** After 10 minutes on the home screen, and every 10 minutes after, find 20 more videos per app (up to 150). */
    private final Runnable discover = new Runnable() {
        @Override public void run() {
            feeds.discoverMore();
            h.postDelayed(this, 10 * 60_000L);
        }
    };

    private final IdleTimer idleTimer = new IdleTimer();
    private boolean lowPower, idleWakePending, feedsChangedWhileIdle;
    private boolean idleFadeFinished;
    static volatile boolean apexIdle;
    private long apexRendererTrimUntil;
    private final Runnable rendererHygiene = new Runnable() {
        @Override public void run() {
            maintainRenderer();
            if (started && pausedAt < 0) h.postDelayed(this, 60_000);
        }
    };

    private boolean quietDock() {
        android.os.PowerManager power = getSystemService(android.os.PowerManager.class);
        return power != null && power.isInteractive() && idleEligible() && !inApps && !homeBounce.launching
                && cardItem == null && !cardHandoff && !nextTransition && !showingNext()
                && idleTimer.idleFor(islandNow(), PerformanceLink.IDLE_MS);
    }

    static boolean apexQuietDock() { return activeHome != null && activeHome.quietDock(); }

    static String apexTrimRenderer() {
        HomeActivity home = activeHome;
        if (home == null || !home.quietDock()) return null;
        LauncherApplication.trimCaches(home);
        home.trimLiveUi();
        home.apexRendererTrimUntil = home.islandNow() + 5 * 60_000;
        home.maintainRenderer();
        return home.apexRendererTrimUntil == 0 ? "trimmed" : "queued for the next preview boundary";
    }

    private final Runnable maintainAtPreviewBoundary = new Runnable() {
        @Override public void run() { maintainRenderer(); }
    };

    private void maintainRenderer() {
        if (!quietDock()) return;
        boolean forced = apexRendererTrimUntil > islandNow();
        if ((forced || !lowPower && backdrop.rendererDue()) && backdrop.recycleDockRenderer(forced))
            apexRendererTrimUntil = 0;
    }
    private final Runnable idleCheck = new Runnable() {
        @Override public void run() {
            if (idleTimer.expired(islandNow()) && idleEligible()) enterLowPower();
        }
    };

    private boolean idleEligible() {
        return resumed && pausedAt < 0 && hasWindowFocus() && !fullscreen && appsOrbit == null && watchlistOverlay == null;
    }

    private void scheduleIdleCheck() {
        apexIdle = lowPower && idleFadeFinished && idleEligible();
        idleTimer.visible(idleEligible(), islandNow());
        h.removeCallbacks(idleCheck);
        if (!lowPower && idleTimer.deadline() != Long.MAX_VALUE) h.postAtTime(idleCheck, idleTimer.deadline());
    }

    private void noteHomeActivity() {
        idleTimer.activity(islandNow());
        exitLowPower(true);
        scheduleIdleCheck();
    }

    private void wakeForIslandAlert() {
        if (lowPower) noteHomeActivity();
    }

    private void enterLowPower() {
        lowPower = true;
        clearTrailerCard();
        ModeEffects.paused = true;
        modeDot.setVisibility(View.INVISIBLE);
        idleFadeFinished = false;
        android.util.Log.i("HomeLauncher", "low-power enter");
        Workers.lowPower(true);
        frameDebug.lowPower(true);
        for (Runnable task : new Runnable[]{startPreview, rotate, discover, infoTick, sleepTick, islandTick,
                playbackTick, showRunnable, pillArrival, showBulkProgress, prefetchNeighbours})
            h.removeCallbacks(task);
        ++showToken;
        ++highlightRequest;
        ++rankingRequest;
        ranking = advanceWhenRanked = artworkPending = previewAfterArtwork = false;
        pendingSkip = null;
        resetPreviewFailure();
        stopDebugPill();
        stopSmartHome();
        if (info != null) info.hide();
        sleepActive = false;
        sleepAvatar.pause();
        pillTime();
        renderIsland(null, false);
        islandShown = null;
        islandExpanded = false;
        avatarRing.stop();
        pillProgress.setActive(false);
        offline.setStarted(false);
        backdrop.fadePreviewToStill(new Runnable() {
            @Override public void run() {
                backdrop.trimArtwork();
                // Keep the front artwork and the visible pill. Drop the caches behind them.
                Images.get(HomeActivity.this).trimMemory();
                ambientArt.evictAll();
                Glyph.trimCache();
                pillSlot.release();
                pillGlass.release();
                idleFadeFinished = true;
                scheduleIdleCheck();
            }
        });
    }

    private void exitLowPower(boolean restoreHome) {
        if (!lowPower) return;
        apexIdle = false;
        lowPower = false;
        ModeEffects.paused = !resumed;
        modeDot.setVisibility(View.VISIBLE);
        backdrop.finishIdleFade();
        android.util.Log.i("HomeLauncher", "low-power exit");
        frameDebug.lowPower(false);
        Workers.lowPower(false);
        if (!restoreHome) return;
        if (pausedAt >= 0) {
            idleWakePending = true;
            return;
        }
        restoreAfterIdle();
    }

    private void restoreAfterIdle() {
        idleWakePending = false;
        offline.setStarted(true);
        pillProgress.setActive(true);
        islandTick.run();
        h.post(infoTick);
        h.post(sleepTick);
        h.post(resumeIdleWork);
        h.postDelayed(discover, 10 * 60_000L);
        if (hasTilePreview() && !crashSafeMode) {
            previewState = PillSlotState.Preview.OPENING;
            pillFocusAt = islandNow();
            h.postAtTime(pillArrival, pillFocusAt + PillTimeline.ARRIVAL_MS);
        }
        h.postDelayed(startPreview, Feeds.PREVIEW_ALWAYS.equals(feeds.previewMode()) ? 600 : PREVIEW_DELAY_MS);
    }

    private final Runnable resumeIdleWork = new Runnable() {
        @Override public void run() {
            if (!resumed || pausedAt >= 0 || lowPower) return;
            startSmartHome();
            onArtworkProgress();
            if (feedsChangedWhileIdle) {
                feedsChangedWhileIdle = false;
                onFeedsChanged();
            }
            if (current() != null && backdrop.still() == null) showCurrent();
            else if (!ranking && upcomingItem() == null) planNext();
            loadPillInfo();
            scheduleRotation();
        }
    };

    private long artworkLoadStarted = -1;
    private final Runnable showBulkProgress = new Runnable() {
        @Override public void run() { onArtworkProgress(); }
    };

    @Override public void onArtworkProgress() {
        if (!started || lowPower) return;
        int[] pr = feeds.trending.progress();
        int pct = pr == null ? -1 : Math.min(99, pr[0] * 100 / Math.max(1, pr[1]));
        if (pct < 0) {
            artworkLoadStarted = -1;
            h.removeCallbacks(showBulkProgress);
            pillProgress.set(-1);
        } else {
            long now = android.os.SystemClock.uptimeMillis();
            if (artworkLoadStarted < 0) artworkLoadStarted = now;
            long delay = artworkLoadStarted + Motion.BUFFER_GRACE - now;
            h.removeCallbacks(showBulkProgress);
            if (delay > 0) h.postDelayed(showBulkProgress, delay);
            else pillProgress.set(pct / 100f);
        }
        long finished = feeds.trending.artworkFinished();
        if (resumed && finished > previousArtworkFinished)
            islandAlert("Artwork updated", "New pictures are ready for Home Screen.", new Glyph(Glyph.HOUSE, null));
        previousArtworkFinished = finished;
        Status.artwork(this, pct);
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private final java.util.Map<String, Integer> tileColors = new java.util.HashMap<>();
    private final java.util.Map<String, Drawable> appArt = new java.util.HashMap<>();
    private final android.util.LruCache<String, Bitmap> ambientArt = new android.util.LruCache<>(8);
    private final java.util.concurrent.ExecutorService artworkWorker = Workers.IO;

    private String currentPkg = DOCK[0];
    private java.util.List<String> dockPkgs = new java.util.ArrayList<>();
    private int appsVersion = -1;
    private List<ShelfItem> items;
    private int index = 0;
    /** Per tile: which image it is on and when that image first appeared. */
    private final java.util.Map<String, long[]> tileState = new java.util.HashMap<>();
    private final java.util.Random rnd = new java.util.Random();
    private String lastShown;
    private boolean fullscreen = false;
    private int showToken = 0, interviewFollowUpToken = -1, musicHandoffToken = -1;
    private boolean artworkPending, previewAfterArtwork;
    private FrameLayout dockLoading;
    private void showDockLoading() {
        h.removeCallbacks(hideDockLoading);
        if (dockLoading.getVisibility() != View.VISIBLE) {
            boolean reduced = MorphText.reduced(this);
            dockLoading.getChildAt(0).setVisibility(reduced ? View.GONE : View.VISIBLE);
            dockLoading.getChildAt(1).setVisibility(reduced ? View.VISIBLE : View.GONE);
            dockLoading.setAlpha(reduced ? 1f : .65f);
            dockLoading.setVisibility(View.VISIBLE);
            if (!reduced) dockLoading.animate().alpha(1f).setDuration(140).start();
        }
        h.postDelayed(hideDockLoading, 5_000);
    }

    private final Runnable hideDockLoading = new Runnable() {
        @Override public void run() { finishDockLoading(); }
    };

    private final Runnable rotate = new Runnable() {
        @Override public void run() {
            if (cardItem != null || backdrop.unmuted() || fullCreatorVideo()) return;   // you're watching: don't switch
            if (previewFailed || backdrop.previewing()) { h.postDelayed(this, 5_000); return; }   // let the trailer finish
            if (items != null && items.size() > 1 && !(backdrop.previewing() && fullscreen)) {
                advancePreview();
            }
        }
    };

    private void scheduleRotation() {
        h.removeCallbacks(rotate);
        if (lowPower || cardItem != null || appsOrbit != null || watchlistOverlay != null
                || !previewsEnabled || debugHoldPreview || items == null || items.size() < 2) return;
        long[] state = tileState.get(currentPkg);
        long delay = state == null ? ROTATE_MS : Math.max(1_000, ROTATE_MS - (System.currentTimeMillis() - state[1]));
        h.postDelayed(rotate, delay);
    }

    private static final String DEBUG_MODE_TASTES = "com.homeswitch.launcher.DEBUG_MODE_TASTES";
    private static final String DEBUG_INVALIDATE = "com.homeswitch.launcher.DEBUG_INVALIDATE";
    private long invalidateUntil;
    private String invalidateSample;
    private final Runnable finishInvalidateSample = new Runnable() {
        @Override public void run() {
            invalidateUntil = 0;
            android.util.Log.i("HomeLauncher", "DEBUG_INVALIDATE end sample=" + invalidateSample);
        }
    };

    private static final String DEBUG_PREVIEW = "com.homeswitch.launcher.DEBUG_PREVIEW";
    private static final String DEBUG_PREVIEW_SCALE = "com.homeswitch.launcher.DEBUG_PREVIEW_SCALE";
    private boolean previewsEnabled = true;
    private boolean debugHoldPreview;
    private boolean crashSafeMode;
    private boolean started;
    private volatile boolean resumed;
    private int approvedMusicPreview = -1, checkingMusicPreview = -1;
    private ShelfItem approvedMusicItem;

    private final Runnable startPreview = new Runnable() {
        @Override public void run() { startCurrentPreview(); }
    };

    private void startCurrentPreview() { startCurrentPreview(false); }

    private void startCurrentPreview(boolean fullNextPlayback) {
        ShelfItem it = current();
        String blocked = lowPower ? "lowPower" : appsOrbit != null ? "appsOrbit" : watchlistOverlay != null ? "watchlist"
                : homeBounce.launching ? "launching" : previewFailed ? "previewFailed" : !resumed ? "notResumed"
                : pausedAt >= 0 ? "paused" : backdrop.previewing() && !fullNextPlayback ? "alreadyPreviewing"
                : crashSafeMode && !fullscreen ? "crashSafe" : Net.offline() ? "offline" : !previewsEnabled ? "disabled"
                : swipeSettle.pending() ? "swipeSettling" : it == null ? "noItem" : !hasPreview(it) ? "noPreview"
                : Feeds.PREVIEW_OFF.equals(feeds.previewMode()) ? "previewOff" : null;
        if (blocked != null && !blocked.equals("alreadyPreviewing") && !blocked.equals("swipeSettling"))
            android.util.Log.i("HomeLauncher", "preview blocked: " + blocked + " tile=" + currentPkg);
        if (lowPower || appsOrbit != null || watchlistOverlay != null || homeBounce.launching || previewFailed || !resumed || pausedAt >= 0 || backdrop.previewing() && !fullNextPlayback
                || (crashSafeMode && !fullscreen) || Net.offline() || !previewsEnabled || swipeSettle.pending() || it == null || !hasPreview(it)
                || Feeds.PREVIEW_OFF.equals(feeds.previewMode()) && !(fullscreen && (musicItem(it) || it.feedbackContentId != null))) {
            if (fullNextPlayback) {
                backdrop.stopPreview("Up Next unavailable");
                if (fullscreen) exitFullscreen();
                clearTrailerCard();
            }
            return;
        }
        if (cardItem != null) return;
        if (artworkPending && !it.music()) {
            previewAfterArtwork = true;
            return;
        }
        if (!fullscreen && it.music() && (approvedMusicPreview != showToken || approvedMusicItem != it)) {
            checkMusicPreview(false);
            return;
        }
        if (it.music() && !musicPlaybackAllowed(it, musicLiveCadence.due() || pillPlaybackStarted)) {
            if (!fullscreen) checkMusicPreview(false);
            else if (fullNextPlayback) {
                backdrop.stopPreview("Music track unavailable");
                exitFullscreen();
            }
            return;
        }
        if (creatorVideo(it) && !it.music() && !fullscreen) {
            startHighlight(it);
            return;
        }
        playPreview(it, -1, fullNextPlayback);
    }

    private void startHighlight(final ShelfItem item) {
        if (!item.youtubeId.matches("[\\w-]{11}")) { playPreview(item, -1); return; }
        final android.content.SharedPreferences cache = getSharedPreferences(MetadataPrefs.HIGHLIGHTS, MODE_PRIVATE);
        final String id = item.youtubeId;
        long age = System.currentTimeMillis() - cache.getLong(id + ".at", 0);
        if (age >= 0 && age < YouTubeHighlights.CACHE_MS) {
            playPreview(item, cache.getLong(id, -1));
            return;
        }
        final int request = ++highlightRequest, showing = showToken;
        Workers.NETWORK.execute(new Runnable() {
            @Override public void run() {
                long found = -1;
                try {
                    String html = Net.html("https://www.youtube.com/watch?v=" + id, null, true);
                    found = YouTubeHighlights.watchPagePeak(html);
                    MetadataPrefs.save(cache, MetadataPrefs.HIGHLIGHTS,
                            cache.edit().putLong(id, found).putLong(id + ".at", System.currentTimeMillis()));
                } catch (java.io.IOException ignored) {}
                final long peak = found;
                h.post(new Runnable() { @Override public void run() {
                    if (request == highlightRequest && showing == showToken && resumed && pausedAt < 0
                            && !fullscreen && !backdrop.previewing() && !swipeSettle.pending()
                            && appsOrbit == null && watchlistOverlay == null && previewsEnabled && !Feeds.PREVIEW_OFF.equals(feeds.previewMode()))
                        playPreview(item, peak);
                } });
            }
        });
    }

    private void playPreview(ShelfItem it, long peak) { playPreview(it, peak, false); }

    private void playPreview(ShelfItem it, long peak, boolean fullNextPlayback) {
        if (!fullNextPlayback) maintainRenderer();
        // A new playback supersedes a rotation that was waiting for ranking.
        advanceWhenRanked = false;
        pendingSkip = null;
        previewStartedAt = android.os.SystemClock.uptimeMillis();
        preparePill(it, upcomingItem());
        long estimate = expectedLoad(it);
        if (ringItemToken != showToken) {
            android.util.Log.i("HomeLauncher", "ring tile=" + currentPkg
                    + " source=" + (it.previewUrl != null ? "native" : "yt"));
            ringItemToken = showToken;
        }
        long start = fullscreen && replayPosition >= 0 ? replayPosition
                : fullscreen && fullNextPlayback ? 0 : it.previewStartMs;
        if (it.previewUrl != null) backdrop.playVideo(it.previewUrl, start, it.previewFallbackUrl, replayPosition >= 0 ? start : it.previewFallbackStartMs, 4 * 60_000L, estimate, fullNextPlayback, filmTrailer(it));
        else if (it.youtubeId != null) backdrop.playYouTube(it.youtubeId,
                it.openUri != null && it.openUri.contains("/shorts/"), creatorVideo(it),
                LiveSources.cachedYouTubeLive(it), peak, estimate, fullNextPlayback, filmTrailer(it), it.mix(),
                it.music() && MusicRules.privatePlayback(ModePrefs.get(this, AppPrefs.currentId(this)).active.id), replayPosition);
        // While a preview plays, wait longer before moving on.
        scheduleRotation();
    }

    private FrameDebug frameDebug;
    private static HomeActivity activeHome;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        pendingMusicIntent = PLAY_PRIVATE_MUSIC.equals(getIntent().getAction());
        requestedFeedbackPlayback = PlaybackFeedback.PLAY.equals(getIntent().getAction());
        crashSafeMode = ((com.homeswitch.reliability.HavenApplication) getApplication()).crashedLastSession();
        if (crashSafeMode) android.util.Log.w("HomeLauncher", "Crash recovery: previews on hold until focus moves");
        frameDebug = new FrameDebug(getWindow());
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
        feeds = Feeds.get(this);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);

        root = new FrameLayout(this) {
            @Override public void onDescendantInvalidated(View child, View target) {
                if (invalidateUntil != 0 && islandNow() < invalidateUntil) {
                    String view = backdrop == null ? null : backdrop.layerName(target);
                    android.util.Log.d("HomeLauncher", "invalidate target=" + target.getClass().getName()
                            + " id=" + target.getId() + " layer=" + target.getLayerType()
                            + " child=" + child.getClass().getName() + " id=" + child.getId()
                            + " layer=" + child.getLayerType()
                            + " sample=" + invalidateSample + (view == null ? "" : " view=" + view));
                }
                super.onDescendantInvalidated(child, target);
            }
        };
        root.setWillNotDraw(true);
        homeContent = new FrameLayout(this);
        homeContent.setClipChildren(false);
        root.addView(homeContent, match());

        if (android.provider.Settings.Global.getInt(getContentResolver(), "homeswitch_strict_motion", 0) != 0) {
            android.os.StrictMode.setThreadPolicy(new android.os.StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build());
        }
        final Images images = Images.get(this);
        backdrop = new Backdrop(this);
        images.restoreBackdrop(new Images.StillCallback() {
            @Override public void onLoaded(Bitmap bitmap, String path) {
                if (!isDestroyed() && backdrop.still() == null && !backdrop.previewing()) {
                    backdrop.restoreImage(bitmap, path);
                }
            }
        });
        backdrop.setVideoListener(new Backdrop.VideoListener() {
            @Override public void onVideoShowing(boolean showing) { HomeActivity.this.onVideoShowing(showing); }
            @Override public void onPreviewState(PillSlotState.Preview state) {
                previewState = state;
                if (state == PillSlotState.Preview.PLAYING) resetPreviewFailure();
                if (state == PillSlotState.Preview.LOADING) {
                    ShelfItem item = current();
                    if (item != null) {
                        avatarRing.indicatorColor(playbackRingColor(item));
                        avatarRing.startLoading(expectedLoad(item));
                    }
                    updateLoadingPill();
                }
            }
            @Override public void onPreviewImminent() {
                if (previewState != PillSlotState.Preview.LOADING) return;
                previewState = PillSlotState.Preview.IMMINENT;
                updateLoadingPill();
            }
            @Override public void onPreviewFailed(boolean terminal, Integer code) {
                settleFull(FullPlayback.Reason.ERROR, code, false);
                if (terminal && !Net.offline() && retrySeedUpload()) return;
                if (terminal && fullscreen && resumed && !Net.offline()) {
                    final ShelfItem failed = current();
                    final int view = fullView, shown = showToken;
                    final String profile = AppPrefs.currentId(HomeActivity.this), mode = activeMode(profile);
                    h.post(new Runnable() { @Override public void run() {
                        if (fullscreen && resumed && view == fullView && shown == showToken && currentScope(profile, mode))
                            recoverFullNext(failed, failed, FullPlayback.Reason.ERROR, false);
                    } });
                } else previewFailed(terminal);
            }
            @Override public void onPreviewPlaying() { trackPreviewStart(); }
            @Override public void onLoadingProgress(float fraction) { avatarRing.updateLoading(fraction); }
            @Override public void onBuffering(boolean buffering) { avatarRing.setBuffering(buffering); }
            @Override public void onPreviewEnded() {
                settleFull(FullPlayback.Reason.EXIT, null, false);
                settleHomeWatch(false);
                if (avatarRing != null) avatarRing.hideLoading();
                resetPillPlayback();
                h.removeCallbacks(pillArrival);
                previewState = PillSlotState.Preview.INACTIVE;
                if (!previewFailed) pillTime();
                h.removeCallbacks(maintainAtPreviewBoundary);
                h.post(maintainAtPreviewBoundary);
            }
            @Override public void onPreviewCompleting() {
                if (dislikeAdvance != null) {
                    endDislikeCountdown();
                    dislikeEndedNaturally = true;
                }
                boolean transitioning = nextTransition || fullNextRecovery != null;
                settleFull(transitioning ? transitionReason : FullPlayback.Reason.ENDED,
                        null, transitioning && transitionDisliked);
                settleHomeWatch(true);
            }
            @Override public boolean onTrailerEnded() {
                if (fullscreen && dislikeAdvance != null) endDislikeCountdown();
                return showTrailerEndCard();
            }
            @Override public void onFullscreenEnded() { finishFullscreenPlayback(); }
            @Override public void onPreviewFinished() { nextAfterPreview(); }
        });
        homeContent.addView(backdrop, match());
        dockLoading = new FrameLayout(this);
        dockLoading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        dockLoading.setVisibility(View.GONE);
        GradientDrawable loadingSurface = new GradientDrawable();
        loadingSurface.setColor(0xAA202026);
        loadingSurface.setCornerRadius(dp(17));
        loadingSurface.setStroke(dp(1), 0x24FFFFFF);
        dockLoading.setBackground(loadingSurface);
        android.widget.ProgressBar loadingRing = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleSmall);
        loadingRing.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFE4E4EC));
        dockLoading.addView(loadingRing, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        TextView loadingText = new TextView(this);
        loadingText.setText("Loading");
        loadingText.setTextColor(Color.WHITE);
        loadingText.setTextSize(12);
        loadingText.setGravity(Gravity.CENTER);
        dockLoading.addView(loadingText, match());
        FrameLayout.LayoutParams loadingPosition = new FrameLayout.LayoutParams(dp(80), dp(52), Gravity.CENTER);
        loadingPosition.bottomMargin = dp(48);
        homeContent.addView(dockLoading, loadingPosition);
        scrim = new BackdropScrim(this);
        homeContent.addView(scrim, match());
        endCard = new TrailerEndCard(this, new PlayerButtons.Action() {
            @Override public void run(int button) { activateCardButton(button); }
        });
        homeContent.addView(endCard, match());

        // Title block, top left.
        titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        logo = new ImageView(this);
        logo.setAdjustViewBounds(true);
        logo.setScaleType(ImageView.ScaleType.FIT_START);
        logo.setMaxWidth(dp(340));
        logo.setMaxHeight(dp(120));
        titleBlock.addView(logo, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        title = text(40, Color.WHITE, "sans-serif-condensed", Typeface.BOLD);
        title.setMaxLines(2);
        title.setMaxWidth(dp(430));
        title.setLetterSpacing(0.01f);
        title.setLineSpacing(0, 0.9f);
        titleBlock.addView(title);
        subtitle = text(14, Color.argb(225, 255, 255, 255), "sans-serif-medium", Typeface.NORMAL);
        subtitle.setMaxLines(1);
        subtitle.setMaxWidth(dp(430));
        subtitle.setPadding(0, dp(8), 0, 0);
        titleBlock.addView(subtitle);

        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        tl.leftMargin = dp(48);
        tl.topMargin = dp(36);
        titleContainer = new FrameLayout(this);
        titleContainer.setClipChildren(false);
        titleContainer.setClipToPadding(false);
        titleContainer.addView(titleBlock, new FrameLayout.LayoutParams(-2, -2));
        homeContent.addView(titleContainer, tl);

        // Clock pill and the current profile’s picture, top right.
        pillGlass = new PillGlass(getResources().getDisplayMetrics().density);
        PillView clockPill = new PillView(this, pillGlass);
        clockPill.trace(new Runnable() {
            @Override public void run() { FrameDebug.mark(FrameDebug.PILL); }
        });
        pillView = clockPill;
        pillMetrics = new PillMetrics(dp(26), dp(10));
        clockPill.setPadding(pillMetrics.inset, pillMetrics.inset, pillMetrics.trailing, pillMetrics.inset);
        clockPill.setBaselineAligned(false);
        clockPill.setClipChildren(false);
        clockPill.setClipToPadding(false);
        clockPill.setElevation(dp(10));                   // soft shadow under the capsule
        MorphText clock = pillText();
        clock.forceHasOverlappingRendering(false);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        clock.setTextColor(Color.WHITE);
        clock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        // While a preview plays, the time gives way to its genre for 2 minutes (same place, same style).
        clockText = clock;
        clockText.fitWithin(pillTextWidth(), 1);
        genreText = pillText();
        genreText.forceHasOverlappingRendering(false);
        genreText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        genreText.setTextColor(Color.WHITE);
        genreText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        genreText.fitWithin(pillTextWidth(), 1);
        genreText.setVisibility(View.GONE);
        clockPill.addView(clock);
        weatherText = pillText();
        weatherText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        weatherText.setCompoundDrawablePadding(pillMetrics.itemGap / 2);
        weatherText.setPadding(pillMetrics.itemGap / 2, 0, 0, 0);
        weatherText.setVisibility(View.GONE);
        clockPill.addView(weatherText);
        // The watchlist lives in the pill like a Live Activity: it takes the weather's place for a few seconds.
        watchlistCircle = new WatchlistCircle(this);
        watchlistCircle.embed(pillMetrics.diameter);
        // Same size as the user circle, so it reads as part of the pill.
        LinearLayout.LayoutParams bookmarkParams = new LinearLayout.LayoutParams(pillMetrics.diameter, pillMetrics.diameter);
        bookmarkParams.leftMargin = pillMetrics.itemGap / 2;
        clockPill.addView(watchlistCircle, bookmarkParams);
        homeTemperature = pillText();
        homeTemperature.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        homeTemperature.setCompoundDrawablePadding(pillMetrics.itemGap / 2);
        homeTemperature.setPadding(pillMetrics.itemGap / 2, 0, 0, 0);
        homeTemperature.setVisibility(View.GONE);
        homeTemperatureIcon = new Glyph(Glyph.HOME_THERMOMETER, null);
        homeTemperatureIcon.setBounds(0, 0, dp(16), dp(16));
        homeTemperature.leading(homeTemperatureIcon);
        clockPill.addView(homeTemperature);
        clockPill.addView(genreText);
        // The big names behind a trailer: "STARRING" over the name, photo in the circle.
        castBox = new LinearLayout(this);
        castBox.setOrientation(LinearLayout.VERTICAL);
        castBox.setClipChildren(false);
        castBox.setVisibility(View.GONE);
        castRole = pillText();
        castRole.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        castRole.setTextColor(Color.argb(150, 255, 255, 255));
        castRole.setLetterSpacing(0.14f);
        castRole.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        castRole.fitWithin(castTextWidth(), 1);
        checkPillLabelLayout(castRole, "cast role");
        castName = pillText();
        castName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        castName.setTextColor(Color.WHITE);
        castName.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        castName.fitWithin(castTextWidth(), 1);
        castBox.addView(castRole);
        castBox.addView(castName);
        clockPill.addView(castBox);
        clock.setLetterSpacing(0.01f);
        genreText.setLetterSpacing(0.01f);
        // The profile picture wears the progress rings: service red = a preview is loading,
        // blue = new artwork is downloading.
        FrameLayout slot = new FrameLayout(this);
        pillCircle = slot;
        slot.setClipChildren(false);
        slot.setClipToPadding(false);
        clockPill.leadingSlot(slot, pillMetrics.diameter, pillMetrics.diameter);
        LinearLayout.LayoutParams slotParams = (LinearLayout.LayoutParams) slot.getLayoutParams();
        slotParams.rightMargin = pillMetrics.leadingGap;
        slot.setLayoutParams(slotParams);
        sleepAvatar = new SleepAvatar(this);
        pillSlot = new PillSlot(this, sleepAvatar, pillMetrics.diameter);
        slot.addView(pillSlot, match());
        FrameLayout indicators = new FrameLayout(this);
        indicators.setClipChildren(false);
        indicators.setClipToPadding(false);
        pillIndicatorSlot = indicators;
        avatarRing = new AvatarRing(this);
        avatarRing.onHalfLoaded(new Runnable() {
            @Override public void run() { updateLoadingPill(); }
        });
        indicators.addView(avatarRing, match());
        nextRing = new PillPlayback(this, true);
        nextRing.setVisibility(View.GONE);
        indicators.addView(nextRing, match());
        modeDot = new ModeDot(this);
        modeDot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Rides the leading edge of the red ring (12 o'clock when no ring shows), so it reads as part of it.
        // The view has room for the glow without changing the slot or the pill text.
        FrameLayout.LayoutParams modeDotParams = match();
        modeDotParams.leftMargin = modeDotParams.topMargin = modeDotParams.rightMargin = modeDotParams.bottomMargin = -dp(ModeDot.INSET_DP);
        indicators.addView(modeDot, modeDotParams);
        avatarRing.dot = modeDot;
        nextRing.dot = modeDot;
        noticeBox = new LinearLayout(this);
        noticeBox.setGravity(Gravity.CENTER_VERTICAL);
        noticeBox.setClipChildren(false);
        noticeBox.setClipToPadding(false);
        noticeBox.setVisibility(View.GONE);
        equalizer = new Equalizer(this);
        noticeBox.addView(equalizer, new LinearLayout.LayoutParams(dp(24), dp(24)));
        LinearLayout nt = new LinearLayout(this);
        nt.setOrientation(LinearLayout.VERTICAL);
        nt.setClipChildren(false);
        noticeTitle = pillText();
        noticeTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        noticeTitle.setTextColor(Color.WHITE);
        noticeTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        noticeTitle.setMaxLines(1);
        noticeText = pillText();
        noticeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        noticeText.setTextColor(Color.argb(190, 255, 255, 255));
        noticeText.setMaxLines(1);
        noticeText.setVisibility(View.GONE);
        nt.addView(noticeTitle);
        nt.addView(noticeText);
        noticeBox.addView(nt);
        cameraCard = new CameraCard(this);
        cameraCard.setVisibility(View.GONE);
        clockPill.addView(cameraCard, new LinearLayout.LayoutParams(dp(360), dp(200)));
        clockPill.addView(noticeBox);
        playbackBox = new PlayerContent(this);
        playbackBox.setVisibility(View.GONE);
        nextTextWidth = Math.max(dp(108), Math.round(dp(getResources().getConfiguration().screenWidthDp) * .4f)
                - pillMetrics.width(0));
        nextLabel = playbackLabel(12, 0x99ffffff, nextTextWidth);
        nextLabel.setText("Up Next");
        checkPillLabelLayout(nextLabel, "Up Next");
        playbackTitle = playbackLabel(13, Color.WHITE, nextTextWidth);
        Typeface semibold = Typeface.createFromAsset(getAssets(), "fonts/Inter-SemiBold.ttf");
        Typeface medium = Typeface.createFromAsset(getAssets(), "fonts/Inter-Medium.ttf");
        playerRegular = Typeface.createFromAsset(getAssets(), "fonts/Inter-Regular.ttf");
        playerTitle = playbackLabel(15, Color.WHITE, 0);
        playerTitle.setTypeface(semibold);
        pausedSongLine = playbackLabel(12, 0xb3ffffff, 0);
        pausedSongLine.setTypeface(playerRegular);
        pausedSongLine.setVisibility(View.GONE);
        playbackProgress = new PillPlayback(this, false);
        playbackProgress.scrubTypeface(semibold);
        playbackBox.addView(nextLabel);
        playbackBox.addView(playbackTitle);
        playbackBox.addView(playerTitle);
        playbackBox.addView(pausedSongLine);
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(-1, dp(4));
        progressLp.topMargin = dp(PillMetrics.PLAYER_BAR_GAP_DP);
        playbackBox.addView(playbackProgress, progressLp);
        FrameLayout times = new FrameLayout(this);
        times.setClipChildren(false);
        FrameLayout vodTimes = new FrameLayout(this);
        playbackTimes = vodTimes;
        vodTimes.setClipChildren(false);
        elapsedLabel = timeLabel(medium, 0xa6ffffff);
        remainingLabel = timeLabel(medium, 0xa6ffffff);
        vodTimes.addView(elapsedLabel, new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT));
        vodTimes.addView(remainingLabel, new FrameLayout.LayoutParams(-2, -2, Gravity.RIGHT));
        times.addView(vodTimes, new FrameLayout.LayoutParams(-1, -2));
        liveLabel = new TextView(this);
        liveLabel.setIncludeFontPadding(false);
        liveLabel.setTypeface(semibold);
        liveLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        liveLabel.setTextColor(Color.WHITE);
        android.text.SpannableString live = new android.text.SpannableString("●  LIVE");
        live.setSpan(new android.text.style.ForegroundColorSpan(AvatarRing.PLAYBACK), 0, 1, 0);
        liveLabel.setText(live);
        liveLabel.setPadding(dp(8), dp(3), dp(8), dp(3));
        GradientDrawable liveBackground = new GradientDrawable();
        liveBackground.setColor(0x33ff3b30);
        liveBackground.setCornerRadius(dp(14));
        liveLabel.setBackground(liveBackground);
        times.addView(liveLabel, new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT));
        playerTimes = times;
        LinearLayout.LayoutParams timesLp = new LinearLayout.LayoutParams(-1, -2);
        timesLp.topMargin = dp(PillMetrics.PLAYER_TIMES_GAP_DP);
        playbackBox.addView(times, timesLp);
        playerButtons = new PlayerButtons(this, new PlayerButtons.Action() {
            @Override public void run(int button) {
                if (!fullscreen || fullPillMode != PLAYER || playerInfoSheet != null) return;
                holdPlaybackControls();
                activatePlayerButton(button);
            }
        });
        playerButtons.setVisibility(View.GONE);
        // The tray (Like, Dislike, Info, Mute…) rises above the progress bar on ▲.
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(-1, -2);
        buttonsLp.bottomMargin = dp(PillMetrics.PLAYER_BUTTONS_GAP_DP) - dp(PillMetrics.PLAYER_BAR_GAP_DP);
        playbackBox.addView(playerButtons, playbackBox.indexOfChild(playbackProgress), buttonsLp);
        playbackBox.rows(playerTitle, playbackProgress, playerTimes, playerButtons);
        clockPill.addView(playbackBox, new LinearLayout.LayoutParams(nextTextWidth, -2));
        // Expanded controls: Previous takes the circle's place, Next mirrors it on the right.
        int transport = dp(PillMetrics.PLAYER_CIRCLE_DP);
        previousButton = playerButtons.transport(PlayerButtonFocus.PREVIOUS, transport);
        previousButton.setVisibility(View.GONE);
        slot.setClipChildren(false);
        slot.setClipToPadding(false);
        slot.addView(previousButton, match());
        previousButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { previousFull(!queuePreviousWanted()); }
        });
        previousButton.setFocusable(false);
        nextButtonSlot = new FrameLayout(this);
        nextButtonSlot.setClipChildren(false);
        nextButtonSlot.setClipToPadding(false);
        nextButtonSlot.setVisibility(View.GONE);
        nextButtonSlot.addView(playerButtons.transport(PlayerButtonFocus.NEXT, transport), match());
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(transport, transport);
        nextLp.leftMargin = dp(PillMetrics.PLAYER_GAP_DP);
        nextLp.gravity = Gravity.CENTER_VERTICAL;
        clockPill.addView(nextButtonSlot, nextLp);
        View.OnLayoutChangeListener transportAlignment = new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int l, int t, int r, int b,
                                                int oldL, int oldT, int oldR, int oldB) {
                alignPlaybackTransport();
            }
        };
        slot.addOnLayoutChangeListener(transportAlignment);
        nextButtonSlot.addOnLayoutChangeListener(transportAlignment);
        playbackBox.addOnLayoutChangeListener(transportAlignment);
        playbackProgress.addOnLayoutChangeListener(transportAlignment);
        pillLabels = new TextView[]{clockText, genreText, castName, castRole, noticeTitle, noticeText, weatherText, homeTemperature};
        for (TextView label : pillLabels) label.setIncludeFontPadding(false);
        for (MorphText label : new MorphText[]{clockText, genreText, weatherText, homeTemperature}) label.alignCaps();
        applyPillPalette(false, GlassContrast.DARK);
        colorPill(1);
        int pillShadow = dp(24);
        pillGroup = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec, heightSpec);
                int width = getMeasuredWidth() - getPaddingLeft() - getPaddingRight();
                int height = getMeasuredHeight() - getPaddingTop() - getPaddingBottom();
                pillIndicators.measure(MeasureSpec.makeMeasureSpec(Math.max(0, width), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(Math.max(0, height), MeasureSpec.EXACTLY));
            }
        };
        pillGroup.setPadding(pillShadow, pillShadow, pillShadow, pillShadow);
        pillGroup.setClipToPadding(false);
        pillGroup.setClipChildren(false);
        FrameLayout.LayoutParams groupLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        groupLp.rightMargin = dp(PillMetrics.RIGHT_DP) - pillShadow;
        groupLp.topMargin = dp(PillMetrics.TOP_DP) - pillShadow;
        homeContent.addView(pillGroup, groupLp);
        pillGroup.addView(clockPill, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        pillIndicators = new FrameLayout(this) {
            @Override protected void dispatchDraw(Canvas canvas) {
                int save = canvas.save();
                canvas.translate(clockPill.getX() - getLeft(), clockPill.getY() - getTop());
                int clip = canvas.save();
                if (clockPill.positionLeadingSlot(canvas)) super.dispatchDraw(canvas);
                canvas.restoreToCount(clip);
                if (offline != null) offline.draw(canvas);
                canvas.restoreToCount(save);
            }
        };
        pillIndicators.setClipChildren(false);
        pillIndicators.setClipToPadding(false);
        pillIndicators.setTranslationZ(dp(20));
        pillIndicators.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        pillIndicators.addView(indicators, new FrameLayout.LayoutParams(pillMetrics.diameter, pillMetrics.diameter,
                Gravity.TOP | Gravity.LEFT));
        pillGroup.addView(pillIndicators, match());
        clockPill.leadingOverlay(pillIndicators);
        watchlistCircle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { openWatchlist(); }
        });
        refreshWatchlist();
        backdrop.setSampleListener(clockPill, new Backdrop.SampleListener() {
            @Override public void onSample(int[] bands, double luminance) { updatePillPalette(bands, luminance); }
        });
        // No internet: an orange light travels around the whole pill.
        offline = new OfflineOutline(clockPill, pillIndicators, getResources().getDisplayMetrics().density);
        // Artwork progress: a separate halo floating just outside the pill, following it every frame.
        pillProgress = new PillHalo(this, clockPill);
        pillProgress.yieldTo(avatarRing);
        pillProgress.setElevation(dp(11));                 // above the pill's shadow
        homeContent.addView(pillProgress, match());
        watchInternet();
        showProfile();


        // "▲ Full screen" hint, centred well above the dock. Only shown as a short reminder
        // after a reboot or launcher update (see remindHint), never all the time.
        TextView h1 = text(11, Color.argb(200, 255, 255, 255), "sans-serif-medium", Typeface.NORMAL);
        h1.setText("︿\nPress ▲ for full screen");
        h1.setGravity(Gravity.CENTER);
        hint = h1;
        hint.setAlpha(0f);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hl.bottomMargin = dp(204);
        homeContent.addView(hint, hl);

        // The frosted-glass dock.
        dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(18), dp(16), dp(18), dp(16));
        dock.setClipChildren(false);
        dock.setClipToPadding(false);
        // Same dark Apple material as the clock pill. Corner radius = tile radius + padding, so
        // the dock's corners run exactly parallel to the tiles' (concentric, like Apple's).
        final GradientDrawable dockMaterial = material(dp(18 + 16));
        dock.setBackground(dockMaterial);
        dock.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int width = r - l, height = b - t;
                if (width <= 0 || height <= 0 || (width == or - ol && height == ob - ot)) return;
                Bitmap glass = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                dockMaterial.setBounds(0, 0, width, height);
                dockMaterial.draw(new android.graphics.Canvas(glass));
                view.setBackground(new android.graphics.drawable.BitmapDrawable(getResources(), glass) {
                    @Override public void getOutline(android.graphics.Outline outline) {
                        dockMaterial.getOutline(outline);
                    }
                });
            }
        });
        dock.setElevation(dp(14));
        buildDock();
        // Dock and the "all apps" row move together as one shelf; the apps row peeks below the screen.
        shelf = new LinearLayout(this);
        shelf.setOrientation(LinearLayout.VERTICAL);
        shelf.setGravity(Gravity.CENTER_HORIZONTAL);
        shelf.setClipChildren(false);
        shelf.forceHasOverlappingRendering(false);
        shelf.setClipToPadding(false);
        // Give the cached dock room for focus scale, tilt and shadows without moving it in the shelf.
        int dockBleed = dp(48);
        dockLayer = new FrameLayout(this);
        dockLayer.setPadding(dockBleed, dockBleed, dockBleed, dockBleed);
        dockLayer.setClipToPadding(false);
        dockLayer.setClipChildren(false);
        dockLayer.setTranslationZ(dock.getElevation());
        dockLayer.addView(dock, new FrameLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams dockFrame = new LinearLayout.LayoutParams(-2, -2);
        dockFrame.setMargins(-dockBleed, -dockBleed, -dockBleed, -dockBleed);
        shelf.addView(dockLayer, dockFrame);
        appsScroll = new android.widget.ScrollView(this);
        appsScroll.setVisibility(View.GONE);
        appsScroll.setVerticalScrollBarEnabled(false);
        appsScroll.setVerticalFadingEdgeEnabled(true);
        appsScroll.setFadingEdgeLength(dp(24));
        appsScroll.setClipChildren(false);
        appsScroll.setClipToPadding(false);
        appsRow = new LinearLayout(this);
        appsRow.setOrientation(LinearLayout.VERTICAL);
        appsRow.setGravity(Gravity.CENTER_HORIZONTAL);
        appsRow.setClipChildren(false);
        appsRow.setClipToPadding(false);
        appsRow.setPadding(0, dp(APPS_PAD), 0, dp(APPS_PAD));
        appsScroll.addView(appsRow);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(appsAreaH));
        al.topMargin = dp(APPS_GAP);
        shelf.addView(appsScroll, al);
        shelfLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        shelfLp.bottomMargin = dp(36 + 14);
        homeContent.addView(shelf, shelfLp);
        setContentView(root);
        feeds.setListener(this);
        if (dock.getChildCount() > 0) {
            View first = dock.getChildAt(0);
            Integer color = tileColors.get(first.getTag());
            if (color != null && !AppPrefs.SETTINGS_TILE.equals(first.getTag())) backdrop.placeholder(darken(color, .72f));
            first.requestFocus();
        }
        root.getViewTreeObserver().addOnDrawListener(new android.view.ViewTreeObserver.OnDrawListener() {
            private boolean posted;

            @Override public void onDraw() {
                if (posted) return;
                posted = true;
                final android.view.ViewTreeObserver.OnDrawListener listener = this;
                root.post(new Runnable() {
                    @Override public void run() {
                        root.getViewTreeObserver().removeOnDrawListener(listener);
                        if (isDestroyed()) return;
                        buildAppsRow();
                        DailyReceiver.schedule(HomeActivity.this);
                        Images.get(HomeActivity.this).trim();
                    }
                });
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        clockMinute = -1;
        backdrop.restoreHomeStills();
        pillGlass.prepare();
        started = true;
        restoreHomeVisibility();
        if (returningHome && !MorphText.reduced(this)) homeBounce.enter();
        returningHome = false;
        IntentFilter clockFilter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        clockFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(clockChanges, clockFilter);
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        registerReceiver(appsButton, new IntentFilter(AppsPress.VIEW), CONTROL, null);
        IntentFilter debug = new IntentFilter("com.homeswitch.launcher.DEBUG_PILL");
        debug.addAction("com.homeswitch.launcher.DEBUG_STATS");
        debug.addAction(FrameDebug.ACTION);
        debug.addAction(DEBUG_PREVIEW);
        debug.addAction(DEBUG_PREVIEW_SCALE);
        debug.addAction(DEBUG_INVALIDATE);
        debug.addAction(DEBUG_MODE_TASTES);
        registerReceiver(debugPillReceiver, debug,
                "android.permission.DUMP", null);
        registerReceiver(liveReceiver, new IntentFilter("com.homeswitch.launcher.ISLAND"), CONTROL, null);
        sendBroadcast(new Intent("com.homeswitch.ISLAND_SYNC").setPackage("com.homeswitch.tv"), CONTROL);
        sendBroadcast(new Intent("com.homeswitch.ISLAND_SYNC").setPackage("com.homeswitch.airplay"), CONTROL);
        offline.setStarted(true);
        pillProgress.setActive(true);
        onArtworkProgress();
    }

    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { fullPause(); }
    };

    private final HomeBounce homeBounce = new HomeBounce();
    private boolean returningHome, focusedBeforePause, pendingHomePress;
    private final HomeReturn homeReturn = new HomeReturn();
    private int gridGeneration;

    private static final String OVERLAY = "com.homeswitch.launcher.OVERLAY";
    private static final String REMOTE_INPUT = "com.homeswitch.launcher.REMOTE_INPUT";
    private static final long OVERLAY_LEAD_MS = 1500, OVERLAY_GRACE_MS = 150;
    private static final int MODE_OVERLAY = 2;
    private final long[] overlayIds = new long[3];
    private final long[] overlayOpenedAt = new long[3];
    private boolean overlayRegistered;
    private long pausedAt = -1;

    private final BroadcastReceiver overlayReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (ModePrefs.CHANGED.equals(intent.getAction())) {
                if (resumed && pausedAt < 0) {
                    refreshViewingMode(true);
                }
                return;
            }
            if (REMOTE_INPUT.equals(intent.getAction())) {
                if (idleEligible()) {
                    Workers.keyPressed();
                    noteHomeActivity();
                }
                return;
            }
            String which = intent.getStringExtra("which");
            int slot = "cc".equals(which) ? 0 : "switcher".equals(which) ? 1 : "modes".equals(which) ? MODE_OVERLAY : -1;
            if (slot < 0) return;
            long id = intent.getLongExtra("overlayId", 0);
            String state = intent.getStringExtra("state");
            if ("open".equals(state)) {
                overlayIds[slot] = id;
                overlayOpenedAt[slot] = islandNow();
                if (pausedAt >= 0 && resumed && !homeReturn.soft() && overlayOpenedAt[slot] - pausedAt <= OVERLAY_GRACE_MS) {
                    homeReturn.overlayOpened();
                    h.removeCallbacks(pauseDecision);
                }
            } else if ("close".equals(state) && overlayIds[slot] == id) {
                overlayOpenedAt[slot] = 0;
                if (pausedAt >= 0 && homeReturn.soft() && intent.getBooleanExtra("appOpened", false)) fullPause();
            }
        }
    };

    private final Runnable pauseDecision = new Runnable() {
        @Override public void run() { fullPause(); }
    };

    private boolean modeOverlayOpening(long now) {
        long open = overlayOpenedAt[MODE_OVERLAY];
        return open != 0 && now - open <= OVERLAY_LEAD_MS;
    }

    private boolean overlayOpening(long now) {
        for (long open : overlayOpenedAt) {
            if (open != 0 && now - open <= OVERLAY_LEAD_MS) return true;
        }
        return false;
    }

    @Override protected void onResume() {
        ModeEffects.paused = lowPower;
        super.onResume();
        if (feeds != null) feeds.invalidateItems();   // tastes may have changed in Settings
        warmItemsSoon();
        activeHome = this;
        if (!overlayRegistered) {
            IntentFilter overlaySignals = new IntentFilter(OVERLAY);
            overlaySignals.addAction(REMOTE_INPUT);
            overlaySignals.addAction(ModePrefs.CHANGED);
            registerReceiver(overlayReceiver, overlaySignals, CONTROL, null);
            registerReceiver(noticeReceiver, new IntentFilter("com.homeswitch.launcher.NOTICE"), CONTROL, null);
            overlayRegistered = true;
        }
        h.removeCallbacks(pauseDecision);
        if (pendingHomePress) homeReturn.pause(true);
        if (pausedAt >= 0 && resumed && !homeReturn.soft()) fullPause();
        long lastPause = pausedAt;
        if (lastPause >= 0 && !pendingHomePress && !homeBounce.entering && !homeReturn.soft()) {
            restoreHomeVisibility();
        }
        pausedAt = -1;
        if (idleWakePending) restoreAfterIdle();
        scheduleIdleCheck();
        focusedBeforePause = false;
        if (pendingHomePress) {
            pendingHomePress = false;
            homeBounce.press();
        }
        java.util.Arrays.fill(overlayOpenedAt, 0);
        if (homeReturn.soft() && !AppPrefs.currentId(this).equals(islandProfile)) {
            // Choosing another profile needs its dock, feeds and Smart Home preferences.
            fullPause();
            homeReturn.resume();
        }
        h.removeCallbacks(rendererHygiene);
        h.postDelayed(rendererHygiene, PerformanceLink.IDLE_MS);
        if (lastPause >= 0) checkReturnVisibility();
        if (appsOrbit == null) backdrop.resumePlayback(homeReturn.soft());
        if (watchlistOverlay != null) watchlistOverlay.refresh();
        if (homeReturn.soft()) {
            refreshViewingMode();
            if (feedsChangedWhileIdle && MusicRules.PACKAGE.equals(currentPkg)) {
                feedsChangedWhileIdle = false;
                refreshRankedPool();
            }
            ShelfItem item = current();
            if (appsOrbit == null && !backdrop.previewing() && item != null
                    && !backdrop.hasArtwork(item.imageUrl)) {
                h.removeCallbacks(showRunnable);
                showCurrent();
            }
            if (fullscreen) {
                h.removeCallbacks(playbackTick);
                h.post(playbackTick);
                runFullNextRecovery();
            }
            homeReturn.resume();
            long now = islandNow();
            watchedStarted += now - Math.max(watchedStarted, lastPause);
            homeSegment = !fullscreen && watchedItem != null && watchedItem == current() && backdrop.previewing();
            homePosition = -1;
            homeSampleSince = now;
            updateLoadingPill();
            playRequestedMusic();
            return;
        }
        resumed = true;
        scheduleBookmarkTick();
        offline.setStarted(true);
        pillProgress.setActive(true);
        feedsChangedWhileIdle = false;
        scheduleIdleCheck();
        long revision = feeds.trending.ratingsRevision();
        if (ratingsRevision != revision) pillAttempted.clear();
        ratingsRevision = revision;
        homeReturn.resume();
        IslandRefresh.schedule(this);
        previousArtworkFinished = feeds.trending.artworkFinished();
        island.put(new Island.Activity("clock", Island.Kind.AMBIENT, 0, null, null, null, null,
                islandNow(), Long.MAX_VALUE, 0));
        refreshViewingMode();
        String profile = AppPrefs.currentId(this);
        if (islandProfile != null && !profile.equals(islandProfile))
            islandAlert("Profile switched", AppPrefs.current(this).name, new Glyph(Glyph.PERSON, null));
        islandProfile = profile;
        sleepTick.run();
        startSmartHome();
        islandTick.run();
        clockTick.run();
        refreshIslandHistory();
        infoTick.run();
        getWindow().getDecorView().post(new Runnable() {
            @Override public void run() {
                if (!resumed) return;
                feeds.refresh(false);
                feeds.dailyCatchUp();
            }
        });
        if (pillSlot != null) showProfile();   // may have switched in Control Center
        AppPrefs.dock(this); // Apply a pending migration if Music was installed while Home was away.
        if (AppPrefs.version(this) != appsVersion) buildDock();
        else if (appsRow != null && !inApps && appsRow.getChildCount() > 0) buildAppsRow();
        selectApp(currentPkg, true);
        h.removeCallbacks(discover);
        h.postDelayed(discover, 10 * 60_000L);
        playRequestedMusic();
    }

    @Override protected void onDestroy() {
        cancelMusicInfoWarmup();
        exitLowPower(false);
        frameDebug.setEnabled(false);
        root.removeCallbacks(visibilityGuard);
        h.removeCallbacks(rendererHygiene);
        h.removeCallbacks(maintainAtPreviewBoundary);
        h.removeCallbacks(returnHomeCheck);
        homeBounce.cancel();
        feeds.setListener(null);
        if (netCb != null) try { ((android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCb); } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not unregister network callback", e); }
        super.onDestroy();
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        handleAppsRequests();
    }

    @Override protected void onPause() {
        closeMusicQueue();
        closeLikedSongs();
        finishMusicLookup();
        musicPreviewTimedOut = false;
        cancelMusicInfoWarmup();
        clearManualNextStatus();
        finishDockLoading();
        if (artistScreenSaver != null) artistScreenSaver.reset();
        ModeEffects.paused = true;
        super.onPause();
        sampleFull();
        if (fullAttempt != null) fullAttempt.playback.discontinuity();
        cancelDislikeAdvance();
        fullNextReady = null;
        focusedBeforePause = hasWindowFocus() && !homeBounce.launching;
        if (bookmarkTitle != null) {
            clearBookmarkTitle();
            showWeather(false);
        }
        if (cardItem != null) cancelCardNext();
        else if (showingNext() || nextTransition) cancelFullNextCountdown();
        playerFocus.reset();
        updatePlayerButtons();
        cancelFromStart();
        if (!fullscreen || appsOrbit == null && !modeOverlayOpening(islandNow()))
            backdrop.pausePlayback();
        if (homeBounce.entering) homeBounce.cancel();
        settleHomeWatch(false);
        pausedAt = islandNow();
        trailerPillCycle.suspend();
        h.removeCallbacks(rendererHygiene);
        avatarRing.setLive(false);
        scheduleIdleCheck();
        remote.clear();
        moveHeld = false;
        moveX = moveY = 0;
        for (int i = 0; i < dock.getChildCount(); i++) {
            View tile = dock.getChildAt(i);
            if (tile != homeBounce.tile) settleTileFocus(tile);
        }
        for (int i = 0; i < appsRow.getChildCount(); i++) {
            LinearLayout row = (LinearLayout) appsRow.getChildAt(i);
            for (int j = 0; j < row.getChildCount(); j++) {
                View tile = row.getChildAt(j);
                if (tile != homeBounce.tile) settleTileFocus(tile);
            }
        }
        h.removeCallbacks(prefetchNeighbours);
        pendingSkip = null;
        homeReturn.pause(appsOrbit != null || overlayOpening(pausedAt));
        if (!homeReturn.soft()) h.postDelayed(pauseDecision, OVERLAY_GRACE_MS);
    }

    private void fullPause() {
        homeReturn.stop();
        if (!resumed) return;
        settleFull(FullPlayback.Reason.EXIT, null, false);
        previewHistory.clear();
        resumed = false;
        idleWakePending = false;
        exitLowPower(false);
        scheduleIdleCheck();
        resetPreviewFailure();
        stopDebugPill();
        stopSmartHome();
        h.removeCallbacksAndMessages(null);
        sleepAvatar.pause();
        ++showToken;
        artworkPending = previewAfterArtwork = false;
        resetPillPlayback();
        swipeSettle.cancel();
        pillCurrent = pillUpcoming = null;
        pillAttempted.clear();
        clearTrailerCard();
        backdrop.stopPreviewImmediately("home window paused"); // retire the video surface before the window stops
        backdrop.destroyPreviewWebView();
        if (fullscreen) exitFullscreen();
        if (info != null) info.hide();
        island.clearTransient();
        islandShown = null;
        islandExpanded = false;
        islandTick.run();
    }

    @Override protected void onStop() {
        if (activeHome == this) activeHome = null;
        returningHome = true;
        h.removeCallbacks(returnHomeCheck);
        pendingHomePress = focusedBeforePause = false;
        homeBounce.cancel();
        backdrop.pausePlayback();
        h.removeCallbacks(pauseDecision);
        fullPause();
        if (overlayRegistered) {
            unregisterReceiver(overlayReceiver);
            unregisterReceiver(noticeReceiver);
            overlayRegistered = false;
        }
        started = false;
        unregisterReceiver(liveReceiver);
        unregisterReceiver(clockChanges);
        unregisterReceiver(screenOff);
        unregisterReceiver(appsButton);
        appsRequests.clear();
        removeOrbit();
        unregisterReceiver(debugPillReceiver);
        h.removeCallbacks(sleepTick);
        equalizer.show(false, false);
        island.clear();
        islandShown = null;
        sleepEnd = sleepElapsed = sleepTotal = 0;
        sleepActive = false;
        updatePillSlot();
        offline.setStarted(false);
        pillProgress.setActive(false);
        avatarRing.stop();
        invalidateUntil = 0;
        h.removeCallbacks(finishInvalidateSample);
        if (pillColor != null) {
            pillColor.cancel();
            pillColor = null;
            colorPill(1);
        }
        trimHiddenUi();
        super.onStop();
    }

    private void trimHiddenUi() {
        Images.get(this).trimMemory();
        ambientArt.evictAll();
        Glyph.trimCache();
        pillSlot.release();
        pillGlass.release();
        backdrop.destroyPreviewWebView();
        backdrop.trimArtwork();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN && (!started || pausedAt >= 0)) {
            removeOrbit();
            trimHiddenUi();
        } else if (level == TRIM_MEMORY_RUNNING_MODERATE
                || com.homeswitch.reliability.HavenApplication.runningLow(level)) {
            trimLiveUi();
            if (backdrop != null) backdrop.releaseUnusedWebView();
        }
    }

    private void trimLiveUi() {
        ambientArt.evictAll();
        if (backdrop != null && cardItem == null && !cardHandoff && !nextTransition) backdrop.releaseIdlePlayers();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (PlaybackFeedback.PLAY.equals(i.getAction())) {
            requestedFeedbackPlayback = true;
            if (resumed && pausedAt < 0) playRequestedMusic();
            return;
        }
        if (PLAY_PRIVATE_MUSIC.equals(i.getAction())) {
            pendingMusicIntent = true;
            if (resumed && pausedAt < 0) playRequestedMusic();
            return;
        }
        appsRequests.clear();
        boolean home = Intent.ACTION_MAIN.equals(i.getAction()) && i.hasCategory(Intent.CATEGORY_HOME);
        if (home) noteHomeActivity();
        if (home && started && ((pausedAt < 0 && resumed && hasWindowFocus()) || focusedBeforePause)
                && !homeBounce.launching) {
            lastKeyAt = android.os.SystemClock.uptimeMillis();
            if (pausedAt < 0) {
                checkReturnVisibility();
                homeBounce.press();
            } else pendingHomePress = true;
            return;
        }
        removeOrbit();
        if (!homeBounce.entering) restoreHomeVisibility();
        if (dock != null && dock.getChildCount() > 0 && getCurrentFocus() == null) {
            moveHeld = false;
            lastKeyAt = android.os.SystemClock.uptimeMillis();
            dock.getChildAt(0).requestFocus();
        }
    }

    /** New pictures arrived: update the lists quietly; only redraw if this tile was empty. */
    /** The active viewing mode finished its picks for one dock app: only the focused app needs to re-read its pool. */
    @Override public void onModeTileChanged(String pkg) {
        feeds.invalidateItems(pkg);
        warmItemsSoon();
        if (MusicRules.PACKAGE.equals(pkg)) {
            if (lowPower) { feedsChangedWhileIdle = true; return; }
            if (pendingMusicScope != null && resumed && pausedAt < 0) playPrivateMusic(null);
            if (pkg.equals(currentPkg) && fullscreen && musicItem(current())) {
                String profile = AppPrefs.currentId(this);
                updateMusicQueue(feeds.musicItems(profile, ModePrefs.get(this, profile).active.id));
                return;
            }
            if (resumed && pausedAt < 0 && pkg.equals(currentPkg) && dockPkgs.contains(pkg)) {
                List<ShelfItem> updated = feeds.itemsFor(pkg);
                if (shouldSwitchMusicPreview(items, updated)) {
                    replaceMusicPool(updated);
                    return;
                }
            }
        }
        if (pkg != null && pkg.equals(currentPkg)) applyFeedsChanged();
    }

    private final Runnable refreshDiscoveredMusic = new Runnable() {
        @Override public void run() {
            if (lowPower || pausedAt >= 0) { feedsChangedWhileIdle = true; return; }
            if (!resumed || !MusicRules.PACKAGE.equals(currentPkg)) return;
            if (moveHeld || swipeSettle.pending()) {
                h.postDelayed(this, 250);
                return;
            }
            refreshRankedPool();
            if (!fullscreen && !backdrop.previewing()) startCurrentPreview();
        }
    };

    @Override public void onMusicDiscoveryChanged() {
        feeds.invalidateItems(MusicRules.PACKAGE);
        if (lowPower || pausedAt >= 0) { feedsChangedWhileIdle = true; return; }
        if (resumed && MusicRules.PACKAGE.equals(currentPkg)) {
            nextHeadRetryAt = 0;
            if (!reservePlanning) scheduleReservePlan(600);
            h.removeCallbacks(refreshDiscoveredMusic);
            h.postDelayed(refreshDiscoveredMusic, 250);
        }
    }

    @Override public void onFeedsChanged() {
        feeds.invalidateItems();
        warmItemsSoon();
        applyFeedsChanged();
    }

    private void applyFeedsChanged() {
        if (lowPower) { feedsChangedWhileIdle = true; return; }
        ShelfItem previous = current();
        boolean wasEmpty = previous == null;
        if (fullscreen && musicItem(previous)) return;
        items = dockPkgs.contains(currentPkg) ? feeds.itemsFor(currentPkg) : java.util.Collections.<ShelfItem>emptyList();
        ++poolGeneration;
        if (previous != null && (fullscreen || cardItem != null || backdrop.previewing())) {
            // Keep the exact item used by playback even if a refresh removes or replaces it.
            List<ShelfItem> refreshed = new ArrayList<>(items);
            int position = 0;
            while (position < refreshed.size() && !(fullscreen || cardItem != null
                    ? feedId(previous).equals(feedId(refreshed.get(position)))
                    : java.util.Objects.equals(previous.imageUrl, refreshed.get(position).imageUrl))) position++;
            if (position == refreshed.size()) {
                if (refreshed.size() == Feeds.MAX_LINKS) refreshed.remove(--position);
                refreshed.add(previous);
            }
            else refreshed.set(position, previous);
            if (fullscreen && fullNext != null && fullNext.fromCatalogue)
                position = keepCatalogueNext(refreshed, fullNext, position);
            items = refreshed;
            index = position;
            if (fullscreen) {
                if ((fullNextPlan == null || fullNextPlan.replay || YouTubeTileRules.PACKAGE.equals(currentPkg)
                        && resolveFullNext(fullNextPlan) < 0) && !fullNextRanking && !showingNext()
                        && !nextTransition && fullNextRecovery == null) prepareFullNext(previous);
                return;
            }
        }
        if (index >= items.size()) index = 0;
        if (wasEmpty && YouTubeTileRules.PACKAGE.equals(currentPkg)) index = tileIndex(currentPkg);
        if (!resumed) return;
        if (wasEmpty && !items.isEmpty()) {
            showCurrent();
        } else if (previous != null) {
            for (int i = 0; i < items.size(); i++) {
                if (!java.util.Objects.equals(previous.imageUrl, items.get(i).imageUrl)) continue;
                index = i;
                if (upcomingItem() == null && !ranking && items.size() > 1) {
                    planNext();
                    if (!backdrop.unmuted()) scheduleRotation();
                }
                return;
            }
            showCurrent();
        }
    }

    // ---- dock --------------------------------------------------------------------------

    private static final class AppTile {
        final String pkg;
        final Intent launch;
        final Drawable artwork;
        final int color;

        AppTile(String pkg, Intent launch, Drawable artwork) {
            this.pkg = pkg;
            this.launch = launch;
            this.artwork = artwork;
            color = dominant(artwork);
        }
    }

    private AppTile loadTile(String pkg) {
        if (AppPrefs.SETTINGS_TILE.equals(pkg)) {
            return new AppTile(pkg, new Intent(this, SettingsActivity.class), null);
        }
        PackageManager pm = getPackageManager();
        Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (launch == null) launch = pm.getLaunchIntentForPackage(pkg);
        if (launch == null) return null;
        Drawable art = null;
        try {
            if (launch.getComponent() != null) art = pm.getActivityBanner(launch.getComponent());
            if (art == null) art = pm.getApplicationBanner(pkg);
            if (art == null) art = pm.getApplicationIcon(pkg);
        } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not load dock app artwork", e); }
        return new AppTile(pkg, launch, art);
    }

    private View tile(AppTile model) {
        final String pkg = model.pkg;
        final Intent launch = model.launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Drawable art = model.artwork;
        tileColors.put(pkg, model.color);
        if (art != null) {
            appArt.put(pkg, art);
            ambientArt.remove(pkg);
        }

        final FrameLayout t = new FrameLayout(this);
        t.setFocusable(true);
        if (pkg.equals(AppPrefs.SETTINGS_TILE)) t.setContentDescription("Settings");
        else {
            try {
                PackageManager pm = getPackageManager();
                t.setContentDescription(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
            } catch (PackageManager.NameNotFoundException e) { t.setContentDescription(pkg); }
        }
        boolean banner = art != null && !(art instanceof Glyph) && art.getIntrinsicWidth() > art.getIntrinsicHeight() * 1.3;
        boolean settings = pkg.equals("settings");
        // Apple TV-style card: no frame or border, softly rounded, artwork edge to edge.
        GradientDrawable bg;
        if (settings) {
            bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{Glyph.SILVER[0], Glyph.SILVER[1]});
        } else if (banner) {
            bg = new GradientDrawable();
            bg.setColor(Color.BLACK);
        } else {                                          // icon-only app: its icon on a gradient of its own colour
            int c = model.color;
            bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{lighten(c, 0.18f), darken(c, 0.25f)});
        }
        bg.setCornerRadius(dp(18));
        t.setBackground(bg);
        t.setClipToOutline(true);
        t.setCameraDistance(dp(1600));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(settings ? new Glyph(Glyph.SETTINGS, null).tint(Glyph.GRAPHITE) : art);
        iv.setScaleType(banner ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        t.addView(iv, banner ? match() : new FrameLayout.LayoutParams(dp(settings ? 64 : 60), dp(settings ? 64 : 60), Gravity.CENTER));

        // A soft top light and a glint that sweeps across when the card is selected.
        final View sheen = new View(this);
        sheen.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(60, 255, 255, 255), Color.argb(8, 255, 255, 255), Color.TRANSPARENT}));
        sheen.setAlpha(0f);
        t.addView(sheen, match());
        final View glint = new View(this);
        glint.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.TRANSPARENT, Color.argb(95, 255, 255, 255), Color.TRANSPARENT}));
        glint.setRotation(18f);
        glint.setAlpha(0f);
        t.addView(glint, new FrameLayout.LayoutParams(dp(60), dp(170), Gravity.CENTER));

        t.setTag(R_FOCUS_FEEDBACK, new Runnable() {
            @Override public void run() {
                com.homeswitch.motion.Motion.cancelFade(sheen);
                sheen.setAlpha(t.hasFocus() ? 1f : 0f);
                glint.animate().cancel();
                glint.setAlpha(0f);
            }
        });
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                if (has) FrameDebug.mark(v.getParent() == dock ? FrameDebug.DOCK : FrameDebug.FOCUS);
                v.animate().cancel();
                sheen.animate().cancel();
                glint.animate().cancel();
                boolean reduced = MorphText.reduced(HomeActivity.this);
                if (pausedAt >= 0) {
                    settleTileFocus(v);
                    return;
                }
                v.setElevation(has && !reduced && !moveHeld ? dp(26) : 0);
                int settle = remote.settle(v);
                if (started && !reduced && v.getParent() == dock) {
                    // One release callback per tile so rapid focus changes can extend its layer.
                    Runnable release = (Runnable) v.getTag(R_DOCK_LAYER);
                    if (release == null) {
                        release = new Runnable() {
                            @Override public void run() { v.setLayerType(View.LAYER_TYPE_NONE, null); }
                        };
                        v.setTag(R_DOCK_LAYER, release);
                    }
                    v.removeCallbacks(release);
                    v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                    v.postDelayed(release, settle);
                }
                com.homeswitch.motion.Motion.focus(v, has ? 1.08f : 1f, has ? -dp(6) : 0,
                        settle, !started);
                com.homeswitch.motion.Motion.fadeDirect(sheen, has ? 1f : 0f, reduced ? Motion.REDUCED : 180, null);
                if (reduced || moveHeld || !started) resetTilt(v);
                else tilt(v, has);
                if (has && started && !moveHeld && !reduced) {
                    glint.setTranslationX(-dp(150));
                    glint.setAlpha(1f);
                    com.homeswitch.motion.Motion.propertyAnimator(glint).translationX(dp(150)).setDuration(700).setStartDelay(120)
                            .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                            .withEndAction(new Runnable() { @Override public void run() { glint.setAlpha(0f); } }).start();
                } else {
                    glint.animate().cancel();
                    glint.setAlpha(0f);
                }
                if (has) {
                    boolean fromRemote = android.os.SystemClock.uptimeMillis() - lastKeyAt < 1500 || lastTile == null;
                    if (!fromRemote && lastTile != v && lastTile.isAttachedToWindow()) {   // nobody pressed anything: put it back
                        final View back = lastTile;
                        v.post(new Runnable() { @Override public void run() { back.requestFocus(); } });
                        return;
                    }
                    View previousTile = lastTile;
                    lastTile = v;
                    showApps(gridRow(v) >= 0);
                    boolean changed = !pkg.equals(currentPkg);
                    if (changed && v.getParent() == dock) {
                        if (previousTile != null && previousTile.getParent() == dock)
                            pillView.nudge(Integer.compare(dock.indexOfChild(v), dock.indexOfChild(previousTile)));
                        beginSwipe();
                    }
                    else if (changed && swipeSettle.pending()) {
                        h.removeCallbacks(settleSwipe);
                        swipeSettle.cancel();
                    }
                    selectApp(pkg, false);
                    if (changed) islandTick.run();
                    prefetchDockNeighbours(v);
                }
            }
        });
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(final View v) {
                if (!resumed || pausedAt >= 0 || homeBounce.launching) return;
                if (launchFromHome(launch, v, null) && !MusicRules.PACKAGE.equals(pkg)
                        && pkg.equals(watchedTile)) feedSignal(ForYou.Signal.OPEN, 1);
            }
        });
        t.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { openSettings(); return true; }
        });
        return t;
    }

    /** Direction of the last remote press and whether focus is moving in quick succession. */
    private int moveX, moveY;
    private boolean moveHeld;

    private static final int R_DOCK_LAYER = 0x7f0a0103;

    private void settleTileFocus(View tile) {
        Runnable release = (Runnable) tile.getTag(R_DOCK_LAYER);
        if (release != null) {
            tile.removeCallbacks(release);
            release.run();
        }
        boolean focused = tile.hasFocus();
        tile.setElevation(focused && !MorphText.reduced(this) ? dp(26) : 0);
        com.homeswitch.motion.Motion.focus(tile, focused ? 1.08f : 1f, focused ? -dp(6) : 0, 300, true);
        resetTilt(tile);
        Object feedback = tile.getTag(R_FOCUS_FEEDBACK);
        if (feedback instanceof Runnable) ((Runnable) feedback).run();
    }

    private static final int R_FOCUS_FEEDBACK = 0x7f0a0102;

    private void resetTilt(View v) {
        Object old = v.getTag(R_TILT);
        if (old instanceof android.animation.Animator) ((android.animation.Animator) old).cancel();
        v.setTag(R_TILT, null);
        v.setTranslationX(0);
        v.setRotationY(0);
        v.setRotationX(0);
    }

    /** Lean into the direction of travel, then settle once. */
    private void tilt(View v, boolean on) {
        Object old = v.getTag(R_TILT);
        if (old instanceof android.animation.Animator) ((android.animation.Animator) old).cancel();
        if (on) {
            v.setTranslationX(-moveX * dp(8));
            v.setRotationY(moveX * 8f);
            v.setRotationX(-moveY * 6f);
        }
        android.animation.AnimatorSet settle = LauncherAnimations.track(new android.animation.AnimatorSet());
        settle.playTogether(
                android.animation.ObjectAnimator.ofFloat(v, View.TRANSLATION_X, 0f),
                android.animation.ObjectAnimator.ofFloat(v, View.ROTATION_Y, 0f),
                android.animation.ObjectAnimator.ofFloat(v, View.ROTATION_X, 0f));
        settle.setDuration(on ? 220 : 180);
        settle.setInterpolator(Motion.EASE);
        v.setTag(R_TILT, settle);
        settle.start();
    }

    private static final int R_TILT = 0x7f0a0101;   // view-tag key for the tilt animation

    /** Average colour of an icon (ignoring transparent pixels) for its card's background. */
    static int dominant(Drawable d) {
        if (d == null) return Color.rgb(60, 60, 66);
        try {
            Drawable x = d.getConstantState() != null ? d.getConstantState().newDrawable().mutate() : d;
            Bitmap b = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888);
            x.setBounds(0, 0, 12, 12);
            x.draw(new android.graphics.Canvas(b));
            long r = 0, g = 0, bl = 0, n = 0;
            for (int i = 0; i < 12; i++) for (int j = 0; j < 12; j++) {
                int px = b.getPixel(i, j);
                if (Color.alpha(px) < 160) continue;
                r += Color.red(px); g += Color.green(px); bl += Color.blue(px); n++;
            }
            b.recycle();
            return n == 0 ? Color.rgb(60, 60, 66) : Color.rgb((int) (r / n), (int) (g / n), (int) (bl / n));
        } catch (Exception e) {
            return Color.rgb(60, 60, 66);
        }
    }

    static int lighten(int c, float f) {
        return Color.rgb(Math.round(Color.red(c) + (255 - Color.red(c)) * f), Math.round(Color.green(c) + (255 - Color.green(c)) * f), Math.round(Color.blue(c) + (255 - Color.blue(c)) * f));
    }

    static int darken(int c, float f) {
        return Color.rgb(Math.round(Color.red(c) * (1 - f)), Math.round(Color.green(c) * (1 - f)), Math.round(Color.blue(c) * (1 - f)));
    }

    /** The dock, in the order chosen in Settings → Apps → Arrange Dock. */
    private void buildDock() {
        final List<String> packages = AppPrefs.dock(this);
        final int version = AppPrefs.version(this);
        if (appsVersion < 0) {
            java.util.Map<String, AppTile> models = new java.util.HashMap<>();
            for (String pkg : packages) models.put(pkg, loadTile(pkg));
            renderDock(packages, models, version);
            return;
        }
        Workers.IO.execute(new Runnable() {
            @Override public void run() {
                final java.util.Map<String, AppTile> models = new java.util.HashMap<>();
                for (String pkg : packages) models.put(pkg, loadTile(pkg));
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isDestroyed() || version != AppPrefs.version(HomeActivity.this)) return;
                        renderDock(packages, models, version);
                        if (resumed) {
                            if (inApps) showApps(false);
                            focusDock();
                            buildAppsRow();
                        }
                    }
                });
            }
        });
    }

    private void renderDock(List<String> packages, java.util.Map<String, AppTile> models, int version) {
        dock.removeAllViews();
        dockPkgs = packages;
        for (String pkg : dockPkgs) {
            AppTile model = models.get(pkg);
            if (model == null) continue;
            View t = tile(model);
            t.setTag(pkg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(150), dp(88));
            lp.leftMargin = dock.getChildCount() == 0 ? 0 : dp(20);
            dock.addView(t, lp);
        }
        appsVersion = version;
    }

    private final Runnable prefetchNeighbours = new Runnable() {
        @Override public void run() {
            if (!resumed || pausedAt >= 0 || moveHeld) return;
            int position = dock.indexOfChild(getCurrentFocus());
            if (position < 0) return;
            for (int next = Math.max(0, position - 1); next <= Math.min(dock.getChildCount() - 1, position + 1); next++) {
                if (next == position) continue;
                String pkg = (String) dock.getChildAt(next).getTag();
                if (!feeds.itemsCached(pkg)) continue;
                final List<ShelfItem> neighbours = feeds.itemsFor(pkg);
                if (neighbours.isEmpty()) continue;
                final ShelfItem first = neighbours.get(0);
                Images.get(HomeActivity.this).prefetch(first.imageUrl, false);
                if (first.previewUrl != null || first.youtubeId != null) prefetchPillMetadata(first);
            }
        }
    };

    private void prefetchDockNeighbours(View tile) {
        h.removeCallbacks(prefetchNeighbours);
        if (tile.getParent() == dock) h.postDelayed(prefetchNeighbours, 180);
    }

    private void prefetchPillMetadata(final ShelfItem item) {
        // Queued trailers use the dedicated workers as soon as selection or Up Next is known.
        if (filmTrailer(item)) return;
        final String key = pillKey(item);
        if (pillInfo.get(key) != null || trailerLoading.contains(key) || java.util.Objects.equals(pillLoadingKey, key)) return;
        Workers.bulk(new Runnable() {
            @Override public void run() {
                if (!resumed || pillInfo.get(key) != null) return;
                pillInfo.put(key, resolvePillInfo(item));
            }
        });
    }

    static java.util.Map<String, String> appCatalog(Context context, boolean includeDock) {
        PackageManager pm = context.getPackageManager();
        java.util.Set<String> dockSet = new java.util.HashSet<>(AppPrefs.dock(context));
        java.util.Set<String> hidden = AppPrefs.hidden(context);
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.Map<String, String> apps = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(query, 0)) {
                String pkg = ri.activityInfo.packageName;
                if ((!includeDock && dockSet.contains(pkg)) || hidden.contains(pkg)
                        || ALWAYS_HIDDEN.contains(pkg) || !seen.add(pkg)) continue;
                apps.put(ri.loadLabel(pm) + "|" + pkg, pkg);
            }
        }
        return apps;
    }

    private AppsOrbit appsOrbit;
    private View appsPreviousFocus;
    private final java.util.ArrayDeque<Intent> appsRequests = new java.util.ArrayDeque<>();
    private final BroadcastReceiver appsButton = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!intent.hasExtra(AppsPress.ID) || !intent.hasExtra(AppsPress.TIME)) return;
            if (ModePickerActivity.advanceOpenPicker()) return;
            appsRequests.add(intent);
            if (pausedAt >= 0 && resumed) {
                homeReturn.overlayOpened();
                h.removeCallbacks(pauseDecision);
            }
            handleAppsRequests();
        }
    };

    private void handleAppsRequests() {
        if (!resumed || pausedAt >= 0 || isFinishing()) return;
        while (!appsRequests.isEmpty()) {
            AppsPress.Action action = AppsOrbit.buttonAction("home", appsRequests.remove(), appsOrbit);
            if (action == AppsPress.Action.OPEN) openOrbit();
            else if (action == AppsPress.Action.CLOSE) appsOrbit.close();
        }
    }

    static void prepareForModePicker() {
        HomeActivity home = activeHome;
        if (home == null) return;
        home.appsRequests.clear();
        if (home.pausedAt >= 0 && home.resumed) {
            home.homeReturn.overlayOpened();
            home.h.removeCallbacks(home.pauseDecision);
        }
        home.removeOrbit();
        if (home.fullscreen) home.backdrop.resumePlayback(true);
    }

    private void openOrbit() {
        noteHomeActivity();
        if (cardItem != null) cancelCardNext();
        else if (showingNext() || nextTransition) cancelFullNextCountdown();
        h.removeCallbacks(rotate);
        h.removeCallbacks(startPreview);
        if (!fullscreen) {
            backdrop.pausePlayback();
            backdrop.guardStillVisibility();
        }
        appsPreviousFocus = getCurrentFocus();
        final boolean reduced = MorphText.reduced(this);
        appsOrbit = new AppsOrbit(this, new AppsOrbit.Host() {
            @Override public void load(AppsOrbit view) { AppsActivity.loadApps(HomeActivity.this, view); }

            @Override public boolean launch(Intent intent) {
                return launchFromHome(intent, null, appsOrbit);
            }

            @Override public void closed(AppsOrbit view) { removeOrbit(); }

            @Override public void backgroundProgress(float progress) {
                if (fullscreen) return;
                float scale = reduced ? 1f : 1f - .06f * progress;
                dock.setAlpha(1f - progress);
                titleContainer.setAlpha(1f - progress);
                homeContent.setScaleX(scale);
                homeContent.setScaleY(scale);
            }
        }, true);
        root.addView(appsOrbit, new FrameLayout.LayoutParams(-1, -1));
        FrameDebug.mark(FrameDebug.APPS_OPEN);
        appsOrbit.setElevation(dp(24));
        appsOrbit.open(getWindow());
        scheduleIdleCheck();
    }

    private void removeOrbit() {
        if (appsOrbit == null) return;
        appsOrbit.release();
        root.removeView(appsOrbit);
        appsOrbit = null;
        scheduleIdleCheck();
        dock.setAlpha(1f);
        titleContainer.setAlpha(1f);
        homeContent.setScaleX(1f);
        homeContent.setScaleY(1f);
        if (resumed && pausedAt < 0 && hasWindowFocus()) {
            backdrop.resumePlayback(true);
            scheduleRotation();
            if (!backdrop.previewing()) h.postDelayed(startPreview, 1000);
        }
        Glyph.trimCache();
        ambientArt.evictAll();
        if (!backdrop.previewing()) backdrop.destroyPreviewWebView();
        if (appsPreviousFocus != null) appsPreviousFocus.requestFocus();
        appsPreviousFocus = null;
    }

    /** Every other launchable app, A to Z. */
    private void buildAppsRow() {
        final int generation = ++gridGeneration;
        final boolean settingsBelowDock = MusicRules.appsRowStartsWithSettings(AppPrefs.dock(this), AppPrefs.SETTINGS_TILE);
        Workers.IO.execute(new Runnable() {
            @Override public void run() {
                final List<AppTile> tiles = new java.util.ArrayList<>();
                if (settingsBelowDock) tiles.add(loadTile(AppPrefs.SETTINGS_TILE));
                for (String pkg : appCatalog(HomeActivity.this, false).values()) {
                    AppTile model = loadTile(pkg);
                    if (model != null) tiles.add(model);
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (generation == gridGeneration && !isDestroyed() && !inApps) renderAppsRow(tiles);
                    }
                });
            }
        });
    }

    private void renderAppsRow(List<AppTile> tiles) {
        appsRow.removeAllViews();
        LinearLayout row = null;
        int rows = 0;
        for (AppTile model : tiles) {
            View t = tile(model);
            if (row == null || row.getChildCount() == APPS_COLS) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                // Every row is exactly as wide as the dock's tiles, so columns line up evenly
                // (a short last row stays left-aligned to the same columns).
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(dp(APPS_COLS * TILE_W + (APPS_COLS - 1) * TILE_GAP), dp(TILE_H));
                if (rows > 0) rl.topMargin = dp(TILE_GAP);
                appsRow.addView(row, rl);
                rows++;
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(TILE_W), dp(TILE_H));
            lp.leftMargin = row.getChildCount() == 0 ? 0 : dp(TILE_GAP);
            row.addView(t, lp);
        }
        // Show up to three rows when the grid is open.
        appsAreaH = APPS_PAD + Math.max(1, Math.min(APPS_VISIBLE_ROWS, rows)) * GRID_ROW;
        ViewGroup.LayoutParams al = appsScroll.getLayoutParams();
        if (al != null) { al.height = dp(appsAreaH); appsScroll.setLayoutParams(al); }

    }

    /** Is this tile in the All Apps grid (and which row)? -1 = no. */
    private int gridRow(View v) {
        if (v == null || !(v.getParent() instanceof View)) return -1;
        View row = (View) v.getParent();
        return row.getParent() == appsRow ? appsRow.indexOfChild(row) : -1;
    }

    private void restoreHomeVisibility() {
        homeBounce.cancel();
        if (fullscreen) exitFullscreen();
        if (inApps) showApps(false);
        restoreVisible(root);
        restoreVisible(shelf);
        restoreVisible(dock);
        restoreVisible(titleBlock);
        restoreVisible(backdrop);
        if (!videoShowing) {
            backdrop.guardStillVisibility();
            backdrop.restoreStills("Home return");
        }
    }

    private void restoreVisible(View view) {
        com.homeswitch.motion.Motion.cancelFade(view);
        com.homeswitch.motion.Motion.place(view, 0, 0, 1);
        view.setVisibility(View.VISIBLE);
        view.setAlpha(1f);
    }

    private boolean launchFromHome(Intent intent, View tile, AppsOrbit orbit) {
        String pkg = Launch.packageOf(intent);
        String name = getPackageName().equals(pkg) ? "Settings" : Launch.label(this, pkg);
        return launchFromHome(intent, pkg, null, name, tile, orbit);
    }

    private boolean launchFromHome(Intent intent, String pkg, Intent fallback, String name, View tile, AppsOrbit orbit) {
        if (homeBounce.launching) return false;
        ShelfItem song = null;
        if (MusicRules.PACKAGE.equals(pkg)) {
            String profile = AppPrefs.currentId(this);
            if (pkg.equals(currentPkg) && musicItem(current())) song = current();
            if (MusicRules.privatePlayback(ModePrefs.get(this, profile).active.id)) {
                removeOrbit();
                playPrivateMusic(song == approvedMusicItem && approvedMusicPreview == showToken ? song : null);
                return true;
            }
            if (song != null && !musicPlaybackAllowed(song, musicLiveCadence.due() || pillPlaybackStarted)) {
                final int request = ++musicEntryRequest, token = showToken;
                resolveMusicVideo(song, null, Collections.<String>emptySet(), new MusicFeeds.VideoReady() {
                    @Override public void ready(ShelfItem video) {
                        if (resumed && pausedAt < 0 && request == musicEntryRequest && token == showToken
                                && currentScope(profile, ViewingModes.DEFAULT))
                            openFromHome(video == null ? null : Launch.musicSong(HomeActivity.this, video.youtubeId),
                                    pkg, null, name, tile, orbit, video);
                    }
                });
                return true;
            }
            intent = song == null ? null : Launch.musicSong(this, song.youtubeId);
            fallback = null;
        }
        return openFromHome(intent, pkg, fallback, name, tile, orbit, song);
    }

    private boolean openFromHome(Intent intent, String pkg, Intent fallback, String name, View tile, AppsOrbit orbit,
                                 final ShelfItem opening) {
        if (homeBounce.launching) return false;
        if (!MorphText.reduced(this)) homeBounce.exit(tile, orbit);
        final Runnable songOpened = opening == null ? null : new Runnable() { @Override public void run() {
            final boolean rank = forYou();
            final String profile = AppPrefs.currentId(HomeActivity.this);
            ForYouStore.submit(HomeActivity.this, profile, ViewingModes.DEFAULT, rank,
                    new ForYouStore.Work() { @Override public void run(ForYou feed) {
                        long now = System.currentTimeMillis();
                        rememberMusicSeen(profile, ViewingModes.DEFAULT, opening, now);
                        if (rank && opening.musicSharedFrom == null) {
                            feed.record(features(opening, MusicRules.PACKAGE), ForYou.Signal.OPEN, 1, now);
                            rememberMusic(feed, opening);
                        }
                    } });
        } };
        if (Launch.open(this, intent, pkg, fallback, songOpened)) {
            backdrop.stopPreviewImmediately("leaving Home");
            backdrop.destroyPreviewWebView();
            return true;
        }
        homeBounce.cancel();
        if (orbit != null) orbit.notice(Launch.notice(name));
        else islandAlert(Launch.notice(name), null, new Glyph(Glyph.INFO, null));
        return false;
    }

    static final String PLAY_PRIVATE_MUSIC = "com.homeswitch.launcher.PLAY_PRIVATE_MUSIC";
    private static final String MUSIC_PRIVACY_ALERT = "music-privacy", MUSIC_LOADING = "music-loading";
    private boolean pendingMusicIntent, requestedFeedbackPlayback;
    private String pendingMusicScope;
    private int musicEntryRequest;

    private void playRequestedMusic() {
        if (requestedFeedbackPlayback) {
            requestedFeedbackPlayback = false;
            PlaybackFeedback.Play request = PlaybackFeedback.takePlayRequest();
            if (request != null && currentScope(request.profile, request.mode)) {
                refreshViewingMode();
                ShelfItem item = request.item;
                String tile = item.music() ? MusicRules.PACKAGE : request.tile;
                if (tile == null) tile = YouTubeTileRules.PACKAGE;
                List<ShelfItem> pool = item.music() ? feeds.musicItems(request.profile, request.mode)
                        : Collections.<ShelfItem>emptyList();
                startSelectedPlayback(item, tile, pool);
                return;
            }
        }
        if (pendingMusicIntent) {
            pendingMusicIntent = false;
            playPrivateMusic(null);
        } else if (pendingMusicScope != null) playPrivateMusic(null);
    }

    private void playPrivateMusic(ShelfItem song) {
        String profile = AppPrefs.currentId(this);
        String mode = ModePrefs.get(this, profile).active.id;
        String scope = ModeTastes.scope(profile, mode);
        if (!MusicRules.privatePlayback(mode) || pendingMusicScope != null && !scope.equals(pendingMusicScope)) {
            pendingMusicScope = null;
            return;
        }
        feeds.music.sync(getApplicationContext(), feeds, profile, mode, ModePrefs.tastes(this, profile, mode));
        List<ShelfItem> pool = feeds.musicItems(profile, mode);
        if (pool.isEmpty()) feeds.music.requestIfLow(this, feeds, profile, mode);
        if (pool.isEmpty() || song == null && feeds.music.loading(profile, mode)) {
            if (feeds.music.loading(profile, mode) && pendingMusicScope == null) {
                pendingMusicScope = scope;
                island.put(Island.briefAlert(MUSIC_LOADING, new Glyph(Glyph.SPEAKER, null), "Loading music",
                        islandNow(), 3_000));
                islandTick.run();
                return;
            }
            if (feeds.music.loading(profile, mode)) return;
            pendingMusicScope = null;
            islandAlert("No music available", null, new Glyph(Glyph.INFO, null));
            return;
        }
        if (song == null) {
            final int request = ++musicEntryRequest;
            final boolean personalized = forYou();
            final List<ShelfItem> candidates = new ArrayList<>(pool);
            ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
                @Override public void run(ForYou feed) {
                    final MusicPick pick = chooseMusic(feed, candidates, profile, mode, personalized);
                    final java.util.Set<String> excluded = feed.dislikedVideos();
                    h.post(new Runnable() { @Override public void run() {
                        if (!resumed || pausedAt >= 0 || request != musicEntryRequest || !currentScope(profile, mode)) return;
                        if (pick != null) {
                            if (!musicPickCurrent(profile, mode, pick)) {
                                playPrivateMusic(null);
                                return;
                            }
                            resolveMusicVideo(pick.item, pick, excluded, new MusicFeeds.VideoReady() {
                                @Override public void ready(ShelfItem video) {
                                    if (!resumed || pausedAt >= 0 || request != musicEntryRequest
                                            || !currentScope(profile, mode)) return;
                                    if (video == null) {
                                        playPrivateMusic(null);
                                        return;
                                    }
                                    promoteMusic(profile, mode, pick);
                                    playPrivateMusic(video);
                                }
                            });
                        }
                        else {
                            pendingMusicScope = null;
                            island.remove(MUSIC_LOADING);
                            caughtUp();
                        }
                    } });
                }
            });
            return;
        }
        startSelectedPlayback(song, MusicRules.PACKAGE, pool);
        String day = today();
        android.content.SharedPreferences prefs = getSharedPreferences("music_privacy", MODE_PRIVATE);
        if (!day.equals(prefs.getString("noticeDay", null))) {
            prefs.edit().putString("noticeDay", day).apply();
            island.put(Island.briefAlert(MUSIC_PRIVACY_ALERT, new Glyph(Glyph.INFO, null),
                    "Playing in Haven to keep your music private", islandNow(), 4_000));
            islandTick.run();
        }
    }

    private void startSelectedPlayback(ShelfItem item, String tile, List<ShelfItem> pool) {
        if (item.music() && !musicArtistAllowed(item,
                ModePrefs.tastes(this, AppPrefs.currentId(this), activeMode(AppPrefs.currentId(this))))) return;
        ++musicEntryRequest;
        pendingMusicScope = null;
        island.remove(MUSIC_LOADING);
        if (fullscreen && current() == item) return;
        if (fullscreen) exitFullscreen();
        h.removeCallbacks(showRunnable);
        h.removeCallbacks(settleSwipe);
        swipeSettle.cancel();
        showApps(false);
        for (int i = 0; i < dock.getChildCount(); i++) {
            View view = dock.getChildAt(i);
            if (tile.equals(view.getTag())) { view.requestFocus(); break; }
        }
        h.removeCallbacks(showRunnable);
        backdrop.stopPreviewImmediately("starting selected playback");
        backdrop.destroyPreviewWebView();
        currentPkg = tile;
        items = pool;
        index = 0;
        while (index < items.size() && !item.youtubeId.equals(items.get(index).youtubeId)) index++;
        if (index < items.size() && items.get(index) != item) {
            items = new ArrayList<>(pool);
            items.set(index, item);
        } else if (index == items.size()) {
            items = new ArrayList<>(pool);
            if (items.size() == Feeds.MAX_LINKS) items.remove(--index);
            items.add(item);
        }
        ++poolGeneration;
        if (item.music()) approveExplicitMusicPreview();
        showCurrent();
        enterFullscreen();
    }

    private static boolean shouldSwitchMusicPreview(List<ShelfItem> previous, List<ShelfItem> updated) {
        return !updated.isEmpty() && (previous == null || previous.isEmpty()
                || !updated.get(0).youtubeId.equals(previous.get(0).youtubeId));
    }

    private void replaceMusicPool(List<ShelfItem> pool) {
        boolean enterFull = musicFullscreenRequest >= 0;
        items = pool;
        ++poolGeneration;
        index = 0;
        previewHistory.clear();
        tileState.remove(MusicRules.PACKAGE);
        h.removeCallbacks(showRunnable);
        h.removeCallbacks(settleSwipe);
        swipeSettle.cancel();
        showCurrent();
        if (enterFull) checkMusicPreview(true);
    }

    private void updateMusicQueue(List<ShelfItem> pool) {
        ShelfItem playing = current();
        List<ShelfItem> updated = new ArrayList<>(pool);
        int position = 0;
        while (position < updated.size() && !playing.youtubeId.equals(updated.get(position).youtubeId)) position++;
        if (position == updated.size()) {
            if (updated.size() == Feeds.MAX_LINKS) updated.remove(--position);
            updated.add(playing);
        }
        else updated.set(position, playing);
        boolean retainedNext = false;
        if (!showingNext() && !nextTransition && fullNext != null && fullNextPlan != null
                && !fullNextPlan.replay && !fullNextRanking && fullNextRecovery == null
                && currentScope(fullNextPlan.profile, fullNextPlan.mode)
                && fullNextPlan.tile.equals(currentPkg) && musicLyricsAllowed(fullNext) && !musicUnavailable(fullNext)) {
            for (int i = 0; i < updated.size(); i++) {
                if (i == position || !fullNextPlan.id.equals(feedId(updated.get(i)))) continue;
                updated.set(i, fullNext);
                retainedNext = true;
                break;
            }
        }
        if ((showingNext() || nextTransition) && fullNext != null && (fullNext.musicRecordingKey != null || fullNext.fromCatalogue)) {
            int included = 0;
            while (included < updated.size() && !feedId(updated.get(included)).equals(feedId(fullNext))) included++;
            if (included < updated.size()) {
                if (included != position) updated.set(included, fullNext);
            } else {
                if (updated.size() >= Feeds.MAX_LINKS) {
                    int last = updated.size() - 1;
                    updated.remove(last == position ? last - 1 : last);
                    if (last == position) position--;
                }
                updated.add(fullNext);
            }
        }
        items = updated;
        index = position;
        ++poolGeneration;
        if (retainedNext) {
            fullNextPlan = fullNextPlan.resolved(poolGeneration, fullNext);
        } else if (!fullNextRanking && !showingNext() && !nextTransition && fullNextRecovery == null) {
            Runnable ready = fullNextReady;
            prepareFullNext(playing);
            if (fullNextRanking) fullNextReady = ready;
        }
    }

    private final class HomeBounce implements android.view.Choreographer.FrameCallback {
        private static final int PRESS_MS = 350, LAUNCH_MS = 240, RETURN_MS = 360, DIM_MS = 120;
        private Spring spring;
        private long lastFrame, end;
        private boolean active, layered, dim, entering, launching;
        private View tile;
        private AppsOrbit orbit;
        private float tileScale;

        void press() {
            boolean reduced = MorphText.reduced(HomeActivity.this);
            if (!active || entering || launching || dim != reduced) {
                cancel();
                dim = reduced;
                spring = new Spring(1);
                spring.target(1, .55, PRESS_MS);
                start(dim ? DIM_MS : PRESS_MS);
            } else {
                end = System.nanoTime() + (dim ? DIM_MS : PRESS_MS) * 1_000_000L;
            }
            if (!dim) spring.kick(-.00112, .00112);
        }

        void exit(View chosen, AppsOrbit apps) {
            cancel();
            launching = true;
            tile = chosen;
            orbit = apps;
            if (tile != null) {
                tileScale = tile.getScaleX();
                settleTileFocus(tile); // stop the focus driver from writing scale during the zoom
                tile.setScaleX(tileScale);
                tile.setScaleY(tileScale);
            }
            spring = new Spring(0);
            spring.target(1, .75, LAUNCH_MS);
            start(LAUNCH_MS);
        }

        void enter() {
            cancel();
            entering = true;
            spring = new Spring(0);
            spring.target(1, .7, RETURN_MS);
            apply(0);
            start(RETURN_MS);
        }

        private void start(int duration) {
            active = true;
            lastFrame = System.nanoTime();
            end = lastFrame + duration * 1_000_000L;
            if (!dim && !entering) {
                root.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                layered = true;
            }
            android.view.Choreographer.getInstance().postFrameCallback(this);
        }

        @Override public void doFrame(long frame) {
            if (frame >= end) {
                boolean closeOrbit = launching && orbit != null;
                cancel();
                if (closeOrbit) removeOrbit();
                return;
            }
            if (dim) {
                float t = Math.min(1f, (end - frame) / (DIM_MS * 1_000_000f));
                root.setAlpha(1f - .16f * (float) Math.sin(Math.PI * t));
            } else {
                spring.advance(Math.max(0, frame - lastFrame) / 1_000_000.0);
                apply((float) spring.position());
            }
            lastFrame = frame;
            android.view.Choreographer.getInstance().postFrameCallback(this);
        }

        private void apply(float value) {
            float scale = value;
            if (entering || launching) {
                float progress = Math.max(0f, Math.min(1f, value));
                scale = entering ? 1f + .04f * (1f - value) : 1f + .05f * value;
                root.setAlpha(entering ? progress : 1f - progress);
                if (entering) dock.setTranslationY(dp(12) * (1f - value));
                if (tile != null) {
                    float zoom = tileScale * (1f + .12f * value) / scale;
                    tile.setScaleX(zoom);
                    tile.setScaleY(zoom);
                }
                if (orbit != null) orbit.setLaunchProgress(value, scale);
            }
            root.setScaleX(scale);
            root.setScaleY(scale);
        }

        void cancel() {
            if (!active) return;
            android.view.Choreographer.getInstance().removeFrameCallback(this);
            if (tile != null) {
                settleTileFocus(tile);
                tile.setAlpha(1f);
                tile = null;
            }
            if (orbit != null) {
                orbit.setLaunchProgress(0f, 1f);
                orbit = null;
            }
            dock.setTranslationY(0f);
            root.setScaleX(1f);
            root.setScaleY(1f);
            root.setAlpha(1f);
            if (layered) root.setLayerType(View.LAYER_TYPE_NONE, null);
            active = layered = dim = entering = launching = false;
        }
    }

    private void checkReturnVisibility() {
        visibilityGuard.run();
        h.removeCallbacks(returnHomeCheck);
        h.postDelayed(returnHomeCheck, 1000);
    }

    private final Runnable returnHomeCheck = new Runnable() {
        @Override public void run() {
            visibilityGuard.run();
            android.util.Log.i("HomeLauncher", "return-home " + backdrop.returnStillStats());
        }
    };

    private final Runnable visibilityGuard = new Runnable() {
        @Override public void run() {
            if (!started) return;
            backdrop.guardStillVisibility();
            if (fullscreen || inApps || appsOrbit != null || homeBounce.active) return;
            String rootIssue = visibilityIssue(root);
            if (rootIssue == null) rootIssue = visibilityIssue(homeContent);
            String dockIssue = visibilityIssue(shelf);
            if (dockIssue == null) dockIssue = visibilityIssue(dock);
            if (rootIssue == null && dockIssue == null) return;
            restoreHomeVisibility();
            if (rootIssue != null) android.util.Log.w("HomeLauncher",
                    "visibility-guard: restored root (" + rootIssue + ")");
            if (dockIssue != null) android.util.Log.w("HomeLauncher",
                    "visibility-guard: restored dock (" + dockIssue + ")");
        }
    };

    private String visibilityIssue(View view) {
        if (!view.isShown()) return "visibility";
        if (view.getAlpha() < .99f) return "alpha";
        android.graphics.Rect visible = new android.graphics.Rect();
        return view.getGlobalVisibleRect(visible) && !visible.isEmpty() ? null : "off screen";
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (root == null) return;
        scheduleIdleCheck();
        root.removeCallbacks(visibilityGuard);
        if (!focused) {
            boolean closeOrbit = homeBounce.launching && homeBounce.orbit != null;
            homeBounce.cancel();
            if (closeOrbit) removeOrbit();
        } else {
            backdrop.guardStillVisibility();
            root.postDelayed(visibilityGuard, 800);
        }
    }

    private void fadeDockScrim(float bottom) {
        if (scrimFade != null) scrimFade.cancel();
        if (scrim.bottom() == bottom) return;
        scrimFade = LauncherAnimations.ofFloat(scrim.bottom(), bottom);
        scrimFade.setDuration(380);
        scrimFade.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator animation) {
                scrim.setBottom((Float) animation.getAnimatedValue());
            }
        });
        scrimFade.start();
    }

    /** Slide the shelf so the apps row (or the dock) is in view. */
    private void showApps(boolean apps) {
        if (inApps == apps) return;
        inApps = apps;
        appsScroll.setVisibility(apps ? View.VISIBLE : View.GONE);
        shelfLp.bottomMargin = dp(36 + 14 - (apps ? appsAreaH + APPS_GAP : 0));
        shelf.setLayoutParams(shelfLp);
        moveShelf(apps ? -dp(appsAreaH + APPS_GAP - 14 + 10) : 0, 1);
        com.homeswitch.motion.Motion.propertyAnimator(hint).withLayer().alpha(apps || current() == null || !hintVisible ? 0f : 1f).setDuration(220).start();
        com.homeswitch.motion.Motion.propertyAnimator(titleBlock).alpha(titleAlpha()).setDuration(380).start();
        fadeDockScrim(1f);
    }

    private void moveShelf(float y, float alpha) {
        boolean reduced = MorphText.reduced(this);
        if (reduced) com.homeswitch.motion.Motion.place(shelf, 0, alpha == 0 ? 0 : y, 1);
        else com.homeswitch.motion.Motion.transform(shelf, 0, y, 1, 380, false);
        com.homeswitch.motion.Motion.fadeDirect(shelf, alpha, reduced ? Motion.REDUCED : 300, null);
    }

    private void openSettings() {
        launchFromHome(new Intent(this, SettingsActivity.class), null, null, "Settings", null, null);
    }

    // ---- background --------------------------------------------------------------------

    private void selectApp(String pkg, boolean force) {
        if (!force && pkg.equals(currentPkg) && items != null) return;
        boolean changed = !pkg.equals(currentPkg);
        if (changed) {
            finishMusicLookup();
            musicPreviewTimedOut = false;
            if (MusicRules.PACKAGE.equals(currentPkg)) {
                musicLiveScope = null;
                musicLiveCadence.reset();
                unavailableMusic.evictAll();
            }
            resetPreviewFailure();
            settleHomeWatch(false);
            clearTrailerCard();
            backdrop.stopPreview("tile focus changed");
            backdrop.clearTileArtwork();
            titleBlock.animate().cancel();
            titleBlock.setAlpha(0f);
            title.setText("");
            subtitle.setText("");
            logo.setImageDrawable(null);
            hint.animate().cancel();
            hint.setAlpha(0f);
            avatarRing.hideLoading();
            h.removeCallbacks(swipeLoadingTimeout);
            watchedItem = null;
            previewHistory.clear();
        }
        currentPkg = pkg;
        Integer color = tileColors.get(pkg);
        backdrop.placeholder(color == null || pkg.equals(AppPrefs.SETTINGS_TILE)
                || Feeds.NONE.equals(feeds.sourceFor(pkg)) ? Color.BLACK : darken(color, .72f));
        if (changed) {
            plannedNext = null;
            ++showToken;
            artworkPending = previewAfterArtwork = false;
            h.removeCallbacks(rotate);
            h.removeCallbacks(startPreview);
        }
        // Apps in the All Apps row get a calm wash of their own colours, never artwork.
        long itemsStart = android.os.SystemClock.uptimeMillis();
        items = dockPkgs.contains(pkg) ? feeds.itemsFor(pkg) : java.util.Collections.<ShelfItem>emptyList();
        long itemsMs = android.os.SystemClock.uptimeMillis() - itemsStart;
        if (itemsMs > 8) android.util.Log.w("HomeLauncher", "select app: itemsFor " + pkg + " took " + itemsMs + " ms (" + items.size() + " items)");
        ++poolGeneration;
        if (changed || index >= items.size()) index = tileIndex(pkg);
        if (changed) {
            if (resumed && !fullscreen && !lowPower && dockPkgs.contains(pkg)
                    && !Feeds.NONE.equals(feeds.sourceFor(pkg))
                    && (!items.isEmpty() || !feeds.cacheReady())) showDockLoading();
            else finishDockLoading();
        }
        // Small delay so quickly scrolling across the dock doesn't thrash the network.
        h.removeCallbacks(showRunnable);
        if (!swipeSettle.pending()) h.postDelayed(showRunnable, changed ? 220 : 0);
        // The old tile's video is gone the moment focus moves; the ring shows the new one is on its way.
        if (changed && !fullscreen && previewsEnabled && !lowPower && !items.isEmpty() && dockPkgs.contains(pkg)) {
            ShelfItem next = items.get(Math.min(index, items.size() - 1));
            avatarRing.indicatorColor(playbackRingColor(next));
            avatarRing.startLoading(SwipeSettle.TIME_AFTER_MOVE_MS + expectedLoad(next));
            h.postDelayed(swipeLoadingTimeout, SwipeSettle.TIME_AFTER_MOVE_MS + 8_000);
        }
    }

    private void finishDockLoading() {
        h.removeCallbacks(hideDockLoading);
        if (dockLoading == null) return;
        dockLoading.animate().cancel();
        dockLoading.setVisibility(View.GONE);
    }

    // If no preview follows (no video for that item, offline, a failed load), don't leave the ring spinning.
    private final Runnable swipeLoadingTimeout = new Runnable() {
        @Override public void run() {
            if (previewState != PillSlotState.Preview.LOADING && previewState != PillSlotState.Preview.IMMINENT
                    && !backdrop.previewing()) avatarRing.hideLoading();
        }
    };

    /**
     * Each tile starts on its own random image and keeps it for a full minute: leave and come
     * back within the minute and the same image is there; after that, the next one.
     */
    private int tileIndex(String pkg) {
        if (items.isEmpty()) return 0;
        long now = System.currentTimeMillis();
        long[] st = tileState.get(pkg);
        if (st == null) {
            // The music tile used to always start at 0, so it opened on the same song every time ("What You Saying").
            int start = rnd.nextInt(items.size());
            // Don't start on the picture another tile is showing right now.
            if (items.size() > 1 && lastShown != null && lastShown.equals(items.get(start).imageUrl)) start = (start + 1) % items.size();
            st = new long[]{start, now};
            tileState.put(pkg, st);
        } else if (now - st[1] >= ROTATE_MS) {
            st[0] = (st[0] + (now - st[1]) / ROTATE_MS) % items.size();   // minutes passed while away
            st[1] = now;
        }
        int position = (int) (st[0] % items.size());
        if (YouTubeTileRules.PACKAGE.equals(pkg)) {
            for (int i = 0; i < items.size(); i++) {
                int candidate = (position + i) % items.size();
                if (!items.get(candidate).youtubeMusicExtra()) return candidate;
            }
        }
        return position;
    }

    private final SwipeSettle swipeSettle = new SwipeSettle();
    private final Runnable settleSwipe = new Runnable() {
        @Override public void run() {
            if (!swipeSettle.settle(android.os.SystemClock.uptimeMillis())) return;
            if (!backdrop.previewing()) showCurrent();
            islandTick.run();
        }
    };

    private void beginSwipe() {
        h.removeCallbacks(settleSwipe);
        h.postAtTime(settleSwipe, swipeSettle.move(android.os.SystemClock.uptimeMillis()));
        resetPillPlayback();
        avatarRing.stop();
        h.removeCallbacks(pillArrival);
        pillTime();
    }

    private final Runnable showRunnable = new Runnable() { @Override public void run() { showCurrent(); } };

    private boolean hintVisible, hintChecked;

    /**
     * After the TV reboots (or the launcher is updated) the "Press ▲" hint pops up once with a
     * little bounce to remind you, then fades away after 5 seconds. Keyed to the boot time, so
     * Android quietly restarting the launcher doesn't bring it back.
     */
    private void remindHint() {
        if (inApps || fullscreen) return;
        if (hintChecked) return;
        hintChecked = true;
        artworkWorker.execute(new Runnable() { @Override public void run() {
                long boot = (System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()) / 60_000;
                long updated = 0;
                try { updated = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime; } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not read launcher update time", e); }
                String key = boot + ":" + updated;
                android.content.SharedPreferences sp = getSharedPreferences("hint", MODE_PRIVATE);
                String last = sp.getString("shown", "");
                // Boot time is computed from the wall clock, so allow a minute of drift either way.
                if (last.endsWith(":" + updated)) {
                    try { if (Math.abs(Long.parseLong(last.substring(0, last.indexOf(':'))) - boot) <= 1) return; } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not parse last welcome notification time", e); }
                }
            runOnUiThread(new Runnable() { @Override public void run() {
                if (isDestroyed()) return;
                if (!resumed || inApps || fullscreen) { hintChecked = false; return; }
                sp.edit().putString("shown", key).apply();
                showWelcomeHint();
            } });
        } });
    }

    private void showWelcomeHint() {
        hintVisible = true;
        hint.animate().cancel();
        hint.setTranslationY(dp(10));
        com.homeswitch.motion.Motion.propertyAnimator(hint).withLayer().alpha(1f).translationY(0).setStartDelay(0).setDuration(450).setInterpolator(new DecelerateInterpolator())
                .withEndAction(new Runnable() { @Override public void run() {
                    android.animation.ObjectAnimator hop = LauncherAnimations.track(android.animation.ObjectAnimator.ofFloat(hint, View.TRANSLATION_Y,
                            0, -dp(10), 0, -dp(5), 0));
                    hop.setDuration(1100);
                    hop.setStartDelay(250);
                    hop.start();
                } }).start();
        h.postDelayed(new Runnable() { @Override public void run() {
            hintVisible = false;
            com.homeswitch.motion.Motion.propertyAnimator(hint).withLayer().alpha(0f).setStartDelay(0).setDuration(Motion.FADE).start();
        } }, 5_000);
    }

    /** Recently shown (by picture), so random play doesn't repeat itself. */
    private final java.util.ArrayDeque<String> recentShown = new java.util.ArrayDeque<>();

    /** Random next item, avoiding what played recently (the pool grows during long sessions). */
    private int pickNext() {
        int n = items == null ? 0 : items.size();
        if (n <= 2) return n == 0 ? 0 : (index + 1) % n;
        ShelfItem cur = current();
        if (cur != null) { recentShown.remove(cur.imageUrl); recentShown.addLast(cur.imageUrl); }
        int keep = Math.min(30, n / 2);
        while (recentShown.size() > keep) recentShown.removeFirst();
        for (int tries = 0; tries < 24; tries++) {
            int i = rnd.nextInt(n);
            if (i != index && !recentShown.contains(items.get(i).imageUrl)) return i;
        }
        return (index + 1) % n;
    }

    private ShelfItem plannedNext;
    // Speculative rankings use the current track's window until an advance validates it against the clock.
    private long musicPlanAt;
    private MusicPick plannedMusic, fullMusicPick;
    private MusicSequence.Window plannedMusicWindow, fullMusicWindow;
    private int musicFullscreenRequest = -1;

    private static final class MusicPick {
        final ShelfItem item;
        final FullRotation.Choice choice;
        final ForYou.Item previous;
        final MusicSequence.Window window;
        boolean liveEligible;

        MusicPick(ShelfItem item, FullRotation.Choice choice, ForYou.Item previous, MusicSequence.Window window) {
            this.item = item;
            this.choice = choice;
            this.previous = previous;
            this.window = window;
        }
    }

    private ShelfItem upcomingItem() {
        if (plannedNext == null || items == null) return null;
        ShelfItem shown = current();
        for (ShelfItem it : items) {
            if (it != shown && (plannedNext.music() ? feedId(plannedNext).equals(feedId(it))
                    : java.util.Objects.equals(plannedNext.imageUrl, it.imageUrl))) return it;
        }
        return null;
    }

    private int rankingRequest;
    private boolean ranking, advanceWhenRanked;
    private ForYou.Signal pendingSkip;
    private final java.util.ArrayDeque<String> previewHistory = new java.util.ArrayDeque<>();
    private ShelfItem watchedItem;
    private String watchedTile;
    private long watchedStarted, homePosition, homeWatched, watchLength, homeMusicLength;
    private MixTracklist.Track homeMixTrack;
    private boolean dockSongQualified, dockSongProgressSent;
    private boolean homeSegment;
    private long homeSampleSince;
    private final java.util.Random rankingRandom = new java.util.Random();

    private boolean forYou() {
        return AppPrefs.p(this).getBoolean("forYou", true);
    }

    // ---- daily rotation: each app's 40 previews for the day, each coming back up to 3 times ----
    private static final java.util.Map<String, DailyRotation> rotations = new java.util.HashMap<>();

    // Rotation is owned by the same worker as ranking and history deletion.
    static DailyRotation rotation(Context context, String scope, String tile) {
        String key = "rotation:" + scope + ":" + tile;
        DailyRotation r = rotations.get(key);
        if (r == null) {
            r = DailyRotation.load(context.getSharedPreferences("rotation", MODE_PRIVATE).getString(key, null));
            rotations.put(key, r);
        }
        return r;
    }

    private void saveRotation(String scope, String tile, DailyRotation r) {
        getSharedPreferences("rotation", MODE_PRIVATE).edit()
                .putString("rotation:" + scope + ":" + tile, r.save()).apply();
    }

    private static boolean matchesRotation(HistoryScope scope, String key) {
        String prefix = "rotation:";
        int last = key.lastIndexOf(':');
        return key.startsWith(prefix) && last >= prefix.length()
                && scope.matchesRanking(key.substring(prefix.length(), last));
    }

    static boolean clearRotation(Context context, final HistoryScope scope) {
        android.content.SharedPreferences prefs = context.getSharedPreferences("rotation", MODE_PRIVATE);
        android.content.SharedPreferences.Editor edit = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (matchesRotation(scope, key)) edit.remove(key);
        }
        rotations.keySet().removeIf(new java.util.function.Predicate<String>() {
            @Override public boolean test(String key) { return matchesRotation(scope, key); }
        });
        return edit.commit();
    }

    private static String today() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new java.util.Date());
    }

    static String feedId(ShelfItem item) {
        if (item.feedbackContentId != null) return ShelfItem.YOUTUBE.equals(item.feedbackProvider)
                ? ShelfItem.YOUTUBE + ":" + item.feedbackContentId : item.feedbackContentId;
        if (item.youtubeId != null) return "youtube:" + item.youtubeId;
        if (item.openUri != null && !"app:".equals(item.openUri)) return item.openUri;
        return item.source + ":" + item.title;
    }

    private static boolean hasPreview(ShelfItem item) {
        return item != null && (item.youtubeId != null || item.previewUrl != null);
    }

    private ForYou.Item features(ShelfItem item, String tile) {
        return features(item, tile, DayPart.NEUTRAL);
    }

    private ForYou.Item features(ShelfItem item, String tile, DayPart mood) {
        return features(item, tile, mood, false);
    }

    private ForYou.Item rotationFeatures(ShelfItem item, String tile, DayPart mood) {
        return features(item, tile, mood, true);
    }

    private ForYou.Item features(ShelfItem item, String tile, DayPart mood, boolean rotation) {
        ForYou.Item feature = features(this, item, tile, mood, rotation, null, null);
        if (rotation && feature.song != null) {
            String profile = AppPrefs.currentId(this);
            feature.coupleSources = feeds.music.coupleSource(profile, activeMode(profile), item);
        }
        return feature;
    }

    static ForYou.Item feedbackFeatures(Context context, HistoryDb.FeedbackCard card, String profile, String mode) {
        return features(context, card.item, card.tile, DayPart.NEUTRAL, true, profile, mode);
    }

    private static ForYou.Item features(Context context, ShelfItem item, String tile, DayPart mood, boolean rotation,
                                       String scopeProfile, String scopeMode) {
        return features(context, item, tile, mood, rotation, scopeProfile, scopeMode, null);
    }

    private static ForYou.Item features(Context context, ShelfItem item, String tile, DayPart mood, boolean rotation,
                                       String scopeProfile, String scopeMode, ModeTastes scopedTastes) {
        String genre = item.music() ? item.musicGenre : Genres.cached(context, item);
        if (genre != null) genre = genre.split(" · ", 2)[0];
        String kind;
        if (item.music()) kind = item.mix() ? MixRules.KIND : "music";
        else if (KindGlyph.MOVIE.equals(item.kind()) || TrendingClient.TRAILERS.equals(item.source)) kind = "trailer";
        else if (KindGlyph.TV.equals(item.kind())) kind = "show";
        else if (TrendingClient.CREATORS.equals(item.source) || TrendingClient.TOP15.equals(item.source)
                || ShelfItem.YOUTUBE.equals(item.source)) kind = "creator";
        else kind = "clip";
        String parent = null, titleParent = null;
        Discovery.Identity identity = null;
        MusicRules.Recording recording = null;
        double rating = 0;
        MusicSequence.Song song = null;
        MixTracklist tracklist = item.mixTracklist;
        if (rotation) {
            if (item.mix()) {
                MixStore.load(HistoryDb.get(context), item, System.currentTimeMillis());
                song = ModeCatalogue.get(context).musicMix(context, item, genre);
                tracklist = item.mixTracklist;
                if (tracklist != null) {
                    final String profile = scopeProfile == null ? AppPrefs.currentId(context) : scopeProfile;
                    final String mode = scopeMode == null ? ModePrefs.get(context, profile).active.id : scopeMode;
                    if (song.band == 2 && MixRules.djVisual(item.title)
                            && ModePrefs.musicWindow(context, profile, mode, System.currentTimeMillis()).partyDj)
                        song = MusicSequence.band(song, 3);
                    tracklist = tracklist.eligible(new java.util.function.Predicate<MixTracklist.Track>() {
                        @Override public boolean test(MixTracklist.Track track) {
                            return track.artist == null || !Feeds.get(context).music.avoidMixTrack(profile, mode, track, context);
                        }
                    });
                }
            } else if (item.music()) {
                recording = songRecording(context, item);
                parent = recording.key;
                song = ModeCatalogue.get(context).music(item, genre, SongDetailsCache.cachedMusic(context, item), recording.artist);
                String profile = scopeProfile == null ? AppPrefs.currentId(context) : scopeProfile;
                String mode = scopeMode == null ? ModePrefs.get(context, profile).active.id : scopeMode;
                VibeSeed seed = MusicFeeds.seed(item, scopedTastes == null
                        ? ModePrefs.tastes(context, profile, mode) : scopedTastes);
                if (seed != null) {
                    if (seed.energy > 0) {
                        MusicSequence.Song inferred = MusicVibe.infer(seed, genre, item.title, item.musicUploadTitle,
                                song.explicit);
                        song = inferred.genreFamily == MusicGenre.Family.OTHER
                                ? MusicSequence.band(song, seed.energy) : inferred;
                    }
                    MusicRules.Recording canonical = MusicRules.knownRecording(seed.title, seed.artist, null, null);
                    recording = new MusicRules.Recording(seed.key, canonical.artist, recording.album, recording.releaseId);
                    parent = recording.key;
                }
            } else if (KindGlyph.MOVIE.equals(item.kind()) || KindGlyph.TV.equals(item.kind())) {
                LookupTitle title = item.catalogueTitle();
                int year = item.lookupYear(title);
                org.json.JSONObject cached = Credits.cachedTitle(context, item);
                org.json.JSONObject consensus = cached == null ? null : cached.optJSONObject("consensus");
                String titleId = DiscoveryMetadata.titleParent(item, consensus);
                if (titleId != null && year == 0 && consensus != null) year = consensus.optInt("year");
                identity = DiscoveryMetadata.title(item, cached, consensus);
                titleParent = FullRotation.parent(title.name.isEmpty() ? item.title : title.name, year, item.channelId);
                parent = titleId == null ? titleParent : titleId;
                String facts = item.facts();
                if (facts != null) for (String field : facts.split(" · ")) {
                    if (field.matches("★ [0-9]{1,2}(\\.[0-9]+)?")) rating = Double.parseDouble(field.substring(2));
                }
            } else {
                parent = FullRotation.parent(null, 0, item.channelId);
            }
        }
        ForYou.Item feature = new ForYou.Item(feedId(item), item.channelId == null ? item.source : item.channelId, genre, kind,
                tile, item.views, item.published, item.musicWeight,
                ModeEffects.moodWeight(context, mood, item), parent, recording, rating, song,
                titleParent, item.previewUrl != null && !item.plexTrailer, tracklist, item.musicVersion == null);
        feature.djVisual = item.mix() && MixRules.djVisual(item.title);
        if (rotation) {
            if (recording != null) {
                DiscoveryMetadata.music(context, item, feature);
                feature.creatorName = item.channelName;
                feature.radio = item.musicRadio;
                feature.shared = item.musicSharedFrom != null;
                feature.sharedRelated = item.musicRadio != null && item.musicRadio.sharedRelated;
            }
            else if ("creator".equals(kind) && item.youtubeCreator()) {
                feature.discoveryIdentity = DiscoveryMetadata.creator(item);
                if (feature.discoveryIdentity != null) feature.creatorName = item.pillChannelName();
            } else feature.discoveryIdentity = identity;
        }
        return feature;
    }

    private MusicRules.Recording songRecording(ShelfItem item) {
        return songRecording(this, item);
    }

    private static MusicRules.Recording songRecording(Context context, ShelfItem item) {
        String uploadTitle = item.musicUploadTitle == null ? item.title : item.musicUploadTitle;
        MusicArtwork.Release release = MusicArtwork.cachedRelease(context, item, uploadTitle);
        MusicRules.Recording recording = MusicRules.recording(uploadTitle, item.channelName,
                release == null ? null : release.title, release == null ? null : release.id);
        if (item.musicRadio != null && release == null && item.musicRadio.album > 0) {
            String albumId = "deezer:album:" + item.musicRadio.album;
            recording = MusicRules.knownRecording(item.title, item.channelName, item.musicRadio.albumTitle, albumId);
        }
        return item.musicRecordingKey == null ? recording : new MusicRules.Recording(item.musicRecordingKey,
                MusicRules.artistKey(item.channelName), recording.album, recording.releaseId);
    }

    private Runnable musicRefill(final String profile, final String mode) {
        return new Runnable() { @Override public void run() {
            h.post(new Runnable() { @Override public void run() {
                if (currentScope(profile, mode))
                    feeds.music.requestIfLow(HomeActivity.this, feeds, profile, mode);
            } });
        } };
    }

    private DailyRotation youtubeDay(ForYou feed, String scope, String tile, List<ForYou.Item> candidates,
                                     java.util.Map<ForYou.Item, ShelfItem> videos, long now) {
        DailyRotation day = rotation(this, scope, tile);
        String date = today();
        List<String> ids = new ArrayList<>();
        List<String> lateMusic = new ArrayList<>();
        Set<String> music = new java.util.HashSet<>();
        Set<String> filmExtras = new java.util.HashSet<>();
        for (ForYou.Item feature : candidates) {
            ids.add(feature.id);
            if (videos.get(feature).youtubeExtra == YouTubeTileRules.Extra.FILM) filmExtras.add(feature.id);
            if (videos.get(feature).youtubeMusicExtra()) {
                music.add(feature.id);
                lateMusic.add(feature.id);
            }
        }
        if (day.needsYouTubeSet(date) && !candidates.isEmpty()) {
            List<ForYou.Item> remaining = new ArrayList<>(candidates);
            List<String> ranked = new ArrayList<>();
            Set<String> filmGroups = new java.util.HashSet<>();
            for (ForYou.Item feature : candidates)
                if (videos.get(feature).youtubeExtra == YouTubeTileRules.Extra.FILM) filmGroups.add(feature.titleParent);
            Set<String> represented = new java.util.HashSet<>();
            while (!remaining.isEmpty() && ranked.size() < DailyRotation.DAY_SET + lateMusic.size()) {
                ForYou.Item best = feed.pickForDay(remaining, now, rankingRandom);
                if (best == null) best = remaining.get(0);
                if (!filmGroups.contains(best.titleParent) || represented.add(best.titleParent)) ranked.add(best.id);
                remaining.remove(best);
            }
            for (String extra : lateMusic) if (!ranked.contains(extra)) ranked.add(extra);
            day.startYouTubeDay(date, ranked, music);
            saveRotation(scope, tile, day);
        } else {
            boolean changed = day.addYouTubeExtras(ids, music);
            for (ForYou.Item extra : candidates) {
                if (!filmExtras.contains(extra.id) || day.inSet(extra.id)) continue;
                String parent = null;
                for (ForYou.Item other : candidates) {
                    if (day.inSet(other.id) && sameFilmParent(extra, other)) {
                        parent = other.id;
                        break;
                    }
                }
                changed |= day.addYouTubeFilm(extra.id, parent, filmExtras);
            }
            if (changed) saveRotation(scope, tile, day);
        }
        return day;
    }

    private static boolean sameFilmParent(ForYou.Item first, ForYou.Item second) {
        return first.titleParent != null && second.titleParent != null
                && (first.titleParent.equals(second.titleParent) || first.parent != null && first.parent.equals(second.parent));
    }

    private void planNext() {
        final int request = ++rankingRequest;
        ranking = false;
        advanceWhenRanked = false;
        pendingSkip = null;
        plannedNext = null;
        plannedMusic = null;
        plannedMusicWindow = null;
        final boolean musicTile = MusicRules.PACKAGE.equals(currentPkg);
        final boolean youtubeTile = YouTubeTileRules.PACKAGE.equals(currentPkg);
        if (fullscreen && (musicTile || youtubeTile)) return;
        if (musicTile && (items == null || items.isEmpty())) {
            String profile = AppPrefs.currentId(this);
            feeds.music.requestIfLow(this, feeds, profile, activeMode(profile));
        }
        if (items == null || items.size() < (musicTile ? 1 : 2)) return;
        final boolean useForYou = forYou() && !Feeds.PREVIEW_OFF.equals(feeds.previewMode());
        if (!youtubeTile && !useForYou && ViewingModes.DEFAULT.equals(activeMode(AppPrefs.currentId(this)))
                && !MusicRules.PACKAGE.equals(currentPkg)) {
            plannedNext = items.get(pickNext());
            preparePill(current(), plannedNext);
            Images.get(this).prefetch(plannedNext.imageUrl, true);
            return;
        }
        final ShelfItem showing = current();
        final int token = showToken;
        final String tile = currentPkg;
        final String profile = AppPrefs.currentId(this);
        final String mode = activeMode(profile), scope = ModeTastes.scope(profile, mode);
        final List<ShelfItem> pool = new java.util.ArrayList<>(items);
        final MusicSequence.Window window = musicTile ? ModePrefs.musicWindow(this, profile, mode, musicPlanAt) : null;
        plannedMusicWindow = window;
        ranking = true;
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                long now = System.currentTimeMillis();
                DayPart mood = rankingMood(profile, mode, now, musicTile);
                ModeTastes musicTastes = musicTile ? ModePrefs.tastes(HomeActivity.this, profile, mode) : null;
                List<ForYou.Item> candidates = new java.util.ArrayList<>();
                java.util.Map<ForYou.Item, ShelfItem> byFeature = new java.util.HashMap<>();
                ShelfItem still = null;
                for (ShelfItem item : pool) {
                    if (!youtubeTile && item == showing || musicTile && (musicUnavailable(item) || !musicArtistAllowed(item, musicTastes))) continue;
                    if (musicTile && !stationAllows(item, ModePrefs.channel(HomeActivity.this, profile, mode), window.target)) continue;
                    if (!hasPreview(item)) { if (still == null) still = item; continue; }
                    ForYou.Item feature = musicTile || youtubeTile ? rotationFeatures(item, tile, mood) : features(item, tile, mood);
                    if (feed.vote(feature.id) < 0) continue;
                    candidates.add(feature);
                    byFeature.put(feature, item);
                }
                DailyRotation youtubeDay = youtubeTile ? youtubeDay(feed, scope, tile, candidates, byFeature, now) : null;
                if (youtubeTile) {
                    java.util.Iterator<ForYou.Item> eligible = candidates.iterator();
                    while (eligible.hasNext()) {
                        ForYou.Item candidate = eligible.next();
                        ShelfItem video = byFeature.get(candidate);
                        if (video == showing || video.youtubeMusicExtra() && !youtubeDay.inSet(candidate.id))
                            eligible.remove();
                    }
                }
                ForYou.Item current = !hasPreview(showing) ? null
                        : musicTile ? rotationFeatures(showing, tile, mood) : features(showing, tile);
                ForYou.Item selected = null;
                FullRotation.Choice musicChoice = null;
                if (musicTile) {
                    musicChoice = pickMusic(feed, candidates, current, now, useForYou, profile, mode, window);
                    selected = musicChoice.item;
                } else if (!useForYou && !youtubeTile) {
                    double total = 0;
                    for (ForYou.Item candidate : candidates) total += candidate.moodWeight;
                    double ticket = rankingRandom.nextDouble() * total;
                    for (ForYou.Item candidate : candidates) {
                        ticket -= candidate.moodWeight;
                        if (ticket <= 0) { selected = candidate; break; }
                    }
                } else {
                    DailyRotation day = youtubeTile ? youtubeDay : rotation(HomeActivity.this, scope, tile);
                    List<ForYou.Item> todays = new java.util.ArrayList<>();
                    String date = today();
                    if (day.needsSet(date) && !candidates.isEmpty()) {
                        List<ForYou.Item> remaining = new java.util.ArrayList<>(candidates);
                        List<String> ranked = new java.util.ArrayList<>();
                        while (ranked.size() < DailyRotation.DAY_SET && !remaining.isEmpty()) {
                            ForYou.Item best = feed.pickForDay(remaining, now, rankingRandom);
                            if (best == null) best = remaining.get(0);
                            ranked.add(best.id);
                            remaining.remove(best);
                        }
                        day.startDay(date, ranked);
                        saveRotation(scope, tile, day);
                    }
                    for (ForYou.Item c : candidates)
                        if (day.eligible(c.id, now, byFeature.get(c).musicDiscovered)) todays.add(c);
                    selected = todays.isEmpty() ? null : feed.pick(todays, current, now, rankingRandom);
                    if (selected == null && !todays.isEmpty())
                        selected = todays.get(rankingRandom.nextInt(todays.size()));
                    if (selected == null && youtubeTile) {
                        java.util.Iterator<ForYou.Item> fallback = candidates.iterator();
                        while (fallback.hasNext()) if (byFeature.get(fallback.next()).youtubeMusicExtra()) fallback.remove();
                    }
                    if (selected == null) selected = feed.pick(candidates, current, now, rankingRandom);
                }
                final ShelfItem next = selected == null ? musicTile ? null : still : byFeature.get(selected);
                final MusicPick pick = window == null || next == null ? null
                        : new MusicPick(next, musicChoice, current, window);
                final java.util.Set<String> excluded = musicTile ? feed.dislikedVideos() : Collections.<String>emptySet();
                h.post(new Runnable() { @Override public void run() {
                    if (!resumed || request != rankingRequest || token != showToken
                            || !currentScope(profile, mode)) return;
                    resolveMusicVideo(next, pick, excluded, new MusicFeeds.VideoReady() {
                        @Override public void ready(ShelfItem video) {
                            if (!resumed || request != rankingRequest || token != showToken || !currentScope(profile, mode)) return;
                            if (next != null && next.music() && video == null) {
                                boolean advance = advanceWhenRanked;
                                ForYou.Signal skip = pendingSkip;
                                planNext();
                                advanceWhenRanked = advance;
                                pendingSkip = skip;
                            } else finishDockPlan(installMusicVideo(next, video), pick);
                        }
                    });
                } });
            }
        });
    }

    private void finishDockPlan(ShelfItem next, MusicPick pick) {
        ranking = false;
        plannedNext = next;
        plannedMusic = pick;
        if (next != null) {
            preparePill(current(), next);
            Images.get(HomeActivity.this).prefetch(next.imageUrl, true);
        }
        if (cardItem != null && !fullscreen) {
            queueHomeCardNext();
            islandTick.run();
        }
        if (advanceWhenRanked) {
            advanceWhenRanked = false;
            ForYou.Signal skip = pendingSkip;
            pendingSkip = null;
            advancePreview(skip);
        }
    }

    private FullRotation.Choice pickMusic(ForYou feed, List<ForYou.Item> candidates, ForYou.Item current, long now,
                                          boolean personalized, String profile, String mode, MusicSequence.Window window) {
        musicEvidence(feed, profile, mode, now);
        return feed.full.pickMusic(candidates, current, now, ModeTastes.scope(profile, mode), AppPrefs.musicSalt(this),
                window, personalized, true, musicRefill(profile, mode));
    }

    private void musicEvidence(ForYou feed, String profile, String mode, long now) {
        List<MusicVibe> loaded = feeds.music.vibes(profile, mode);
        if (loaded.isEmpty()) {
            loaded = new ArrayList<>();
            for (VibeSeed seed : ModePrefs.tastes(this, profile, mode).songs) loaded.add(MusicVibe.fallback(seed));
        }
        Map<String, MusicListening.Love> love = HistoryDb.get(this).musicLove(profile, mode, now);
        if (MusicRules.privatePlayback(mode)) for (Map.Entry<String, MusicListening.Love> entry : love.entrySet())
            feed.full.privateLove(entry.getKey(), entry.getValue(), now);
        feed.full.musicEvidence(loaded, love, ModePrefs.curatedGuestMode(this, profile, mode));
        feed.full.preferExplicitMusic(AppPrefs.musicLyrics(this, profile) == AppPrefs.MusicLyrics.PREFER);
    }

    private String beginMusic(ForYou feed, String profile, String mode, String day, long now) {
        return feed.full.beginMusic(ModeTastes.scope(profile, mode), day, AppPrefs.musicSalt(this), now);
    }

    private void promoteMusic(String profile, String mode, final MusicPick pick) {
        final long now = System.currentTimeMillis();
        if (pick.item.mix()) feeds.music.mixStarted(this, feeds, profile, mode, pick.item);
        ForYouStore.submit(this, profile, mode, true, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                feed.full.promoteMusic(pick.choice, pick.previous, pick.window, now,
                        ModeTastes.scope(profile, mode), AppPrefs.musicSalt(HomeActivity.this));
                MusicSequence.Song song = pick.choice.item.song;
                android.util.Log.i("HomeLauncher", "music next: band "
                        + (pick.previous == null || pick.previous.song == null ? "?" : pick.previous.song.band)
                        + "→" + song.band + " target=" + pick.window.target
                        + " genre=" + (song.genre.isEmpty() ? "unknown" : song.genre) + " family=" + song.genreFamily + " familiar=" + pick.choice.familiar + " pick=" + pick.choice.item.id);
            }
        });
    }

    private boolean musicPickCurrent(String profile, String mode, MusicPick pick) {
        return ModePrefs.musicWindow(this, profile, mode, System.currentTimeMillis()).matches(pick.window);
    }

    private static final long MUSIC_PREVIEW_LIMIT_MS = 10_000;
    private long musicPreviewDeadline;
    private int musicLookupSerial;
    private boolean musicPreviewTimedOut;
    private final Runnable musicPreviewTimer = new Runnable() {
        @Override public void run() {
            if (musicPreviewDeadline == 0) return;
            long now = islandNow(), remaining = musicPreviewDeadline - now;
            boolean manual = musicFullscreenRequest >= 0;
            if (remaining <= 0) {
                finishMusicLookup();
                musicPreviewTimedOut = true;
                if (manual && resumed && !fullscreen) showMusicLookupUnavailable();
                android.util.Log.i("HomeLauncher", "music preview: lookup timed out at 10s");
                return;
            }
            if (manual) {
                long seconds = (remaining + 999) / 1_000;
                island.put(Island.briefAlert("music-fullscreen-loading", new Glyph(Glyph.PLAY, null),
                        "Finding a playable track… · " + seconds + "s", now, remaining));
                islandTick.run();
            }
            h.postAtTime(this, Math.min(musicPreviewDeadline, now + 1_000));
        }
    };

    private void finishMusicLookup() {
        musicPreviewDeadline = 0;
        ++musicLookupSerial;
        checkingMusicPreview = musicFullscreenRequest = -1;
        h.removeCallbacks(musicPreviewTimer);
        island.remove("music-fullscreen-loading");
    }

    private void showMusicLookupUnavailable() {
        island.put(Island.briefAlert("music-unavailable", new Glyph(Glyph.INFO, null),
                "No playable track ready", islandNow(), 2_500));
        islandTick.run();
    }

    private void checkMusicPreview(boolean enterFull) {
        if (musicPreviewTimedOut && !enterFull) return;
        if (enterFull) musicPreviewTimedOut = false;
        final int token = showToken;
        final long lookupStart = islandNow();
        if (musicPreviewDeadline == 0) musicPreviewDeadline = lookupStart + MUSIC_PREVIEW_LIMIT_MS;
        if (enterFull && musicFullscreenRequest != token) {
            musicFullscreenRequest = token;
            h.removeCallbacks(musicPreviewTimer);
            musicPreviewTimer.run();
        } else if (musicFullscreenRequest < 0 && checkingMusicPreview != token) {
            h.removeCallbacks(musicPreviewTimer);
            h.postAtTime(musicPreviewTimer, musicPreviewDeadline);
        }
        if (musicPreviewTimedOut || checkingMusicPreview == token) return;
        checkingMusicPreview = token;
        final int lookup = ++musicLookupSerial;
        final List<ShelfItem> pool = new ArrayList<>(items);
        final String tile = currentPkg, profile = AppPrefs.currentId(this), mode = activeMode(profile);
        final boolean personalized = forYou();
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                MusicPick cached = reservedMusicPreview(feed, profile, mode, personalized);
                if (cached == null) {
                    AppPrefs.MusicLyrics lyrics = AppPrefs.musicLyrics(HomeActivity.this, profile);
                    boolean preferExplicit = AppPrefs.preferExplicitUpload(profile,
                            ModePrefs.channel(HomeActivity.this, profile, mode), lyrics);
                    List<ShelfItem> ready = new ArrayList<>();
                    for (ShelfItem item : pool) {
                        if (!musicItem(item) || !MusicVideoSearch.ready(item, false)) continue;
                        if (lyrics == AppPrefs.MusicLyrics.EXPLICIT_ONLY && !MusicVideoSearch.explicitUpload(item)
                                || preferExplicit && !item.musicVersionChecked && !MusicVideoSearch.explicitUpload(item)) continue;
                        ready.add(item);
                    }
                    if (!ready.isEmpty()) cached = chooseMusic(feed, ready, profile, mode, personalized);
                }
                final MusicPick reserved = cached;
                final MusicPick pick = reserved != null ? reserved : chooseMusic(feed, pool, profile, mode, personalized);
                final java.util.Set<String> excluded = feed.dislikedVideos();
                h.post(new Runnable() { @Override public void run() {
                    if (lookup != musicLookupSerial || islandNow() >= musicPreviewDeadline
                            || checkingMusicPreview != token || showToken != token || !tile.equals(currentPkg)
                            || !currentScope(profile, mode)) return;
                    ShelfItem selected = pick == null ? null : pick.item;
                    if (reserved != null) {
                        if (eligibleMusicVideo(selected, reserved, excluded)) {
                            android.util.Log.i("HomeLauncher", "song reserve: dock preview hit ms="
                                    + (android.os.SystemClock.uptimeMillis() - lookupStart));
                            finishMusicPreview(token, tile, profile, mode, reserved, selected);
                        } else {
                            if (selected.youtubeId != null)
                                unavailableMusic.put(selected.youtubeId, android.os.SystemClock.elapsedRealtime());
                            finishMusicPreview(token, tile, profile, mode, reserved, null);
                        }
                        return;
                    }
                    resolveMusicVideo(selected, pick, excluded, new MusicFeeds.VideoReady() {
                        @Override public void ready(ShelfItem video) {
                            if (lookup != musicLookupSerial || islandNow() >= musicPreviewDeadline) return;
                            if (checkingMusicPreview == token)
                                android.util.Log.i("HomeLauncher", "music preview: resolved=" + (video != null)
                                        + " ms=" + (android.os.SystemClock.uptimeMillis() - lookupStart));
                            finishMusicPreview(token, tile, profile, mode, pick, video);
                        }
                    });
                } });
            }
        });
    }

    private void finishMusicPreview(int token, String tile, String profile, String mode, MusicPick pick, ShelfItem video) {
        if (checkingMusicPreview != token) return;
        checkingMusicPreview = -1;
        boolean enterFull = musicFullscreenRequest == token;
        if (fullscreen || !resumed || pausedAt >= 0 || showToken != token || !tile.equals(currentPkg)
                || !currentScope(profile, mode)) return;
        if (pick == null && feeds.music.loading(profile, mode)) {
            final int lookup = musicLookupSerial;
            h.postDelayed(new Runnable() { @Override public void run() {
                if (lookup == musicLookupSerial && showToken == token && currentScope(profile, mode))
                    checkMusicPreview(enterFull);
            } }, 400);
            return;
        }
        if (pick == null) {
            finishMusicLookup();
            musicPreviewTimedOut = true;
            feeds.music.requestIfLow(this, feeds, profile, mode);
            if (enterFull) showMusicLookupUnavailable();
            return;
        }
        if (!musicPickCurrent(profile, mode, pick)) {
            checkMusicPreview(enterFull);
            return;
        }
        if (video == null) {
            checkMusicPreview(enterFull);
            return;
        }
        ShelfItem previous = current();
        ShelfItem chosen = installMusicVideo(pick.item, video);
        int found = items.indexOf(chosen);
        if (found < 0 && chosen != null && pick.item == video) {
            List<ShelfItem> updated = new ArrayList<>(items);
            for (int i = 0; i < updated.size(); i++) {
                if (!feedId(chosen).equals(feedId(updated.get(i)))) continue;
                updated.set(i, chosen);
                found = i;
                break;
            }
            if (found < 0) {
                if (updated.size() >= Feeds.MAX_LINKS) updated.remove(updated.size() - 1);
                found = updated.size();
                updated.add(chosen);
            }
            items = updated;
            ++poolGeneration;
        }
        if (found < 0) {
            checkMusicPreview(enterFull);
            return;
        }
        finishMusicLookup();
        musicPlanAt = System.currentTimeMillis();
        promoteMusic(profile, mode, pick);
        if (chosen != previous) {
            index = found;
            tileState.put(tile, new long[]{index, System.currentTimeMillis()});
            approvedMusicPreview = token + 1;
            approvedMusicItem = chosen;
            showCurrent();
        } else {
            approvedMusicPreview = token;
            approvedMusicItem = chosen;
            if (!enterFull) startCurrentPreview();
        }
        if (enterFull) enterFullscreen();
    }

    private final SongVideo.LiveCadence musicLiveCadence = new SongVideo.LiveCadence();
    private final android.util.LruCache<String, Long> unavailableMusic = new android.util.LruCache<>(Feeds.MAX_LINKS);
    private String musicLiveScope, approvedLiveUpload;

    private boolean musicUnavailable(ShelfItem item) {
        Long since = item.youtubeId == null ? null : unavailableMusic.get(item.youtubeId);
        return since != null && android.os.SystemClock.elapsedRealtime() - since < Backoff.BASE_MS;
    }

    private boolean musicPlaybackAllowed(ShelfItem item, boolean liveDue) {
        String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        ModeTastes tastes = ModePrefs.tastes(this, profile, mode);
        return musicLyricsAllowed(item)
                && musicArtistAllowed(item, tastes)
                && MusicVideoSearch.allowed(item, MusicFeeds.mixDiscoveryEnabled(mode, tastes)
                        || partyDjAllowed(item, profile, mode))
                && MusicVideoSearch.ready(item, liveDue && item.youtubeId != null
                        && item.youtubeId.equals(approvedLiveUpload));
    }

    private boolean musicLyricsAllowed(ShelfItem item) {
        String profile = AppPrefs.currentId(this);
        AppPrefs.MusicLyrics lyrics = AppPrefs.musicLyrics(this, profile);
        return lyrics != AppPrefs.MusicLyrics.EXPLICIT_ONLY ? musicLyricsAllowed(item, lyrics)
                : !item.mix() && MusicVideoSearch.explicitUpload(item);
    }

    private static boolean musicLyricsAllowed(ShelfItem item, AppPrefs.MusicLyrics lyrics) {
        if (lyrics == AppPrefs.MusicLyrics.EXPLICIT_ONLY)
            return !item.mix() && (item.musicExplicit || MusicVideoSearch.explicitUpload(item));
        return lyrics != AppPrefs.MusicLyrics.CLEAN || !item.mix() && !item.musicExplicit
                && !MusicGenre.explicit(item.title) && !MusicGenre.explicit(item.musicUploadTitle);
    }

    private boolean musicArtistAllowed(ShelfItem item, ModeTastes tastes) {
        if (MusicFeeds.vibeOnly(item, tastes)) return false;
        if (item.mix() && item.mixTracklist != null) for (MixTracklist.Track track : item.mixTracklist.tracks) {
            VibeSeed seed = tastes.song(track.recordingKey, null);
            if (seed != null && seed.play != VibeSeed.Play.NORMAL) return false;
        }
        boolean shared = item.musicSharedFrom != null;
        if (!item.music() || tastes.avoidArtists.isEmpty() && (!shared || tastes.shareExclude.isEmpty())) return true;
        long artistId = MusicFeeds.deezerArtist(this, item);
        return !MusicFeeds.avoided(item, new SharedLikes.Artists(tastes.avoidArtists), artistId)
                && (!shared || !MusicFeeds.avoided(item, new SharedLikes.Artists(tastes.shareExclude), artistId));
    }

    private void resolveMusicVideo(final ShelfItem item, final MusicPick pick, final java.util.Set<String> excluded,
                                   final MusicFeeds.VideoReady ready) {
        if (!musicItem(item)) {
            ready.ready(item);
            return;
        }
        String profile = AppPrefs.currentId(this);
        String mode = activeMode(profile);
        String scope = ModeTastes.scope(profile, mode);
        AppPrefs.MusicLyrics lyrics = AppPrefs.musicLyrics(this, profile);
        final boolean explicitOnly = lyrics == AppPrefs.MusicLyrics.EXPLICIT_ONLY;
        final boolean preferExplicit = AppPrefs.preferExplicitUpload(profile, ModePrefs.channel(this, profile, mode), lyrics);
        if (!scope.equals(musicLiveScope)) {
            musicLiveScope = scope;
            approvedLiveUpload = null;
            musicLiveCadence.reset();
            unavailableMusic.evictAll();
        }
        final boolean liveDue = fullscreen && musicLiveCadence.due() && pick != null && pick.liveEligible
                && !MusicVideoSearch.live(current());
        List<ShelfItem> pool = items == null ? Collections.<ShelfItem>emptyList() : new ArrayList<>(items);
        final MusicFeeds.VideoReady accept = new MusicFeeds.VideoReady() {
            @Override public void ready(ShelfItem video) {
                if (liveDue && scope.equals(musicLiveScope) && MusicVideoSearch.live(video))
                    approvedLiveUpload = video.youtubeId;
                if (!eligibleMusicVideo(video, pick, excluded)) {
                    video = eligibleMusicVideo(item, pick, excluded) ? item : null;
                }
                if (video == null && item.youtubeId != null && scope.equals(musicLiveScope))
                    unavailableMusic.put(item.youtubeId, android.os.SystemClock.elapsedRealtime());
                if (video != null && !video.mix())
                    video.checkMusicVersion(preferExplicit);
                ready.ready(video);
            }
        };
        final VibeSeed seed = MusicFeeds.seed(item, ModePrefs.tastes(this, profile, mode));
        if (seed != null && seed.play == VibeSeed.Play.NEVER) {
            ready.ready(null);
            return;
        }
        if (preferExplicit && item.musicVersionChecked && eligibleMusicVideo(item, pick, excluded)) {
            accept.ready(item);
            return;
        }
        if (explicitOnly || preferExplicit) {
            feeds.music.resolveVideo(this, feeds.trending, item, pool, false, true,
                    new java.util.function.Predicate<ShelfItem>() {
                        @Override public boolean test(ShelfItem candidate) {
                            return MusicVideoSearch.explicitUpload(candidate)
                                    && musicMatchAllowed(candidate, pick, excluded);
                        }
                    }, new MusicFeeds.VideoReady() {
                        @Override public void ready(ShelfItem video) {
                            if (video != null || explicitOnly) accept.ready(video);
                            else resolveOrdinaryMusicVideo(item, pick, excluded, seed, pool, liveDue, accept);
                        }
                    });
            return;
        }
        resolveOrdinaryMusicVideo(item, pick, excluded, seed, pool, liveDue, accept);
    }

    private void resolveOrdinaryMusicVideo(final ShelfItem item, final MusicPick pick, final java.util.Set<String> excluded,
                                           VibeSeed seed, List<ShelfItem> pool, boolean liveDue,
                                           MusicFeeds.VideoReady accept) {
        if (!liveDue && seed != null && !seed.youtubeIds.isEmpty()) {
            if (seed.youtubeIds.iterator().next().equals(item.youtubeId)
                    && eligibleMusicVideo(item, pick, excluded)) accept.ready(item);
            else feeds.music.resolveSeedUpload(item, seed, null, excluded, new MusicFeeds.VideoReady() {
                @Override public void ready(ShelfItem video) {
                    if (eligibleMusicVideo(video, pick, excluded)) accept.ready(video);
                    else resolveOrdinaryMusicVideo(item, pick, excluded, null, pool, false, accept);
                }
            });
            return;
        }
        feeds.music.resolveVideo(this, feeds.trending, item, pool, liveDue, null, new MusicFeeds.VideoReady() {
            @Override public void ready(ShelfItem video) {
                if (video != null && !video.mix() && !(liveDue && MusicVideoSearch.live(video))
                        && !eligibleMusicVideo(video, pick, excluded)) {
                    feeds.music.resolveVideo(HomeActivity.this, feeds.trending, item, pool,
                            liveDue && musicLiveCadence.due(), new java.util.function.Predicate<ShelfItem>() {
                                @Override public boolean test(ShelfItem candidate) {
                                    return musicLyricsAllowed(candidate) && musicMatchAllowed(candidate, pick, excluded);
                                }
                            }, accept);
                } else accept.ready(video);
            }
        });
    }

    private boolean eligibleMusicVideo(ShelfItem video, MusicPick pick, java.util.Set<String> excluded) {
        return video != null && musicPlaybackAllowed(video, musicLiveCadence.due())
                && activeMusicVibeAllows(video) && musicMatchAllowed(video, pick, excluded);
    }

    private static boolean musicMatchAllowed(ShelfItem video, MusicPick pick, java.util.Set<String> excluded) {
        if (excluded.contains(video.youtubeId)) return false;
        boolean sacredTransition = pick != null && (pick.choice.item.song.genreFamily == MusicGenre.Family.SACRED
                || pick.previous != null && pick.previous.song != null
                    && pick.previous.song.genreFamily == MusicGenre.Family.SACRED);
        return !(pick != null && pick.choice.related && SongVideo.FAN.equals(video.musicVersion))
                && !(sacredTransition && (video.musicExplicit || MusicGenre.explicit(video.title)
                    || MusicGenre.explicit(video.musicUploadTitle)));
    }

    private ShelfItem installMusicVideo(ShelfItem original, ShelfItem resolved) {
        if (resolved == null || resolved == original || items == null) return resolved;
        if (original == current() && backdrop.previewing()) return original;
        int at = items.indexOf(original);
        if (at < 0) return original;
        List<ShelfItem> updated = new ArrayList<>(items);
        for (int i = 0; i < updated.size(); i++) {
            if (i == at || !feedId(updated.get(i)).equals(feedId(resolved))) continue;
            if (i == index) return original == current() ? original : null;
            updated.set(i, resolved);
            items = updated;
            return resolved;
        }
        updated.set(at, resolved);
        items = updated;
        return resolved;
    }

    private DayPart rankingMood(String profile, String mode, long now, boolean music) {
        ModeTastes tastes = ModePrefs.tastes(this, profile, mode);
        return music ? ModePrefs.musicMood(this, profile, mode, tastes, now)
                : ModePrefs.mood(this, profile, mode, tastes, now);
    }

    /** Reuse a checked upload on dock entry. Keep the saved reserve intact until playback uses it. */
    private MusicPick reservedMusicPreview(final ForYou feed, final String profile, final String mode,
                                           final boolean personalized) {
        SongReserve reserve = SongReservePrefs.load(this, ModeTastes.scope(profile, mode));
        if (reserve.size() == 0) return null;
        final long now = System.currentTimeMillis();
        final MusicSequence.Window window = ModePrefs.musicWindow(this, profile, mode, now);
        final MusicSequence.Channel channel = ModePrefs.channel(this, profile, mode);
        final AppPrefs.MusicLyrics lyrics = AppPrefs.musicLyrics(this, profile);
        final boolean preferExplicit = AppPrefs.preferExplicitUpload(profile, channel, lyrics);
        final ModeTastes tastes = ModePrefs.tastes(this, profile, mode);
        final DayPart mood = rankingMood(profile, mode, now, true);
        final ShelfItem[] found = new ShelfItem[1];
        final SongReserve.Entry[] firstEligible = new SongReserve.Entry[1];
        final ShelfItem[] firstSong = new ShelfItem[1];
        SongReserve.Entry entry = reserve.next(now, mood.name(), new SongReserve.Check() {
            @Override public boolean ok(SongReserve.Entry candidate) {
                if (personalized && feed.full.musicPlanOutdated(candidate.at, now)) return false;
                ShelfItem song = reserveSong(candidate);
                if (!stationAllows(song, channel, window.target)
                        || lyrics == AppPrefs.MusicLyrics.EXPLICIT_ONLY && !MusicVideoSearch.explicitUpload(song)
                        || preferExplicit && !song.musicVersionChecked && !MusicVideoSearch.explicitUpload(song)
                        || !MusicVideoSearch.ready(song, false)
                        || !reserveAllowed(feed, candidate, song, "", Collections.<String>emptySet(), tastes, null,
                                MusicRules.PACKAGE, mood, now)) return false;
                if (firstEligible[0] == null) {
                    firstEligible[0] = candidate;
                    firstSong[0] = song;
                }
                if (personalized && !feed.full.unseen(rotationFeatures(song, MusicRules.PACKAGE, mood), null, now))
                    return false;
                found[0] = song;
                return true;
            }
        });
        if (entry == null) entry = firstEligible[0];
        if (entry == null) return null;
        ShelfItem item = found[0] == null ? firstSong[0] : found[0];
        return new MusicPick(item, new FullRotation.Choice(rotationFeatures(item, MusicRules.PACKAGE, mood),
                1, FullRotation.Relaxed.NONE, entry.temperature), null, window);
    }

    private MusicPick chooseMusic(ForYou feed, List<ShelfItem> pool, String profile, String mode, boolean personalized) {
        long now = System.currentTimeMillis();
        MusicSequence.Window window = ModePrefs.musicWindow(this, profile, mode, now);
        List<ForYou.Item> candidates = new ArrayList<>();
        java.util.Map<ForYou.Item, ShelfItem> songs = new java.util.HashMap<>();
        DayPart mood = rankingMood(profile, mode, now, true);
        ModeTastes tastes = ModePrefs.tastes(this, profile, mode);
        MusicSequence.Channel channel = ModePrefs.channel(this, profile, mode);
        for (ShelfItem item : pool) if (stationAllows(item, channel, window.target) && hasPreview(item) && !musicUnavailable(item)
                && musicArtistAllowed(item, tastes)) {
            ForYou.Item entry = rotationFeatures(item, MusicRules.PACKAGE, mood);
            candidates.add(entry);
            songs.put(entry, item);
        }
        List<ForYou.Item> freshReady = new ArrayList<>();
        if (personalized) {
            final AppPrefs.MusicLyrics lyrics = AppPrefs.musicLyrics(this, profile);
            final boolean preferExplicit = AppPrefs.preferExplicitUpload(profile, channel, lyrics);
            for (ForYou.Item candidate : candidates) {
                ShelfItem song = songs.get(candidate);
                if (MusicVideoSearch.ready(song, false)
                        && (!preferExplicit || song.musicVersionChecked || MusicVideoSearch.explicitUpload(song))
                        && feed.full.unseen(candidate, null, now)) freshReady.add(candidate);
            }
        }
        FullRotation.Choice choice = freshReady.isEmpty() ? null
                : pickMusic(feed, freshReady, null, now, personalized, profile, mode, window);
        if (choice == null || choice.item == null)
            choice = pickMusic(feed, candidates, null, now, personalized, profile, mode, window);
        if (choice.item == null) {
            choice = feed.full.replayMusic(candidates, null, now, window, ModeTastes.scope(profile, mode),
                    AppPrefs.musicSalt(this));
        }
        if (choice.item == null) {
            // Exhausted rotation shouldn't make the dock silent if the mode still has a playable recording.
            ForYou.Item ready = null;
            long oldest = Long.MAX_VALUE;
            for (ForYou.Item candidate : candidates) {
                ShelfItem song = songs.get(candidate);
                if (feed.vote(candidate.id) < 0 || !feed.full.songAllowed(candidate, now)
                        || song.mix() || !MusicVideoSearch.ready(song, false)) continue;
                ForYou.Seen seen = feed.history.get(candidate.id);
                long last = seen == null ? 0 : seen.lastFull;
                if (ready == null || last < oldest) {
                    oldest = last;
                    ready = candidate;
                }
            }
            if (ready != null) choice = new FullRotation.Choice(ready, 1, FullRotation.Relaxed.NONE, .7);
        }
        return choice.item == null ? null : new MusicPick(songs.get(choice.item), choice, null, window);
    }

    private void advancePreview() { advancePreview(null); }

    private void advancePreview(ForYou.Signal skip) {
        if (MusicRules.PACKAGE.equals(currentPkg) && current() != null) {
            long now = System.currentTimeMillis();
            String profile = AppPrefs.currentId(this);
            if (!ModePrefs.musicWindow(this, profile, activeMode(profile), now).matches(plannedMusicWindow)) {
                musicPlanAt = now;
                planNext();
            }
        }
        ShelfItem next = upcomingItem();
        if (next == null && ranking) {
            advanceWhenRanked = true;
            if (skip != null) pendingSkip = skip;
            return;
        }
        if (next == null && (forYou() && !Feeds.PREVIEW_OFF.equals(feeds.previewMode())
                || YouTubeTileRules.PACKAGE.equals(currentPkg) || MusicRules.PACKAGE.equals(currentPkg) || !ViewingModes.DEFAULT.equals(activeMode(AppPrefs.currentId(this))))) {
            return;
        }
        if (items == null || items.size() < 2) return;
        if (skip != null && pausedAt < 0) feedSignal(skip, 1);
        if (forYou() && current() != null) {
            previewHistory.addLast(feedId(current()));
            while (previewHistory.size() > 30) previewHistory.removeFirst();
        }
        if (plannedMusic != null && next != null) {
            String profile = AppPrefs.currentId(this);
            promoteMusic(profile, activeMode(profile), plannedMusic);
        }
        index = next == null ? pickNext() : items.indexOf(next);
        approveExplicitMusicPreview();
        musicAdvanced();
        tileState.put(currentPkg, new long[]{index, System.currentTimeMillis()});
        showCurrent();
    }

    private void musicAdvanced() {
        if (!MusicRules.PACKAGE.equals(currentPkg)) return;
        String profile = AppPrefs.currentId(this);
        feeds.music.advanced(this, feeds, profile, activeMode(profile));
    }

    private void previousPreview() {
        if (!forYou()) {
            index = (index + items.size() - 1) % items.size();
            approveExplicitMusicPreview();
            showCurrent();
            return;
        }
        while (!previewHistory.isEmpty()) {
            String id = previewHistory.removeLast();
            for (int i = 0; i < items.size(); i++) {
                if (i == index || !id.equals(feedId(items.get(i)))) continue;
                index = i;
                approveExplicitMusicPreview();
                showCurrent();
                return;
            }
        }
    }

    private void approveExplicitMusicPreview() {
        if (!musicItem(current()) || !musicPlaybackAllowed(current(), musicLiveCadence.due())) return;
        approvedMusicPreview = showToken + 1;
        approvedMusicItem = current();
    }

    private void feedSignal(final ForYou.Signal signal, final double fraction) {
        if (watchedItem == null) return;
        recordSignal(watchedItem, watchedTile, signal, fraction);
    }

    private void recordSignal(final ShelfItem item, final String tile, final ForYou.Signal signal,
                              final double fraction) {
        if (item == null) return;
        final String profile = item.music() || islandProfile == null ? AppPrefs.currentId(this) : islandProfile;
        final String mode = activeMode(profile);
        final boolean rotation = tile != null && (signal == ForYou.Signal.IMPRESSION || signal == ForYou.Signal.HOME_SKIP);
        final boolean rank = forYou();
        final String show = KindGlyph.TV.equals(item.kind()) ? item.title : null;
        if (!rotation && !rank && (show == null || !AppPrefs.p(this).getBoolean(IslandInfo.EPISODES, false)
                || signal != ForYou.Signal.OPEN && signal != ForYou.Signal.FULLSCREEN && signal != ForYou.Signal.FULL_PLAYING)) return;
        final long now = System.currentTimeMillis();
        final int token = showToken;
        ForYouStore.submit(this, profile, mode, rank || show != null || rotation && item.music(), new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                if (rotation) {
                    String scope = ModeTastes.scope(profile, mode);
                    DailyRotation day = rotation(HomeActivity.this, scope, tile);
                    if (item.music()) {
                        ForYou.Item song = rotationFeatures(item, tile, DayPart.NEUTRAL);
                        if (signal == ForYou.Signal.IMPRESSION) {
                            beginMusic(feed, profile, mode, MusicSequence.day(now), now);
                            day.musicSeen(item.youtubeId, now);
                            feed.full.songShown(song, now);
                            feed.full.rareStarted(song, now);
                            feed.full.songStarted(song);
                            feed.full.musicHeard(song, ModePrefs.musicWindow(HomeActivity.this, profile, mode, now));
                            final Discovery.Tag burst = feed.full.musicDiscoveryTag(song);
                            h.post(new Runnable() { @Override public void run() {
                                if (token != showToken || current() != item || !currentScope(profile, mode)) return;
                                if (!song.shared) feeds.music.followSong(HomeActivity.this, feeds, profile, mode, song);
                                if (!fullscreen && burst != null) discoveryExplanation = burst.explanation();
                            } });
                        } else if (!song.shared) feed.full.musicFeedback(song, now, false);
                    } else if (signal == ForYou.Signal.IMPRESSION) day.shown(feedId(item), now);
                    else day.skippedFast(feedId(item));
                    saveRotation(scope, tile, day);
                }
                if (item.musicSharedFrom != null) return;
                ForYou.Item entry = features(item, tile);
                if (rank) feed.record(entry, signal, fraction, now, show);
                else feed.recordShow(entry.id, signal, now, show);
            }
        });
    }

    private void sampleHomeWatch() {
        if (!homeSegment || !backdrop.hasPlaybackSampleSince(homeSampleSince)) return;
        long[] playback = backdrop.playback();
        if (playback == null) return;
        homeMusicLength = playback[1];
        watchLength = Math.min(90_000, playback[1]);
        long position = Math.min(watchLength, playback[0]);
        if (homePosition >= 0) homeWatched += Math.max(0, position - homePosition);
        homePosition = position;
        if (watchedItem != null && watchedItem.mix()) {
            MixTracklist.Track track = mixTrack(watchedItem, backdrop.fullPosition(), backdrop.fullDuration());
            if (track != homeMixTrack) {
                homeMixTrack = track;
                if (track != null) {
                    String profile = AppPrefs.currentId(this);
                    rememberMixTrack(profile, activeMode(profile), track.recordingKey);
                }
            }
        }
        qualifyDockSong();
        progressDockSong();
    }

    private void settleHomeWatch(boolean finished) {
        if (homeSegment) {
            sampleHomeWatch();
            if (finished && watchLength > 0 && homePosition >= 0) homeWatched += Math.max(0, watchLength - homePosition);
            qualifyDockSong();
            progressDockSong();
        }
        homeSegment = false;
        if (homeWatched > 0 && watchLength > 0)
            feedSignal(ForYou.Signal.HOME_WATCH, Math.min(1, homeWatched / (double) watchLength));
        homeWatched = 0;
    }

    private void qualifyDockSong() {
        if (dockSongQualified || homeWatched < 30_000 || !musicItem(watchedItem) || watchedItem.mix()
                || watchedItem.musicSharedFrom != null) return;
        dockSongQualified = true;
        final ShelfItem song = watchedItem;
        final String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        final long now = System.currentTimeMillis();
        ForYouStore.submit(this, profile, mode, true, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                feed.full.songPlayed(rotationFeatures(song, MusicRules.PACKAGE, DayPart.NEUTRAL), now);
            }
        });
    }

    private void progressDockSong() {
        if (dockSongProgressSent || !musicItem(watchedItem) || watchedItem.mix() || watchedItem != current()
                || homeMusicLength <= 0 || homeWatched < (watchedItem.musicSharedFrom == null ? .7 : .9) * homeMusicLength) return;
        dockSongProgressSent = true;
        String profile = AppPrefs.currentId(this);
        queueMusicProgress(watchedItem, watchedTile, profile, activeMode(profile), homeWatched / (double) homeMusicLength);
    }

    private void queueMusicProgress(final ShelfItem item, final String tile, final String profile, final String mode,
                                    final double fraction) {
        final boolean observe = fullscreen && forYou();
        final long now = System.currentTimeMillis();
        ForYouStore.submit(this, profile, mode, true, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                ForYou.Item entry = rotationFeatures(item, tile, DayPart.NEUTRAL);
                if (entry.shared) {
                    feed.full.songPlayed(entry, now);
                    if (forYou()) rememberMusic(feed, item);
                    musicTasteChanged(profile, mode);
                }
                if (observe && !entry.shared) feed.full.sessionListen(entry, fraction, false, now);
                feed.full.musicProgress(entry, now, false, fraction);
            }
        });
        refreshMusicNext(item);
    }

    private void updateArtistScreenSaver(ShelfItem item) {
        if (!musicItem(item) || item.mix() || !videoShowing || !backdrop.playbackPaused()
                || !hasWindowFocus() || playerInfoSheet != null || listeningCursor >= 0) {
            if (artistScreenSaver != null) artistScreenSaver.reset();
            return;
        }
        if (artistScreenSaver == null) artistScreenSaver = new ArtistScreenSaver(root, h, feeds.trending);
        artistScreenSaver.update(item);
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && artistScreenSaver != null
                && artistScreenSaver.reset()) return true;
        return super.dispatchTouchEvent(event);
    }

    private void refreshAfterMusicIdle(boolean input) {
        ShelfItem item = current();
        if (!fullscreen || !musicItem(item) || !resumed || pausedAt >= 0 || !videoShowing) {
            pausedMusicRefresh.reset();
            return;
        }
        if (!pausedMusicRefresh.update(backdrop.playbackPaused(), input, android.os.SystemClock.elapsedRealtime())) return;
        if (nextTransition || dislikeAdvance != null || fullNextRecovery != null) return;
        final String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) { feed.full.endSession(); }
        });
        SongReservePrefs.save(this, ModeTastes.scope(profile, mode), new SongReserve());
        resetReserve(profile, mode, null);
        musicPlanAt = System.currentTimeMillis();
        prepareFullNext(item);
        requestRotationRefill(profile, mode, true, feeds.sourceFor(currentPkg));
        android.util.Log.i("HomeLauncher", "music: refreshed Up Next after a long idle pause");
    }

    private void refreshMusicNext(ShelfItem item) {
        if (current() != item || !resumed || pausedAt >= 0) return;
        musicPlanAt = System.currentTimeMillis();
        if (!fullscreen) {
            boolean advance = advanceWhenRanked;
            ForYou.Signal skip = pendingSkip;
            planNext();
            if (ranking) {
                advanceWhenRanked = advance;
                pendingSkip = skip;
            }
        } else if (!nextCancelled && !nextTransition && fullNextRecovery == null && dislikeAdvance == null) {
            Runnable ready = fullNextReady;
            prepareFullNext(item);
            if (fullNextRanking) fullNextReady = ready;
        }
    }

    private ShelfItem current() {
        return items == null || items.isEmpty() ? null : items.get(Math.min(index, items.size() - 1));
    }

    private void showCurrent() {
        showCurrent(false, null);
    }

    private void showCurrent(boolean fullNextPlayback, Bitmap nextStill) {
        showCurrent(fullNextPlayback, nextStill, null);
    }

    private void showCurrent(boolean fullNextPlayback, Bitmap nextStill, Discovery.Tag discovery) {
        showCurrent(fullNextPlayback, nextStill, discovery, 0);
    }

    private void showCurrent(final boolean fullNextPlayback, Bitmap nextStill, Discovery.Tag discovery,
                             long recommendedAt) {
        pausedMusicRefresh.reset();
        currentShownAt = islandNow();                    // Up Next must never fire on a video that only just began
        musicPlanAt = System.currentTimeMillis();
        if (lowPower || swipeSettle.pending()) return;
        closeMusicQueue();
        closeLikedSongs();
        clearManualNextStatus();
        island.remove("music-fullscreen-loading");
        cancelMusicInfoWarmup();
        fullBack.cancelReturn();
        if (fullNextPlayback && cardHandoff) {
            cardItem = homeCardNext = null;
            homeCardNextImage = homeCardThumb = null;
            homeCardAdvancing = false;
            cardFocus.reset();
            cardPoster = null;
            cardPosterUrl = null;
            if (!fullscreen) nextDeadline = nextCountdownMs = 0;
        } else {
            clearTrailerCard();
        }
        if (fullAttempt != null && fullAttempt.item != current())
            settleFull(FullPlayback.Reason.EXIT, null, false);
        cancelDislikeAdvance();
        fullItemStarted = false;
        dislikeEndedNaturally = false;
        fullVote = 0;
        if (playerInfoSheet != null) removePlayerInfo(playerInfoSheet);
        playerFocus.leave();
        h.removeCallbacks(rotate);
        h.removeCallbacks(startPreview);
        resetPreviewFailure();
        final int my = ++showToken;
        final ShelfItem it = current();
        prepareCardPoster(it, null);
        settleHomeWatch(false);
        if (!fullNextPlayback) {
            if (fullscreen && backdrop.fullYouTubeActive()) backdrop.keepYouTubeForReplacement();
            else backdrop.stopPreview("item changed");
            if (fullscreen) prepareFullNext(it);
        }
        previewState = PillSlotState.Preview.INACTIVE;
        resetPillPlayback();
        fullDiscoveryTag = discovery;
        fullRecommendedAt = recommendedAt;
        pillTime();
        watchedItem = null;
        pillFocusAt = islandNow();
        h.removeCallbacks(pillArrival);
        preparePill(it, null);
        planNext();
        artworkPending = it != null;
        if (it == null) {
            if (!feeds.cacheReady() && dockPkgs.contains(currentPkg) && !Feeds.NONE.equals(feeds.sourceFor(currentPkg))) return;
            finishDockLoading();
            // Settings (or any tile set to Nothing) sits on plain black; other apps get a glow of their colours.
            if (currentPkg.equals(AppPrefs.SETTINGS_TILE) || Feeds.NONE.equals(feeds.sourceFor(currentPkg))) showPillArtwork(null, null);
            else showAmbient(currentPkg, my);
            showTitle(null);
            com.homeswitch.motion.Motion.propertyAnimator(hint).withLayer().alpha(0f).setDuration(200).start();
            return;
        }
        if (!fullscreen) remindHint();
        final long delay = it.music() || Feeds.PREVIEW_ALWAYS.equals(feeds.previewMode()) ? 600 : PREVIEW_DELAY_MS;
        final boolean willPreview = previewsEnabled && !Feeds.PREVIEW_OFF.equals(feeds.previewMode()) && (it.previewUrl != null || it.youtubeId != null);
        if (willPreview && !crashSafeMode) {
            previewState = PillSlotState.Preview.OPENING;
            h.postAtTime(pillArrival, pillFocusAt + PillTimeline.ARRIVAL_MS);
        }
        else avatarRing.hideLoading();
        String fallback = it.youtubeId != null && it.imageUrl != null && it.imageUrl.contains("maxresdefault")
                ? "https://i.ytimg.com/vi/" + it.youtubeId + "/hqdefault.jpg" : null;
        if (fullNextPlayback) {
            backdrop.restoreImage(nextStill, it.imageUrl);
            artworkPending = false;
            previewAfterArtwork = false;
            startCurrentPreview(true);
            if (fullscreen) prepareFullNext(it, cardHandoff);
        }
        if (fullscreen) loadFullVote();
        else if (fullNextPlayback) islandTick.run();
        final boolean musicPreviewScheduled = !fullscreen && it.music() && willPreview;
        if (musicPreviewScheduled) h.postDelayed(startPreview,
                approvedMusicPreview == my && approvedMusicItem == it ? 0 : delay);
        Images.get(this).loadStill(it.imageUrl, fallback, new Images.StillCallback() {
            @Override public void onLoaded(Bitmap b, String source) {
                if (!resumed || my != showToken) return;
                finishDockLoading();
                if (b != null) it.imageUrl = source;
                artworkPending = false;
                if (b != null) showPillArtwork(b, it);
                else if (backdrop.still() == null) showAmbient(currentPkg, my);
                if (b != null) Images.get(HomeActivity.this).rememberBackdrop(it.imageUrl);
                lastShown = it.imageUrl;
                showTitle(it);
                if (!fullNextPlayback) {
                    if (previewAfterArtwork || fullscreen) {
                        previewAfterArtwork = false;
                        h.post(startPreview);
                    } else if (willPreview && previewsEnabled && !musicPreviewScheduled) h.postDelayed(startPreview, delay);
                }
                scheduleRotation();
            }
        });
    }

    private void showPillArtwork(Bitmap bitmap, ShelfItem item) {
        if (backdrop.previewing()) {
            if (!videoShowing && item != null && item == current()) backdrop.restoreImage(bitmap, item.imageUrl);
            return;
        }
        backdrop.showImage(bitmap, item == null ? null : item.imageUrl);
        previewState = hasTilePreview() && !crashSafeMode
                ? PillSlotState.Preview.OPENING : PillSlotState.Preview.INACTIVE;
        if (item == null) pillTime();
        else updateLoadingPill();
    }

    private boolean videoShowing;
    private AvatarRing avatarRing;
    private MorphText clockText, genreText;
    private String genre;
    private int cachedRuntime, pillYearHint;


    private static final class PillInfo {
        final String genre;
        final int minutes;
        final Credits.Details credits;
        final RatingValues ratings;
        final long revision;

        PillInfo(String genre, int minutes, Credits.Details credits, RatingValues ratings, long revision) {
            this.revision = revision;
            this.genre = genre;
            this.minutes = minutes;
            this.credits = credits;
            this.ratings = ratings;
        }
    }

    private PillInfo resolvePillInfo(ShelfItem item) {
        long revision = feeds.trending.ratingsRevision();
        Credits.Details credits = Credits.lookup(this, item);
        String genre = Genres.lookup(this, item, credits);
        int minutes = credits.minutes > 0 ? credits.minutes : Genres.cachedRuntime(this, item);
        return new PillInfo(genre, minutes, credits, Ratings.from(credits, revision), revision);
    }

    private boolean freshPillInfo(PillInfo info, ShelfItem item) {
        if (info == null) return false;
        if (!Genres.film(item)) return true;
        long ttl = info.credits.retry ? 60 * 60_000L : Credits.TTL;
        return info.revision == ratingsRevision && info.credits.checkedAt + ttl > System.currentTimeMillis();
    }

    private final android.util.LruCache<String, PillInfo> pillInfo = new android.util.LruCache<>(12);
    private final java.util.Set<String> pillAttempted = new java.util.HashSet<>();
    private ShelfItem pillCurrent, pillUpcoming;
    private String pillLoadingKey;
    private long ratingsRevision;

    private static String pillKey(ShelfItem it) {
        if (it == null) return null;
        String key = it.kind() + "|" + it.title + "|" + it.youtubeId;
        return it.youtubeId != null || !Genres.film(it) ? key : key + "|" + it.trailerYear + "|" + it.facts;
    }

    private void preparePill(ShelfItem it, ShelfItem next) {
        if (!java.util.Objects.equals(pillKey(it), pillKey(pillCurrent))) {
            pillAttempted.clear();
            if (pillLoadingKey != null) pillAttempted.add(pillLoadingKey);
            pillAttempted.addAll(trailerLoading);
            genre = null;
            cachedRuntime = 0;
            pillYearHint = it == null ? 0 : it.lookupYear(LookupTitle.parse(it.title));
            cast = null;
        }
        pillCurrent = it;
        pillUpcoming = next;
        applyPillInfo();
        loadPillInfo();
    }

    private void applyPillInfo() {
        if (pillCurrent == null) return;
        PillInfo info = pillInfo.get(pillKey(pillCurrent));
        if (info == null) return;
        genre = info.genre;
        cachedRuntime = info.minutes;
        cast = info.credits == null ? null : info.credits.people;
        if (info.credits != null) prepareCardPoster(pillCurrent, info.credits.poster);
        if (playerInfoSheet != null && playerInfoKey.equals(pillKey(pillCurrent)))
            updatePlayerInfo(playerInfoSheet, info);
        updateLoadingPill();
    }

    private final java.util.Set<String> trailerLoading = new java.util.HashSet<>();
    private final android.util.LruCache<String, MetadataConsensus.Result> trailerProgress = new android.util.LruCache<>(12);

    private void loadTrailerInfo(final ShelfItem item) {
        if (!filmTrailer(item) || trailerLoading.size() >= 2) return;
        final String key = pillKey(item);
        if (trailerLoading.contains(key) || !pillAttempted.add(key)) return;
        final PillInfo cached = pillInfo.get(key);
        if (freshPillInfo(cached, item)) return;
        trailerLoading.add(key);
        final int portraitSize = dp(26);
        Workers.TRAILERS.execute(new Runnable() {
            @Override public void run() {
                final long revision = feeds.trending.ratingsRevision();
                try {
                    final Credits.Details details = Credits.lookupTrailer(HomeActivity.this, item, new Credits.Progress() {
                        @Override public void update(MetadataConsensus.Result result) {
                            trailerProgress.put(key, result);
                        }
                    });
                    int minutes = details.minutes > 0 ? details.minutes : Genres.cachedRuntime(HomeActivity.this, item);
                    PillInfo info = new PillInfo(details.genre, minutes, details, Ratings.from(details, revision), revision);
                    pillInfo.put(key, info);
                    h.post(new Runnable() { @Override public void run() {
                        if (resumed && !isDestroyed() && (details.tmdbCollection > 0 || !details.creditedCreators.isEmpty()))
                            refreshFullDiscovery(item);
                    } });
                    for (Credits.Person person : details.people)
                        Images.get(HomeActivity.this).prefetchPortrait(person.photo, portraitSize);
                } finally {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            trailerProgress.remove(key);
                            trailerLoading.remove(key);
                            if (!resumed || isDestroyed()) return;
                            if (key.equals(pillKey(pillCurrent))) applyPillInfo();
                            if (fullscreen) {
                                if (key.equals(pillKey(fullNext))) updateNextSlot();
                                if (key.equals(pillKey(current()))) renderFullscreenPill(islandShown, false);
                            } else if (homeCardPill && showingNext() && key.equals(pillKey(homeCardNext))) {
                                showNextSlot(homeCardNext, homeCardThumb);
                            } else if (key.equals(pillKey(current())) && !swipeSettle.pending()) {
                                renderIsland(islandShown, islandExpanded);
                            }
                            loadPillInfo();
                        }
                    });
                }
            }
        });
    }

    private void loadPillInfo() {
        if (!resumed || lowPower) return;
        ShelfItem next = fullscreen && fullNext != null ? fullNext : homeCardNext != null ? homeCardNext : pillUpcoming;
        loadTrailerInfo(pillCurrent);
        loadTrailerInfo(next);
        if (pillLoadingKey != null) return;
        for (final ShelfItem it : new ShelfItem[]{pillCurrent, next}) {
            if (it == null || filmTrailer(it)) continue;
            final String key = pillKey(it);
            final boolean currentItem = it == pillCurrent;
            if (!pillAttempted.add(key)) continue;
            final PillInfo cached = pillInfo.get(key);
            final Images images = Images.get(this);
            final int size = dp(26);
            pillLoadingKey = key;
            final boolean fresh = freshPillInfo(cached, it);
            Runnable load = new Runnable() { @Override public void run() {
                try {
                    PillInfo info = fresh ? cached : resolvePillInfo(it);
                    pillInfo.put(key, info);
                    h.post(new Runnable() { @Override public void run() {
                        if (key.equals(pillKey(pillCurrent))) applyPillInfo();
                    } });
                    if (currentItem)
                        for (Credits.Person person : info.credits.people) images.prefetchPortrait(person.photo, size);
                } finally {
                    runOnUiThread(new Runnable() { @Override public void run() {
                        pillLoadingKey = null;
                        if (resumed && !isDestroyed()) {
                            applyPillInfo();
                            loadPillInfo();
                        }
                    } });
                }
            } };
            if (currentItem && Genres.film(it)) Workers.NETWORK.execute(load);
            else Workers.bulk(load);
            return;
        }
    }

    private LinearLayout castBox;
    private MorphText castRole, castName;
    private List<Credits.Person> cast;
    private final PillTimeline pillTimeline = new PillTimeline();
    private String discoveryExplanation;
    private Discovery.Tag fullDiscoveryTag;
    private long fullRecommendedAt;
    private long discoveryKeyAt;
    private final Discovery.ExplanationSlots explanationSlots = new Discovery.ExplanationSlots();
    private final TrailerPillCycle trailerPillCycle = new TrailerPillCycle(new java.util.Random());
    private long pillFocusAt, pillRevealedAt, pillRevealPosition = -1;
    private PillTimeline.State pillState;
    private final Runnable pillArrival = new Runnable() {
        @Override public void run() { updateLoadingPill(); }
    };

    private void resetPillPlayback() {
        pillTimeline.reset();
        discoveryExplanation = null;
        fullDiscoveryTag = null;
        fullRecommendedAt = 0;
        trailerPillCycle.reset();
        pillRevealPosition = -1;
        pillPlaybackStarted = false;
        if (avatarRing != null) avatarRing.setLive(false);
    }

    private PillTimeline.Data pillData(ShelfItem item) {
        String kind = item.kind();
        boolean youtube = item.youtubeCreator()
                || (item.channelId != null && item.youtubeId != null && !KindGlyph.MOVIE.equals(kind)
                        && !KindGlyph.TV.equals(kind));
        String extraLabel = item.youtubePillLabel();
        String label = Genres.kindLabel(pillKind(item));
        PillTimeline.Kind type = PillTimeline.Kind.OTHER;
        if ("clip".equals(kind) || "live".equals(kind)
                || item.openUri != null && (item.openUri.contains("youtube.com/clip/")
                        || item.openUri.contains("youtube.com/live/"))) {
            type = PillTimeline.Kind.CLIP;
            label = "live".equals(kind) || item.openUri != null && item.openUri.contains("youtube.com/live/")
                    ? "Live" : "Clip";
        } else if (youtube) {
            type = PillTimeline.Kind.CREATOR;
            label = "Video";
        } else if (KindGlyph.MOVIE.equals(kind) || KindGlyph.TV.equals(kind)) {
            type = PillTimeline.Kind.FILM;
        }

        List<PillTimeline.Person> people = new java.util.ArrayList<>();
        ReadyPerson channel = null;
        List<PillTimeline.Crew> crew = new java.util.ArrayList<>();
        String key = pillKey(item);
        boolean matching = key.equals(pillKey(pillCurrent));
        boolean showPeople = AppPrefs.p(this).getBoolean("island.cast", true);
        boolean showFacts = AppPrefs.p(this).getBoolean("island.facts", true);
        if (matching && cast != null) {
            for (Credits.Person person : cast) {
                if (person.name == null || person.name.isEmpty()) continue;
                if ("Channel".equals(person.role) && type != PillTimeline.Kind.FILM) {
                    channel = new ReadyPerson(person);
                } else if (showPeople && (type == PillTimeline.Kind.FILM && "Starring".equals(person.role)
                        || type == PillTimeline.Kind.CREATOR && "With".equals(person.role))) {
                    people.add(new ReadyPerson(person));
                } else if (showPeople && type == PillTimeline.Kind.FILM) {
                    String role = Credits.DIRECTOR.equals(person.role) ? "DIRECTOR"
                            : Credits.PRODUCER.equals(person.role) ? "PRODUCER" : "WRITER";
                    crew.add(new PillTimeline.Crew(new ReadyPerson(person), role));
                }
            }
        }
        String channelName = channel == null ? item.pillChannelName() : null;
        if (channelName != null && !channelName.isEmpty()) {
            Credits.Person person = new Credits.Person();
            person.name = channelName;
            channel = new ReadyPerson(person);
        }
        PillInfo info = pillInfo.get(key);
        RatingValues ratings = info == null ? null : info.ratings;
        if (ratings != null && !ratings.fresh(System.currentTimeMillis(), ratingsRevision)) ratings = null;
        int minutes = item.runtimeMinutes();
        if (minutes <= 0 && matching) minutes = cachedRuntime;
        boolean tv = KindGlyph.TV.equals(pillKind(item));
        Credits.Details credits = info == null ? null : info.credits;
        int year = credits == null ? 0 : credits.startYear;
        String yearText = null;
        if (showFacts && year > 0) {
            if (!tv) yearText = "Released " + year;
            else if (!credits.ended) yearText = "Since " + year;
            else if (credits.endYear >= year) yearText = year + "–" + credits.endYear;
        }
        if (year == 0 && type == PillTimeline.Kind.FILM) {
            year = matching ? pillYearHint : item.lookupYear(LookupTitle.parse(item.title));
        }
        String fullTitle = fullscreen && type == PillTimeline.Kind.FILM && item.title != null
                && !item.title.isEmpty() ? item.title : null;
        // "Movie · 2024": the year sits with the kind, before the genre takes over.
        if (type == PillTimeline.Kind.FILM && year > 0 && label != null && !label.isEmpty()) label = label + " · " + year;
        if (extraLabel != null) return new PillTimeline.Data(PillTimeline.Kind.OTHER, extraLabel, extraLabel,
                null, null, null, Collections.<PillTimeline.Person>emptyList(), 0);
        return new PillTimeline.Data(type, label, matching ? genre : null,
                showFacts && minutes > 0 ? ShelfItem.runtimeLabel(minutes) : null, showFacts ? ratings : null,
                type == PillTimeline.Kind.CLIP || showPeople ? channel : null, people, showFacts ? item.views : 0,
                fullTitle, crew, year, yearText);
    }

    private boolean pillPlaybackStarted;

    private void updateLoadingPill() {
        ShelfItem item = current();
        if (!resumed || lowPower || swipeSettle.pending() || pillPlaybackStarted || item == null || avatarRing == null) return;
        boolean loading = previewState == PillSlotState.Preview.OPENING || previewState == PillSlotState.Preview.LOADING
                || previewState == PillSlotState.Preview.IMMINENT;
        long sinceFocus = islandNow() - pillFocusAt;
        showPillState(pillTimeline.loading(pillData(item), sinceFocus, loading,
                avatarRing.displayedLoad(), previewState == PillSlotState.Preview.IMMINENT ? 3_000 : -1));
        if (loading) {
            h.removeCallbacks(pillArrival);
            long next = sinceFocus < PillTimeline.ARRIVAL_MS ? PillTimeline.ARRIVAL_MS : pillTimeline.labelUntil();
            if (next > sinceFocus) h.postAtTime(pillArrival, pillFocusAt + next);
        }
    }

    private void showPillState(PillTimeline.State state) {
        ShelfItem item = current();
        if (!fullscreen && musicItem(item) && !previewFailed)
            state = new PillTimeline.State(PillTimeline.Slot.TITLE, currentMusicHeading(item), null, null);
        if (state.same(pillState)) return;
        if (state.slot == PillTimeline.Slot.TIME) {
            pillTime();
            pillState = state;
        } else {
            pillState = state;
            if (state.slot == PillTimeline.Slot.PERSON) {
                ReadyPerson person = (ReadyPerson) state.person;
                if (islandContextId != null && renderedPerson != null
                        && renderedPerson.credit == person.credit) {
                    island.put(new Island.Activity(islandContextId, Island.Kind.CONTEXT, 0, renderedPerson,
                            state.text, state.value, null, islandNow(), Long.MAX_VALUE, 0));
                    islandTick.run();
                } else {
                    islandContext("person", person, state.text, state.value);
                }
            } else {
                islandContext("timeline", state, state.text, null);
            }
        }
    }

    private static String musicPillTitle(ShelfItem song) {
        if (song.mix()) return song.title;
        return song.songAndArtist() + (song.musicGenre == null ? "" : " · " + song.musicGenre)
                + (song.musicSharedFrom == null ? "" : " · " + song.musicChannelLabel());
    }

    private String currentMusicHeading(ShelfItem item) {
        long position = backdrop.fullPosition();
        if (item.mix() && pillPlaybackStarted) {
            MixTracklist.Track track = mixTrack(item, position, backdrop.fullDuration());
            if (track != null) return track.heading;
        }
        if (pillPlaybackStarted && SongVideo.channelPhase(position)) {
            if (item.musicVersion != null || item.musicSharedFrom != null) return item.musicChannelLabel();
        }
        return musicPillTitle(item);
    }

    private static final class ReadyPerson extends PillTimeline.Person {
        final Credits.Person credit;

        ReadyPerson(Credits.Person credit) {
            super(credit.name, credit.character);
            this.credit = credit;
        }
    }

    private ReadyPerson renderedPerson;

    private void renderPerson(ReadyPerson ready, String name, String role) {
        castRole.setText(role);
        castName.setTextAndSize(name, fitName(name));
        pillShow(castBox, true);
        if (renderedPerson != ready) {
            renderedPerson = ready;
            Bitmap photo = Images.get(this).portrait(ready.credit.photo);
            slotValue = photo == null ? new Avatar(ready.name, profileColor) : photo;
        }
        slotContext = PillSlotState.Context.CAST;
        slotDescription = ready.name;
    }

    private int castTextWidth() {
        return Math.max(1, Math.round(getResources().getDisplayMetrics().widthPixels * .42f) - pillMetrics.width(0));
    }

    private int pillTextWidth() {
        return Math.max(1, getResources().getDisplayMetrics().widthPixels - dp(87) - pillMetrics.width(0));
    }

    /**
     * Names always fit, whole: the pill may grow to about half the screen; if a name is longer
     * still, its type steps down (to 11sp at the least) rather than being cut off.
     */
    private float fitName(String name) {
        float maxW = castTextWidth();
        float sp = 13f;
        android.text.TextPaint tp = new android.text.TextPaint(castName.getPaint());
        tp.setTextScaleX(1f);
        while (sp > 11f) {
            tp.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics()));
            if (tp.measureText(name) <= maxW) break;
            sp -= 0.5f;
        }
        return sp;
    }

    private PillSlotState.Context slotContext = PillSlotState.Context.AMBIENT;
    private PillSlotState.Preview previewState = PillSlotState.Preview.INACTIVE;
    private Object slotValue;
    private String slotDescription;

    private boolean previewFailed, tvOffline;

    private final Runnable clearPreviewFailure = new Runnable() {
        @Override public void run() {
            if (pausedAt >= 0 || appsOrbit != null || swipeSettle.pending()) {
                h.postDelayed(this, 1_000);
                return;
            }
            resetPreviewFailure();
            previewState = PillSlotState.Preview.INACTIVE;
            pillTime();
            updatePillSlot();
            if (items != null && items.size() > 1) {
                h.removeCallbacks(rotate);
                if (fullscreen) {
                    if (fullNext == null) exitFullscreen();
                    else advanceFullNext(0, FullPlayback.Reason.ERROR, false);
                } else {
                    int previous = index;
                    advancePreview();
                    if (index == previous && !ranking && !forYou() && !MusicRules.PACKAGE.equals(currentPkg)
                            && ViewingModes.DEFAULT.equals(activeMode(AppPrefs.currentId(HomeActivity.this)))) {
                        index = (index + 1) % items.size();
                        tileState.put(currentPkg, new long[]{index, System.currentTimeMillis()});
                        showCurrent();
                    }
                }
            } else if (fullscreen) exitFullscreen();
        }
    };

    private boolean retrySeedUpload() {
        final ShelfItem failed = current();
        if (!musicItem(failed) || items == null) return false;
        final String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        VibeSeed seed = MusicFeeds.seed(failed, ModePrefs.tastes(this, profile, mode));
        if (seed == null || seed.play == VibeSeed.Play.NEVER || seed.uploadsAfter(failed.youtubeId).isEmpty()) return false;
        unavailableMusic.put(failed.youtubeId, android.os.SystemClock.elapsedRealtime());
        final boolean full = fullscreen;
        final int view = fullView, shown = showToken;
        feeds.music.resolveSeedUpload(failed, seed, failed.youtubeId, Collections.<String>emptySet(), new MusicFeeds.VideoReady() {
            @Override public void ready(ShelfItem backup) {
                if (!resumed || fullscreen != full || view != fullView || shown != showToken
                        || failed != current() || !currentScope(profile, mode)) return;
                if (backup == null || !musicPlaybackAllowed(backup, false) || !activeMusicVibeAllows(backup)) {
                    if (full) recoverFullNext(failed, failed, FullPlayback.Reason.ERROR, false);
                    else previewFailed(true);
                    return;
                }
                if (full) {
                    startSelectedPlayback(backup, currentPkg, items);
                } else {
                    items = new ArrayList<>(items);
                    items.set(index, backup);
                    approveExplicitMusicPreview();
                    showCurrent();
                }
            }
        });
        return true;
    }

    private void previewFailed(boolean terminal) {
        if (!resumed || !terminal) return;
        avatarRing.hideLoading();
        if (tvOffline || Net.offline()) return;
        previewFailed = true;
        h.removeCallbacks(rotate);
        updateLoadingPill();
        updatePillPaletteForFailure();
        if (fullscreen) renderFullscreenPill(islandShown, true);
        else updatePillSlot();
        h.postDelayed(clearPreviewFailure, 6_000);
    }

    private void resetPreviewFailure() {
        h.removeCallbacks(clearPreviewFailure);
        if (!previewFailed) return;
        previewFailed = false;
        updatePillPaletteForFailure();
        updatePillSlot();
    }

    private boolean hasTilePreview() {
        ShelfItem item = current();
        return item != null && previewsEnabled && !Feeds.PREVIEW_OFF.equals(feeds.previewMode())
                && (item.previewUrl != null || item.youtubeId != null);
    }

    private void updatePillSlot() {
        if (pillSlot == null || fullscreen && fullPillMode != ALERT) return;
        pillSlot.profile(profilePicture);
        PillSlotState.Content content = PillSlotState.content(slotContext, PillSlotState.Preview.INACTIVE, sleepActive);
        if (previewFailed && (slotContext == PillSlotState.Context.AMBIENT || slotContext == PillSlotState.Context.GENRE)
                && !sleepActive) {
            pillSlot.show(tvOffline ? PillSlotState.Content.PROFILE : PillSlotState.Content.DOTS, null, profileName);
            return;
        }
        if (!sleepActive && islandShown != null && islandShown.icon instanceof PillTimeline.State) {
            ShelfItem item = current();
            if (musicItem(item)) {
                MixTracklist.Track track = item.mix() && pillPlaybackStarted
                        ? mixTrack(item, backdrop.fullPosition(), backdrop.fullDuration()) : null;
                Bitmap photo = track == null ? musicPortrait(item, fullChannel()) : mixTrackPortrait(item, track);
                String label = track == null ? item.musicChannelLabel() : track.artist;
                if (photo == null) pillSlot.show(PillSlotState.Content.KIND, KindGlyph.VIDEO, label);
                else pillSlot.show(PillSlotState.Content.PERSON, photo, label);
                return;
            }
            PillTimeline.State state = (PillTimeline.State) islandShown.icon;
            if (showTimelineCircle(state, slotValue)) return;
            if (state.slot == PillTimeline.Slot.VIEWS) content = PillSlotState.Content.PROFILE;
        }
        switch (content) {
            case COUNTDOWN: pillSlot.show(content, null, sleepAvatar.getContentDescription()); break;
            case PROFILE: pillSlot.show(content, null, profileName); break;
            default: pillSlot.show(content, slotValue, slotDescription); break;
        }
    }

    private boolean showTimelineCircle(PillTimeline.State state, Object kind) {
        switch (state.slot) {
            case PLAY: pillSlot.show(PillSlotState.Content.DRAW_PLAY, Glyph.PLAY, state.text); return true;
            case TITLE: pillSlot.show(PillSlotState.Content.PROFILE, null, profileName); return true;
            case KIND: pillSlot.show(PillSlotState.Content.KIND, kind, state.text); return true;
            case PAUSE: pillSlot.show(PillSlotState.Content.PAUSE, Glyph.PAUSE, state.text); return true;
            case RUNTIME: pillSlot.show(PillSlotState.Content.LENGTH, state.value, state.text + " " + state.value); return true;
            case YEAR: pillSlot.show(PillSlotState.Content.LENGTH, state.value, state.text); return true;
            case CRITICS: pillSlot.show(PillSlotState.Content.TOMATOES, state.value, "Rotten Tomatoes " + state.value); return true;
            case SCORE: pillSlot.show(PillSlotState.Content.SCORE, state.value, state.text + " " + state.value); return true;
            default: return false;
        }
    }

    private void pillTime() {
        pillState = null;
        island.remove(islandContextId);
        islandContextId = null;
        islandTick.run();
    }

    /** While a trailer plays, the red ring shows how far through it is. */
    private boolean lengthLogged;
    private final Runnable playbackTick = new Runnable() {
        @Override public void run() {
            sampleHomeWatch();
            if (cardItem != null) return;
            ShelfItem playing = current();
            if (videoShowing && pillPlaybackStarted && playing != null && playing.mix() && !backdrop.playbackPaused())
                warmMusicDetails(playing);
            if (fullscreen) {
                if (!resumed || pausedAt >= 0) return;
                if (filmTrailer(current()) && !backdrop.reportsLive(current()) && backdrop.fullDuration() > 0)
                    backdrop.updateTrailerSound(backdrop.fullDuration() - backdrop.fullPosition());
                refreshAfterMusicIdle(false);
                updateArtistScreenSaver(playing);
                maybeShowFullNext();
                renderFullscreenPill(islandShown, false);
                updatePlaybackRing(updateLiveRing());
                if (fullPillMode == PLAYER && !previewFailed) {
                    if (!filmTrailer(current())) pillSlot.playback(renderedChannelPhoto, backdrop.playbackPaused());
                    updateFullProgress(false);
                    if (!musicPlayer(playing)) updatePlayerButtons();
                } else if (fullPillMode == PAUSED && !previewFailed) {
                    updateFullProgress(false);
                }
                h.postDelayed(this, 250);
                return;
            }
            boolean live = updateLiveRing();
            updatePlaybackRing(live);
            long[] p = live ? null : backdrop.playback();
            ShelfItem item = current();
            long now = islandNow();
            if (p != null) {
                if (backdrop.finishAtCutoff(p[0], p[2])) return;
                if (pillRevealPosition < 0) pillRevealPosition = p[0];
                if (item != null && !swipeSettle.pending()) {
                    showPillState(pillTimeline.playback(pillData(item), p[0] - pillRevealPosition, true,
                            p[2] - pillRevealPosition, p[1] - pillRevealPosition, false, now - pillFocusAt));
                }
                if (!lengthLogged) { lengthLogged = true; android.util.Log.i("HomeLauncher", "trailer length " + (p[1] / 1000) + " s"); }
            } else if (item != null && !swipeSettle.pending() && pillState != null
                    && pillState.slot == PillTimeline.Slot.PLAY) {
                showPillState(pillTimeline.intro(pillData(item), now - pillFocusAt));
            }
            if (resumed && videoShowing) {
                long toKind = pillRevealedAt + PillTimeline.REVEAL_PLAY_MS - now;
                h.postDelayed(this, toKind > 0 ? Math.min(250, toKind) : 250);
            }
        }
    };

    private int pillPrimary = Color.WHITE;
    private TextView[] pillLabels;
    private PillGlass pillGlass;
    private boolean pillLight;
    private final int[] pillBands = {GlassContrast.DARK, GlassContrast.DARK, GlassContrast.DARK};

    private final int[] displayedBands = {GlassContrast.DARK, GlassContrast.DARK, GlassContrast.DARK};
    private final int[] fromBands = new int[3];
    private int displayedAlpha, targetAlpha, fromAlpha;
    private int displayedVeil = GlassContrast.DARK, targetVeil = GlassContrast.DARK, fromVeil;
    private int displayedPlate = 0x991e1e21, targetPlate = displayedPlate, fromPlate;
    private int displayedInk = Color.WHITE, fromInk;
    private android.animation.ValueAnimator pillColor;

    private static int mixColor(int from, int to, float amount) {
        int alpha = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * amount);
        return (GlassContrast.blend(from, to, amount) & 0xffffff) | (alpha << 24);
    }

    private void colorPill(float fraction) {
        for (int i = 0; i < displayedBands.length; i++)
            displayedBands[i] = mixColor(fromBands[i], pillBands[i], fraction);
        displayedAlpha = Math.round(fromAlpha + (targetAlpha - fromAlpha) * fraction);
        displayedVeil = mixColor(fromVeil, targetVeil, fraction);
        displayedPlate = mixColor(fromPlate, targetPlate, fraction);
        displayedInk = mixColor(fromInk, pillPrimary, fraction);
        pillGlass.palette(displayedBands, displayedAlpha, displayedVeil);
        pillSlot.palette(displayedPlate, displayedInk);
    }

    private boolean failureTint;
    private int sampledPillAlpha;

    private void updatePillPaletteForFailure() {
        boolean failed = previewFailed && !tvOffline;
        if (failureTint == failed) return;
        failureTint = failed;
        retargetPillPalette(sampledPillAlpha);
    }

    private void updatePillPalette(int[] bands, double luminance) {
        boolean previousLight = pillLight;
        boolean sameBands = bands == null || java.util.Arrays.equals(pillBands, bands);
        if (bands != null) {
            if (luminance < .50) pillLight = false;
            else if (luminance > .62) pillLight = true;
            System.arraycopy(bands, 0, pillBands, 0, pillBands.length);
        }
        int alpha = bands == null ? 0 : 255;
        if (sameBands && previousLight == pillLight && alpha == sampledPillAlpha) return;
        sampledPillAlpha = alpha;
        if (!fullscreen) retargetPillPalette(alpha);
    }

    private void retargetPillPalette(int alpha) {
        if (fullscreen) alpha = 0;
        boolean player = fullscreen && fullPillMode == PLAYER && !previewFailed;
        boolean light = !player && (failureTint || !fullscreen && pillLight);
        int tint = player ? GlassContrast.PLAYER_TINT : failureTint ? GlassContrast.ORANGE : light ? GlassContrast.LIGHT : GlassContrast.DARK;
        int backdrop = GlassContrast.limitingBackdrop(pillBands, alpha, light);
        int opacity = player ? PLAYER_VEIL >>> 24 : GlassContrast.veil(backdrop, light, true, tint);
        int veil = (opacity << 24) | (tint & 0xffffff);
        if (pillColor != null) pillColor.cancel();
        System.arraycopy(displayedBands, 0, fromBands, 0, displayedBands.length);
        fromAlpha = displayedAlpha;
        fromVeil = displayedVeil;
        fromPlate = displayedPlate;
        fromInk = displayedInk;
        targetAlpha = alpha;
        targetVeil = veil;
        int glass = player ? GlassContrast.playerGlass(opacity) : GlassContrast.glass(backdrop, light, opacity, true, tint);
        int sample = alpha == 0 ? tint : GlassContrast.blend(pillBands[1], tint, opacity / 255.0);
        targetPlate = (GlassContrast.blend(sample, pillLight ? Color.WHITE : GlassContrast.DARK,
                pillLight ? .75 : .70) & 0xffffff) | ((pillLight ? 179 : 153) << 24);
        applyPillPalette(light, glass);
        if (player || !pillView.isShown()) {
            colorPill(1);
            return;
        }
        if (pillColor == null) {
            pillColor = LauncherAnimations.ofFloat(0, 1);
            pillColor.setInterpolator(Motion.EASE);
            pillColor.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(android.animation.ValueAnimator animation) {
                    colorPill(animation.getAnimatedFraction());
                }
            });
        }
        pillColor.setDuration(MorphText.reduced(this) ? Motion.REDUCED : 600);
        pillColor.start();
    }

    private void applyPillPalette(boolean light, int glass) {
        int primary = light ? GlassContrast.INK : Color.WHITE;
        pillPrimary = primary;
        int secondary = GlassContrast.secondary(glass, light);
        int shadow = light ? 0x73ffffff : 0x59000000;
        for (TextView text : pillLabels) {
            int color = text == noticeTitle ? noticeColor()
                    : text == castRole || text == noticeText ? secondary : primary;
            if (text.getCurrentTextColor() != color) text.setTextColor(color);
            if (text.getShadowColor() != shadow) text.setShadowLayer(dp(3), 0, 0, shadow);
        }
        tintNotice();
        homeTemperatureIcon.tint(primary);
        watchlistCircle.tint(primary);
        Drawable weatherIcon = weatherText.getCompoundDrawables()[0];
        if (weatherIcon instanceof Glyph) ((Glyph) weatherIcon).tint(primary);
    }

    private void tintNotice() {
        if (noticeTitle.getCurrentTextColor() != noticeColor()) noticeTitle.setTextColor(noticeColor());
        equalizer.invalidate();
    }

    private static final int TRIGGERED_ALARM_PRIORITY = 4;

    private int noticeColor() {
        return islandShown != null && islandShown.kind == Island.Kind.LIVE
                && islandShown.id.startsWith("smart:") && islandShown.priority == TRIGGERED_ALARM_PRIORITY ? 0xffff453a : pillPrimary;
    }

    /** Apple dark material used by the dock: smoky glass, top sheen, hairline edge. */
    private GradientDrawable material(int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xa658585c, 0x962c2c30, 0x961e1e21});
        g.setCornerRadius(radius);
        g.setStroke(Math.max(1, dp(0.75f)), Color.argb(46, 255, 255, 255));
        return g;
    }

    private static void pillShow(View v, boolean on) {
        if (on && v.getVisibility() == View.VISIBLE) return;
        if (on) { v.setAlpha(1f); v.setTranslationY(0); v.setScaleX(1f); v.setScaleY(1f); }
        v.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private OfflineOutline offline;
    private LinearLayout noticeBox;
    private Equalizer equalizer;
    private static final String CONTROL = "com.homeswitch.permission.CONTROL";
    private long sleepEnd, sleepElapsed, sleepTotal;
    private boolean sleepActive;
    private SleepAvatar sleepAvatar;
    private MorphText noticeTitle, noticeText;
    private final Island island = new Island();
    private Island.Activity islandShown;
    private boolean islandExpanded;
    private int islandSequence;
    private long previousArtworkFinished;
    private String islandContextId, islandProfile;
    private MorphText weatherText;
    private IslandWeather weather;
    private IslandInfo info;
    private IslandCache weatherCache;
    private java.util.Set<String> islandHistory = java.util.Collections.emptySet();

    private void refreshIslandHistory() {
        islandHistory = java.util.Collections.emptySet();
        if (!AppPrefs.p(this).getBoolean(IslandInfo.EPISODES, false)) return;
        final String profile = islandProfile;
        ForYouStore.submit(this, profile, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                final java.util.Set<String> shows = ForYouStore.shows(feed, feeds);
                runOnUiThread(new Runnable() { @Override public void run() {
                    if (!resumed || !profile.equals(islandProfile)) return;
                    islandHistory = shows;
                    infoTick.run();
                } });
            }
        });
    }

    private long islandNow() { return android.os.SystemClock.uptimeMillis(); }

    private static final class NowPlaying {
        final Bitmap cover;
        final boolean playing;

        NowPlaying(Bitmap cover, boolean playing) {
            this.cover = cover;
            this.playing = playing;
        }
    }

    private final class Equalizer extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int[] heights = {5, 10, 7, 13, 6, 11, 8};

        Equalizer(Context context) {
            super(context);
            setVisibility(GONE);
        }

        void show(boolean visible, boolean playing) {
            boolean next = visible && playing;
            if (active == next && visible == (getVisibility() == VISIBLE)) return;
            if (next && !active) animateUntil = islandNow() + heights.length * 120L;
            active = next;
            pillShow(this, visible);
            invalidate();
        }

        private boolean active;
        private long animateUntil;

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            paint.setColor(pillPrimary);
            int step = animating() ? (int) ((islandNow() / 120) % heights.length) : 0;
            for (int bar = 0; bar < 3; bar++) {
                float x = dp(4 + bar * 6), bottom = dp(19);
                canvas.drawRoundRect(x, bottom - dp(heights[(step + bar * 2) % heights.length]),
                        x + dp(3), bottom, dp(1), dp(1), paint);
            }
            if (animating()) postInvalidateDelayed(120);
        }

        boolean animating() { return active && isShown() && islandNow() < animateUntil;
        }
    }

    private final BroadcastReceiver liveReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String id = intent.getStringExtra("id");
            String state = intent.getStringExtra("state");
            if (!"start".equals(state) && !"update".equals(state) && !"end".equals(state)) return;
            boolean end = "end".equals(state);
            long now = islandNow();
            if ("sleep".equals(id)) {
                long deadline = end ? 0 : intent.getLongExtra("endTime", 0);
                long elapsed = end ? 0 : intent.getLongExtra("endElapsed", 0);
                if (end || deadline != sleepEnd || elapsed != sleepElapsed)
                    sleepTotal = intent.getLongExtra("totalMs", 0);
                sleepElapsed = elapsed;
                sleepEnd = deadline;
                if (resumed && !lowPower) sleepTick.run();
                return;
            } else if ("nowplaying".equals(id)) {
                if (end) island.remove(id);
                else {
                    byte[] png = intent.getByteArrayExtra("art");
                    Bitmap cover = png != null && png.length <= 40 * 1024 ? decodeIslandCover(png) : null;
                    boolean playing = intent.getBooleanExtra("playing", false);
                    long expiry = playing ? Long.MAX_VALUE : now + Math.max(0,
                            intent.getLongExtra("pauseUntil", 0) - android.os.SystemClock.elapsedRealtime());
                    String title = intent.getStringExtra("title");
                    String artist = intent.getStringExtra("artist");
                    String track = Integer.toString(intent.getIntExtra("track", 0));
                    Island.Activity previous = island.get(id);
                    boolean expand = "start".equals(state) || previous == null
                            || !java.util.Objects.equals(track, previous.compact)
                            || !java.util.Objects.equals(title, previous.title)
                            || !java.util.Objects.equals(artist, previous.subtitle);
                    island.putLive(new Island.Activity(id, Island.Kind.LIVE, 1, new NowPlaying(cover, playing),
                            track, title, artist, now, expiry, 0), expand);
                }
            } else if ("airplay".equals(id)) {
                if (intent.getBooleanExtra("codeVisible", false)) {
                    if (end) island.remove("airplay-code");
                    else if (AppPrefs.p(HomeActivity.this).getBoolean("island.alerts", true)) {
                        wakeForIslandAlert();
                        String title = "AirPlay code on screen";
                        island.put(new Island.Activity("airplay-code", Island.Kind.ALERT, 0,
                                new Glyph(Glyph.AIRPLAY, null), title, title, null, now, now + 30_000, 0));
                    }
                } else if (end) island.remove(id);
                else {
                    String label = "Mirroring · " + intent.getStringExtra("sender");
                    island.putLive(new Island.Activity(id, Island.Kind.LIVE, 3, new Glyph(Glyph.AIRPLAY, null),
                            label, label, null, now, Long.MAX_VALUE, 0), true);
                }
            }
            if (resumed) islandTick.run();
        }
    };

    private Bitmap decodeIslandCover(byte[] png) {
        android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length, options);
        if (options.outWidth < 1 || options.outWidth > 96 || options.outHeight < 1 || options.outHeight > 96) return null;
        options.inJustDecodeBounds = false;
        return android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length, options);
    }

    private final Runnable sleepTick = new Runnable() {
        @Override public void run() {
            h.removeCallbacks(this);
            long remaining = sleepElapsed > 0 ? sleepElapsed - android.os.SystemClock.elapsedRealtime()
                    : sleepEnd - System.currentTimeMillis();
            sleepActive = remaining > 0;
            if (sleepActive) {
                if (sleepTotal <= 0) sleepTotal = remaining;
                sleepAvatar.show(remaining, sleepTotal);
                long interval = SleepAvatar.lastMinute(remaining) ? 1_000 : 60_000;
                if (resumed) h.postDelayed(this, (remaining - 1) % interval + 1);
            } else {
                sleepEnd = sleepElapsed = sleepTotal = 0;
                sleepAvatar.pause();
            }
            updatePillSlot();
        }
    };

    private void islandContext(String type, Object icon, String text, String label) {
        island.remove(islandContextId);
        islandContextId = type + ++islandSequence;
        island.put(new Island.Activity(islandContextId, Island.Kind.CONTEXT, 0, icon, text, label, null,
                islandNow(), Long.MAX_VALUE, 0));
        islandTick.run();
    }

    private void islandAlert(String title, String text, Drawable icon) {
        if (!AppPrefs.p(this).getBoolean("island.alerts", true)) return;
        wakeForIslandAlert();
        long now = islandNow();
        island.put(new Island.Activity("alert" + ++islandSequence, Island.Kind.ALERT, 0, icon, title,
                title, text, now, now + 30_000, 0));
        islandTick.run();
    }

    private static final String MODE_ALERT = "viewing-mode";
    private ModeDot modeDot;
    private ViewingModes.Mode viewingMode;
    private String viewingModeProfile;

    private void refreshViewingMode() { refreshViewingMode(false); }

    private void refreshViewingMode(boolean refreshPool) {
        String profile = AppPrefs.currentId(this);
        ViewingModes.Mode active = ModePrefs.get(this, profile).active;
        boolean changed = viewingMode != null
                && (!profile.equals(viewingModeProfile) || !active.id.equals(viewingMode.id));
        modeDot.color(active.color);
        if (!profile.equals(watchlistProfile)) refreshWatchlist();
        viewingMode = active;
        viewingModeProfile = profile;
        if (changed) {
            pendingMusicScope = null;
            ++musicEntryRequest;
            if (fullscreen) {
                settleFull(FullPlayback.Reason.EXIT, null, false);
                endFullSession();
            }
            if (MusicRules.PACKAGE.equals(currentPkg)) {
                if (fullscreen) exitFullscreen();
                backdrop.stopPreviewImmediately("music mode changed");
                backdrop.destroyPreviewWebView();
                replaceMusicPool(dockPkgs.contains(currentPkg) ? feeds.itemsFor(currentPkg)
                        : java.util.Collections.<ShelfItem>emptyList());
            }
            if (cardItem != null) {
                cancelCardNext();
                voteWork(cardItem, 0, true);
            }
            ++poolGeneration;
            ModeEffects.sync(this, feeds, profile, active.id);
            refillOnModeSwitch(profile, active.id);
            failedFullNext.clear();
            fullBack.clear();
            replayPosition = -1;
            planNext();
            if (fullscreen) {
                fullSessionProfile = profile;
                fullSessionMode = active.id;
                lastFullGeneration = -1;
                if (videoShowing) beginFull();
                cancelDislikeAdvance();
                loadFullVote();
            }
            island.remove(MODE_ALERT);
            wakeForIslandAlert();
            island.put(Island.briefAlert(MODE_ALERT, new Glyph(Glyph.PERSON, null), active.name, islandNow(), 3_000));
        }
        updateMood(System.currentTimeMillis(), refreshPool || changed);
        islandTick.run();
    }

    private void refillOnModeSwitch(String profile, String mode) {
        final String tile = currentPkg;
        if (tile == null || Feeds.NONE.equals(feeds.sourceFor(tile))) return;
        final String source = feeds.sourceFor(tile);
        final boolean music = MusicRules.PACKAGE.equals(tile);
        final List<ShelfItem> pool = new ArrayList<>(feeds.itemsFor(tile));
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                long now = System.currentTimeMillis();
                java.util.Map<ForYou.Item, ShelfItem> videos = new java.util.HashMap<>();
                feed.full.unseenCount(Collections.<ForYou.Item>emptyList(), null, now);
                List<ForYou.Item> same = catalogueTiers(feed, null, pool, videos, Collections.<String>emptySet(),
                        tile, source, profile, mode, now, music, rankingMood(profile, mode, now, music)).get(0);
                h.post(new Runnable() { @Override public void run() {
                    if (!currentScope(profile, mode) || !tile.equals(currentPkg) || !source.equals(feeds.sourceFor(tile))) return;
                    if (fullscreen) {
                        prepareFullNext(current());
                    } else if (items != null && !same.isEmpty()) {
                        ShelfItem showing = current();
                        List<ShelfItem> updated = new ArrayList<>(items);
                        for (ForYou.Item entry : same) {
                            if (updated.size() >= Feeds.MAX_LINKS) break;
                            keepCatalogueNext(updated, videos.get(entry), index);
                        }
                        items = updated;
                        ++poolGeneration;
                        if (showing == null) showCurrent();
                        else planNext();
                    }
                    requestRotationRefill(profile, mode, music, source);
                } });
            }
        });
    }

    private DayPart displayedMood = DayPart.NEUTRAL;

    private void updateMood(long now, boolean refreshPool) {
        if (!resumed || pausedAt >= 0 || lowPower || viewingMode == null) return;
        String mode = viewingMode.id;
        DayPart mood = ViewingModes.DEFAULT.equals(mode) ? DayPart.NEUTRAL
                : ModePrefs.mood(this, viewingModeProfile, mode, ModePrefs.tastes(this, viewingModeProfile, mode), now);
        if (!refreshPool && mood == displayedMood) return;
        displayedMood = mood;
        refreshRankedPool();
    }

    private void refreshRankedPool() {
        ShelfItem showing = current();
        if (fullscreen && musicItem(showing)) {
            String profile = AppPrefs.currentId(this);
            updateMusicQueue(feeds.musicItems(profile, activeMode(profile)));
            return;
        }
        List<ShelfItem> pool = dockPkgs.contains(currentPkg) ? feeds.itemsFor(currentPkg) : Collections.<ShelfItem>emptyList();
        if (showing == null) {
            if (!fullscreen) onFeedsChanged();
            return;
        }
        List<ShelfItem> refreshed = new ArrayList<>(pool);
        int position = 0;
        while (position < refreshed.size() && !feedId(showing).equals(feedId(refreshed.get(position)))) position++;
        if (position == refreshed.size()) {
            if (refreshed.size() == Feeds.MAX_LINKS) refreshed.remove(--position);
            refreshed.add(showing);
        } else refreshed.set(position, showing);
        items = refreshed;
        index = position;
        ++poolGeneration;
        boolean waiting = advanceWhenRanked;
        ForYou.Signal skip = pendingSkip;
        planNext();
        if (ranking && waiting) {
            advanceWhenRanked = true;
            pendingSkip = skip;
        }
        if (fullscreen) {
            if (!showingNext() && !nextTransition && fullNextRecovery == null) prepareFullNext(showing);
        } else if (cardItem == null && !backdrop.unmuted()) scheduleRotation();
    }

    private static final String[] DEBUG_COUNTDOWN = {"00:05", "00:04", "00:03", "00:02", "00:01"};
    private long debugPillStart = -1;
    private int debugPillStep;
    private ReadyPerson debugPerson;
    private Drawable debugAlert;

    private final BroadcastReceiver debugPillReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (DEBUG_PREVIEW_SCALE.equals(intent.getAction())) {
                backdrop.setPreviewRenderScale(intent.getFloatExtra("scale", Backdrop.PREVIEW_RENDER_SCALE));
                return;
            }
            if (DEBUG_PREVIEW.equals(intent.getAction())) {
                if (intent.getBooleanExtra("status", false)) {
                    setResultData((previewsEnabled ? "enabled" : "disabled") + ","
                            + (debugHoldPreview ? "held" : "rotating") + ","
                            + (videoShowing && !backdrop.playbackPaused() ? "playing"
                                    : backdrop.previewing() ? "loading" : "still"));
                    return;
                }
                previewsEnabled = intent.getBooleanExtra("on", true);
                debugHoldPreview = previewsEnabled && intent.getBooleanExtra("hold", false);
                h.removeCallbacks(startPreview);
                if (previewsEnabled) {
                    if (!backdrop.previewing()) startPreview.run();
                    scheduleRotation();
                } else {
                    h.removeCallbacks(rotate);
                    resetPreviewFailure();
                    previewAfterArtwork = false;
                    backdrop.stopPreviewImmediately("debug previews disabled");
                    backdrop.destroyPreviewWebView();
                    avatarRing.hideLoading();
                    if (previewState == PillSlotState.Preview.OPENING) {
                        previewState = PillSlotState.Preview.INACTIVE;
                        updatePillSlot();
                    }
                }
                return;
            }
            if (DEBUG_MODE_TASTES.equals(intent.getAction())) {
                // adb (DUMP) only: load a mode's tastes for the current profile, optionally renaming it.
                String profile = AppPrefs.currentId(HomeActivity.this), mode = intent.getStringExtra("mode");
                String name = intent.getStringExtra("name"), json = intent.getStringExtra("tastes");
                if (mode == null || ModePrefs.get(HomeActivity.this, profile).find(mode) == null) {
                    android.util.Log.w("HomeLauncher", "mode tastes: unknown mode " + mode);
                    return;
                }
                if (name != null && !name.trim().isEmpty()) ModePrefs.rename(HomeActivity.this, profile, mode, name.trim());
                boolean saved = json != null && ModePrefs.saveTastes(HomeActivity.this, profile, mode, ModeTastes.load(json));
                android.util.Log.i("HomeLauncher", "mode tastes: " + mode + " saved=" + saved + " "
                        + ModePrefs.tastes(HomeActivity.this, profile, mode).save());
                return;
            }
            if (DEBUG_INVALIDATE.equals(intent.getAction())) {
                int duration = Math.max(500, Math.min(30_000, intent.getIntExtra("durationMs", 5000)));
                invalidateSample = intent.getStringExtra("sample");
                invalidateUntil = islandNow() + duration;
                h.removeCallbacks(finishInvalidateSample);
                h.postAtTime(finishInvalidateSample, invalidateUntil);
                android.util.Log.i("HomeLauncher", "DEBUG_INVALIDATE start sample=" + invalidateSample);
                return;
            }
            if (FrameDebug.ACTION.equals(intent.getAction())) {
                boolean on = intent.getBooleanExtra("on", false);
                frameDebug.setEnabled(on);
                String glow = on ? intent.getStringExtra("ringGlow") : null;
                boolean freeze = on && intent.getBooleanExtra("freezePulse", false);
                boolean redraw = on && intent.getBooleanExtra("redrawRing", false);
                avatarRing.debugRing(glow, freeze, redraw);
                if (glow != null) frameDebug.measureRing(glow, freeze, redraw);
                return;
            }
            if ("com.homeswitch.launcher.DEBUG_STATS".equals(intent.getAction())) {
                logDebugStats();
                ForYouStore.enqueue(new Runnable() { @Override public void run() {
                    HistoryDb.get(HomeActivity.this).logStats();
                } });
                android.util.Log.i("HomeLauncher", backdrop.viewChain());
                return;
            }
            if (!resumed || pausedAt >= 0 || fullscreen || lowPower) return;
            h.removeCallbacks(debugPillScript);
            Credits.Person person = new Credits.Person();
            person.name = "Ella Rivera";
            person.character = "Commander Vale";
            person.role = "Actor";
            debugPerson = new ReadyPerson(person);
            debugAlert = new Glyph(Glyph.INFO, null);
            debugPillStep = 0;
            debugPillStart = islandNow();
            debugPillScript.run();
        }
    };

    private void logDebugStats() {
        int[] counts = new int[3];
        StringBuilder layers = new StringBuilder();
        countDebugViews(root, counts, layers);
        android.util.Log.i("HomeLauncher", "DEBUG_STATS root@"
                + Integer.toHexString(System.identityHashCode(root)) + " focused=" + hasWindowFocus() + " fullscreen=" + fullscreen
                + " liveAnimators="
                + (LauncherAnimations.live() + com.homeswitch.motion.Motion.livePropertyAnimations() + counts[2])
                + " frameDrivers=" + (counts[1] + (homeBounce.active ? 1 : 0)) + " hardwareLayers=" + counts[0]
                + " layerViews=[" + layers + "] " + Images.get(this).cacheStats() + " glyphCacheBytes=" + Glyph.cacheBytes()
                + " glassCacheBytes=" + pillGlass.cacheBytes()
                + " fillCacheBytes=" + backdrop.fillCacheBytes() + " ambientCacheEntries=" + ambientArt.size() + backdrop.stillStats());
    }

    private void countDebugViews(View view, int[] counts, StringBuilder layers) {
        if (view.getLayerType() == View.LAYER_TYPE_HARDWARE) {
            if (counts[0]++ > 0) layers.append(", ");
            String stillLayer = backdrop.layerName(view);
            layers.append(view == dockLayer ? "dock" : view == pillGroup ? "pill group"
                    : view == titleBlock ? "title block" : view == hint ? "home hint"
                    : stillLayer != null ? stillLayer
                    : view.getClass().getSimpleName());
            layers.append(' ').append(view.getWidth()).append('x').append(view.getHeight()).append("px");
        }
        counts[2] += com.homeswitch.motion.Motion.liveDrivers(view);
        if (view.isShown() && (view instanceof PillView && ((PillView) view).animating()
                || view instanceof MorphText && ((MorphText) view).animating()
                || view instanceof MorphIcon && ((MorphIcon) view).animating()
                || view instanceof PillHalo && ((PillHalo) view).animating()
                || view instanceof Equalizer && ((Equalizer) view).animating()
                || view.getAnimation() != null && !view.getAnimation().hasEnded())) counts[1]++;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) countDebugViews(group.getChildAt(i), counts, layers);
        }
    }

    private final Runnable debugPillScript = new Runnable() {
        @Override public void run() {
            if (debugPillStart < 0 || !resumed) return;
            int step = debugPillStep++;
            long next;
            switch (step) {
                case 0:
                    genreText.countDown(false);
                    debugRender(null, false);
                    next = 2000;
                    break;
                case 1:
                    debugRender(debugItem(Island.Kind.CONTEXT, null, "Science Fiction", null, null), false);
                    next = 4000;
                    break;
                case 2:
                    debugRender(debugItem(Island.Kind.CONTEXT, debugPerson, debugPerson.character, "AS", null), false);
                    next = 5500;
                    break;
                case 3:
                    debugRender(debugItem(Island.Kind.CONTEXT, debugPerson, debugPerson.name, "ACTOR", null), false);
                    next = 7000;
                    break;
                case 4:
                    debugRender(debugItem(Island.Kind.ALERT, debugAlert, "Front door", "Motion at the front door",
                            "Someone is at the entrance"), true);
                    next = 10000;
                    break;
                case 5:
                    debugRender(debugItem(Island.Kind.ALERT, debugAlert, "Front door", "Motion at the front door", null), false);
                    next = 12000;
                    break;
                case 6: case 7: case 8: case 9: case 10:
                    genreText.countDown(true);
                    debugRender(debugItem(Island.Kind.CONTEXT, null, DEBUG_COUNTDOWN[step - 6], null, null), false);
                    next = 12000 + (step - 5) * 800L;
                    break;
                case 11:
                    genreText.countDown(false);
                    CameraAlert camera = new CameraAlert(SmartHome.DEMO_CAMERA, debugAlert, islandNow());
                    debugRender(debugItem(Island.Kind.ALERT, camera, "Front door", "Front door camera", null), true);
                    next = 18500;
                    break;
                case 12:
                    debugRender(null, false);
                    next = 20000;
                    break;
                default:
                    stopDebugPill();
                    islandTick.run();
                    return;
            }
            h.postAtTime(this, debugPillStart + next);
        }
    };

    private Island.Activity debugItem(Island.Kind kind, Object icon, String compact, String title, String subtitle) {
        return new Island.Activity("debug-pill", kind, 0, icon, compact, title, subtitle, debugPillStart, Long.MAX_VALUE, 0);
    }

    private void debugRender(Island.Activity item, boolean expanded) {
        islandShown = item;
        renderIsland(item, expanded);
        islandExpanded = expanded;
    }

    private void stopDebugPill() {
        if (debugPillStart < 0) return;
        h.removeCallbacks(debugPillScript);
        debugPillStart = -1;
        debugPerson = null;
        debugAlert = null;
        genreText.countDown(false);
        // Force a redraw of the scheduler's current item after the scripted override.
        islandShown = null;
        islandExpanded = true;
    }

    private final Runnable islandTick = new Runnable() {
        @Override public void run() {
            h.removeCallbacks(this);
            if (lowPower) return;
            if (!resumed) {
                renderIsland(null, false);
                return;
            }
            Island.Activity shown = island.update(islandNow(), fullscreen || swipeSettle.pending());
            if (debugPillStart >= 0) {
                if (island.wake() != Long.MAX_VALUE) h.postAtTime(this, island.wake());
                return;
            }
            if (shown != islandShown || island.expanded() != islandExpanded || fullscreen
                    || homeCardPill != (!fullscreen && homeCardNext != null && showingNext()
                        && (shown == null || shown.kind.compareTo(Island.Kind.LIVE) < 0))) {
                boolean changed = shown != islandShown || island.expanded() != islandExpanded;
                islandShown = shown;
                if (fullscreen) renderFullscreenPill(shown, changed);
                else renderIsland(shown, island.expanded());
                if (changed && info != null && island.expanded()) info.displayed(shown);
                islandExpanded = island.expanded();
            }
            if (island.wake() != Long.MAX_VALUE) h.postAtTime(this, island.wake());
        }
    };

    private void renderIsland(Island.Activity shown, boolean expanded) {
        FrameDebug.mark(FrameDebug.ISLAND);
        boolean next = !fullscreen && homeCardNext != null && showingNext()
                && (shown == null || shown.kind.compareTo(Island.Kind.LIVE) < 0);
        if (homeCardPill != next) {
            pillView.swap();
            homeCardPill = next;
        }
        if (next) {
            renderHomeCardNext();
            return;
        }
        if (!fullscreen) {
            pillShow(playbackBox, false);
            pillShow(nextRing, false);
            avatarRing.setVisibility(View.VISIBLE);
        }
        CameraAlert camera = shown != null && shown.icon instanceof CameraAlert ? (CameraAlert) shown.icon : null;
        boolean cameraExpanded = camera != null && expanded;
        boolean multilineChange = expanded && shown != null && shown.id.startsWith("smart:")
                && (noticeTitle.getLineCount() > 1 || noticeText.getLineCount() > 1)
                && (!android.text.TextUtils.equals(shown.title, noticeTitle.getText())
                        || !android.text.TextUtils.equals(shown.subtitle, noticeText.getText()));
        if (cameraExpanded != (showingCamera != null) || expanded != islandExpanded || multilineChange
                || (shown == null || shown.kind == Island.Kind.AMBIENT) != (clockText.getVisibility() == View.VISIBLE)
                || (shown != null && shown.icon instanceof ReadyPerson) != (castBox.getVisibility() == View.VISIBLE)
                || (shown != null && shown.kind.compareTo(Island.Kind.LIVE) >= 0 && !cameraExpanded)
                        != (noticeBox.getVisibility() == View.VISIBLE)) {
            if (swipeSettle.pending() && (shown == null || shown.kind == Island.Kind.AMBIENT)) pillView.interruptSwap();
            else pillView.swap();
        }
        renderCamera(cameraExpanded ? camera : null, shown == null ? null : shown.title);
        boolean smart = shown != null && shown.id.startsWith("smart:");
        pillProgress.setHome(resumed && smart);
        boolean ambient = shown == null || shown.kind == Island.Kind.AMBIENT;
        boolean notice = shown != null && shown.kind.compareTo(Island.Kind.LIVE) >= 0;
        boolean person = shown != null && shown.icon instanceof ReadyPerson;
        pillShow(clockText, ambient);

        pillShow(genreText, !ambient && !notice && !person);
        if (!person) {
            pillShow(castBox, false);
            renderedPerson = null;
        }
        pillShow(noticeBox, notice && !cameraExpanded);
        showWeather(ambient);
        showHomeTemperature(ambient && !lowPower);
        NowPlaying music = notice && shown.icon instanceof NowPlaying ? (NowPlaying) shown.icon : null;
        boolean compactMusic = music != null && !expanded;
        equalizer.show(compactMusic, compactMusic && music.playing);
        equalizer.setContentDescription(compactMusic
                ? shown.title + (music.playing ? " · Playing" : " · Paused") : null);
        if (!person) {
            slotContext = PillSlotState.Context.AMBIENT;
            slotValue = null;
            slotDescription = null;
        }
        if (!notice) {
            subtitleGeneration++;
            pillShow(noticeText, false);
            noticeText.setText(null);
        }
        if (notice) {
            slotDescription = shown.title;
            if (camera != null) {
                slotContext = PillSlotState.Context.CAMERA;
                slotValue = camera.lastFrame == null ? alertGlyph(camera.fallback) : camera.lastFrame;
            } else if (music != null) {
                slotContext = PillSlotState.Context.NOW_PLAYING;
                slotValue = music.cover == null ? Glyph.SPEAKER : music.cover;
            } else {
                slotContext = PillSlotState.Context.ALERT;
                slotValue = alertGlyph(shown.icon);
            }
            tintNotice();
            int screen = dp(getResources().getConfiguration().screenWidthDp);
            int textInsets = pillMetrics.width(0);
            int maxTextWidth = smart ? Math.max(dp(60), Math.round(screen * .6f) - textInsets)
                    : Math.max(1, screen - dp(86) - textInsets);
            noticeTitle.fitWithin(maxTextWidth, smart ? 2 : 1);
            noticeText.fitWithin(maxTextWidth, smart ? 2 : 1);
            pillShow(noticeTitle, !compactMusic);
            noticeTitle.setText(expanded ? shown.title : shown.compact);
            updateNoticeSubtitle(expanded ? shown.subtitle : null, expanded != islandExpanded);
        } else if (person) {
            renderPerson((ReadyPerson) shown.icon, shown.compact, shown.title);
        } else if (!ambient) {
            genreText.setText(shown.compact);
            ShelfItem item = current();
            slotContext = PillSlotState.Context.GENRE;
            slotValue = pillKind(item);
            slotDescription = shown.compact;
        }
        updatePillSlot();
    }

    private static int alertGlyph(Object icon) {
        return icon instanceof Glyph ? ((Glyph) icon).type() : Glyph.BELL;
    }

    private void updateNoticeSubtitle(String text, boolean expansionChanged) {
        boolean present = text != null && !text.isEmpty();
        if (!present && noticeText.length() == 0) return;
        final int generation = ++subtitleGeneration;
        boolean reduced = MorphText.reduced(this);
        if (!present && expansionChanged) {
            pillShow(noticeText, false);
            noticeText.setText(null);
            return;
        }
        if (present) {
            pillShow(noticeText, true);
            noticeText.setText(text);
        } else if (noticeText.getVisibility() == View.VISIBLE && noticeText.length() > 0) {
            noticeText.setText(null);
            h.postDelayed(new Runnable() { @Override public void run() {
                if (generation == subtitleGeneration) pillShow(noticeText, false);
            } }, reduced ? Motion.REDUCED : 120);
        } else {
            pillShow(noticeText, false);
        }
    }

    private int subtitleGeneration;
    private int renderedWeatherGlyph = -1;

    private final BroadcastReceiver clockChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            clockMinute = -1;
            clockTick.run();
            infoTick.run();
        }
    };

    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            h.removeCallbacks(this);
            if (!resumed) return;
            long now = System.currentTimeMillis();
            if (lowPower) frameDebug.idleClockTick();
            updateClockText(now);
            updateMood(now, false);
            h.postDelayed(this, 60_000 - Math.floorMod(now, 60_000));
        }
    };

    private void updateClockText(long now) {
        long minute = now / 60_000;
        if (minute != clockMinute) {
            clockMinute = minute;
            boolean twentyFour = android.text.format.DateFormat.is24HourFormat(this);
            clockValue = android.text.format.DateFormat.format(twentyFour ? "HH:mm" : "h:mm a", now);
        }
        clockText.setText(bookmarkTitle != null ? bookmarkTitleText : clockValue);
    }

    private long clockMinute = -1;
    private CharSequence clockValue;

    private PillView pillView;
    private PillMetrics pillMetrics;
    private CameraCard cameraCard;
    private CameraFeed cameraFeed;
    private CameraAlert showingCamera;

    private static final class CameraAlert {
        final String camera;
        final Drawable fallback;
        final long firstTrigger;
        Bitmap lastFrame;

        CameraAlert(String camera, Drawable fallback, long firstTrigger) {
            this.camera = camera;
            this.fallback = fallback;
            this.firstTrigger = firstTrigger;
        }
    }

    private void renderCamera(final CameraAlert camera, String title) {
        if (camera == showingCamera) return;
        if (cameraFeed != null) cameraFeed.close();
        cameraFeed = null;
        showingCamera = camera;
        boolean show = camera != null;
        pillShow(cameraCard, show);
        if (!show) {
            cameraCard.stop();
            return;
        }
        boolean demo = SmartHome.DEMO_CAMERA.equals(camera.camera);
        if (demo) camera.lastFrame = backdrop.still();
        cameraCard.show(title, demo, camera.lastFrame);
        if (!demo && smartHome != null) {
            cameraFeed = smartHome.preview(camera.camera, new CameraFeed.Listener() {
                @Override public void frame(Bitmap image) {
                    if (showingCamera != camera) return;
                    camera.lastFrame = image;
                    cameraCard.frame(image);
                    if (slotContext == PillSlotState.Context.CAMERA) {
                        slotValue = image;
                        if (!sleepActive) pillSlot.cameraFrame(image, slotDescription);
                    }
                }
            });
        }
    }

    private SmartHomeSession smartHome;
    private MorphText homeTemperature;
    private Glyph homeTemperatureIcon;
    private final java.util.Map<String, String> smartTemperatures = new java.util.TreeMap<>();
    private final java.util.Set<String> smartLive = new java.util.HashSet<>();

    private void startSmartHome() {
        if (smartHome != null) return;
        smartHome = new SmartHomeSession(h, AppPrefs.p(this), new SmartHomeSession.Listener() {
            @Override public void update(java.util.List<SmartHome.Item> items, java.util.Set<String> observed) {
                showSmartHome(items, observed);
            }
        });
        smartHome.run();
    }

    private void stopSmartHome() {
        renderCamera(null, null);
        if (smartHome != null) smartHome.close();
        smartHome = null;
        for (String id : smartLive) island.remove("smart:" + id);
        smartLive.clear();
        smartTemperatures.clear();
    }

    private void showHomeTemperature(boolean ambient) {
        boolean visible = ambient && !smartTemperatures.isEmpty();
        boolean entering = visible && homeTemperature.getVisibility() != View.VISIBLE;
        pillShow(homeTemperature, visible);
        if (!smartTemperatures.isEmpty()) homeTemperature.setText(smartTemperatures.values().iterator().next());
        if (entering) homeTemperature.enter();
    }

    private void showSmartHome(java.util.List<SmartHome.Item> items, java.util.Set<String> observed) {
        java.util.Set<String> keep = new java.util.HashSet<>();
        if (observed == null) smartTemperatures.clear();
        else for (String id : observed) smartTemperatures.remove(id);
        long now = islandNow();
        boolean alerts = AppPrefs.p(this).getBoolean("island.alerts", true);
        for (SmartHome.Item item : items) {
            String id = "smart:" + item.id;
            if (item.display == SmartHome.Display.TEMPERATURE) {
                smartTemperatures.put(item.id, item.title);
            } else if (item.display == SmartHome.Display.OPEN || item.display == SmartHome.Display.TRIGGERED) {
                keep.add(item.id);
                boolean triggered = item.display == SmartHome.Display.TRIGGERED;
                Island.Activity previous = island.get(id);
                if (previous == null || !item.title.equals(previous.compact))
                    island.putLive(new Island.Activity(id, Island.Kind.LIVE, triggered ? TRIGGERED_ALARM_PRIORITY : 0,
                            new Glyph(smartGlyph(item.type), null), item.title, null, null, now, Long.MAX_VALUE, 0), false);
            } else if (item.display == SmartHome.Display.CLEARED) {
                String cameraId = id + ":camera";
                Island.Activity previous = island.get(cameraId);
                // A momentary doorbell or motion pulse may clear before the preview's allotted time.
                if (previous != null && cameraId.equals(island.shownAlertId()) && previous.cameraUntil > now) {
                    island.putCamera(new Island.Activity(cameraId, Island.Kind.ALERT, previous.priority,
                            previous.icon, previous.compact, previous.title, previous.subtitle,
                            previous.start, previous.cameraUntil, 0, previous.cameraUntil));
                } else island.remove(cameraId);
            } else if (alerts && item.display == SmartHome.Display.CAMERA) {
                String cameraId = id + ":camera";
                Island.Activity previous = island.get(cameraId);
                boolean continuing = previous != null && previous.expiry > now;
                CameraAlert camera = continuing ? (CameraAlert) previous.icon
                        : new CameraAlert(item.camera, new Glyph(smartGlyph(item.type), null), now);
                long until = continuing ? Math.min(camera.firstTrigger + 30_000,
                        Math.max(previous.cameraUntil, now) + 10_000) : now + 10_000;
                island.putCamera(new Island.Activity(cameraId, Island.Kind.ALERT, Island.DOORBELL_PRIORITY,
                        camera, item.title, "CAMERA ALERT", item.title, now, camera.firstTrigger + 60_000, 0, until));
            } else if (alerts) {
                int priority = item.display == SmartHome.Display.DOORBELL ? Island.DOORBELL_PRIORITY : 0;
                island.put(new Island.Activity(id + ":" + ++islandSequence, Island.Kind.ALERT, priority,
                        new Glyph(smartGlyph(item.type), null), item.title, item.title,
                        item.subtitle, now, now + 30_000, 0));
            }
        }
        for (String id : smartLive)
            if (!keep.contains(id) && (observed == null || observed.contains(id))) island.remove("smart:" + id);
            else keep.add(id);
        smartLive.clear();
        smartLive.addAll(keep);
        islandTick.run();
        showHomeTemperature(islandShown == null || islandShown.kind == Island.Kind.AMBIENT);
    }

    private static int smartGlyph(SmartHome.Type type) {
        switch (type) {
            case BELL: return Glyph.BELL;
            case DOOR: return Glyph.DOOR;
            case LOCK: return Glyph.LOCK;
            case ALARM: return Glyph.SHIELD;
            case APPLIANCE: return Glyph.WASHER;
            default: return Glyph.HOUSE;
        }
    }

    private void showWeather(boolean ambient) {
        lastAmbient = ambient;
        int saved = !ambient || fullscreen || lowPower || watchlistStore == null ? 0 : watchlistStore.size();
        if (bookmarkTitle != null && (saved == 0 || !bookmarkTitleEligible())) clearBookmarkTitle();
        boolean circle = saved > 0 && (watchlistCircle.hasFocus() || bookmarkReveal || islandNow() < bookmarkUntil);
        String savedTitle = circle ? bookmarkTitle : null;
        watchlistCircle.count(saved, circle, bookmarkPoster, savedTitle);
        updateClockText(System.currentTimeMillis());
        boolean visible = ambient && !circle && weather != null;
        boolean entering = visible && weatherText.getVisibility() != View.VISIBLE;
        pillShow(weatherText, visible);
        if (!visible) return;
        int glyph = weather.glyph;
        weatherText.setText(weather.temperature);
        if (renderedWeatherGlyph != glyph) {
            renderedWeatherGlyph = glyph;
            Glyph icon = new Glyph(glyph, null).tint(pillPrimary);
            icon.setBounds(0, 0, dp(16), dp(16));
            weatherText.leading(icon);
        }
        if (entering) weatherText.enter();
    }

    private final Runnable infoTick = new Runnable() {
        @Override public void run() {
            h.removeCallbacks(this);
            if (!resumed || lowPower) return;
            if (info == null) info = new IslandInfo(HomeActivity.this, island, this);
            if (weatherCache == null) weatherCache = new IslandCache(HomeActivity.this);
            android.content.SharedPreferences prefs = AppPrefs.p(HomeActivity.this);
            boolean temperature = prefs.getBoolean("island.weather", false);
            final boolean rain = prefs.getBoolean(IslandInfo.RAIN, false);
            IslandWeather forecast = null;
            long now = System.currentTimeMillis();
            if ((temperature || rain) && prefs.contains("island.latitude")) {
                final float lat = prefs.getFloat("island.latitude", 0);
                final float lon = prefs.getFloat("island.longitude", 0);
                org.json.JSONObject data = weatherCache.read("weather." + lat + ":" + lon + ":" + rain, now,
                        IslandWeather.REFRESH_MS, now - IslandWeather.REFRESH_MS + 1, new IslandCache.Fetch() {
                    @Override public org.json.JSONObject get(org.json.JSONObject previous) throws Exception {
                        return IslandWeather.fetch(lat, lon, rain);
                    }
                }, this);
                if (data != null) try { forecast = new IslandWeather(data, now); }
                catch (Exception ignored) {}
            }
            IslandWeather previous = weather;
            weather = temperature ? forecast : null;
            if (previous == null ? weather != null : weather == null
                    || previous.glyph != weather.glyph || !previous.temperature.equals(weather.temperature)) {
                PillSyncReceiver.publish(HomeActivity.this);
            }
            showWeather(clockText.getVisibility() == View.VISIBLE);
            info.update(islandHistory, forecast);
            islandTick.run();
            h.postDelayed(this, 60_000 - Math.floorMod(now, 60_000));
        }
    };

    /** Home Switch forwards signature-protected STATUS notices through NOTICE. */
    private final android.content.BroadcastReceiver noticeReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) {
            if (!resumed) return;
            String title = i.getStringExtra("title");
            if (title == null || title.trim().isEmpty() || !AppPrefs.p(HomeActivity.this).getBoolean("island.alerts", true)) return;
            String text = i.getStringExtra("text");
            String pkg = i.getStringExtra("pkg");
            Drawable icon = new Glyph("com.homeswitch.airplay".equals(pkg) ? Glyph.AIRPLAY : Glyph.INFO, null);
            islandAlert(title, text, icon);
        }
    };

    private PillHalo pillProgress;
    private android.net.ConnectivityManager.NetworkCallback netCb;

    /** Orange outline whenever the TV has no working internet (Android's own validation). */
    private void watchInternet() {
        final android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        final Runnable check = new Runnable() { @Override public void run() {
            android.net.Network n = cm.getActiveNetwork();
            android.net.NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            boolean ok = nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            offline.setOffline(!ok);
            pillProgress.setOffline(!ok);
            boolean disconnected = !ok;
            if (tvOffline != disconnected) {
                tvOffline = disconnected;
                updatePillPaletteForFailure();
                updatePillSlot();
            }
        } };
        netCb = new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(android.net.Network n) { h.post(check); }
            @Override public void onLost(android.net.Network n) { h.postDelayed(check, 1500); }   // allow a quick hand-over
            @Override public void onCapabilitiesChanged(android.net.Network n, android.net.NetworkCapabilities c) { h.post(check); }
        };
        try { cm.registerDefaultNetworkCallback(netCb); } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not register network callback", e); }
        h.postDelayed(check, 3000);
    }
    private long previewStartedAt;
    private int ringItemToken = -1;

    /** How long a preview of this kind takes to appear on this TV (learned, rolling average). */
    private long expectedLoad(ShelfItem it) {
        boolean yt = it != null && it.previewUrl == null;
        long learned = getSharedPreferences("timing", MODE_PRIVATE).getLong(yt ? "ytWarmup" : "plex", yt ? 8_000 + Backdrop.WARMUP_MS : 2_500);
        return Math.max(yt ? 6_000 + Backdrop.WARMUP_MS : 2_500, learned);     // never let a few fast loads make it race
    }

    private void learnLoad(ShelfItem it) {
        if (it == null || previewStartedAt == 0) return;
        long took = android.os.SystemClock.uptimeMillis() - previewStartedAt;
        previewStartedAt = 0;
        if (took < 300 || took > 30_000) return;
        boolean yt = it.previewUrl == null;
        android.content.SharedPreferences sp = getSharedPreferences("timing", MODE_PRIVATE);
        long old = sp.getLong(yt ? "ytWarmup" : "plex", yt ? 8_000 + Backdrop.WARMUP_MS : 2_500);
        sp.edit().putLong(yt ? "ytWarmup" : "plex", (old * 7 + took * 3) / 10).apply();
    }

    private void prepareCardPoster(final ShelfItem item, String resolvedPoster) {
        if (!filmTrailer(item) || !hasPreview(item) || !previewsEnabled
                || Feeds.PREVIEW_OFF.equals(feeds.previewMode())) return;
        final String url = item.posterUrl == null ? resolvedPoster : item.posterUrl;
        final int token = showToken;
        if (url == null) {
            if (cardPosterUrl != null) return;
            cardPosterUrl = "";
            Workers.NETWORK.execute(new Runnable() {
                @Override public void run() {
                    final String fallback = Credits.fallbackPoster(item);
                    h.post(new Runnable() {
                        @Override public void run() {
                            if (fallback != null && token == showToken && "".equals(cardPosterUrl))
                                prepareCardPoster(item, fallback);
                        }
                    });
                }
            });
            return;
        }
        if (url.equals(cardPosterUrl)) return;
        cardPosterUrl = url;
        Images.get(this).loadCardPoster(url, endCard.posterDecodeHeight(), new Images.Callback() {
            @Override public void onLoaded(Bitmap bitmap) {
                if (token != showToken || !url.equals(cardPosterUrl) || bitmap == null) return;
                cardPoster = bitmap;
                if (cardItem == item) endCard.poster(bitmap);
            }
        });
    }

    private boolean showTrailerEndCard() {
        ShelfItem item = current();
        if (!resumed || pausedAt >= 0 || lowPower || !filmTrailer(item) || backdrop.reportsLive(item)
                || swipeSettle.pending() || appsOrbit != null || watchlistOverlay != null) return false;
        if (cardItem == item) return true;
        if (playerInfoSheet != null) removePlayerInfo(playerInfoSheet);
        if (showingNext()) cancelFullNextCountdown();
        settleHomeWatch(true);
        h.removeCallbacks(rotate);
        h.removeCallbacks(startPreview);
        h.removeCallbacks(playbackTick);
        h.removeCallbacks(collapsePlayback);
        controlsUntil = 0;
        playerFocus.reset();
        cardFocus.reset();
        cardFocus.bookmarkAvailable(watchlistTitle(item) != null);
        cardFocus.feedbackAvailable(true);
        cardCancelled = false;
        cardItem = item;
        cardSound = backdrop.unmuted();
        cardVote = fullscreen ? fullVote : 0;
        backdrop.holdTrailerFrame();
        avatarRing.hidePlayback();
        avatarRing.setLive(false);
        titleBlock.animate().cancel();
        titleBlock.setAlpha(0f);
        if (fullscreen) showPausedTitle(false);
        PillTimeline.Data data = pillData(item);
        String genres = PillTimeline.filmGenres(data.genre, data.label);
        Bitmap still = backdrop.hasArtwork(item.imageUrl) ? backdrop.still() : null;
        endCard.show(still == null ? cardPoster : still, cardPoster, item.title,
                genres == null ? data.label : data.label + " · " + genres);
        updateCardButtons();
        voteWork(item, 0, true);
        if (fullscreen) queueFullCardNext();
        else queueHomeCardNext();
        h.postDelayed(releaseCardPlayer, TrailerEndCard.DISSOLVE_MS);
        islandTick.run();
        return true;
    }

    private final Runnable releaseCardPlayer = new Runnable() {
        @Override public void run() {
            if (cardItem != null && !cardCancelled && !showingNext() && !nextTransition)
                backdrop.stopPreview("trailer card without a queued player");
        }
    };

    private void queueFullCardNext() {
        if (cardItem != current() || cardCancelled || showingNext() || fullNext == null) return;
        startFullNextCountdown(TrailerEndCard.HOLD_MS, TrailerEndCard.HOLD_MS);
    }

    private void queueHomeCardNext() {
        if (cardItem == null || cardItem != current() || cardCancelled || showingNext() || !resumed || pausedAt >= 0)
            return;
        ShelfItem picked = upcomingItem();
        if (picked == null && ranking) return;
        if ((!hasPreview(picked) || feedId(picked).equals(feedId(cardItem))) && items != null) {
            picked = null;
            for (int offset = 1; offset < items.size(); offset++) {
                ShelfItem candidate = items.get((index + offset) % items.size());
                if (!hasPreview(candidate) || feedId(candidate).equals(feedId(cardItem))) continue;
                picked = candidate;
                break;
            }
        }
        if (!hasPreview(picked)) return;
        final ShelfItem next = picked;
        final int token = showToken;
        homeCardNext = next;
        loadPillInfo();
        homeCardNextImage = homeCardThumb = null;
        final Images images = Images.get(this);
        images.loadPortrait(next.imageUrl, pillMetrics.diameter, new Images.Callback() {
            @Override public void onLoaded(Bitmap bitmap) {
                if (token != showToken || homeCardNext != next) return;
                homeCardThumb = bitmap;
                if (homeCardPill && showingNext()) showNextSlot(next, bitmap);
            }
        });
        images.loadStill(next.imageUrl, null, new Images.StillCallback() {
            @Override public void onLoaded(Bitmap bitmap, String source) {
                if (token == showToken && homeCardNext == next) homeCardNextImage = bitmap;
            }
        });
        if (!creatorVideo(next)) backdrop.prepareNext(next, true);
        nextCountdownMs = TrailerEndCard.HOLD_MS;
        nextDeadline = islandNow() + nextCountdownMs;
        h.postAtTime(playHomeCardNext, nextDeadline);
    }

    private final Runnable playHomeCardNext = new Runnable() {
        @Override public void run() {
            if (fullscreen || cardItem == null || cardCancelled || homeCardAdvancing || !resumed || pausedAt >= 0
                    || homeCardNext == null || items == null) return;
            final ShelfItem planned = homeCardNext;
            final ShelfItem outgoing = cardItem;
            final int token = showToken;
            final String profile = AppPrefs.currentId(HomeActivity.this), mode = activeMode(profile);
            homeCardAdvancing = true;
            h.removeCallbacks(this);
            startCardHandoff();
            Runnable promote = new Runnable() {
                @Override public void run() {
                    if (token != showToken || cardItem != outgoing || cardCancelled || !currentScope(profile, mode))
                        return;
                    if (items == null) {
                        cancelCardNext();
                        return;
                    }
                    int found = -1;
                    for (int i = 0; i < items.size(); i++) {
                        ShelfItem candidate = items.get(i);
                        if (hasPreview(candidate) && feedId(planned).equals(feedId(candidate))) {
                            found = i;
                            break;
                        }
                    }
                    if (found < 0) {
                        cancelCardNext();
                        return;
                    }
                    if (items.get(found) != planned) backdrop.discardNextPlayers();
                    if (forYou()) {
                        previewHistory.addLast(feedId(outgoing));
                        while (previewHistory.size() > 30) previewHistory.removeFirst();
                    }
                    index = found;
                    tileState.put(currentPkg, new long[]{index, System.currentTimeMillis()});
                    showCurrent(true, homeCardNextImage);
                }
            };
            if (!creatorVideo(planned) && planned.previewUrl == null && planned.youtubeId != null
                    && backdrop.startPreloadedYouTube(planned.youtubeId, promote, promote)) return;
            promote.run();
        }
    };

    private void startCardHandoff() {
        cardHandoff = true;
        backdrop.trailerHandoff(true, cardSound);
    }

    private void cancelCardNext() {
        if (cardItem == null || cardCancelled) return;
        h.removeCallbacks(releaseCardPlayer);
        cardCancelled = nextCancelled = true;
        cardHandoff = nextTransition = homeCardAdvancing = false;
        homeCardNext = null;
        homeCardNextImage = homeCardThumb = null;
        h.removeCallbacks(playHomeCardNext);
        h.removeCallbacks(playFullNext);
        nextDeadline = nextCountdownMs = 0;
        backdrop.trailerHandoff(false, false);
        backdrop.stopPreview("trailer end card held");
        islandTick.run();
    }

    private void clearTrailerCard() {
        h.removeCallbacks(releaseCardPlayer);
        if (cardItem != null || cardHandoff) {
            h.removeCallbacks(playHomeCardNext);
            h.removeCallbacks(playFullNext);
            if (showingNext()) nextDeadline = nextCountdownMs = 0;
            backdrop.discardNextPlayers();
        }
        backdrop.trailerHandoff(false, false);
        cardItem = homeCardNext = null;
        cardPoster = homeCardNextImage = homeCardThumb = null;
        cardPosterUrl = null;
        cardHandoff = homeCardAdvancing = cardCancelled = false;
        cardFocus.reset();
        endCard.dismiss(false);
    }

    private void renderHomeCardNext() {
        renderCamera(null, null);
        pillProgress.setHome(false);
        pillShow(clockText, false);
        pillShow(genreText, false);
        pillShow(castBox, false);
        pillShow(noticeBox, false);
        showWeather(false);
        showHomeTemperature(false);
        playbackWidth(nextTextWidth);
        pillShow(playbackBox, true);
        pillShow(nextLabel, true);
        pillShow(playbackTitle, true);
        pillShow(playerTitle, false);
        pillShow(pausedSongLine, false);
        pillShow(playerTimes, false);
        pillShow(playbackProgress, false);
        pillShow(playerButtons, false);
        avatarRing.setVisibility(View.INVISIBLE);
        pillShow(nextRing, true);
        nextRing.ringColor(playbackRingColor(cardItem));
        showNextSlot(homeCardNext, homeCardThumb);
    }

    private void updateCardButtons() {
        if (cardItem == null) return;
        LookupTitle item = watchlistTitle(cardItem);
        boolean saved = item != null && watchlistStore.find(item, cardItem.lookupYear(item)) != null;
        endCard.feedback(cardFocus, item != null, saved, cardVote);
    }

    private void activateCardButton(int button) {
        if (cardItem == null || cardItem != current()) return;
        if (button == PlayerButtonFocus.BOOKMARK) toggleWatchlist();
        else if (button == PlayerButtonFocus.LIKE || button == PlayerButtonFocus.DISLIKE)
            voteWork(cardItem, button == PlayerButtonFocus.LIKE ? 1 : -1, true);
    }

    private boolean trailerCardKey(KeyEvent event) {
        int key = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && event.getRepeatCount() == 0;
        boolean ok = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (down && fullscreen) noteFullscreenKey();
        if (ok && cardFocus.routesOk()) {
            if (down) cardFocus.okDown(!first);
            else activateCardButton(cardFocus.okUp(event.isCanceled()));
            updateCardButtons();
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_UP) {
            if (first) {
                if (cardFocus.focused() == PlayerButtonFocus.NONE) cardFocus.enter();
                else cardFocus.leave();
                updateCardButtons();
            }
            return true;
        }
        if (cardFocus.focused() != PlayerButtonFocus.NONE
                && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (down) {
                cardFocus.move(key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                updateCardButtons();
            }
            return true;
        }
        boolean cancel = key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_DPAD_DOWN;
        if ((cancel && !cardCancelled) || ((ok || key == KeyEvent.KEYCODE_MEDIA_NEXT) && showingNext())) {
            if (first) {
                exitKey = key;
                exitDownTime = event.getDownTime();
                if (cancel) {
                    cardFocus.reset();
                    updateCardButtons();
                    cancelCardNext();
                } else if (fullscreen) manualFullNext();
                else playHomeCardNext.run();
            }
            return true;
        }
        if (fullscreen && cancel && first) {
            exitKey = key;
            exitDownTime = event.getDownTime();
            exitFullscreen();
            return true;
        }
        return fullscreen && (ok || cancel || key == KeyEvent.KEYCODE_MEDIA_NEXT
                || key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT);
    }

    /** A trailer ended: go straight to the next item (Apple TV-style), unless you're elsewhere. */
    private int rankedMixEnd = -1;

    private boolean rankAtMixEnd(Runnable ready) {
        if (current() == null || !current().mix() || rankedMixEnd == showToken) return false;
        rankedMixEnd = showToken;
        musicPlanAt = System.currentTimeMillis();
        prepareFullNext(current());
        if (fullNextRanking) fullNextReady = ready;
        return fullNextRanking;
    }

    private void nextAfterPreview() {
        if (!resumed || lowPower || watchlistOverlay != null || items == null || items.size() < 2) return;
        h.removeCallbacks(rotate);
        advancePreview();
    }

    private void trackPreviewStart() {
        if (!resumed || current() == null) return;
        watchedItem = current();
        homeMixTrack = null;
        watchedTile = currentPkg;
        watchedStarted = islandNow();
        homeSegment = !fullscreen && pausedAt < 0;
        homePosition = 0;
        homeSampleSince = 0;
        watchLength = 0;
        homeMusicLength = 0;
        dockSongQualified = false;
        dockSongProgressSent = false;
        if (musicItem(watchedItem)) warmMusicDetails(watchedItem);
        if (!fullscreen && pausedAt < 0) {
            if (watchedItem.music()) musicPlanAt = System.currentTimeMillis();
            if (replayPosition < 0) feedSignal(ForYou.Signal.IMPRESSION, 1);
            if (watchedItem.music()) planNext();
        }
    }

    // ---- full-screen watch tracking: how much of each video was actually seen ----------------

    private HistoryDb.Attempt fullAttempt;
    private int lastFullGeneration;
    private String fullSessionProfile, fullSessionMode;
    private long fullActivitySampleAt;

    private String activeMode(String profile) {
        return viewingMode != null && profile.equals(viewingModeProfile) ? viewingMode.id
                : ModePrefs.get(this, profile).active.id;
    }

    private boolean currentScope(String profile, String mode) {
        return profile.equals(AppPrefs.currentId(this)) && mode.equals(activeMode(profile));
    }

    private void beginFull() {
        ShelfItem item = current();
        if (!fullscreen || !resumed || pausedAt >= 0 || fullAttempt != null || item == null || !hasPreview(item)) return;
        int generation = backdrop.playbackGeneration();
        if (lastFullGeneration == generation) return;
        lastFullGeneration = generation;
        String profile = AppPrefs.currentId(this);
        final long duration = backdrop.fullDuration();
        final HistoryDb.Attempt attempt = new HistoryDb.Attempt(profile, activeMode(profile), currentPkg, item,
                System.currentTimeMillis(), backdrop.fullPosition(), duration, backdrop.nativePreviewUrl());
        fullAttempt = attempt;
        fullItemStarted = true;
        if (measuredNextId != null && measuredNextId.equals(feedId(item))) {
            android.util.Log.i("HomeLauncher", "next response: outcome=playing elapsed_ms="
                    + (islandNow() - manualNextStartedAt));
            measuredNextId = null;
        }
        attempt.replay = replayPosition >= 0;
        if (!attempt.replay) attempt.recommendedAt = fullRecommendedAt;
        fullRecommendedAt = 0;
        final Discovery.Tag tag = fullDiscoveryTag;
        final boolean explanationSlot = !attempt.replay && explanationSlots.next();
        final int token = showToken;
        if (item.music()) musicPlanAt = attempt.started;
        fullActivitySampleAt = islandNow();
        final boolean rank = forYou();
        final String show = KindGlyph.TV.equals(item.kind()) && (rank || AppPrefs.p(this).getBoolean(IslandInfo.EPISODES, false))
                ? item.title : null;
        ForYouStore.submit(this, attempt.profile, attempt.mode, true, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                ForYou.Item entry = features(HomeActivity.this, attempt.item, attempt.tile, DayPart.NEUTRAL,
                        true, attempt.profile, attempt.mode);
                String day = attempt.item.music() ? MusicSequence.day(attempt.started) : null;
                feed.full.musicStarted(entry, attempt.started);
                String session = day == null ? null : beginMusic(feed, attempt.profile, attempt.mode, day, attempt.started);
                if (attempt.replay) {
                    if (feed.full.replayed(attempt.id) && !privateMusicAttempt(attempt))
                        HistoryDb.get(HomeActivity.this).start(attempt, duration, entry.genre, day, session, entry.recording);
                    return;
                }
                if (!feed.full.shown(entry, attempt.id, attempt.started)) return;
                if (entry.recording != null) feed.full.musicHeard(entry,
                        ModePrefs.musicWindow(HomeActivity.this, attempt.profile, attempt.mode, attempt.started));
                if (!privateMusicAttempt(attempt))
                    android.util.Log.d("HomeLauncher", "rotation shown: id=" + entry.id + " parent=" + entry.parent
                            + " app=" + attempt.tile + " mode=" + attempt.mode);
                Discovery.Tag burst = feed.full.musicDiscoveryTag(entry);
                Discovery.Tag validated = burst == null ? validDiscoveryTag(feed, tag) : burst;
                if (burst == null && entry.radio != null) {
                    ModeTastes tastes = ModePrefs.tastes(HomeActivity.this, attempt.profile, attempt.mode);
                    MusicTaste taste = new MusicTaste(tastes.artists, feed, rank, attempt.started);
                    Discovery.Tag evidence = MusicRadio.tag(entry.radio, attempt.started,
                            tag == null ? null : tag.strategy, taste.seeds);
                    if (evidence != null) validated = evidence;
                }
                attempt.discovery = validated;
                if (!privateMusicAttempt(attempt))
                    HistoryDb.get(HomeActivity.this).start(attempt, duration, entry.genre, day, session, entry.recording);
                final String explanation = validated != null && (explanationSlot || burst != null) ? validated.explanation() : null;
                if (explanation != null) h.post(new Runnable() { @Override public void run() {
                    if (fullscreen && fullAttempt == attempt && showToken == token
                            && currentScope(attempt.profile, attempt.mode)) discoveryExplanation = explanation;
                } });
                if (attempt.item.music()) {
                    h.post(new Runnable() { @Override public void run() {
                        if (!entry.shared && current() == attempt.item && currentScope(attempt.profile, attempt.mode))
                            feeds.music.followSong(HomeActivity.this, feeds, attempt.profile, attempt.mode, entry);
                    } });
                    if (attempt.item.mix()) h.post(new Runnable() { @Override public void run() {
                        if (current() == attempt.item && currentScope(attempt.profile, attempt.mode))
                            feeds.music.mixStarted(HomeActivity.this, feeds, attempt.profile, attempt.mode, attempt.item);
                    } });
                    rememberMusicSeen(attempt.profile, attempt.mode, attempt.item, attempt.started);
                    if (rank && !entry.shared) rememberMusic(feed, attempt.item);
                }
                if (entry.shared) return;
                if (rank) feed.record(entry, ForYou.Signal.FULL_PLAYING, 1, attempt.started, show);
                else feed.recordShow(entry.id, ForYou.Signal.FULL_PLAYING, attempt.started, show);
            }
        });
    }

    private static Discovery.Tag validDiscoveryTag(ForYou feed, Discovery.Tag tag) {
        if (tag != null && (tag.reasonType == Discovery.Reason.LIKED && feed.vote(tag.anchorId) <= 0
                || tag.reasonType == Discovery.Reason.MUSIC_SEED || tag.reasonType == Discovery.Reason.MUSIC_RELEASE))
            return new Discovery.Tag(tag.strategy, null, null, null, null, null);
        return tag;
    }

    private static boolean privateMusicAttempt(HistoryDb.Attempt attempt) {
        return attempt.item.music() && !attempt.item.mix() && MusicRules.privatePlayback(attempt.mode);
    }

    private void rememberMusicSeen(String profile, String mode, ShelfItem item, long now) {
        String scope = ModeTastes.scope(profile, mode);
        DailyRotation day = rotation(this, scope, MusicRules.PACKAGE);
        day.musicSeen(item.youtubeId, now);
        saveRotation(scope, MusicRules.PACKAGE, day);
    }

    private static void rememberMusic(ForYou feed, ShelfItem item) {
        try { feed.rememberMusic(feedId(item), item.toJson().toString()); }
        catch (Exception e) { android.util.Log.w("HomeLauncher", "Could not encode music play", e); }
    }

    private void sampleFull() {
        final HistoryDb.Attempt attempt = fullAttempt;
        if (attempt == null || attempt.item != current() || pausedAt >= 0 || !backdrop.previewing()) return;
        long position = backdrop.fullSamplePosition();
        if (position < 0) attempt.playback.discontinuity();
        else {
            long played = attempt.playback.playedMs;
            attempt.playback.sample(position, backdrop.fullDuration());
            if (attempt.replay) return;
            if (attempt.playback.playedMs > played && attempt.item.mix())
                sampleMixTrack(attempt, position);
            final boolean active = attempt.playback.playedMs > played && islandNow() - fullActivitySampleAt >= 60_000;
            final boolean qualified = attempt.item.music() && !attempt.item.mix() && attempt.item.musicSharedFrom == null
                    && played < 30_000 && attempt.playback.playedMs >= 30_000;
            if (active || qualified) {
                if (active) fullActivitySampleAt = islandNow();
                final long now = System.currentTimeMillis();
                ForYouStore.submit(this, attempt.profile, attempt.mode, qualified, new ForYouStore.Work() {
                    @Override public void run(ForYou feed) {
                        if (active) feed.full.active(now, attempt.item.music());
                        if (qualified) feed.full.songPlayed(rotationFeatures(attempt.item, attempt.tile, DayPart.NEUTRAL),
                                attempt.id, now);
                    }
                });
            }
            if (!attempt.musicProgressSent && attempt.item.music() && !attempt.item.mix()
                    && attempt.item.musicSharedFrom == null && attempt.playback.fraction() >= .7) {
                attempt.musicProgressSent = true;
                queueMusicProgress(attempt.item, attempt.tile, attempt.profile, attempt.mode, attempt.playback.fraction());
            }
        }
    }

    private void sampleMixTrack(final HistoryDb.Attempt attempt, long position) {
        MixTracklist list = attempt.item.mixTracklist;
        final MixTracklist.Track track = list == null ? null : list.at(position, attempt.playback.durationMs);
        if (track == attempt.lastMixTrack) return;
        attempt.lastMixTrack = track;
        if (track != null && !avoidMixTrack(attempt.profile, attempt.mode, track))
            rememberMixTrack(attempt.profile, attempt.mode, track.recordingKey);
    }

    private void rememberMixTrack(String profile, String mode, final String recordingKey) {
        final long now = System.currentTimeMillis();
        final MusicSequence.Window window = ModePrefs.musicWindow(this, profile, mode, now);
        ForYouStore.submit(this, profile, mode, true, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                feed.full.heardInMix(recordingKey, now);
                feed.full.musicHeard(recordingKey, window);
            }
        });
    }

    private void settleFull(final FullPlayback.Reason reason, final Integer code, final boolean disliked) {
        final HistoryDb.Attempt attempt = fullAttempt;
        if (attempt == null) return;
        sampleFull();
        fullAttempt = null;
        final long now = System.currentTimeMillis();
        final FullPlayback.Completion completion = attempt.playback.completion(reason, disliked, attempt.item.mix());
        final boolean skip = attempt.playback.skipped(reason, disliked);
        final boolean completed = completion == FullPlayback.Completion.COMPLETED;
        final boolean learnSession = forYou() && !disliked && reason != FullPlayback.Reason.ERROR;
        final boolean score = forYou() && (attempt.item.musicSharedFrom == null
                ? skip || completion != null && completion != FullPlayback.Completion.OPENED : completed);
        ForYouStore.submit(this, attempt.profile, attempt.mode, score || skip
                || completion == FullPlayback.Completion.COMPLETED || attempt.item.music(), new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                ForYou.Item entry = features(HomeActivity.this, attempt.item, attempt.tile, DayPart.NEUTRAL,
                        true, attempt.profile, attempt.mode);
                if (privateMusicAttempt(attempt) && feed.full.hasAttempt(attempt.id)
                        && reason != FullPlayback.Reason.ERROR)
                    feed.full.privateListen(entry, attempt.started, attempt.playback, completed, skip);
                if (attempt.replay) {
                    if (!privateMusicAttempt(attempt))
                        HistoryDb.get(HomeActivity.this).settle(attempt, now, completion, reason, code);
                    return;
                }
                boolean changed = feed.full.settled(entry, attempt.id, now, completion, skip, attempt.playback.playedMs);
                if (learnSession && !entry.shared && feed.full.hasAttempt(attempt.id)
                        && (completed || attempt.playback.playedMs > 0))
                    feed.full.sessionListen(entry, attempt.playback.fraction(), skip, now);
                if (changed && completed && entry.shared) {
                    if (score) rememberMusic(feed, attempt.item);
                    feed.full.musicProgress(entry, now, false, 1);
                }
                if (changed && score && entry.recording != null && completed)
                    musicTasteChanged(attempt.profile, attempt.mode);
                boolean privateMusic = privateMusicAttempt(attempt);
                if (privateMusic && !feed.full.hasAttempt(attempt.id)) return;
                if (!privateMusic && !HistoryDb.get(HomeActivity.this).settle(attempt, now, completion, reason, code)) return;
                if (feed.full.hasAttempt(attempt.id) && !completed
                        && feed.full.musicInterrupted(entry, now, attempt.playback.fraction(), skip,
                            disliked || feed.vote(entry.id) < 0, reason))
                    rememberMusic(feed, attempt.item);
                if (!privateMusic && completion == FullPlayback.Completion.COMPLETED)
                    feed.discovery.remember(entry.id, entry.discoveryIdentity);
                if (attempt.discovery != null && !privateMusic)
                    android.util.Log.i("HomeLauncher", "discovery playback: strategy=" + Discovery.name(attempt.discovery.strategy)
                            + " duration_ms=" + attempt.playback.playedMs + " outcome="
                            + (skip ? "early_skip" : Discovery.name(reason)) + " completion=" + Discovery.name(completion));
                if (!attempt.item.music() && completion == FullPlayback.Completion.COMPLETED) {
                    String scope = ModeTastes.scope(attempt.profile, attempt.mode);
                    DailyRotation day = rotation(HomeActivity.this, scope, attempt.tile);
                    day.watchedInFull(feedId(attempt.item));
                    saveRotation(scope, attempt.tile, day);
                }
                if (!score) return;
                if (skip) {
                    if (entry.recording == null) feed.record(entry, ForYou.Signal.FULL_SKIP, 1, now);
                } else feed.record(entry, ForYou.Signal.FULL_PROGRESS,
                        completion == FullPlayback.Completion.COMPLETED ? 1
                                : completion == FullPlayback.Completion.MOSTLY && attempt.item.mix() ? .5
                                : attempt.playback.fraction(), now);
            }
        });
    }

    private int playbackRingColor(ShelfItem item) {
        return "com.google.android.youtube.tv".equals(currentPkg)
                || creatorVideo(item) || item != null && item.youtubeCreator() ? AvatarRing.YOUTUBE : AvatarRing.PLAYBACK;
    }

    private boolean updateLiveRing() {
        ShelfItem item = current();
        boolean live = videoShowing && pillPlaybackStarted && backdrop.reportsLive(item);
        avatarRing.indicatorColor(playbackRingColor(item));
        avatarRing.setLive(live && resumed && pausedAt < 0 && !lowPower
                && (!fullscreen || fullPillMode == COMPACT || fullPillMode == PAUSED));
        return live;
    }

    private void updatePlaybackRing(boolean live) {
        boolean show = videoShowing && pillPlaybackStarted && !live && !lowPower
                && (!fullscreen || fullPillMode == COMPACT || fullPillMode == PAUSED);
        long duration = show ? backdrop.fullDuration() : 0;
        if (duration > 0)
            avatarRing.setPlayback(backdrop.fullPosition() / (float) duration, backdrop.playbackPaused());
        else avatarRing.hidePlayback();
    }

    // While a video plays and nothing moves, the dock and pill sit on cached layers so video frames don't redraw them.
    // But when the remote moves focus or opens the controls, re-rendering those big cached layers every animation
    // frame is slower than drawing directly (seen 2026-11-20: laggy dock swipes and pill controls). So drop the
    // caches on any key press and restore them once things have settled.
    private static final long SETTLE_MS = 900;
    private boolean layersCached;

    private final Runnable restoreLayers = new Runnable() {
        @Override public void run() { cacheStaticLayers(videoShowing); }
    };

    // Pre-build the dock tiles' lists while the remote is idle, one tile per idle slot, so swiping never pays for it.
    private static final long WARM_IDLE_MS = 2_500;
    private long warmKeyAt;

    private final Runnable warmItems = new Runnable() {
        @Override public void run() {
            if (!resumed || fullscreen) return;
            long idle = android.os.SystemClock.uptimeMillis() - warmKeyAt;
            if (idle < WARM_IDLE_MS) { h.postDelayed(this, WARM_IDLE_MS - idle); return; }
            for (String pkg : dockPkgs) {
                if (feeds.itemsCached(pkg)) continue;
                feeds.itemsFor(pkg);
                h.postDelayed(this, 400);
                return;
            }
        }
    };

    private void warmItemsSoon() {
        h.removeCallbacks(warmItems);
        h.postDelayed(warmItems, WARM_IDLE_MS);
    }

    private void interacting() {
        warmKeyAt = android.os.SystemClock.uptimeMillis();
        h.removeCallbacks(restoreLayers);
        cacheStaticLayers(false);
        if (videoShowing) h.postDelayed(restoreLayers, SETTLE_MS);
    }

    private void cacheStaticLayers(boolean cache) {
        if (cache != layersCached) {
            layersCached = cache;
            pillView.cacheContent(cache);
        }
        int dockLayerType = cache && !fullscreen ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE;
        if (dockLayer.getLayerType() != dockLayerType) dockLayer.setLayerType(dockLayerType, null);
    }

    private void onVideoShowing(boolean showing) {
        videoShowing = showing;
        h.removeCallbacks(restoreLayers);
        if (showing) h.postDelayed(restoreLayers, SETTLE_MS);
        else cacheStaticLayers(false);
        h.removeCallbacks(playbackTick);
        if (!showing) {
            avatarRing.hidePlayback();
            avatarRing.setLive(false);
        }
        if (showing && current() != null) {
            if (cardHandoff) {
                cardHandoff = false;
                backdrop.trailerHandoff(false, false);
                endCard.dismiss(true);
            }
            beginFull();
            if (current().mix()) {
                String profile = AppPrefs.currentId(this);
                feeds.music.mixStarted(this, feeds, profile, activeMode(profile), current());
            }
            if (!pillPlaybackStarted) {
                lengthLogged = false;
                avatarRing.finishLoading();
                learnLoad(current());
                pillPlaybackStarted = true;
                if (musicItem(current())) {
                    if (!current().mix()) {
                        boolean due = musicLiveCadence.due();
                        musicLiveCadence.started(MusicVideoSearch.live(current()));
                        if (due != musicLiveCadence.due()) {
                            if (musicLiveCadence.due()) unavailableMusic.evictAll();
                            if (fullscreen && !showingNext() && !nextTransition && !nextCancelled
                                    && fullNextReady == null && fullNextRecovery == null) {
                                clearFullNext();
                                rankFullNext(current());
                            } else if (!fullscreen && !advanceWhenRanked) planNext();
                        }
                    }
                    warmMusicDetails(current());
                    if (fullscreen || MusicRules.PACKAGE.equals(currentPkg)) scheduleReservePlan(3_000);
                }
                pillRevealedAt = islandNow();
                long sinceFocus = pillRevealedAt - pillFocusAt;
                pillTimeline.reveal(sinceFocus);
                h.removeCallbacks(pillArrival);
                if (!fullscreen && !swipeSettle.pending()) showPillState(pillTimeline.intro(pillData(current()), sinceFocus));
            }
            updateLiveRing();
            h.post(playbackTick);
        }
        if (fullscreen) {
            fadeFullscreenScrim(!showing, Motion.FADE);
            h.removeCallbacks(playbackTick);
            h.post(playbackTick);
            return;
        }
        if (lowPower) titleBlock.setAlpha(titleAlpha());
        else com.homeswitch.motion.Motion.fade(titleBlock, titleAlpha(), Motion.FADE, null);
    }

    private float titleAlpha() {
        if (fullscreen || videoShowing || endCard.getVisibility() == View.VISIBLE) return 0f;
        return inApps ? 0.35f : 1f;
    }

    private void showTitle(final ShelfItem it) {
        titleBlock.animate().cancel();
        com.homeswitch.motion.Motion.propertyAnimator(titleBlock).alpha(0f).setDuration(180).withEndAction(new Runnable() {
            @Override public void run() {
                if (it == null) { title.setText(""); subtitle.setText(""); logo.setImageDrawable(null); return; }
                title.setText(it.title == null ? "" : it.songDisplayTitle().toUpperCase(java.util.Locale.ROOT));
                // Xiaomi TV+ shows just the title: never which YouTube channel a video came from.
                boolean noSource = "com.mitv.tvhome.mitvplus".equals(currentPkg);
                subtitle.setText(noSource ? "" : it.subtitle);
                subtitle.setVisibility(noSource ? View.GONE : View.VISIBLE);
                logo.setImageDrawable(null);
                logo.setVisibility(View.GONE);
                title.setVisibility(View.VISIBLE);
                if (!fullscreen) {
                    titleBlock.setTranslationY(dp(6));
                    com.homeswitch.motion.Motion.propertyAnimator(titleBlock).alpha(titleAlpha()).translationY(0)
                            .setDuration(Motion.FADE).setInterpolator(Motion.EASE).start();
                }
                if (it.logoUrl != null) {
                    final int my = showToken;
                    Images.get(HomeActivity.this).load(it.logoUrl, new Images.Callback() {
                        @Override public void onLoaded(Bitmap b) {
                            if (b == null || my != showToken) return;
                            logo.setImageBitmap(b);
                            logo.setVisibility(View.VISIBLE);
                            title.setVisibility(View.GONE);
                        }
                    });
                }
            }
        }).start();
    }

    /**
     * No content for this app: a soft colour wash made from the app's own artwork
     * (drawn tiny, then stretched with filtering, which blurs it for free).
     */
    private void showAmbient(final String pkg, final int token) {
        Bitmap cached = ambientArt.get(pkg);
        if (cached != null) { showPillArtwork(cached, null); return; }
        Drawable source = appArt.get(pkg);
        final Drawable.ConstantState state = source == null ? null : source.getConstantState();
        if (state == null) { showPillArtwork(null, null); return; }
        artworkWorker.execute(new Runnable() { @Override public void run() {
            final Bitmap bitmap = ambient(state.newDrawable().mutate());
            runOnUiThread(new Runnable() { @Override public void run() {
                if (isDestroyed()) return;
                if (appArt.get(pkg) == source) ambientArt.put(pkg, bitmap);
                if (resumed && token == showToken) showPillArtwork(bitmap, null);
            } });
        } });
    }

    private static Bitmap ambient(Drawable d) {
        Bitmap small = Bitmap.createBitmap(8, 5, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(small);
        c.drawColor(Color.rgb(18, 18, 22));
        d.setBounds(-2, -1, 10, 6);
        d.draw(c);
        // Cap brightness so white logos (YouTube) can't flood the screen: just a glow of the colours.
        for (int y = 0; y < small.getHeight(); y++) for (int x = 0; x < small.getWidth(); x++) {
            int px = small.getPixel(x, y);
            int r = Color.red(px), g = Color.green(px), b = Color.blue(px);
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            float k = mx - mn < 40 ? 0.16f : 0.38f;   // greys and whites go very dark; colours keep a little life
            small.setPixel(x, y, Color.rgb((int) (r * k) + 8, (int) (g * k) + 8, (int) (b * k) + 10));
        }
        Bitmap mid = Bitmap.createScaledBitmap(small, 32, 20, true);
        return Bitmap.createScaledBitmap(mid, 480, 270, true);
    }

    // ---- full screen -------------------------------------------------------------------

    private void focusDock() {
        int i = 0;
        String target = currentPkg;
        for (int j = 0; j < dock.getChildCount(); j++) if (target.equals(dock.getChildAt(j).getTag())) i = j;
        View v = dock.getChildAt(Math.min(i, dock.getChildCount() - 1));
        if (v == null) return;
        v.requestFocus();
        showApps(false);
    }

    private void checkPillLabelLayout(final MorphText label, final String name) {
        label.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int l, int t, int r, int b,
                                                  int oldL, int oldT, int oldR, int oldB) {
                android.text.Layout layout = label.getLayout();
                if (!FrameDebug.enabled() || layout == null || !label.isShown() || label.length() == 0) return;
                android.util.Log.i("HomeLauncher", "DEBUG_FRAMES pill fit=" + name + " widthPx=" + label.getWidth()
                        + " heightPx=" + label.getHeight() + " textHeightPx=" + layout.getHeight()
                        + " ellipsis=" + layout.getEllipsisCount(0));
            }
        });
    }

    private MorphText pillText() {
        MorphText text = new MorphText(this);
        text.morphDuration((int) Island.MORPH_MS);
        return text;
    }

    private MorphText playbackLabel(float size, int color, int width) {
        MorphText label = pillText();
        label.setIncludeFontPadding(false);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        label.setTextColor(color);
        label.fitWithin(width, 1);
        return label;
    }

    private TextView timeLabel(Typeface typeface, int color) {
        TextView label = new TextView(this);
        label.setIncludeFontPadding(false);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        label.setTextColor(color);
        label.setTypeface(typeface);
        label.setFontFeatureSettings("tnum");
        label.setSingleLine(true);
        return label;
    }

    private void fadeFullscreenScrim(boolean show, int duration) {
        if (show) scrim.setVisibility(View.VISIBLE);
        if (scrim.getVisibility() != View.VISIBLE) return;
        com.homeswitch.motion.Motion.fadeDirect(scrim, show ? 1f : 0f, duration, show ? null : new Runnable() {
            @Override public void run() { scrim.setVisibility(View.INVISIBLE); }
        });
    }

    private void moveFullscreenChrome(boolean away) {
        boolean reduced = MorphText.reduced(this);
        int duration = reduced ? Motion.REDUCED : Backdrop.FULL_MOTION_MS;
        fadeFullscreenScrim(!away || !videoShowing, duration);
        for (View view : new View[]{shelf, titleBlock}) {
            view.animate().cancel();
            float y = away && !reduced ? dp(260) : 0;
            com.homeswitch.motion.Motion.transform(view, 0, y, 1, duration, reduced);
            com.homeswitch.motion.Motion.fadeDirect(view, away ? 0 : view == shelf ? 1 : titleAlpha(), duration, null);
        }
    }

    private void enterFullscreen() {
        finishDockLoading();
        ShelfItem item = current();
        if (item == null) return;
        if (item.music() && (approvedMusicPreview != showToken || approvedMusicItem != item)
                && !backdrop.previewing()) {
            checkMusicPreview(true);
            return;
        }
        sampleHomeWatch();
        homeSegment = false;
        if (hasPreview(item) && !Feeds.PREVIEW_OFF.equals(feeds.previewMode()))
            recordSignal(item, currentPkg, ForYou.Signal.FULLSCREEN, 1);
        if (item.music() && !backdrop.previewing()) musicPlanAt = System.currentTimeMillis();
        fullscreen = true;
        cacheStaticLayers(layersCached);
        fullBack.clear();
        replayPosition = -1;
        fullItemStarted = false;
        dislikeEndedNaturally = false;
        if (musicItem(item)) warmMusicDetails(item);
        fullSessionProfile = AppPrefs.currentId(this);
        fullSessionMode = activeMode(fullSessionProfile);
        discoveryExplanation = null;
        fullDiscoveryTag = null;
        fullRecommendedAt = 0;
        trailerPillCycle.reset();
        failedFullNext.clear();
        ++fullView;
        lastFullGeneration = -1;
        updateWatchlistCircle();
        scheduleIdleCheck();
        fullEnteredAt = islandNow();
        h.removeCallbacks(listeningModeExpired);
        listeningModeUntil = musicPlayer(item) ? fullEnteredAt + 15_000 : 0;
        fullListeningModeLabel = listeningModeUntil == 0 ? null
                : ModePrefs.listeningMode(this, fullSessionProfile, fullSessionMode).label;
        if (listeningModeUntil != 0) h.postAtTime(listeningModeExpired, listeningModeUntil);
        fullChannelName = false;
        fullVariant = -1;
        h.removeCallbacks(channelNameTick);
        h.removeCallbacks(channelPhotoTick);
        h.postDelayed(channelPhotoTick, CHANNEL_AFTER_MS);
        h.postDelayed(channelNameTick, CHANNEL_AFTER_MS + 4_000 + rankingRandom.nextInt(8_000));
        ++highlightRequest;
        playerCaptions = AppPrefs.p(this).getBoolean(PLAYER_CAPTIONS, false);
        backdrop.setCaptions(playerCaptions);
        pillView.playerStyle(true, false);
        backdrop.setFullscreen(true);
        backdrop.enterSound(item.previewUrl == null && item.youtubeId != null);
        if (videoShowing) beginFull();
        loadFullVote();
        retargetPillPalette(0);
        pillProgress.setVisibility(View.INVISIBLE);
        prepareFullNext(item);
        noteFullscreenKey();
        moveFullscreenChrome(true);
        hint.animate().cancel();
        hint.setAlpha(0);
        h.removeCallbacks(startPreview);
        h.removeCallbacks(rotate);
        if (!backdrop.previewing()) {
            resetPreviewFailure();
            startPreview.run();
        }
        h.removeCallbacks(playbackTick);
        h.post(playbackTick);
    }

    private void exitFullscreen() {
        closeMusicQueue();
        closeLikedSongs();
        clearManualNextStatus();
        if (artistScreenSaver != null) artistScreenSaver.reset();
        settleFull(FullPlayback.Reason.EXIT, null, false);
        cancelDislikeAdvance();
        if (!fullscreen) return;
        endFullSession();
        h.removeCallbacks(listeningModeExpired);
        listeningModeUntil = 0;
        fullListeningModeLabel = null;
        if (cardItem != null) cancelCardNext();
        else if (cardHandoff) clearTrailerCard();
        fullscreen = false;
        fullBack.clear();
        replayPosition = -1;
        ++fullView;
        updateWatchlistCircle();
        playerFocus.reset();
        updatePlayerButtons();
        if (playerInfoSheet != null) removePlayerInfo(playerInfoSheet);
        scheduleIdleCheck();
        h.removeCallbacks(channelNameTick);
        h.removeCallbacks(channelPhotoTick);
        fullChannelName = false;
        showPausedTitle(false);
        if (nextTransition) backdrop.cancelArtworkFade();
        clearFullNext();
        cancelFromStart();
        controlsUntil = seekDisplayUntil = 0;
        h.removeCallbacks(collapsePlayback);
        h.removeCallbacks(dimFullscreenPill);
        pillGroup.animate().cancel();
        pillGroup.setAlpha(1);
        fullscreenOpacity = 1f;
        backdrop.setFullscreen(false);
        pillRevealPosition = -1;
        pillTimeline.reset();
        if (backdrop.playbackPaused()) backdrop.togglePlaybackPause();
        backdrop.leaveSound();
        homeSegment = backdrop.previewing() && watchedItem != null;
        homePosition = -1;
        sampleHomeWatch();
        avatarRing.setVisibility(View.VISIBLE);
        pillProgress.setVisibility(View.VISIBLE);
        retargetPillPalette(sampledPillAlpha);
        pillView.swap();
        pillShow(playbackBox, false);
        hidePausedSongLine();
        pillShow(playerButtons, false);
        pillShow(nextRing, false);
        fullPillMode = -1;
        playerLayout(false);
        renderIsland(islandShown, islandExpanded);
        islandTick.run();
        moveFullscreenChrome(false);
        com.homeswitch.motion.Motion.propertyAnimator(hint).alpha(hintVisible ? 1f : 0f).setDuration(Motion.FADE).start();
        fadeDockScrim(1f);
        h.removeCallbacks(playbackTick);
        if (videoShowing) h.post(playbackTick);
        View focused = getCurrentFocus();
        if (focused == null || focused.getParent() != dock || !currentPkg.equals(focused.getTag())) focusDock();
    }

    private void endFullSession() {
        if (fullSessionProfile == null) return;
        ForYouStore.submit(this, fullSessionProfile, fullSessionMode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) { feed.full.endSession(); }
        });
        fullSessionProfile = fullSessionMode = null;
    }

    private void noteFullscreenKey() {
        fullKeyAt = islandNow();
        h.removeCallbacks(dimFullscreenPill);
        fadeFullscreenPill(1f);
        h.postDelayed(dimFullscreenPill, 5_000);
    }

    private float fullscreenOpacity = 1f;

    private void fadeFullscreenPill(float opacity) {
        if (fullscreenOpacity == opacity) return;
        int duration = opacity > fullscreenOpacity ? Island.FADE_IN_MS : Island.FADE_OUT_MS;
        fullscreenOpacity = opacity;
        com.homeswitch.motion.Motion.propertyAnimator(pillGroup).withLayer().alpha(opacity)
                .setDuration(MorphText.reduced(this) ? Motion.REDUCED : duration)
                .setInterpolator(Motion.EASE).start();
    }

    private final Runnable dimFullscreenPill = new Runnable() {
        @Override public void run() {
            if (fullscreen && fullPillMode == COMPACT) fadeFullscreenPill(.7f);
        }
    };

    private final Runnable collapsePlayback = new Runnable() {
        @Override public void run() {
            if (listeningCursor >= 0) return;
            // Idle controls tuck themselves away, even with a button selected (Apple TV style).
            if (islandNow() >= controlsUntil && playerInfoSheet == null && dislikeAdvance == null
                    && !playerFocus.ownsOk() && playerFocus.focused() != PlayerButtonFocus.NONE) {
                playerFocus.leave();
                updatePlayerButtons();
            }
            islandTick.run();
        }
    };

    private boolean showingNext() { return nextDeadline != 0; }

    private boolean renderedFullFailure;
    private String renderedFullGenre, renderedChannelName, renderedTrailerText, renderedTrailerRating;
    private boolean renderedRowFocused, renderedInfoLine;
    /** Opened from the collapsed pill with ◀/▶ (or ⏮/⏭): the song info stays on top until the tray opens. */
    private boolean playerInfoLine;
    private Bitmap renderedChannelPhoto;
    private SongDetails renderedSongDetails;
    private MixTracklist.Track renderedMixTrack, detailsMixTrack;
    private SongDetailsCache.Recording detailsMixRecording;
    private String renderedMusicHeading;
    private boolean renderedLive, playerLayout, renderedPausedTimes;
    private static final int PAUSED_SONG_EXIT_MS = 170;
    private long pausedSongHideAt;
    private final Runnable finishPausedSongHide = new Runnable() {
        @Override public void run() { islandTick.run(); }
    };

    private String renderedTrailerKind;
    private boolean loggedTrailerDisagreement;

    private MetadataConsensus.Result trailerResult(ShelfItem item) {
        String key = pillKey(item);
        PillInfo info = pillInfo.get(key);
        if (freshPillInfo(info, item)) return info.credits.consensus;
        return trailerProgress.get(key);
    }

    private String pillKind(ShelfItem item) {
        if (item == null) return KindGlyph.VIDEO;
        if (!filmTrailer(item)) return item.kind();
        MetadataConsensus.Result evidence = trailerResult(item);
        return evidence == null || evidence.kind == null ? KindGlyph.VIDEO : evidence.kind;
    }

    private void logTrailerPhases(ShelfItem item, MetadataConsensus.Result result) {
        String title = item.title == null ? "" : item.title.replace('"', '\'').replaceAll("[\\r\\n]", " ");
        String kind = result == null || result.kind == null ? "?" : result.kind;
        String year = result == null || result.year <= 0 ? "-" : Integer.toString(result.year);
        String genre = result == null || result.genres == null ? "-" : result.genres;
        String rating = result == null || result.rating == null ? "-" : result.rating;
        String source = result == null || result.ratingSource == null ? "-" : result.ratingSource;
        android.util.Log.d("HomeLauncher", "pill info: title=\"" + title + "\" kind=" + kind
                + "(" + (result == null ? 0 : result.kindSources) + ") year=" + year
                + "(" + (result == null ? 0 : result.yearSources) + ") genre=" + genre
                + "(" + (result == null ? 0 : result.genreSources) + ") rating=" + rating
                + "(" + source + ") phasesShown=" + trailerPillCycle.phasesShown()
                + (result != null && result.disagreement ? " disagreement movie=" + result.movieSources
                        + " tv=" + result.tvSources : ""));
    }

    private ImageView previousButton;
    private FrameLayout nextButtonSlot;

    /** Swap the circle's artwork for Previous (and show Next) with a soft scale-and-fade, Apple-style. */
    private boolean transportShown, transportWanted, previousShown;

    private boolean queuePreviousWanted() { return musicQueuePanel != null && !queueTracks.isEmpty(); }

    private void alignPlaybackTransport() {
        float previousOffset = 0f, nextOffset = 0f;
        float artworkCenter = -1f;
        if (playbackProgress.getVisibility() == View.VISIBLE && playbackProgress.getHeight() > 0) {
            float barCenter = playbackBox.getTop() + playbackProgress.getTop() + playbackProgress.getHeight() * .5f;
            if (transportShown) {
                View slot = (View) previousButton.getParent();
                previousOffset = barCenter - slot.getTop() - previousButton.getTop() - previousButton.getHeight() * .5f;
                nextOffset = barCenter - nextButtonSlot.getTop() - nextButtonSlot.getHeight() * .5f;
            } else if (queueBrowsing || queuePreviousWanted()) artworkCenter = barCenter;
        }
        pillView.leadingSlotCenter(artworkCenter);
        previousButton.setTranslationY(previousOffset);
        nextButtonSlot.setTranslationY(nextOffset);
    }

    private void transportButtons(boolean on) {
        boolean showPrevious = on || queuePreviousWanted();
        if (transportShown != on) {
            transportShown = on;
            showTransportButton(nextButtonSlot, on);
        }
        if (previousShown == showPrevious) return;
        previousShown = showPrevious;
        showTransportButton(previousButton, showPrevious);
        for (View view : new View[]{pillSlot, pillIndicatorSlot}) {
            view.animate().cancel();
            view.animate().alpha(showPrevious ? 0f : 1f).setDuration(showPrevious ? 160 : 220)
                    .setInterpolator(Motion.EASE).start();
        }
    }

    private void showTransportButton(View view, boolean show) {
        view.animate().cancel();
        view.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        boolean reduced = MorphText.reduced(this);
        view.setAlpha(reduced ? 1f : 0f);
        view.setScaleX(reduced ? 1f : .8f);
        view.setScaleY(reduced ? 1f : .8f);
        if (!reduced) view.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(260).setInterpolator(Motion.EASE).start();
    }

    private boolean trayShown;

    /** The tray rises into place above the progress bar, and sinks away when ▼ tucks it back. */
    private void showTray(boolean on) {
        if (trayShown == on && (on == (playerButtons.getVisibility() == View.VISIBLE))) return;
        trayShown = on;
        playerButtons.animate().cancel();
        if (on) {
            playerButtons.setVisibility(View.VISIBLE);
            boolean reduced = MorphText.reduced(this);
            playerButtons.setAlpha(reduced ? 1f : 0f);
            playerButtons.setTranslationY(reduced ? 0f : dp(12));
            playerButtons.setScaleX(reduced ? 1f : .88f);
            playerButtons.setScaleY(reduced ? 1f : .78f);
            if (!reduced) playerButtons.animate().alpha(1f).translationY(0).scaleX(1f).scaleY(1f)
                    .setDuration(320).setInterpolator(Motion.EASE).start();
        } else {
            playerButtons.setVisibility(View.GONE);
            playerButtons.setAlpha(1f);
            playerButtons.setTranslationY(0);
            playerButtons.setScaleX(1f);
            playerButtons.setScaleY(1f);
        }
    }

    private void playerLayout(boolean player) {
        pillView.playerStyle(fullscreen, player);
        if (playerLayout == player) return;
        playerLayout = player;
        if (!player) {
            transportButtons(false);
            showTray(false);
            playerInfoLine = false;
        }
        int diameter = player ? dp(PillMetrics.PLAYER_CIRCLE_DP) : pillMetrics.diameter;
        LinearLayout.LayoutParams slot = (LinearLayout.LayoutParams) pillCircle.getLayoutParams();
        slot.width = slot.height = diameter;
        slot.rightMargin = player ? dp(PillMetrics.PLAYER_GAP_DP) : pillMetrics.leadingGap;
        pillCircle.setLayoutParams(slot);
        ViewGroup.LayoutParams indicators = pillIndicatorSlot.getLayoutParams();
        indicators.width = indicators.height = diameter;
        pillIndicatorSlot.setLayoutParams(indicators);
        int y = player ? dp(PillMetrics.PLAYER_PAD_Y_DP) : pillMetrics.inset;
        int x = dp(PillMetrics.PLAYER_PAD_X_DP);
        pillView.setPadding(player ? x : pillMetrics.inset, y, player ? x : pillMetrics.trailing, y);
        pillView.setElevation(dp(player ? 20 : 10));
        if (!player) {
            playbackBox.clear();
            setScrubTime(null);
            playbackProgress.resetScrub();
            playbackWidth(nextTextWidth);
        }
        if (fullscreen) retargetPillPalette(0);
    }

    private void renderFullscreenPill(Island.Activity shown, boolean changed) {
        sampleFull();
        long now = islandNow();
        int mode = musicPanelOpen() ? PLAYER : shown != null && shown.kind == Island.Kind.ALERT ? ALERT
                : showingNext() && !(dislikeAdvance != null && playerFocus.focused() != PlayerButtonFocus.NONE)
                ? UP_NEXT : cardItem != null ? COMPACT : playerFocus.focused() != PlayerButtonFocus.NONE
                || now < controlsUntil ? PLAYER
                : backdrop.playbackPaused() ? PAUSED : COMPACT;
        boolean modeChanged = mode != fullPillMode;
        ShelfItem item = current();
        if (mode == PAUSED && musicItem(item)) {
            pausedSongHideAt = 0;
            h.removeCallbacks(finishPausedSongHide);
        } else if (mode == COMPACT && fullPillMode == PAUSED && musicItem(item)
                && !MorphText.reduced(this)) {
            if (pausedSongHideAt == 0 && pausedSongLine.isShown() && pausedSongLine.length() > 0) {
                pausedSongHideAt = now + PAUSED_SONG_EXIT_MS;
                pausedSongLine.fastMorph(true, 0, PAUSED_SONG_EXIT_MS);
                pausedSongLine.setText("");
                renderedSongDetails = null;
                pillSlot.playback(renderedChannelPhoto, false);
                h.postAtTime(finishPausedSongHide, pausedSongHideAt);
            }
            if (now < pausedSongHideAt) return;
        }

        boolean trailer = filmTrailer(item);
        boolean compactTrailer = trailer && mode == COMPACT;
        String trailerText = null, playerRating = null;
        MetadataConsensus.Result metadata = trailer ? trailerResult(item) : null;
        String trailerKind = trailer && metadata != null && metadata.kind != null ? metadata.kind : KindGlyph.VIDEO;
        boolean disagreement = metadata != null && metadata.disagreement;
        boolean log = disagreement && (!loggedTrailerDisagreement || item != renderedFullItem);
        loggedTrailerDisagreement = disagreement;
        String rating = metadata == null ? null : metadata.rating;
        if (trailer && (mode == PLAYER || mode == PAUSED)) playerRating = rating;
        if ((compactTrailer || discoveryExplanation != null && mode == COMPACT) && videoShowing && pillPlaybackStarted && !previewFailed && pausedAt < 0
                && resumed && !lowPower && !nextTransition && playerInfoSheet == null && cardItem == null
                && endCard.getVisibility() != View.VISIBLE) {
            TrailerPillCycle.Phase before = trailerPillCycle.phase();
            boolean quiet = Discovery.quiet(now, discoveryKeyAt);
            trailerText = musicItem(item) ? trailerPillCycle.updateExplanation(now, discoveryExplanation, quiet)
                    : trailerPillCycle.update(now, item.title, metadata == null ? null : metadata.genres,
                            metadata == null ? 0 : metadata.year, rating, discoveryExplanation, quiet);
            if (!compactTrailer && trailerPillCycle.phase() != TrailerPillCycle.Phase.EXPLANATION) trailerText = null;
            if (before != trailerPillCycle.phase() && trailerPillCycle.phase() == TrailerPillCycle.Phase.EXPLANATION)
                android.util.Log.i("HomeLauncher", "discovery explanation: quiet_ms=" + (now - discoveryKeyAt));
            log |= before != trailerPillCycle.phase();
        } else trailerPillCycle.suspend();
        if (trailer && log) logTrailerPhases(item, metadata);
        boolean creator = creatorVideo(item);
        boolean live = backdrop.reportsLive(item);
        boolean player = mode == PLAYER && !previewFailed;
        Credits.Person channel = creator ? fullChannel() : null;
        boolean music = musicItem(item);
        boolean pausedMusic = music && mode == PAUSED && !previewFailed;
        boolean mix = music && songMix(item);
        MixTracklist.Track track = item != null && item.mix() && pillPlaybackStarted
                ? mixTrack(item, backdrop.fullPosition(), backdrop.fullDuration()) : null;
        boolean musicTitle = music && (mode == COMPACT || mode == PLAYER && (mix || item.musicVersion != null || item.musicSharedFrom != null));
        String musicHeading = musicTitle ? track == null ? currentMusicHeading(item) : track.heading : null;
        if (track != detailsMixTrack) {
            detailsMixTrack = track;
            detailsMixRecording = track == null ? null : new SongDetailsCache.Recording(track.artist, track.title);
        }
        SongDetailsCache.Recording recording = !music ? null : track != null ? detailsMixRecording
                : mix ? null : songDetailsRecording;
        SongDetailsCache.Entry pausedEntry = pausedMusic && recording != null && recording.key != null
                ? songDetailEntries.get(recording.key) : null;
        SongDetails pausedDetails = pausedEntry == null ? null : pausedEntry.details;
        if (pausedMusic && (modeChanged || renderedFullItem != item)) {
            boolean ready = pausedDetails != null && !pausedDetails.sources.isEmpty();
            android.util.Log.i("HomeLauncher", "music details ready=" + ready + " ms="
                    + (ready ? android.os.SystemClock.elapsedRealtime() - pausedEntry.readyAt : -1));
        }
        Bitmap channelPhoto = music ? pausedMusic ? pausedMusicPortrait(item, recording)
                : track == null ? musicPortrait(item, channel) : mixTrackPortrait(item, track)
                : creator ? creatorPortrait(item, channel, mode == PLAYER || mode == PAUSED) : null;
        if (trailer) {
            if (player) channelPhoto = serviceIcon(currentPkg);
        } else if (item != null && !creator && !pausedMusic) {
            // Streaming apps (and anything without a known channel): the service itself takes the circle.
            channel = serviceAsPerson(currentPkg);
            channelPhoto = serviceIcon(currentPkg);
        }
        boolean channelTime = music || now - fullEnteredAt >= CHANNEL_AFTER_MS;
        int variant = trailer ? 0 : (channelPhoto != null && channelTime ? 1 : 0) | (fullChannelName ? 2 : 0);
        boolean pausedTimes = mode == PAUSED && !pausedMusic && !live && !previewFailed && backdrop.fullDuration() > 0;
        // Expanded controls stay minimal: no genre there (the paused screen keeps it), and no title while the
        // remote moves through the buttons, since the collapsed pill already shows it.
        String playerGenre = !trailer && mode == PAUSED && item == pillCurrent ? genre : null;
        boolean rowFocused = player && playerFocus.trayOpen();
        String listeningLabel = musicPlayer(item) && now < listeningModeUntil ? fullListeningModeLabel : null;
        boolean musicPanel = musicPanelOpen();
        boolean infoLine = player && (musicPanel || listeningLabel != null || playerInfoLine) && !rowFocused;
        // Opened from the collapsed pill with ◀/▶: just the song and its progress until ◀/▶ asks for a button.
        boolean transport = player && !queueBrowsing
                && (musicPanel || !playerInfoLine || playerFocus.focused() != PlayerButtonFocus.NONE);
        transportWanted = transport;
        if (previewFailed == renderedFullFailure && !modeChanged && mode != ALERT && item == renderedFullItem
                && java.util.Objects.equals(trailerText, renderedTrailerText) && trailerKind.equals(renderedTrailerKind)
                && java.util.Objects.equals(playerRating, renderedTrailerRating)
                && java.util.Objects.equals(listeningLabel, renderedListeningModeLabel)
                && java.util.Objects.equals(playerGenre, renderedFullGenre) && live == renderedLive
                && rowFocused == renderedRowFocused && infoLine == renderedInfoLine && transport == transportShown && (transport || queuePreviousWanted()) == previousShown
                && java.util.Objects.equals(musicHeading, renderedMusicHeading)
                && track == renderedMixTrack && pausedDetails == renderedSongDetails && renderedPausedTimes == pausedTimes
                && channelPhoto == renderedChannelPhoto
                && java.util.Objects.equals(channel == null ? null : channel.name, renderedChannelName)
                && variant == fullVariant) return;
        renderedChannelPhoto = channelPhoto;
        renderedSongDetails = pausedDetails;
        renderedMixTrack = track;
        renderedMusicHeading = musicHeading;
        renderedChannelName = channel == null ? null : channel.name;
        renderedLive = live;
        renderedPausedTimes = pausedTimes;
        renderedFullGenre = playerGenre;
        renderedListeningModeLabel = listeningLabel;
        boolean revealPanelTitle = musicPanel && infoLine && !renderedInfoLine;
        renderedRowFocused = rowFocused;
        renderedInfoLine = infoLine;
        renderedTrailerText = trailerText;
        renderedTrailerKind = trailerKind;
        renderedTrailerRating = playerRating;
        renderedFullItem = item;
        renderedFullFailure = previewFailed;
        fullVariant = variant;
        if (mode != PAUSED || trailer || music) showPausedTitle(false);
        if (modeChanged) {
            if (player || playerLayout) pillView.swapPlayer(player);
            else pillView.swap();
            fullPillMode = mode;
            if (mode != PLAYER) playerFocus.leave();
            // Refresh on open too: Plex and service trailers decide Like/Dislike/Bookmark from the item now showing.
            updatePlayerButtons();
            if (mode != COMPACT) fadeFullscreenPill(1f);
            else if (now - fullKeyAt >= 5_000) fadeFullscreenPill(.7f);
        }
        boolean opening = player && !playerLayout;
        if (!modeChanged && player != playerLayout) pillView.swapPlayer(player);
        playerLayout(player);
        boolean pausedTrailer = trailer && mode == PAUSED && !previewFailed;
        pillShow(playbackBox, player || pausedTimes || pausedTrailer || pausedMusic || mode == UP_NEXT);
        showTray(player && playerFocus.trayOpen());
        transportButtons(transport);
        pillShow(playerTitle, infoLine || !player && (pausedTimes || pausedTrailer || pausedMusic));
        if (revealPanelTitle && !MorphText.reduced(this)) {
            playerTitle.setAlpha(.55f);
            playerTitle.setTranslationY(-dp(5));
            playerTitle.animate().alpha(1f).translationY(0).setDuration(220)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(.85f)).start();
        }
        if (!pausedMusic) hidePausedSongLine();
        pillShow(playbackTitle, mode == UP_NEXT);
        pillShow(playerTimes, player || pausedTimes);
        pillShow(playbackTimes, !live);
        pillShow(elapsedLabel, mode != PAUSED);
        pillShow(liveLabel, live);
        pillShow(playbackProgress, player && !live);
        alignPlaybackTransport();
        if (previewFailed) {
            playerFocus.leave();
            updatePlayerButtons();
        }
        nextRing.ringColor(playbackRingColor(item));
        pillShow(nextRing, mode == UP_NEXT);
        avatarRing.setVisibility(mode == UP_NEXT ? View.INVISIBLE : View.VISIBLE);
        if (mode == ALERT) {
            if (modeChanged || changed) renderIsland(shown, island.expanded());
            return;
        }
        renderCamera(null, null);
        pillProgress.setHome(false);
        String extraLabel = item == null ? null : item.youtubePillLabel();
        boolean nameNow = extraLabel != null && mode == COMPACT || (compactTrailer ? trailerText != null
                : mode == COMPACT && (trailerText != null || music || fullChannelName && channel != null) || mode == PAUSED && !pausedTrailer && !pausedMusic);
        pillShow(clockText, mode == COMPACT && !nameNow);
        pillShow(genreText, nameNow);
        pillShow(castBox, false);
        pillShow(noticeBox, false);
        showWeather(false);
        showHomeTemperature(false);
        pillShow(nextLabel, mode == UP_NEXT);
        if (previewFailed) {
            pillShow(clockText, true);
            pillShow(genreText, false);
            pillShow(playbackBox, false);
            pillShow(nextRing, false);
            pillSlot.show(PillSlotState.Content.DOTS, null, profileName);
            return;
        }
        if (extraLabel != null && mode == COMPACT) {
            genreText.setText(extraLabel);
            pillSlot.show(PillSlotState.Content.KIND, item.kind(), extraLabel);
            return;
        }
        if (compactTrailer) {
            if (trailerText != null) {
                android.text.TextPaint paint = new android.text.TextPaint(genreText.getPaint());
                paint.setTextScaleX(1f);
                genreText.setText(android.text.TextUtils.ellipsize(trailerText, paint, pillTextWidth(),
                        android.text.TextUtils.TruncateAt.END));
            }
            pillSlot.show(PillSlotState.Content.KIND, trailerKind, Genres.kindLabel(trailerKind));
            return;
        }
        if (mode == PAUSED) {
            if (pausedMusic) {
                String artist = recording == null ? item.musicChannelLabel() : recording.artist;
                String title = item.musicDisplayTitle(recording == null ? item.title : recording.title);
                String heading = SongDetails.heading(artist, title, mix && track == null);
                // Several artists that won't fit even at the smallest size: lead with the main artist only.
                if (artist != null && artist.contains(", ")) {
                    android.text.TextPaint probe = new android.text.TextPaint(playerTitle.getPaint());
                    probe.setTextScaleX(1f);
                    probe.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, PLAYER_TITLE_SP,
                            getResources().getDisplayMetrics()) * PLAYER_TITLE_MIN);
                    if (probe.measureText(heading) > pillMetrics.pausedTextWidth(getResources().getDisplayMetrics().widthPixels))
                        heading = SongDetails.heading(artist.substring(0, artist.indexOf(", ")), title, mix && track == null);
                }
                pillSlot.playback(channelPhoto, true);
                setPausedSongTitle(heading, recording != null && recording.live, pausedDetails);
                return;
            }
            if (pausedTrailer) {
                setFullPlayerTitle(item.youtubePillLabel() == null ? item.title : item.youtubePillLabel(), playerRating, true);
                pillSlot.show(PillSlotState.Content.KIND, trailerKind, Genres.kindLabel(trailerKind));
                if (pausedTimes) updateFullProgress(true);
                return;
            }
            // Paused: the title moves to the left of the screen; the pill keeps just the channel, the video's
            // length, and a ring around the circle for how far in we are.
            long duration = backdrop.fullDuration();
            String name = creator ? creatorName(item, channel) : channel != null ? channel.name : "";
            if (pausedTimes && item != null) {
                pillShow(genreText, false);
                setFullPlayerTitle(item, channel, playerGenre);
                updateFullProgress(true);
            } else {
                genreText.setText(!live && duration > 0 ? name + "  ·  " + PlaybackTime.clockLength(duration) : name);
            }
            if (creator) pillSlot.playback(channelPhoto, true);
            else if (channelPhoto != null) pillSlot.show(PillSlotState.Content.PERSON, channelPhoto, name);
            else pillSlot.show(PillSlotState.Content.KIND, item == null ? KindGlyph.VIDEO : item.kind(), null);
            showPausedTitle(true);
            return;
        }
        if (mode == COMPACT && nameNow) {
            String text = trailerText != null ? trailerText : music ? musicHeading : channel.name;
            if (listeningLabel != null) text = android.text.TextUtils.isEmpty(text)
                    ? listeningLabel : listeningLabel + " · " + text;
            if (!android.text.TextUtils.equals(genreText.getText(), text)) genreText.setText(text);
        }
        if (mode == UP_NEXT) playbackWidth(nextTextWidth);
        if (mode == PLAYER && item != null) {
            // Expanded controls are minimal: no genre, and the title only when opened with ◀/▶ or ⏮/⏭.
            if (!infoLine) setFullPlayerTitle("", null, false);
            else if (listeningLabel != null && !musicPanel) setFullPlayerTitle(listeningLabel, null, false);
            else if (trailer) setFullPlayerTitle(item.youtubePillLabel() == null ? item.title : item.youtubePillLabel(), null, false);
            else if (musicTitle) setFullPlayerTitle(musicHeading, null, false);
            // Song in semibold white, artist quieter beside it — the Apple Music "now playing" line.
            else if (item.music() && item.youtubePillLabel() == null && recording != null
                    && recording.title != null && !recording.title.isEmpty() && recording.artist != null && !recording.artist.isEmpty())
                setFullPlayerTitle(item.songDisplayTitle(), item.songDisplayArtist(), false);
            else if (item.music() && item.youtubePillLabel() == null && item.channelName != null && !item.channelName.isEmpty())
                setFullPlayerTitle(item.songDisplayTitle(), item.songDisplayArtist(), false);
            else setFullPlayerTitle(playerName(item, channel), null, false);
            if (trailer) {
                if (channelPhoto != null) pillSlot.show(PillSlotState.Content.PERSON, channelPhoto, item.title);
                else pillSlot.show(PillSlotState.Content.KIND, trailerKind, Genres.kindLabel(trailerKind));
            } else {
                pillSlot.playback(channelPhoto, backdrop.playbackPaused());
            }
            if (opening) playbackBox.reveal();
            updateFullProgress(seekDisplayUntil == 0);
            updatePlayerButtons();
        } else if (mode == UP_NEXT) {
            updateNextSlot();
        } else if (channelPhoto != null && (music || channelTime)) {
            String label = track != null ? track.artist : music ? item.musicChannelLabel()
                    : creator ? creatorName(item, channel) : channel.name;
            pillSlot.show(PillSlotState.Content.PERSON, channelPhoto, label);
        } else if (trailer) {
            pillSlot.show(PillSlotState.Content.PROFILE, null, profileName);
        } else {
            pillSlot.show(PillSlotState.Content.KIND, item == null ? KindGlyph.VIDEO : item.kind(), null);
        }
    }

    /** "12 March 2025" from the publish date; for films/shows without one, the year from their facts. */
    private static String releaseDate(ShelfItem item) {
        if (item == null) return "";
        if (item.published > 0)
            return new java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.getDefault()).format(new java.util.Date(item.published));
        java.util.regex.Matcher year = java.util.regex.Pattern.compile("\\b(19|20)[0-9]{2}\\b").matcher(item.facts == null ? "" : item.facts);
        return year.find() ? year.group() : "";
    }

    private final java.util.Map<String, Credits.Person> services = new java.util.HashMap<>();
    private final java.util.Map<String, Bitmap> serviceIcons = new java.util.HashMap<>();

    /** The tile's streaming app as a pill "person": its name (role "Service"). */
    private Credits.Person serviceAsPerson(String pkg) {
        if (pkg == null || pkg.equals(AppPrefs.SETTINGS_TILE)) return null;
        Credits.Person cached = services.get(pkg);
        if (cached != null) return cached;
        Credits.Person p = new Credits.Person();
        try {
            PackageManager pm = getPackageManager();
            p.name = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) { return null; }
        p.role = "Service";
        services.put(pkg, p);
        return p;
    }

    /** The app's own icon, square-cropped for the pill circle; cached per package. */
    private Bitmap serviceIcon(String pkg) {
        if (pkg == null) return null;
        Bitmap cached = serviceIcons.get(pkg);
        if (cached != null) return cached;
        try {
            android.graphics.drawable.Drawable d = getPackageManager().getApplicationIcon(pkg);
            int size = dp(64);
            Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(b);
            c.drawColor(Color.WHITE);                    // icons with transparency sit on a clean plate
            d.setBounds(0, 0, size, size);
            d.draw(c);
            serviceIcons.put(pkg, b);
            return b;
        } catch (Exception e) {
            android.util.Log.d("HomeLauncher", "Could not load service icon for " + pkg, e);
            return null;
        }
    }

    private final android.util.LruCache<String, Bitmap> creatorPortraits = new android.util.LruCache<>(12);
    private final android.util.LruCache<String, Boolean> creatorPortraitRequests = new android.util.LruCache<>(24);

    private ShelfItem songDetailsItem;
    private SongDetailsCache.Recording songDetailsRecording;
    private boolean songDetailsMix;
    private final android.util.LruCache<String, SongDetailsCache.Entry> songDetailEntries = new android.util.LruCache<>(24);
    private final java.util.Set<String> songDetailsPending = new java.util.HashSet<>();

    private boolean songMix(ShelfItem item) {
        if (item.mix()) return true;
        if (item != current()) return SongDetails.unidentifiedMix(item.title, item.musicUploadTitle);
        if (item != songDetailsItem) {
            songDetailsItem = item;
            songDetailsMix = SongDetails.unidentifiedMix(item.title, item.musicUploadTitle);
            songDetailsRecording = songDetailsMix ? null : new SongDetailsCache.Recording(item);
        }
        return songDetailsMix;
    }

    private MixTracklist.Track upcomingDetailsTrack;
    private SongDetailsCache.Recording upcomingDetailsRecording;

    private void warmMusicDetails(ShelfItem item) {
        if (!songMix(item)) {
            prefetchSongDetails(songDetailsRecording);
            musicPortrait(item, fullChannel());
            return;
        }
        if (!item.mix()) {
            creatorPortrait(item, fullChannel(), true);
            return;
        }
        long position = backdrop.fullPosition(), duration = backdrop.fullDuration();
        MixTracklist.Track track = mixTrack(item, position, duration);
        if (track != detailsMixTrack) {
            detailsMixTrack = track;
            detailsMixRecording = track == null ? null : new SongDetailsCache.Recording(track.artist, track.title);
        }
        prefetchSongDetails(detailsMixRecording);
        if (track != null) songArt(detailsMixRecording, null);
        else mixThumbnail(item);
        MixTracklist.Track upcoming = item.mixTracklist == null ? null : item.mixTracklist.upcoming(position, duration);
        if (upcoming != upcomingDetailsTrack) {
            upcomingDetailsTrack = upcoming;
            String profile = AppPrefs.currentId(this);
            upcomingDetailsRecording = upcoming == null || avoidMixTrack(profile, activeMode(profile), upcoming)
                    ? null : new SongDetailsCache.Recording(upcoming.artist, upcoming.title);
        }
        prefetchSongDetails(upcomingDetailsRecording);
        songArt(upcomingDetailsRecording, null);
    }

    private void prefetchSongDetails(final SongDetailsCache.Recording recording) {
        if (recording == null || recording.key == null) return;
        SongDetailsCache.Entry existing = songDetailEntries.get(recording.key);
        long now = System.currentTimeMillis();
        if ((existing == null || now >= existing.retryAt) && songDetailsPending.add(recording.key)) {
            Workers.NETWORK.execute(new Runnable() {
                @Override public void run() {
                    final SongDetailsCache.Entry entry = SongDetailsCache.lookup(HomeActivity.this, recording);
                    org.json.JSONArray credits = SongDetailsCache.cachedArtistCredits(HomeActivity.this, recording);
                    final boolean hasCredits = credits != null && credits.length() > 0;
                    h.post(new Runnable() {
                        @Override public void run() {
                            songDetailsPending.remove(recording.key);
                            if (isDestroyed()) return;
                            songDetailEntries.put(recording.key, entry);
                            if (fullscreen && resumed && pausedAt < 0) {
                                if (hasCredits) for (ShelfItem item : new ShelfItem[]{current(), fullNext})
                                    if (item != null && item.music() && recording.key.equals(new SongDetailsCache.Recording(item).key))
                                        refreshFullDiscovery(item);
                                islandTick.run();
                            }
                        }
                    });
                }
            });
        }
    }

    private final android.util.LruCache<String, Long> musicArtworkRequests = new android.util.LruCache<>(24);

    private Bitmap musicPortrait(ShelfItem item, Credits.Person channel) {
        if (item.youtubeId == null) return null;
        if (item.mix()) return mixThumbnail(item);
        SongDetailsCache.Recording recording = songMix(item) ? null : item == current()
                ? songDetailsRecording : new SongDetailsCache.Recording(item);
        Bitmap cover = songArt(recording, item);
        return cover != null ? cover : creatorPortrait(item, channel, true);
    }

    private String songArtKey(SongDetailsCache.Recording recording) {
        return recording == null || recording.key == null ? null : recording.key + "|"
                + (fullscreen ? dp(PillMetrics.PLAYER_CIRCLE_DP) : pillMetrics.diameter);
    }

    private Bitmap songArt(final SongDetailsCache.Recording recording, final ShelfItem item) {
        final String key = songArtKey(recording);
        if (key == null) return null;
        Bitmap cover = creatorPortraits.get(key);
        if (cover != null) return cover;
        long now = android.os.SystemClock.elapsedRealtime();
        Long requested = musicArtworkRequests.get(key);
        if (requested == null || now - requested >= SongDetailsCache.RETRY_MS) {
            musicArtworkRequests.put(key, now);
            final int circle = fullscreen ? dp(PillMetrics.PLAYER_CIRCLE_DP) : pillMetrics.diameter;
            final String profile = AppPrefs.currentId(this), mode = activeMode(profile);
            Workers.NETWORK.execute(new Runnable() { @Override public void run() {
                final String art = MusicArtwork.lookup(HomeActivity.this, recording.artist, recording.title);
                final String url = art == null ? MusicArtwork.artistPortrait(HomeActivity.this, recording.artist) : art;
                if (url != null) h.post(new Runnable() { @Override public void run() {
                    if (isDestroyed()) return;
                    if (art != null && item != null) noteSongRelease(item, profile, mode);
                    Images.get(HomeActivity.this).loadCircleArtwork(url, circle, new Images.Callback() {
                        @Override public void onLoaded(Bitmap bitmap) { portraitReady(key, bitmap); }
                    });
                } });
            } });
        }
        return null;
    }

    private Bitmap pausedMusicPortrait(ShelfItem item, SongDetailsCache.Recording recording) {
        String key = songArtKey(recording);
        Bitmap photo = key == null ? null : creatorPortraits.get(key);
        if (photo == null && key != null)
            photo = creatorPortraits.get(recording.key + "|" + pillMetrics.diameter);
        if (photo == null && item.mix()) {
            String mixKey = "mix|" + item.youtubeId + "|" + dp(PillMetrics.PLAYER_CIRCLE_DP);
            photo = creatorPortraits.get(mixKey);
        }
        if (photo == null && !item.mix()) {
            String artist = item.channelId == null || item.channelId.isEmpty() ? item.youtubeId : item.channelId;
            if (artist != null) photo = creatorPortraits.get(artist);
            Credits.Person channel = fullChannel();
            if (photo == null && channel != null) photo = Images.get(this).portrait(channel.photo);
        }
        return photo;
    }

    private MixTracklist.Track mixTrack(ShelfItem item, long position, long duration) {
        MixTracklist list = item.mixTracklist;
        MixTracklist.Track track = list == null ? null : list.at(position, duration);
        if (track == null) return null;
        String profile = AppPrefs.currentId(this);
        return avoidMixTrack(profile, activeMode(profile), track) ? null : track;
    }

    private boolean avoidMixTrack(String profile, String mode, MixTracklist.Track track) {
        return feeds.music.avoidMixTrack(profile, mode, track, this);
    }

    private Bitmap mixThumbnail(ShelfItem item) {
        final int circle = fullscreen ? dp(PillMetrics.PLAYER_CIRCLE_DP) : pillMetrics.diameter;
        final String key = "mix|" + item.youtubeId + "|" + circle;
        Bitmap photo = creatorPortraits.get(key);
        if (photo == null && item.imageUrl != null && creatorPortraitRequests.get(key) == null) {
            creatorPortraitRequests.put(key, true);
            Images.get(this).loadCircleArtwork(item.imageUrl, circle, new Images.Callback() {
                @Override public void onLoaded(Bitmap bitmap) { portraitReady(key, bitmap); }
            });
        }
        return photo;
    }

    private Bitmap mixTrackPortrait(ShelfItem item, MixTracklist.Track track) {
        SongDetailsCache.Recording recording = track == detailsMixTrack ? detailsMixRecording
                : new SongDetailsCache.Recording(track.artist, track.title);
        Bitmap cover = songArt(recording, null);
        return cover == null ? mixThumbnail(item) : cover;
    }

    private void noteSongRelease(final ShelfItem item, final String profile, final String mode) {
        if (!currentScope(profile, mode)) return;
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                if (!feed.full.songRelease(songRecording(item))) return;
                h.post(new Runnable() { @Override public void run() {
                    if (!resumed || pausedAt >= 0 || !currentScope(profile, mode)) return;
                    if (fullscreen && (item == current() || item == fullNext) && !fullNextRanking && !showingNext()
                            && !nextTransition && dislikeAdvance == null && fullNextRecovery == null) prepareFullNext(current());
                } });
            }
        });
    }

    private Bitmap creatorPortrait(final ShelfItem item, Credits.Person channel, boolean wanted) {
        String photo = channel == null ? null : channel.photo;
        Bitmap cached = Images.get(this).portrait(photo);
        final String key = item.channelId == null || item.channelId.isEmpty() ? item.youtubeId : item.channelId;
        if (cached == null) cached = creatorPortraits.get(key);
        if (cached != null || !wanted || creatorPortraitRequests.get(item.youtubeId) != null) return cached;
        creatorPortraitRequests.put(item.youtubeId, true);
        if (photo != null) {
            loadCreatorPortrait(key, photo);
        } else {
            Workers.NETWORK.execute(new Runnable() {
                @Override public void run() {
                    Credits.Details details = Credits.lookup(HomeActivity.this, item);
                    String url = null;
                    for (Credits.Person person : details.people) {
                        if ("Channel".equalsIgnoreCase(person.role) && person.photo != null) {
                            url = person.photo;
                            break;
                        }
                    }
                    final String resolved = url;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isDestroyed()) return;
                            if (resolved != null) loadCreatorPortrait(key, resolved);
                        }
                    });
                }
            });
        }
        return null;
    }

    private void loadCreatorPortrait(final String key, String url) {
        Images.get(this).loadPortrait(url, dp(PillMetrics.PLAYER_CIRCLE_DP), new Images.Callback() {
            @Override public void onLoaded(Bitmap photo) { portraitReady(key, photo); }
        });
    }

    private void portraitReady(String key, Bitmap photo) {
        if (photo == null || isDestroyed()) return;
        creatorPortraits.put(key, photo);
        if (!resumed || pausedAt >= 0) return;
        if (fullscreen) {
            updateNextSlot();
            h.post(islandTick);
        } else if (musicItem(current())) updatePillSlot();
    }

    /** The video's channel (from the credits lookup), or null if it isn't known yet. */
    private Credits.Person fullChannel() {
        List<Credits.Person> people = current() == pillCurrent ? cast : null;
        if (people == null) return null;
        for (Credits.Person p : people) if ("Channel".equalsIgnoreCase(p.role)) return p;
        return null;
    }

    private String creatorName(ShelfItem item, Credits.Person channel) {
        if (item.channelName != null && !item.channelName.isEmpty()) return item.channelName;
        return channel != null ? channel.name : channelFromSubtitle(item.subtitle);
    }

    private String playerName(ShelfItem item, Credits.Person channel) {
        return item.youtubePillLabel() != null ? item.youtubePillLabel()
                : item.music() ? item.songAndArtist() : creatorVideo(item) ? creatorName(item, channel)
                : channel != null ? channel.name : Launch.label(this, currentPkg);
    }

    private void setFullPlayerTitle(ShelfItem item, Credits.Person channel, String playerGenre) {
        String name = playerName(item, channel);
        String label = item.music() && item.musicGenre != null ? item.musicGenre : playerGenre;
        setFullPlayerTitle(name, label, false);
    }

    private void setFullPlayerTitle(String name, String label, boolean keepRating) {
        if (name == null) name = "";
        if (label == null) label = "";
        playerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, PLAYER_TITLE_SP);
        android.text.TextPaint paint = new android.text.TextPaint(playerTitle.getPaint());
        paint.setTextScaleX(1f);
        float density = getResources().getDisplayMetrics().density;
        int screen = getResources().getDisplayMetrics().widthPixels;
        // Several artists that can't fit even at the smallest size: keep the lead artist whole.
        if (!name.isEmpty() && label.contains(", ")) {
            android.text.TextPaint probe = new android.text.TextPaint(paint);
            probe.setTextSize(paint.getTextSize() * PLAYER_TITLE_MIN);
            int cap = PillMetrics.playerTextWidth(screen, screen, density)
                    - (fullPillMode == PLAYER && transportWanted ? nextButtonWidth() : 0);
            if (probe.measureText(name + " · " + label) > cap) label = label.substring(0, label.indexOf(", "));
        }
        CharSequence title = name.isEmpty() ? label : name;
        if (!name.isEmpty() && !label.isEmpty()) {
            String suffixText = " · " + label;
            if (keepRating) {
                android.text.TextPaint regular = new android.text.TextPaint(paint);
                regular.setTypeface(playerRegular);
                int maxWidth = PillMetrics.playerTextWidth(screen, screen, density);
                name = android.text.TextUtils.ellipsize(name, paint, maxWidth - regular.measureText(suffixText),
                        android.text.TextUtils.TruncateAt.END).toString();
            }
            int suffix = name.length();
            android.text.SpannableString styled = new android.text.SpannableString(name + suffixText);
            styled.setSpan(new android.text.style.MetricAffectingSpan() {
                @Override public void updateDrawState(android.text.TextPaint text) { text.setTypeface(playerRegular); }
                @Override public void updateMeasureState(android.text.TextPaint text) { text.setTypeface(playerRegular); }
            }, suffix, styled.length(), 0);
            styled.setSpan(new android.text.style.ForegroundColorSpan(0xb3ffffff), suffix, styled.length(), 0);
            title = styled;
        }
        int measured = (int) Math.ceil(android.text.Layout.getDesiredWidth(title, paint));
        boolean expanded = fullPillMode == PLAYER && current() != null && transportWanted;
        if (expanded) {
            int buttons = playerFocus.trayButtons().length;
            measured = Math.max(measured, buttons * dp(PillMetrics.PLAYER_BUTTON_DP)
                    + (buttons - 1) * dp(PillMetrics.PLAYER_BUTTON_GAP_DP) + nextButtonWidth());
        }
        int width = PillMetrics.playerTextWidth(measured, screen, density);
        // Next sits to the right of the progress bar, inside the same pill.
        if (expanded) width = Math.max(dp(160), width - nextButtonWidth());
        // A title wider than the pill can grow is set a little smaller rather than cut off.
        paint = fitTitle(title, paint, width);
        playbackWidth(width);
        playerTitle.setText(android.text.TextUtils.ellipsize(title, paint, width, android.text.TextUtils.TruncateAt.END));
    }

    private int nextButtonWidth() { return dp(PillMetrics.PLAYER_CIRCLE_DP) + dp(PillMetrics.PLAYER_GAP_DP); }

    private static final float PLAYER_TITLE_SP = 15f, PLAYER_TITLE_MIN = .8f;

    /**
     * Steps the title's size down (to 80% at most) until it fits the width, and applies that size to the
     * label. Only text longer than that is ellipsized by the caller.
     */
    private android.text.TextPaint fitTitle(CharSequence text, android.text.TextPaint paint, int width) {
        float base = paint.getTextSize(), size = base, floor = base * PLAYER_TITLE_MIN, step = Math.max(.5f, dp(1) / 2f);
        while (size > floor && android.text.Layout.getDesiredWidth(text, paint) > width) {
            size = Math.max(floor, size - step);
            paint.setTextSize(size);
        }
        if (size != base) playerTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        return paint;
    }

    private void hidePausedSongLine() {
        h.removeCallbacks(finishPausedSongHide);
        pausedSongHideAt = 0;
        pillShow(pausedSongLine, false);
        pausedSongLine.setText("");
    }

    private void setPausedSongTitle(String title, boolean live, SongDetails details) {
        playerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, PLAYER_TITLE_SP);
        android.text.TextPaint headingPaint = new android.text.TextPaint(playerTitle.getPaint());
        headingPaint.setTextScaleX(1f);
        final android.text.TextPaint regular = new android.text.TextPaint(pausedSongLine.getPaint());
        regular.setTextScaleX(1f);
        final android.text.TextPaint italic = new android.text.TextPaint(regular);
        italic.setTypeface(Typeface.create(playerRegular, Typeface.ITALIC));
        if ((italic.getTypeface().getStyle() & Typeface.ITALIC) == 0) italic.setTextSkewX(-.25f);
        java.util.function.ToDoubleFunction<String> regularWidth = new java.util.function.ToDoubleFunction<String>() {
            @Override public double applyAsDouble(String value) { return android.text.Layout.getDesiredWidth(value, regular); }
        };
        java.util.function.ToDoubleFunction<String> italicWidth = new java.util.function.ToDoubleFunction<String>() {
            @Override public double applyAsDouble(String value) { return android.text.Layout.getDesiredWidth(value, italic); }
        };
        int maxWidth = pillMetrics.pausedTextWidth(getResources().getDisplayMetrics().widthPixels);
        SongDetails.Line line = details == null ? null : details.line(Math.max(0, maxWidth - dp(1)), regularWidth, italicWidth);
        String suffix = live ? " · Live" : "";
        headingPaint = fitTitle(title + suffix, headingPaint, maxWidth);
        CharSequence heading = android.text.TextUtils.ellipsize(title, headingPaint,
                Math.max(0, maxWidth - headingPaint.measureText(suffix)), android.text.TextUtils.TruncateAt.END);
        if (live) heading = heading.toString() + suffix;
        CharSequence text = line == null ? "" : line.text;
        if (line != null && line.releaseStart < line.releaseEnd) {
            android.text.SpannableString styled = new android.text.SpannableString(line.text);
            styled.setSpan(new android.text.style.StyleSpan(Typeface.ITALIC), line.releaseStart, line.releaseEnd, 0);
            text = styled;
        }
        float width = Math.max(android.text.Layout.getDesiredWidth(heading, headingPaint),
                android.text.Layout.getDesiredWidth(text, regular));
        int fittedWidth = Math.min(maxWidth, (int) Math.ceil(width));
        playbackWidth(fittedWidth);
        playerTitle.setText(heading);
        if (text.length() == 0) {
            pillShow(pausedSongLine, false);
            pausedSongLine.setText("");
            return;
        }
        pillShow(pausedSongLine, true);
        pausedSongLine.setText(text);
    }

    private boolean musicPanelOpen() { return musicQueuePanel != null || likedSongsPanel != null; }

    private void playbackWidth(int width) {
        if (musicPanelOpen()) width = Math.max(width, dp(320));
        ViewGroup.LayoutParams params = playbackBox.getLayoutParams();
        if (params.width != width) {
            params.width = width;
            playbackBox.setLayoutParams(params);
        }
    }

    /** "MrBeast" from a subtitle like "#1 this week · MrBeast · 80.7M views" or "MrBeast · 2 days ago". */
    private static String channelFromSubtitle(String sub) {
        if (sub == null) return "";
        for (String part : sub.split(" · ")) {
            String p = part.trim();
            if (p.isEmpty() || p.startsWith("#") || p.matches(".*\\b(views|ago|week|weeks|day|days)\\b.*")) continue;
            return p;
        }
        return sub;
    }

    /** After 10 s in full screen, re-render so the channel's picture takes the circle. */
    private final Runnable channelPhotoTick = new Runnable() {
        @Override public void run() { if (fullscreen) islandTick.run(); }
    };

    /** Now and then (every ~20–40 s) the channel's name replaces the time for 5 s. */
    private final Runnable channelNameTick = new Runnable() {
        @Override public void run() {
            if (!fullscreen) return;
            fullChannelName = !fullChannelName;
            islandTick.run();
            h.postDelayed(this, fullChannelName ? CHANNEL_NAME_MS : 15_000 + rankingRandom.nextInt(20_000));
        }
    };

    /** Paused in full screen: the video's title and channel, large on the left (the home title block). */
    private void showPausedTitle(boolean show) {
        if (show == pausedTitleShown) return;
        pausedTitleShown = show;
        ShelfItem item = current();
        if (show) {
            homeTitleText = title.getText();
            homeSubtitleText = subtitle.getText();
            if (item != null) title.setText(item.title);
            subtitle.setText(releaseDate(item));
        } else if (homeTitleText != null) {
            title.setText(homeTitleText);
            subtitle.setText(homeSubtitleText);
        }
        boolean reduced = MorphText.reduced(this);
        int duration = reduced ? Motion.REDUCED : Backdrop.FULL_MOTION_MS;
        titleBlock.animate().cancel();
        com.homeswitch.motion.Motion.transform(titleBlock, 0, show || !fullscreen || reduced ? 0 : dp(260), 1, duration, reduced);
        com.homeswitch.motion.Motion.fadeDirect(titleBlock, show ? 1f : fullscreen ? 0f : titleAlpha(), duration, null);
    }

    static boolean filmTrailer(ShelfItem item) {
        if (item == null || creatorVideo(item)) return false;
        String kind = item.kind();
        return KindGlyph.MOVIE.equals(kind) || KindGlyph.TV.equals(kind);
    }

    private long shownElapsed = -1, shownRemaining = -1;

    private void updateFullProgress(boolean snap) {
        if (renderedLive) return;
        boolean seeking = fullPillMode == PLAYER && islandNow() < seekDisplayUntil;
        long position = seeking ? requestedPosition : backdrop.fullPosition();
        long duration = backdrop.fullDuration();
        playbackProgress.update(position, duration, seeking ? 0 : backdrop.bufferedAhead(), snap);
        long elapsed = PlaybackTime.elapsed(position, duration), remaining = PlaybackTime.remaining(position, duration);
        if (shownElapsed != elapsed) {
            shownElapsed = elapsed;
            elapsedLabel.setText(PlaybackTime.clockLength(elapsed * 1000));
        }
        if (shownRemaining != remaining) {
            shownRemaining = remaining;
            remainingLabel.setText("−" + PlaybackTime.clockLength(remaining * 1000));
        }
        setScrubTime(seeking ? PlaybackTime.clockLength(elapsed * 1000) : null);
    }

    private boolean scrubTimeShown;

    private void setScrubTime(String value) {
        boolean show = value != null;
        playbackProgress.scrubTime(value);
        if (show == scrubTimeShown) return;
        scrubTimeShown = show;
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) playbackProgress.getLayoutParams();
        params.topMargin = dp(PillMetrics.PLAYER_BAR_GAP_DP) + (show ? playbackProgress.scrubSpace() : 0);
        playbackProgress.setLayoutParams(params);
        com.homeswitch.motion.Motion.fadeDirect(elapsedLabel, show ? 0f : 1f, 180, null);
    }

    private void updateNextSlot() {
        if (fullPillMode != UP_NEXT) return;
        if (fullNext != null) showNextSlot(fullNext, fullNextImage);
        else {
            playbackTitle.setText("Finding the next video");
            pillSlot.show(PillSlotState.Content.KIND, KindGlyph.VIDEO, null);
            nextRing.countdown(nextDeadline, nextCountdownMs);
        }
    }

    private void showNextSlot(ShelfItem item, Bitmap image) {
        playbackTitle.setText(item.youtubePillLabel() != null ? item.youtubePillLabel()
                : item.music() ? item.songAndArtist() : item.title);
        if (item.music()) {
            Bitmap artist = musicPortrait(item, null);
            if (artist != null) pillSlot.show(PillSlotState.Content.PERSON, artist, item.channelName);
            else pillSlot.show(PillSlotState.Content.KIND, item.kind(), item.channelName);
        } else {
            pillSlot.show(image == null ? PillSlotState.Content.KIND : PillSlotState.Content.THUMBNAIL,
                    image == null ? pillKind(item) : image, item.title);
        }
        nextRing.countdown(nextDeadline, nextCountdownMs);
    }

    private void clearFullNext() { clearFullNext(false); }

    private void clearFullNext(boolean preserveStaged) {
        h.removeCallbacks(playFullNext);
        if (!preserveStaged) backdrop.discardNextPlayers();
        if (dislikeAdvance == null) nextDeadline = nextCountdownMs = 0;
        fullNext = null;
        fullNextPlan = null;
        warmedMusicPlan = null;
        fullMusicPick = null;
        fullMusicWindow = null;
        fullNextImage = null;
        nextCancelled = nextTransition = false;
        fullNextRanking = false;
        fullNextReady = fullNextRecovery = null;
        ++fullNextRequest;
    }

    private int fullNextRequest, discoveryRerankedShow = -1, defaultGenreSwitchToken = -1;

    private void refreshFullDiscovery(ShelfItem updated) {
        ShelfItem showing = current();
        if (!forYou() || !fullscreen || pausedAt >= 0 || showing == null || fullNextPlan == null
                || fullNextRanking || fullNextPlan.replay || nextTransition || showingNext() || nextCancelled
                || cardItem != null || fullNextReady != null || fullNextRecovery != null || dislikeAdvance != null
                || discoveryRerankedShow == showToken || updated != showing && updated != fullNext
                || fullNextPlan.discovery == null || fullNextPlan.discovery.requested != Discovery.Strategy.RELATED
                || fullNextPlan.discovery.served == Discovery.Strategy.RELATED)
            return;
        discoveryRerankedShow = showToken;
        clearFullNext();
        rankFullNext(showing);
    }

    private boolean fullNextRanking, transitionDisliked;
    private Runnable fullNextReady, fullNextRecovery;
    private FullPlayback.Reason transitionReason;

    private void prepareFullNext(final ShelfItem item) { prepareFullNext(item, false); }

    private void prepareFullNext(final ShelfItem item, boolean preserveStaged) {
        clearFullNext(preserveStaged);
        seekDisplayUntil = controlsUntil = 0;
        rankFullNext(item);
    }

    private DiscoveryRanking.Pool discoveryPool(ForYou feed, List<ForYou.Item> candidates, ForYou.Item current,
                                                List<ShelfItem> pool, String profile, String mode, long now) {
        ModeTastes tastes = ModePrefs.videoTastes(this, profile, mode);
        ModeCatalogue catalogue = ModeCatalogue.get(this);
        Set<String> interests = new java.util.HashSet<>(), favourites = new java.util.HashSet<>(),
                genres = new java.util.HashSet<>(), verified = new java.util.HashSet<>(),
                bookmarks = new java.util.HashSet<>(), favouriteTitles = new java.util.HashSet<>(),
                neighbours = new java.util.HashSet<>();
        for (ModeCatalogue.Card card : catalogue.interests) if (tastes.interests.contains(card.id))
            for (String[] channel : card.channels) interests.add(channel[0]);
        for (ModeCatalogue.Card card : catalogue.interests) {
            int shared = 0;
            for (String[] channel : card.channels) if (interests.contains(channel[0])) shared++;
            if (shared >= 2) for (String[] channel : card.channels) neighbours.add(channel[0]);
        }
        for (ModeTastes.Title title : tastes.favouriteMovies) if (title.tmdbId > 0)
            favouriteTitles.add("tmdb:movie:" + title.tmdbId);
        for (ModeTastes.Title title : tastes.favouriteShows) {
            if (title.tmdbId > 0) favouriteTitles.add("tmdb:tv:" + title.tmdbId);
            if (title.tvmazeId > 0) favouriteTitles.add("tvmaze:" + title.tvmazeId);
        }
        for (String artist : tastes.artists) {
            String id = artist.split("\\|", 2)[0];
            if (DiscoveryMetadata.channelId(id)) favourites.add(id);
        }
        for (String genre : tastes.genres) genres.add(MusicSequence.genreKey(genre));
        for (ModeCatalogue.Card card : catalogue.musicGenres) if (tastes.musicGenres.contains(card.id))
            genres.add(MusicSequence.genreKey(card.title));
        verified.addAll(interests);
        verified.addAll(favourites);
        for (String kind : new String[]{"trailers", "shows", "creators"})
            for (String[] channel : Providers.get(this).channels(kind)) verified.add(channel[0]);
        WatchlistStore watchlist = WatchlistStore.get(this, profile);
        for (ShelfItem item : pool) {
            if (!filmTrailer(item)) continue;
            LookupTitle title = item.catalogueTitle();
            int year = item.lookupYear(title);
            Watchlist.Entry saved = year > 0 ? watchlist.find(title, year) : null;
            if (saved != null && saved.year == year) bookmarks.add(feedId(item));
        }
        return new DiscoveryRanking.Pool(feed, candidates, current, now, interests, favourites, genres, verified, bookmarks,
                favouriteTitles, neighbours);
    }

    private List<List<ForYou.Item>> catalogueTiers(ForYou feed, ForYou.Item current, List<ShelfItem> pool,
                                                  java.util.Map<ForYou.Item, ShelfItem> videos, Set<String> failed,
                                                  String tile, String source, String profile, String mode, long now,
                                                  boolean music, DayPart mood) {
        List<ForYou.Item> same = new ArrayList<>(), adjacent = new ArrayList<>(), verified = new ArrayList<>();
        List<List<ForYou.Item>> tiers = java.util.Arrays.asList(same, adjacent, verified);
        Set<String> routes = feeds.catalogueRoutes(tile, source);
        if (routes.isEmpty()) return tiers;
        Set<String> ids = new java.util.HashSet<>(failed);
        for (ShelfItem item : pool) ids.add(feedId(item));
        ModeTastes tastes = ModePrefs.videoTastes(this, profile, mode);
        ModeCatalogue catalogue = ModeCatalogue.get(this);
        Set<String> genres = new java.util.HashSet<>(), channels = new java.util.HashSet<>();
        for (String genre : tastes.genres) genres.add(MusicSequence.genreKey(genre));
        for (String[] channel : catalogue.channels(tastes)) channels.add(channel[0]);
        Set<String> modeGenres = new java.util.HashSet<>(), modeArtists = new java.util.HashSet<>();
        for (ModeCatalogue.Card card : catalogue.musicGenres)
            if (tastes.musicGenres.contains(card.id)) modeGenres.add(MusicSequence.genreKey(card.title));
        for (String artist : tastes.artists)
            modeArtists.add(MusicRules.artistKey(artist.substring(artist.indexOf('|') + 1)));
        MusicSequence.Channel channel = ModePrefs.channel(this, profile, mode);
        MusicSequence.Target target = ModePrefs.musicWindow(this, profile, mode, now).target;
        boolean blockTech = feeds.creatorSource(tile)
                && (!ViewingModes.DEFAULT.equals(mode) || !tastes.interests.isEmpty())
                && Collections.disjoint(tastes.interests, java.util.Arrays.asList("tech", "technology", "deep-tech", "everyday-tech"));
        feeds.catalogue.read(profile, mode, routes, music, new ContentCatalogue.Row() {
            @Override public boolean accept(ShelfItem item, boolean sameRoute) {
                String id = feedId(item);
                if (YouTubeTileRules.PACKAGE.equals(tile) && !feeds.youtubeTile.allowedInMode(HomeActivity.this, tastes, item))
                    return false;
                if (artistInterview(item) || ids.contains(id) || !feed.full.unseenCatalogueId(id, now) || !hasPreview(item) || music != item.music()
                        || !ModeEffects.allowed(HomeActivity.this, tastes.avoid, item)
                        || item.modeInterest != null && !tastes.interests.contains(item.modeInterest)
                        || blockTech && ModeVideoPolicy.deepTech(item.channelId, item.title, catalogue.deepTech)) return false;
                if (music && (!stationAllows(item, channel, target) || !MusicVideoSearch.allowed(item, MusicFeeds.mixDiscoveryEnabled(mode, tastes)
                        || partyDjAllowed(item, profile, mode))
                        || musicUnavailable(item) || !musicArtistAllowed(item, tastes) || !ViewingModes.DEFAULT.equals(mode) && !modeGenres.isEmpty()
                        && (item.channelName == null || !modeArtists.contains(MusicRules.artistKey(item.channelName)))
                        && !modeGenres.contains(MusicSequence.genreKey(item.musicGenre)))) return false;
                if (!sameRoute && (current == null || !music && filmTrailer(item) != isTitleFeature(current)))
                    return false;
                ForYou.Item feature = rotationFeatures(item, tile, mood);
                if (!feed.full.unseen(feature, current, now)) return false;
                boolean related = channels.contains(item.channelId) || genres.contains(MusicSequence.genreKey(feature.genre))
                        || music && modeGenres.contains(MusicSequence.genreKey(feature.genre));
                List<ForYou.Item> tier = sameRoute ? same : related ? adjacent : verified;
                if (tier.size() < Feeds.MAX_LINKS) {
                    ids.add(id);
                    tier.add(feature);
                    item.fromCatalogue = true;
                    videos.put(feature, item);
                }
                return same.size() >= Feeds.MAX_LINKS || adjacent.size() >= Feeds.MAX_LINKS
                        && verified.size() >= Feeds.MAX_LINKS && same.size() >= FullRotation.REFILL_BELOW;
            }
        });
        return tiers;
    }

    private static boolean isTitleFeature(ForYou.Item item) {
        return "kind:show".equals(item.keys[2]) || "kind:trailer".equals(item.keys[2]);
    }

    private void requestRotationRefill(String profile, String mode, boolean music, String source) {
        if (!currentScope(profile, mode) || lowPower) return;
        if (music) feeds.music.requestIfLow(this, feeds, profile, mode);
        else feeds.discoverMore(profile, source);
    }

    private void rankFullNext(final ShelfItem item) { rankNext(item, null); }

    // ---- Song reserve: three resolved songs planned ahead per profile + mode (see SongReserve). ----
    private int reservePlanToken;
    private boolean reservePlanning;
    private int reserveMisses;
    private long nextHeadRetryAt;
    private FullNextPlan<ShelfItem> warmedMusicPlan;

    private void warmQueuedMusic() {
        if (!fullscreen || fullNextPlan == null || fullNextPlan == warmedMusicPlan
                || fullNext == null || !fullNext.music() || nextTransition || showingNext()
                || backdrop.playbackPaused() || backdrop.fullPosition() < 4_000
                || backdrop.bufferedAhead() < 4) return;
        warmedMusicPlan = fullNextPlan;
        musicPortrait(fullNext, null);
        if (!MusicRules.privatePlayback(fullNextPlan.mode)) backdrop.prepareNext(fullNext, false);
    }

    /** One background planning pass that appends a song to the reserve instead of choosing the next one. */
    private final class ReservePlan {
        final int token = reservePlanToken, shown = showToken;
        final int ready;
        final String scope;
        final java.util.Set<String> excluded;
        ReservePlan(String scope, java.util.Set<String> excluded, int ready) {
            this.scope = scope;
            this.excluded = excluded;
            this.ready = ready;
        }
        boolean valid(String tile, String profile, String mode) {
            return token == reservePlanToken && tile.equals(currentPkg) && currentScope(profile, mode)
                    && shown == showToken && (fullscreen || MusicRules.PACKAGE.equals(tile) && videoShowing)
                    && resumed && pausedAt < 0 && !lowPower;
        }
    }

    private final Runnable reservePlanner = new Runnable() {
        @Override public void run() { planReserve(); }
    };

    private static ShelfItem reserveSong(SongReserve.Entry entry) {
        try { return ShelfItem.fromJson(new org.json.JSONObject(entry.item)); }
        catch (org.json.JSONException e) { return null; }
    }

    private boolean reserveEligible(ShelfItem song) {
        return song != null && song.music() && !song.mix() && song.youtubeId != null
                && !MusicVideoSearch.live(song);
    }

    /** Re-check a stored song against everything that may have changed since it was planned. */
    private boolean reserveAllowed(ForYou feed, SongReserve.Entry entry, ShelfItem song, String currentId,
                                   java.util.Set<String> failed, ModeTastes tastes, ForYou.Item current,
                                   String tile, DayPart mood, long now) {
        if (!reserveEligible(song) || !hasPreview(song) || entry.id.equals(currentId) || failed.contains(entry.id)
                || feed.vote(entry.id) < 0 || musicUnavailable(song) || !musicArtistAllowed(song, tastes)
                || !ModeEffects.allowed(this, tastes.avoid, song)) return false;
        ForYou.Item feature = rotationFeatures(song, tile, mood);
        return feature.recording != null && (current == null || current.recording == null
                || !java.util.Objects.equals(current.recording.key, feature.recording.key))
                && feed.full.songAllowed(feature, now);
    }

    /** Fill the reserve up to three songs, one quiet pass at a time while music plays full screen. */
    private void scheduleReservePlan(long delay) {
        h.removeCallbacks(reservePlanner);
        h.postDelayed(reservePlanner, delay);
    }

    private void planReserve() {
        if (lowPower || !resumed || pausedAt >= 0
                || !fullscreen && (!MusicRules.PACKAGE.equals(currentPkg) || !videoShowing)) return;
        if (reservePlanning) { scheduleReservePlan(4_000); return; }
        ShelfItem playing = current();
        if (playing == null || !(playing.music() || MusicRules.PACKAGE.equals(currentPkg))) return;
        String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        String scope = ModeTastes.scope(profile, mode);
        SongReserve reserve = SongReservePrefs.load(this, scope);
        long now = System.currentTimeMillis();
        long elapsed = android.os.SystemClock.elapsedRealtime();
        DayPart mood = rankingMood(profile, mode, now, true);
        MusicSequence.Channel station = ModePrefs.channel(this, profile, mode);
        MusicSequence.Target target = ModePrefs.musicWindow(this, profile, mode, now).target;
        final List<ShelfItem> unique = new ArrayList<>();
        int removed = reserve.prune(now, mood.name(), new SongReserve.Check() {
            @Override public boolean ok(SongReserve.Entry entry) {
                ShelfItem song = reserveSong(entry);
                if (!queueReady(song, station, target, false) || sameQueueSong(playing, song)) return false;
                for (ShelfItem other : unique) if (sameQueueSong(other, song)) return false;
                unique.add(song);
                return true;
            }
        });
        if (removed > 0) {
            SongReservePrefs.save(this, scope, reserve);
            if (musicQueuePanel != null) renderMusicQueue();
        }
        int ready = readyMusicQueue(profile, mode, unique, station, target).size();
        if (ready < SongReserve.MIN_READY && feeds.online() && !backdrop.playbackPaused())
            feeds.music.requestIfLow(this, feeds, profile, mode);
        if (fullscreen && fullNext == null) {
            if (!fullNextRanking && fullNextRecovery == null && !nextTransition && elapsed >= nextHeadRetryAt) {
                nextHeadRetryAt = elapsed + SongReserve.refillDelay(ready, ++reserveMisses);
                rankFullNext(playing);
            }
            scheduleReservePlan(SongReserve.refillDelay(ready, reserveMisses));
            return;
        }
        warmQueuedMusic();
        if (ready >= SongReserve.SIZE || reserve.full() || !feeds.online() || backdrop.playbackPaused()) {
            scheduleReservePlan(SongReserve.refillDelay(ready, reserveMisses));
            return;
        }
        if (fullNextRanking || nextTransition || ready >= SongReserve.MIN_READY && Workers.interactive()) {
            scheduleReservePlan(3_000);
            return;
        }
        java.util.Set<String> excluded = new java.util.HashSet<>(reserve.ids());
        excluded.add(feedId(playing));
        if (fullscreen && fullNext != null) excluded.add(feedId(fullNext));
        // Plan as a sequence: rank after the last planned song so the three flow into each other.
        ShelfItem anchor = playing;
        SongReserve.Entry last = reserve.last();
        ShelfItem planned = last == null ? null : reserveSong(last);
        if (planned != null) anchor = planned;
        else if (fullscreen && fullNext != null && fullNext.music()) anchor = fullNext;
        reservePlanning = true;
        rankNext(anchor, new ReservePlan(scope, excluded, ready));
    }

    private void finishReservePlan(ReservePlan plan, ShelfItem song, FullRotation.Choice choice, String profile,
                                   String mode, String tile, DayPart mood) {
        if (plan.token != reservePlanToken) return;
        reservePlanning = false;
        if (!plan.valid(tile, profile, mode)) return;
        if (!reserveEligible(song) || plan.excluded.contains(feedId(song)) || !MusicVideoSearch.ready(song, false)) {
            if (plan.ready < SongReserve.MIN_READY) feeds.music.requestIfLow(this, feeds, profile, mode);
            scheduleReservePlan(SongReserve.refillDelay(plan.ready, ++reserveMisses));
            return;
        }
        reserveMisses = 0;
        SongReserve reserve = SongReservePrefs.load(this, plan.scope);
        try {
            if (reserve.add(new SongReserve.Entry(feedId(song), song.toJson().toString(), song.channelId,
                    System.currentTimeMillis(),
                    mood == null ? null : mood.name(), choice == null ? .7 : choice.temperature)))
                SongReservePrefs.save(this, plan.scope, reserve);
        } catch (org.json.JSONException ignored) { }
        android.util.Log.i("HomeLauncher", "song reserve: planned=" + feedId(song) + " size=" + reserve.size());
        if (song.imageUrl != null) Images.get(this).prefetch(song.imageUrl, false);
        if (musicQueuePanel != null) renderMusicQueue();
        scheduleReservePlan(SongReserve.refillDelay(Math.min(SongReserve.SIZE, plan.ready + 1), 0));
    }

    /**
     * Taste changed (like/dislike). A dislike removes that artist from the plan; every other planned song is
     * re-checked against the new taste when its turn comes, and the gaps are planned with the new taste.
     */
    private void resetReserve(String profile, String mode, ShelfItem disliked) {
        if (disliked != null) {
            String scope = ModeTastes.scope(profile, mode);
            SongReserve reserve = SongReservePrefs.load(this, scope);
            if (reserve.dropChannel(disliked.channelId) > 0) SongReservePrefs.save(this, scope, reserve);
        }
        reservePlanToken++;
        reservePlanning = false;
        reserveMisses = 0;
        nextHeadRetryAt = 0;
        scheduleReservePlan(2_000);
    }

    private void rankNext(final ShelfItem item, final ReservePlan plan) {
        if (items == null || item == null) return;
        final String tile = currentPkg, profile = AppPrefs.currentId(this);
        final String mode = activeMode(profile), currentId = feedId(item);
        final int request = fullNextRequest, generation = poolGeneration;
        // A ready next song protects playback while the reserve verifies a higher-ranked discovery.
        final boolean verifyAhead = plan != null && plan.ready >= SongReserve.MIN_READY;
        final boolean waitingForNext = manualNextWaiting;
        final boolean personalized = forYou();
        final boolean interview = artistInterview(item);
        final String artist = interview && item.youtubeSubject != null && interviewFollowUpToken == showToken ? MusicRules.artistKey(item.youtubeSubject) : "";
        final boolean music = interview || item.music() || MusicRules.PACKAGE.equals(tile);
        final String source = feeds.sourceFor(tile);
        final MusicSequence.Window window = music ? ModePrefs.musicWindow(this, profile, mode, musicPlanAt) : null;
        final MusicSequence.Channel channel = ModePrefs.channel(this, profile, mode);
        final boolean switchedToDefault = plan == null && defaultGenreSwitchToken == showToken;
        if (plan == null) fullMusicWindow = window;
        final List<ShelfItem> pool = new java.util.ArrayList<>(items);
        final java.util.Set<String> failed = new java.util.HashSet<>(failedFullNext);
        if (plan != null) failed.addAll(plan.excluded);
        if (plan == null) fullNextRanking = true;
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                List<ForYou.Item> candidates = new java.util.ArrayList<>();
                java.util.Map<ForYou.Item, ShelfItem> videos = new java.util.HashMap<>();
                long rankAt = android.os.SystemClock.elapsedRealtime();
                long now = System.currentTimeMillis();
                DayPart mood = rankingMood(profile, mode, now, music);
                ModeTastes tastes = ModePrefs.tastes(HomeActivity.this, profile, mode);
                if (music) {
                    Set<String> ids = new java.util.HashSet<>();
                    for (ShelfItem candidate : pool) ids.add(feedId(candidate));
                    for (ShelfItem candidate : feeds.musicItems(profile, mode))
                        if (ids.add(feedId(candidate))) pool.add(candidate);
                }
                ForYou.Item context = features(HomeActivity.this, item, tile, mood, true, profile, mode, tastes);
                final String rotateGenre = music && !interview && channel == MusicSequence.Channel.DEFAULT
                        && context.song != null && (switchedToDefault || feed.full.defaultGenreChangeDue(context))
                        ? context.song.genre : "";
                if (plan == null && music && !interview && (rotateGenre.isEmpty() || waitingForNext)
                        && (waitingForNext || !(personalized && feed.full.recoveringMusic(now)))
                        && takeReserved(feed, item, currentId, failed, tastes, tile, profile, mode,
                                request, mood, window, now)) return;
                AppPrefs.MusicLyrics lyrics = AppPrefs.musicLyrics(HomeActivity.this, profile);
                for (ShelfItem candidate : pool) {
                    String id = feedId(candidate);
                    if (artistInterview(candidate) || plan != null && !reserveEligible(candidate)
                            || music && !stationAllows(candidate, channel, lyrics)
                            || !hasPreview(candidate) || currentId.equals(id) || failed.contains(id) || feed.vote(id) < 0
                            || music && (musicUnavailable(candidate) || !musicArtistAllowed(candidate, tastes))
                            || !ModeEffects.allowed(HomeActivity.this, tastes.avoid, candidate))
                        continue;
                    ForYou.Item feature = features(HomeActivity.this, candidate, tile, mood, true, profile, mode, tastes);
                    if (music && (!window.target.accepts(feature.song)
                            || candidate.mix() && window.target == MusicSequence.Target.PARTY
                                && (!window.partyDj || !feature.djVisual))) continue;
                    candidates.add(feature);
                    videos.put(feature, candidate);
                }
                final ForYou.Item current = music && musicItem(item)
                        && (!stationAllows(item, channel, lyrics) || !window.target.accepts(context.song)) ? null : context;
                String scope = ModeTastes.scope(profile, mode);
                if (YouTubeTileRules.PACKAGE.equals(tile)) {
                    DailyRotation day = youtubeDay(feed, scope, tile, candidates, videos, now);
                    boolean musicAllowed = day.youtubeMusicAllowed();
                    java.util.Iterator<ForYou.Item> eligible = candidates.iterator();
                    while (eligible.hasNext()) {
                        ForYou.Item candidate = eligible.next();
                        ShelfItem video = videos.get(candidate);
                        if (video.youtubeMusicExtra() && (!musicAllowed || !day.inSet(candidate.id))
                                || current != null && sameFilmParent(candidate, current) && (video.youtubeExtra == YouTubeTileRules.Extra.FILM
                                    || item.youtubeExtra == YouTubeTileRules.Extra.FILM)) eligible.remove();
                    }
                }
                long salt = AppPrefs.musicSalt(HomeActivity.this);
                if (music) musicEvidence(feed, profile, mode, now);
                RotationLadder.Result rotation = RotationLadder.pick(candidates, new RotationLadder.Sources() {
                    private List<List<ForYou.Item>> catalogue;

                    @Override public List<List<ForYou.Item>> catalogue() {
                        if (catalogue == null)
                            catalogue = catalogueTiers(feed, current, pool, videos, failed, tile, source, profile, mode, now, music, mood);
                        return catalogue;
                    }

                    private FullRotation.Choice pickDifferentGenre(List<ForYou.Item> tier, FullRotation.Relaxed stage) {
                        List<ForYou.Item> alternatives = new ArrayList<>();
                        for (ForYou.Item candidate : tier)
                            if (differentDefaultGenre(candidate, rotateGenre)) alternatives.add(candidate);
                        return alternatives.isEmpty() ? null : feed.full.pickFullStage(alternatives, current, now,
                                rankingRandom, personalized, scope, salt, window, null, stage);
                    }

                    @Override public FullRotation.Choice pick(List<ForYou.Item> tier, FullRotation.Relaxed stage) {
                        if (!artist.isEmpty()) {
                            List<ForYou.Item> matches = new ArrayList<>();
                            for (ForYou.Item candidate : tier)
                                if (candidate.recording != null && artist.equals(candidate.recording.artist)) matches.add(candidate);
                            if (!matches.isEmpty()) {
                                FullRotation.Choice follow = feed.full.pickFullStage(matches, current, now, rankingRandom,
                                        personalized, scope, salt, window, null, stage);
                                if (follow.item != null) return follow;
                            }
                        }
                        if (!rotateGenre.isEmpty()) {
                            FullRotation.Choice varied = pickDifferentGenre(tier, stage);
                            if (varied != null && varied.item != null) return varied;
                            if (tier == candidates && stage == FullRotation.Relaxed.NONE) {
                                for (List<ForYou.Item> saved : catalogue()) {
                                    varied = pickDifferentGenre(saved, stage);
                                    if (varied != null && varied.item != null) return varied;
                                }
                            }
                        }
                        List<ShelfItem> shelves = new ArrayList<>();
                        for (ForYou.Item feature : tier) shelves.add(videos.get(feature));
                        DiscoveryRanking.Pool discovery = personalized
                                ? discoveryPool(feed, tier, current, shelves, profile, mode, now) : null;
                        return feed.full.pickFullStage(tier, current, now, rankingRandom, personalized,
                                scope, salt, window, discovery, stage);
                    }

                    @Override public int unseen(List<ForYou.Item> tier) {
                        return feed.full.unseenCount(tier, current, now);
                    }

                    @Override public void refill() {
                        h.post(new Runnable() { @Override public void run() {
                            if (plan == null ? validFullNextRequest(request, tile, profile, mode)
                                    : plan.valid(tile, profile, mode))
                                requestRotationRefill(profile, mode, music, source);
                        } });
                    }

                    @Override public FullRotation.Choice replay(List<ForYou.Item> all) {
                        if (music) return feed.full.replayMusic(all, current, now, window, scope, salt);
                        ForYou.Item replay = feed.full.replayFull(all, current, now);
                        return new FullRotation.Choice(replay, 0, FullRotation.Relaxed.NONE, .7);
                    }
                });
                ForYou.Item selected = rotation.item;
                boolean preferReady = music && !verifyAhead && selected != null
                        && !differentDefaultGenre(selected, rotateGenre) && videos.get(selected) != null
                        && !MusicVideoSearch.ready(videos.get(selected), false);
                if (music && (selected == null || preferReady)) {
                    ForYou.Item fallback = null;
                    int bestReadiness = -1;
                    boolean bestDifferent = false;
                    long oldest = Long.MAX_VALUE;
                    for (ForYou.Item candidate : candidates) {
                        ShelfItem video = videos.get(candidate);
                        if (video == null || MusicVideoSearch.live(video)
                                || plan != null && !reserveEligible(video)
                                || video.mix() && (channel != MusicSequence.Channel.AMAPIANO
                                        || !MusicFeeds.mixDiscoveryEnabled(mode, tastes))
                                || !video.mix() && (candidate.recording == null || context.recording != null
                                        && java.util.Objects.equals(context.recording.key, candidate.recording.key))
                                || !feed.full.songAllowed(candidate, now)) continue;
                        int readiness = MusicVideoSearch.ready(video, false) ? 2
                                : SongVideo.officialTier(MusicVideoSearch.upload(video)) == SongVideo.Tier.VIDEO ? 1 : 0;
                        if (preferReady && readiness < 2) continue;
                        ForYou.Seen seen = feed.history.get(candidate.id);
                        long last = seen == null ? 0 : seen.lastFull;
                        boolean different = differentDefaultGenre(candidate, rotateGenre);
                        if (readiness > bestReadiness || readiness == bestReadiness
                                && (different && !bestDifferent || different == bestDifferent && last < oldest)) {
                            bestDifferent = different;
                            bestReadiness = readiness;
                            oldest = last;
                            fallback = candidate;
                        }
                    }
                    if (fallback != null) selected = fallback;
                }
                final boolean exhausted = rotation.replay && selected == rotation.item;
                final FullRotation.Choice choice = selected == rotation.item ? rotation.choice
                        : new FullRotation.Choice(selected, 1, FullRotation.Relaxed.NONE, .7);
                android.util.Log.i("HomeLauncher", "full next: pick=" + (selected == null ? "null" : selected.id)
                        + " parent=" + (selected == null ? "null" : selected.parent)
                        + " pool=" + pool.size() + " candidates=" + candidates.size() + " eligible=" + choice.eligible
                        + " relaxed=" + choice.relaxed.label + " tier=" + rotation.tier + " T=" + choice.temperature
                        + " rotate_genre=" + rotateGenre + " verifying_ahead=" + verifyAhead + " ready_override=" + (preferReady && selected != rotation.item));
                if (choice.discovery != null)
                    android.util.Log.i("HomeLauncher", "discovery pick: requested=" + Discovery.name(choice.discovery.requested)
                            + " served=" + Discovery.name(choice.discovery.served) + " fallback=" + choice.discovery.fallback()
                            + " duration_ms=" + (android.os.SystemClock.elapsedRealtime() - rankAt)
                            + " outcome=" + (selected == null ? "empty" : exhausted ? "replay" : "selected"));
                final ShelfItem next = videos.get(selected);
                final MusicPick pick = music && next != null ? new MusicPick(next, choice, current, window) : null;
                if (pick != null && plan == null && selected == rotation.item)
                    pick.liveEligible = feed.full.livePerformanceEligible(choice.item);
                final java.util.Set<String> excluded = music ? feed.dislikedVideos() : Collections.<String>emptySet();
                if (plan != null) {
                    h.post(new Runnable() { @Override public void run() {
                        if (!plan.valid(tile, profile, mode) || next == null || exhausted && plan.ready >= SongReserve.MIN_READY) {
                            finishReservePlan(plan, null, choice, profile, mode, tile, mood);
                            return;
                        }
                        resolveMusicVideo(next, pick, excluded, new MusicFeeds.VideoReady() {
                            @Override public void ready(ShelfItem video) {
                                finishReservePlan(plan, video, choice, profile, mode, tile, mood);
                            }
                        });
                    } });
                    return;
                }
                h.post(new Runnable() { @Override public void run() {
                    if (!validFullNextRequest(request, tile, profile, mode)) return;
                    resolveMusicVideo(next, pick, excluded, new MusicFeeds.VideoReady() {
                        @Override public void ready(ShelfItem video) {
                            if (!validFullNextRequest(request, tile, profile, mode)) return;
                            if (video != null && failed.contains(feedId(video))) video = null;
                            if (next != null && next.music() && video == null) {
                                failedFullNext.add(feedId(next));
                                rankFullNext(item);
                                return;
                            }
                            finishFullNextRank(item, next, video, profile, mode, tile, generation, exhausted,
                                    choice, current, window);
                        }
                    });
                } });
            }
        });
    }

    private static boolean differentDefaultGenre(ForYou.Item item, String genre) {
        return !genre.isEmpty() && item.song != null && !item.song.genre.isEmpty() && !genre.equals(item.song.genre);
    }

    /**
     * Background thread: play the next song straight from the reserve when one still fits the context.
     * Returns true when it took over this ranking request.
     */
    private boolean takeReserved(final ForYou feed, final ShelfItem item, String currentId, java.util.Set<String> failed,
                                 final ModeTastes tastes, final String tile, final String profile, final String mode,
                                 final int request, final DayPart mood, final MusicSequence.Window window, final long now) {
        final String scope = ModeTastes.scope(profile, mode);
        SongReserve reserve = SongReservePrefs.load(this, scope);
        if (reserve.size() == 0) return false;
        final ForYou.Item current = rotationFeatures(item, tile, mood);
        final MusicSequence.Channel channel = ModePrefs.channel(this, profile, mode);
        final boolean preferExplicit = AppPrefs.preferExplicitUpload(profile, channel, AppPrefs.musicLyrics(this, profile));
        final ShelfItem[] chosen = new ShelfItem[1];
        final SongReserve.Entry entry = reserve.next(now, mood == null ? null : mood.name(), new SongReserve.Check() {
            @Override public boolean ok(SongReserve.Entry candidate) {
                if (forYou() && feed.full.musicPlanOutdated(candidate.at, now)) return false;
                ShelfItem song = reserveSong(candidate);
                if (!stationAllows(song, channel, window.target)
                        || preferExplicit && !song.musicVersionChecked
                            && !MusicVideoSearch.explicitUpload(song)
                        || !reserveAllowed(feed, candidate, song, currentId, failed, tastes, current, tile, mood, now)) return false;
                chosen[0] = song;
                return true;
            }
        });
        SongReservePrefs.save(this, scope, reserve);
        if (entry == null) {
            android.util.Log.i("HomeLauncher", "song reserve: nothing fits now, ranking fresh");
            return false;
        }
        final ShelfItem song = chosen[0];
        final FullRotation.Choice choice = new FullRotation.Choice(rotationFeatures(song, tile, mood), 1,
                FullRotation.Relaxed.NONE, entry.temperature);
        final java.util.Set<String> excluded = feed.dislikedVideos();
        android.util.Log.i("HomeLauncher", "full next: reserve=" + entry.id + " planned=" + reserve.size());
        h.post(new Runnable() { @Override public void run() {
            if (!validFullNextRequest(request, tile, profile, mode)) return;
            MusicPick pick = new MusicPick(song, choice, current, window);
            if (!eligibleMusicVideo(song, pick, excluded)) {
                failedFullNext.add(entry.id);
                rankFullNext(item);
                return;
            }
            boolean inPool = false;
            for (ShelfItem it : items) if (feedId(it).equals(entry.id)) { inPool = true; break; }
            song.fromCatalogue = !inPool;
            finishFullNextRank(item, song, song, profile, mode, tile, poolGeneration, false, choice, current, window);
            scheduleReservePlan(10_000);
        } });
        return true;
    }

    private boolean validFullNextRequest(int request, String tile, String profile, String mode) {
        return fullscreen && request == fullNextRequest && tile.equals(currentPkg) && currentScope(profile, mode);
    }

    private int keepCatalogueNext(List<ShelfItem> pool, ShelfItem next, int position) {
        for (ShelfItem item : pool) if (feedId(item).equals(feedId(next))) return position;
        while (pool.size() >= Feeds.MAX_LINKS) {
            int last = pool.size() - 1;
            if (last == position) {
                pool.remove(last - 1);
                position--;
            } else pool.remove(last);
        }
        pool.add(next);
        return position;
    }

    private void finishFullNextRank(ShelfItem item, ShelfItem next, ShelfItem video, String profile, String mode,
                                    String tile, int generation, boolean exhausted, FullRotation.Choice choice,
                                    ForYou.Item current, MusicSequence.Window window) {
        fullNextRanking = false;
        if (current() != item) {
            fullNextReady = fullNextRecovery = null;
            return;
        }
        if (next != null && (next.fromCatalogue || artistInterview(item)
                || next.music() && !items.contains(next))) {
            List<ShelfItem> updated = new ArrayList<>(items);
            int existing = -1;
            for (int i = 0; i < updated.size(); i++) {
                if (feedId(next).equals(feedId(updated.get(i)))) {
                    existing = i;
                    break;
                }
            }
            if (existing >= 0 && existing != index) updated.set(existing, next);
            else if (existing < 0) index = keepCatalogueNext(updated, next, index);
            items = updated;
        }
        if (video != null && next != null && next.fromCatalogue) video.fromCatalogue = true;
        ShelfItem resolvedVideo = installMusicVideo(next, video);
        FullNextPlan<ShelfItem> plan = resolvedVideo == null ? null
                : new FullNextPlan<>(profile, mode, tile, generation, feedId(resolvedVideo), resolvedVideo,
                        choice.temperature == 1, exhausted, choice.discovery);
        int found = resolveFullNext(plan);
        if ((found < 0 || exhausted) && generation != poolGeneration) {
            rankFullNext(item);
            return;
        }
        if (exhausted && found < 0 && window == null) caughtUp();
        Runnable ready = fullNextReady;
        fullNextReady = null;
        if (found >= 0) {
            ShelfItem resolved = items.get(found);
            if (resolved != plan.item) android.util.Log.i("HomeLauncher", "full next: resolved=replaced");
            fullMusicPick = window == null ? null : new MusicPick(resolved, choice, current, window);
            setFullNext(plan.generation == poolGeneration && resolved == plan.item
                    ? plan : plan.resolved(poolGeneration, resolved));
        }
        if (window != null) {
            if (found >= 0) {
                reserveMisses = 0;
                nextHeadRetryAt = 0;
            } else feeds.music.requestIfLow(this, feeds, profile, mode);
            scheduleReservePlan(SongReserve.refillDelay(found >= 0 ? 1 : 0, reserveMisses));
        }
        if (fullNextRecovery != null) runFullNextRecovery();
        else if (musicHandoffToken == showToken && found >= 0 && resumed && pausedAt < 0 && !backdrop.playbackPaused()) {
            musicHandoffToken = -1;
            advanceFullNext(0, FullPlayback.Reason.EXIT, false);
        } else if (ready != null && resumed && pausedAt < 0) ready.run();
        else if (manualNextWaiting && found >= 0 && resumed && pausedAt < 0)
            advanceFullNext(0, FullPlayback.Reason.NEXT, false);
    }

    private void caughtUp() {
        island.put(Island.briefAlert("caught-up", new Glyph(Glyph.INFO, null),
                "You're all caught up", islandNow(), 2_500));
        islandTick.run();
    }

    private void finishFullscreenPlayback() {
        if (manualNextWaiting) return;
        if (nextTransition || fullNextRecovery != null) return;
        if (dislikeAdvance != null) {
            endDislikeCountdown();
            dislikeEndedNaturally = true;
        }
        if (artistInterview(current()) && !nextCancelled && interviewFollowUpToken != showToken) {
            interviewFollowUpToken = showToken;
            prepareFullNext(current());
        }
        if (videoShowing && showTrailerEndCard()) return;
        if (!nextCancelled && rankAtMixEnd(new Runnable() {
            @Override public void run() { finishFullscreenPlayback(); }
        })) return;
        if (!nextCancelled && refreshFullMusicAtBoundary(new Runnable() {
            @Override public void run() { finishFullscreenPlayback(); }
        })) return;
        if ((musicItem(current()) || artistInterview(current()) || dislikeEndedNaturally) && fullNextRanking && !nextCancelled) {
            if (fullNextReady == null) fullNextReady = new Runnable() {
                @Override public void run() { finishFullscreenPlayback(); }
            };
            return;
        }
        if (fullNext != null && !nextCancelled && resumed && pausedAt < 0
                && (musicItem(current()) || artistInterview(current()) || dislikeEndedNaturally || showingNext() || playerInfoSheet != null)) {
            if (playerInfoSheet != null) removePlayerInfo(playerInfoSheet);
            advanceFullNext(0, FullPlayback.Reason.ENDED, false);
            return;
        }
        backdrop.stopPreview("full-screen playback completed");
        exitFullscreen();
        scheduleRotation();
    }

    private int resolveFullNext(FullNextPlan<ShelfItem> plan) {
        String profile = AppPrefs.currentId(this);
        if (plan == null || !plan.matches(profile, activeMode(profile), currentPkg)) return -1;
        int found = plan.indexIn(items, new java.util.function.Function<ShelfItem, String>() {
            @Override public String apply(ShelfItem item) { return feedId(item); }
        });
        if (found < 0) return -1;
        ShelfItem next = items.get(found);
        return hasPreview(next) && (!next.music() || activeMusicVibeAllows(next)) ? found : -1;
    }

    private void setFullNext(FullNextPlan<ShelfItem> plan) {
        fullNextPlan = plan;
        final ShelfItem next = plan.item;
        fullNext = next;
        if (musicQueuePanel != null) renderMusicQueue();
        loadPillInfo();
        if (next.music() && !manualNextWaiting && !Workers.interactive()) {
            musicPortrait(next, null);
            if (!songMix(next) && songDetailsPending.size() < 2)
                prefetchSongDetails(new SongDetailsCache.Recording(next));
        }
        if (next.imageUrl != null) Images.get(this).load(next.imageUrl, new Images.Callback() {
            @Override public void onLoaded(Bitmap bitmap) {
                if (fullscreen && fullNext == next) {
                    fullNextImage = bitmap;
                    updateNextSlot();
                }
            }
        });
        if (dislikeAdvance != null) {
            backdrop.prepareNext(next, false);
            islandTick.run();
        } else if (cardItem != null && !cardCancelled && !showingNext()) queueFullCardNext();
        else maybeShowFullNext();
    }

    private void maybeShowFullNext() {
        if (!fullscreen || !resumed || pausedAt >= 0 || filmTrailer(current()) || artistInterview(current())
                || current() != null && current().mix()
                || playerInfoSheet != null || dislikeAdvance != null
                || fullNext == null || showingNext() || manualNextWaiting
                || nextCancelled || nextTransition || backdrop.playbackPaused()) return;
        // The player still reports the previous video's position/length for a moment after a switch, which made a
        // second "Up Next" flash right after the next video started. Ignore the first 8 s of every video.
        if (islandNow() - currentShownAt < 8_000) return;
        long duration = backdrop.fullDuration();
        if (duration <= 0 || backdrop.reportsLive(current())) return;
        long remaining = duration - backdrop.fullPosition();
        if (remaining > 12_000) return;
        startFullNextCountdown(Math.max(0, Math.min(10_000, remaining)), remaining);
    }

    private void startFullNextCountdown(long duration, long remaining) {
        long now = islandNow();
        if (showingNext()) h.removeCallbacks(playFullNext);
        nextCancelled = false;
        nextCountdownMs = Math.max(1, duration);
        nextDeadline = now + duration;
        boolean card = cardItem != null;
        boolean staged = backdrop.prepareNext(fullNext, card);
        long delay = staged || card ? duration : FullNextTiming.fadeDelay(remaining, duration,
                backdrop.fullNextStartupMs());
        // Songs ease out before the handover so the next one arrives as a fade, not a cut. For now the fade
        // length is random between 4 and 10 s; picking it from the song's ending and vibe is in docs/ROADMAP.md.
        h.removeCallbacks(startOutgoingFade);
        if (!card && dislikeAdvance == null && musicItem(current())) {
            outgoingFadeMs = Math.min(delay, 4_000 + (long) (rankingRandom.nextDouble() * 6_000));
            h.postAtTime(startOutgoingFade, now + delay - outgoingFadeMs);
        }
        h.postAtTime(playFullNext, now + delay);
        islandTick.run();
    }

    private long outgoingFadeMs;
    private final Runnable startOutgoingFade = new Runnable() {
        @Override public void run() {
            // Only fade when the player itself agrees the song is about to end (a wrong duration can start
            // Up Next mid-song; fading then would leave the video silent).
            long duration = backdrop.fullDuration(), remaining = duration - backdrop.fullPosition();
            boolean ending = duration > 0 && remaining > 0 && remaining <= outgoingFadeMs + 3_000
                    && (fullAttempt == null || fullAttempt.playback.fraction() >= .75);
            if (showingNext() && !nextCancelled && !nextTransition && ending) backdrop.fadeOutgoingForNext(outgoingFadeMs);
        }
    };

    private void cancelFullNextCountdown() {
        h.removeCallbacks(startOutgoingFade);
        backdrop.restoreOutgoing();
        endDislikeCountdown();
        h.removeCallbacks(playFullNext);
        if (nextTransition) backdrop.cancelArtworkFade();
        backdrop.discardNextPlayers();
        nextDeadline = nextCountdownMs = controlsUntil = 0;
        nextCancelled = true;
        nextTransition = false;
        fullNextReady = null;
        islandTick.run();
    }

    private final Runnable playFullNext = new Runnable() {
        @Override public void run() {
            sampleFull();
            // A seek near the end can trigger the countdown. Wait for the player's end event
            // unless this attempt has already earned completion from played time.
            if (cardItem == null && fullAttempt != null && fullAttempt.playback.fraction() < .9) {
                backdrop.restoreOutgoing();   // not really ending: never leave it faded out
                return;
            }
            advanceFullNext(Math.max(0, nextDeadline - islandNow()),
                    FullPlayback.Reason.ENDED, false);
        }
    };

    private boolean refreshFullMusicAtBoundary(Runnable ready) {
        if (!musicItem(current())) return false;
        long now = System.currentTimeMillis();
        String profile = AppPrefs.currentId(this);
        if (ModePrefs.musicWindow(this, profile, activeMode(profile), now).matches(fullMusicWindow)) return false;
        musicPlanAt = now;
        prepareFullNext(current());
        fullNextReady = ready;
        return true;
    }

    private void advanceFullNext(final long earlyMs, final FullPlayback.Reason reason, final boolean disliked) {
        if (!fullscreen || !resumed || pausedAt >= 0 || nextTransition) return;
        if ((reason != FullPlayback.Reason.NEXT || fullNext == null)
                && refreshFullMusicAtBoundary(new Runnable() { @Override public void run() {
            if (fullNext != null) advanceFullNext(0, reason, disliked);
            else if (reason == FullPlayback.Reason.ENDED) finishFullscreenPlayback();
            else if (disliked) {
                settleFull(reason, null, true);
                exitFullscreen();
            }
        } })) return;
        if (fullNextPlan == null) return;
        final FullNextPlan<ShelfItem> plan = fullNextPlan;
        if (!currentScope(plan.profile, plan.mode) || !currentPkg.equals(plan.tile)) return;
        if (plan.replay && plan.generation != poolGeneration) {
            prepareFullNext(current());
            fullNextReady = new Runnable() { @Override public void run() {
                if (fullNext != null) advanceFullNext(0, reason, disliked);
                else if (reason == FullPlayback.Reason.ENDED) finishFullscreenPlayback();
            } };
            return;
        }
        if (reason == FullPlayback.Reason.ENDED && fullPillMode == ALERT && islandNow() < nextDeadline) {
            h.postAtTime(playFullNext, nextDeadline);
            return;
        }
        h.removeCallbacks(playFullNext);
        final ShelfItem outgoing = current();
        int found = resolveFullNext(plan);
        if (found < 0 || cardItem == null && backdrop.stagedFullNextFailed(plan.item.youtubeId)) {
            recoverFullNext(outgoing, plan.item, reason, disliked);
            return;
        }
        final ShelfItem next = items.get(found);
        if (next.music() && !musicPlaybackAllowed(next, musicLiveCadence.due())) {
            recoverFullNext(outgoing, next, reason, disliked);
            return;
        }
        final boolean replaced = next != plan.item;
        if (replaced) backdrop.discardNextPlayers();
        nextTransition = true;
        transitionReason = reason;
        transitionDisliked = disliked;
        final long outgoingResumePosition = backdrop.fullPosition();
        final Bitmap nextStill = replaced ? null : fullNextImage;
        final Runnable promote = new Runnable() {
            @Override public void run() {
                if (!fullscreen || pausedAt >= 0 || !nextTransition || fullNextPlan != plan) return;
                if (!currentScope(plan.profile, plan.mode) || !currentPkg.equals(plan.tile)) {
                    cancelFullNextCountdown();
                    return;
                }
                int nextIndex = resolveFullNext(plan);
                if (nextIndex < 0) {
                    recoverFullNext(outgoing, next, reason, disliked);
                    return;
                }
                ShelfItem resolved = items.get(nextIndex);
                if (reason == FullPlayback.Reason.NEXT && manualNextWaiting) measuredNextId = feedId(resolved);
                if (resolved != next) backdrop.discardNextPlayers();
                android.util.Log.i("HomeLauncher", "full next: resolved="
                        + (replaced || resolved != plan.item ? "replaced" : plan.id));
                if (fullItemStarted) fullBack.push(outgoing, outgoingResumePosition);
                settleFull(reason, null, disliked);
                replayPosition = -1;
                if (fullMusicPick != null) promoteMusic(plan.profile, plan.mode, fullMusicPick);
                final long now = System.currentTimeMillis();
                ForYouStore.submit(HomeActivity.this, plan.profile, plan.mode, false, new ForYouStore.Work() {
                    @Override public void run(ForYou feed) {
                        if (YouTubeTileRules.PACKAGE.equals(plan.tile)) {
                            String scope = ModeTastes.scope(plan.profile, plan.mode);
                            DailyRotation day = rotation(HomeActivity.this, scope, plan.tile);
                            day.youtubePicked(resolved.youtubeMusicExtra());
                            saveRotation(scope, plan.tile, day);
                        }
                        feed.discovery.rotation.promote(plan.discovery);
                        feed.full.picked(rotationFeatures(resolved, plan.tile, DayPart.NEUTRAL), now, plan.rapid);
                    }
                });
                Discovery.Tag tag = plan.discovery == null || plan.replay || resolved.musicVersion != null
                        ? null : plan.discovery.tag;
                index = nextIndex;
                if (reason == FullPlayback.Reason.NEXT || reason == FullPlayback.Reason.ENDED) musicAdvanced();
                tileState.put(currentPkg, new long[]{index, System.currentTimeMillis()});
                showCurrent(true, resolved == next ? nextStill : null, tag, plan.replay ? 0 : plan.recommendedAt);
                islandTick.run();
            }
        };
        Runnable failure = new Runnable() { @Override public void run() {
            if (fullscreen && nextTransition && fullNextPlan == plan
                    && currentScope(plan.profile, plan.mode) && currentPkg.equals(plan.tile))
                recoverFullNext(outgoing, next, reason, disliked);
        } };
        if (cardItem != null) {
            startCardHandoff();
            if (next.previewUrl == null && next.youtubeId != null
                    && backdrop.startPreloadedYouTube(next.youtubeId, promote, promote)) return;
            promote.run();
        } else {
            if (next.previewUrl == null && next.youtubeId != null
                    && backdrop.startPreloadedYouTube(next.youtubeId, promote, failure)) return;
            backdrop.fadeToFullNext(nextStill, earlyMs, promote);
        }
    }

    private void recoverFullNext(final ShelfItem outgoing, ShelfItem failed,
                                 final FullPlayback.Reason reason, final boolean disliked) {
        if (outgoing != current()) return;
        if (failed != null) failedFullNext.add(feedId(failed));
        android.util.Log.i("HomeLauncher", "full next: resolved=fallback");
        if (nextTransition) backdrop.cancelArtworkFade();
        cancelDislikeAdvance();
        clearFullNext();
        nextCancelled = true;
        transitionReason = reason;
        transitionDisliked = disliked;
        rankFullNext(outgoing);
        fullNextRecovery = new Runnable() { @Override public void run() {
            if (fullNext != null) {
                advanceFullNext(0, reason, disliked);
            } else if (cardItem != null) {
                cancelCardNext();
            } else if (reason == FullPlayback.Reason.NEXT && !disliked && backdrop.previewing()) {
                if (manualNextWaiting) showManualNextUnavailable();
                holdPlaybackControls();
                shakePlaybackPill();
            } else {
                settleFull(reason, null, disliked);
                backdrop.stopPreview("Up Next pool exhausted");
                exitFullscreen();
                scheduleRotation();
            }
        } };
        runFullNextRecovery();
        islandTick.run();
    }

    private void runFullNextRecovery() {
        if (!fullscreen || !resumed || pausedAt >= 0 || fullNextRanking || fullNextRecovery == null) return;
        Runnable recovery = fullNextRecovery;
        fullNextRecovery = null;
        recovery.run();
    }

    private final Runnable fromStart = new Runnable() {
        @Override public void run() {
            if (!fullscreen || !fromStartHeld || fullPillMode != PLAYER || backdrop.reportsLive(current())) return;
            fromStartDone = true;
            seekFullPlayback(0);
        }
    };

    private void cancelFromStart() {
        h.removeCallbacks(fromStart);
        fromStartHeld = fromStartDone = false;
    }

    private long liveSeekShakeUntil;
    private final android.webkit.ValueCallback<String> liveSeekResult = new android.webkit.ValueCallback<String>() {
        @Override public void onReceiveValue(String result) {
            long now = islandNow();
            if (fullscreen && fullPillMode == PLAYER && !"true".equals(result) && now >= liveSeekShakeUntil) {
                liveSeekShakeUntil = now + 260;
                shakePlaybackPill();
            }
        }
    };

    private final Runnable endScrubTime = new Runnable() {
        @Override public void run() {
            if (fullPillMode == PLAYER && !previewFailed) updateFullProgress(false);
        }
    };

    private long requestedAt;

    private void seekFullPlayback(long position) {
        sampleFull();
        if (fullAttempt != null) fullAttempt.playback.discontinuity();
        playbackProgress.scrub();
        requestedPosition = backdrop.seekPlayback(position);
        requestedAt = islandNow();
        seekDisplayUntil = islandNow() + 550;
        h.removeCallbacks(endScrubTime);
        h.postAtTime(endScrubTime, seekDisplayUntil);
        if (fullPillMode == PLAYER) updateFullProgress(false);
    }

    private void holdPlaybackControls() {
        controlsUntil = islandNow() + PlayerButtonFocus.HOLD_MS;
        h.removeCallbacks(collapsePlayback);
        h.postAtTime(collapsePlayback, controlsUntil);
        islandTick.run();
    }

    private void hidePlaybackControls() {
        controlsUntil = 0;
        h.removeCallbacks(collapsePlayback);
        cancelFromStart();
        islandTick.run();
    }

    private void updatePlayerButtons() {
        ShelfItem item = current();
        LookupTitle title = watchlistTitle(item);
        playerFocus.bookmarkAvailable(title != null);
        boolean canVote = fullscreen && item != null && hasPreview(item);
        playerFocus.feedbackAvailable(canVote);
        boolean saved = title != null && watchlistStore.find(title, item.lookupYear(title)) != null;
        boolean captions = !musicPlayer(item);
        playerFocus.captionsShown(captions);
        playerFocus.modeAvailable(!captions);
        if (listeningCursor >= 0 && (!fullscreen || captions || playerFocus.focused() != PlayerButtonFocus.MODE
                || !currentScope(listeningProfile, listeningViewMode))) {
            listeningCursor = -1;
            listeningSummary = false;
            channelChoices = null;
        }
        renderMusicChoices();
        updateInfoApproach();
        updateInfoLoadingButton();
        playerButtons.update(playerFocus, backdrop.fullscreenMuted(), playerCaptions, backdrop.captionsAvailable(),
                captions, title != null, saved, canVote, fullVote);

    }

    /** Songs (the Music tile, or any music app's tile) have no captions to offer. */
    private boolean musicPlayer(ShelfItem item) {
        return MusicRules.PACKAGE.equals(currentPkg) || item != null && musicItem(item);
    }

    private void chooseMusicStationAndMood() {
        playerFocus.focus(PlayerButtonFocus.MODE);
        listeningProfile = AppPrefs.currentId(this);
        listeningViewMode = activeMode(listeningProfile);
        listeningSummary = true;
        channelChoices = null;
        listeningCursor = 0;
        renderMusicChoices();
    }

    private void openMusicChoice(int option) {
        listeningSummary = false;
        if (option == 0) chooseChannel();
        else chooseListeningMode();
    }

    private void chooseListeningMode() {
        channelChoices = null;
        playerFocus.focus(PlayerButtonFocus.MODE);
        listeningProfile = AppPrefs.currentId(this);
        listeningViewMode = activeMode(listeningProfile);
        selectedListeningMode = ModePrefs.listeningMode(this, listeningProfile, listeningViewMode).ordinal();
        listeningCursor = selectedListeningMode;
        renderMusicChoices();
    }

    private void chooseChannel() {
        playerFocus.focus(PlayerButtonFocus.MODE);
        listeningProfile = AppPrefs.currentId(this);
        listeningViewMode = activeMode(listeningProfile);
        Set<String> preferred = ModePrefs.tastes(this, listeningProfile, listeningViewMode).musicGenres;
        channelChoices = new ArrayList<>();
        channelChoices.add(MusicSequence.Channel.DEFAULT);
        for (MusicSequence.Channel option : MusicSequence.Channel.values())
            if (preferred.contains(option.catalogueId)) channelChoices.add(option);
        for (MusicSequence.Channel option : MusicSequence.Channel.values())
            if (!channelChoices.contains(option)) channelChoices.add(option);
        selectedListeningMode = channelChoices.indexOf(ModePrefs.channel(this, listeningProfile, listeningViewMode));
        listeningCursor = selectedListeningMode;
        channelOffset = Math.max(0, listeningCursor - 3);
        renderMusicChoices();
    }

    private void renderMusicChoices() {
        if (listeningSummary) {
            MusicSequence.Channel channel = ModePrefs.channel(this, listeningProfile, listeningViewMode);
            ModePrefs.ListeningMode mood = ModePrefs.listeningMode(this, listeningProfile, listeningViewMode);
            playerButtons.choices(new String[]{"Station · " + channel.label, "Mood · " + mood.label},
                    listeningCursor, -1, choosePillMode);
            return;
        }
        String[] labels = LISTENING_LABELS;
        int start = 0;
        if (channelChoices != null) {
            channelOffset = Math.min(channelOffset, listeningCursor);
            channelOffset = Math.max(channelOffset, listeningCursor - 3);
            start = channelOffset;
            labels = new String[4];
            for (int i = 0; i < labels.length; i++) labels[i] = channelChoices.get(start + i).label;
        }
        playerButtons.choices(labels, listeningCursor - start, selectedListeningMode - start, choosePillMode);
    }

    private void applyChannel(int option) {
        if (channelChoices == null || option < 0 || option >= channelChoices.size()) return;
        MusicSequence.Channel channel = channelChoices.get(option);
        closeListeningModes();
        if (!currentScope(listeningProfile, listeningViewMode) || option == selectedListeningMode) return;
        ModePrefs.channel(this, listeningProfile, listeningViewMode, channel);
        defaultGenreSwitchToken = channel == MusicSequence.Channel.DEFAULT ? showToken : -1;
        feeds.music.sync(getApplicationContext(), feeds, listeningProfile, listeningViewMode,
                ModePrefs.tastes(this, listeningProfile, listeningViewMode));
        rerankMusicSelection();
    }

    private boolean stationAllows(ShelfItem item, MusicSequence.Channel station, MusicSequence.Target target) {
        if (!stationAllows(item, station, AppPrefs.musicLyrics(this, AppPrefs.currentId(this)))) return false;
        if (target == MusicSequence.Target.PARTY && item.mix()) {
            String profile = AppPrefs.currentId(this);
            if (!partyDjAllowed(item, profile, activeMode(profile))) return false;
        }
        if (!target.requiresEnergyMatch()) return true;
        return target.accepts(rotationFeatures(item, MusicRules.PACKAGE, DayPart.NEUTRAL).song);
    }

    private boolean partyDjAllowed(ShelfItem item, String profile, String mode) {
        return item.mix() && MixRules.djVisual(item.title)
                && ModePrefs.musicWindow(this, profile, mode, System.currentTimeMillis()).partyDj;
    }

    private boolean activeMusicVibeAllows(ShelfItem item) {
        String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        return stationAllows(item, ModePrefs.channel(this, profile, mode),
                ModePrefs.musicWindow(this, profile, mode, System.currentTimeMillis()).target);
    }

    private static boolean stationAllows(ShelfItem item, MusicSequence.Channel station, AppPrefs.MusicLyrics lyrics) {
        return item != null && item.music() && musicLyricsAllowed(item, lyrics)
                && station.accepts(item.musicGenre, item.mix());
    }

    private void rerankMusicSelection() {
        fullBack.cancelReturn();
        SongReservePrefs.save(this, ModeTastes.scope(listeningProfile, listeningViewMode), new SongReserve());
        resetReserve(listeningProfile, listeningViewMode, null);
        musicPlanAt = System.currentTimeMillis();
        if (!fullscreen || nextTransition || dislikeAdvance != null) return;
        ShelfItem playing = current();
        MusicSequence.Channel channel = ModePrefs.channel(this, listeningProfile, listeningViewMode);
        MusicSequence.Target target = ModePrefs.musicWindow(this, listeningProfile, listeningViewMode, musicPlanAt).target;
        musicHandoffToken = musicItem(playing)
                && (!stationAllows(playing, channel, target) || !musicLyricsAllowed(playing)) ? showToken : -1;
        prepareFullNext(playing);
    }

    private void closeListeningModes() {
        listeningSummary = false;
        listeningCursor = -1;
        channelChoices = null;
        updatePlayerButtons();
        holdPlaybackControls();
    }

    private void applyListeningMode(int option) {
        if (listeningCursor < 0) return;
        closeListeningModes();
        if (!currentScope(listeningProfile, listeningViewMode) || option == selectedListeningMode) return;
        ModePrefs.ListeningMode selection = ModePrefs.ListeningMode.values()[option];
        ModePrefs.listeningMode(this, listeningProfile, listeningViewMode, selection);
        if (islandNow() < listeningModeUntil) fullListeningModeLabel = selection.label;
        rerankMusicSelection();
    }

    private void activatePlayerButton(int button) {
        String name = button == PlayerButtonFocus.PREVIOUS ? "Previous"
                : button == PlayerButtonFocus.NEXT ? "Next"
                : button == PlayerButtonFocus.MUTE ? (musicPlayer(current()) ? "Queue" : "Mute")
                : button == PlayerButtonFocus.CAPTIONS ? "CC"
                : button == PlayerButtonFocus.BOOKMARK ? "Bookmark"
                : button == PlayerButtonFocus.LIKE ? "Like"
                : button == PlayerButtonFocus.DISLIKE ? "Dislike"
                : button == PlayerButtonFocus.MODE ? "Station and mood"
                : button == PlayerButtonFocus.LIKED ? "Liked songs" : "More";
        android.util.Log.i("HomeLauncher", "player button: " + name + " focus=" + playerFocus.focused());
        if (button == PlayerButtonFocus.PREVIOUS) previousFull();
        else if (button == PlayerButtonFocus.NEXT) manualFullNext();
        else if (button == PlayerButtonFocus.MUTE) {
            if (musicPlayer(current())) openMusicQueue();
            else backdrop.toggleFullscreenMute();
        }
        else if (button == PlayerButtonFocus.CAPTIONS) {
            if (!backdrop.captionsAvailable()) playerButtons.shakeCaptions();
            else {
                playerCaptions = !playerCaptions;
                AppPrefs.p(this).edit().putBoolean(PLAYER_CAPTIONS, playerCaptions).apply();
                backdrop.setCaptions(playerCaptions);
            }
        } else if (button == PlayerButtonFocus.MORE) showPlayerInfo();
        else if (button == PlayerButtonFocus.MODE && musicPlayer(current())) chooseMusicStationAndMood();
        else if (button == PlayerButtonFocus.LIKED && musicPlayer(current())) openLikedSongs();
        else if (button == PlayerButtonFocus.BOOKMARK) toggleWatchlist();
        else if (button == PlayerButtonFocus.LIKE || button == PlayerButtonFocus.DISLIKE)
            toggleFullVote(button == PlayerButtonFocus.LIKE ? 1 : -1);
        updatePlayerButtons();
    }

    private static final String FEEDBACK_ALERT = "playback-feedback";
    private static final long FEEDBACK_ALERT_MS = 2_000;
    private int fullView, fullVote;
    private int quickLikeShow = -1, quickLikePresses;
    private boolean quickLikeOkDown;
    private final PlaybackInput.DislikeCountdown dislikeCountdown = new PlaybackInput.DislikeCountdown();
    private Runnable dislikeAdvance;
    private boolean dislikeEndedNaturally;

    private void loadFullVote() {
        fullVote = 0;
        ShelfItem item = current();
        if (item != null && hasPreview(item)) voteWork(item, 0, false);
    }

    private void toggleFullVote(int value) {
        if (value < 0 && fullVote < 0 && dislikeAdvance != null) cancelDislikeAdvance();
        ShelfItem item = current();
        if (fullscreen && item != null && hasPreview(item)) voteWork(item, value, false);
    }

    private void musicTasteChanged(final String profile, final String mode) {
        h.post(new Runnable() { @Override public void run() {
            if (currentScope(profile, mode)) feeds.music.tasteChanged(HomeActivity.this, feeds, profile, mode);
        } });
    }

    private void voteWork(final ShelfItem item, final int pressed, final boolean onCard) {
        voteWork(item, pressed, onCard, false);
    }

    private void voteWork(final ShelfItem item, final int pressed, final boolean onCard, final boolean ensureLiked) {
        final String profile = AppPrefs.currentId(this), mode = activeMode(profile), tile = currentPkg;
        final int view = fullView, generation = showToken;
        final HistoryDb.Attempt attempt = fullAttempt != null && fullAttempt.item == item ? fullAttempt : null;
        final boolean personalized = forYou();
        ForYouStore.submit(this, profile, mode, pressed != 0, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                final int value;
                boolean rerankMusic = false;
                if (pressed == 0 || ensureLiked && feed.vote(feedId(item)) == 1) value = feed.vote(feedId(item));
                else {
                    ForYou.Item entry = item.music() ? rotationFeatures(item, tile, DayPart.NEUTRAL) : features(item, tile);
                    ForYou.Vote vote = feed.toggleVote(entry, pressed, System.currentTimeMillis());
                    PlaybackFeedback.describeMusic(HomeActivity.this, item, entry, vote);
                    ForYou.Item anchor = vote.value > 0 && !item.music()
                            ? rotationFeatures(item, tile, DayPart.NEUTRAL) : entry;
                    PlaybackFeedback.Result result = PlaybackFeedback.commit(HomeActivity.this, profile, mode, tile,
                            item, feed, vote, anchor, personalized, attempt == null ? null : attempt.id);
                    if (!result.saved) return;
                    rerankMusic = result.rerankMusic;
                    if (entry.recording != null && personalized) musicTasteChanged(profile, mode);
                    value = vote.value;
                }
                final boolean refreshNext = rerankMusic;
                h.post(new Runnable() { @Override public void run() {
                    if (generation != showToken || current() != item || !currentScope(profile, mode)) return;
                    if (refreshNext) {
                        resetReserve(profile, mode, value < 0 && item.music() ? item : null);
                        refreshMusicNext(item);
                    }
                    if (onCard) {
                        if (cardItem != item) return;
                        cardVote = value;
                        if (fullscreen) fullVote = value;
                        updateCardButtons();
                    } else {
                        if (!fullscreen || view != fullView) return;
                        fullVote = value;
                        updatePlayerButtons();
                        if (cardItem == item) {
                            cardVote = value;
                            updateCardButtons();
                        }
                    }
                    if (pressed != 0 && pausedAt < 0) showFeedback(value, pressed, onCard);
                    if (pressed != 0 && filmTrailer(item))
                        feeds.youtubeTile.titlesChanged(HomeActivity.this, feeds, profile, mode);
                } });
            }
        });
    }

    private void showFeedback(int value, int pressed, boolean onCard) {
        if (!onCard) cancelDislikeAdvance();
        long now = islandNow();
        int glyph = value == 0 ? (pressed > 0 ? Glyph.THUMB_UP : Glyph.THUMB_DOWN)
                : value > 0 ? Glyph.THUMB_UP_FILLED : Glyph.THUMB_DOWN_FILLED;
        island.put(Island.briefAlert(FEEDBACK_ALERT, new Glyph(glyph, null),
                value == 0 ? "Cleared" : value > 0 ? "Liked" : "Disliked", now, FEEDBACK_ALERT_MS));
        if (value < 0 && fullscreen && !onCard) {
            if (showingNext() || nextTransition) cancelFullNextCountdown();
            playerFocus.leave();
            controlsUntil = 0;
            nextCancelled = false;
            transitionDisliked = false;
            nextCountdownMs = PlaybackInput.DISLIKE_MS;
            nextDeadline = dislikeCountdown.start(now);
            if (fullNext != null) backdrop.prepareNext(fullNext, false);
            dislikeAdvance = new Runnable() { @Override public void run() {
                if (dislikeAdvance == this && dislikeCountdown.ready(islandNow(), false))
                    advanceAfterDislike();
            } };
            if (fullNext == null && !fullNextRanking) rankFullNext(current());
            h.postAtTime(dislikeAdvance, nextDeadline);
        }
        islandTick.run();
    }

    private void advanceAfterDislike() {
        if (fullNextRanking) {
            fullNextReady = new Runnable() { @Override public void run() {
                if (dislikeAdvance != null) advanceAfterDislike();
            } };
            return;
        }
        endDislikeCountdown();
        if (fullNext == null) {
            caughtUp();
            return;
        }
        final ShelfItem outgoing = current();
        if (musicItem(outgoing)) {
            final String profile = AppPrefs.currentId(this), mode = activeMode(profile), tile = currentPkg;
            sampleFull();
            final boolean early = fullAttempt == null || fullAttempt.playback.playedMs < 15_000;
            final long now = System.currentTimeMillis();
            ForYouStore.submit(this, profile, mode, true, new ForYouStore.Work() {
                @Override public void run(ForYou feed) {
                    if (early) feed.full.earlyBurstSkip(rotationFeatures(outgoing, tile, DayPart.NEUTRAL), now);
                }
            });
        }
        advanceFullNext(0, FullPlayback.Reason.NEXT, true);
    }

    private void endDislikeCountdown() {
        if (dislikeAdvance == null) return;
        h.removeCallbacks(dislikeAdvance);
        fullNextReady = null;
        dislikeAdvance = null;
        dislikeCountdown.cancel();
        nextDeadline = nextCountdownMs = 0;
    }

    private void cancelDislikeAdvance() {
        if (dislikeAdvance == null) return;
        endDislikeCountdown();
        backdrop.discardNextPlayers();
    }

    private void manualDockMusicNext(final ForYou.Signal skip) {
        final ShelfItem outgoing = current();
        final int token = showToken;
        final String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        sampleHomeWatch();
        final boolean early = homeWatched < 15_000;
        final long now = System.currentTimeMillis();
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                boolean flow = feed.full.skipMusicSlot(feedId(outgoing));
                final boolean shorten = early && feed.full.earlyBurstSkip(
                        rotationFeatures(outgoing, MusicRules.PACKAGE, DayPart.NEUTRAL), now) || flow;
                h.post(new Runnable() { @Override public void run() {
                    if (fullscreen || !resumed || showToken != token || current() != outgoing
                            || !currentScope(profile, mode)) return;
                    if (shorten) planNext();
                    advancePreview(skip);
                } });
            }
        });
    }

    private void manualFullNext() {
        if (dislikeAdvance != null) {
            runManualFullNext();
            return;
        }
        if (!fullscreen || !resumed || pausedAt >= 0 || nextTransition || manualNextWaiting) return;
        h.removeCallbacks(playFullNext);
        h.removeCallbacks(startOutgoingFade);
        backdrop.restoreOutgoing();
        nextDeadline = nextCountdownMs = 0;
        runManualFullNext();
    }

    private void runManualFullNext() {
        if (dislikeCountdown.ready(islandNow(), true)) {
            h.removeCallbacks(dislikeAdvance);
            advanceAfterDislike();
            return;
        }
        if (nextTransition || fullNextRecovery != null) {
            setManualNextStatus();
            return;
        }
        final ShelfItem outgoing = current();
        final String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        final String tile = currentPkg;
        final long now = System.currentTimeMillis();
        sampleFull();
        long played = fullAttempt == null ? 0 : fullAttempt.playback.playedMs;
        PlaybackBackStack.Entry<ShelfItem> result = fullBack.takeQuickReturn(played);
        if (result != null) {
            if (showingNext()) cancelFullNextCountdown();
            if (fullItemStarted) fullBack.push(outgoing, backdrop.fullPosition());
            settleFull(FullPlayback.Reason.PREVIOUS, null, false);
            restoreFullHistory(result.item, result.position);
            return;
        }
        final boolean early = played < 15_000;
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                if (musicItem(outgoing)) {
                    feed.full.skipMusicSlot(feedId(outgoing));
                    if (early) feed.full.earlyBurstSkip(rotationFeatures(outgoing, tile, DayPart.NEUTRAL), now);
                }
                feed.full.userNext(now);
            }
        });
        continueManualNext(false);
    }

    private void continueManualNext(final boolean retried) {
        if (!fullscreen || !resumed || pausedAt >= 0 || current() == null) return;
        if (fullNext != null) {
            setManualNextStatus();
            advanceFullNext(0, FullPlayback.Reason.NEXT, false);
            return;
        }
        if (!fullNextRanking && retried) {
            if (musicItem(current())) {
                String profile = AppPrefs.currentId(this);
                feeds.music.requestIfLow(this, feeds, profile, activeMode(profile));
            } else showManualNextUnavailable();
            return;
        }
        setManualNextStatus();
        final boolean startSearch = !fullNextRanking;
        if (startSearch) rankFullNext(current());
        fullNextReady = new Runnable() { @Override public void run() {
            if (manualNextWaiting) continueManualNext(retried || startSearch);
        } };
    }

    private final Runnable manualNextTimeout = new Runnable() {
        @Override public void run() {
            if (manualNextWaiting) showManualNextUnavailable();
        }
    };

    private void setManualNextStatus() {
        if (manualNextWaiting) return;
        manualNextWaiting = true;
        manualNextStartedAt = islandNow();
        measuredNextId = null;
        h.postDelayed(manualNextTimeout, 15_000);
        h.postDelayed(showManualNextSearch, 1_200);
    }

    private final Runnable showManualNextSearch = new Runnable() {
        @Override public void run() {
            if (!manualNextWaiting || fullNext != null || nextTransition) return;
            noticeTitle.fastMorph(true, 0, 240);
            island.put(Island.briefAlert(MANUAL_NEXT_STATUS, new Glyph(Glyph.TRACK_NEXT, null),
                    "Finding next track…", islandNow(), 30_000));
            islandTick.run();
        }
    };

    private void clearManualNextStatus() {
        if (!manualNextWaiting) return;
        manualNextWaiting = false;
        h.removeCallbacks(manualNextTimeout);
        h.removeCallbacks(showManualNextSearch);
        island.remove(MANUAL_NEXT_STATUS);
    }

    private void showManualNextUnavailable() {
        android.util.Log.i("HomeLauncher", "next response: outcome=unavailable elapsed_ms="
                + (islandNow() - manualNextStartedAt));
        clearManualNextStatus();
        island.put(Island.briefAlert(MANUAL_NEXT_STATUS, new Glyph(Glyph.INFO, null),
                "No playable next track ready", islandNow(), 3_000));
        islandTick.run();
    }

    private void previousFull() { previousFull(true); }

    private void previousFull(boolean restartCurrent) {
        clearManualNextStatus();
        if (!fullscreen || !resumed || pausedAt >= 0) return;
        ShelfItem playing = current();
        long position = islandNow() < seekDisplayUntil ? requestedPosition : backdrop.fullPosition();
        if (restartCurrent && musicItem(playing) && !backdrop.reportsLive(playing)
                && PlaybackBackStack.restartCurrent(position)) {
            cancelDislikeAdvance();
            if (showingNext() || nextTransition) cancelFullNextCountdown();
            seekFullPlayback(0);
            islandTick.run();
            return;
        }
        PlaybackBackStack.Entry<ShelfItem> previous = fullBack.pop();
        if (previous == null) shakePlaybackPill();
        else {
            cancelDislikeAdvance();
            if (showingNext() || nextTransition) cancelFullNextCountdown();
            ShelfItem outgoing = current();
            long resume = backdrop.fullPosition();
            settleFull(FullPlayback.Reason.PREVIOUS, null, false);
            restoreFullHistory(previous.item, previous.item.music() ? 0 : previous.position);
            if (musicItem(outgoing) && previous.item.music()) fullBack.revisitFrom(outgoing, resume);
        }
        island.put(Island.briefAlert("previous", new Glyph(Glyph.TRACK_PREVIOUS, null),
                fullBack.alert(), islandNow(), 2_000));
        islandTick.run();
    }

    private void restoreFullHistory(ShelfItem item, long position) {
        List<ShelfItem> updated = new ArrayList<>(items);
        String id = feedId(item);
        int found = 0;
        while (found < updated.size() && !id.equals(feedId(updated.get(found)))) found++;
        if (found == updated.size()) updated.add(item);
        else updated.set(found, item);
        items = updated;
        ++poolGeneration;
        index = found;
        replayPosition = position;
        tileState.put(currentPkg, new long[]{index, System.currentTimeMillis()});
        showCurrent(true, null);
    }

    private static final String WATCHLIST_ALERT = "watchlist";

    private LookupTitle watchlistTitle(ShelfItem item) {
        if (item == null || creatorVideo(item)
                || !(KindGlyph.MOVIE.equals(item.kind()) || KindGlyph.TV.equals(item.kind()))) return null;
        LookupTitle title = item.catalogueTitle();
        return title.name.isEmpty() ? null : title;
    }

    private void refreshWatchlist() {
        String profile = AppPrefs.currentId(this);
        if (profile.equals(watchlistProfile)) return;
        if (watchlistOverlay != null) closeWatchlist();
        clearBookmarkTitle();
        shownBookmarkTitles.clear();
        lastBookmarkTitle = 0;
        bookmarkTitleNext = false;
        watchlistProfile = profile;
        watchlistStore = WatchlistStore.get(this, profile);
        updateWatchlistCircle();
    }

    private void updateWatchlistCircle() {
        if (!fullscreen && bookmarkOwed) {
            bookmarkOwed = false;
            showBookmark();
            return;
        }
        showWeather(lastAmbient);
    }

    // ---- the watchlist as a Live Activity: 7 s in the weather's place, now and then ----------

    private static final long BOOKMARK_MS = 7_000;
    private long bookmarkUntil;
    private boolean lastAmbient = true, bookmarkOwed;

    private boolean bookmarkReveal, bookmarkTitleNext;
    private String bookmarkTitle;
    private CharSequence bookmarkTitleText;
    private Bitmap bookmarkPoster;
    private long lastBookmarkTitle;
    private int bookmarkRequest;
    private final java.util.Set<Long> shownBookmarkTitles = new java.util.HashSet<>();

    private void clearBookmarkTitle() {
        if (bookmarkTitle != null) bookmarkUntil = 0;
        bookmarkTitle = null;
        bookmarkTitleText = null;
        bookmarkPoster = null;
        ++bookmarkRequest;
    }

    private boolean bookmarkTitleEligible() {
        return idleEligible() && !inApps && !lowPower && cardItem == null && !cardHandoff && lastAmbient && !watchlistCircle.hasFocus()
                && idleTimer.idleFor(islandNow(), 60_000)
                && (previewState == PillSlotState.Preview.INACTIVE || previewState == PillSlotState.Preview.PLAYING);
    }

    private boolean showSavedTitle() {
        if (!bookmarkTitleEligible()) return false;
        final WatchlistStore store = watchlistStore;
        List<Watchlist.Entry> entries = store.entries();
        if (entries.isEmpty()) return false;
        boolean unseen = false;
        for (Watchlist.Entry entry : entries) unseen |= !shownBookmarkTitles.contains(entry.savedAt);
        if (!unseen) shownBookmarkTitles.clear();
        java.util.Collections.shuffle(entries, rankingRandom);
        Watchlist.Entry selected = null;
        for (Watchlist.Entry entry : entries) {
            if (shownBookmarkTitles.contains(entry.savedAt)) continue;
            selected = entry;
            if (entry.savedAt != lastBookmarkTitle) break;
        }
        if (selected == null) return false;
        final Watchlist.Entry entry = selected;
        final int request = ++bookmarkRequest, diameter = pillMetrics.diameter;
        final java.io.File file = store.image(entry.posterFile);
        Workers.IO.execute(new Runnable() {
            @Override public void run() {
                final Bitmap art = ArtworkStorage.decodeCircle(file, diameter);
                h.post(new Runnable() {
                    @Override public void run() {
                        if (request != bookmarkRequest || !bookmarkTitleEligible() || store != watchlistStore) return;
                        Watchlist.Entry saved = store.find(LookupTitle.parse(entry.title), entry.year);
                        if (saved == null || saved.savedAt != entry.savedAt) return;
                        shownBookmarkTitles.add(entry.savedAt);
                        lastBookmarkTitle = entry.savedAt;
                        bookmarkTitleNext = false;
                        bookmarkTitle = entry.title + (entry.year > 0 ? " · " + entry.year : "");
                        android.text.TextPaint paint = new android.text.TextPaint(clockText.getPaint());
                        paint.setTextScaleX(1f);
                        bookmarkTitleText = android.text.TextUtils.ellipsize(bookmarkTitle, paint,
                                pillTextWidth(), android.text.TextUtils.TruncateAt.END);
                        bookmarkPoster = art;
                        startBookmarkPop();
                    }
                });
            }
        });
        return true;
    }

    /** Shows the bookmark for 7 s (after a save, on ▶ from the last dock app, or now and then). */
    private void showBookmark() {
        if (watchlistStore == null || watchlistStore.size() == 0) return;
        if (fullscreen) { bookmarkOwed = true; return; }
        clearBookmarkTitle();
        startBookmarkPop();
    }

    private void startBookmarkPop() {
        bookmarkUntil = islandNow() + BOOKMARK_MS;
        h.removeCallbacks(bookmarkEnd);
        h.postDelayed(bookmarkEnd, BOOKMARK_MS);
        showWeather(lastAmbient);
    }

    private final Runnable bookmarkEnd = new Runnable() {
        @Override public void run() {
            if (watchlistCircle.hasFocus()) { h.postDelayed(this, 1_000); return; }
            bookmarkReveal = false;
            clearBookmarkTitle();
            showWeather(lastAmbient);
        }
    };

    /** Now and then, never on a schedule: every 5–14 min, about half the time, only when the pill is calm. */
    private void scheduleBookmarkTick() {
        h.removeCallbacks(bookmarkTick);
        h.postDelayed(bookmarkTick, (long) ((5 + Math.random() * 9) * 60_000));
    }

    private final Runnable bookmarkTick = new Runnable() {
        @Override public void run() {
            if (idleEligible() && !inApps && !lowPower && lastAmbient && watchlistStore != null
                    && watchlistStore.size() > 0 && islandNow() >= bookmarkUntil && !watchlistCircle.hasFocus()
                    && Math.random() < .5) {
                if (!bookmarkTitleNext) {
                    showBookmark();
                    bookmarkTitleNext = true;
                } else showSavedTitle();
            }
            scheduleBookmarkTick();
        }
    };

    /** ▶ from the last dock app: bring the bookmark into the pill so it can take focus. */
    private boolean revealBookmark() {
        bookmarkReveal = true;
        showBookmark();
        return watchlistCircle.getVisibility() == View.VISIBLE;
    }

    private void toggleWatchlist() {
        final ShelfItem item = current();
        final LookupTitle title = watchlistTitle(item);
        if (title == null) return;
        final WatchlistStore store = watchlistStore;
        int year = item.lookupYear(title);
        Watchlist.Entry saved = store.find(title, year);
        if (saved != null) {
            if (!store.remove(saved)) return;
            watchlistAlert("Removed", Glyph.BOOKMARK);
        } else {
            boolean youtube = !ShelfItem.PLEX.equals(item.source) && item.previewUrl == null && item.youtubeId != null;
            String source = Providers.get(this).watchlistSource(youtube, item.channelId);
            final Watchlist.Entry pending = store.add(title, year, source);
            if (pending == null) return;
            watchlistAlert("Added to Watchlist", Glyph.BOOKMARK_FILLED);
            showBookmark();
            final Context app = getApplicationContext();
            Workers.NETWORK.execute(new Runnable() {
                @Override public void run() {
                    store.enrich(app, item, pending);
                    h.post(new Runnable() {
                        @Override public void run() {
                            HomeActivity home = activeHome;
                            if (home == null || home.isDestroyed() || home.watchlistStore != store) return;
                            home.updateWatchlistCircle();
                            if (home.watchlistOverlay != null) home.watchlistOverlay.refresh();
                            if (home.fullscreen) home.updatePlayerButtons();
                        }
                    });
                }
            });
        }
        updateWatchlistCircle();
        if (cardItem == item) updateCardButtons();
    }

    private void watchlistAlert(String title, int glyph) {
        String profile = AppPrefs.currentId(this);
        feeds.youtubeTile.titlesChanged(this, feeds, profile, activeMode(profile));
        island.remove(WATCHLIST_ALERT);
        island.put(Island.briefAlert(WATCHLIST_ALERT, new Glyph(glyph, null), title, islandNow(), 2_500));
        islandTick.run();
    }

    private void openWatchlist() {
        if (fullscreen || watchlistOverlay != null || watchlistStore.size() == 0) return;
        homeFocusPolicy = homeContent.getDescendantFocusability();
        homeContent.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        h.removeCallbacks(startPreview);
        h.removeCallbacks(rotate);
        watchlistOverlay = new WatchlistOverlay(this, watchlistStore, root.getWidth(), new Runnable() {
            @Override public void run() {
                updateWatchlistCircle();
                String profile = AppPrefs.currentId(HomeActivity.this);
                feeds.youtubeTile.titlesChanged(HomeActivity.this, feeds, profile, activeMode(profile));
            }
        });
        root.addView(watchlistOverlay, match());
        watchlistOverlay.focusContent();
        scheduleIdleCheck();
    }

    private void closeWatchlist() {
        root.removeView(watchlistOverlay);
        watchlistOverlay = null;
        homeContent.setDescendantFocusability(homeFocusPolicy);
        if (!watchlistCircle.isShown() || !watchlistCircle.requestFocus()) focusDock();
        scheduleIdleCheck();
        if (backdrop.previewing()) scheduleRotation();
        else h.postDelayed(startPreview, PREVIEW_DELAY_MS);
    }

    private void showPlayerInfo() {
        final ShelfItem item = current();
        if (item == null || playerInfoSheet != null) return;
        final String key = pillKey(item);
        final PlayerInfoSheet sheet = new PlayerInfoSheet(this, item, creatorVideo(item), root.getWidth());
        playerInfoSheet = sheet;
        playerInfoKey = key;
        root.addView(sheet, match());
        if (item.music()) {
            sheet.show();
            requestMusicInfo(item, sheet);
            return;
        }
        final PillInfo cached = pillInfo.get(key);
        updatePlayerInfo(sheet, cached);
        sheet.show();
        if (freshPillInfo(cached, item) || !playerInfoLoading.add(key)) return;
        updateInfoLoadingButton();

        // Opening the sheet is interactive, even while the bulk metadata queue is parked for playback.
        Workers.NETWORK.execute(new Runnable() {
            @Override public void run() {
                try {
                    final PillInfo info = resolvePillInfo(item);
                    pillInfo.put(key, info);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (playerInfoSheet != null && key.equals(playerInfoKey)) updatePlayerInfo(playerInfoSheet, info);
                        }
                    });
                } finally {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            playerInfoLoading.remove(key);
                            updateInfoLoadingButton();
                            if (!isDestroyed() && key.equals(pillKey(pillCurrent))) applyPillInfo();
                        }
                    });
                }
            }
        });
    }

    private boolean nearPlayerInfo() {
        int focused = playerFocus.focused();
        return fullscreen && resumed && !lowPower && pausedAt < 0 && playerInfoSheet == null
                && fullNext != null && !fullNextRanking && !reservePlanning && !nextTransition
                && listeningCursor < 0 && playerFocus.trayOpen()
                && (focused == PlayerButtonFocus.LIKED || focused == PlayerButtonFocus.MORE
                    || focused == PlayerButtonFocus.MUTE);
    }

    private void updateInfoApproach() {
        int focus = nearPlayerInfo() && musicItem(current()) ? playerFocus.focused() : PlayerButtonFocus.NONE;
        if (infoApproach == focus) return;
        infoApproach = focus;
        h.removeCallbacks(warmPlayerInfo);
        if (focus != PlayerButtonFocus.NONE)
            h.postDelayed(warmPlayerInfo, focus == PlayerButtonFocus.MORE ? 140 : 300);
    }

    private void updateInfoLoadingButton() {
        if (playerButtons == null) return;
        ShelfItem item = current();
        boolean loadingMusic = musicItem(item) && musicInfoLoad != null && !musicInfoLoad.cancelled
                && musicInfoLoad.info == null;
        boolean loadingOther = item != null && !item.music() && playerInfoLoading.contains(pillKey(item));
        playerButtons.infoLoading(loadingMusic || loadingOther);
    }

    private void cancelMusicInfoWarmup() {
        h.removeCallbacks(warmPlayerInfo);
        infoApproach = PlayerButtonFocus.NONE;
        if (musicInfoLoad != null) musicInfoLoad.cancelled = true;
        musicInfoLoad = null;
        updateInfoLoadingButton();
    }

    private static final class MusicInfoLoad {
        final SongDetailsCache.Recording recording;
        final String profile, mode;
        final long started = android.os.SystemClock.uptimeMillis();
        volatile boolean cancelled;
        volatile boolean open;
        long openedAt;
        PlayerInfoSheet sheet;
        MusicArtistInfo info;
        List<ArtistTopSongs.Song> songs;
        MusicArtistInfo.GrammyCounts awards;
        boolean extrasStarted, awardsQueried;
        int seconds;
        String genre;

        MusicInfoLoad(SongDetailsCache.Recording recording, String profile, String mode) {
            this.recording = recording;
            this.profile = profile;
            this.mode = mode;
        }

        boolean matches(SongDetailsCache.Recording other, String profile, String mode) {
            return recording.key.equals(other.key) && this.profile.equals(profile) && this.mode.equals(mode)
                    && android.os.SystemClock.uptimeMillis() - started < 5 * 60_000L;
        }
    }

    private void requestMusicInfo(ShelfItem item, PlayerInfoSheet sheet) {
        MixTracklist.Track track = item.mix() ? mixTrack(item, backdrop.fullPosition(), backdrop.fullDuration()) : null;
        SongDetailsCache.Recording recording = track == null ? new SongDetailsCache.Recording(item)
                : new SongDetailsCache.Recording(track.artist, track.title);
        int seconds = track == null ? (int) (backdrop.fullDuration() / 1000) : 0;
        String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        if (sheet != null) h.removeCallbacks(warmPlayerInfo);
        if (recording.key == null) {
            if (sheet != null) sheet.music(recording, null, seconds, item.musicGenre);
            return;
        }
        MusicInfoLoad load = musicInfoLoad;
        if (load == null || !load.matches(recording, profile, mode)) {
            if (load != null) load.cancelled = true;
            musicInfoLoad = load = new MusicInfoLoad(recording, profile, mode);
            updateInfoLoadingButton();
            loadMusicInfo(load);
        }
        if (sheet == null) return;
        load.sheet = sheet;
        load.open = true;
        load.openedAt = android.os.SystemClock.uptimeMillis();
        load.seconds = seconds;
        load.genre = item.musicGenre;
        sheet.music(recording, load.info, seconds, load.genre);
        if (load.songs != null) sheet.topSongs(load.songs);
        if (load.awards != null) sheet.grammys(load.awards);
        android.util.Log.i("HomeLauncher", "music info: open cached=" + (load.info != null)
                + " warm_ms=" + (load.openedAt - load.started));
        if (load.info != null) scheduleMusicInfoExtras(load);
    }

    private void loadMusicInfo(final MusicInfoLoad load) {
        Workers.PLAYER_INFO.execute(new Runnable() { @Override public void run() {
            if (load.cancelled) return;
            MusicArtistInfo info;
            Net.titleTimeouts(true);
            try {
                info = MusicArtistInfo.load(HomeActivity.this, load.recording,
                        ModePrefs.tastes(HomeActivity.this, load.profile, load.mode));
            } finally {
                Net.titleTimeouts(false);
            }
            h.post(new Runnable() { @Override public void run() {
                if (load.cancelled || musicInfoLoad != load) return;
                load.info = info;
                updateInfoLoadingButton();
                if (load.sheet != null && playerInfoSheet == load.sheet) {
                    load.sheet.music(load.recording, info, load.seconds, load.genre);
                    android.util.Log.i("HomeLauncher", "music info: base ms="
                            + (android.os.SystemClock.uptimeMillis() - load.openedAt));
                    scheduleMusicInfoExtras(load);
                } else if (nearPlayerInfo() && !info.credits.isEmpty()) {
                    Images.get(HomeActivity.this).loadPortrait(info.credits.get(0).photo, dp(96),
                            new Images.Callback() { @Override public void onLoaded(Bitmap bitmap) { } });
                }
            } });
        } });
    }

    private void scheduleMusicInfoExtras(final MusicInfoLoad load) {
        if (load.extrasStarted || load.songs != null && load.awardsQueried) return;
        load.extrasStarted = true;
        h.postDelayed(new Runnable() { @Override public void run() {
            if (!load.open || load.cancelled) {
                load.extrasStarted = false;
                return;
            }
            Workers.PLAYER_INFO.execute(new Runnable() { @Override public void run() {
                final List<ArtistTopSongs.Song> songs = load.songs == null && load.open && !load.cancelled
                        ? ArtistTopSongs.load(load.recording.artist, load.info.top) : null;
                if (songs != null) ArtistTopSongs.addVideoViews(songs, feeds.music.items(load.profile, load.mode));
                final boolean queryAwards = !load.awardsQueried && load.open && !load.cancelled;
                final MusicArtistInfo.GrammyCounts awards = queryAwards
                        ? MusicArtistInfo.grammys(load.info.artist, load.recording.title) : null;
                h.post(new Runnable() { @Override public void run() {
                    if (load.cancelled || musicInfoLoad != load) return;
                    load.extrasStarted = false;
                    if (songs != null) load.songs = songs;
                    if (queryAwards) {
                        load.awardsQueried = true;
                        load.awards = awards;
                    }
                    if (load.sheet == null || playerInfoSheet != load.sheet) return;
                    if (songs != null) load.sheet.topSongs(songs);
                    if (awards != null) load.sheet.grammys(awards);
                } });
            } });
        } }, 240);
    }

    private boolean choosingInfoArtist;

    private void playInfoArtist(final PlayerInfoSheet sheet, final String artist) {
        if (choosingInfoArtist) return;
        choosingInfoArtist = true;
        sheet.artistStatus("Finding a song by " + artist + "…");
        final String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        final int token = showToken;
        final ShelfItem outgoing = current();
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                final Set<String> disliked = feed.dislikedVideos();
                Workers.NETWORK.execute(new Runnable() {
                    @Override public void run() {
                        ShelfItem selected = null;
                        ModeTastes tastes = ModePrefs.tastes(HomeActivity.this, profile, mode);
                        List<ShelfItem> songs = feeds.musicItems(profile, mode);
                        String key = MusicRules.artistKey(artist);
                        for (ShelfItem song : songs) {
                            if (song.music() && !song.mix() && song.youtubeId != null && hasPreview(song)
                                    && !disliked.contains(song.youtubeId) && musicArtistAllowed(song, tastes)
                                    && song.channelName != null && key.equals(MusicRules.artistKey(song.channelName))) {
                                selected = song;
                                break;
                            }
                        }
                        if (selected == null) try {
                            Deezer source = MusicArtistInfo.source(HomeActivity.this);
                            MusicRadio.Artist found = MusicRadio.resolve(source, artist);
                            String artistGenre = found == null ? null : MusicRadio.artistGenre(source, found);
                            if (found != null) for (Object row : MusicRadio.data(source.read("/artist/" + found.id + "/top?limit=4"), 4)) {
                                MusicRadio.Track track = MusicRadio.track(row, found, null);
                                if (track == null || MusicRadio.avoided(track, new SharedLikes.Artists(tastes.avoidArtists))) continue;
                                track.genre = artistGenre;
                                selected = MusicFeeds.resolveRadioTrack(HomeActivity.this, feeds, songs, disliked, track);
                                if (selected != null && hasPreview(selected) && musicArtistAllowed(selected, tastes)) break;
                                selected = null;
                            }
                        } catch (java.io.IOException e) {
                            android.util.Log.d("HomeLauncher", "Suggested artist tracks unavailable", e);
                        }
                        final ShelfItem choice = selected;
                        h.post(new Runnable() { @Override public void run() {
                            choosingInfoArtist = false;
                            if (!fullscreen || playerInfoSheet != sheet || token != showToken || !currentScope(profile, mode)) return;
                            if (choice == null) {
                                sheet.artistStatus("No playable song found for " + artist);
                                return;
                            }
                            removePlayerInfo(sheet);
                            if (fullItemStarted) fullBack.push(outgoing, backdrop.fullPosition());
                            if (backdrop.playbackPaused()) backdrop.togglePlaybackPause();
                            List<ShelfItem> updated = new ArrayList<>(items);
                            index = keepCatalogueNext(updated, choice, index);
                            items = updated;
                            for (int i = 0; i < items.size(); i++)
                                if (feedId(choice).equals(feedId(items.get(i)))) { index = i; break; }
                            replayPosition = -1;
                            approvedMusicPreview = showToken + 1;
                            approvedMusicItem = current();
                            showCurrent();
                        } });
                    }
                });
            }
        });
    }

    private void updatePlayerInfo(PlayerInfoSheet sheet, PillInfo info) {
        sheet.populate(info == null ? genre : info.genre, info == null ? cachedRuntime : info.minutes,
                info == null ? null : info.ratings, info == null ? null : info.credits);
    }

    private void closePlayerInfo() {
        final PlayerInfoSheet sheet = playerInfoSheet;
        sheet.close(new Runnable() {
            @Override public void run() {
                if (playerInfoSheet != sheet) return;
                removePlayerInfo(sheet);
                holdPlaybackControls();
                if (fullPillMode == PLAYER && !previewFailed) {
                    playerFocus.focus(PlayerButtonFocus.MORE);
                    updatePlayerButtons();
                }
            }
        });
    }

    private void removePlayerInfo(PlayerInfoSheet sheet) {
        if (playerInfoSheet != sheet) return;
        playerInfoSheet = null;
        playerInfoKey = null;
        if (musicInfoLoad != null && musicInfoLoad.sheet == sheet) {
            musicInfoLoad.open = false;
            musicInfoLoad.sheet = null;
        }
        root.removeView(sheet);
    }

    private void openLikedSongs() {
        if (likedSongsPanel != null) return;
        final String profile = AppPrefs.currentId(this);
        final String currentMode = activeMode(profile);
        final boolean couple = ViewingModes.COUPLE.equals(currentMode);
        final String partner = couple ? ModePrefs.couplePartner(this, profile) : "";
        final LikedSongsPanel panel = new LikedSongsPanel(this, playerRegular, couple,
                new java.util.function.Consumer<HistoryDb.FeedbackCard>() {
                    @Override public void accept(HistoryDb.FeedbackCard card) { playLikedSong(card); }
                });
        likedSongsPanel = panel;
        int height = Math.min(dp(232), getResources().getDisplayMetrics().heightPixels * 45 / 100);
        openMusicPillPanel(panel, height);
        ForYouStore.enqueue(new Runnable() {
            @Override public void run() {
                List<HistoryDb.FeedbackCard> songs = new ArrayList<>();
                boolean loaded = false;
                for (ViewingModes.Mode mode : ModePrefs.get(HomeActivity.this, profile).modes) {
                    if (couple && !ViewingModes.DEFAULT.equals(mode.id) && !partner.equals(mode.id)
                            && !currentMode.equals(mode.id))
                        continue;
                    List<HistoryDb.FeedbackCard> cards = HistoryDb.get(HomeActivity.this).feedbackCards(profile, mode.id);
                    if (cards == null) continue;
                    loaded = true;
                    for (HistoryDb.FeedbackCard card : cards)
                        if (card.vote.kind == FeedbackCards.Kind.SONGS && card.vote.value == 1) songs.add(card);
                }
                final boolean available = loaded;
                h.post(new Runnable() {
                    @Override public void run() {
                        if (likedSongsPanel == panel && currentScope(profile, currentMode))
                            panel.setSongs(available ? songs : null);
                    }
                });
            }
        });
    }

    private void playLikedSong(final HistoryDb.FeedbackCard card) {
        final LikedSongsPanel panel = likedSongsPanel;
        if (panel == null || card == null) return;
        final String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        panel.playbackMessage("Finding the video", true);
        ForYouStore.submit(this, profile, mode, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                final Set<String> excluded = feed.dislikedVideos();
                Workers.MUSIC_VIDEO.execute(new Runnable() {
                    @Override public void run() {
                        ShelfItem resolved = null;
                        try { resolved = FeedbackDetails.playable(HomeActivity.this, card, profile, mode, excluded); }
                        catch (RuntimeException error) {
                            android.util.Log.w("HomeLauncher", "Could not open liked song", error);
                        }
                        final ShelfItem song = resolved;
                        h.post(new Runnable() {
                            @Override public void run() {
                                if (likedSongsPanel != panel || !fullscreen || !currentScope(profile, mode)) return;
                                if (song == null || !musicPlaybackAllowed(song, false)) {
                                    panel.playbackMessage("This song is unavailable", false);
                                    return;
                                }
                                closeLikedSongs();
                                startSelectedPlayback(song, MusicRules.PACKAGE, feeds.musicItems(profile, mode));
                            }
                        });
                    }
                });
            }
        });
    }

    private void closeLikedSongs() {
        if (likedSongsPanel == null) return;
        View panel = likedSongsPanel;
        likedSongsPanel = null;
        closeMusicPillPanel(panel);
    }

    private void openMusicQueue() {
        if (musicQueuePanel != null) {
            closeMusicQueue();
            return;
        }
        musicQueuePanel = new android.widget.LinearLayout(this);
        musicQueuePanel.setOrientation(android.widget.LinearLayout.VERTICAL);
        musicQueuePanel.setPadding(0, dp(12), 0, dp(8));
        renderMusicQueue();
        openMusicPillPanel(musicQueuePanel, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private void closeMusicQueue() {
        if (musicQueuePanel == null) return;
        View panel = musicQueuePanel;
        musicQueuePanel = null;
        queueTracks = Collections.emptyList();
        queueSelection = 0;
        queueBrowsing = false;
        closeMusicPillPanel(panel);
    }

    private void openMusicPillPanel(View panel, int height) {
        pillView.swap();
        playbackBox.addView(panel, new LinearLayout.LayoutParams(-1, height));
        playbackBox.setPadding(0, dp(8), 0, 0);
        playbackWidth(dp(320));
        holdPlaybackControls();
        if (!MorphText.reduced(this)) {
            panel.setAlpha(.55f);
            panel.setTranslationY(-dp(8));
            panel.setScaleX(.98f);
            panel.animate().alpha(1f).translationY(0).scaleX(1f).setDuration(240)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(.95f)).start();
        }
    }

    private void closeMusicPillPanel(View panel) {
        pillView.swap();
        panel.animate().cancel();
        playbackBox.removeView(panel);
        playbackBox.setPadding(0, 0, 0, 0);
        renderedFullItem = null;
    }

    private void renderMusicQueue() {
        android.widget.LinearLayout panel = musicQueuePanel;
        if (panel == null) return;
        String profile = AppPrefs.currentId(this), mode = activeMode(profile);
        long now = System.currentTimeMillis();
        DayPart mood = rankingMood(profile, mode, now, true);
        MusicSequence.Channel channel = ModePrefs.channel(this, profile, mode);
        MusicSequence.Target target = ModePrefs.musicWindow(this, profile, mode, now).target;
        SongReserve reserve = SongReservePrefs.load(this, ModeTastes.scope(profile, mode));
        reserve.prune(now, mood.name(), null);
        List<ShelfItem> saved = new ArrayList<>();
        for (SongReserve.Entry entry : reserve.entries()) saved.add(reserveSong(entry));
        List<ShelfItem> upcoming = readyMusicQueue(profile, mode, saved, channel, target);
        if (panel.getChildCount() != 0 && sameQueueRows(queueTracks, upcoming)) {
            queueTracks = upcoming;
            return;
        }
        ShelfItem selected = queueTracks.isEmpty() ? null : queueTracks.get(queueSelection);
        queueSelection = Math.max(0, Math.min(queueSelection, upcoming.size() - 1));
        for (int i = 0; i < upcoming.size(); i++) {
            if (sameQueueSong(selected, upcoming.get(i))) {
                queueSelection = i;
                break;
            }
        }
        queueTracks = upcoming;
        panel.removeAllViews();
        View divider = new View(this);
        divider.setBackgroundColor(0x21ffffff);
        LinearLayout.LayoutParams separator = new LinearLayout.LayoutParams(-1, dp(1));
        separator.bottomMargin = dp(10);
        panel.addView(divider, separator);
        TextView heading = timeLabel(playerRegular, Color.WHITE);
        heading.setTextSize(17);
        heading.setTypeface(playerRegular, Typeface.BOLD);
        heading.setText("Up Next");
        panel.addView(heading);
        if (upcoming.isEmpty()) {
            TextView empty = timeLabel(playerRegular, 0xbfffffff);
            empty.setPadding(0, dp(10), 0, 0);
            empty.setText("No songs queued yet");
            panel.addView(empty);
            return;
        }
        int number = 1;
        for (ShelfItem song : upcoming) {
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(7), dp(12), dp(7));
            GradientDrawable card = new GradientDrawable();
            card.setCornerRadius(dp(12));
            row.setBackground(card);
            TextView order = timeLabel(playerRegular, 0x99ffffff);
            order.setText(Integer.toString(number++));
            row.addView(order, new LinearLayout.LayoutParams(dp(24), -2));
            android.widget.LinearLayout labels = new android.widget.LinearLayout(this);
            labels.setOrientation(android.widget.LinearLayout.VERTICAL);
            row.addView(labels, new android.widget.LinearLayout.LayoutParams(0, -2, 1));
            TextView title = timeLabel(playerRegular, Color.WHITE);
            title.setTextSize(16);
            title.setTypeface(playerRegular, Typeface.BOLD);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setText(song.songDisplayTitle());
            labels.addView(title);
            if (!android.text.TextUtils.isEmpty(song.channelName)) {
                TextView artist = timeLabel(playerRegular, 0xe0ffffff);
                artist.setTextSize(14);
                artist.setPadding(0, dp(2), 0, 0);
                artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
                artist.setText(song.channelName);
                labels.addView(artist);
            }
            android.widget.LinearLayout.LayoutParams cardLayout = new android.widget.LinearLayout.LayoutParams(-1, -2);
            cardLayout.topMargin = dp(6);
            final int rowIndex = number - 2;
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    if (rowIndex < queueTracks.size()) playQueueSong(queueTracks.get(rowIndex));
                }
            });
            row.setFocusable(false);
            panel.addView(row, cardLayout);
            styleQueueCard(row, number - 2 == queueSelection);
        }
    }

    private boolean queueReady(ShelfItem song, MusicSequence.Channel station,
                               MusicSequence.Target target, boolean liveDue) {
        return song != null && song.music() && !musicUnavailable(song) && hasPreview(song)
                && stationAllows(song, station, target) && musicPlaybackAllowed(song, liveDue);
    }

    private List<ShelfItem> readyMusicQueue(String profile, String mode, List<ShelfItem> reserve,
                                            MusicSequence.Channel station, MusicSequence.Target target) {
        List<ShelfItem> ready = new ArrayList<>();
        if (fullNextPlan != null && fullNextPlan.matches(profile, mode, currentPkg)
                && queueReady(fullNext, station, target, musicLiveCadence.due())) ready.add(fullNext);
        for (ShelfItem song : reserve) {
            if (ready.size() == SongReserve.SIZE) break;
            if (!queueReady(song, station, target, false)) continue;
            boolean duplicate = sameQueueSong(current(), song);
            for (ShelfItem other : ready) duplicate |= sameQueueSong(other, song);
            if (!duplicate) ready.add(song);
        }
        return ready;
    }

    private void playQueueSong(ShelfItem song) {
        if (!fullscreen || !resumed || pausedAt >= 0 || nextTransition || song == null
                || sameQueueSong(current(), song)) return;
        if (!activeMusicVibeAllows(song) || !musicPlaybackAllowed(song, musicLiveCadence.due())) {
            islandAlert("This queued song is unavailable", null, null);
            return;
        }
        boolean prepared = fullNextPlan != null && sameQueueSong(fullNext, song)
                && resolveFullNext(fullNextPlan) >= 0;
        closeMusicQueue();
        fullBack.cancelReturn();
        clearManualNextStatus();
        if (!prepared) {
            cancelFullNextCountdown();
            clearFullNext();
            List<ShelfItem> updated = new ArrayList<>(items);
            index = keepCatalogueNext(updated, song, index);
            for (int i = 0; i < updated.size(); i++) {
                if (feedId(song).equals(feedId(updated.get(i)))) {
                    updated.set(i, song);
                    break;
                }
            }
            items = updated;
            String profile = AppPrefs.currentId(this), mode = activeMode(profile);
            fullMusicWindow = ModePrefs.musicWindow(this, profile, mode, System.currentTimeMillis());
            setFullNext(new FullNextPlan<>(profile, mode, currentPkg, poolGeneration,
                    feedId(song), song, false, false, null));
        }
        h.removeCallbacks(startOutgoingFade);
        backdrop.restoreOutgoing();
        nextDeadline = nextCountdownMs = 0;
        advanceFullNext(0, FullPlayback.Reason.NEXT, false);
    }

    private void moveQueueSelection() {
        if (queueTracks.isEmpty()) return;
        int next = (queueSelection + 1) % queueTracks.size();
        if (next == queueSelection) return;
        styleQueueCard(musicQueuePanel.getChildAt(queueSelection + 2), false);
        queueSelection = next;
        styleQueueCard(musicQueuePanel.getChildAt(queueSelection + 2), true);
    }

    private void styleQueueCard(View row, boolean selected) {
        GradientDrawable card = (GradientDrawable) row.getBackground();
        card.setColor(selected ? 0x2effffff : 0x12ffffff);
        card.setStroke(dp(1), selected ? 0x55ffffff : 0x14ffffff);
    }

    private static boolean sameQueueRows(List<ShelfItem> previous, List<ShelfItem> next) {
        if (previous.size() != next.size()) return false;
        for (int i = 0; i < previous.size(); i++) {
            ShelfItem a = previous.get(i), b = next.get(i);
            if (!feedId(a).equals(feedId(b)) || !java.util.Objects.equals(a.channelName, b.channelName)
                    || !java.util.Objects.equals(a.songDisplayTitle(), b.songDisplayTitle())) return false;
        }
        return true;
    }

    private static boolean sameQueueSong(ShelfItem first, ShelfItem second) {
        return first != null && (feedId(first).equals(feedId(second))
                || SongMatch.matches(first.channelName, first.title, second.channelName, second.title));
    }

    private boolean fullscreenKey(KeyEvent event) {
        int key = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean firstDown = down && event.getRepeatCount() == 0;
        boolean ok = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (firstDown && !ok) quickLikeShow = -1;
        if (likedSongsPanel != null) {
            if (key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN
                    || key == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(event);
            if (firstDown && key == KeyEvent.KEYCODE_BACK) {
                closeLikedSongs();
                playerFocus.focus(PlayerButtonFocus.LIKED);
                holdPlaybackControls();
                updatePlayerButtons();
            } else if (firstDown && ok) playLikedSong(likedSongsPanel.selectedSong());
            else if (down) likedSongsPanel.navigate(key);
            return true;
        }
        if (musicQueuePanel != null) {
            if (key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN
                    || key == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(event);
            if (firstDown && (key == KeyEvent.KEYCODE_MEDIA_NEXT || key == KeyEvent.KEYCODE_MEDIA_PREVIOUS))
                closeMusicQueue();
            else {
                if (firstDown && (key == KeyEvent.KEYCODE_BACK
                        || key == KeyEvent.KEYCODE_DPAD_UP)) {
                    closeMusicQueue();
                    playerFocus.focus(PlayerButtonFocus.MUTE);
                    holdPlaybackControls();
                    updatePlayerButtons();
                } else if (ok && !down && !event.isCanceled() && !queueTracks.isEmpty()) {
                    playQueueSong(queueTracks.get(queueSelection));
                } else if (firstDown && key == KeyEvent.KEYCODE_DPAD_LEFT && queuePreviousWanted()) {
                    previousFull(false);
                } else if (down && key == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (!queueTracks.isEmpty() && !queueBrowsing) {
                        queueBrowsing = true;
                        islandTick.run();
                    }
                    moveQueueSelection();
                } else if (down && playerFocus.trayOpen()) {
                    holdPlaybackControls();
                }
                return true;
            }
        }
        if (firstDown && key == KeyEvent.KEYCODE_BACK && manualNextWaiting) {
            clearManualNextStatus();
            if (nextTransition) cancelFullNextCountdown();
            playerFocus.leave();
            hidePlaybackControls();
            return true;
        }
        if (firstDown) refreshAfterMusicIdle(true);
        if (down) noteFullscreenKey();
        if (key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN
                || key == KeyEvent.KEYCODE_VOLUME_MUTE) {
            if (down && playerFocus.focused() != PlayerButtonFocus.NONE) holdPlaybackControls();
            return super.dispatchKeyEvent(event);
        }
        if (key == KeyEvent.KEYCODE_MEDIA_NEXT || key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            if (firstDown) {
                if (playerInfoSheet != null) removePlayerInfo(playerInfoSheet);
                if (key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) previousFull();
                else manualFullNext();
                if (fullscreen && !previewFailed) {
                    playerInfoLine = true;
                    holdPlaybackControls();
                    updatePlayerButtons();
                }
            }
            return true;
        }
        if (listeningCursor >= 0) {
            if (firstDown && key == KeyEvent.KEYCODE_DPAD_DOWN) {
                playerFocus.leave();
                closeListeningModes();
            } else if (firstDown && key == KeyEvent.KEYCODE_BACK) {
                if (listeningSummary) closeListeningModes();
                else chooseMusicStationAndMood();
            }
            else if (down && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                int move = key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                int count = listeningSummary ? 2 : channelChoices == null ? LISTENING_LABELS.length : channelChoices.size();
                listeningCursor = Math.max(0, Math.min(count - 1, listeningCursor + move));
                updatePlayerButtons();
            } else if (ok && !down && !event.isCanceled()) {
                if (listeningSummary) openMusicChoice(listeningCursor);
                else if (channelChoices == null) applyListeningMode(listeningCursor);
                else applyChannel(listeningCursor);
            }
            return true;
        }
        if (dislikeAdvance != null && firstDown
                && (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_DPAD_DOWN)) {
            playerFocus.leave();
            cancelDislikeAdvance();
            islandTick.run();
            return true;
        }
        if (playerInfoSheet != null) {
            if (firstDown && key == KeyEvent.KEYCODE_BACK) closePlayerInfo();
            else if (firstDown && ok && playerInfoSheet.suggestedArtist() != null)
                playInfoArtist(playerInfoSheet, playerInfoSheet.suggestedArtist());
            else if (down && key == KeyEvent.KEYCODE_DPAD_DOWN) playerInfoSheet.scroll(1);
            else if (down && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT))
                playerInfoSheet.move(key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
            else if (down && key == KeyEvent.KEYCODE_DPAD_UP) playerInfoSheet.scroll(-1);
            return true;
        }
        if (dislikeAdvance != null && firstDown && key == KeyEvent.KEYCODE_DPAD_UP) {
            if (playerFocus.focused() == PlayerButtonFocus.NONE) {
                playerFocus.focus(PlayerButtonFocus.DISLIKE);
                holdPlaybackControls();
            } else playerFocus.leave();
            islandTick.run();
            return true;
        }
        if (ok && quickLikeShow == showToken && islandNow() < controlsUntil
                && !previewFailed && !showingNext() && !nextTransition) {
            if (firstDown) quickLikeOkDown = true;
            if (!down) {
                boolean confirm = quickLikeOkDown && !event.isCanceled();
                quickLikeOkDown = false;
                if (confirm) {
                    if (++quickLikePresses == 1) playerFocus.focus(PlayerButtonFocus.LIKE);
                    else {
                        quickLikeShow = -1;
                        voteWork(current(), 1, false, true);
                    }
                    holdPlaybackControls();
                    updatePlayerButtons();
                }
            }
            return true;
        }
        if (ok && playerFocus.routesOk()) {
            int button = PlayerButtonFocus.NONE;
            if (down) playerFocus.okDown(!firstDown);
            else button = playerFocus.okUp(event.isCanceled());
            if (button != PlayerButtonFocus.NONE) activatePlayerButton(button);
            if (fullscreen) {
                holdPlaybackControls();
                updatePlayerButtons();
            }
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
            boolean up = key == KeyEvent.KEYCODE_DPAD_UP;
            if (!firstDown) return true;
            if (!previewFailed && !showingNext() && !nextTransition) {
                boolean visible = fullPillMode == PLAYER;
                PlayerButtonFocus.Vertical move = playerFocus.vertical(up, visible);
                if (move != PlayerButtonFocus.Vertical.EXIT) {
                    if (move == PlayerButtonFocus.Vertical.HIDE) hidePlaybackControls();
                    else {
                        cancelFromStart();
                        holdPlaybackControls();
                    }
                    updatePlayerButtons();
                    if (up && move == PlayerButtonFocus.Vertical.SHOW
                            && musicPlayer(current()) && hasPreview(current())) {
                        quickLikeShow = showToken;
                        quickLikePresses = 0;
                        quickLikeOkDown = false;
                    }
                    return true;
                }
            }
            if (up) return true;
        }
        if (playerFocus.focused() != PlayerButtonFocus.NONE) {
            if (firstDown && key == KeyEvent.KEYCODE_BACK) playerFocus.leave();
            else if (down && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                playerFocus.move(key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
            }
            holdPlaybackControls();
            updatePlayerButtons();
            return true;
        }
        if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (firstDown) {
                boolean next = showingNext() || nextTransition;
                boolean stay = next && key == KeyEvent.KEYCODE_BACK;
                if (next) cancelFullNextCountdown();
                if (!stay) {
                    exitKey = key;
                    exitDownTime = event.getDownTime();
                    exitFullscreen();
                }
            }
            return true;
        }
        if (nextTransition || showingNext()) {
            if (firstDown && ok && (fullPillMode == UP_NEXT || dislikeAdvance != null)) manualFullNext();
            return true;
        }
        if (ok) {
            if (PlaybackInput.toggleOnKeyDown(down, event.getRepeatCount()) && !previewFailed) {
                backdrop.togglePlaybackPause();
                if (backdrop.playbackPaused()) {
                    controlsUntil = 0;
                    if (musicItem(current())) playerFocus.leave();
                    h.removeCallbacks(collapsePlayback);
                    islandTick.run();
                } else {
                    hidePlaybackControls();
                    if (musicHandoffToken == showToken && fullNext != null) {
                        musicHandoffToken = -1;
                        advanceFullNext(0, FullPlayback.Reason.EXIT, false);
                    }
                }
            }
            return true;
        }
        // Full controls (opened with ▲): ◀ lands on Previous and ▶ on Next (OK then plays it).
        // The minimal view opened by ◀/▶ from the collapsed pill keeps seeking instead.
        boolean scrubView = playerInfoLine && playerFocus.focused() == PlayerButtonFocus.NONE;
        if (down && fullPillMode == PLAYER && !previewFailed && !scrubView
                && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (firstDown) {
                cancelFromStart();
                playerFocus.focus(key == KeyEvent.KEYCODE_DPAD_LEFT ? PlayerButtonFocus.PREVIOUS : PlayerButtonFocus.NEXT);
            }
            holdPlaybackControls();
            updatePlayerButtons();
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_LEFT && !down) cancelFromStart();
        if (down && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            // Collapsed: ◀/▶ seek and open the minimal view (song info and progress, no buttons).
            boolean opening = fullPillMode != PLAYER && !previewFailed;
            if (opening && firstDown) {
                playerInfoLine = true;
                playerFocus.leave();
                updatePlayerButtons();
            }
            holdPlaybackControls();
            if (fullPillMode != PLAYER && !(opening && playerInfoLine)) return true;
            long delta = key == KeyEvent.KEYCODE_DPAD_LEFT ? -10_000 : 10_000;
            if (backdrop.reportsLive(current())) {
                sampleFull();
                if (fullAttempt != null) fullAttempt.playback.discontinuity();
                backdrop.seekLive(delta, liveSeekResult);
                return true;
            }
            // Repeated presses build on the last jump even while the player is still catching up to it.
            long expected = requestedPosition + (islandNow() - requestedAt);
            boolean catchingUp = islandNow() - requestedAt < 4_000
                    && Math.abs(backdrop.fullPosition() - expected) > 2_500;
            long position = islandNow() < seekDisplayUntil ? requestedPosition
                    : catchingUp ? expected : backdrop.fullPosition();
            if (key == KeyEvent.KEYCODE_DPAD_LEFT && firstDown) {
                cancelFromStart();
                if (position < 30_000) {
                    fromStartHeld = true;
                    h.postAtTime(fromStart, event.getDownTime() + 1200);
                }
            }
            if (!fromStartDone || key == KeyEvent.KEYCODE_DPAD_RIGHT)
                seekFullPlayback(position + delta);
        }
        return true;
    }

    private void shakePlaybackPill() {
        if (MorphText.reduced(this)) return;
        android.animation.ObjectAnimator shake = LauncherAnimations.track(android.animation.ObjectAnimator.ofFloat(
                pillGroup, View.TRANSLATION_X, 0f, -dp(4), dp(3), -dp(1), 0f));
        shake.setDuration(260);
        shake.start();
    }

    private void openItem(ShelfItem it) {
        if (it == null || (it.openUri == null && it.openPackage == null)) return;
        Uri uri = it.openUri == null ? null : Uri.parse(it.openUri);
        Intent link = uri == null || "app:".equals(it.openUri) ? null : new Intent(Intent.ACTION_VIEW, uri);
        if (link != null && it.openPackage != null) link.setPackage(it.openPackage);
        launchFromHome(link, it.openPackage, uri == null ? null : Launch.browserFor(uri),
                Launch.label(this, it.openPackage), null, null);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        Workers.keyPressed();
        if (e.getAction() == KeyEvent.ACTION_DOWN && artistScreenSaver != null && artistScreenSaver.reset()) {
            screenSaverWakeKey = e.getKeyCode();
            return true;
        }
        if (e.getKeyCode() == screenSaverWakeKey) {
            if (e.getAction() == KeyEvent.ACTION_UP) screenSaverWakeKey = -1;
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN) interacting();
        if (e.getAction() == KeyEvent.ACTION_DOWN || e.getAction() == KeyEvent.ACTION_UP) {
            discoveryKeyAt = islandNow();
            if (fullscreen && trailerPillCycle.phase() == TrailerPillCycle.Phase.EXPLANATION)
                renderFullscreenPill(islandShown, false);
        }
        noteHomeActivity();
        if (bookmarkTitle != null) {
            clearBookmarkTitle();
            showWeather(lastAmbient);
        }
        if (e.getKeyCode() == KeyEvent.KEYCODE_ALL_APPS) return true;
        if (!crashSafeMode || e.getAction() != KeyEvent.ACTION_DOWN) return dispatchHomeKey(e);
        View focused = getCurrentFocus();
        boolean handled = dispatchHomeKey(e);
        View after = getCurrentFocus();
        if (focused != null && after != null && focused != after) {
            crashSafeMode = false;
            h.postDelayed(startPreview, PREVIEW_DELAY_MS);
        }
        return handled;
    }

    private boolean dispatchHomeKey(KeyEvent e) {
        if (e.getKeyCode() == exitKey && e.getDownTime() == exitDownTime) {
            if (e.getAction() == KeyEvent.ACTION_UP) exitDownTime = -1;
            return true;
        }
        if (appsOrbit != null) {
            appsOrbit.key(e);
            return true;
        }
        int key = e.getKeyCode();
        boolean firstDown = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
        if (watchlistOverlay != null) {
            if (key == KeyEvent.KEYCODE_BACK) {
                if (firstDown && !watchlistOverlay.closeDetail()) {
                    exitKey = key;
                    exitDownTime = e.getDownTime();
                    closeWatchlist();
                }
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
        if (cardItem != null && trailerCardKey(e)) return true;
        View previous = getCurrentFocus();
        if (!fullscreen && previous == watchlistCircle
                && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_DOWN
                || key == KeyEvent.KEYCODE_BACK)) {
            if (firstDown) {
                exitKey = key;
                exitDownTime = e.getDownTime();
                focusDock();
            }
            return true;
        }
        if (!fullscreen && !inApps && firstDown && key == KeyEvent.KEYCODE_DPAD_RIGHT && watchlistStore.size() > 0
                && previous != null && previous == dock.getChildAt(dock.getChildCount() - 1)
                && revealBookmark() && watchlistCircle.requestFocus()) {
            moveHeld = false;
            return true;
        }
        remote.key(e, previous);
        lastKeyAt = android.os.SystemClock.uptimeMillis();
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            int kc = e.getKeyCode();
            moveX = kc == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : kc == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
            moveY = kc == KeyEvent.KEYCODE_DPAD_UP ? -1 : kc == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
            if (moveX != 0 || moveY != 0) {
                moveHeld = remote.fast() && !MorphText.reduced(this);
            } else moveHeld = false;
        }
        int k = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_UP) moveHeld = false;
        if (k == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP) { openSettings(); return true; }
        // Volume Up while a preview plays: hear it, and keep it on screen until you move on.
        if (cardItem == null && k == KeyEvent.KEYCODE_VOLUME_UP && e.getAction() == KeyEvent.ACTION_DOWN && backdrop.unmute()) {
            h.removeCallbacks(rotate);
            h.removeCallbacks(startPreview);
        }
        if (fullscreen) return fullscreenKey(e);
        if (previous == watchlistCircle && k == KeyEvent.KEYCODE_DPAD_UP) return true;
        if (k == KeyEvent.KEYCODE_MEDIA_NEXT && e.getAction() == KeyEvent.ACTION_DOWN) {
            ForYou.Signal skip = watchedItem != null && backdrop.previewing() && currentPkg.equals(watchedTile) && islandNow() - watchedStarted < 5_000
                    ? ForYou.Signal.HOME_SKIP : null;
            if (musicItem(current())) manualDockMusicNext(skip);
            else advancePreview(skip);
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_UP && e.getAction() == KeyEvent.ACTION_DOWN) {
            if (inApps) {
                if (gridRow(getCurrentFocus()) <= 0) { focusDock(); return true; }
                boolean handled = super.dispatchKeyEvent(e);
                remote.afterDirection(e, previous, getCurrentFocus());
                return handled;
            }
            enterFullscreen();
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_DOWN && e.getAction() == KeyEvent.ACTION_DOWN && !inApps) {
            // Land on the app right below the focused dock tile (same column).
            if (appsRow.getChildCount() > 0) {
                LinearLayout first = (LinearLayout) appsRow.getChildAt(0);
                View f = getCurrentFocus();
                int col = f != null && f.getParent() == dock ? dock.indexOfChild(f) : 0;
                View target = first.getChildAt(Math.max(0, Math.min(col, first.getChildCount() - 1)));
                if (target != null) {
                    appsScroll.setVisibility(View.VISIBLE);
                    if (!target.requestFocus()) appsScroll.setVisibility(View.GONE);
                }
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_BACK) {               // nothing behind the home screen
            if (inApps && e.getAction() == KeyEvent.ACTION_UP) focusDock();
            return true;
        }
        boolean handled = super.dispatchKeyEvent(e);
        remote.afterDirection(e, previous, getCurrentFocus());
        return handled;
    }

    // ---- helpers -----------------------------------------------------------------------

    /** Frosted glass: translucent white with a brighter top edge and a fine border. */
    private GradientDrawable glass(int radius, int fillAlpha, int strokeAlpha) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(fillAlpha + 18, 255, 255, 255), Color.argb(fillAlpha, 255, 255, 255)});
        g.setCornerRadius(radius);
        g.setStroke(Math.max(1, dp(1)), Color.argb(strokeAlpha, 255, 255, 255));
        return g;
    }

    private TextView text(int sp, int color, String family, int style) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(family, style));
        t.setShadowLayer(dp(8), 0, dp(1), Color.argb(160, 0, 0, 0));
        return t;
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
