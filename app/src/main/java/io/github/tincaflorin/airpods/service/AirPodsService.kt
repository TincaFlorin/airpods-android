package io.github.tincaflorin.airpods.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import io.github.tincaflorin.airpods.MainActivity
import io.github.tincaflorin.airpods.bluetooth.BleBatteryScanner
import io.github.tincaflorin.airpods.bluetooth.L2capAapClient
import io.github.tincaflorin.airpods.bluetooth.L2capAapClient.ConnectionState
import io.github.tincaflorin.airpods.data.AirPodsPreferences
import io.github.tincaflorin.airpods.media.MediaPauseController
import io.github.tincaflorin.airpods.protocol.AapProtocol
import io.github.tincaflorin.airpods.protocol.AapProtocol.AirPodsModel
import io.github.tincaflorin.airpods.protocol.AapProtocol.BatterySnapshot
import io.github.tincaflorin.airpods.protocol.AapProtocol.ListeningMode
import io.github.tincaflorin.airpods.protocol.AapProtocol.PodEntry
import io.github.tincaflorin.airpods.tile.AirPodsTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PairedDevice(val mac: String, val name: String)

data class AirPodsUiState(
    val devices: List<PairedDevice> = emptyList(),
    val selectedMac: String = "",
    val detectedModel: AirPodsModel = AirPodsModel.UNKNOWN,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val battery: BatterySnapshot? = null,
    val activeMode: ListeningMode? = null,
    val isModeCached: Boolean = false,
    val conversationAwareness: Boolean = false,
    val autoPauseEnabled: Boolean = true,
    val lowBatteryAlertsEnabled: Boolean = true,
)

/**
 * Shared state holder connecting `AirPodsService`, `MainActivity`, and `AirPodsTileService`.
 */
object AirPodsRuntime {
    private val _state = MutableStateFlow(AirPodsUiState())
    val state: StateFlow<AirPodsUiState> = _state.asStateFlow()

    @Volatile
    var serviceInstance: AirPodsService? = null

    fun update(transform: (AirPodsUiState) -> AirPodsUiState) {
        _state.update(transform)
    }
}

/**
 * Foreground service maintaining the L2CAP AAP connection, BLE battery fallback,
 * ear-detection media auto-pause, low-battery alerts, and persistent Pixel notification.
 */
