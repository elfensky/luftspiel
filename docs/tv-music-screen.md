# TV music screen: design

State: built in 0.0.36-elfensky.11, corrected in .12. The blended background came in .18. It was tested on the Mi Box S on 2026-12-22 with a simulated sender, not with a real iPhone. Tested on a Mi Box S (Android 9) with a 1080p TV on 2026-12-22.

## Goal

A TV that plays AirPlay music shows the album cover as large as possible, so the screen is nice to look at from the sofa.

Not a goal: a new home screen, a new phone layout, lyrics, a next-track display (the sender does not give it).

## Which screen shows

The receiver already knows what the sender does. The screen follows that state, also when it changes during a session.

| Sender does | Known from | Screen |
|---|---|---|
| Plays a video through AirPlay | `videoPlaybackActive` | video player (no change) |
| Mirrors its screen, with or without music | `mirroringActive` | full-screen mirror (no change) |
| Sends sound only | `audioOnly`, and a title or a cover arrived | **music screen (new)** |
| Is connected and sends nothing | none of these | normal screen |

Two cases need care:

- `audioOnly` also becomes true when mirroring stops, with no music. So the music screen waits for a title or a cover.
- A video app that sends only its sound looks the same as music. It gets the music screen, with the title that the app gives.

## Layout (1920x1080)

- The cover fills the full height, square, against the left or the right edge. The other side is one colour from the cover.
- The colour comes from a 56 px copy of the cover. If at least 60 % of the edge beside the text has one colour, the area takes exactly that colour, and the last fifth of the cover fades into it. The text is white or black, whichever has more contrast (at least 4.5:1).
- Without such an edge, the area takes the most characteristic colour of the whole cover, darker until white text has a contrast of at least 4.5:1. The edge of the cover then stays visible.
- The setting "Music background" is blended (default) or separate. Separate always uses the darker area. It also applies to the phone screen, where the lower edge counts.
- Title, artist, album and a thin progress line stay inside the safe area (48 dp and 27 dp).
- A long title gets smaller text and up to 6 lines. No text moves.
- Without a cover, the text uses three quarters of the width in a large size.
- An old cover goes away when the album changes and no new cover comes within 3 seconds. YouTube Music sends a new track without its album, then the cover, then the album about 1 second later. So an album that arrives late does not count as a change.

## Behaviour

- The screen opens by itself when music starts, on a TV only. The setting "auto full screen" controls it, as for mirroring.
- Any remote key, except the volume keys and Back, shows the controls: rewind, previous, play or pause, next, fast forward, and the times. OK also pauses at the first press (Google's TV rule TV-PC), and the next OK continues. They go away after 5 seconds while music plays, and stay during a pause.
- Back hides the controls. If they are hidden, Back opens the normal screen. It has no volume slider while "Sync sender volume" is on (default), and the slider "Sender volume" while it is off. A button there opens the music screen again.
- The setting "Album cover side" is left (default), right or swap. With swap, cover and text change sides with each track, and every 10 minutes in a long track. Text without a cover moves too. This protects OLED screens.
- An AirPlay video ends the music state: the song before the video does not come back after it.
- A cover larger than 2160 px gets smaller. Android stops an app that draws a very large picture.
- The log gets one line with the pixel size of each cover.

## Approaches

1. **Own screen in one new file (chosen).** It uses the existing player buttons and state. No new library.
2. Take pull request 96 from upstream. It has the blurred look (direction B), opens on phones too and changes remote-control code that this fork already changed.
3. Change the existing Overview tab. The cover stays small, because the navigation bar and the card stay.

## Tests

- Unit tests: which screen shows for each state, the text contrast for light and dark covers, the side swap, the keys and Back. `TvMusicScreenTest` also writes pictures of the screen to `app/build/tv-music/`.
- Passed on the box: all states of the layout, long titles, no cover, unreadable and very large covers, the keys and Back, the three cover sides, a side change after 10 minutes, and changes between music, mirroring and video. The TV did not cut the picture edge.
- Memory: flat in 20 minutes of music, and after 240 track changes with covers. 30 reconnects did not stop the app.
- Real covers from YouTube Music are 544x544.
- Not tested: a TV that cuts the picture edge, a 4K interface, other Android versions.
