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
with a wake lock. `ProgramPlayer` (in `core`) holds where it is, so level, pause and length can change on the way. A pause sends STOP and lasts at least as long as the STOP packet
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
| `update(program, id)` | Whatever keeps sending: sensors, drawing, video, the guide, autopilot, guests |
| `tune(…)` | Softer, stronger, pause, more time, wind down: changes what is playing without starting it anew. Refused once it was stopped |
| `stop()` | Anyone, any time. From the person at the phone it also puts everyone who joined on hold |
| `end(id)` | A game, the guide or autopilot that is over; puts nobody on hold |
| `state` | Observing the session |

`SessionGate` makes STOP final: `update` is refused once session `id` was stopped, ended by
auto-stop or replaced. A start carries its id too, so one that was still on its way when STOP was
pressed is dropped. If Bluetooth is off when STOP is sent, the app owes it and sends it as soon
as Bluetooth is back. While a session is open its device is remembered in `Prefs.openDevice`; if the
app is ended in the middle, STOP is sent when it runs again.

- The phone stays awake while something plays, so shaking, calls, the time limit and guests' STOP work with the screen off.
- The time limit goes on when turns change or a guest stops and starts again within a minute. When it is reached, everyone is on hold.
- Turns, alarms and other AIs never replace what the person started themselves.

## Interruptions

`Guard` (in `core`) decides what an interruption means, `GuardWatch` (in `app`) notices it while something plays. Calls are
recognised by the audio mode, so no phone permission is needed. Automatic starts and guests ask `Guard` first; during a call or a
calendar event they are refused. After *Emergency off* nothing starts by itself until `quietUntil`.

## Playing together

```
browser page ─┐                       ┌─ LanServer (http, port 8787) ─┐
app (Joined) ─┼─ same Wi-Fi ──────────┤                               ├─ HostApi ─ PartyRun ─ RemoteCommands
AI (MCP) ─────┘                       └─ RelayHost (own server) ──────┘
                 from anywhere: server/relay.mjs
```

- `HostApi` answers the same requests whichever way they come: join with the PIN, state, play, level, stop, chat, turns, call set-up.
- `PartyRun` holds the rules between people: who may control, the line, chat and questions. It has no Android in it and is tested on its own.
- Guests get a random token after entering the PIN. Requests from other origins are refused.
- On the same Wi-Fi it is plain `http`. `NearbyHost` announces the phone as `_bleremote._tcp` over mDNS, with its model name only.

**From anywhere.** The link is `https://server/#<key>`. The key is 32 random bytes and never reaches the server.

| What | How |
|---|---|
| Room | First 16 bytes of `SHA-256("room\|" + key)`, base64url |
| Message | base64url of a 12-byte nonce and AES-256-GCM |
| Bound to a question | `ask\|room` as additional data; counter and client inside |
| Bound to an answer | `reply\|room\|client\|counter` as additional data |
| Only now | Every answer holds a random word that changes each minute; a request has to bring the last or the current one. With another one nothing happens, and the answer (428) holds the right word |

So the server can delay or drop messages, but not read, change, repeat or swap them. The PIN is checked on the phone: five wrong
ones make a new PIN and pause joining, one minute at first and up to an hour. Someone who was removed needs the new PIN too.

**Calls** are WebRTC between two browsers, or the app's own page in a WebView. Only the set-up goes through `HostApi`.

**MCP.** `McpServer` answers at `/mcp` with a bearer key. It speaks the stateless version 2026-07-28 and the older ones that begin with
`initialize`. Its tools go through `PartyRun` like a guest, with their own highest level and longest time, whatever it keeps sending. After a guest's STOP
or at the end of its time it needs a new yes. `server/mcp-bridge.mjs` connects
AI programs that start local servers, over Wi-Fi or through the link.

## AI

- `Brain` picks the engine: a model on the phone (LiteRT-LM or MediaPipe), a computer in the network, or a service with the person's key.
- Every answer is parsed into a `ProgramSpec`, a guide step or an action, and checked in `core`. What does not parse is not used.
- Rules with numbers (level, minutes, ask first) are applied to the result, not only written into the prompt.
- `AiUsage` counts tokens and time per answer. Engines that do not report tokens are estimated from the text length and marked so.

## Map

`MapCamera` and `Mercator` (in `core`) work out what is where, `TileCache` loads and keeps the street pictures, `StreetTiles` and `MapView`
(in `app`) draw them. There is no map library.

