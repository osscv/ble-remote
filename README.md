# BLE Remote

Private Android app that sends commands to a receive-only Bluetooth LE device by
broadcasting advertising packets. The device never connects or replies. It only
listens.

- Kotlin, minSdk 26, targetSdk 35
- No accounts, no analytics. The only network use is downloading an optional on-device
  AI model when you ask for it (see below); nothing else ever goes online

## Install on a phone

Every push to `main` runs the GitHub Actions workflow, which runs the unit tests, builds a debug
APK and publishes it as a GitHub Release.

1. On the phone, sign in to GitHub and open **Releases** for this repository.
2. Download `ble-remote-1.0.N-debug.apk` from the newest release.
3. Open it and allow installing from your browser if Android asks.

All builds are signed with the same debug key (`keystore/debug.keystore`), so a new
build installs over the old one and keeps your settings.

## Using the app

### Main screen

- **Status card** (always visible at the top): what is running, a large countdown and
  the time until auto-stop. Its colour shows the state: running, paused or stopping.
  If Bluetooth is off or the app lacks Bluetooth access, a banner says so, with a button
  that fixes it.
  - **Live wave**: while something plays, an animated wave scrolls through the card.
    What has played moves off to the left, what comes next approaches from the right
    (lighter), and a pulsing dot marks the present. The zoom follows the program: quick
    pulses show a few seconds, slow programs several minutes. With system animations
    turned off it updates without the motion.
  - For a program with a known length, the countdown (here and in the notification)
    is the time left for the whole program, not just the current step.
- **Modes**: tap a mode to start it, tap another to switch. The running mode is filled
  in. Long-press a mode to rename it.
- **Timer button** (next to "Modes"): opens a sheet with chips for how long a mode runs
  (no limit, 5–60 min or custom) and what happens next (stop, or pause and repeat).
  A mode that is already running switches to the new timer at once.
- **Live control** button: real-time control (see below).
- **Scenes**: 19 ready-made programs in five groups (Gentle, Build-up, Rhythm, Intense,
  Surprise), filtered with chips. Each card shows its shape, length and strength (●○○).
  ▶ starts a scene at once. Tapping the card opens details where you can make it
  **softer or stronger**, **faster or slower**, and choose **how long** it plays
  (as designed, 5–60 min or any length), with a live preview, before you start it or
  **save it as a program**. Long-press copies it straight into your programs. The
  running scene is outlined.
- **Create** (next to "Scenes"): makes brand-new scenes. Pick a style (Gentle, Build-up,
  Rhythm, Intense, Surprise or Mixed), how long, and the **variety** from calm and even
  to wild and surprising. Every change shows a new take at once; **Another** makes a
  different one. Save or start the one you like. With an on-device AI model installed,
  the model can write them (see below); otherwise the phone makes them itself.
- **Programs**: saved programs with a preview of their shape and a play button. Tap a
  card to edit it, **New** to create one. The running program is outlined.
- **STOP** (always at the bottom): advertises the STOP packet for about 3 seconds, then
  stops advertising.
- Toolbar: **alarm** icon for the scheduled start, **gear** for Settings.
- A short "How it works" card is shown until you dismiss it.

### Programs

**New** asks which kind to create:

