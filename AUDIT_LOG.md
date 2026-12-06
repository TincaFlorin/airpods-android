# Audit & Patch Log

> Always review this log before making changes so previously fixed bugs and security hardening are preserved.

## 2026-12-06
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
