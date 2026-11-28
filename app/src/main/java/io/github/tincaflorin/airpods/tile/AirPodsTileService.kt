package io.github.tincaflorin.airpods.tile

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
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

    override fun onClick() {
        super.onClick()
        val service = AirPodsRuntime.serviceInstance
        if (service != null) {
            service.cycleMode()
        } else {
            AirPodsService.start(this)
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val st = AirPodsRuntime.state.value
        val connected = st.connectionState is ConnectionState.Connected
        tile.label = "AirPods"
        tile.subtitle = st.activeMode?.label ?: if (connected) "Connected" else "Disconnected"
        tile.state = if (connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
