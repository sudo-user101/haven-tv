# Playback and interaction in Haven

Haven's launcher, Home Switch, AirPlay receiver, and Apex work together across navigation, playback, and diagnostics. This walkthrough traces the public source and checks selected paths on one Android TV. It is a design and reliability audit with code references and a limited device sample.

## What happens on the TV

| Moment | What Haven does | Where to look |
| --- | --- | --- |
| Move across the dock | Changes the placeholder and loading feedback with the focus, invalidates old work, and gives quick moves a 220 ms settle window before initiating the next preview. | [Dock selection and preview scheduling](../home-launcher/src/com/homeswitch/launcher/HomeActivity.java) · [Settle logic](../home-launcher/src/com/homeswitch/launcher/SwipeSettle.java) |
| Take a preview full screen | For an active preview, changes the framing of the existing player and animates the dock, title, and scrim out together. A music item that has yet to start goes through preview eligibility first. | [Full-screen entry](../home-launcher/src/com/homeswitch/launcher/HomeActivity.java) · [Player framing](../home-launcher/src/com/homeswitch/launcher/Backdrop.java) |
| Return to the preview | Restores the dock, title, and focus. An active player keeps its position, returns to preview framing, and fades the sound down. The spare player is released and pending full-screen work is cleared. | [Full-screen exit](../home-launcher/src/com/homeswitch/launcher/HomeActivity.java) · [Player and audio transition](../home-launcher/src/com/homeswitch/launcher/Backdrop.java) |
| Open or dismiss the Music Pill | Uses spring-driven changes to the width, height, and content position. The D-pad focus rules keep transport, the button tray, and queue rows reachable. Reduced-motion settings shorten or remove effects. | [Pill geometry](../shared/src/com/homeswitch/ui/PillView.java) · [Button focus](../home-launcher/src/com/homeswitch/launcher/PlayerButtonFocus.java) |
| Ask for track info | Checks cached metadata and routes the heavier detail work away from the main thread. Artwork and detail lookups are bounded, and pending remote navigation can defer speculative work. | [Worker queues](../home-launcher/src/com/homeswitch/launcher/Workers.java) · [Song details cache](../home-launcher/src/com/homeswitch/launcher/SongDetailsCache.java) |
| Return from another app | Uses artwork and a visibility guard to recover a hidden home surface or dock. Home Switch handles its own remote gestures and screenshot-backed app switcher. | [Return visibility guard](../home-launcher/src/com/homeswitch/launcher/HomeActivity.java) · [Home Switch](../home-switch/src/com/homeswitch/tv/HomeKeyService.java) |

## How a track gets ready

1. **Plan.** Keep up to three resolved picks per profile and view mode. Recheck them against the active context before use. [Song reserve](../home-launcher/src/com/homeswitch/launcher/SongReserve.java) · [Next-track plan](../home-launcher/src/com/homeswitch/launcher/FullNextPlan.java)
2. **Stage.** Prepare a native player asynchronously or warm one muted YouTube player when the mode and available memory permit. The spare web player is skipped below the memory threshold or when the system reports low memory. Private music uses the checked playback surface. [Player staging](../home-launcher/src/com/homeswitch/launcher/Backdrop.java)
3. **Reveal and recover.** The web player waits for playback and buffered-ahead evidence, subject to a reveal deadline. A stalled preview has a watchdog. A failed candidate can return control to the next-track plan. The progress layer can display buffered time beyond the playback position. [Player evidence](../home-launcher/src/com/homeswitch/launcher/Backdrop.java) · [Playback error policy](../home-launcher/src/com/homeswitch/launcher/PlaybackErrors.java)
4. **Work around the foreground.** Bulk requests wait while previews or active input need resources. The app watches Android's validated network status, catches up after reconnection, and uses backoff for failed refreshes. [Workers](../home-launcher/src/com/homeswitch/launcher/Workers.java) · [Connection monitoring](../home-launcher/src/com/homeswitch/launcher/Feeds.java) · [Network backoff](../home-launcher/src/com/homeswitch/launcher/Net.java)

Android Media3's preload guidance also prioritizes nearby items. Haven uses its own playlist and native or embedded playback paths. [Media3 preload guidance](https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager)

## What Apex can measure

- **UI frame cost** is sampled separately from stream startup. The shared frame listener records animation, layout, drawing, and buffer work for transitions. [Frame listener](../shared/src/com/homeswitch/performance/SwitchFrames.java)
- **Player cost** is visible in page-load, first-byte, playing, reveal, stall, and handoff logs. Apex can correlate renderer creation with process memory samples. [Player logs](../home-launcher/src/com/homeswitch/launcher/Backdrop.java) · [Apex service](../apex/src/com/homeswitch/apex/PerformanceService.java)
- **Memory use** is bounded by the single staged player, sized image caches, and Android memory-trim callbacks. Liked songs use compact local album-art thumbnails. [Cache trimming](../home-launcher/src/com/homeswitch/launcher/LauncherApplication.java) · [Liked artwork](../home-launcher/src/com/homeswitch/launcher/LikedArtwork.java)

A small December 2026 TV spot check observed two preloaded handoffs with app-reported gaps of **149 ms** and **211 ms**. Apex logged a renderer memory sample during the same session. These are two observations from one device. They do not establish typical latency, an improvement over cold starts, or coverage across devices. The Android renderer's frame timing is a separate measurement from the player's handoff interval.

The repo includes a script for capturing TV frame statistics, memory, and player logs over an authorized ADB connection. Use Android frame measurements and Perfetto to investigate visible jank. [Capture script](../tools/check_pill_performance.sh) · [Android FrameMetrics](https://developer.android.com/reference/android/view/FrameMetrics) · [Slow rendering guidance](https://developer.android.com/topic/performance/issues/render)

## Audit findings

| Priority | Finding | Evidence to collect next |
| --- | --- | --- |
| High | Native, embedded, staged, and unstaged playback paths converge in the main activity and player. A successful handoff in one path leaves the others unverified. | Repeat preview entry and exit, Pause, Next, and a mode switch during buffering. Compare p50 and p95 startup and handoff times by path. |
| High | The staged web player uses a fixed free-memory floor. Memory pressure also depends on the decoder, WebView, and other apps. | Record memory, frame timing, and playback recovery on a low-memory TV while the queue refills and Info opens. Include the single-player path. |
| High | AirPlay has unit tests for network admission and pairing. Direct Safari casting still needs end-to-end interoperability coverage. | Record outcomes by sender and media source, and confirm that playback and failure feedback reach the TV. |
| Medium | Recommendation and like history can grow beyond the bounded three-track reserve. Reading or rendering a large library is a separate cost. | Measure opening Liked Songs and planning a track with a large profile history. Capture input latency with warm and cold caches. |
| Medium | Focus and timing helpers have automated tests. The Android composition and hardware remote paths need device coverage. | Run the real remote across dock, Pill, queue, Info, and app switching with animations enabled and reduced. Inspect the visible result alongside frame traces. |

Relevant tests cover still-image ownership, full-screen timing, remote input, queue planning, feedback scoping, parser behavior, and network policy. [Automated suite](../scripts/test.sh) · [Android TV remote navigation](https://developer.android.com/training/tv/get-started/navigation)
