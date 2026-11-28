package io.github.tincaflorin.airpods

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tincaflorin.airpods.service.AirPodsRuntime
import io.github.tincaflorin.airpods.service.AirPodsService
import io.github.tincaflorin.airpods.ui.AirPodsScreen
import io.github.tincaflorin.airpods.ui.theme.AirPodsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val bluetoothPermissions = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }.toTypedArray()

        val allPermissions = buildList {
            addAll(bluetoothPermissions)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()

        fun hasBluetoothPermissions(): Boolean = bluetoothPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        fun hasAllPermissions(): Boolean = allPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        if (hasBluetoothPermissions()) {
            AirPodsService.start(this)
        }

        setContent {
            AirPodsTheme {
                var bluetoothGranted by remember { mutableStateOf(hasBluetoothPermissions()) }
                var allGranted by remember { mutableStateOf(hasAllPermissions()) }
                val lifecycleOwner = LocalLifecycleOwner.current

                val launcher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    bluetoothGranted = hasBluetoothPermissions()
                    allGranted = hasAllPermissions()
                    if (bluetoothGranted) {
                        AirPodsService.start(this)
                    }
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            bluetoothGranted = hasBluetoothPermissions()
                            allGranted = hasAllPermissions()
                            if (bluetoothGranted && AirPodsRuntime.serviceInstance == null) {
                                AirPodsService.start(this@MainActivity)
                            }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                LaunchedEffect(Unit) {
                    if (!allGranted && allPermissions.isNotEmpty()) {
                        launcher.launch(allPermissions)
                    }
                }

                val uiState by AirPodsRuntime.state.collectAsStateWithLifecycle()
                AirPodsScreen(
                    state = uiState,
                    hasRequiredPermissions = bluetoothGranted,
                    onRequestPermissions = { launcher.launch(allPermissions) },
                    onRefreshDevices = {
                        AirPodsRuntime.serviceInstance?.refreshDevicesAndConnect()
                            ?: AirPodsService.start(this)
                    },
                    onSelectDevice = { mac ->
                        AirPodsRuntime.serviceInstance?.selectDevice(mac)
                    },
                    onSelectMode = { mode ->
                        AirPodsRuntime.serviceInstance?.selectMode(mode)
                    },
                    onToggleConversationAwareness = { enabled ->
                        AirPodsRuntime.serviceInstance?.setConversationAwareness(enabled)
                    },
                    onToggleAutoPause = { enabled ->
                        AirPodsRuntime.serviceInstance?.setAutoPause(enabled)
                    },
                    onToggleLowBatteryAlerts = { enabled ->
                        AirPodsRuntime.serviceInstance?.setLowBatteryAlerts(enabled)
                    },
                )
            }
        }
    }
}
