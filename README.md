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

### Modes tab

- **Mode 1–9**: starts advertising that mode's packet continuously.
- **Run for X minutes**: 0 means no limit.
- **Then pause Y minutes**: 0 means stop for good after the run. More than 0 repeats
  run → STOP → pause until you tap STOP.

### Programs tab

Saved programs, each with a play button. Tap a program to edit or delete it.

- **Custom**: a chain of modes and pauses with times, e.g. Mode 1 for 2 min → Mode 3
  for 1 min → Mode 6 for 30 s. Play once, a set number of times, or loop.
- **Ramp**: steps from one mode to another on a schedule, optionally back down, then
  stops, holds the last mode, or repeats.
- **Random**: switches between the modes you pick at random intervals between a
  shortest and longest time, for a set total or until STOP.

A pause step sends STOP and waits.

### Always

- **STOP**: advertises the STOP packet for about 3 seconds, then stops advertising.
  It is on every screen, in the notification, on the tile and widget, and on the app
  lock screen, and never needs unlocking.
- STOP is also sent automatically when a timer or program ends, when the session limit
  is reached, and when the service is destroyed.
- The timer runs in a foreground service with a persistent notification, so it keeps
  working with the screen off.

### Other screens (menu)

- **Scheduled start**: starts a mode (with the Modes tab timer) or a saved program at a
  set time, once or every day. Uses exact alarms and survives reboots. A one-time start
  missed while the phone was off is reported, not run late.
- **Test commands**:
  - Level commands 0x11–0x20, with a slider. While a level runs, sliding switches level.
  - Channel commands 0x31–0x39 / 0x41–0x49 with Ch 1, Ch 2 and Both buttons, to find
    out whether the device has two separately controlled outputs.
- **Settings**:
  - Device ID (5 bytes hex, default `77628BA512`) with a packet preview.
  - Mode names (shown everywhere instead of "Mode n").
  - Favourite for the tile and widget.
  - **Maximum session**: hard stop after N minutes (default 60, 0 = off), whatever
    the timer or program says. Switching modes or programs does not reset it.
  - **Discreet notification** (default on): only "Running"/"Paused" and the time, no
    mode or program names, and hidden on the lock screen. Also used by the tile and
    widget.
  - **App lock**: fingerprint/face or the phone's screen lock to open the app. Also
    hides the app content in Recents and blocks screenshots.

### Quick Settings tile and widget

- **Tile**: tap to STOP while something runs, otherwise to start the favourite.
  Starting from the lock screen asks to unlock the phone first; STOP does not.
- **Widget** (4×1): status, favourite button and STOP.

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
