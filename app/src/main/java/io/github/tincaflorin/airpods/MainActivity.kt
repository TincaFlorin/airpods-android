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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tincaflorin.airpods.service.AirPodsRuntime
import io.github.tincaflorin.airpods.service.AirPodsService
import io.github.tincaflorin.airpods.ui.AirPodsScreen
import io.github.tincaflorin.airpods.ui.theme.AirPodsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val requiredPermissions = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()

        fun checkGranted(): Boolean = requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        if (checkGranted()) {
            AirPodsService.start(this)
        }

        setContent {
            AirPodsTheme {
                var permissionsGranted by remember { mutableStateOf(checkGranted()) }
                val launcher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) { result ->
                    permissionsGranted = result.values.all { it } || checkGranted()
                    if (permissionsGranted) {
                        AirPodsService.start(this)
                    }
                }

                LaunchedEffect(Unit) {
                    if (!permissionsGranted && requiredPermissions.isNotEmpty()) {
                        launcher.launch(requiredPermissions)
                    }
                }

                val uiState by AirPodsRuntime.state.collectAsStateWithLifecycle()
                AirPodsScreen(
                    state = uiState,
                    hasRequiredPermissions = permissionsGranted,
                    onRequestPermissions = { launcher.launch(requiredPermissions) },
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