- Spots, places and walks are drawn on the phone. The server only gets `/{z}/{x}/{y}.png` requests.
- As the [tile usage policy](https://operations.osmfoundation.org/policies/tiles/) asks: only tiles in view are loaded, nothing ahead or for offline
  use; the app names itself (`BLE-Remote/<version> (Android)`); tiles are kept as long as `Cache-Control` says, otherwise a week, and then
  asked for again with `If-None-Match`; the credit is always on the map.
- At most 60 MB in the cache folder, removed together with "Forget all locations".
- Another server needs an address with `{z}`, `{x}` and `{y}`, over https unless it is in the own network. If many people use the app, please
  switch to one that is meant for that: the public server is run on donations.
- In dark mode the pictures are recoloured on the phone.

### Places and ways

All of it is in `core` and works without the internet once the map data is there.

- `PlaceFinder` (in `app`) loads vector tiles of zoom level 14 in the Shortbread schema from `vector.openstreetmap.org`, under its
  [usage policy](https://operations.osmfoundation.org/policies/vector/): only for areas with sessions in them, at most 12 at a time, kept for two
  weeks. The request names a whole tile; which point in it matters stays on the phone.
- `VectorTile` reads them with fixed limits and refuses broken data. `PlaceMap.around` gives each `PlaceKind` a weight by distance and area.
- At the start of a session the exact position is looked up once. Only the kind and "in a building or not" are kept, with the spot rounded to 100 m.
- `PlaceLearner` weighs three things: what the map shows, at what times of the week the sessions were, and the person's answers. Answers change
  both how far the map is trusted and which times are usual for a kind. Below 45 % it says that it does not know.
- `Way.same` compares ways point by point at equal distances, in both directions, so the same way is found again although no two recordings match.
- `WhereBook` puts it together, `WhereStats` turns it into numbers. Answers are `SpotLabel` and `WayLabel`; they count as locations, so they are
  never synced and go with "Forget all locations".

## Data

- Records, chats, memory, programs, characters, skills, rules, places and devices are one `UserData`. `UserData.merge` brings two devices
  together: the newer version wins, deleted things stay deleted, the order does not matter.
- Backups and the sync file are JSON, with a password AES-256-GCM. `UserData.synced` never takes over or gives away locations.
- Secrets are in `SecretStore`, encrypted with a key from the Android key store. Android's backup is switched off.

## Screens

- `layout-w720dp` holds the wide main screen; `SheetLayout` limits the content's width everywhere else.
- `Platform.kt` says what the device has (TV, Bluetooth, touch, movement); screens offer only that.
- `FocusRing` draws one focus indicator for all screens when a remote or keyboard is used.
- Keys are handled in `BaseActivity.dispatchKeyEvent`.
- `Finder` lists every screen and setting for the search, `Lookup` (in `core`) ranks them; tests check that every result leads somewhere.
- `Favourites` (in `core`) are the starred modes, scenes and programs; they sync with the rest.

## Languages

- English is the source. Texts of the screens are in `values` and `values-zh-rCN`; texts made in `core` go through
  `tr("…")`, with the translations in `core/src/main/resources/lang/zh.txt`. A test fails when one is missing.
- `Hears` (in `core`) turns Chinese that is typed or spoken into the words the parsers know, using `lang/hear-zh.txt`.
  Stop words, limits and refusals ("never above 5", "not stronger") have their own tests in both languages.
- Prompts for the AI stay in English and end with the language to answer in.
- `AppLanguage` keeps the choice: with the phone from Android 13 on, in the app's settings before that.
- The browser page picks its language from the browser; its words are in `lan/words.js`.

## Project layout

```
core/     Pure Kotlin, no Android, with the unit tests: packets, programs, drivers, session gate, guide,
          autopilot, assistant, prompts, records and reports, planner, sharing, playing together, MCP
app/
  ble/        Advertising, and connections to connectable devices
  control/    RemoteCommands, SessionStore, several points, autopilot, the situation (call, place, time)
  service/    RunService: plays programs, enforces auto-stop, owns the notification; GuardWatch
  schedule/   Alarms and plans
  sense/      Microphone, speech, camera, location, files, phone vibration
  share/      Playing together: as the host (SharedSession) and as the one who joins (Joined)
  ai/         Models on the phone, services, downloads, the assistant
  data/       Settings, records and other data, sync, secrets
  surfaces/   Tile, widget, icon and name
  security/   App lock
  ui/         Screens
server/   Relay for playing from anywhere and the MCP bridge. Node.js, no dependencies.
```

## Building and testing

```
./gradlew :core:test               # unit tests (run by every build)
./gradlew assembleDebug            # one APK per processor in app/build/outputs/apk/debug/
node --test server/*.test.mjs     # the server and the MCP bridge
./gradlew :app:testDebugUnitTest   # Robolectric tests: run service and screens
```

The version is `1.0.N`, where N is the GitHub Actions run number. For local builds, set
`GITHUB_RUN_NUMBER`. All builds are signed with `keystore/debug.keystore`, so they install over
each other.

## Releases

`.github/workflows/build.yml` runs on every push to `main` (except when only Markdown changed) and
by hand. It runs the unit tests, builds the APKs and publishes them as a release. A second job, `app-tests`, runs the Robolectric tests next to it;
it does not hold up the release.

| File | Processor |
|---|---|
| `ble-remote-…-debug.apk` | arm64-v8a (phones, tablets, some TVs) |
| `ble-remote-…-tv-debug.apk` | armeabi-v7a (most TVs) |
| `ble-remote-…-pc-debug.apk` | x86_64 (emulators, some Chromebooks) |

## Third-party parts

MediaPipe and LiteRT-LM (on-device models, face landmarks), including Google's `face_landmarker.task` model,
CameraX, Material Components and ZXing (QR codes), all under the Apache License 2.0. The typeface is
Plus Jakarta Sans, under the SIL Open Font License 1.1 (`app/src/main/assets/licenses/`), changed for this app: slightly wider
word spaces, and line metrics that centre the text. Map pictures and data are © OpenStreetMap contributors, under the
[Open Database License](https://www.openstreetmap.org/copyright).