- **Describe it**: type what you want, e.g. "start gentle and build up over 5 minutes,
  then hold" or "mode 3 2 min, pause 20 s, mode 7 1 min, 3 times". The app proposes a
  program with a preview; you can rename, edit, save or start it. Built-in rules
  understand modes, mode names, words like gentle/medium/strong, times, repeats, ramps
  ("build up", "waves", "from 2 to 8") and random mixes ("random … every 10-30 s for
  10 min"). With an on-device AI model installed you can write more freely.
- **Sequence**: modes and pauses in a row, each with its own time, e.g. Mode 1 for
  2 min → Mode 3 for 1 min → Mode 6 for 30 s. Tap a step to change its mode or time; the
  ⋮ menu moves, duplicates or deletes it. Play once, 2×, 3×, 5×, any number, or until STOP.
- **Ramp**: a range slider picks the modes, then direction (up, down, up & down), time
  per step and what happens at the end (stop, keep the last mode, repeat).
- **Random**: pick the modes, the shortest and longest time between changes, and the
  length (or until STOP).

The editor shows a live preview of the program and needs no typing apart from the name.
A pause step sends STOP and waits.

**How long** (sequences and ramps, and the Describe it result): play the program as
designed, or for a set time (5–60 min or any length up to 24 h). A program that is shorter
plays again until the time is up; a longer one is cut short; a final "hold" fills the
rest. Then it stops. In the scene details, a scene that plays once is stretched or
squeezed to the length instead, so its shape stays the same.

### Live control

Control the device in real time. Choose the input at the top:

- **Touch**: a pad with Pause at the bottom and Mode 1–9 above it. Slide up for
  stronger. With **Hold to run** on, lifting your finger stops everything.
- **Tilt**: tilt the phone towards you for stronger; lay it flat to pause.
- **Sound**: louder sound around the phone gives a higher mode; silence pauses. A
  sensitivity slider sets how loud is loud. The microphone is used only while this
  screen is open and only for loudness; nothing is recorded or stored. Android asks for
  microphone access the first time.

**Record** captures what you do and saves it as a sequence program. The screen stays on
while Live control is open, and leaving it stops live control. Auto-stop still applies.

### Always

- STOP is on every screen, in the notification, on the tile and widget, and on the app
  lock screen. It never needs unlocking.
- STOP is also sent automatically when a timer or program ends, at auto-stop, and when
  the service is destroyed.
- The timer runs in a foreground service. Its notification shows a live countdown and a
  Stop button, so the timer keeps working with the screen off.

### Other screens

- **Scheduled start** (alarm icon): starts a mode (with the current timer) or a saved
  program at a set time, once or every day. Uses exact alarms and survives reboots. A
  one-time start missed while the phone was off is reported, not run late.
- **Settings** (gear):
  - General: mode names, favourite for the tile and widget.
  - Safety: **auto-stop** after 15–120 min or a custom time (default 60, can be off),
    whatever the timer or program says. Switching modes does not reset it.
  - Environment: **Shake to STOP** (default on; shake the phone firmly twice) and
    **STOP when the screen turns off** (default off).
  - On-device AI: install an optional language model for Describe it (see below).
  - Privacy: **discreet notification** (default on; shows only "Running" and the time,
    hidden on the lock screen) and **app lock** (fingerprint, face or screen lock; also
    hides the app in Recents).
  - Device: Device ID (default `77628BA512`) with a packet preview, and **Test
    commands** (level commands 0x11–0x20 and Ch 1 / Ch 2 / Both channel commands).

### Quick Settings tile and widget

- **Tile**: tap to STOP while something runs, otherwise to start the favourite.
  Starting from the lock screen asks to unlock the phone first; STOP does not.
- **Widget** (4×1): status with a live countdown, favourite button and STOP.

### On-device AI (optional)

Describe it works without AI. With a local model it understands much freer
descriptions. The model runs entirely on the phone (MediaPipe LLM Inference); your text
never leaves the phone.

**Download in the app**: Settings → On-device AI → **Download a model**, then pick one:

| Model | Size | Account |
|---|---|---|
| Qwen 2.5 · 0.5B (recommended) | 547 MB | none |
| Qwen 2.5 · 1.5B (smarter, slower, ~2 GB free memory) | 1.6 GB | none |
| Gemma 3 · 1B | 555 MB | free Hugging Face account and token |

- The download comes from Hugging Face (LiteRT community, phone-ready `.task` files)
  over HTTPS. It runs in the background with a progress notification and a Cancel
  button, and resumes where it stopped if the connection drops.
- The app warns before downloading over mobile data and checks free space first.
- Files are checked by size and, where Hugging Face publishes it, by SHA-256, then test-loaded
  before they are used.
- Gemma is licence-gated: sign in on huggingface.co, accept the licence on the model page,
  create a read token and paste it when asked. The token is stored only on the phone and
  only sent to huggingface.co (not to the storage servers it redirects to).
- This download is the only time the app uses the internet.

**Use a file**: if you already have a MediaPipe `.task` model, pick it with **Use a
file** instead; the app copies and test-loads it.

The AI only proposes a program: its answer is checked by the same rules as everything
else, shown as a preview, and nothing starts until you tap Start. If its answer cannot be
used, the built-in rules are used instead. The engine is included for 64-bit ARM phones.

How predictable the model is depends on the task:

- **Describe it** uses steady settings, so it sticks closely to what you wrote.
  **Another version** asks again with a new random seed and a much higher temperature,
  for a noticeably different take.
- **Create** (scenes) is creative: the variety slider sets the temperature (0.5 for calm
  up to 1.3 for wild) and the word choice, every request uses a new random seed, and a
  couple of random images ("a thunderstorm", "a river"…) nudge each scene somewhere
  new. The answer is fitted to exactly the length you picked.

### Permissions

| Android | Permission | Why |
|---|---|---|
| 12+ | Nearby devices (`BLUETOOTH_ADVERTISE`) | Required to advertise. Also the prerequisite for the `connectedDevice` foreground service on 14+. |
| 13+ | Notifications (`POST_NOTIFICATIONS`) | Status notification with its Stop action. Optional. |
| 8–11 | `BLUETOOTH`, `BLUETOOTH_ADMIN` | Granted at install. |
| 12 | `SCHEDULE_EXACT_ALARM` | Scheduled start. Granted by default, can be revoked under "Alarms & reminders". |
| 13+ | `USE_EXACT_ALARM` | Scheduled start. Granted at install. |
| all | Microphone (`RECORD_AUDIO`) | Only for Live control → Sound, asked for when first used. |
| all | `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE_DATA_SYNC` | Only for downloading an AI model when you start it (and warning on mobile data). |
| all | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `USE_BIOMETRIC`, `VIBRATE` | Granted at install. |

## Advertising format

- `BluetoothLeAdvertiser.startAdvertising` (legacy advertising)
- Connectable, `ADVERTISE_MODE_LOW_LATENCY`, `ADVERTISE_TX_POWER_HIGH`, timeout 0
- Manufacturer data, company `0x00FF`, 11-byte payload
- Service UUID `0000ae8f-0000-1000-8000-00805f9b34fb`
- No device name, no TX power level

Command bytes: `00` stop all, `01`–`09` modes 1–9 on all channels, `30`/`31`–`39`
channel 1 stop/modes, `40`/`41`–`49` channel 2 stop/modes. STOP always sends `00`.

The payload algorithm is in `core/src/main/kotlin/.../RfPayload.kt` and is checked
against known vectors in `RfPayloadTest`.

## Project layout

```
core/   Pure Kotlin (no Android): packets, commands, device ID, programs (timer,
        sequence, ramp, random, live, and any of them for a set length) and their
        JSON form, scenes and the scene generator, the text parser for Describe it and
        the AI prompts, the live wave and wave geometry, live-control maths (tilt,
        sound, shake, recording), schedule maths, status text.
        Unit tests live here, and every app build runs them first.
app/
  ble/        LegacyAdvertiser: wraps BluetoothLeAdvertiser
  control/    RemoteController: (device ID, command) → advertising, plus the STOP sequence
              RemoteCommands:   public API (start program / start target / stop / state)
              SessionStore:     current session state (StateFlow)
  service/    RunService: foreground service that plays programs step by step,
              enforces the session limit, owns the notification
  schedule/   Exact-alarm scheduled start
  surfaces/   Quick Settings tile, home-screen widget
  security/   App lock
  ai/         On-device model (MediaPipe) and the assistant (Describe it, Create)
  ui/         Screens
```

Everything (UI, tile, widget, scheduled start) goes through `RemoteCommands`. A future
remote bridge can call `RemoteCommands.start(context, program)` with any `ProgramSpec`
(or its JSON from `ProgramCodec`), `RemoteCommands.stop(context)`, and observe
`RemoteCommands.state`.

## Building and testing locally

Requires JDK 17+ and the Android SDK (platform 35).

```
./gradlew :core:test               # packet and program unit tests (also run by every build)
./gradlew assembleDebug            # builds app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest   # Robolectric tests: run engine and screens (not run in CI)
```
