# AirPods Controller for Stock Non-Root Pixel

Native Kotlin + Jetpack Compose **Material 3** (Material You Dynamic Color) Android companion app mirroring **AirPods KDE Controller**.

## Features

- **Pixel Material You UI**: Dynamic Color theming from your Pixel wallpaper, tonal Left/Right/Case battery cards with progress bars, Material 3 segmented controls for `Off`, `ANC`, `Transparency`, and `Adaptive`, and Pixel-style switch settings.
- **Non-Root Classic L2CAP (`0x1001`)**: Uses `HiddenApiBypass` + `BluetoothDevice.createInsecureL2capSocket(0x1001)` for full AAP control on supported stock non-root builds (**Pixel on Android 16 QPR3+ / Android 17+**). On older unpatched Android builds where Classic L2CAP `0x1001` is blocked without root, the status pill reports that L2CAP is blocked while BLE battery preview remains active.
- **BLE Battery Fallback (`0x004C` / `0x0719`)**: Scans Apple Proximity Pairing advertisements with RSSI filtering (`>= -75 dBm`) while L2CAP is disconnected.
- **Pixel Quick Settings Tile**: Cycle listening modes directly from the Quick Settings shade (`AirPodsTileService`).
- **Auto-Pause on Ear Removal**: Dispatches `KEYCODE_MEDIA_PAUSE` / `KEYCODE_MEDIA_PLAY` via `AudioManager` on ear-detection transitions.
- **Low-Battery Alerts & Persistent Status**: Ongoing foreground service notification plus `≤20%` low-battery notifications with hysteresis.

## Build & Run

Open `android/` in **Android Studio** or run with the included Gradle wrapper (`./gradlew`, using JDK 17+ / OpenJDK 25 and Android SDK 36):

```bash
cd android
./gradlew testDebugUnitTest
./gradlew lintVitalRelease
./gradlew assembleDebug
./gradlew bundleRelease
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

To sign release builds locally without committing credentials, create `android/keystore.properties` (gitignored):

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
- [x] **Local verification**: `./gradlew testDebugUnitTest`, `lintVitalRelease`, `assembleDebug`, and `bundleRelease` (unsigned) pass with Gradle 9.1.0 + OpenJDK 25 + Android SDK 36. Provide `android/keystore.properties` for a signed Play Store `.aab`.
- [ ] **Google Play Console Policy Audit**:
  - `HiddenApiBypass` / `createInsecureL2capSocket`: Test with StrictMode and Play Console's pre-launch report—Google Play restricts non-SDK interface circumvention on some builds/reviews.
  - `FOREGROUND_SERVICE_CONNECTED_DEVICE` & `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT`: Requires Foreground Service declaration + demo video, Data Safety form, and Privacy Policy URL in Play Console.
