# Phase 6: guest audio to Android

Scope: sound from guest apps (Firefox, mpv, anything using PulseAudio or PipeWire) played through Android, volume following the Android media volume, working in the desktop session and in terminal sessions. Written and host-tested without a device: see "Needs a device check".

## Decision: PipeWire pipe sink in the guest, raw PCM over a FIFO, AudioTrack in the app

Options:

| Option | Verdict |
|---|---|
| **PipeWire `libpipewire-module-pipe-tunnel` sink writing raw PCM into a FIFO in the shared runtime dir (`/tmp/xdg/androkern-audio.pcm`, which is `rootfs/tmp/xdg/...` on the host); the app reads the FIFO and feeds an AudioTrack** | **Chosen.** No protocol to implement or keep compatible. Guest side is a config file plus the daemons that are already in the add-on package list (pipewire, wireplumber, pipewire-pulse). A FIFO is a plain file operation, which proot passes through, and needs no root, no network and no sound card. Every PulseAudio and PipeWire client lands on the sink, so Firefox (libpulse/cubeb) needs no setting. Verified on the host with PipeWire 1.6.2: the sink appears as the default, writes about 192 kB/s while a client plays, and nothing while idle (it suspends after about 5 s). |
| Our own PulseAudio native-protocol server in the app (guest apps connect to `PULSE_SERVER=unix:/tmp/xdg/...`) | Rejected for now. It removes PipeWire from the guest but means implementing and maintaining the handshake, tagstruct, stream/underflow/latency requests and format negotiation that libpulse and Firefox expect, with no way to test against real clients on a device here. Mixing multiple clients would also be ours. PipeWire already does all of it. Revisit only if PipeWire proves unusable under proot (see risks); the engine below would stay unchanged, only the reader changes. |
| `module-simple-protocol-tcp` / `module-native-protocol-tcp` over loopback | Rejected. Needs a socket server in the app and the guest side still needs a PulseAudio-protocol server, so it adds a network hop without removing any piece. Loopback TCP is also visible to every app on the phone. |
| ALSA plugin in the guest | Rejected. Needs a custom plugin build; apps use libpulse, not raw ALSA. |
| AAudio via NDK (Rust) instead of AudioTrack | Rejected as unnecessary. An AudioTrack with `PERFORMANCE_MODE_LOW_LATENCY` and a 48 kHz stereo 16-bit format is served by the same fast mixer/MMAP path as AAudio, and Kotlin keeps the code unit-testable on the host and out of the compositor crate. |

Mic (capture): feasible with the mirror setup (a `tunnel.mode = source` pipe fed by `AudioRecord`), but it needs the RECORD_AUDIO runtime permission, a visible privacy indicator, and a way to know when a guest app really wants the microphone (a FIFO reader cannot tell). Not implemented; the engine and ring buffer are direction-agnostic. Planned as an explicit opt-in toggle.

## Data path

```
guest app --PulseAudio/PipeWire--> pipewire-pulse --> PipeWire graph --> sink "Android audio" (pipe-tunnel)
   --> FIFO  /tmp/xdg/androkern-audio.pcm   (S16LE, 48 kHz, stereo, no framing)
   --> app: AudioPlayer reader thread (poll) --> AudioEngine (state machine + PcmRing) --> writer thread --> AudioTrack --> Android mixer
```

Guest side (files in `runtime/session/`, shipped by the `gui-xfce` add-on, version 6):

- `androkern-audio.conf` (installed at `/opt/androkern/share/androkern-sink.conf`): the sink definition, priority 3000 so it beats the "Dummy Output" that WirePlumber adds without hardware, `node.latency = 1024/48000` (about 21 ms).
- `androkern-audio` (`/opt/androkern/bin/`): `start` copies the config into `~/.config/pipewire/pipewire.conf.d/` (only if it still carries the `androkern-managed` first line, so a user edit is never overwritten), writes `~/.config/pulse/client.conf` once with `default-server = unix:/tmp/xdg/pulse/native`, then starts pipewire, wireplumber and pipewire-pulse with `setsid`, logging to `~/.cache/androkern-audio.log`. `stop`, `status`, `env`. Idempotent. `ANDROKERN_AUDIO=0` disables it.
- `androkern-session` runs `androkern-audio start` before the window manager (failure is logged, never fatal), exports `PULSE_SERVER=unix:$XDG_RUNTIME_DIR/pulse/native`, and runs `androkern-audio stop` on shutdown (proot `--kill-on-exit` is the backstop).
- Terminal sessions: run `/opt/androkern/bin/androkern-audio start` once. Because of `client.conf` libpulse clients (mpv, paplay, pactl) find the server without variables; for native PipeWire tools use `eval "$(/opt/androkern/bin/androkern-audio env)"`. The terminal does not start audio on its own, so a plain shell costs nothing. The add-on's packages are what provides the daemons; a terminal-only install must `apt install pipewire pipewire-pulse wireplumber` itself.

