package io.github.tincaflorin.airpods.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Build
import android.util.Log
import io.github.tincaflorin.airpods.protocol.AapProtocol
import io.github.tincaflorin.airpods.protocol.AapProtocol.AirPodsModel
import io.github.tincaflorin.airpods.protocol.AapProtocol.BatterySnapshot
import io.github.tincaflorin.airpods.protocol.AapProtocol.ListeningMode
import io.github.tincaflorin.airpods.protocol.AapProtocol.startsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bluetooth Classic L2CAP (PSM 0x1001) client for non-root Pixel devices (Android 16 QPR3+ / 17+).
 *
 * Uses HiddenApiBypass to invoke `BluetoothDevice.createInsecureL2capSocket(0x1001)` (falling
 * back to `createL2capSocket(0x1001)`). On older Android builds that block Classic L2CAP without
 * root, connection errors are surfaced cleanly while BLE battery scanning continues working.
 */
class L2capAapClient(
    private val adapter: BluetoothAdapter?,
    private val scope: CoroutineScope,
) {
    sealed interface ConnectionState {
        data object Disconnected : ConnectionState
        data object Connecting : ConnectionState
        data object Connected : ConnectionState
        data class Waiting(val reason: String) : ConnectionState
    }

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _battery = MutableSharedFlow<BatterySnapshot>(extraBufferCapacity = 8)
    val battery: SharedFlow<BatterySnapshot> = _battery.asSharedFlow()

    private val _mode = MutableSharedFlow<ListeningMode>(extraBufferCapacity = 8)
    val mode: SharedFlow<ListeningMode> = _mode.asSharedFlow()

    private val _earDetection = MutableSharedFlow<Pair<Int, Int>>(extraBufferCapacity = 8)
    val earDetection: SharedFlow<Pair<Int, Int>> = _earDetection.asSharedFlow()

    private val _conversationAwareness = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
    val conversationAwareness: SharedFlow<Boolean> = _conversationAwareness.asSharedFlow()

    private val _deviceModel = MutableSharedFlow<AirPodsModel>(extraBufferCapacity = 4)
    val deviceModel: SharedFlow<AirPodsModel> = _deviceModel.asSharedFlow()

    private val connectSeq = AtomicInteger(0)
    private val reconnectSignal = Channel<Unit>(Channel.CONFLATED)
    private val writeLock = Any()
    private val handshakeLock = Any()
    private val socketLock = Any()

    @Volatile
    private var ioJob: Job? = null

    @Volatile
    private var handshakeWatchdogJob: Job? = null

    @Volatile
    private var notifyFallbackJob: Job? = null

    @Volatile
    private var activeSocket: BluetoothSocket? = null

    @Volatile
    private var connectingSocket: BluetoothSocket? = null

    @Volatile
    private var handshakeAcked = false

    @Volatile
    private var featuresSent = false

    @Volatile
    private var notifySent = false

    @Volatile
    private var aclSettlePending = false

    @Volatile
    var targetMac: String = ""
        private set

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/BluetoothDevice;")
            }
        }
    }

    fun isConnected(): Boolean = activeSocket?.isConnected == true && handshakeAcked

    @SuppressLint("MissingPermission")
    fun connect(mac: String, force: Boolean = false) {
        if (mac.isBlank()) return
        if (!force && targetMac.equals(mac, ignoreCase = true) && ioJob?.isActive == true) {
            if (!isConnected()) reconnectSignal.trySend(Unit)
            return
        }
        targetMac = mac
        val seq = connectSeq.incrementAndGet()
        closeSocket()
        ioJob?.cancel()

        ioJob = scope.launch(Dispatchers.IO) {
            var wasDisconnected = false
            while (isActive && connectSeq.get() == seq) {
                val device = runCatching { adapter?.getRemoteDevice(mac) }.getOrNull()
                if (device == null) {
                    _connectionState.value = ConnectionState.Waiting("Bluetooth adapter unavailable")
                    return@launch
                }

                if (adapter?.isEnabled == false) {
                    wasDisconnected = true
                    _connectionState.value = ConnectionState.Waiting("Bluetooth is off")
                    withTimeoutOrNull(DISCONNECTED_POLL_MS) { reconnectSignal.receive() }
                    continue
                }

                if (device.bondState != BluetoothDevice.BOND_BONDED) {
                    wasDisconnected = true
                    _connectionState.value = ConnectionState.Waiting("Device is not paired")
                    withTimeoutOrNull(DISCONNECTED_POLL_MS) { reconnectSignal.receive() }
                    continue
                }

                val linkConnected = isDeviceConnected(device)
                if (linkConnected == false) {
                    wasDisconnected = true
                    _connectionState.value =
                        ConnectionState.Waiting("Waiting for AirPods (case closed / disconnected)")
                    withTimeoutOrNull(DISCONNECTED_POLL_MS) { reconnectSignal.receive() }
                    continue
                }

                if (wasDisconnected || aclSettlePending) {
                    aclSettlePending = false
                    wasDisconnected = false
                    delay(ACL_SETTLE_DELAY_MS)
                    if (connectSeq.get() != seq || isDeviceConnected(device) == false) continue
                }

                _connectionState.value = ConnectionState.Connecting
                var socket: BluetoothSocket? = null
                try {
                    Log.d(TAG, "Opening L2CAP 0x1001 to ${redactMac(mac)}")
                    socket = connectL2capSocket(device, seq)
                    reconnectSignal.tryReceive()
                    if (connectSeq.get() != seq) {
                        runCatching { socket.close() }
                        return@launch
                    }

                    activeSocket = synchronized(socketLock) {
                        if (connectSeq.get() != seq) {
                            runCatching { socket.close() }
                            return@launch
                        }
                        socket
                    }
                    handshakeAcked = false
                    featuresSent = false
                    notifySent = false

                    Log.d(TAG, "L2CAP socket connected; sending AAP handshake")
                    if (sendPacket(AapProtocol.HANDSHAKE_PACKET)) {
                        scheduleHandshakeWatchdog(seq, socket)
                        readLoop(socket, seq)
                    }
                    if (connectSeq.get() == seq) {
                        Log.d(TAG, "L2CAP readLoop ended; scheduling reconnect")
                        _connectionState.value = ConnectionState.Waiting("Disconnected — reconnecting...")
                    }
                } catch (err: Throwable) {
                    if (err is CancellationException) throw err
                    if (connectSeq.get() == seq) {
                        val detail = err.message.orEmpty()
                        Log.w(TAG, "L2CAP connect/read error: ${err.javaClass.simpleName}: $detail")
                        val reason = when {
                            detail.contains("closed", ignoreCase = true) ||
                                detail.contains("timeout", ignoreCase = true) ||
                                detail.contains("refused", ignoreCase = true) ->
                                "Waiting for AirPods (case closed / disconnected)"

                            err is NoSuchMethodException || err is SecurityException ->
                                "Classic L2CAP blocked on this Android build (BLE fallback active)"

                            else -> "Waiting for AirPods ($detail)"
                        }
                        _connectionState.value = ConnectionState.Waiting(reason)
                    }
                } finally {
                    handshakeWatchdogJob?.cancel()
                    notifyFallbackJob?.cancel()
                    handshakeAcked = false
                    synchronized(socketLock) {
                        if (activeSocket === socket) {
                            activeSocket = null
                        }
                    }
                    runCatching { socket?.close() }
                }
                if (isActive && connectSeq.get() == seq) {
                    withTimeoutOrNull(RETRY_INTERVAL_MS) {
                        reconnectSignal.receive()
                    }
                }
            }
        }
    }

    fun onBluetoothConnected(mac: String, settle: Boolean = false) {
        if (!mac.equals(targetMac, ignoreCase = true) || isConnected()) return
        Log.d(TAG, "Bluetooth link connected for ${redactMac(mac)} (settle=$settle)")
        if (settle) {
            aclSettlePending = true
        }
        if (ioJob?.isActive == true) {
            reconnectSignal.trySend(Unit)
        } else {
            connect(mac, force = false)
        }
    }

    fun onAclDisconnected(mac: String) {
        if (!mac.equals(targetMac, ignoreCase = true)) return
        Log.d(TAG, "ACL disconnected for ${redactMac(mac)}")
        aclSettlePending = false
        if (activeSocket != null || connectingSocket != null) {
            closeSocket()
            _connectionState.value = ConnectionState.Waiting("Waiting for AirPods (case closed / disconnected)")
        }
    }

    fun onBluetoothDisabled() {
        Log.d(TAG, "Bluetooth disabled")
        aclSettlePending = false
        closeSocket()
        _connectionState.value = ConnectionState.Waiting("Bluetooth is off")
    }

    fun requestStatusRefresh() {
        if (!isConnected() || !notifySent) return
        scope.launch(Dispatchers.IO) {
            if (isConnected() && notifySent) {
                sendPacket(AapProtocol.NOTIFY_REQ_PACKET)
            }
        }
    }

    fun disconnect() {
        connectSeq.incrementAndGet()
        ioJob?.cancel()
        ioJob = null
        closeSocket()
        _connectionState.value = ConnectionState.Disconnected
    }

    suspend fun sendPacketSuspend(packet: ByteArray): Boolean = withContext(Dispatchers.IO) {
        if (!isConnected()) {
            Log.w(TAG, "Ignoring control write while AAP is not ready")
            return@withContext false
        }
        sendPacket(packet)
    }

    fun sendPacket(packet: ByteArray): Boolean {
        val sock = activeSocket ?: return false
        return try {
            synchronized(writeLock) {
                sock.outputStream.write(packet)
                sock.outputStream.flush()
            }
            true
        } catch (err: IOException) {
            Log.w(TAG, "L2CAP write failed: ${err.message}")
            closeSocket()
            _connectionState.value = ConnectionState.Waiting("Disconnected — reconnecting...")
            false
        }
    }

    private fun scheduleHandshakeWatchdog(seq: Int, socket: BluetoothSocket) {
        handshakeWatchdogJob?.cancel()
        handshakeWatchdogJob = scope.launch(Dispatchers.IO) {
            delay(HANDSHAKE_RETRY_MS)
            if (connectSeq.get() != seq || handshakeAcked || activeSocket !== socket) return@launch
            Log.d(TAG, "Retrying AAP handshake")
            sendPacket(AapProtocol.HANDSHAKE_PACKET)

            delay(HANDSHAKE_TIMEOUT_MS)
            if (connectSeq.get() != seq || handshakeAcked || activeSocket !== socket) return@launch
            Log.w(TAG, "AAP handshake timed out; resetting L2CAP socket")
            runCatching { socket.close() }
        }
    }

    private fun scheduleNotifyFallback(seq: Int) {
        notifyFallbackJob?.cancel()
        notifyFallbackJob = scope.launch(Dispatchers.IO) {
            delay(HANDSHAKE_FALLBACK_MS)
            if (connectSeq.get() == seq && isConnected()) {
                ensureNotifyReq()
            }
        }
    }

    private fun readLoop(socket: BluetoothSocket, seq: Int) {
        val input = socket.inputStream
        val buf = ByteArray(2048)
        while (connectSeq.get() == seq) {
            val read = input.read(buf)
            if (read <= 0) break
            val data = buf.copyOf(read)
            AapProtocol.splitAapPackets(data).forEach { frame ->
                handlePacket(frame, seq)
            }
        }
    }

    private fun handlePacket(data: ByteArray, seq: Int) {
        if (data.startsWith(AapProtocol.HANDSHAKE_ACK_HEADER)) {
            Log.d(TAG, "Received AAP handshake ACK")
            handshakeAcked = true
            handshakeWatchdogJob?.cancel()
            _connectionState.value = ConnectionState.Connected
            sendFeatures()
            scheduleNotifyFallback(seq)
            return
        }
        if (data.startsWith(AapProtocol.FEATURES_ACK_HEADER)) {
            Log.d(TAG, "Received AAP features ACK")
            ensureNotifyReq()
            return
        }
        AapProtocol.parseAapBattery(data)?.let {
            Log.d(TAG, "AAP battery: L=${it.left} R=${it.right} Case=${it.casePod}")
            _battery.tryEmit(it)
        }
        AapProtocol.parseAapMode(data)?.let {
            Log.d(TAG, "AAP mode: $it")
            _mode.tryEmit(it)
        }
        AapProtocol.parseAapEarDetection(data)?.let {
            Log.d(TAG, "AAP ear detection: $it")
            _earDetection.tryEmit(it)
        }
        AapProtocol.parseAapConversationAwareness(data)?.let {
            Log.d(TAG, "AAP conversation awareness: $it")
            _conversationAwareness.tryEmit(it)
        }
        AapProtocol.parseAapMetadataModel(data)?.let {
            Log.d(TAG, "AAP metadata model: $it")
            _deviceModel.tryEmit(it)
        }
    }

    private fun sendFeatures() {
        val shouldSend = synchronized(handshakeLock) {
            if (featuresSent) false else {
                featuresSent = true
                true
            }
        }
        if (shouldSend) {
            Log.d(TAG, "Sending AAP SET_FEATURES")
            sendPacket(AapProtocol.SET_FEATURES_PACKET)
        }
    }

    private fun ensureNotifyReq() {
        notifyFallbackJob?.cancel()
        sendFeatures()
        val shouldSend = synchronized(handshakeLock) {
            if (notifySent || !isConnected()) false else {
                notifySent = true
                true
            }
        }
        if (shouldSend) {
            Log.d(TAG, "Sending AAP NOTIFY_REQ")
            sendPacket(AapProtocol.NOTIFY_REQ_PACKET)
        }
    }

    private fun isDeviceConnected(device: BluetoothDevice): Boolean? = runCatching {
        val method = BluetoothDevice::class.java.getMethod("isConnected")
        method.invoke(device) as? Boolean
    }.getOrNull()

    @SuppressLint("MissingPermission")
    private fun connectL2capSocket(device: BluetoothDevice, seq: Int): BluetoothSocket {
        // Prefer encrypted/authenticated L2CAP socket first, falling back to insecure L2CAP
        // when AirPods / Android builds only permit PSM 0x1001 over the bonded ACL link.
        var lastError: Throwable? = null
        for (methodName in listOf("createL2capSocket", "createInsecureL2capSocket")) {
            if (connectSeq.get() != seq) throw IOException("Connect cancelled")
            val sock = try {
                val method = BluetoothDevice::class.java.getMethod(methodName, Int::class.javaPrimitiveType)
                method.invoke(device, AapProtocol.AAP_PSM) as BluetoothSocket
            } catch (err: Throwable) {
                lastError = (err as? InvocationTargetException)?.targetException ?: err
                continue
            }
            try {
                synchronized(socketLock) {
                    if (connectSeq.get() != seq) {
                        runCatching { sock.close() }
                        throw IOException("Connect cancelled")
                    }
                    connectingSocket = sock
                }
                sock.connect()
                synchronized(socketLock) {
                    if (connectingSocket === sock) {
                        connectingSocket = null
                    }
                }
                return sock
            } catch (err: Throwable) {
                synchronized(socketLock) {
                    if (connectingSocket === sock) {
                        connectingSocket = null
                    }
                }
                runCatching { sock.close() }
                lastError = err
                if (connectSeq.get() != seq || isDeviceConnected(device) == false) {
                    throw err
                }
                Log.d(TAG, "$methodName failed (${err.javaClass.simpleName}); trying fallback")
            }
        }
        throw lastError ?: NoSuchMethodException("BluetoothDevice.createInsecureL2capSocket(int) unavailable")
    }

    private fun redactMac(mac: String): String {
        val trimmed = mac.trim()
        return if (trimmed.length >= 5) "**:**:**:**:${trimmed.takeLast(5)}" else "***"
    }

    private fun closeSocket() {
        handshakeWatchdogJob?.cancel()
        notifyFallbackJob?.cancel()
        handshakeAcked = false
        val (toCloseConnecting, toCloseActive) = synchronized(socketLock) {
            val c = connectingSocket
            val a = activeSocket
            connectingSocket = null
            activeSocket = null
            c to a
        }
        runCatching { toCloseConnecting?.close() }
        if (toCloseActive !== toCloseConnecting) {
            runCatching { toCloseActive?.close() }
        }
    }

    companion object {
        private const val TAG = "AirPodsL2cap"
        private const val RETRY_INTERVAL_MS = 3_000L
        private const val DISCONNECTED_POLL_MS = 10_000L
        private const val ACL_SETTLE_DELAY_MS = 500L
        private const val HANDSHAKE_RETRY_MS = 1_000L
        private const val HANDSHAKE_TIMEOUT_MS = 2_000L
        private const val HANDSHAKE_FALLBACK_MS = 400L
    }
}
