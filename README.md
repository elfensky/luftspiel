<p align="center"><img src="fastlane/metadata/android/en-US/images/icon.png" alt="" width="128"></p>

# Luftspiel

Free AirPlay receiver for Android TV, TV boxes, tablets and phones. Send music, video or the whole screen from an iPhone, an iPad or a Mac to your TV. No account and no ads. Usage statistics and crash reports are off until you turn them on ([privacy policy](https://drunik.be/privacy/luftspiel#luftspiel)).

[![Release](https://img.shields.io/github/v/release/elfensky/luftspiel)](https://github.com/elfensky/luftspiel/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/elfensky/luftspiel/apk.yml?branch=main&label=build)](https://github.com/elfensky/luftspiel/actions/workflows/apk.yml)
[![License](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE)

![An album cover fills the left half of the TV, with title, artist, album and progress on the right](docs/images/tv-music.jpg)

## Install

Download the APK of the [latest release](https://github.com/elfensky/luftspiel/releases/latest) and open it on the device. It needs Android 6 or later. Then:

1. Open Luftspiel. The large text is the name of your receiver.
2. Open the AirPlay menu on the iPhone, iPad or Mac, in the same network.
3. Choose that name.

If you used "AirPlay Server (fork)" before: install Luftspiel, set it up, then remove the old app. Luftspiel cannot take over its settings, and only one of the two can run.

## Screens

| The remote shows the controls | Settings with a picture of each choice |
|---|---|
| ![The same music view with rewind, previous, pause, next and fast forward buttons](docs/images/tv-music-controls.jpg) | ![Groups of settings on the left, the settings of one group on the right](docs/images/tv-settings.jpg) |

| Start screen on a TV |
|---|
| ![The name of the receiver in large text, with buttons for stop and settings](docs/images/tv-home.jpg) |

| Music on a phone | Start screen on a phone | Settings on a phone |
|---|---|---|
| ![Album cover, title, controls and a volume slider](docs/images/phone-music.jpg) | ![Start screen with the name of the receiver](docs/images/phone-home.jpg) | ![Settings in one list](docs/images/phone-settings.jpg) |

The app itself rendered these pictures. The cover is a drawing and the song does not exist.

## Features

- Screen mirroring with H.264 and H.265 (HEVC) video decoding
- Audio streaming with AAC-ELD, AAC-LC and ALAC audio decoding
- Video playback with support for HLS, downloads (not in the Google Play version), and remote controls
- Music playback with track information, cover art, and remote controls, full screen on a TV
- Support for Android TV with directional pad navigation and seeking controls
- Support for Picture-in-Picture, automatic resolution and mode switching
- Optional PIN pairing: a paired sender stays paired until you forget it, or types a new PIN for each session
- Video resolution, overscan, and frame rate control
- Light, dark and black (OLED) themes with an accent color of your choice, and a choice of app icons
- In English, German, French, Dutch, Brazilian Portuguese, Russian and Simplified Chinese. From Android 13, with a language choice for this app only
- Audio latency control and support for software decoder fallback
- Video lip sync offset for soundbars and AV receivers that delay audio (e.g. over HDMI ARC)
- Debug overlay with real-time statistics (FPS, bitrate, codec, resolution, frame count, audio volume, etc.)
- Android native media session integration with notification controls
- Wired secondary display for macOS/iPadOS devices over USB tethering
- Automatic screen wake when launch-on-connect brings the receiver forward. Manual app opens do not request screen wake. This wakes the TV box. If the TV itself is off, it can stay off. To prevent this, turn off the TV setting that switches the TV off when it is idle ([known limits](docs/differences.md#known-limits)).

> [!WARNING]
> Protected (DRM) content does not play, for example from the Apple TV app.

Known limits: [docs/differences.md](docs/differences.md#known-limits). Blurry mirroring from a Mac, or a TCL TV that does not connect: [docs/troubleshooting.md](docs/troubleshooting.md).

## Music from one app, pictures from another

AirPlay music continues in the background. So a TV with Google Cast can show pictures at the same time:

1. Play the music with AirPlay to this receiver, for example from Plexamp on an iPad.
2. Cast the photos with Google Cast to the same TV, for example from Immich on a phone.

The music comes from this app, the pictures come from the Google Cast app of the TV. The setting "Run in background" must be on. Seen on a Mi Box S with Plexamp and Immich. Videos in Immich also need Google Cast: over AirPlay the Immich app stays on its loading symbol. A video over Google Cast can stop the music, because both use the sound output. That case is not tested.

## Open for a sender

When a sender starts sound, picture, video or a PIN, Luftspiel opens by itself. From Android 10 this needs the permission "Display over other apps". Without it, you can hear the sound and see no picture. The start screen has a button for this permission while it is missing.

Some devices have no screen for this permission, for example a Fire TV. Then use a computer with ADB:

```bash
adb shell appops set ren.lav.luftspiel SYSTEM_ALERT_WINDOW allow
```

To undo it, use `default` in place of `allow`. After the command, leave Luftspiel and open it again: the line on the start screen then goes away.

## Configure from ADB

On devices without a display, settings can also be changed over ADB. The receiver is protected by `android.permission.DUMP` so regular installed apps cannot change them. Values are passed as text using `--es`. Using `adb shell`:

```bash
export KEY="server_name" VALUE="Speaker"
am broadcast -n ren.lav.luftspiel/io.github.jqssun.airplay.SettingsReceiver -a io.github.jqssun.airplay.SET_SETTING --es key "$KEY" --es value "$VALUE"
```

To list all settings with their current values as JSON:

```bash
am start -n ren.lav.luftspiel/io.github.jqssun.airplay.MainActivity
am broadcast -n ren.lav.luftspiel/io.github.jqssun.airplay.SettingsReceiver -a io.github.jqssun.airplay.LIST_SETTINGS
```

## Report a problem

Open an [issue](https://github.com/elfensky/luftspiel/issues) or write to support@drunik.be. Say which device you use, what you sent and from which app. A log helps: Settings > Developer > Logs > Export.

## Support

The app is free, and all features stay free. If you like it, you can [support it on Ko-fi](https://ko-fi.com/elfensky).

## Implementation

This application uses the C-based [UxPlay](https://github.com/FDH2/UxPlay) library to implement the AirPlay/RAOP protocol, with a JNI bridge to the Android application layer. Audio can be decoded via MediaCodec or a software ALAC decoder, while mirroring video is decoded via MediaCodec and rendered to a SurfaceView. HLS sessions are served through a local playlist proxy.

When using USB tethering, the Android device can act as a reliable secondary display over a wired connection. Apple devices natively support USB tethering over CDC-NCM, so on Android devices that default to RNDIS, you may need to switch to CDC-NCM over ADB:

```bash
adb shell settings put global tether_force_usb_functions 1
```

```mermaid
flowchart LR
    AppleDevice["Apple Device (Sender)"]
    UxPlay["UxPlay (C/JNI)<br/>RAOP + mDNS<br/>FairPlay + HLS"]
    AndroidApp["Android (Receiver)<br/>MediaCodec + Oboe<br/>ExoPlayer (HLS)"]

    AppleDevice -- "RAOP / HLS" --> UxPlay
    UxPlay --> AndroidApp
```

CMake is used for native C/C++ components under [`app/src/main/cpp`](app/src/main/cpp). Submodules must be initialized before building. 

```bash
git submodule update --init --recursive
./gradlew assembleDebug
```

The [CI](.github/workflows/apk.yml) shows the full build. [docs/publishing.md](docs/publishing.md) describes the releases and the version for Google Play.

## Credits

Luftspiel continues [android-airplay-server](https://github.com/jqssun/android-airplay-server) by [jqssun](https://github.com/jqssun), with the open pull requests of its contributors and its own changes: [docs/differences.md](docs/differences.md). The commit history keeps every author.

- [UxPlay](https://github.com/FDH2/UxPlay) for the AirPlay/RAOP server implementation
- [FFmpeg](https://ffmpeg.org) for the lossless audio decoder
- [Next Player](https://github.com/anilbeesetti/nextplayer) for the video player

License: [GPLv3](LICENSE).

---

Luftspiel is not affiliated with Apple Inc. AirPlay, iPhone, iPad and Mac are trademarks of Apple Inc.
