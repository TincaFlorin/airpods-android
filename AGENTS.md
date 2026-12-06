# AGENTS.md

Guidance for coding agents working in `airpods-android`.

## Overview

Single-module (`:app`) Android application written in Kotlin + Jetpack Compose (Material 3) that monitors AirPods battery levels and controls Apple Accessory Protocol (AAP) features (listening modes, Conversation Awareness, ear detection auto-pause) on stock non-root Pixel devices, with a passive BLE Proximity Pairing fallback.

- **Package**: `io.github.tincaflorin.airpods`
- **SDK**: `minSdk = 31`, `compileSdk = 36`, `targetSdk = 36`, JVM target `17`
- **Gradle**: Gradle wrapper (`./gradlew`, Gradle 9.1.0), AGP `8.13.2`, Kotlin `2.1.21`
- **Tested Hardware**: Tested only on **Pixel 10 Pro** using **AirPods Pro 2** (other devices and AirPods models are unverified on hardware).

## Build, Test, and Lint Commands

Run from the repository root. Set `ANDROID_HOME` if `local.properties` is not present (e.g. `/home/tinca/Android/Sdk`):

```bash
./gradlew testDebugUnitTest
./gradlew lintVitalRelease
./gradlew assembleDebug
./gradlew bundleRelease
adb logcat -v time -s AirPodsL2cap AirPodsBle AirPodsService
```

- Release builds enable R8 minification and resource shrinking (`app/proguard-rules.pro`). Do not commit `keystore.properties`, `*.jks`, or `local.properties`.

## Architecture & Key Files

- `app/src/main/java/io/github/tincaflorin/airpods/protocol/AapProtocol.kt`
  - Pure-Kotlin AAP (L2CAP PSM `0x1001`) and Apple BLE Proximity Pairing (`0x004C` / `0x0719`) constants, packet builders, model detection (`AirPodsModel`, `parseAapMetadataModel`, `parseBleModel`), and parsers.
  - **Keep `AapProtocol.kt` free of Android framework imports** so all protocol logic stays JVM unit-testable in `app/src/test/java/io/github/tincaflorin/airpods/AapProtocolTest.kt`.
  - Coalesced L2CAP reads must be split via `splitAapPackets` before dispatching individual frames; `parseAapBattery` ignores `count == 0`/empty payloads, supports `POD_HEADSET = 1`, and `EAR_DISCONNECTED = 3` represents buds sealed in a closed case.
- `app/src/main/java/io/github/tincaflorin/airpods/bluetooth/L2capAapClient.kt`
  - Classic L2CAP socket client using `HiddenApiBypass` for `BluetoothDevice.createInsecureL2capSocket(0x1001)` (falling back to `createL2capSocket(0x1001)`) and `BluetoothDevice.isConnected()` link checks.
  - Only opens L2CAP when the device link is active (waiting `500 ms` after `ACTION_ACL_CONNECTED` to settle), requires `HANDSHAKE_ACK_HEADER` before marking `ConnectionState.Connected` (with a `1 s` retry / `2 s` timeout watchdog), and logs under `AirPodsL2cap`.
  - Performs blocking socket I/O on `Dispatchers.IO`; use `sendPacketSuspend` from UI/service callers rather than blocking the main thread.
  - Always clean up sockets, `handshakeWatchdogJob`, and `notifyFallbackJob` in `finally` (including clean EOF where `read <= 0`).
- `app/src/main/java/io/github/tincaflorin/airpods/bluetooth/BleBatteryScanner.kt`
  - Passive BLE fallback scanner (`SCAN_MODE_BALANCED`, RSSI >= `-75` dBm, tag `AirPodsBle`), active only while L2CAP is disconnected and Bluetooth is enabled.
  - Reset `scanning = false` on `stop()` and `onScanFailed()`.
- `app/src/main/java/io/github/tincaflorin/airpods/service/AirPodsService.kt`
  - Foreground service (`connectedDevice`, guarded by `hasConnectPermission` on Android 12+ / `targetSdk = 36`) owning `L2capAapClient`, `BleBatteryScanner`, `MediaPauseController`, `AirPodsPreferences`, notifications, and the Bluetooth `BroadcastReceiver` (`ACTION_STATE_CHANGED`, `ACTION_ACL_CONNECTED`, `ACTION_ACL_DISCONNECTED`, A2DP/Headset connection changes).
  - Exposes live state via `AirPodsRuntime.state` (`StateFlow<AirPodsUiState>`) and filters unsupported `activeMode` / `conversationAwareness` when `AirPodsModel` is detected.
  - Syncs Quick Settings tile via `TileService.requestListeningState`.
