# Roadmap

This file holds the order of the work and the reason for that order. [differences.md](differences.md) describes what Luftspiel contains today, [publishing.md](publishing.md) how a release works. Until version 1.0.0 the project was a fork with the name "AirPlay Server (fork)": the sections of 2026-12-22 below use its names, versions and pull requests.

**Checks before each release:** native tests, JVM unit tests, `assembleRelease`, one test on a real TV box, and a code review.

## Decided on 2026-12-22

- **Each version gets a build, not each version gets a release.** The steps are in [publishing.md](publishing.md).
- **The public release .10** contains phase 3. Phase 2 needed no change.

## Phase 1: a test loop without public releases

It comes first because each test needs a build. On 2026-12-17, four public releases were published in one evening to test one fix. Two of them carried a wrong claim.

- [x] Local build: Android SDK 37, NDK 27.0.12077973, CMake 3.22.1 and JDK 21.
- [x] Debug build with its own package ID (`ren.lav.airplay.dev`), so that a test never replaces the installed release. Stop the release app during a test: both use port 7000. Uninstall the debug app after the test: both start at boot, and only one gets the port.
- [x] Run the JVM unit tests. CI runs them on each pull request and push.
- [x] CI, first of all: a push builds, tests, tags and uploads the APK as an artifact. Only a manual start publishes the release.
- [x] CI on pull requests: build, native tests, unit tests, and a check that a code change raises the version (`scripts/check-version-raise.sh`).
- [x] Unit test for the .5 and .7 seek changes: speed while buffering, target position before the seek runs.

## Phase 2: a YouTube drag continues to play (closed, not a fault of the receiver)

Closed on 2026-12-22. The iOS YouTube app stays paused after a drag on its progress bar without AirPlay too: three drags by finger and three by script. A receiver cannot change that, so the `didSeek` event was built, tested and removed. Evidence: [ios-sender-events.md](ios-sender-events.md).

## Phase 3: failures that any user can meet

Built in .10, each tested on the Mi Box S except where a line says otherwise.

