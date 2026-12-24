# Technical reference

[← Back to the README](../README.md)

## Broadcast devices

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

The payload algorithm is in `core/…/RfPayload.kt` and is checked
against known vectors in `RfPayloadTest`.

## Programs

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

## Connectable devices

`LinkedDrivers` (in `core`) describes 26 families: the service, how a level is written and how it
stops. `LinkedDevice` (in `app`) scans, connects, writes and reconnects.

- Only families with a documented way to stop are included.
- Names are stored as short hashes, so the source lists no products. To add one, hash its exact
  advertised name with `LinkedDrivers.hash`.
- Levels 1–9 are spread over the device's own range.
- The drivers follow public protocol documentation and **have not been tested on real hardware**.

## Sessions and STOP

Everything goes through `RemoteCommands`:

| Call | Who uses it |
|---|---|
| `open(program)` → session id, or `start(…)` | A person tapped or said something, or an alarm went off |
| `update(program, id)` | Whatever keeps sending: sensors, drawing, video, the guide, guests |
| `stop()` | Anyone, any time |
| `state` | Observing the session |

`SessionGate` makes STOP final: `update` is refused once session `id` was stopped, ended by
auto-stop or replaced. If Bluetooth is off when STOP is sent, the app owes it and sends it as soon
as Bluetooth is back.

## Wi-Fi control

A small HTTP server (`LanServer`, port 8787) that runs only while switched on. It serves one
self-contained page and a JSON API. Each guest gets a random token after entering the PIN; requests
from other origins are refused. It is plain `http`, so use it only on a network you trust.

`LanClient` is the other side, used by **Control another phone**. It accepts only private IPv4
addresses. `NearbyHost` and `NearbySearch` announce and find phones as `_bleremote._tcp` over mDNS;
the announcement carries only the phone's model name and exists only while Wi-Fi control is on.

## Screens

- `layout-w720dp` holds the wide main screen; `SheetLayout` limits the content's width everywhere else.
- `Platform.kt` says what the device has (TV, Bluetooth, touch, movement); screens offer only that.
- `FocusRing` draws one focus indicator for all screens when a remote or keyboard is used.
- Keys are handled in `BaseActivity.dispatchKeyEvent`.

## Project layout

```
core/   Pure Kotlin, no Android, with the unit tests:
        packets, programs, scenes, drivers, session gate, guide, assistant, voice commands,
        alarms, records, sharing, Wi-Fi server, sound-to-level mapping, games
app/
  ble/        Advertising, and connections to connectable devices
  control/    RemoteCommands, RemoteController, SessionStore
  service/    RunService: plays programs, enforces auto-stop, owns the notification
  schedule/   Alarms
  sense/      Microphone, speech, camera, files, phone vibration
  share/      Wi-Fi control
  ai/         On-device model, own-key services, model downloads
  data/       Settings, programs, activity, encrypted key
  surfaces/   Tile and widget
  security/   App lock
  ui/         Screens
```

## Building and testing

```
./gradlew :core:test               # unit tests (run by every build)
./gradlew assembleDebug            # one APK per processor in app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest   # Robolectric tests: run service and screens (not run in CI)
```

The version is `1.0.N`, where N is the GitHub Actions run number. For local builds, set
`GITHUB_RUN_NUMBER`. All builds are signed with `keystore/debug.keystore`, so they install over
each other.

## Releases

`.github/workflows/build.yml` runs on every push to `main` (except when only Markdown changed) and
by hand. It runs the unit tests, builds the APKs and publishes them as a release.

| File | Processor |
|---|---|
| `ble-remote-…-debug.apk` | arm64-v8a (phones, tablets, some TVs) |
| `ble-remote-…-tv-debug.apk` | armeabi-v7a (most TVs) |
| `ble-remote-…-pc-debug.apk` | x86_64 (emulators, some Chromebooks) |

## Third-party parts

MediaPipe (on-device models and face landmarks), including Google's `face_landmarker.task` model,
CameraX, Material Components and ZXing (QR codes), all under the Apache License 2.0. The typeface is
Plus Jakarta Sans, under the SIL Open Font License 1.1 (`app/src/main/assets/licenses/`).
