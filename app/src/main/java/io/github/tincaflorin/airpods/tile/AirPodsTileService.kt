package io.github.tincaflorin.airpods.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.tincaflorin.airpods.MainActivity
import io.github.tincaflorin.airpods.R
import io.github.tincaflorin.airpods.bluetooth.L2capAapClient.ConnectionState
import io.github.tincaflorin.airpods.service.AirPodsRuntime
import io.github.tincaflorin.airpods.service.AirPodsService

/**
 * Pixel Quick Settings Tile to view and cycle AirPods listening modes (`Off -> ANC -> Transparency -> Adaptive`).
 */
class AirPodsTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val service = AirPodsRuntime.serviceInstance
        val st = AirPodsRuntime.state.value
        if (service != null) {
            if (st.detectedModel.supportsNoiseControl) {
                service.cycleMode()
            } else {
                openMainActivity()
            }
        } else if (AirPodsService.hasConnectPermission(this)) {
            AirPodsService.start(this)
        } else {
            openMainActivity()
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
            !st.detectedModel.supportsNoiseControl -> if (connected) "Connected" else "Disconnected"
            st.activeMode != null -> st.activeMode.label
            connected -> "Connected"
            else -> "Disconnected"
        }
        tile.state = if (connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
