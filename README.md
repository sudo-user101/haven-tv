# Haven TV

**Music videos, queued for the way you listen.**

Haven is an Android TV launcher built around the remote. Preview a music video from the YouTube Music tile, press **Up** to go full screen, and see what’s coming next without leaving the video.

[**Download Launcher + Apex**](https://github.com/sudo-user101/haven-tv/releases/latest) · [Network security](#network-and-security) · [Build from source](#build-from-source)

![Haven’s full-screen music player with the Music Pill and a selectable three-song Up Next queue](docs/screenshots/music-queue.jpg)

## The Music Pill

See the song, artist, and listening mode at a glance. Open the Pill for playback progress, previous and next, like and dislike, station and mood, your queue, saved songs, and track info. The controls tuck away while the video plays.

- **Pick the mood.** **Auto**, **Discover**, **Chill**, and **Party** shape a session. Stations let you stay with a genre or browse across your tastes.
- **See what’s next.** Up Next shows three tracks with distinct title and artist lines. Move through the list with the remote and pick a track to play.
- **Keep the good ones.** The heart opens **Today** and **All Liked Songs**, with dates and cached album artwork.
- **Know what’s playing.** Supported mixes show the current song from the tracklist. The info panel shows track credits, release details, top songs, and related artists when available.

| From the dock | Inside the player |
| :--- | :--- |
| ![YouTube Music tile focused with a Donell Jones music video preview](docs/screenshots/music-dock.jpg) | ![Track info with release details and top songs](docs/screenshots/music-info.jpg) |

## A home screen built for the remote

The dock changes the preview as you move through apps. Open a trailer full screen, switch apps with Home Switch, or pull up Control Center. Apex brings memory, frame timing, and app activity into view.

![Haven’s home screen with a full-screen television preview and app dock](docs/screenshots/home.jpg)

_Screenshots captured on Android TV. Video imagery and app marks identify the content and services shown._

## The details between screens

**Press Up. The preview keeps playing.** Haven changes the framing as the dock and title slide away. Press Back and the dock returns to the focused app, the sound fades, and an active player carries its position back into the preview.

**Move fast through the dock.** The loading state follows the app you’ve landed on. A short settle window lets quick remote presses pass before another preview starts.

**Keep the next track ready.** Haven plans three picks ahead, stages the next stream when resources allow, and saves heavier lookups for when navigation settles. Apex can help trace whether a delay came from rendering, memory pressure, or stream startup.

![A real TV recording of a music preview going full screen and returning to the dock](docs/screenshots/preview-transition.gif)

*Captured on a Haven TV development build.*

[Read the playback and interaction audit](docs/PLAYBACK_AND_INTERACTION.md)

## Network and security

Haven is also a hands-on networking and Java project. The player prepares upcoming streams while the current video is playing.

### How Haven preloads tracks

1. **Resolve up to three tracks ahead.** Haven ranks candidates for the current station and mood, finds playable music videos, and keeps a short reserve per profile and view mode. It rechecks each entry before playback and replaces stale or ineligible picks. [Song reserve](home-launcher/src/com/homeswitch/launcher/SongReserve.java) · [Video resolution](home-launcher/src/com/homeswitch/launcher/MusicFeeds.java)
2. **Warm the very next stream when supported.** Haven can prepare a native stream asynchronously or warm one muted YouTube player in the background when there’s enough memory. Private music playback uses the current checked embed. The reserve stores track references and metadata, while video streams during playback. [Stream preparation](home-launcher/src/com/homeswitch/launcher/Backdrop.java)
3. **Measure the handoff.** Player logs report page load, first byte, time to playing, and the gap during the switch. Those timings help separate network delay from a slow player start. [Playback timing](home-launcher/src/com/homeswitch/launcher/Backdrop.java)

### LAN security and diagnostics

| Area | What the code demonstrates |
| :--- | :--- |
| **LAN discovery** | Android network service discovery advertises experimental AirPlay and RAOP services over mDNS/DNS-SD. [Receiver service](airplay-receiver/src/com/homeswitch/airplay/ReceiverService.java) |
| **Connection boundaries** | The receiver checks the sender address against local interfaces and excludes VPN interfaces from its local-network policy. [Network policy](airplay-receiver/src/com/homeswitch/airplay/NetPolicy.java) |
| **Pairing and trust** | Pair verification checks the sender’s signature. Launcher and companion apps use Android signature-level permissions for privileged messages. [Pairing](airplay-receiver/src/com/homeswitch/airplay/Pairing.java) · [Launcher manifest](home-launcher/AndroidManifest.xml) |
| **Network diagnostics** | Apex checks web endpoints, TLS certificate status, and Plex availability alongside device telemetry. [Apex monitoring](apex/src/com/homeswitch/apex/Watch.java) |
| **Programming** | Java modules separate the launcher, remote controls, receiver, and diagnostics. Automated tests cover playback decisions, parser behavior, and network policy. [Test suite](scripts/test.sh) |

Screen mirroring is experimental and sender compatibility varies. Direct Safari media casting is still in development.

## Get Haven

Download **Haven TV Launcher** and **Apex** from the same [release](https://github.com/sudo-user101/haven-tv/releases/latest). They’re separate Android apps signed with the same key. The full source also contains [Home Switch](home-switch) and the [AirPlay receiver](airplay-receiver).

### Build from source

Use JDK 17, zsh, Android platform-tools, SDK platform 30, build-tools 35.0.0, and NDK 27.2.12479018 for the receiver.

```sh
sdkmanager "platforms;android-30" "build-tools;35.0.0" "ndk;27.2.12479018"
./scripts/test.sh
./home-launcher/build.sh
./apex/build.sh
```

See [CI](.github/workflows/ci.yml) for clean builds of all four apps. Maintained by [sudo-user101](https://github.com/sudo-user101) under the [GNU GPL v3](LICENSE).

The next platform milestone is a bootable AOSP prototype with Haven as its home experience. [Haven OS roadmap](docs/HAVEN_OS.md)

*Also available in View Modes: Couple Mode blends two liked-song libraries and lets you add songs to play together.*
