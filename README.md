# BLE Remote

Private Android app that sends commands to a receive-only Bluetooth LE device by
broadcasting advertising packets. The device never connects or replies. It only
listens.

- Kotlin, minSdk 26, targetSdk 35
- No internet permission, no accounts, no analytics

## Install on a phone

Every push runs the GitHub Actions workflow, which runs the unit tests, builds a debug
APK and publishes it as a GitHub Release.

1. On the phone, sign in to GitHub and open **Releases** for this repository.
2. Download `ble-remote-1.0.N-debug.apk` from the newest release.
3. Open it and allow installing from your browser if Android asks.

All builds are signed with the same debug key (`keystore/debug.keystore`), so a new
build installs over the old one and keeps your settings.

## Using the app

- **Mode 1–9**: starts advertising that mode's packet continuously.
- **STOP**: advertises the STOP packet for about 3 seconds, then stops advertising.
  It is always available, also from the notification.
- **Run for X minutes**: 0 means no limit.
- **Then pause Y minutes**: 0 means stop for good after the run. More than 0 repeats
  run → STOP → pause until you tap STOP.
- **Settings → Device ID**: 5 bytes of hex, default `77628BA512`. Every packet is
  generated from this ID. The screen shows a preview of the Mode 1 and STOP packets.

The timer runs in a foreground service with a persistent notification, so it keeps
working with the screen off. STOP is sent automatically when the timer ends, when STOP
is tapped (in the app or in the notification), and when the service is destroyed.

### Permissions

| Android | Permission | Why |
|---|---|---|
| 12+ | Nearby devices (`BLUETOOTH_ADVERTISE`) | Required to advertise. Also the prerequisite for the `connectedDevice` foreground service on 14+. |
| 13+ | Notifications (`POST_NOTIFICATIONS`) | Shows the status notification with its Stop action. Optional: the app works without it. |
| 8–11 | `BLUETOOTH`, `BLUETOOTH_ADMIN` | Granted at install. |
| all | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `WAKE_LOCK` | Granted at install. Keep the timer running with the screen off. |

## Advertising format

- `BluetoothLeAdvertiser.startAdvertising` (legacy advertising)
- Connectable, `ADVERTISE_MODE_LOW_LATENCY`, `ADVERTISE_TX_POWER_HIGH`, timeout 0
- Manufacturer data, company `0x00FF`, 11-byte payload
- Service UUID `0000ae8f-0000-1000-8000-00805f9b34fb`
- No device name, no TX power level

Command bytes: `00` stop all, `01`–`09` modes 1–9 on all channels, `30`/`31`–`39`
channel 1 stop/modes, `40`/`41`–`49` channel 2 stop/modes. The app's buttons use
`00`–`09`. The channel commands are available in the command layer.

The payload algorithm is in `core/src/main/kotlin/.../RfPayload.kt` and is checked
against known vectors in `RfPayloadTest`.

## Project layout

```
core/   Pure Kotlin (no Android). Packets, commands, device ID, timer plan, status text.
        Unit tests live here, and every app build runs them first.
app/
  ble/        LegacyAdvertiser: wraps BluetoothLeAdvertiser
  control/    RemoteController: (device ID, command) → advertising, plus the STOP sequence
              RemoteCommands:   public API (start / stop / state) used by the UI
              SessionStore:     current session state (StateFlow)
  service/    RunService: foreground service with the run/pause timer and notification
  ui/         MainActivity, SettingsActivity
```

The UI only talks to `RemoteCommands`. A future remote bridge can call the same
`RemoteCommands.start(context, command, plan)` / `RemoteCommands.stop(context)` and
observe `RemoteCommands.state` without touching the UI.

## Building locally

Requires JDK 17+ and the Android SDK (platform 35).

```
./gradlew :core:test        # packet unit tests
./gradlew assembleDebug     # runs the tests, then builds app/build/outputs/apk/debug/app-debug.apk
```
