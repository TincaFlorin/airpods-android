package io.github.tincaflorin.airpods.protocol

/**
 * Pure-Kotlin Apple Accessory Protocol (AAP) and BLE Proximity Pairing constants & parsers.
 * Mirrors `protocol.py` from the Linux desktop controller with zero Android framework imports
 * so all packet parsing can be unit-tested on the JVM.
 */
object AapProtocol {
    const val AAP_PSM = 0x1001
    const val APPLE_MANUFACTURER_ID = 0x004C

    val BLE_PROXIMITY_PREFIX = byteArrayOf(0x07, 0x19)
    val BATTERY_PACKET_HEADER = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x04, 0x00)
    val EAR_DETECTION_HEADER = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x06, 0x00)
    val MODE_PACKET_HEADER = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x09, 0x00, 0x0D)
    val CONVERSATION_PACKET_HEADER = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x09, 0x00, 0x28)
    val METADATA_PACKET_HEADER = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x1D, 0x00)
    val HANDSHAKE_ACK_HEADER = byteArrayOf(0x01, 0x00, 0x04, 0x00)
    val FEATURES_ACK_HEADER = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x2B, 0x00)
    private val AAP_PACKET_PREFIX = byteArrayOf(0x04, 0x00, 0x04, 0x00)

    val HANDSHAKE_PACKET = byteArrayOf(
        0x00, 0x00, 0x04, 0x00, 0x01, 0x00, 0x02, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
    )
    val SET_FEATURES_PACKET = byteArrayOf(
        0x04, 0x00, 0x04, 0x00, 0x4D, 0x00, 0xFF.toByte(), 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
    )
    val NOTIFY_REQ_PACKET = byteArrayOf(
        0x04, 0x00, 0x04, 0x00, 0x0F, 0x00,
        0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
    )

    const val POD_HEADSET = 1
    const val POD_RIGHT = 2
    const val POD_LEFT = 4
    const val POD_CASE = 8

    const val STATUS_CHARGING = 1
    const val STATUS_DISCHARGING = 2
    const val STATUS_DISCONNECTED = 4

    const val EAR_IN_EAR = 0
    const val EAR_OUT_OF_EAR = 1
    const val EAR_IN_CASE = 2
    const val EAR_DISCONNECTED = 3

    enum class ListeningMode(val byteCode: Byte, val label: String) {
        OFF(0x01, "Off"),
        ANC(0x02, "ANC"),
        TRANSPARENCY(0x03, "Transparency"),
        ADAPTIVE(0x04, "Adaptive");

        fun toControlPacket(): ByteArray = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x09, 0x00, 0x0D, byteCode, 0x00, 0x00, 0x00,
        )

        fun next(): ListeningMode {
            val all = entries
            return all[(ordinal + 1) % all.size]
        }

        companion object {
            fun fromByte(code: Byte): ListeningMode? =
                entries.firstOrNull { it.byteCode == code }

            fun fromLabel(label: String?): ListeningMode? =
                entries.firstOrNull { it.label.equals(label, ignoreCase = true) }
        }
    }

    enum class AirPodsModel(
        val displayName: String,
        val supportedModes: List<ListeningMode>,
        val supportsConversationAwareness: Boolean,
        val isHeadset: Boolean = false,
    ) {
        AIRPODS_1(
            displayName = "AirPods (1st gen)",
            supportedModes = emptyList(),
            supportsConversationAwareness = false,
        ),
        AIRPODS_2(
            displayName = "AirPods (2nd gen)",
            supportedModes = emptyList(),
            supportsConversationAwareness = false,
        ),
        AIRPODS_3(
            displayName = "AirPods (3rd gen)",
            supportedModes = emptyList(),
            supportsConversationAwareness = false,
        ),
        AIRPODS_4(
            displayName = "AirPods 4",
            supportedModes = emptyList(),
            supportsConversationAwareness = false,
        ),
        AIRPODS_4_ANC(
            displayName = "AirPods 4 (ANC)",
            supportedModes = listOf(
                ListeningMode.OFF,
                ListeningMode.ANC,
                ListeningMode.TRANSPARENCY,
                ListeningMode.ADAPTIVE,
            ),
            supportsConversationAwareness = true,
        ),
        AIRPODS_PRO_1(
            displayName = "AirPods Pro",
            supportedModes = listOf(
                ListeningMode.OFF,
                ListeningMode.ANC,
                ListeningMode.TRANSPARENCY,
            ),
            supportsConversationAwareness = false,
        ),
        AIRPODS_PRO_2(
            displayName = "AirPods Pro 2",
            supportedModes = listOf(
                ListeningMode.OFF,
                ListeningMode.ANC,
                ListeningMode.TRANSPARENCY,
                ListeningMode.ADAPTIVE,
            ),
            supportsConversationAwareness = true,
        ),
        AIRPODS_PRO_3(
            displayName = "AirPods Pro 3",
            supportedModes = listOf(
                ListeningMode.OFF,
                ListeningMode.ANC,
                ListeningMode.TRANSPARENCY,
                ListeningMode.ADAPTIVE,
            ),
            supportsConversationAwareness = true,
        ),
        AIRPODS_MAX_LIGHTNING(
            displayName = "AirPods Max",
            supportedModes = listOf(
                ListeningMode.OFF,
                ListeningMode.ANC,
                ListeningMode.TRANSPARENCY,
            ),
            supportsConversationAwareness = false,
            isHeadset = true,
        ),
        AIRPODS_MAX_USBC(
            displayName = "AirPods Max (USB-C)",
            supportedModes = listOf(
                ListeningMode.OFF,
                ListeningMode.ANC,
                ListeningMode.TRANSPARENCY,
            ),
            supportsConversationAwareness = false,
            isHeadset = true,
        ),
        UNKNOWN(
            displayName = "AirPods",
            supportedModes = ListeningMode.entries,
            supportsConversationAwareness = true,
        );

        val supportsNoiseControl: Boolean get() = supportedModes.isNotEmpty()

        fun nextSupportedMode(current: ListeningMode?): ListeningMode? {
            if (supportedModes.isEmpty()) return null
            val idx = supportedModes.indexOf(current)
            return if (idx < 0) supportedModes.first() else supportedModes[(idx + 1) % supportedModes.size]
        }

        companion object {
            fun fromName(name: String?): AirPodsModel? =
                entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        }
    }

    data class PodEntry(val level: Int, val status: Int) {
        val isCharging: Boolean get() = status == STATUS_CHARGING && level <= 100
        val isDisconnected: Boolean get() = status == STATUS_DISCONNECTED || level > 100
    }

    data class BatterySnapshot(
        val left: PodEntry? = null,
        val right: PodEntry? = null,
        val casePod: PodEntry? = null,
        val headset: PodEntry? = null,
        val isBle: Boolean = false,
        val detectedModel: AirPodsModel? = null,
    ) {
        fun resolveHeadset(): PodEntry? =
            headset?.takeIf { !it.isDisconnected }
                ?: left?.takeIf { !it.isDisconnected }
                ?: right?.takeIf { !it.isDisconnected }
                ?: headset
                ?: left
                ?: right

        /** Formats a concise human-readable battery summary for notifications and Quick Settings UI. */
        fun formatSummary(isHeadset: Boolean): String {
            fun fmt(name: String, entry: PodEntry?): String = when {
                entry == null || entry.isDisconnected -> "$name: —"
                entry.isCharging -> "$name: ${entry.level}% ⚡"
                else -> "$name: ${entry.level}%"
            }
            return if (isHeadset) {
                fmt("Battery", resolveHeadset())
            } else {
                "${fmt("L", left)} · ${fmt("R", right)} · ${fmt("Case", casePod)}"
            }
        }
    }

    fun conversationAwarenessPacket(enabled: Boolean): ByteArray = byteArrayOf(
        0x04, 0x00, 0x04, 0x00, 0x09, 0x00, 0x28, if (enabled) 0x01 else 0x02, 0x00, 0x00, 0x00,
    )

    fun bleNibbleToEntry(nibble: Int, chargingStatus: Int): PodEntry {
        if (nibble > 10) return PodEntry(255, STATUS_DISCONNECTED)
        return PodEntry(minOf(nibble * 10, 100), chargingStatus)
    }

    fun parseBleModel(raw: ByteArray): AirPodsModel? {
        if (raw.size < 5 || !raw.startsWith(BLE_PROXIMITY_PREFIX)) return null
        val modelId = ((raw[3].toInt() and 0xFF) shl 8) or (raw[4].toInt() and 0xFF)
        return when (modelId) {
            0x0220 -> AirPodsModel.AIRPODS_1
            0x0F20 -> AirPodsModel.AIRPODS_2
            0x1320 -> AirPodsModel.AIRPODS_3
            0x1920 -> AirPodsModel.AIRPODS_4
            0x1B20 -> AirPodsModel.AIRPODS_4_ANC
            0x0E20 -> AirPodsModel.AIRPODS_PRO_1
            0x1420, 0x2420 -> AirPodsModel.AIRPODS_PRO_2
            0x2720 -> AirPodsModel.AIRPODS_PRO_3
            0x0A20 -> AirPodsModel.AIRPODS_MAX_LIGHTNING
            0x1F20 -> AirPodsModel.AIRPODS_MAX_USBC
            else -> null
        }
    }

    fun modelFromModelNumber(modelNumber: String?): AirPodsModel? =
        when (modelNumber?.trim()?.uppercase()) {
            "A1523", "A1722", "A1602" -> AirPodsModel.AIRPODS_1
            "A2031", "A2032", "A1938" -> AirPodsModel.AIRPODS_2
            "A2564", "A2565", "A2566" -> AirPodsModel.AIRPODS_3
            "A3050", "A3053", "A3054" -> AirPodsModel.AIRPODS_4
            "A3055", "A3056", "A3057" -> AirPodsModel.AIRPODS_4_ANC
            "A2083", "A2084", "A2190" -> AirPodsModel.AIRPODS_PRO_1
            "A2698", "A2699", "A2700", "A2931", "A3047", "A3048", "A3049", "A2968" ->
                AirPodsModel.AIRPODS_PRO_2
            "A2096" -> AirPodsModel.AIRPODS_MAX_LIGHTNING
            "A3184" -> AirPodsModel.AIRPODS_MAX_USBC
            else -> null
        }

    fun inferModelFromDeviceName(name: String?): AirPodsModel? {
        val lower = name?.lowercase().orEmpty()
        return when {
            lower.contains("airpods max") -> AirPodsModel.AIRPODS_MAX_LIGHTNING
            lower.contains("airpods pro 3") -> AirPodsModel.AIRPODS_PRO_3
            lower.contains("airpods pro 2") -> AirPodsModel.AIRPODS_PRO_2
            lower.contains("airpods 4") && lower.contains("anc") -> AirPodsModel.AIRPODS_4_ANC
            else -> null
        }
    }

    fun parseAapMetadataModel(data: ByteArray): AirPodsModel? {
        if (!data.startsWith(METADATA_PACKET_HEADER) || data.size <= METADATA_PACKET_HEADER.size) {
            return null
        }
        val ascii = StringBuilder()
        for (idx in METADATA_PACKET_HEADER.size until data.size) {
            val b = data[idx].toInt() and 0xFF
            ascii.append(if (b in 0x20..0x7E) b.toChar() else ' ')
        }
        val matches = MODEL_NUMBER_REGEX.findAll(ascii.toString())
        for (match in matches) {
            modelFromModelNumber(match.value)?.let { return it }
        }
        return null
    }

    fun parseBleBattery(raw: ByteArray): BatterySnapshot? {
        if (raw.size < 27 || !raw.startsWith(BLE_PROXIMITY_PREFIX)) return null

        val b5 = raw[5].toInt() and 0xFF
        val b6 = raw[6].toInt() and 0xFF
        val b7 = raw[7].toInt() and 0xFF

        val flipped = (b5 and 0x20) == 0
        val podHi = (b6 ushr 4) and 0x0F
        val podLo = b6 and 0x0F
        val chgHi = if ((b7 and 0x20) != 0) STATUS_CHARGING else STATUS_DISCHARGING
        val chgLo = if ((b7 and 0x10) != 0) STATUS_CHARGING else STATUS_DISCHARGING

        val (leftLvl, leftChg) = if (flipped) podHi to chgHi else podLo to chgLo
        val (rightLvl, rightChg) = if (flipped) podLo to chgLo else podHi to chgHi
        val caseLvl = b7 and 0x0F
        val caseChg = if ((b7 and 0x40) != 0) STATUS_CHARGING else STATUS_DISCHARGING

        val left = bleNibbleToEntry(leftLvl, leftChg)
        val right = bleNibbleToEntry(rightLvl, rightChg)
        val casePod = bleNibbleToEntry(caseLvl, caseChg)
        val model = parseBleModel(raw)
        val headset = if (model?.isHeadset == true) {
            left.takeIf { !it.isDisconnected } ?: right.takeIf { !it.isDisconnected }
        } else {
            null
        }

        return BatterySnapshot(
            left = left,
            right = right,
            casePod = casePod,
            headset = headset,
            isBle = true,
            detectedModel = model,
        )
    }

    fun parseAapBattery(data: ByteArray): BatterySnapshot? {
        if (!data.startsWith(BATTERY_PACKET_HEADER) || data.size < 12) return null
        val count = data[6].toInt() and 0xFF
        if (count == 0) return null
        val limit = minOf(data.size, 7 + count * 5)
        val pods = mutableMapOf<Int, PodEntry>()
        var i = 7
        while (i <= limit - 5) {
            val podId = data[i].toInt() and 0xFF
            val level = data[i + 2].toInt() and 0xFF
            val status = data[i + 3].toInt() and 0xFF
            pods[podId] = PodEntry(level, status)
            i += 5
        }
        val left = pods[POD_LEFT]
        val right = pods[POD_RIGHT]
        val casePod = pods[POD_CASE]
        val headset = pods[POD_HEADSET]
        if (left == null && right == null && casePod == null && headset == null) return null
        return BatterySnapshot(
            left = left,
            right = right,
            casePod = casePod,
            headset = headset,
            isBle = false,
        )
    }

    /**
     * Clears stale pod `STATUS_CHARGING` flags when ear detection confirms both earbuds are
     * physically out of the case (`EAR_IN_EAR` or `EAR_OUT_OF_EAR`), leaving case charging intact.
     */
    fun clearPodChargingIfOutOfCase(
        snapshot: BatterySnapshot,
        ears: Pair<Int, Int>,
    ): BatterySnapshot? {
        if (!isOutOfCase(ears.first) || !isOutOfCase(ears.second)) return null
        val leftNeedsClear = snapshot.left?.isCharging == true
        val rightNeedsClear = snapshot.right?.isCharging == true
        if (!leftNeedsClear && !rightNeedsClear) return null
        return snapshot.copy(
            left = if (leftNeedsClear) snapshot.left!!.copy(status = STATUS_DISCHARGING) else snapshot.left,
            right = if (rightNeedsClear) snapshot.right!!.copy(status = STATUS_DISCHARGING) else snapshot.right,
        )
    }

    /**
     * Splits coalesced AAP frames from a single L2CAP read into individual packet slices.
     */
    fun splitAapPackets(data: ByteArray): List<ByteArray> {
        if (data.isEmpty()) return emptyList()
        if (!hasPacketHeaderAt(data, 0)) return listOf(data)

        val packets = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < data.size) {
            val knownLen = expectedFrameLength(data, offset)
            val nextOffset = if (
                knownLen != null &&
                offset + knownLen <= data.size &&
                (offset + knownLen == data.size || data.startsWithAt(AAP_PACKET_PREFIX, offset + knownLen))
            ) {
                offset + knownLen
            } else {
                findNextPacketHeader(data, offset + 4) ?: data.size
            }
            packets.add(data.copyOfRange(offset, nextOffset))
            offset = nextOffset
        }
        return packets
    }

    private fun isOutOfCase(earState: Int): Boolean =
        earState == EAR_IN_EAR || earState == EAR_OUT_OF_EAR

    private fun expectedFrameLength(data: ByteArray, offset: Int): Int? = when {
        data.startsWithAt(BATTERY_PACKET_HEADER, offset) && offset + 7 <= data.size -> {
            val count = data[offset + 6].toInt() and 0xFF
            if (count > 0) 7 + count * 5 else null
        }
        data.startsWithAt(EAR_DETECTION_HEADER, offset) -> 8
        data.startsWithAt(MODE_PACKET_HEADER, offset) ||
            data.startsWithAt(CONVERSATION_PACKET_HEADER, offset) -> 11
        else -> null
    }

    private fun findNextPacketHeader(data: ByteArray, fromIndex: Int): Int? {
        for (i in fromIndex..data.size - 4) {
            if (data.startsWithAt(AAP_PACKET_PREFIX, i)) return i
        }
        return null
    }

    private fun hasPacketHeaderAt(data: ByteArray, offset: Int): Boolean =
        data.startsWithAt(AAP_PACKET_PREFIX, offset) ||
            data.startsWithAt(HANDSHAKE_ACK_HEADER, offset)

    fun parseAapMode(data: ByteArray): ListeningMode? {
        if (!data.startsWith(MODE_PACKET_HEADER) || data.size < 8) return null
        return ListeningMode.fromByte(data[7])
    }

    fun parseAapEarDetection(data: ByteArray): Pair<Int, Int>? {
        if (!data.startsWith(EAR_DETECTION_HEADER) || data.size < 8) return null
        return (data[6].toInt() and 0xFF) to (data[7].toInt() and 0xFF)
    }

    fun parseAapConversationAwareness(data: ByteArray): Boolean? {
        if (!data.startsWith(CONVERSATION_PACKET_HEADER) || data.size < 8) return null
        return when (data[7].toInt() and 0xFF) {
            1 -> true
            2 -> false
            else -> null
        }
    }

    fun ByteArray.startsWith(prefix: ByteArray): Boolean = startsWithAt(prefix, 0)

    private val MODEL_NUMBER_REGEX = Regex("\\bA\\d{4}\\b")

    private fun ByteArray.startsWithAt(prefix: ByteArray, offset: Int): Boolean {
        if (offset < 0 || size - offset < prefix.size) return false
        for (idx in prefix.indices) {
            if (this[offset + idx] != prefix[idx]) return false
        }
        return true
    }
}
