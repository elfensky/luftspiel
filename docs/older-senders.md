# Music from older AirPlay senders

PipeWire, Music Assistant and TuneBlade can send music with the first version of AirPlay ("AirPlay 1", also "RAOP"). An Apple device starts a session with `SETUP` and a binary property list. An AirPlay 1 sender first describes its sound with `ANNOUNCE`. UxPlay has no handler for `ANNOUNCE`, so these senders stopped there with `501 Not Implemented`.

Date of this note: 2026-12-27. **No fact here comes from a record of a real sender.** The facts about the senders come from their source code. The facts about the receiver come from its source code and from the native tests, which use a test sender written after that source code.

## What each sender does

| | PipeWire (`module-raop-sink`) | `libraop` | Music Assistant |
|---|---|---|---|
| Source read | releases 0.3.65 to 1.6.12, and the development code | `3f3cda5` (2026-12-17) | server code of 2026-12, `airplay-cli` `30e4441` |
| Finds the receiver by | `_raop._tcp` | an address from the user | mDNS |
| Protocol for Luftspiel | AirPlay 1 | AirPlay 1 | AirPlay 1, because feature bits 38 and 48 are not set |
| Encryption for Luftspiel | none: `et=0,3,5` has no `1` (RSA) | none, RSA only with `-e` | none, RSA only if `et` has `1` |
| Sound | ALAC frames without compression | PCM (`L16`), or ALAC with `-a` | ALAC |
| Requests during play | up to 1.2: none. From 1.4: `POST /feedback` each 2 s | `OPTIONS` each 25 s | not checked |

- The development code of PipeWire also reads `_airplay._tcp`. For Luftspiel it then selects AirPlay 2 pairing, which Luftspiel does not have. It uses AirPlay 1 only with `raop.encryption.type = "none"` in its settings.
- TuneBlade is closed source. Nothing is known about its requests. It can work if it accepts sound without encryption.

## The requests

1. `OPTIONS *`. PipeWire sends an `Apple-Challenge` and does not check the answer. `libraop` does not send this request at the start.
2. `ANNOUNCE`, with `Content-Type: application/sdp`:

   ```
   v=0
   o=iTunes <id> 0 IN IP4 <address of the sender>
   s=iTunes
   c=IN IP4 <address of the receiver>
   t=0 0
   m=audio 0 RTP/AVP 96
   a=rtpmap:96 AppleLossless
   a=fmtp:96 352 0 16 40 10 14 2 255 0 0 44100
   ```

   For PCM, the last two lines are `a=rtpmap:96 L16/44100/2`. With encryption there are also `a=rsaaeskey` and `a=aesiv`. PipeWire removes the receiver from its list if the answer is not 200.
3. `SETUP`, with `Transport: RTP/AVP/UDP;unicast;interleaved=0-1;mode=record;control_port=<port>;timing_port=<port>`. The senders need `Session`, and `Transport` with `server_port` and `control_port`, in the answer.
4. `RECORD`. `libraop` reads `Audio-Latency` in the answer and uses at least 1 second.
5. `SET_PARAMETER` for the volume. PipeWire also sends `progress: 0/0/0`, which the app ignores.
6. `FLUSH` with `RTP-Info: seq=<n>;rtptime=<n>`: `libraop`. PipeWire does not send it.
7. `TEARDOWN`, without a body.

The sound packets, the sync packets, the clock and the request for a lost packet are the same as for music from an Apple device.

## What the receiver does now

The patch `0030-play-unencrypted-sound-of-older-senders.patch` adds this way beside the way of Apple devices. A connection takes it only after an accepted `ANNOUNCE`.

- It accepts only the two sound formats above, both with 16 bits, 44100 Hz and 2 channels. Each other format, and each kind of encryption, gets `415`.
- `SETUP` needs UDP and two valid ports. Else it gets `461`. The packets go only to the address of the connection, never to an address in the request.
- **With "Require PIN" on, `ANNOUNCE` gets `401`,** also on a connection of a paired sender. AirPlay 1 has no such PIN.
- A connection that plays this way can be silent for more than 60 seconds. If the sender leaves the network, the TCP keepalive ends the connection after about 5 minutes.
- A frame of 32 bytes is sound. The receiver ignores this length only for encrypted ALAC, where an Apple device sends it before the first sound.

## Not tested yet

- A real sender: PipeWire, `libraop`, Music Assistant and TuneBlade.
- 30 minutes of music, the volume, a pause, and a second sender during play.
- ALAC frames without compression in the decoder of a real TV. FFmpeg, the second decoder of the app, decodes such a frame exactly (test on a Mac).