Why under proot works without root: PipeWire needs only a runtime dir (`/tmp/xdg`, already shared and mode 700), unix sockets and `memfd`/shared memory; real-time scheduling and D-Bus reservation are optional and only log errors.

App side (`app/src/main/kotlin/dev/androkern/app/audio/`):

- `AudioBridge.acquire/release(owner)`: the desktop (`DesktopService`) and terminal sessions (`SessionRegistry`) hold the bridge while they run; the last release stops it. It creates the FIFO (`mkfifo`, replacing anything that is not a FIFO) and starts `AudioPlayer`. Hooks are one-liners in those two files; failures are logged, never thrown.
- `AudioPlayer`: a reader thread that sleeps in `poll(2)` with an infinite timeout while idle (no timers, no wakeups) and an eventfd-style wake pipe for shutdown; the FIFO is opened read-write so a missing writer is never EOF. Stale bytes in the pipe are drained at start. A writer thread owns the AudioTrack (`THREAD_PRIORITY_URGENT_AUDIO`).
- `AudioEngine` (pure, fake-output tested): ties the pieces together. `AudioStateMachine`: IDLE, WAITING_FOCUS, PLAYING, PAUSED. `PcmRing`: whole-frame byte queue. `LatencyTuner`: adaptive buffer. `AudioSettings`: knobs.
- `AudioTrackOutput`: AudioTrack plus `AudioFocusRequest` (usage MEDIA, so the system media volume and volume keys apply).

## Behaviour

- **No background work when idle.** No stream, no track, no focus, the reader blocked in poll. After a stream ends PipeWire keeps writing silence for about 5 s before suspending the sink; silence is detected (all-zero data) and never starts or keeps a track alive, so the track and audio focus are released after `idle_ms` (1.5 s) of silence.
- **Latency.** Initial AudioTrack buffer `latency_ms` (40 ms) inside a track created with `max_latency_ms` capacity (200 ms); prefill `prefill_ms` (20 ms) before the first write. Expected end to end about 60 to 100 ms (guest quantum 21 ms + app queue + AudioTrack buffer + mixer); to be measured on device.
- **Underruns.** The AudioTrack plays silence on starvation; the engine reads `getUnderrunCount` after every write and grows the buffer by half the base size per new underrun, up to `max_latency_ms`. It never shrinks while playing; each new track starts again at `latency_ms`.
- **Overrun / drift.** The guest clock and the device clock differ slightly. The ring holds at most `max_latency_ms`; beyond that the oldest audio is dropped down to half (one short glitch instead of ever-growing delay). The FIFO is drained continuously so PipeWire never blocks on us (its writes are non-blocking and it would drop anyway).
- **Audio focus.** Requested when audible data first arrives. Transient loss (call, assistant): pause, flush, and drop incoming audio (real-time audio is not buffered across a pause); on gain: resume. Duck request: volume `duck_volume` (0.25), restored on gain. Permanent loss (another music app): pause, abandon focus, and request again only when real sound arrives after `focus_retry_ms` (3 s). Focus denied (an active call): same retry rule. A track that cannot be opened backs off 3 s instead of retrying at the data rate.
- **Volume.** Android's media volume (AudioTrack, USAGE_MEDIA). The guest's own volume (`pactl set-sink-volume`, XFCE mixer) still applies on top; there is no separate in-app slider.
- **Start/stop.** Follows the desktop session and the terminal sessions through the owner set; nothing runs when neither exists.

## Knobs