class AirPodsService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var prefs: AirPodsPreferences
    private lateinit var l2cap: L2capAapClient
    private lateinit var bleScanner: BleBatteryScanner
    private lateinit var mediaController: MediaPauseController
    private lateinit var notificationManager: NotificationManager

    private var lastCase: PodEntry? = null
    private val lowNotifiedPods = mutableSetOf<Int>()
    private var receiverRegistered = false
    private var modelConfirmedByL2cap = false
    private var selectDeviceJob: Job? = null

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                        BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                            bleScanner.stop()
                            l2cap.onBluetoothDisabled()
                        }
                        BluetoothAdapter.STATE_ON -> {
                            bleScanner.stop()
                            refreshDevicesAndConnect()
                        }
                    }
                    return
                }
            }
            val device = intent?.let {
                IntentCompat.getParcelableExtra(it, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } ?: return
            val mac = device.address ?: return
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> l2cap.onBluetoothConnected(mac, settle = true)
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> l2cap.onAclDisconnected(mac)
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(
                        BluetoothProfile.EXTRA_STATE,
                        BluetoothProfile.STATE_DISCONNECTED,
                    )
                    if (state == BluetoothProfile.STATE_CONNECTED) {
                        l2cap.onBluetoothConnected(mac, settle = false)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannels()

        if (!hasConnectPermission(this)) {
            Log.w("AirPodsService", "BLUETOOTH_CONNECT permission missing; stopping service")
            stopSelf()
            return
        }

        AirPodsRuntime.serviceInstance = this
        val btAdapter = getSystemService(BluetoothManager::class.java)?.adapter
        prefs = AirPodsPreferences(this)
        l2cap = L2capAapClient(btAdapter, serviceScope)
        bleScanner = BleBatteryScanner(btAdapter)
        mediaController = MediaPauseController(this)

        if (!startForegroundNotification()) {
            if (AirPodsRuntime.serviceInstance === this) {
                AirPodsRuntime.serviceInstance = null
            }
            stopSelf()
            return
        }
        registerBluetoothReceiver()
        observePreferences()
        observeTransport()
        refreshDevicesAndConnect()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (AirPodsRuntime.serviceInstance !== this) return START_NOT_STICKY
        when (intent?.action) {
            ACTION_CYCLE_MODE -> cycleMode()
            ACTION_REFRESH -> refreshDevicesAndConnect()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (AirPodsRuntime.serviceInstance === this) {
            AirPodsRuntime.serviceInstance = null
        }
        if (receiverRegistered) {
            runCatching { unregisterReceiver(bluetoothReceiver) }
            receiverRegistered = false
        }
        if (::bleScanner.isInitialized) bleScanner.stop()
        if (::l2cap.isInitialized) l2cap.disconnect()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun registerBluetoothReceiver() {
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(this, bluetoothReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    @SuppressLint("MissingPermission")
    fun refreshDevicesAndConnect() {
        val btAdapter = getSystemService(BluetoothManager::class.java)?.adapter
        val paired = runCatching {
            btAdapter?.bondedDevices.orEmpty()
                .map { PairedDevice(it.address, it.name ?: it.address) }
                .sortedBy { it.name.lowercase() }
        }.getOrDefault(emptyList())

        serviceScope.launch {
            val savedMac = prefs.selectedMac.first()
            val chosen = paired.firstOrNull { it.mac.equals(savedMac, ignoreCase = true) }
                ?: paired.firstOrNull { it.name.contains("airpods", ignoreCase = true) }
                ?: paired.firstOrNull()

            if (chosen != null) {
                AirPodsRuntime.update { it.copy(devices = paired) }
                selectDevice(chosen.mac, force = false)
            } else {
                selectDeviceJob?.cancel()
                l2cap.disconnect()
                bleScanner.stop()
                lastCase = null
                lowNotifiedPods.clear()
                modelConfirmedByL2cap = false
                mediaController.reset()
                AirPodsRuntime.update {
                    it.copy(
                        devices = emptyList(),
                        selectedMac = "",
                        detectedModel = AirPodsModel.UNKNOWN,
                        battery = null,
                        activeMode = null,
                        isModeCached = false,
                        conversationAwareness = false,
                    )
                }
                updatePersistentNotification()
                requestTileRefresh()
            }
        }
    }

    fun selectDevice(mac: String, force: Boolean = true) {
        if (mac.isBlank()) return
        selectDeviceJob?.cancel()
        selectDeviceJob = serviceScope.launch {
            val switchingDevice = !mac.equals(AirPodsRuntime.state.value.selectedMac, ignoreCase = true)
            prefs.setSelectedMac(mac)
            val deviceName = AirPodsRuntime.state.value.devices
                .firstOrNull { it.mac.equals(mac, ignoreCase = true) }
                ?.name
            val savedMode = prefs.getSavedMode(mac)
            val savedModel = prefs.getSavedModel(mac)
                ?: AapProtocol.inferModelFromDeviceName(deviceName)
                ?: AirPodsModel.UNKNOWN
            val effectiveMode = savedMode?.takeIf { it in savedModel.supportedModes }
            if (switchingDevice) {
                lastCase = null
                lowNotifiedPods.clear()
                modelConfirmedByL2cap = false
                mediaController.reset()
            }
            l2cap.connect(mac, force = force)
            AirPodsRuntime.update {
                it.copy(
                    selectedMac = mac,
                    detectedModel = if (switchingDevice || it.detectedModel == AirPodsModel.UNKNOWN) savedModel else it.detectedModel,
                    battery = if (switchingDevice) null else it.battery,
                    conversationAwareness = if (switchingDevice) false else it.conversationAwareness,
                    activeMode = effectiveMode,
                    isModeCached = effectiveMode != null && !l2cap.isConnected(),
                )
            }
            if (!l2cap.isConnected()) startBleScanIfPermitted()
            updatePersistentNotification()
            requestTileRefresh()
        }
    }

    fun selectMode(mode: ListeningMode) {
        val model = AirPodsRuntime.state.value.detectedModel
        if (mode !in model.supportedModes) return
        serviceScope.launch {
            if (l2cap.sendPacketSuspend(mode.toControlPacket())) {
                applyMode(mode, persist = true)
            }
        }
    }

    fun cycleMode() {
        val state = AirPodsRuntime.state.value
        val next = state.detectedModel.nextSupportedMode(state.activeMode) ?: return
        selectMode(next)
    }

    fun setConversationAwareness(enabled: Boolean) {
        if (!AirPodsRuntime.state.value.detectedModel.supportsConversationAwareness) return
        serviceScope.launch {
            if (l2cap.sendPacketSuspend(AapProtocol.conversationAwarenessPacket(enabled))) {
                AirPodsRuntime.update { it.copy(conversationAwareness = enabled) }
            }
        }
    }

    fun setAutoPause(enabled: Boolean) {
        serviceScope.launch { prefs.setAutoPauseEnabled(enabled) }
    }

    fun setLowBatteryAlerts(enabled: Boolean) {
        serviceScope.launch { prefs.setLowBatteryAlertsEnabled(enabled) }
    }

    private fun observePreferences() {
        serviceScope.launch {
            prefs.autoPauseEnabled.collect { enabled ->
                AirPodsRuntime.update { it.copy(autoPauseEnabled = enabled) }
            }
        }
        serviceScope.launch {
            prefs.lowBatteryAlertsEnabled.collect { enabled ->
                AirPodsRuntime.update { it.copy(lowBatteryAlertsEnabled = enabled) }
            }
        }
    }

    private fun observeTransport() {
        serviceScope.launch {
            l2cap.connectionState.collect { connState ->
                val connected = connState is ConnectionState.Connected
                if (connected) {
                    bleScanner.stop()
                } else {
                    mediaController.reset()
                    startBleScanIfPermitted()
                }
                AirPodsRuntime.update {
                    it.copy(
                        connectionState = connState,
                        isModeCached = it.activeMode != null && !connected,
                    )
                }
                updatePersistentNotification()
                requestTileRefresh()
            }
        }
        serviceScope.launch {
            l2cap.battery.collect { snapshot -> handleBattery(snapshot) }
        }
        serviceScope.launch {
            bleScanner.battery.collect { snapshot ->
                if (!l2cap.isConnected()) handleBattery(snapshot)
            }
        }
        serviceScope.launch {
            l2cap.mode.collect { mode -> applyMode(mode, persist = true) }
        }
        serviceScope.launch {
            l2cap.earDetection.collect { ears ->
                mediaController.onEarDetection(ears, AirPodsRuntime.state.value.autoPauseEnabled)
                handleEarDetectionCharging(ears)
            }
        }
        serviceScope.launch {
            l2cap.conversationAwareness.collect { enabled ->
                AirPodsRuntime.update { it.copy(conversationAwareness = enabled) }
            }
        }
        serviceScope.launch {
            l2cap.deviceModel.collect { model -> applyModel(model) }
        }
    }

    private fun applyModel(model: AirPodsModel) {
        modelConfirmedByL2cap = true
        val mac = AirPodsRuntime.state.value.selectedMac
        if (AirPodsRuntime.state.value.detectedModel != model) {
            Log.d("AirPodsService", "Detected AirPods model: ${model.displayName}")
            AirPodsRuntime.update {
                it.copy(
                    detectedModel = model,
                    activeMode = it.activeMode?.takeIf { m -> m in model.supportedModes },
                    conversationAwareness = if (model.supportsConversationAwareness) {
                        it.conversationAwareness
                    } else {
                        false
                    },
                )
            }
            updatePersistentNotification()
            requestTileRefresh()
        }
        if (mac.isNotBlank()) {
            serviceScope.launch { prefs.saveModel(mac, model) }
        }
    }

    private fun applyMode(mode: ListeningMode, persist: Boolean) {
        AirPodsRuntime.update {
            it.copy(activeMode = mode, isModeCached = !l2cap.isConnected())
        }
        if (persist) {
            val mac = AirPodsRuntime.state.value.selectedMac
            if (mac.isNotBlank()) {
                serviceScope.launch { prefs.saveMode(mac, mode) }
            }
        }
        updatePersistentNotification()
        requestTileRefresh()
    }

    private fun requestTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, AirPodsTileService::class.java),
            )
        }
    }

    private fun handleEarDetectionCharging(ears: Pair<Int, Int>) {
        val currentBattery = AirPodsRuntime.state.value.battery ?: return
        val updated = AapProtocol.clearPodChargingIfOutOfCase(currentBattery, ears) ?: return
        Log.d("AirPodsService", "Cleared stale pod charging from ear detection: $ears")
        AirPodsRuntime.update { it.copy(battery = updated) }
        checkLowBattery(updated)
        updatePersistentNotification()
        l2cap.requestStatusRefresh()
    }

    private fun startBleScanIfPermitted() {
        if (hasScanPermission(this)) {
            bleScanner.start()
        }
    }

    private fun handleBattery(snapshot: BatterySnapshot) {
        if (snapshot.isBle) {
            if (AirPodsRuntime.state.value.selectedMac.isBlank()) return
            val currentModel = AirPodsRuntime.state.value.detectedModel
            if (currentModel != AirPodsModel.UNKNOWN &&
                snapshot.detectedModel != null &&
                snapshot.detectedModel != currentModel
            ) {
                return
            }
        }
        val rawCase = snapshot.casePod
        val resolvedCase = if (rawCase != null && !rawCase.isDisconnected) {
            // Only cache case battery from L2CAP-verified sessions so unauthenticated BLE cannot poison state.
            if (!snapshot.isBle) {
                lastCase = rawCase
            }
            rawCase
        } else {
            lastCase?.let { PodEntry(it.level, AapProtocol.STATUS_DISCHARGING) }
        }
        val resolved = snapshot.copy(casePod = resolvedCase)
        AirPodsRuntime.update { current ->
            current.copy(battery = resolved)
        }
        if (!resolved.isBle) {
            checkLowBattery(resolved)
        }
        updatePersistentNotification()
    }

    private fun checkLowBattery(snapshot: BatterySnapshot) {
        val pods = if (AirPodsRuntime.state.value.detectedModel.isHeadset) {
            listOf(Triple(AapProtocol.POD_HEADSET, "Headset", snapshot.resolveHeadset()))
        } else {
            listOf(
                Triple(AapProtocol.POD_LEFT, "Left", snapshot.left),
                Triple(AapProtocol.POD_RIGHT, "Right", snapshot.right),
                Triple(AapProtocol.POD_CASE, "Case", snapshot.casePod),
            )
        }
        for ((podId, label, entry) in pods) {
            if (entry == null || entry.isDisconnected) continue
            if (entry.isCharging || entry.level > LOW_BATTERY_RESET_THRESHOLD) {
                lowNotifiedPods.remove(podId)
                continue
            }
            if (entry.level <= LOW_BATTERY_THRESHOLD && lowNotifiedPods.add(podId)) {
                if (AirPodsRuntime.state.value.lowBatteryAlertsEnabled) {
                    postLowBatteryAlert(podId, label, entry.level)
                }
            }
        }
    }

    private fun createNotificationChannels() {
        val statusChannel = NotificationChannel(
            CHANNEL_STATUS,
            "AirPods Status",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Persistent AirPods battery and active listening mode"
        }
        val alertChannel = NotificationChannel(
            CHANNEL_ALERTS,
            "Low Battery Alerts",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Alerts when AirPods or charging case drop to 20% or below"
        }
        notificationManager.createNotificationChannel(statusChannel)
        notificationManager.createNotificationChannel(alertChannel)
    }

    private fun startForegroundNotification(): Boolean {
        val notification = buildStatusNotification()
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_STATUS_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            } else {
                startForeground(NOTIFICATION_STATUS_ID, notification)
            }
        }.onFailure { err ->
            Log.w("AirPodsService", "Unable to enter foreground: ${err.message}")
        }.isSuccess
    }

    private fun updatePersistentNotification() {
        notificationManager.notify(NOTIFICATION_STATUS_ID, buildStatusNotification())
    }

    private fun buildStatusNotification(): Notification {
        val st = AirPodsRuntime.state.value
        val modelName = st.detectedModel.displayName
        val modeLabel = st.activeMode?.label ?: "—"
        val battText = st.battery?.formatSummary(st.detectedModel.isHeadset)
            ?: when (val c = st.connectionState) {
                is ConnectionState.Waiting -> c.reason
                ConnectionState.Connecting -> "Connecting…"
                ConnectionState.Connected -> "Connected — awaiting battery"
                ConnectionState.Disconnected -> "Disconnected"
            }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cycleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AirPodsService::class.java).setAction(ACTION_CYCLE_MODE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val publicNotification = NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(android.R.drawable.stat_sys_headset)
            .setContentTitle("AirPods Controller")
            .setContentText("Unlock device to view battery or change listening mode")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        val title = if (st.detectedModel.supportsNoiseControl) "$modelName · $modeLabel" else modelName
        val builder = NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(android.R.drawable.stat_sys_headset)
            .setContentTitle(title)
            .setContentText(battText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicNotification)
        if (st.detectedModel.supportsNoiseControl) {
            builder.addAction(0, "Cycle Mode", cycleIntent)
        }
        return builder.build()
    }

    private fun postLowBatteryAlert(podId: Int, label: String, level: Int) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("AirPods Low Battery")
            .setContentText("$label battery is at $level%.")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(NOTIFICATION_ALERT_BASE_ID + podId, notification)
    }

    companion object {
        const val ACTION_CYCLE_MODE = "io.github.tincaflorin.airpods.CYCLE_MODE"
        const val ACTION_REFRESH = "io.github.tincaflorin.airpods.REFRESH"

        private const val CHANNEL_STATUS = "airpods_status"
        private const val CHANNEL_ALERTS = "airpods_alerts"
        private const val NOTIFICATION_STATUS_ID = 1001
        private const val NOTIFICATION_ALERT_BASE_ID = 2000
        private const val LOW_BATTERY_THRESHOLD = 20
        private const val LOW_BATTERY_RESET_THRESHOLD = 25

        fun hasConnectPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT,
                ) == PackageManager.PERMISSION_GRANTED

        fun hasScanPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_SCAN,
                ) == PackageManager.PERMISSION_GRANTED

        fun start(context: Context) {
            if (!hasConnectPermission(context)) return
            val intent = Intent(context, AirPodsService::class.java)
            runCatching {
                context.startForegroundService(intent)
            }.onFailure { err ->
                Log.w("AirPodsService", "Unable to start foreground service: ${err.message}")
            }
        }
    }
}
