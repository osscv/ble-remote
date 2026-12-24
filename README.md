<div align="center">

<img src="docs/icon.svg" width="88" alt="">

# BLE Remote

**A clean Android remote for Bluetooth LE devices.**<br>
Touch it, draw it, talk to it, or let an AI run it.<br>
On your phone, tablet, TV or any browser. No accounts, no ads, no tracking.

[![Latest release](https://img.shields.io/badge/release-latest-6D45D6?style=flat-square)](https://github.com/osscv/ble-remote/releases/latest)
[![Downloads](https://img.shields.io/badge/download-APK-6D45D6?style=flat-square&logo=android&logoColor=white)](https://github.com/osscv/ble-remote/releases)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#install)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](docs/TECHNICAL.md)
[![AI: on the phone or your own key](https://img.shields.io/badge/AI-on%20device%20%C2%B7%20your%20key-1F8A70?style=flat-square)](docs/GUIDE.md#ai)
[![License: all rights reserved](https://img.shields.io/badge/license-all%20rights%20reserved-lightgrey?style=flat-square)](#license)
[![LINUX DO](https://img.shields.io/badge/LINUX-DO-F5B301?style=flat-square)](https://linux.do/)

[Features](#features) · [Install](#install) · [Quick start](#quick-start) · [Guide](docs/GUIDE.md) · [Technical](docs/TECHNICAL.md) · [Privacy](#privacy)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screens-dark.png">
  <img src="docs/screens-light.png" alt="Four screens of the app">
</picture>

</div>

## Features

| | |
|---|---|
| 🎛️ **Nine modes** | One tap to start, one to switch. Rename them, set a timer, and **STOP** on every screen. |
| ✍️ **Live control** | Slide, **draw a line** that plays on repeat, tilt, follow sound or your steps, or use **voice keywords**, including your own. |
| 🤖 **AI guide** | Asks how it is going, listens, notices nods and smiles through the camera, gives tasks and adjusts. |
| 💬 **Assistant** | Say what you want: build or change a program, set an alarm, rename a mode, sum up your week. |
| 🎬 **Video and music** | Choose a file; its sound becomes levels that play in sync. |
| 🌊 **Scenes and programs** | 19 scenes, endless new ones, and your own sequences, ramps and random mixes. |
| ⏰ **Automatic** | Several **alarms**, each with its own days, program and gentle start. Or start on **noise** or **walking**. |
| 📶 **Wi-Fi control** | Someone on the same Wi-Fi scans a QR code, enters a PIN and takes over in their browser. |
| 📺 **Every screen** | A wide layout for tablets and **Android TV**, a browser page for **Windows, Mac and iPhone**, and keys for keyboards and TV remotes. |
| 📊 **Activity** | Rings, a calendar, your streak and goal. Kept on the phone only. |
| 📝 **Training log** | How was it? Add a feeling, your own labels and a note, then filter by them. |
| 🎨 **Looks** | Violet, Ink or your wallpaper's colours, light and dark. |
| 🎮 **No device?** | Play on the phone's own vibration, or try three small games. |
| 🔌 **Two kinds of device** | Broadcast devices, and 26 families of connectable ones with live connection and battery status. |
| 📤 **Share** | Programs, mode names or a full backup, as a file or a short code. |

<div align="center">
<img src="docs/more.png" alt="Scenes, voice keywords, an alarm and Wi-Fi control">
<img src="docs/wide.png" alt="The app on a TV, and the control page in a browser on a PC">
</div>

## Install

You need Android 8.0 or newer.

| Device | What to install |
|---|---|
| Phone or tablet | `ble-remote-…-debug.apk` |
| Android TV, TV box | `ble-remote-…-tv-debug.apk` (some boxes need the phone one) |
| Android emulator on a PC, x86 Chromebook | `ble-remote-…-pc-debug.apk` |
| Windows, Mac, Linux, iPhone, iPad | Nothing: turn on **Wi-Fi control** on the phone and open its address in a browser |

> [!TIP]
> TVs and emulators often cannot reach the device themselves. There, choose **Control another
> phone** and use them as the big remote. [More about other devices](docs/GUIDE.md#tv-tablet-and-pc)

1. On the phone, sign in to GitHub and open [**Releases**](https://github.com/osscv/ble-remote/releases).
2. Download the newest file for your device and open it. Allow installing from your
   browser if Android asks.

New builds install over old ones and keep your settings, **except from 1.0.8 or older**:
the app's internal name changed, so 1.0.9 installs as a separate app. Uninstall the old one.

> [!NOTE]
> The releases page is filled by GitHub Actions on every push to `main`. If it is empty,
> build the app yourself: `./gradlew assembleDebug`.

## Quick start

1. Open the app and allow **Nearby devices**, and notifications if you want a Stop button there.
2. Tap the device card at the top and pick your kind of device:
   - **Broadcast**: check the device ID, then tap **Check now** to see whether it responds.
   - **Connectable**: tap **Search for devices** and choose yours.
   - **This phone**: nothing to set up.
3. Tap **Mode 1**. Tap **STOP** to end.

Everything else is in the [**Guide**](docs/GUIDE.md).

## Safety

- **STOP is final.** After STOP, or when a session ends by itself, nothing that was still
  sending (a sensor, the guide, a guest) can start it again. Only a person can.
- Modes stop after **15 minutes** unless you choose otherwise, and every session has an
  **auto-stop** (1 hour by default).
- STOP is on every screen, in the notification, on the tile and the widget, and on the lock
  screen of the app. You can also shake the phone.
- A broadcast device never answers, so the app cannot confirm that it stopped. Keep the
  device within reach.

## Privacy

| What | Where it goes |
|---|---|
| Programs, activity, notes, settings | Stay on the phone. |
| Camera (AI guide) | Read on the phone, never saved or sent. |
| Microphone | Loudness is measured on the phone. Speech uses the phone's own recogniser, on the device where the phone supports it; otherwise its speech service may go online, and the app says so. |
| On-device AI | Stays on the phone. Going online is only needed to download the model. |
| Your own AI key | What you write, and a short description in words of what the guide notices, go to the service **you** choose. The key is encrypted on the phone. |
| Wi-Fi control | Stays in your network, off until you switch it on. While on, the phone announces its model name there so the app on a TV finds it. Nothing is encrypted, so use a Wi-Fi you trust. |

## Build

```
./gradlew :core:test        # unit tests, also run by every build
./gradlew assembleDebug     # one APK per processor in app/build/outputs/apk/debug/
```

JDK 17 or newer and the Android SDK (platform 35). How it works inside:
[**Technical reference**](docs/TECHNICAL.md).

## License

No licence has been chosen, so all rights are reserved.
