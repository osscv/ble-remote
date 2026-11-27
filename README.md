# BLE Remote

A private Android app that controls a receive-only Bluetooth LE device. The app never
connects to the device. It broadcasts advertising packets, and the device listens for
them. No pairing is needed, and the device never replies.

**Contents**:
[Highlights](#highlights) ·
[Install](#install) ·
[Quick start](#quick-start) ·
[Using the app](#using-the-app) ·
[On-device AI](#on-device-ai-optional) ·
[Privacy](#privacy) ·
[Permissions](#permissions) ·
[Troubleshooting](#troubleshooting) ·
[Technical reference](#technical-reference)

---

## Highlights

- **Nine modes**, a run/pause timer, and a **STOP** button on every screen.
- **19 ready-made scenes** you can make softer or stronger, faster or slower, and play
  for as long as you want.
- **Create** brand-new scenes by style, length and variety, as often as you like.
- **Programs** of your own: sequences, ramps and random mixes, or just **describe** what
  you want in words. If the description leaves something open, the app asks. Any
  program can play for a set time.
- **Live control** by touch, by tilting the phone, or by sound, with recording, or let
  the **Guide** run it: it asks how it's going and you answer with a tap.
- **A live wave** on the status card shows what has played, what is playing now and
  what comes next.
- **Safety**: an auto-stop for every session, shake to STOP, optional STOP when the screen
  turns off, and STOP sent automatically whenever anything ends.
- **Privacy**: no accounts, no analytics, a discreet notification and an optional app
  lock. The internet is used for one thing only: downloading an optional AI model.
- **Optional on-device AI** that runs entirely on the phone.
- A Quick Settings **tile**, a home-screen **widget** and **scheduled starts**.

## Install

**Requirements**: Android 8.0 or newer, with Bluetooth LE advertising (almost every
phone from the last several years). The optional AI needs a 64-bit ARM phone.

### From GitHub Releases

Every push to `main` runs the GitHub Actions workflow, which runs the unit tests, builds
a debug APK and publishes it as a GitHub Release.

1. On the phone, sign in to GitHub and open **Releases** for this repository.
2. Download `ble-remote-1.0.N-debug.apk` from the newest release.
3. Open it and allow installing from your browser if Android asks.

### From an APK file

If you were sent an APK, or built one yourself (see
[Building and testing](#building-and-testing)), copy it to the phone and open it.

### Updating

All builds are signed with the same debug key (`keystore/debug.keystore`), so a new
build installs over the old one and keeps your settings, programs and AI model.

## Quick start

1. Open the app. On Android 12 and newer, allow **Nearby devices**: the app needs it to
   advertise. On Android 13 and newer, also allow **notifications** so the status and
   its Stop button appear in the notification shade.
2. Open **Settings** (gear icon) → **Device** and check the **Device ID**. The default
   is `77628BA512`.
3. Tap **Mode 1**. The status card changes colour and its wave starts moving.
4. Tap **STOP** at the bottom. The app sends the stop packet for about 3 seconds, then
   turns advertising off.

Next, try a **scene** (▶ on a card), or tap **Create** to make a new one.

## Using the app

### Status card and live wave

The card at the top shows what is running, a large countdown and the time until
auto-stop. Its colour shows the state: running, paused or stopping.

- **Live wave**: while something plays, a wave scrolls through the card. What has played
  moves off to the left, what comes next comes in from the right (lighter), and a
  pulsing dot marks the present. The zoom follows the program: quick pulses show a few
  seconds, slow programs several minutes. Random programs show the actual upcoming
  steps. When a program is about to end, the wave falls to zero. With system animations
  turned off, it updates without moving.
- **Countdown**: for a program with a known length, the countdown (on the card and in the
  notification) is the time left for the whole program. Otherwise it is the time left
  in the current step, or the running time when there is no end.
- **Banners**: if Bluetooth is off or the app lacks Bluetooth access, a banner says so,
  with a button that fixes it.
- After a session ends on its own, the card says why: for example, the auto-stop limit
  or a shake.

### Modes and the timer

- Tap a mode to start it; tap another to switch. The running mode is filled in.
- Long-press a mode to **rename** it. The name is used everywhere instead of "Mode n".
- The **timer button** next to "Modes" sets how long a mode runs (no limit, 5–60 min or
  custom) and what happens next: stop, or pause and repeat. A running mode switches to
  the new timer at once.

### Scenes

Nineteen ready-made programs in five groups: Gentle, Build-up, Rhythm, Intense and
Surprise. The chips above the cards filter by group. Each card shows the scene's shape,
length and strength (●○○).

- **▶** starts a scene at once.
- **Tap a card** for details and adjustments, with a live preview:
  - **Strength**: softer, original or stronger (every mode moves two steps).
  - **Speed**: faster, original or slower (every step is halved or doubled).
  - **How long**: as designed, 5–60 min, or any length up to 24 h. A scene that plays
    once is stretched or squeezed to fit, keeping its shape. A scene that loops repeats
    until the time is up.
  - Then **Start**, or **Save as program** to keep it.
- **Long-press a card** to copy the scene into your programs.
- The running scene is outlined.

### Create a scene

**Create** (next to "Scenes") makes brand-new scenes:

- **Style**: Gentle, Build-up, Rhythm, Intense, Surprise or Mixed. Mixed moves through
  several moods.
- **How long**: 5–60 min or any length. The scene lasts exactly that long.
- **Variety**: from *calm and even* (smooth, regular changes) to *wild and surprising*
  (bigger jumps, uneven step times, a few short pauses).

Every change shows a new take at once, and **Another** makes a completely different
one. When you like it, **Start** it or **Save as program**. The app remembers your last
choices.

The phone makes scenes itself. With an [on-device AI model](#on-device-ai-optional)
installed, switch on **Use on-device AI** to have the model write them instead.

### Programs

Your saved programs are listed with a preview of their shape and a play button. Tap one
to edit it. **New** asks which kind to create:

| Kind | What it does |
|---|---|
| **Describe it** | Type what you want, e.g. "start gentle and build up over 5 minutes, then hold" or "mode 3 2 min, pause 20 s, mode 7 1 min, 3 times". The app proposes a program with a preview, which you can rename, edit, save or start. |
| **Sequence** | Modes and pauses in a row, each with its own time. Tap a step to change it; its ⋮ menu moves, duplicates or deletes it. Plays once, a number of times, or until STOP. |
| **Ramp** | Steps through a range of modes (up, down, or up and back) with a set time per step, then stops, keeps the last mode, or repeats. |
| **Random** | Switches between the modes you pick at random intervals, for a set total or until STOP. |

- Describe it works without AI. The built-in rules understand modes, mode names, words
  like gentle, medium and strong, times, repeats, ramps ("build up", "waves", "from 2 to
  8") and random mixes ("random … every 10-30 s for 10 min"). With the AI model you can
  write more freely, and **Another version** asks for a different take.
- **Questions first**: when a description leaves things open ("something relaxing",
  "gentle waves", or anything without a time), the app asks before building:
  - **How long?** 5–30 min or until you stop
  - **How strong?** gentle, medium, strong, or gentle to strong
  - **How should it move?** steady, waves, pulses with breaks, build up, or surprise me
  - **How quickly should it change?** (only for things that move)

  It asks only about what you didn't say. Tap an answer, **Other…** to type your own,
  **Doesn't matter** to skip one, or **Build now** to stop asking. The result lasts
  exactly the length you chose. Typed answers the rules can't read are passed to the AI
  as they are. Detailed descriptions such as "mode 3 2 min, pause 20 s" are built
  straight away.
- **How long** (sequences, ramps and the Describe it result): play as designed, or for a
  set time. A shorter program plays again until the time is up; a longer one is cut
  short; a final hold fills the rest. Then it stops.
- A **pause** step sends STOP and waits.
- The editor shows a live preview and needs no typing apart from the name.

### Live control

Control the device in real time. Pick the input at the top:

- **Touch**: a pad with Pause at the bottom and Mode 1–9 above it; slide up for
  stronger. With **Hold to run** on, lifting your finger stops everything.
- **Tilt**: tilt the phone towards you for stronger; lay it flat to pause.
- **Sound**: louder sound around the phone gives a higher mode; silence pauses. A slider
  sets the sensitivity. Only loudness is measured, and only while this screen is open;
  nothing is recorded or stored.

- **Guide**: a conversation that runs the session (see below).

**Record** (touch, tilt and sound) captures what you do and saves it as a sequence
program. The screen stays on while Live control is open, and leaving the screen stops
live control. Auto-stop still applies.

#### Guide

Tap **Start guided session**. The guide asks **how long** (10, 20, 30 min or until you
stop) and **how to start** (gentle, medium, strong or surprise me), then plays and checks
in every so often:

- "How is this?" (More, Just right, Less, Pause)
- "Want it to move?" (Waves, Pulses, Keep it steady)
- "Faster or slower changes?"
- "Ready for a little more?" after you've said "just right" a few times

Answer by tapping, or **Other…** to type anything ("a bit stronger but slower", "go to
level 6", "waves please"). Each answer changes what plays: the level (1–9), the pattern
(steady, waves around the level, or pulses) and the speed. The conversation stays on
screen, and **Less**, **Pause/Continue** and **More** are always there for a quick change.
The status card's wave shows what the guide is playing.

**With the on-device AI** (on by default when a model is installed): the model decides
what happens after each answer and writes its own follow-up question and answers to
tap. Going down, pausing and stopping always act at once without waiting for the model.
If the model is slow (over 25 s) or its reply can't be used, the built-in guide answers
instead.

**Safety**: the guide only goes up when you ask (More, "Yes, a bit more", or a typed
request), and never more than two levels at a time unless you name a level. A surprise
goes up at most one level. If you don't answer, nothing changes and it stops asking after
two tries. When the agreed time is up, it eases off and asks whether to keep going; with
no answer it ends. STOP, auto-stop, shake to STOP and leaving the screen end it too.

### Stopping and safety

- **STOP** is on every screen, in the notification, on the tile and widget, and on the
  app-lock screen. It never needs unlocking.
- STOP is also sent automatically when a timer or program ends, at auto-stop, and if the
  app's background service is shut down.
- **Auto-stop** (Settings → Safety) ends any session after 15–120 minutes or a custom
  time (default 60, can be turned off), whatever the timer or program says. Switching
  modes or programs does not reset it.
- **Shake to STOP** (on by default): shake the phone firmly twice.
- **STOP when the screen turns off** (off by default).
- Programs run in a foreground service with a notification, so timers keep working with
  the screen off.

### Scheduled start

The alarm icon in the toolbar starts a mode (with the current timer) or a saved program
at a set time, once or every day. It uses exact alarms and survives reboots. A one-time
start missed while the phone was off is reported, not run late.

### Settings

| Section | What is there |
|---|---|
| General | Mode names; the favourite for the tile and widget. |
| Safety | Auto-stop. |
| Environment | Shake to STOP; STOP when the screen turns off. |
| On-device AI | Download, import or remove a model. |
| Privacy | Discreet notification (on by default: only "Running" and the time, hidden on the lock screen); app lock (fingerprint, face or screen lock; also hides the app in Recents and blocks screenshots). |
| Device | Device ID with a packet preview; **Test commands** (level commands 0x11–0x20, and channel commands for Ch 1, Ch 2 or both). |

### Tile, widget and notification

- **Quick Settings tile**: tap to STOP while something runs, otherwise to start the
  favourite. Starting from the lock screen asks you to unlock first; STOP does not.
- **Widget** (4×1): status with a live countdown, the favourite, and STOP.
- **Notification**: status, a live countdown and a Stop button.

## On-device AI (optional)

Everything works without AI. A local language model adds freer descriptions in
Describe it, model-written scenes in Create, and lets the model run the Guide in Live
control. It runs entirely on the phone (MediaPipe
LLM Inference); your text never leaves the phone.

### Getting a model

**Download in the app**: Settings → On-device AI → **Download a model**:

| Model | Size | Account |
|---|---|---|
| Qwen 2.5 · 0.5B (recommended) | 547 MB | none |
| Qwen 2.5 · 1.5B (smarter, slower, needs ~2 GB free memory) | 1.6 GB | none |
| Gemma 3 · 1B | 555 MB | free Hugging Face account and token |

- Downloads come from Hugging Face (phone-ready `.task` files from the LiteRT community)
  over HTTPS. They run in the background with a progress notification and a Cancel
  button, and resume where they stopped if the connection drops.
- The app warns before using mobile data and checks free space first.
- Files are checked by size and, where Hugging Face publishes one, by SHA-256, then
  test-loaded before use.
- Gemma is licence-gated: sign in on huggingface.co, accept the licence on the model
  page, create a read token and paste it when asked. The token is stored only on the
  phone and sent only to huggingface.co.

**Use a file**: if you already have a MediaPipe `.task` model, pick it with **Use a
file**; the app copies and test-loads it.

### How predictable it is

| Where | Settings | Effect |
|---|---|---|
| Describe it | Low temperature (0.2) | Sticks closely to what you wrote. |
| Describe it → Another version | Temperature 0.9, new random seed | A noticeably different take on the same request. |
| Create | Temperature 0.5 (calm) to 1.3 (wild) from the Variety slider, new random seed, random inspiration words | A different scene every time; the wilder the slider, the less predictable. |
| Guide | Temperature 0.7, new random seed | Natural, varied questions; changes are kept within the guide's safety limits. |

The AI only proposes. Its answer is checked by the same rules as everything else, shown
as a preview, and nothing starts until you tap Start. Scenes are fitted to exactly the
length you picked. If an answer cannot be used, the built-in rules or generator take
over, and the app says so.

## Privacy

- **Network**: the app goes online only to download an AI model, and only when you
  start the download. There are no accounts, ads or analytics.
- **Microphone**: used only by Live control → Sound, only while that screen is open, and
  only for loudness. Nothing is recorded.
- **On the phone**: programs and settings are stored in the app's private storage. The
  AI model is stored in a folder excluded from backups.
- **Discreet notification** and **app lock** keep what is running private (see
  [Settings](#settings)).

## Permissions

| Android | Permission | Why |
|---|---|---|
| 12+ | Nearby devices (`BLUETOOTH_ADVERTISE`) | Required to advertise. Also required for the `connectedDevice` foreground service on 14+. |
| 13+ | Notifications (`POST_NOTIFICATIONS`) | Status notification with its Stop button. Optional. |
| 8–11 | `BLUETOOTH`, `BLUETOOTH_ADMIN` | Granted at install. |
| 12 | `SCHEDULE_EXACT_ALARM` | Scheduled start. Granted by default; can be revoked under "Alarms & reminders". |
| 13+ | `USE_EXACT_ALARM` | Scheduled start. Granted at install. |
| all | Microphone (`RECORD_AUDIO`) | Only for Live control → Sound, asked for when first used. |
| all | `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE_DATA_SYNC` | Only for downloading an AI model when you start it, and for the mobile-data warning. |
| all | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `USE_BIOMETRIC`, `VIBRATE` | Granted at install. |

## Troubleshooting

| Problem | What to try |
|---|---|
| A banner says Bluetooth is off or access is missing | Tap the banner's button. |
| Nothing happens on the device | Check the Device ID in Settings → Device. Keep the phone close to the device. Use **Test commands** to check single commands. |
| It stopped by itself | The status card says why: auto-stop, shake to STOP, or the screen turning off. Change these in Settings. |
| A scheduled start did not run | On Android 12, allow the app under "Alarms & reminders". A one-time start missed while the phone was off is reported, not run late. |
| The AI model fails to load | The phone may be short of memory: close other apps, or use the 0.5B model. The AI needs a 64-bit ARM phone. |
| A model download stopped | Start it again; it resumes where it stopped. Over mobile data, the app asks first. |
| The Guide is slow to answer | The model takes a few seconds per reply on most phones. Less, Pause and More act at once. To use the built-in guide instead, turn off **Let the on-device AI decide** before starting. |
| "App not installed" when updating | A build with a higher version number is installed. Uninstall it first (this removes your settings and programs). |

## Technical reference

### Advertising format

- `BluetoothLeAdvertiser.startAdvertising` (legacy advertising)
- Connectable, `ADVERTISE_MODE_LOW_LATENCY`, `ADVERTISE_TX_POWER_HIGH`, timeout 0
- Manufacturer data, company `0x00FF`, 11-byte payload
- Service UUID `0000ae8f-0000-1000-8000-00805f9b34fb`
- No device name, no TX power level

| Command bytes | Meaning |
|---|---|
| `00` | Stop all (always used by STOP) |
| `01`–`09` | Modes 1–9 on all channels |
| `30`, `31`–`39` | Channel 1 stop, modes 1–9 |
| `40`, `41`–`49` | Channel 2 stop, modes 1–9 |

The payload algorithm is in `core/src/main/kotlin/.../RfPayload.kt` and is checked
against known vectors in `RfPayloadTest`.

### Programs

Everything the app plays is a `ProgramSpec` (in `core`). It is serialisable to JSON with
`ProgramCodec`, which is used for saved programs and for passing programs to the run
service.

| Type (`"type"`) | Fields | Limits |
|---|---|---|
| `timer` | `command`, `runMinutes` (0 = no limit), `pauseMinutes` (0 = stop after the run) | up to 24 h each |
| `live` | `command` (0 = pause) | runs until the next command |
| `custom` | `name`, `steps` (`mode` 0–9, 0 = pause; `seconds`), `repeat` (0 = until STOP) | 50 steps, 1 s–24 h each, repeat up to 99 |
| `ramp` | `name`, `fromMode`, `toMode`, `stepSeconds`, `andBack`, `ending` (`STOP`/`HOLD`/`REPEAT`) | 1 s–1 h per step |
| `random` | `name`, `modes`, `minSeconds`, `maxSeconds`, `totalMinutes` (0 = until STOP) | intervals 1 s–1 h |
| `limited` | `program` (any of the above except `live`), `seconds`, `name` | 1 s–24 h |

Example: a scene set to 20 minutes.

```json
{
  "type": "limited",
  "program": {
    "type": "custom",
    "name": "Pulses",
    "steps": [{ "mode": 8, "seconds": 10 }, { "mode": 0, "seconds": 5 }],
    "repeat": 0
  },
  "seconds": 1200,
  "name": "Pulses · 20 min"
}
```

**How a program runs**: `RunService` expands the program lazily into steps (send a
command for a time, or pause), advertises each step, and waits on a monotonic clock
with a wake lock. A pause sends STOP and lasts at least as long as the STOP packet
(about 3 s). The session limit is checked throughout. For the live wave, the service
records recent level changes and looks up to 80 steps or 10 minutes ahead, then
publishes both with the session state.

### Project layout

```
core/   Pure Kotlin (no Android): packets, commands, device ID, programs and their
        JSON form, program lengths, scenes and the scene generator, the Describe it
        parser, its questions (Clarifier) and AI prompts, the Guide (conversation,
        rules, model prompt and safety limits), the live wave and wave geometry,
        live-control maths (tilt, sound, shake, recording), schedule maths, status text.
        Unit tests live here, and every app build runs them first.
app/
  ble/        LegacyAdvertiser: wraps BluetoothLeAdvertiser
  control/    RemoteController: (device ID, command) → advertising, plus the STOP sequence
              RemoteCommands:   public API (start program / start target / stop / state)
              SessionStore:     current session state (StateFlow)
  service/    RunService: plays programs step by step, enforces the session limit,
              owns the notification
  schedule/   Exact-alarm scheduled start
  surfaces/   Quick Settings tile, home-screen widget
  security/   App lock
  ai/         On-device model (MediaPipe), model downloads, and the assistant
              (Describe it, Create, Guide)
  ui/         Screens, sheets and custom views (wave preview, live wave, level pad)
```

### Bridge API

Everything (UI, tile, widget, scheduled start) goes through `RemoteCommands`. A future
remote bridge can call:

- `RemoteCommands.start(context, program)` with any `ProgramSpec` (or decode its JSON
  with `ProgramCodec`)
- `RemoteCommands.stop(context)`
- `RemoteCommands.state` to observe the session (phase, countdowns, wave, errors)

### Building and testing

Requires JDK 17+ and the Android SDK (platform 35).

```
./gradlew :core:test               # unit tests: packets, programs, scenes, wave (run by every build)
./gradlew assembleDebug            # builds app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest   # Robolectric tests: run engine and screens (not run in CI)
```

The version is `1.0.N`, where N is the GitHub Actions run number. Local builds are
`1.0.1` unless `GITHUB_RUN_NUMBER` is set, for example
`GITHUB_RUN_NUMBER=8 ./gradlew assembleDebug`.

### Releases

The workflow in `.github/workflows/build.yml` runs on every push to `main` (except
changes to Markdown files only) and on manual runs. It runs the core tests, builds the
debug APK, and publishes it as a release named `BLE Remote 1.0.N`.
