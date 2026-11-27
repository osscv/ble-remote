# BLE Remote

Private Android app that sends commands to a receive-only Bluetooth LE device by
broadcasting advertising packets. The device never connects or replies. It only
listens.

- Kotlin, minSdk 26, targetSdk 35
- No internet permission, no accounts, no analytics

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

- **Status card** (always visible at the top): what is running, a large countdown, a
  progress line for the current step and the time until auto-stop. Its colour shows the
  state: running, paused or stopping. If Bluetooth is off or the app lacks Bluetooth
  access, a banner says so, with a button that fixes it.
- **Modes**: tap a mode to start it, tap another to switch. The running mode is filled
  in. Long-press a mode to rename it.
- **Timer button** (next to "Modes"): opens a sheet with chips for how long a mode runs
  (no limit, 5–60 min or custom) and what happens next (stop, or pause and repeat).
  A mode that is already running switches to the new timer at once.
- **Programs**: saved programs with a preview of their shape and a play button. Tap a
  card to edit it, **New** to create one. The running program is outlined.
- **STOP** (always at the bottom): advertises the STOP packet for about 3 seconds, then
  stops advertising.
- Toolbar: **alarm** icon for the scheduled start, **gear** for Settings.
- A short "How it works" card is shown until you dismiss it.

### Programs

**New** asks which kind to create:

- **Sequence**: modes and pauses in a row, each with its own time, e.g. Mode 1 for
  2 min → Mode 3 for 1 min → Mode 6 for 30 s. Tap a step to change its mode or time; the
  ⋮ menu moves, duplicates or deletes it. Play once, 2×, 3×, 5×, any number, or until STOP.
- **Ramp**: a range slider picks the modes, then direction (up, down, up & down), time
  per step and what happens at the end (stop, keep the last mode, repeat).
- **Random**: pick the modes, the shortest and longest time between changes, and the
  length (or until STOP).

The editor shows a live preview of the program and needs no typing apart from the name.
A pause step sends STOP and waits.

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
  - Privacy: **discreet notification** (default on; shows only "Running" and the time,
    hidden on the lock screen) and **app lock** (fingerprint, face or screen lock; also
    hides the app in Recents).
  - Device: Device ID (default `77628BA512`) with a packet preview, and **Test
    commands** (level commands 0x11–0x20 and Ch 1 / Ch 2 / Both channel commands).

### Quick Settings tile and widget

- **Tile**: tap to STOP while something runs, otherwise to start the favourite.
  Starting from the lock screen asks to unlock the phone first; STOP does not.
- **Widget** (4×1): status with a live countdown, favourite button and STOP.

### Permissions

| Android | Permission | Why |
|---|---|---|
| 12+ | Nearby devices (`BLUETOOTH_ADVERTISE`) | Required to advertise. Also the prerequisite for the `connectedDevice` foreground service on 14+. |
| 13+ | Notifications (`POST_NOTIFICATIONS`) | Status notification with its Stop action. Optional. |
| 8–11 | `BLUETOOTH`, `BLUETOOTH_ADMIN` | Granted at install. |
| 12 | `SCHEDULE_EXACT_ALARM` | Scheduled start. Granted by default, can be revoked under "Alarms & reminders". |
| 13+ | `USE_EXACT_ALARM` | Scheduled start. Granted at install. |
| all | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `USE_BIOMETRIC` | Granted at install. |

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
        custom, ramp, random) and their JSON form, schedule maths, status text.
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