- [x] `POST /scrub?x` (no `=`) or `/rate?value=nan` stopped the app. Any device on the network could send it. UxPlay rejects a request without `=` since 2026-12-17 (`0555e0e`), and patch 0014 is now only needed for `nan` and for other text after the number. Reported upstream as [#119](https://github.com/jqssun/android-airplay-server/issues/119).
- [x] [#110](https://github.com/jqssun/android-airplay-server/issues/110) The app closed on Android 8 devices without picture-in-picture. Not tested on such a device: none is available.
- [x] [#101](https://github.com/jqssun/android-airplay-server/issues/101) The receiver disappeared from the iPhone's list on Android 14. The setting is off by default, because it replaces Android's own discovery. The test covers discovery on Android 9, not the Android 14 fault.
- [x] [#111](https://github.com/jqssun/android-airplay-server/issues/111) A video playlist URL without `.m3u8` did not play.
- [x] [#84](https://github.com/jqssun/android-airplay-server/issues/84) After a pause from the TV, the app showed "playing" again for some seconds.
- [x] The TV remote did nothing in about 1 of 16 sessions. The sender's ID loses its leading zero in the RTSP header, so the mDNS lookup used a wrong name. Found during the #84 test. Reported upstream as [#118](https://github.com/jqssun/android-airplay-server/issues/118).

[#79](https://github.com/jqssun/android-airplay-server/issues/79) (playlist URL with a query string) is already in the fork through #86.

## Phase 4: release and announcement

- [x] Code review of everything after .4, by four models in three rounds. The result is in pull request 3.
- [x] Release .10 on 2026-12-22. The APK that CI built was tested on the Mi Box S first, as an update of .8.
- [x] Box tests on 2026-12-22 with an iPad: sound returns at once after a seek (#81), music plays without stutter (#107), the AirPlay picker does not connect and so does not pause another player (#69), and the TV keys seek 10 s in both directions.
- [x] One comment on each fixed upstream issue (84, 101, 110, 111), posted on 2026-12-22. Open: test results from a device without picture-in-picture (110) and from Android 14 (101).

## TV music screen

- [x] Full-screen music view for TVs ([design](tv-music-screen.md)), version .11.
- [x] Test on a TV box. The review and the test of .11 found faults, so .11 is not released. Version .12 corrects them and adds the setting "Album cover side".

Open findings of the .11 and .12 tests, all older than these versions:

- On a TV, the text of the normal screen is hard to read over the cover.
- A request can have a body of any size (UxPlay `http_request.c`), so a sender on the network can fill the memory.
- `raop_rtp_set_coverart` in UxPlay loses the memory of a cover that is replaced before the app reads it.
- A picture with extreme dimensions can use much memory while the app decodes it.
- No automated test covers the time until an old cover goes away, or the change from music to video and from mirroring to music.

## The receiver comes back after a crash

Measured on 2026-12-27 on an emulator with Android 9, with the app behind the home screen:

| Case | What Android does |
|---|---|
| First crash, or the process is killed | Starts the service again after 1 to 4 seconds |
| Crash with a crash dialog (Android shows it for the second crash within a minute) | "Close app" removes the service, and nothing starts it again. While the dialog is open, the app is frozen |
| Second native crash within a minute | No restart, or a restart after 30 minutes |

- [x] A job looks about every 15 minutes and starts the receiver again (`RestartJob.kt`). Android chooses the moment, so it can take up to about 30 minutes. Tested on that emulator with each case, with "Stop", with "Run in background" off, and with an app update.
- [x] Tested on a Mi Box S (Android 9) with 1.5.0: after a second crash, the job brings the receiver back.
- [x] Tested on emulators with 1.5.0: Android 12 refuses the job without "Display over other apps" and permits it with that permission. Android 17 refuses it also with the permission, because from Android 15 the app must also [show a window over other apps](https://developer.android.com/about/versions/15/behavior-changes-15). The app does not crash, and it writes one line to its log.

An alarm was not selected: it can look more often, but that uses more power, and Android 12 can refuse the start from an inexact alarm in the same way. An exact alarm needs a special permission.

## The TV stays off when AirPlay starts (closed, an app cannot change it)

Seen on 2026-12-26 with 1.2.0 on a Mi Box S (Android 9) and a Sony TV: the box showed its screen saver, and the TV had switched itself off. AirPlay ended the screen saver and opened the app, but the TV stayed off. The Home button switched it on. The reason is in the source of Android, read on 2026-12-27 for Android 9 to 12, 14 to 16 and `main`:

- For Android, a device with a screen saver is [interactive](https://developer.android.com/reference/android/os/PowerManager#isInteractive()), so it is not asleep. The end of the screen saver changes nothing in that state, and [Android sends no `SCREEN_ON`](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-9.0.0_r1/services/core/java/com/android/server/power/Notifier.java#377). The HDMI-CEC service [starts only with that message](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-9.0.0_r1/services/core/java/com/android/server/hdmi/HdmiControlService.java#152).
- From Android 12, a playback device sends "One Touch Play" [when it wakes from sleep](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-12.0.0_r1/services/core/java/com/android/server/hdmi/HdmiCecLocalDevicePlayback.java#187), also when an app wakes it. In Android 9 to 11 that call does not exist.
- The Home button is different: its handler [calls "One Touch Play" directly](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-9.0.0_r1/services/core/java/com/android/server/policy/PhoneWindowManager.java#1861), before it ends the screen saver. An intent to the home screen does not go through that handler.
- The Mi Box S does the same. On 2026-12-27 its HDMI-CEC history had `<Text View On>` and `<Active Source>` after each press of Home. It had neither after five AirPlay starts that opened the app, nor after the app's own intent to the home screen. Not tested: a start while the box is asleep.
- `HdmiControlManager` is [only for system apps](https://source.android.com/docs/devices/tv/hdmi-cec): the permission `HDMI_CEC` is `signature|privileged`. An app also cannot send the Home button, because `INJECT_EVENTS` is `signature`.
- `ACQUIRE_CAUSES_WAKEUP`, `setTurnScreenOn` and `requestDismissKeyguard` only wake the box. Luftspiel uses the first two.

Not selected: an accessibility service can press Home, but the user must allow it to control the device, it leaves the app, and Google Play [restricts it](https://support.google.com/googleplay/android-developer/answer/10964491). A device administrator can lock the box, so that it wakes from sleep: too much power for this purpose, and Android 9 still sends nothing.

## Rename to Luftspiel

Decided on 2026-12-22, done in version 1.0.0. All parts changed in one version, so that people install again only once. It came before a Google Play release, because an app on Google Play cannot change its package ID.

- [x] Name, package ID `ren.lav.luftspiel`, listing texts, links and ADB commands.
- [x] An own repository instead of a renamed fork: the normal GitHub search does not show forks, and a fork that leaves its network loses its issues, pull requests and stars.
- [x] A build for Google Play, and CI that publishes.
- [x] New icon and TV banner, with four icons in the setting "App icon" and a switch for a TV tile without the name. Tested on the Mi Box S. Not tested on Android 10 and later, where the system can remove the open app from the recent apps after a change.
- [x] Test on a TV box: install beside the old app, remove the old app, then connect. Done on 2026-12-23 with the signed 1.0.1 on the Mi Box S. The test found that a video played hidden behind the screen saver: corrected in 1.0.1.
- [x] Last release under the old name (.21) with a link to Luftspiel. The old repository is archived since 2026-12-23.

## Usage statistics and crash reports

Versions 1.1.0 and 1.1.1. Until now, only a person who writes an issue shows what fails. Both parts are off until the user turns them on, on own servers and without a stored ID. The fields are in the [privacy policy](privacy.md).

- [x] Umami: how many devices use the app, how often, and which models. At most one message per day (1.1.1). 1.1.0 also sent the opened screens and the start of music, video and mirroring: more than the question needs.
- [x] GlitchTip: crashes of the Kotlin code and of the native code. The message of an error is left out, because it can hold a video address.
- [x] One question at the first start, and the group "Privacy" in the settings.
- [x] Umami website and GlitchTip project for Luftspiel, and their addresses in the release build.
- [x] Test on a TV box: a native crash arrives after the next start, and "off" stops everything.
- [ ] Data safety form of Google Play, before the first version there with this feature.

Not selected: freezes (ANR), playback errors that do not stop the app, and a stored ID to count returning users.

## Stores

- [ ] F-Droid: apply again on 2027-06-24 ([#6](https://github.com/elfensky/luftspiel/issues/6)). The [first request](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/63818) was closed on 2026-12-23, only because Luftspiel has less than 6 months of public maintenance. The recipe and the identical build are ready.
- [ ] Google Play: the steps by hand in [publishing.md](publishing.md#google-play-once-by-hand). The rule of 12 testers for 14 days is for personal accounts only, and does not apply here.

Known risk: UxPlay calls the legal status of its FairPlay library unclear. A complaint can remove the app from a store.

## Later, not selected

Open findings of the .10 review, all rare:

- `DacpController`: when a new sender takes over, a late lookup answer for the previous sender can pass the ID check, and a queued command can go to the new sender. Put the ID, the address and the port in one object, and let each command keep its own copy.
- The built-in mDNS responder leaves the old `_raop._tcp` PTR record in caches after a rename.
- CI does not compare the first push of a new `release/**` branch with the last release.

Casting from other apps, tested on 2026-12-22 with an iPhone and a Mi Box S:

| App | Media | Result |
|---|---|---|
| Plex | Music | Works since .19: music view, next song, TV buttons |
| Plex | Film (4K HDR10, DTS-HD) | Works: the Plex server converts it to H.264 and AAC |
| Plexamp | Music | Works, with title and cover, also directly after a Plex song |
| YouTube | Video | Works, also directly after music |
| Safari | Video, with and without loop | Works: the loop restarts, and the page gets `ended` |
| Immich | Video | Does not start, see below |
| Immich | Photos | No AirPlay in the app, Google Cast only |

Open points:

- `playlistInsert` is not implemented in UxPlay: it answers with an error. Plex on an iPad stopped at a song change, with `failed to identify current_playlist` in the log. The cause is likely, not proven: it needs a capture from an iPad. Plex on an iPhone uses `/stop` and a new `/play`, which works.
- After a change of the AirPlay target in the middle of a Plex song, the receiver waited until the next song. Seen once, cause unknown.
- The Immich app does not start a video over AirPlay. A Mac test receiver got the AirPlay connection and then no `/play` request, so the fault is in the app or in iOS, not in this receiver. Not tested with an Apple TV.
- If a Plex song is sent to the receiver in its last second, the Plex server closes the stream early. The app reports a connection error and ends the session. Seen once.
- The end event of a song can be lost if the event connection is absent at that moment, or if a song starts in its last second. The receiver does not send it again. Found by code reading.
- A video directly after a Plex song shows the old song until the video has loaded.
- Titles and covers for Plex music: the stream address has the server and the ID of the song, so the app can ask the Plex server for them. Later enhancement, decided on 2026-12-22. It is code for one app only, and it can break when Plex changes.

Points of the check against Google's TV rules (1.3.2), not changed:

- During music the TV never starts its screen saver while "Keep screen on" is on (default). The rule TV-BA allows this only for moving pictures. The music view changes its picture with each song, so the risk stays open.
- "Keep screen on" also works while a sender is connected and plays nothing (TV-BY).
- Mirroring continues with its sound after Home on a TV: a receiver cannot pause the screen of a phone. The rule TV-NP names "video apps" only.
- On a phone, a small window stays black when its film ends and the user opened the app before.
- With "Run in background" off, the receiver stays off when the user leaves the app and comes back before Android closes it. The button "Start" starts it.
- Android 17 silences sound in the background when the service did not start from a visible app. After Home from the open app the sound continues (tested). After a start by the boot signal it is not tested.

Other items:

- [x] The PIN was weak: the number of tries had no limit, and the requests for AirPlay video did not check the pairing. Found by code reading on 2026-12-23. Corrected on 2026-12-27, tested with a test sender. The test with a real iPhone, iPad and Mac is open. The PIN stays the same until the receiver restarts or a sender types 5 wrong PINs. With "Ask for the PIN each time" on, it changes after each use.
- With a PIN or a password on, a request with an incomplete `Authorization` header reads a null pointer in UxPlay (`raop_handlers.h`, `pairing.c`) and stops the app. Found by code reading on 2026-12-22, not reproduced.
- A seek in a live stream still reports speed 0 while it loads, so the sender may pause. Not tested.
- [#76](https://github.com/jqssun/android-airplay-server/pull/76), [#78](https://github.com/jqssun/android-airplay-server/pull/78) Sharper 4K mirroring, straight to the screen. No 4K TV for the test.
- [#116](https://github.com/jqssun/android-airplay-server/issues/116) Wrong mirroring colours on some Fire TV devices. No test device.
- [#82](https://github.com/jqssun/android-airplay-server/issues/82) Mac mirroring: the audio offset changes at each connection.
- [#115](https://github.com/jqssun/android-airplay-server/issues/115), [#117](https://github.com/jqssun/android-airplay-server/issues/117) AirPlay video does not start. Luftspiel logs the player error (#103), so a log from a reporter comes first.
