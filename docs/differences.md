# What is different from android-airplay-server

Luftspiel continues [jqssun/android-airplay-server](https://github.com/jqssun/android-airplay-server) ("upstream" below). It adds upstream pull requests that are not merged there. Their code is reviewed, and the review fixes are included.

- **Base:** upstream v0.0.36 (`a46cca0`, 2026-10-19).
- **Package ID:** `ren.lav.luftspiel`. It installs beside the upstream app. Run only one of the two, because both use port 7000. Settings do not carry over.
- **Earlier name:** until 2026-12-23 this was "AirPlay Server (fork)", with the package ID `ren.lav.airplay` and versions 0.0.36-elfensky.1 to .21. Numbers such as .13 below are those versions.
- **Signing:** the same key as the fork. An upstream build cannot update Luftspiel.

## Upstream pull requests included

Bug fixes:

- [#75](https://github.com/jqssun/android-airplay-server/pull/75) Fix idle HLS crashes and restore the background receiver (by StixHub)
- [#103](https://github.com/jqssun/android-airplay-server/pull/103) Redact AirPlay Video URLs in logs (by Siddhant)
- [#104](https://github.com/jqssun/android-airplay-server/pull/104) Wake the screen when an AirPlay sender connects (by eoleedi). From 1.0.1 this also ends the screen saver when the app is already open. Android 15 and later ignore that part, and it is not tested there.
- [#68](https://github.com/jqssun/android-airplay-server/pull/68) AirPlay Video: fall back to other decoders, then H.264, on decoder errors (by MoonZhe)
- [#102](https://github.com/jqssun/android-airplay-server/pull/102) Hold at the end of an AirPlay video instead of ending the session (by Siddhant)
- [#86](https://github.com/jqssun/android-airplay-server/pull/86) Fix direct HLS playback and use HTTP/2 for HTTPS video (by dypaul)
- [#81](https://github.com/jqssun/android-airplay-server/pull/81) Avoid multi-second audio stalls after seeks and silent RTP packets (by ablikim915). It includes the fix of [#71](https://github.com/jqssun/android-airplay-server/pull/71) (by petrushin-n-s).
- [#108](https://github.com/jqssun/android-airplay-server/pull/108) DACP: fall back to a one-shot mDNS query when the NSD resolve never answers (by diawel)
- [#112](https://github.com/jqssun/android-airplay-server/pull/112) Trust Let's Encrypt roots on Android < 7.1.1 (by Maksyn23)
- [#94](https://github.com/jqssun/android-airplay-server/pull/94) Honor the sender's audio language choice (by ttrabold)
- [#80](https://github.com/jqssun/android-airplay-server/pull/80) Keep PIN-paired senders after a restart (by LimboK151)
- From [#95](https://github.com/jqssun/android-airplay-server/pull/95): a TV no longer turns the app for a tall video, and shows no rotate button (by Techdruid)
- From [#78](https://github.com/jqssun/android-airplay-server/pull/78): the first picture on a new display uses its own position data (by kaka0030)
- From [#78](https://github.com/jqssun/android-airplay-server/pull/78): mirroring shows a picture when the decoder has finished it (by kaka0030). Before, the last change of the screen could wait in the decoder until the next change. The part of #78 that skips old pictures is not included.
- From [#76](https://github.com/jqssun/android-airplay-server/pull/76): mirroring waits for a slow decoder and loses no picture data (by StixHub). Before, the picture could break into blocks after 0.2 s, and stay broken until the sender connected again. A stop, a turn or a new screen ends or passes the wait at once. A decoder that accepts nothing for 5 s is replaced, with one warning in the log. The sender must then send a complete picture, which it does when the phone turns or connects again.
- From [#123](https://github.com/jqssun/android-airplay-server/pull/123): mirroring keeps its picture when "Maximum FPS" is higher than the video decoder supports (by Aldiwildan77). The receiver then asks for 60 pictures per second and writes one line to the log. Luftspiel also does this after the device turns. The setting keeps its value.

Features:

- [#66](https://github.com/jqssun/android-airplay-server/pull/66) Manual light/dark theme setting (by maxhayim)
- [#98](https://github.com/jqssun/android-airplay-server/pull/98) Return to the previous app when the session that opened the receiver ends (by bzumik1)
- [#69](https://github.com/jqssun/android-airplay-server/pull/69) Pause other players while a sender is connected (by MoonZhe)
- [#70](https://github.com/jqssun/android-airplay-server/pull/70) TV: Back jumps to the tab bar (by MoonZhe). Since .13 there is no tab bar: Back goes to the settings groups, then to the start screen.
- [#113](https://github.com/jqssun/android-airplay-server/pull/113) Forward TV remote keys to the sender over DACP while mirroring (by sega057)
- [#107](https://github.com/jqssun/android-airplay-server/pull/107) Sync audio-only streams to sender timestamps (by Anoopnk)
- [#67](https://github.com/jqssun/android-airplay-server/pull/67) The receiver uses the name of the device, until you set another name (by maxhayim)
- [#63](https://github.com/jqssun/android-airplay-server/pull/63) "Video lip sync" delays the picture of an AirPlay video, for sound that arrives late, for example from a soundbar (by kieranx)

## Upstream pull requests not included

- Same goal as #98, which is included: [#21](https://github.com/jqssun/android-airplay-server/pull/21), [#62](https://github.com/jqssun/android-airplay-server/pull/62), [#64](https://github.com/jqssun/android-airplay-server/pull/64), [#88](https://github.com/jqssun/android-airplay-server/pull/88). The new start of the app for a second video comes from #21 (by birax) and #15.
- [#96](https://github.com/jqssun/android-airplay-server/pull/96) and the rest of [#95](https://github.com/jqssun/android-airplay-server/pull/95): Luftspiel has its own TV and music screens. The quick display of a pause comes from #96 (by lykart).
- [#22](https://github.com/jqssun/android-airplay-server/pull/22): a timer that ends an abandoned video. It can end a video that is only paused.
- [#15](https://github.com/jqssun/android-airplay-server/pull/15): a mix of many changes. Luftspiel covers most of them in another way.
- [#76](https://github.com/jqssun/android-airplay-server/pull/76) and [#78](https://github.com/jqssun/android-airplay-server/pull/78), the other parts: sharper 4K mirroring. The best candidate for later. It needs a test on a 4K TV.
- [#60](https://github.com/jqssun/android-airplay-server/pull/60): only for HiMedia boxes. No test device.
- [#74](https://github.com/jqssun/android-airplay-server/pull/74) and [#77](https://github.com/jqssun/android-airplay-server/pull/77): screen extension. Too large to review and support here.

## Changes in Luftspiel

- Usage statistics and crash reports, off until the user turns them on. The app asks once ([privacy policy](privacy.md)).
- New setting "When AirPlay stops": previous screen (default, the behaviour of #98), home screen, or stay. The home-screen intent comes from [#85](https://github.com/jqssun/android-airplay-server/pull/85) (by philsaino). It acts only while the receiver is on screen.
- The DACP one-shot query (#108) no longer stops the app on a network error.
- An HTTPS video playlist with plain-HTTP segments (#86) plays again.
- An HTTPS video asks the site for its files with the name of an Apple TV, not of Safari on an iPhone (#86). Two users of upstream saw sites that refuse the Safari name with HTTP 412 or 404. Both names got the same answer on 11 public video hosts (2026-12-27).
- Reopening the receiver from Recents no longer closes it again for a session that already ended (#98).
- A configuration change keeps the "opened for this session" mark (#98).
- The play log names only the URL schemes `http`, `https` and `mlhls`, and "other" for any other (#103).
- After a seek (#81), "Sync audio to sender" (#107) holds the new audio until its presentation time. Before, it could drop the first new audio.
- A seek to a part of the video that is not loaded yet no longer pauses the video. While the receiver loads, it reports the play speed to the sender, not 0. Before, the sender read the 0 as a pause.
- The log shows the sender's play-speed and seek requests.
- After a seek, the receiver reports the new position from the moment the seek arrives. Before, the first position report after the seek could still hold the old position.
- A `/scrub` or `/rate` request without a valid number is ignored. It no longer stops the app. Before, any device on the network could stop it with one request.
- The receiver starts again after an app update, if "Start server at boot" is on. Before, it stayed off until somebody opened the app or restarted the device.
- On Android 17, the receiver starts after the user allows the local network. Before, the first start of a new installation showed "Error starting server", because Android starts a new app also with the signal of a boot. If Android refuses that start, the app no longer stops.
- Picture-in-picture starts by itself only with a picture (film or mirroring), on phones and tablets. Before, music gave a black window. A TV has no picture-in-picture: [Google does not allow it there for films and music](https://developer.android.com/training/tv/get-started/multitasking#usage-types).
- On a TV, a film pauses when the user leaves the app. Music continues.
- The app no longer closes on devices without picture-in-picture ([#110](https://github.com/jqssun/android-airplay-server/issues/110)).
- New setting "Use the built-in mDNS responder", off by default. Turn it on if senders stop seeing the receiver after some time, for example on Android 14 with many IPv6 addresses ([#101](https://github.com/jqssun/android-airplay-server/issues/101), patch from the reporter of the issue).
- A video playlist whose address has no `.m3u8` plays ([#111](https://github.com/jqssun/android-airplay-server/issues/111), patch from the reporter of the issue).
- A direct video that fails or stops while it loads, for example from Safari, no longer blocks the receiver for up to 10 seconds: the sender gets its answer at once. An address that answers 403, 404 or 410 fails at the first try. A video that is still loading keeps the wait, because a Mac needs the correct duration. The idea comes from [#15](https://github.com/jqssun/android-airplay-server/pull/15) (by guslma).
- After a pause from the TV, the app stays on "paused" ([#84](https://github.com/jqssun/android-airplay-server/issues/84)). The position also stops at the right time.
- The music view shows a pause on the phone after about 0.4 s, if the app on the phone reports it. Plexamp on an iPhone does not: it closes the sound about 4 seconds later, and the view shows the pause then. A skip or a seek does not show a pause if the new sound comes within that time. Mirroring and films do not change.
- The TV remote controls the sender in every session. Before, it did nothing in about 1 of 16 sessions, when the sender's remote-control ID started with a zero.
- New full-screen music view for TVs. It opens when a sender plays only sound: the album cover fills the height of the screen, with title, artist and album beside it. Any remote key shows the controls, OK also pauses (from 1.3.2, for a film too), and Back returns to the normal screen. The setting "Enter fullscreen automatically" controls it, and "Album cover side" puts the cover left, right, or on changing sides against OLED burn-in. Design: [tv-music-screen.md](tv-music-screen.md).
- The cover of an earlier album no longer stays when the next track has no cover, or a cover that cannot be read.
- A very large cover no longer stops the app. Before, any device on the network could stop it with one picture.
- When mirroring stops and the sender stays connected, the black full-screen picture goes away.
- With the developer setting for `KEY_ALLOW_FRAME_DROP` off, mirroring shows the newest picture. Before, the picture stayed some frames behind for the whole session.
- The log shows the size of each cover.
- New look for the start, settings, log and phone music screens, in the style of the TV music view: large text, and the receiver's name as the title, because people look for it on their iPhone. Buttons at the top replace the bar at the bottom. A wide screen shows the settings in groups. Android's own colours no longer change the look. The theme setting (#66) stays.
- Themes: light, dark, and black for OLED screens, or the setting of the device. An accent colour for buttons and switches: eight colours or any colour code. The app changes its lightness where text needs it. The controls on a video or a cover stay white. A track without a cover shows on the accent colour.
- The normal music screen has at most one volume slider: "Volume" on a phone or tablet and none on a TV, or "Sender volume" while "Sync sender volume" is off. Before, it had two.
- The music screens continue the album cover: if most of the edge of the cover has one colour, the area beside it takes that colour and the cover fades into it, with black text on a light colour. Any other cover keeps a darker area with a clear edge. The setting "Music background" can always use the separate area.
- App icon: four icons in the settings, and on a TV a switch for a tile without the name. The home screen changes after you leave the app. Android 6 and 7 also have an icon now.
- The settings show what they do: small pictures of each choice, and for each switch what happens when it is off and on.
- The logs are in the settings, in the group "Developer", and no longer on the start screen.
- The app opens, and other players pause, when a sender starts sound, picture, video or a PIN. Before, each short connection to the port did this, also from the Apple devices that check a receiver when it starts (#69).
- On Android 10 and later, the start screen names the missing permission "Display over other apps", with a button for it. Without this permission the app cannot open for a sender, and a new installation did not say so. "No thanks" closes the line for good. After a try without success it also shows the ADB command, because Fire OS can have no screen for this permission.
- Music that a sender plays as a video stream without a picture, for example from Plex, shows the music view. Before, the TV stayed black. The buttons on the TV also work: play and pause, 10 s back and forward, and the next or previous song on the sender.
- A new video of a sender that is still connected opens the app again when the user left it, if "Open this application for a sender" is on. This includes a video that YouTube starts by itself. The app waits until it knows that the stream has a picture: the next song from Plex does not open it.
- During a film, the media information of Android shows the title of the film if it has one, and not the last song.
- The receiver tells the sender when a song or video has ended. Before, Plex did not start the next song.
- The settings have a "Report a problem" group: the mail address support@drunik.be and the issues page on GitHub, as buttons on a phone and as QR codes on a TV. The app never opens a browser on a TV, so the privacy policy has a QR code too.
- The settings have a "Donate" group for [Ko-fi](https://ko-fi.com/elfensky): a button on a phone or tablet, a QR code on a TV. A donation unlocks nothing: all features stay free. The Google Play version does not have this group.
- PIN pairing: the receiver remembers a sender only after the proof of the PIN. Steps in the wrong order no longer stop the app.
- The PIN stays on the screen while the user types it on the sender, also when the sender closes its connection for that time, as an iPad does. It goes away when sound, picture or video starts, when the user closes it, or 2 minutes after the last request. If the app opened only for the PIN, "When AirPlay stops" then applies. The device stays awake for that time.
- A TV shows the PIN on a full, dark screen in every theme, with large digits and one line that says where to type them. Before, it was a small dialog, very bright in the light theme. OK and Back close it. A phone and a tablet keep the dialog. A screen reader reads the PIN digit by digit.
- The receiver handles a second event connection and malformed event messages of an AirPlay video: it refuses them and continues to work.
- Only this device can read the playlists of an AirPlay video. The receiver gives them to its own player through a small web server. Before, that server also answered other devices on the network. The idea comes from [#122](https://github.com/jqssun/android-airplay-server/pull/122) (by Aldiwildan77).
- When a sender leaves the network during an AirPlay video, the receiver closes its connections after about 5 minutes. Before, they stayed open, and the next video did not start. A paused video stays while the sender is on the network.
- With the PIN on, a sender that did not pair with the PIN cannot start mirroring, sound or AirPlay video, and it cannot end or change a session that runs. Before, AirPlay video did not check this. The idea comes from [#122](https://github.com/jqssun/android-airplay-server/pull/122) (by Aldiwildan77).
- With the PIN on, a new sender cannot end the session of another sender while it asks for the PIN or types it. With "Allow new connections" on, it takes over after the right PIN.
- The receiver always remembers a new sender. Before, sender 17 and all later ones had to type the PIN again and again.
- The number of wrong PINs has a limit. After 5 wrong PINs, the receiver refuses new PIN entries from that sender for 1 minute, then 2, 4 and so on, to at most 1 hour. After 25 wrong PINs from all senders in 10 minutes, it refuses all new PIN entries until these 10 minutes end. Each time, a new PIN comes on the screen. A sender that paired before does not need a PIN, so the limit does not stop it. A restart of the receiver ends the wait.
- "Forget paired senders" in the settings, below "Require PIN": each sender must then type the PIN again. The number shows how many senders the receiver remembers. A receiver that runs stops for a moment and starts again, so a session that runs ends, and nothing of a forgotten sender stays in memory. The PIN also changes, because an iPhone can send a saved PIN again. The receiver keeps its own key. The button also works while the receiver is stopped.
- New setting "Ask for the PIN each time", for a shared screen, off by default. The receiver then does not store a sender, and it also asks the senders that it stored before. It keeps those in the file, for when the setting is off again.
  - A sender that typed the PIN has access until its session ends: 1 minute after its last connection closes. This covers all connections of a session (mirroring, sound, video), and an iPad that closes its connection while the user types the PIN.
  - Each PIN works once. An iPhone sends its saved PIN before it asks the user, so a PIN that stays the same would let it in without a question.
- New setting "Ask on this screen", below "Require PIN", off by default. A new sender waits, and the screen asks "Allow this device?" with the name of the sender. It protects mirroring, sound and AirPlay video.
  - "Refuse" has the first focus. Back, and no answer in 30 seconds, also mean "Refuse".
  - "Allow" is for one session: it ends 1 minute after the last connection of the sender closes. The receiver stores nothing, so the next session is a new question. If the sender did not wait for the answer, it can connect again within 1 minute after "Allow".
  - The session that runs continues while the question is on the screen. Other players pause only after "Allow".
  - One question at a time. After "Refuse" or no answer, that sender cannot ask for 1 minute, and no sender can ask for 10 seconds.
  - With "Require PIN" on, the receiver asks for the PIN and not this question. With "Allow new connections" off, it refuses a new sender during a session and does not ask.
- The receiver comes back after a crash also when Android does not start it again. A job looks about every 15 minutes and starts it, so it can take up to about 30 minutes. This works only while "Run in background" is on. After "Stop" it stays off. After three crashes, each less than a minute after a start, it waits until somebody opens the app. From Android 12, this needs the permission "Display over other apps". The idea comes from [#15](https://github.com/jqssun/android-airplay-server/pull/15) (by guslma).
- Wi-Fi does not sleep while a sender is connected, so that packets do not arrive late. From Android 14, this works only while the app is on the screen. The standard Android 9 ignores such a request, so it has an effect there only if the maker of the device changed that. The idea comes from [#77](https://github.com/jqssun/android-airplay-server/pull/77) (by sparr0wl).
- The app follows the newest UxPlay code, not its releases. Dependabot proposes the newest commit each week, and the tests run on it. The patches in `app/src/main/cpp/patches/UxPlay` are only for what UxPlay does not have.

## Known limits

- The PIN stops a connection by accident. It is not strong protection against an attacker on the same network.
- With the PIN on, a video app must prove its pairing on each connection, as Apple devices do, or use the same network address as the paired connection. A sender that does neither gets no AirPlay video. No such sender is known.
- The receiver remembers at most 16 senders that paired with the PIN. A new sender then replaces the one that was not used for the longest time. The settings can forget all of them, but not one of them: the file holds only keys, no names.
- With "Ask for the PIN each time" on, a saved PIN that an iPhone sends counts as one wrong PIN. The count starts again after the right PIN.
- With "Ask for the PIN each time" on, a PIN that is on the screen for two senders works only for the first one. The second one gets a new PIN after its try.
- "Ask on this screen": the sender chooses its own name, so the name can be false. The question stops a connection by accident, as the PIN does. It is not strong protection against an attacker on the same network.
- "Ask on this screen": AirPlay video requests contain no name. If a sender starts with a video, the question shows its network address.
- "Ask on this screen": it is not known how long an iPhone, an iPad or a Mac waits for the answer. The test used a test sender. If the device shows an error before the answer, press "Allow" and connect again within 1 minute.
- Plex usually converts its music and then sends no title and no cover, so the music view shows "Unknown".
- The Immich app on an iPhone does not send its videos over AirPlay: it stays on the loading symbol and sends no request to the receiver. Use Google Cast in Immich.
- Plex on an iPad can stop at a song change: the sender adds the next song with `playlistInsert`, which UxPlay does not support ([roadmap.md](roadmap.md)).
- The remote-control lookup (#108) accepts any answer on the local network. A hostile device on the same network could pause or skip the sender's playback.
- On Android 6, the Let's Encrypt roots of #112 do not apply. Android reads that configuration only from Android 7.
- A direct HTTP(S) video, for example from Safari (#86), does not apply the sender's audio language choice (#94). The YouTube app is not affected.
- The built-in mDNS responder uses one network link and IPv4 only. If another device has the same name, it adds a number to the name.
- "Sync audio to sender" (#107) is on by default. Turn it off if music stutters.
- A TV that switched itself off during the screen saver of the box stays off when AirPlay starts. Luftspiel ends the screen saver, but Android then sends no HDMI-CEC message to the TV, and Android does not let an app send one. To prevent this, turn off the TV setting that switches the TV off when it is idle (on a Sony TV: "Idle TV Standby"). The Home button of the box remote switches the TV on, but it also leaves Luftspiel. If the box was asleep and still on the network, Android 12 and later also switch the TV on, when the HDMI-CEC settings of both devices allow it. On older versions this depends on the maker of the box. Sources: [roadmap.md](roadmap.md#the-tv-stays-off-when-airplay-starts-closed-an-app-cannot-change-it).
- In the iOS YouTube app, a drag on the progress bar ends paused. YouTube does this without AirPlay too, so this receiver cannot change it. Press play once to continue.
