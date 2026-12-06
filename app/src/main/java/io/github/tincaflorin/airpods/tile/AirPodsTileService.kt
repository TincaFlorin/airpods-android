package io.github.tincaflorin.airpods.tile

import android.annotation.SuppressLint
import android.app.Dialog
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import io.github.tincaflorin.airpods.MainActivity
import io.github.tincaflorin.airpods.R
import io.github.tincaflorin.airpods.bluetooth.L2capAapClient.ConnectionState
import io.github.tincaflorin.airpods.service.AirPodsRuntime
import io.github.tincaflorin.airpods.service.AirPodsService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Pixel Quick Settings Tile:
 * - Short tap opens an in-shade Material 3 mode-switcher dialog via [showDialog] without collapsing Quick Settings.
 * - Long press opens [MainActivity] via `ACTION_QS_TILE_PREFERENCES`.
 */
class AirPodsTileService : TileService() {
    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null
    private var activeDialog: Dialog? = null

    override fun onStartListening() {
        super.onStartListening()
        Log.d("AirPodsTile", "onStartListening")
        refreshTile()
        stateJob?.cancel()
        stateJob = tileScope.launch {
            AirPodsRuntime.state.collect { refreshTile() }
        }
    }

    override fun onStopListening() {
        Log.d("AirPodsTile", "onStopListening")
        stateJob?.cancel()
        stateJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        Log.d("AirPodsTile", "onDestroy")
        activeDialog?.dismiss()
        activeDialog = null
        tileScope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        Log.d("AirPodsTile", "onClick")
        if (isLocked && isSecure) {
            unlockAndRun { openTileDialog() }
        } else {
            openTileDialog()
        }
    }

    private fun openTileDialog() {
        val hasPermission = AirPodsService.hasConnectPermission(this)
        if (hasPermission) {
            val service = AirPodsRuntime.serviceInstance
            if (service == null) {
                AirPodsService.start(this)
            } else if (AirPodsRuntime.state.value.connectionState !is ConnectionState.Connected) {
                service.refreshDevicesAndConnect()
            }
        }

        activeDialog?.dismiss()
        lateinit var dialog: Dialog
        dialog = createQuickModeDialog(
            context = this,
            hasPermission = hasPermission,
            onSelectMode = { mode -> AirPodsRuntime.serviceInstance?.selectMode(mode) },
            onToggleConversationAwareness = { enabled ->
                AirPodsRuntime.serviceInstance?.setConversationAwareness(enabled)
            },
            onReconnect = {
                AirPodsRuntime.serviceInstance?.refreshDevicesAndConnect()
                    ?: AirPodsService.start(this)
            },
            onOpenApp = { openMainActivity() },
            onDismissed = {
                if (activeDialog === dialog) {
                    activeDialog = null
                }
            },
        )
        activeDialog = dialog
        runCatching {
            showDialog(dialog)
        }.onFailure { err ->
            Log.w("AirPodsTile", "Unable to show quick mode dialog: ${err.message}")
            if (activeDialog === dialog) {
                activeDialog = null
            }
            runCatching { dialog.dismiss() }
        }
        refreshTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val st = AirPodsRuntime.state.value
        val connected = st.connectionState is ConnectionState.Connected
        tile.icon = Icon.createWithResource(this, R.drawable.ic_airpods_tile)
        tile.label = st.detectedModel.displayName
        tile.subtitle = when {
            !AirPodsService.hasConnectPermission(this) -> "Grant permission"
            !st.detectedModel.supportsNoiseControl -> if (connected) "Connected" else "Disconnected"
            connected && st.activeMode != null -> st.activeMode.label
            connected -> "Connected"
            st.connectionState is ConnectionState.Connecting -> "Connecting…"
            else -> "Disconnected"
        }
        tile.state = if (connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
