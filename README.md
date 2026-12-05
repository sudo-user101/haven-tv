# Haven TV

**A remote-first launcher for Android TV, with a home screen that adapts to who's watching.**

[![CI](https://github.com/sudo-user101/haven-tv/actions/workflows/ci.yml/badge.svg)](https://github.com/sudo-user101/haven-tv/actions/workflows/ci.yml)
[![License: GPL v3](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE)

![Haven TV home screen on Android TV, with a focused Plex tile and a full-screen preview](docs/screenshots/home.jpg)

## Highlights

| Feature | What it does |
| --- | --- |
| **Cinematic dock** | Browse app previews with the D-pad and open a preview full screen with the Up button. |
| **View modes** | Start with Just Me, Couple Mode, or Guest Mode. Add custom modes with their own music, video interests, and feedback. |
| **Couple Mode** | Bring two liked-song libraries together, tune the listening mood, and add songs to play together. |
| **Music Pill** | Switch mood and station, browse Up Next, replay liked songs, and see track titles in mixes with tracklists. |
| **Apex** | Inspect memory, app activity and launcher frame timing on the TV. |
| **AirPlay receiver** | Experimental local screen mirroring. Sender compatibility varies. Direct Safari media casting is still under development. |

## Screenshots

![Couple Mode settings with partner selection, shared songs, and grouped preferences](docs/screenshots/couple-mode.jpg)

_Captured on Android TV. Third-party artwork and app marks identify the services and content shown._

## How it works

The dock maps apps to preview sources. View modes keep preferences and playback feedback separate. Music ranks playable candidates by the selected station, listening mood, and recent listening, then builds a short playback queue. Couple Mode combines the selected pair of libraries while keeping its own feedback.

| Component | Role |
| --- | --- |
| [Home Launcher](home-launcher) | Dock, previews, player, recommendations and settings |
| [Home Switch](home-switch) | Remote shortcuts, app switcher and Control Center |
| [AirPlay Receiver](airplay-receiver) | Local pairing, mirroring and playback |
| [Apex](apex) | System activity and performance diagnostics |

## Build and test

The project uses Java and the Android SDK command-line tools. Install JDK 17, zsh, Android platform-tools, SDK platform 30, build-tools 35.0.0, and NDK 27.2.12479018 for the receiver.

```sh
sdkmanager "platforms;android-30" "build-tools;35.0.0" "ndk;27.2.12479018"
./scripts/test.sh
./home-launcher/build.sh
```

The launcher APK is written to `home-launcher/build/home-launcher.apk`. To build a companion app, run its `build.sh` from the repository root. Use the same signing key for all four apps. The build keeps local signing material outside the repository. See [CI](.github/workflows/ci.yml) for the clean build of all four apps.

## Roadmap

Haven runs as an Android TV launcher today. The next platform milestone is a bootable AOSP prototype with Haven as its home experience, followed by one supported hardware target. [Haven OS roadmap](docs/HAVEN_OS.md)

Maintained by [sudo-user101](https://github.com/sudo-user101). Distributed under the [GNU GPL v3](LICENSE).