`files/androkern-audio.conf` (app private storage; `run-as dev.androkern` on a debug build), `key=value`, `#` comments, invalid values fall back to the defaults:

```
enabled=1            # 0: never read the pipe
latency_ms=40        # initial buffer; lower = snappier, more underruns
max_latency_ms=200   # adaptive buffer and queue cap
prefill_ms=20
idle_ms=1500         # silence before the track and focus are released
duck_volume=0.25
focus_retry_ms=3000
performance=low_latency   # low_latency | none | power_saving
format=s16le  rate=48000  channels=2    # must match the guest sink config
```

Guest side: edit `~/.config/pipewire/pipewire.conf.d/50-androkern-sink.conf` (delete its first line to stop AndroKern updating it), e.g. `node.latency = 512/48000`, and keep `format`/`rate`/`channels` equal on both sides. A settings screen is not built yet.

## Tests (host)

`app/src/test/kotlin/dev/androkern/app/audio/AudioTest.kt`: ring buffer (frame alignment across split writes, wrap-around, overflow trimming, oversize write), settings parsing and fallbacks, latency tuner, owner set, the state machine (silence, focus grant/denial, transient/permanent loss, ducking, idle timeout, stop, retry delays) and the engine against a recording fake output (prefill, ordering, pause/flush/discard, underrun growth, open failure back-off, stalled output cap). The guest scripts were run on the host against real PipeWire 1.6.2 (sink is default, FIFO carries PCM while a client plays and stays silent afterwards, stop leaves no processes).

## Needs a device check (Brave Ark and OnePlus 13)

1. After the add-on update to version 6: `ls /opt/androkern/bin/androkern-audio /opt/androkern/share/androkern-sink.conf` in the guest; the desktop session starts and `pactl info` (as the user) shows `PipeWire` and default sink `androkern_android_sink`; `~/.cache/androkern-audio.log` has no fatal errors (rtkit/D-Bus lines are expected).
2. Does PipeWire run under proot at all (memfd, shared memory, `SCM_RIGHTS` over the unix socket)? If pipewire-pulse clients fail with shm errors, try `enable-shm = no` in `~/.config/pulse/client.conf`.
3. Sound: `paplay /usr/share/sounds/freedesktop/stereo/bell.oga` (install `sound-theme-freedesktop` or any file), then YouTube in Firefox (`firefox-esr` uses libpulse; check about:support Audio Backend). Lip sync, crackle, and the measured latency (e.g. a clap test, or `pactl list sinks` latency).
4. Idle: with nothing playing, `top`/`dumpsys cpuinfo` shows no audio-thread CPU; after a stream ends the track disappears within about 2 s (`dumpsys media.audio_flinger`).
5. Focus: start a call or another music app mid-playback (pause, resume), play while another app holds focus, navigation voice (duck), Bluetooth/headset switch (the track follows the Android route; confirm no silence after a route change).
6. Underrun tuning: with `latency_ms=10` expect growth then stable audio, with the screen off and a CPU-heavy guest load. Check the app keeps playing with the screen off (foreground service already holds the process).
7. Terminal-only: no desktop, open a terminal, `androkern-audio start`, `paplay`, close the terminal, confirm the daemons stop with the session (`--kill-on-exit`) and the app stops reading.
8. Fifo on the real rootfs location: the desktop add-on's `/tmp/xdg` is created mode 700 by `DesktopSession.prepareSocketDir`; with only a terminal session the app creates the directory itself.

## Risks and open points

- PipeWire under proot is unproven on device (see check 2). Fallback plan: our own PulseAudio protocol server in the app (the `AudioEngine` is reusable) or PulseAudio itself with `module-pipe-sink`.
- Silence-gated start means a stream that is intentionally all zeros (a silent video) never opens a track; harmless.
- When the app is not running the guest keeps filling the FIFO until it is full (64 kB, then writes fail and PipeWire drops); stale data is discarded on the next start.
- Latency numbers are estimates until measured; Bluetooth adds its own 100+ ms regardless.
- The Android volume is shared with all media; there is no per-app volume. No USB audio routing or device selection yet (Android chooses the route).
- Microphone input is not implemented (see above).
- The sink format is fixed at 48 kHz stereo 16-bit by default; changing it needs matching edits on both sides. The app side supports mono/stereo and S16/F32 only.
