package io.github.tincaflorin.airpods.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.util.Log
import io.github.tincaflorin.airpods.protocol.AapProtocol
import io.github.tincaflorin.airpods.protocol.AapProtocol.BatterySnapshot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Passive BLE scanner for Apple Proximity Pairing (0x004C / 0x0719) advertisements.
 * Runs only while Classic L2CAP is disconnected to provide 10%-step battery fallback.
 */
class BleBatteryScanner(private val adapter: BluetoothAdapter?) {
    private val _battery = MutableSharedFlow<BatterySnapshot>(extraBufferCapacity = 8)
    val battery: SharedFlow<BatterySnapshot> = _battery.asSharedFlow()

    @Volatile
    private var scanning = false

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (result.rssi != 0 && result.rssi < BLE_MIN_RSSI) return
            val mfg = result.scanRecord?.getManufacturerSpecificData(AapProtocol.APPLE_MANUFACTURER_ID)
                ?: return
            AapProtocol.parseBleBattery(mfg)?.let { _battery.tryEmit(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE scan failed: errorCode=$errorCode")
            scanning = false
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (scanning) return
        if (adapter?.isEnabled != true) return
        val scanner = adapter.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setManufacturerData(
                AapProtocol.APPLE_MANUFACTURER_ID,
                AapProtocol.BLE_PROXIMITY_PREFIX,
                byteArrayOf(0xFF.toByte(), 0xFF.toByte()),
            )
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
            .build()
        runCatching {
            scanner.startScan(listOf(filter), settings, callback)
            scanning = true
            Log.d(TAG, "Started BLE battery fallback scan")
        }.onFailure { err ->
            Log.w(TAG, "Failed to start BLE scan: ${err.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!scanning) return
        scanning = false
        Log.d(TAG, "Stopped BLE battery fallback scan")
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
    }

    companion object {
        private const val TAG = "AirPodsBle"
        private const val BLE_MIN_RSSI = -75
    }
}
