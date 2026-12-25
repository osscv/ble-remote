<div align="center">

<img src="docs/icon.svg" width="88" alt="">

# BLE Remote

**A clean Android remote for Bluetooth LE devices.**<br>
Touch it, draw it, talk to it, let an AI run it, or play together from anywhere.<br>
Phone, tablet, TV or any browser. No accounts, no ads, no tracking.

[![Latest release](https://img.shields.io/badge/release-latest-6D45D6?style=flat-square)](https://github.com/osscv/ble-remote/releases/latest)
[![Downloads](https://img.shields.io/badge/download-APK-6D45D6?style=flat-square&logo=android&logoColor=white)](https://github.com/osscv/ble-remote/releases)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#install)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](docs/TECHNICAL.md)
[![AI: on the phone or your own key](https://img.shields.io/badge/AI-on%20device%20%C2%B7%20your%20key-1F8A70?style=flat-square)](docs/GUIDE.md#ai-models)
[![License: all rights reserved](https://img.shields.io/badge/license-all%20rights%20reserved-lightgrey?style=flat-square)](#license)
[![LINUX DO](https://img.shields.io/badge/LINUX-DO-F5B301?style=flat-square)](https://linux.do/)

[Features](#features) · [Install](#install) · [Quick start](#quick-start) · [Guide](docs/GUIDE.md) · [Technical](docs/TECHNICAL.md) · [Own server](server/README.md) · [Privacy](app/src/main/assets/PRIVACY.md) · [Terms](app/src/main/assets/TERMS.md) · [Disclaimer](app/src/main/assets/DISCLAIMER.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screens-dark.png">
  <img src="docs/screens-light.png" alt="Four screens of the app">
</picture>

</div>

> [!IMPORTANT]
> A hobby project, made for fun and to learn how Bluetooth Low Energy works. Not commercial, and not
> made to get around anything. For adults, with consent, and within the law and rules where you are.
> By downloading or using it you agree to the [terms](app/src/main/assets/TERMS.md) and the
> [disclaimer](app/src/main/assets/DISCLAIMER.md): you are in control and responsible, not the developers.

## Features

**Play**

| | |
|---|---|
| 🎛️ **Nine modes** | One tap to start, one to switch, and **STOP** on every screen. Your own names and timers. |
| ⏯️ **Player** | Softer, pause, stronger, more time or a slow wind-down, with the wave as it plays. |
| ⭐ **Favourites** | Star a mode, scene or program and it waits on Home. |
| ✍️ **Live control** | Slide, draw, tilt, follow sound or your steps, or use voice keywords. |
| 🌊 **Programs** | 19 scenes, endless new ones, sequences, ramps, and waves you draw yourself. |
| 🎬 **Video and music** | The sound of a file becomes levels that play in sync. |
| 🎡 **Spin wheel** | Lets chance choose what, how strong and how long. Build your own wheels. |
| 🧭 **Autopilot** | Six styles that play by themselves. One of them learns what you like. |
| 🎮 **No device?** | Use the phone's own vibration, or three small games. |

**AI, if you want it**

| | |
|---|---|
| 💬 **Assistant** | Say or type what you want. Many chats, continue any of them. |
| 🤖 **Guide** | Asks how you feel, listens, notices nods and smiles, gives tasks, and adjusts. |
| 🎭 **Characters** | Give it a name and a manner, your own rules, and skills it can learn from a file. |
| 🧠 **Memory** | Remembers likes and habits. You see and change all of it. |
| 🔌 **Your choice of model** | On the phone, on your own computer, or a service with your own key. Shows tokens and speed. |

**Together**

| | |
|---|---|
| 📶 **Same Wi-Fi** | Others scan a code, enter a PIN and take over in their browser. |
| 🌍 **From anywhere** | Through [your own small server](server/README.md), locked end to end. With chat and video calls. |
| 🔁 **One way or in sync** | They control you, or both devices play the same. |
| 🙋 **Turns** | Several people or AI characters in a line, with names and the time left. |
| 🛠️ **Another AI** | Assistants that speak MCP can play too, within your limits. |

**Plan and look back**

| | |
|---|---|
| ⏰ **Automatic** | Alarms, a planner that knows when you are busy, or start on noise or walking. |
| 📊 **Reports** | Training log, streaks, week, month and year, and report cards to share. |
| 🗺️ **Map** | Where it was used, walks with distance, home and work, on real streets from [OpenStreetMap](https://www.openstreetmap.org/about). Remembering places is off until you want it. |
| 🏷️ **Places and ways** | Tells home, work, a café, a mall or a park apart by itself, names your usual ways, sees walk, run and ride, and learns from every correction. How much was indoors, outdoors or on the way, when, and where it felt best. |
| 🔎 **Find anything** | One search for every function, setting, scene and program, and for sessions by words, device, place, time, level or feeling. |

**Safe and private**

| | |
|---|---|
| 🛑 **Auto-prevent** | Stops for calls, meetings or unplugged headphones, and does not start during them. |
| 🚨 **Emergency off** | Hold STOP: everything ends, everyone is out, and the app closes. |
| 🕶️ **Discreet** | Leaves the recent apps, with another icon and name if you like. |
| 📤 **Your data** | Export, sync between your devices, or delete by day, month or all. |

<div align="center">
<img src="docs/more.png" alt="More screens of the app">
<img src="docs/wide.png" alt="The app on a TV, and the control page in a browser on a PC">
</div>

## Install

You need Android 8.0 or newer.

| Device | What to install |
|---|---|
| Phone or tablet | `ble-remote-…-debug.apk` |
| Android TV, TV box | `ble-remote-…-tv-debug.apk` (some boxes need the phone one) |
| Android emulator on a PC, x86 Chromebook | `ble-remote-…-pc-debug.apk` |
| Windows, Mac, Linux, iPhone, iPad | Nothing: turn on **Play together** on the phone and open its address in a browser |

> [!TIP]
> TVs and emulators often cannot reach the device themselves. There, choose **Control another
> phone** and use them as the big remote. [More about other devices](docs/GUIDE.md#tv-tablet-and-pc)

1. On the phone, sign in to GitHub and open [**Releases**](https://github.com/osscv/ble-remote/releases).
2. Download the newest file for your device and open it. Allow installing from your
   browser if Android asks.

New builds install over old ones and keep your settings, **except from 1.0.8 or older**:
the app's internal name changed, so 1.0.9 installs as a separate app. Uninstall the old one.

Every change to the app makes a new release there by itself. You can also [build it yourself](#build).

> [!NOTE]
> Checked with automatic tests and previews of every screen. Connectable devices and TVs have not been
> tried on real hardware yet, so [tell us](https://github.com/osscv/ble-remote/issues) what does not work.

## Quick start

1. Open the app, read the terms, and allow **Nearby devices**, plus notifications if you want a Stop button there.
2. Tap the device card at the top and pick your kind of device:
   - **Broadcast**: check the device ID, then tap **Check now** to see whether it responds.
   - **Connectable**: tap **Search for devices** and choose yours.
   - **This phone**: nothing to set up.
3. Tap **Mode 1**. Tap **STOP** to end.

**First steps** on Home leads you through this and disappears when you are done. Later, the magnifier at the top finds everything else.

Everything else is in the [**Guide**](docs/GUIDE.md).

## Safety

- **STOP is final.** Afterwards nothing that was still sending (a sensor, the AI, a guest, the next in
  line) can start it again. Only a person can.
- Modes stop after **15 minutes** unless you choose otherwise, and every session has an
  **auto-stop** (1 hour by default).
- STOP is on every screen, in the notification, on the tile and the widget, and on the lock
  screen of the app. You can also shake the phone, or set the volume key or turning it face down.
- Your highest level always counts, for the AI and for other people too.

> [!WARNING]
> The app is a help, not a safety device. A broadcast device never answers, so the app cannot
> confirm that it stopped. Keep the device's own switch within reach.

## Privacy

Everything stays on your phone unless you send it somewhere: no account, no tracking, and no server
of ours. The street map and the data that recognises places come from OpenStreetMap, which sees the area
but not your spots. You can switch both off.
What goes where, in plain words: [**Privacy policy**](app/src/main/assets/PRIVACY.md).
What the app cannot promise: [**Disclaimer**](app/src/main/assets/DISCLAIMER.md) · [**Terms of use**](app/src/main/assets/TERMS.md).

## Build

```
./gradlew :core:test                # 352 unit tests, run before every release
./gradlew :app:testDebugUnitTest    # tests of the service and the screens, on a simulated phone
./gradlew assembleDebug             # one APK per processor in app/build/outputs/apk/debug/
node --test server/*.test.mjs       # tests of the server and the MCP bridge
```

JDK 17 or newer and the Android SDK (platform 35). How it works inside:
[**Technical reference**](docs/TECHNICAL.md).

## License

No licence has been chosen, so all rights are reserved. Map pictures and data: ©
[OpenStreetMap contributors](https://www.openstreetmap.org/copyright). Other parts and their licences:
[Technical reference](docs/TECHNICAL.md#third-party-parts).
