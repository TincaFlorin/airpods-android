package io.github.tincaflorin.airpods.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Build
import io.github.tincaflorin.airpods.protocol.AapProtocol
import io.github.tincaflorin.airpods.protocol.AapProtocol.BatterySnapshot
import io.github.tincaflorin.airpods.protocol.AapProtocol.ListeningMode
import io.github.tincaflorin.airpods.protocol.AapProtocol.startsWith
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

    private val connectSeq = AtomicInteger(0)
    private val reconnectSignal = Channel<Unit>(Channel.CONFLATED)
    private val writeLock = Any()
    private val handshakeLock = Any()
    private var ioJob: Job? = null
    private var handshakeFallbackJob: Job? = null

    @Volatile
    private var activeSocket: BluetoothSocket? = null

    @Volatile
    private var connectingSocket: BluetoothSocket? = null

    @Volatile
    private var featuresSent = false

    @Volatile
    private var notifySent = false

    @Volatile
    var targetMac: String = ""
        private set

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/") }
        }
    }

    fun isConnected(): Boolean = activeSocket?.isConnected == true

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
            while (isActive && connectSeq.get() == seq) {
                val device = runCatching { adapter?.getRemoteDevice(mac) }.getOrNull()
                if (device == null) {
                    _connectionState.value = ConnectionState.Waiting("Bluetooth adapter unavailable")
                    return@launch
                }

                _connectionState.value = ConnectionState.Connecting
                var socket: BluetoothSocket? = null
                try {
                    socket = openL2capSocket(device)
                    connectingSocket = socket
                    socket.connect()
                    connectingSocket = null
                    reconnectSignal.tryReceive()
                    if (connectSeq.get() != seq) {
                        runCatching { socket.close() }
                        return@launch
                    }

                    activeSocket = socket
                    featuresSent = false
                    notifySent = false
                    _connectionState.value = ConnectionState.Connected

                    sendPacket(AapProtocol.HANDSHAKE_PACKET)
                    scheduleHandshakeFallback(seq)
                    readLoop(socket, seq)
                    if (connectSeq.get() == seq) {
                        _connectionState.value = ConnectionState.Waiting("Disconnected — reconnecting...")
                    }
                } catch (err: Throwable) {
                    if (connectSeq.get() == seq) {
                        val detail = err.message.orEmpty()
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
                    handshakeFallbackJob?.cancel()
                    connectingSocket = null
                    if (activeSocket === socket) {
                        activeSocket = null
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

    fun onBluetoothConnected(mac: String) {
        if (!mac.equals(targetMac, ignoreCase = true) || isConnected()) return
        if (ioJob?.isActive == true) {
            reconnectSignal.trySend(Unit)
        } else {
            connect(mac, force = false)
        }
    }

    fun onAclDisconnected(mac: String) {
        if (!mac.equals(targetMac, ignoreCase = true)) return
        if (isConnected()) {
            closeSocket()
            _connectionState.value = ConnectionState.Waiting("Waiting for AirPods (case closed / disconnected)")
        }
    }

    fun onBluetoothDisabled() {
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
        } catch (_: IOException) {
            closeSocket()
            _connectionState.value = ConnectionState.Waiting("Disconnected — reconnecting...")
            false
        }
    }

    private fun scheduleHandshakeFallback(seq: Int) {
        handshakeFallbackJob?.cancel()
        handshakeFallbackJob = scope.launch(Dispatchers.IO) {
            delay(HANDSHAKE_FALLBACK_MS)
            if (connectSeq.get() == seq && isConnected()) {
                ensureNotifyReq()
            }
        }
    }

    private fun readLoop(socket: BluetoothSocket, seq: Int) {
        val input = socket.inputStream
        val buf = ByteArray(1024)
        while (connectSeq.get() == seq) {
            val read = input.read(buf)
            if (read <= 0) break
            val data = buf.copyOf(read)
            AapProtocol.splitAapPackets(data).forEach(::handlePacket)
        }
    }

    private fun handlePacket(data: ByteArray) {
        if (data.startsWith(AapProtocol.HANDSHAKE_ACK_HEADER)) {
            sendFeatures()
            return
        }
        if (data.startsWith(AapProtocol.FEATURES_ACK_HEADER)) {
            ensureNotifyReq()
            return
        }
        AapProtocol.parseAapBattery(data)?.let { _battery.tryEmit(it) }
        AapProtocol.parseAapMode(data)?.let { _mode.tryEmit(it) }
        AapProtocol.parseAapEarDetection(data)?.let { _earDetection.tryEmit(it) }
        AapProtocol.parseAapConversationAwareness(data)?.let { _conversationAwareness.tryEmit(it) }
    }

    private fun sendFeatures() {
        val shouldSend = synchronized(handshakeLock) {
            if (featuresSent) false else {
                featuresSent = true
                true
            }
        }
        if (shouldSend) {
            sendPacket(AapProtocol.SET_FEATURES_PACKET)
        }
    }

    private fun ensureNotifyReq() {
        handshakeFallbackJob?.cancel()
        sendFeatures()
        val shouldSend = synchronized(handshakeLock) {
            if (notifySent || !isConnected()) false else {
                notifySent = true
                true
            }
        }
        if (shouldSend) {
            sendPacket(AapProtocol.NOTIFY_REQ_PACKET)
        }
    }

    private fun openL2capSocket(device: BluetoothDevice): BluetoothSocket {
        // Android 16 QPR3+ / 17+ expose Classic L2CAP PSM sockets internally on BluetoothDevice
        for (methodName in listOf("createInsecureL2capSocket", "createL2capSocket")) {
            val result = runCatching {
                val method = BluetoothDevice::class.java.getMethod(methodName, Int::class.javaPrimitiveType)
                method.invoke(device, AapProtocol.AAP_PSM) as BluetoothSocket
            }
            if (result.isSuccess) return result.getOrThrow()
        }
        throw NoSuchMethodException("BluetoothDevice.createInsecureL2capSocket(int) unavailable")
    }

    private fun closeSocket() {
        handshakeFallbackJob?.cancel()
        runCatching { connectingSocket?.close() }
        connectingSocket = null
        runCatching { activeSocket?.close() }
        activeSocket = null
    }

    companion object {
        private const val RETRY_INTERVAL_MS = 3_000L
        private const val HANDSHAKE_FALLBACK_MS = 400L
    }
}
