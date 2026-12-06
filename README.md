# AirPods Controller for Pixel

A clean Material You companion app for using Apple AirPods on a stock (non-rooted) Google Pixel.

> **Compatibility & Tested Hardware:** Full Noise Control and ear-detection features require a Pixel running **Android 16 QPR3 or newer** (older Android versions may only show basic battery estimates). Verified on **Pixel 10 Pro** with **AirPods Pro 2**; other Pixel and AirPods models have not been tested on physical hardware.

## Features

- **Battery Monitoring**: View live battery levels and charging status for Left, Right, and Case (or Headset on AirPods Max), with an ongoing status notification and optional alerts at 20% or below.
- **Noise Control**: Switch between **Off**, **ANC**, **Transparency**, and **Adaptive**, and toggle **Conversation Awareness** on supported AirPods.
- **Quick Settings Tile**: Add the **AirPods ANC** tile to your Quick Settings shade to switch listening modes from anywhere.
- **Auto-Pause**: Automatically pauses media when you remove an earbud and resumes when you put it back in.
- **Automatic Model Detection**: Recognizes your AirPods model and hides controls your earbuds don't support.
- **Material You UI**: Adapts to your Pixel's wallpaper colors in both light and dark modes.

## Supported Models

- AirPods (1st, 2nd, 3rd, and 4th gen, including AirPods 4 with ANC)
- AirPods Pro (1st, 2nd, and 3rd gen)
- AirPods Max (Lightning and USB-C)

## Setup

1. Pair your AirPods in Android's Bluetooth settings.
2. Install and open **AirPods Controller**.
3. Grant **Nearby Devices** permission when prompted (and **Notifications** if you want the status bar indicator and low-battery alerts).
4. Select your AirPods from the dropdown.
5. *(Optional)* Edit your Pixel Quick Settings panel to add the **AirPods ANC** tile.

## Build from Source

Requires JDK 17+ and Android SDK 36:

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
