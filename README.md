# AirPods Controller for Stock Non-Root Pixel

Native Kotlin + Jetpack Compose **Material 3** (Material You Dynamic Color) Android companion app mirroring **AirPods KDE Controller**.

> **Tested Hardware:** This app has been tested only on a **Pixel 10 Pro** using **AirPods Pro 2**. Other devices and AirPods models have not been verified on physical hardware.

## Features

- **Pixel Material You UI**: Dynamic Color theming from your Pixel wallpaper, adaptive battery cards (Left/Right/Case for earbuds or single Headset card for AirPods Max), Material 3 segmented controls for supported listening modes (`Off`, `ANC`, `Transparency`, `Adaptive`), and Pixel-style switch settings (`Noise Control`, `Adaptive`, and `Conversation Awareness` are automatically hidden on models that don't support them, and active controls require an L2CAP connection).
- **Automatic Model Detection**: Identifies AirPods generation (AirPods 1/2/3/4/4 ANC, AirPods Pro 1/2/3, AirPods Max Lightning/USB-C) from AAP metadata (`04 00 04 00 1D 00`) and BLE Proximity Pairing (`0x07 0x19`) model IDs, persisting detected models per MAC address.
- **Non-Root Classic L2CAP (`0x1001`)**: Uses `HiddenApiBypass` + `BluetoothDevice.createInsecureL2capSocket(0x1001)` for full AAP control on supported stock non-root builds (**Pixel on Android 16 QPR3+ / Android 17+**), with coalesced AAP frame splitting, link-gated reconnection (`BluetoothDevice.isConnected()` + `500 ms` ACL settle delay), handshake ACK verification with watchdog retries, and ear-detection sync to clear stale charging indicators once earbuds leave the case. On older unpatched Android builds where Classic L2CAP `0x1001` is blocked without root, the status pill reports that L2CAP is blocked while BLE battery preview remains active.
- **BLE Battery Fallback (`0x004C` / `0x0719`)**: Scans Apple Proximity Pairing advertisements (`SCAN_MODE_BALANCED`) with RSSI filtering (`>= -75 dBm`) while L2CAP is disconnected.
- **Pixel Quick Settings Tile**: Cycle through the connected model's supported listening modes directly from the Quick Settings shade (`AirPodsTileService`), kept in sync via `TileService.requestListeningState` (or opens the app on non-ANC models / missing permissions).
- **Auto-Pause on Ear Removal**: Dispatches `KEYCODE_MEDIA_PAUSE` / `KEYCODE_MEDIA_PLAY` via `AudioManager` on ear-detection transitions, resetting pending auto-resume when both earbuds return to the case.
- **Low-Battery Alerts & Persistent Status**: Ongoing foreground service notification plus `≤20%` low-battery notifications with hysteresis (Bluetooth control still runs if `POST_NOTIFICATIONS` is declined).

## Build & Run

Open the repository root in **Android Studio** or run with the included Gradle wrapper (`./gradlew`, using JDK 17+ and Android SDK 36):

```bash
./gradlew testDebugUnitTest
./gradlew lintVitalRelease
./gradlew assembleDebug
./gradlew bundleRelease
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -v time -s AirPodsL2cap AirPodsBle AirPodsService
```

To sign release builds locally without committing credentials, create `keystore.properties` in the repository root (gitignored):

```properties
storeFile=release-keystore.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## Google Play Readiness Checklist

- [x] `minSdk = 31`, `compileSdk = 36`, `targetSdk = 36` (meets Google Play API 35+ target requirement).
- [x] Adaptive launcher icon (`mipmap-anydpi-v26/ic_launcher.xml` & `ic_launcher_round.xml`), edge-to-edge UI, and Android 12+ `backup_rules.xml` / `data_extraction_rules.xml`.
- [x] R8 minification & resource shrinking (`isMinifyEnabled = true`, `isShrinkResources = true`) + ProGuard keep rules.
- [x] **Local verification**: `./gradlew testDebugUnitTest` (19 JVM unit tests in `AapProtocolTest`), `lintVitalRelease`, `assembleDebug`, and `bundleRelease` (unsigned) pass with Gradle 9.1.0 + Android SDK 36. Provide `keystore.properties` for a signed Play Store `.aab`.
- [ ] **Google Play Console Policy Audit**:
  - `HiddenApiBypass` / `createInsecureL2capSocket`: Test with StrictMode and Play Console's pre-launch report—Google Play restricts non-SDK interface circumvention on some builds/reviews.
  - `FOREGROUND_SERVICE_CONNECTED_DEVICE` & `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT`: Requires Foreground Service declaration + demo video, Data Safety form, and Privacy Policy URL in Play Console.