- `app/src/main/java/io/github/tincaflorin/airpods/media/MediaPauseController.kt`
  - Dispatches `KEYCODE_MEDIA_PAUSE` / `KEYCODE_MEDIA_PLAY` on ear-detection transitions (`EAR_IN_EAR`, `EAR_OUT_OF_EAR`, `EAR_IN_CASE`, `EAR_DISCONNECTED`).
- `app/src/main/java/io/github/tincaflorin/airpods/data/AirPodsPreferences.kt`
  - Jetpack DataStore persistence for selected MAC, per-MAC listening mode, per-MAC detected `AirPodsModel`, auto-pause, and low-battery alerts.
- `app/src/main/java/io/github/tincaflorin/airpods/MainActivity.kt` & `ui/AirPodsScreen.kt`
  - Compose Material 3 UI (`AirPodsTheme` with Dynamic Color on Android 12+); hides unsupported `Noise Control`, `Adaptive`, and `Conversation Awareness` controls per `AirPodsModel` (and shows a single Headset card for AirPods Max), while L2CAP-backed controls are enabled only while `ConnectionState.Connected`.
  - Bluetooth permissions (`BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN`) gate starting `AirPodsService`; `POST_NOTIFICATIONS` is requested alongside them but must not block Bluetooth functionality if declined.
- `app/src/main/java/io/github/tincaflorin/airpods/tile/AirPodsTileService.kt`
  - Pixel Quick Settings tile for cycling listening modes; opens `MainActivity` instead of starting `AirPodsService` if `BLUETOOTH_CONNECT` is not granted.

## Conventions & Guardrails

- When modifying packet parsing, framing, or charging/ear-detection heuristics in `AapProtocol`, add corresponding JVM unit tests in `AapProtocolTest.kt`.
- Never perform synchronous `BluetoothSocket` writes on `Dispatchers.Main` / Compose callbacks.
- When switching the selected Bluetooth device in `AirPodsService.selectDevice`, clear per-device runtime state (`battery`, `lastCase`, `conversationAwareness`, `lowNotifiedPods`, `modelConfirmedByL2cap`).
- Only persist L2CAP-confirmed models in `AirPodsPreferences`; never let passive BLE scans overwrite an L2CAP-confirmed or saved model.
- Always run `./gradlew testDebugUnitTest assembleDebug lintVitalRelease` after code changes.

## Audit & Patch Log

### 2026-12-06
- **`service/AirPodsService.kt`**:
  - Wrapped `startForeground(...)` in `runCatching` inside `startForegroundNotification(): Boolean` and stopped the service cleanly in `onCreate()` if foreground promotion fails.
  - Fixed `refreshDevicesAndConnect()` to avoid overwriting `selectedMac` before `selectDevice()`, and to disconnect L2CAP, stop BLE scanning, reset `lastCase`/`lowNotifiedPods`/`modelConfirmedByL2cap`/`mediaController`, and clear `AirPodsRuntime` state when no paired devices remain.
  - Called `mediaController.reset()` when switching devices in `selectDevice()`.
  - Rejected cross-model passive BLE battery snapshots in `handleBattery()` when `detectedModel` is already known and differs from `snapshot.detectedModel`.
- **`bluetooth/L2capAapClient.kt`**:
  - Re-threw `CancellationException` in `connect()` instead of treating coroutine cancellation as a socket error.
  - Synchronized `connectingSocket` and `activeSocket` transitions under `socketLock` (and marked job fields `@Volatile`) so a superseded attempt's `finally` block cannot clobber a newer socket.
  - Unwrapped `InvocationTargetException.targetException` in `connectL2capSocket()` so real reflection failure causes are preserved.
- **`tile/AirPodsTileService.kt` & `tile/QuickModeDialog.kt`**:
  - Added an `onDismissed` callback on `createQuickModeDialog()` to clear `activeDialog` on dismissal and wrapped `showDialog(dialog)` in `runCatching` to handle shade-dismissal races safely.
