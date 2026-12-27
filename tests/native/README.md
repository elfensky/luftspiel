# Native audio regression tests

These tests exercise the actual UxPlay RTP receiver and packet buffer, together
with the application's PCM timeline buffer. They run on the host without an
Android SDK. Python 3, Git, Clang, Clang++, and pkg-config
must be available on `PATH`, with the headers of OpenSSL.

Initialize the UxPlay and libplist submodules before running them:

```sh
git submodule update --init app/src/main/cpp/third_party/UxPlay app/src/main/cpp/third_party/libplist
python3 tests/native/run_tests.py --udp
```

The runner extracts the repository's committed UxPlay revision into a temporary
directory and applies the complete, ordered patch series used by Gradle. It
does not reset or modify the checkout's submodule. UndefinedBehaviorSanitizer is
enabled by default; each subprocess has a 60-second timeout.

Coverage includes:

- The callbacks from UxPlay to the app (`android_raop_callbacks.c`) against a fake
  JVM (`android_stubs`): the signals of a flush and of the first sound after it,
  and the end of the wait before the answer to `/play`.
- Empty RTP payloads and AAC-ELD no-data markers, including duplicates and
  16-bit sequence-number wraparound.
- Recovery after a silent packet without waiting for the 256-packet buffer to
  fill.
- Out-of-order recovery within the resend window, expiration of missing
  packets, rejection of late packets, and immediate recovery without resends.
- FLUSH with and without a target sequence number, including an empty buffer.
- The real receive loop over local UDP sockets: silent restart, expiration
  without another incoming data packet, and recovery after FLUSH.
- PIN pairing with a real SRP client: the right PIN, a wrong PIN, a sender that
  skips the proof, and steps in the wrong order.
- Access of senders (`access_test.c`): the real request code of UxPlay, with
  senders at any IPv4 or IPv6 address and without sockets. It always runs with
  AddressSanitizer. `AIRPLAY_TEST_LOG=1` shows the log of UxPlay.
  - Only this device can read the playlists of an AirPlay video.
  - With the PIN off, every sender has access, as before.
  - With the PIN on, a sender that did not pair gets only discovery and pairing,
    and it cannot end or change a session.
  - A paired sender has mirroring, sound and video over IPv4 and IPv6, also
    after a restart without a new PIN.
  - The limit of wrong PINs, and 1000 pairings with the right PIN.
  - "Ask for the PIN each time": one PIN for all connections of a session, the
    end of the session, a PIN that works once, and 100 sessions of a sender that
    first sends its saved PIN.
  - "Ask on this screen": one answer for all connections of a session, the
    minute after "Allow", the pauses after "Refuse", a video without a name, and
    the session that runs. One test uses real sockets: other senders get their
    answers while one waits.
- The list of paired senders: the 17th sender, a sender in use, and a file that
  cannot be written.
- A stop of the mirroring while the app holds a frame: the app hears of the stop
  before UxPlay waits for the frame thread, and accepts the second report.
- PCM flushing that discards old samples while retaining samples decoded after
  the flush boundary, repeated timeline resets, and adaptive-delay reset.

For comparison, run the tests on UxPlay without the patches:

```sh
python3 tests/native/run_tests.py --baseline
```

This command is expected to exit unsuccessfully, at the test of the silent
packets. UxPlay 1.73.7 also waited for 255 packets after a silent packet. The
UxPlay code of 2026-12-20 does not.

Use `--no-sanitize` to disable host sanitizers, or
`--sanitize address,undefined` to select additional supported sanitizers. Omit
`--udp` when local socket binding is unavailable; the deterministic buffer and
timeline tests still run.

Encryption and sender clock negotiation use test doubles. These tests do not
exercise real AAC/ALAC decoding, Android audio output, or end-to-end AirPlay
playback; those require device testing.
