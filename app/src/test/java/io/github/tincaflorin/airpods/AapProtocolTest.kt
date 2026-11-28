package io.github.tincaflorin.airpods

import io.github.tincaflorin.airpods.protocol.AapProtocol
import io.github.tincaflorin.airpods.protocol.AapProtocol.AirPodsModel
import io.github.tincaflorin.airpods.protocol.AapProtocol.BatterySnapshot
import io.github.tincaflorin.airpods.protocol.AapProtocol.ListeningMode
import io.github.tincaflorin.airpods.protocol.AapProtocol.PodEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AapProtocolTest {
    @Test
    fun parseModesRoundTrip() {
        for (mode in ListeningMode.entries) {
            assertEquals(mode, AapProtocol.parseAapMode(mode.toControlPacket()))
        }
        assertNull(AapProtocol.parseAapMode(byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x09, 0x00, 0x0D, 0x7F)))
    }

    @Test
    fun parseAapBatteryThreePods() {
        val pkt = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x04, 0x00, 0x03,
            0x04, 0x00, 0x50, 0x02, 0x00,
            0x02, 0x00, 0x5A, 0x01, 0x00,
            0x08, 0x00, 0x28, 0x02, 0x00,
        )
        val snapshot = AapProtocol.parseAapBattery(pkt)!!
        assertEquals(PodEntry(80, AapProtocol.STATUS_DISCHARGING), snapshot.left)
        assertEquals(PodEntry(90, AapProtocol.STATUS_CHARGING), snapshot.right)
        assertEquals(PodEntry(40, AapProtocol.STATUS_DISCHARGING), snapshot.casePod)
        assertFalse(snapshot.isBle)
    }

    @Test
    fun parseBleBatteryFlippedAndDisconnected() {
        val flipped = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 0x19
            this[5] = 0x00
            this[6] = 0x89.toByte()
            this[7] = 0x55
        }
        val parsed = AapProtocol.parseBleBattery(flipped)!!
        assertEquals(PodEntry(80, AapProtocol.STATUS_DISCHARGING), parsed.left)
        assertEquals(PodEntry(90, AapProtocol.STATUS_CHARGING), parsed.right)
        assertEquals(PodEntry(50, AapProtocol.STATUS_CHARGING), parsed.casePod)
        assertTrue(parsed.isBle)

        val disconnected = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 0x19
            this[5] = 0x20
            this[6] = 0xF7.toByte()
            this[7] = 0x0F
        }
        val parsedDisc = AapProtocol.parseBleBattery(disconnected)!!
        assertEquals(PodEntry(70, AapProtocol.STATUS_DISCHARGING), parsedDisc.left)
        assertTrue(parsedDisc.right!!.isDisconnected)
        assertTrue(parsedDisc.casePod!!.isDisconnected)
    }

    @Test
    fun parseEarDetectionAndConversationAwareness() {
        assertEquals(
            AapProtocol.EAR_IN_EAR to AapProtocol.EAR_IN_CASE,
            AapProtocol.parseAapEarDetection(byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x06, 0x00, 0x00, 0x02)),
        )
        assertEquals(
            true,
            AapProtocol.parseAapConversationAwareness(AapProtocol.conversationAwarenessPacket(true)),
        )
        assertEquals(
            false,
            AapProtocol.parseAapConversationAwareness(AapProtocol.conversationAwarenessPacket(false)),
        )
    }

    @Test
    fun splitAapPacketsExtractsCoalescedEarAndBatteryFrames() {
        val handshakeAck = byteArrayOf(0x01, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00)
        val earOut = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x06, 0x00,
            AapProtocol.EAR_IN_EAR.toByte(), AapProtocol.EAR_OUT_OF_EAR.toByte(),
        )
        val batteryDischarging = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x04, 0x00, 0x03,
            0x04, 0x01, 0x55, 0x02, 0x01,
            0x02, 0x01, 0x5A, 0x02, 0x01,
            0x08, 0x01, 0x30, 0x01, 0x01,
        )
        val mode = ListeningMode.ANC.toControlPacket()
        val coalesced = handshakeAck + earOut + batteryDischarging + mode

        val frames = AapProtocol.splitAapPackets(coalesced)
        assertEquals(4, frames.size)
        assertEquals(
            AapProtocol.EAR_IN_EAR to AapProtocol.EAR_OUT_OF_EAR,
            AapProtocol.parseAapEarDetection(frames[1]),
        )
        val batt = AapProtocol.parseAapBattery(frames[2])!!
        assertEquals(PodEntry(85, AapProtocol.STATUS_DISCHARGING), batt.left)
        assertEquals(PodEntry(90, AapProtocol.STATUS_DISCHARGING), batt.right)
        assertEquals(PodEntry(48, AapProtocol.STATUS_CHARGING), batt.casePod)
        assertEquals(ListeningMode.ANC, AapProtocol.parseAapMode(frames[3]))
    }

    @Test
    fun clearPodChargingWhenBothEarbudsAreOutOfCase() {
        val chargingSnapshot = BatterySnapshot(
            left = PodEntry(95, AapProtocol.STATUS_CHARGING),
            right = PodEntry(98, AapProtocol.STATUS_CHARGING),
            casePod = PodEntry(60, AapProtocol.STATUS_CHARGING),
            isBle = false,
        )

        // Still in case or closed case (EAR_DISCONNECTED): keep charging state
        assertNull(
            AapProtocol.clearPodChargingIfOutOfCase(
                chargingSnapshot,
                AapProtocol.EAR_IN_EAR to AapProtocol.EAR_IN_CASE,
            ),
        )
        assertNull(
            AapProtocol.clearPodChargingIfOutOfCase(
                chargingSnapshot,
                AapProtocol.EAR_IN_EAR to AapProtocol.EAR_DISCONNECTED,
            ),
        )
        assertNull(
            AapProtocol.parseAapBattery(
                byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00),
            ),
        )

        // Both taken out of case: clear pod charging, keep case charging untouched
        val cleared = AapProtocol.clearPodChargingIfOutOfCase(
            chargingSnapshot,
            AapProtocol.EAR_IN_EAR to AapProtocol.EAR_OUT_OF_EAR,
        )!!
        assertEquals(PodEntry(95, AapProtocol.STATUS_DISCHARGING), cleared.left)
        assertEquals(PodEntry(98, AapProtocol.STATUS_DISCHARGING), cleared.right)
        assertEquals(PodEntry(60, AapProtocol.STATUS_CHARGING), cleared.casePod)
        assertFalse(cleared.left!!.isCharging)
        assertFalse(cleared.right!!.isCharging)
        assertTrue(cleared.casePod!!.isCharging)

        // Already discharging -> returns null (no redundant emission)
        assertNull(
            AapProtocol.clearPodChargingIfOutOfCase(
                cleared,
                AapProtocol.EAR_IN_EAR to AapProtocol.EAR_IN_EAR,
            ),
        )

        // Only one pod charging while both are out of case -> clears only that pod
        val mixed = BatterySnapshot(
            left = PodEntry(70, AapProtocol.STATUS_DISCHARGING),
            right = PodEntry(72, AapProtocol.STATUS_CHARGING),
            casePod = null,
        )
        val clearedMixed = AapProtocol.clearPodChargingIfOutOfCase(
            mixed,
            AapProtocol.EAR_OUT_OF_EAR to AapProtocol.EAR_OUT_OF_EAR,
        )!!
        assertEquals(PodEntry(70, AapProtocol.STATUS_DISCHARGING), clearedMixed.left)
        assertEquals(PodEntry(72, AapProtocol.STATUS_DISCHARGING), clearedMixed.right)
    }

    @Test
    fun listeningModeCyclingAndLabels() {
        assertEquals(ListeningMode.ANC, ListeningMode.OFF.next())
        assertEquals(ListeningMode.TRANSPARENCY, ListeningMode.ANC.next())
        assertEquals(ListeningMode.ADAPTIVE, ListeningMode.TRANSPARENCY.next())
        assertEquals(ListeningMode.OFF, ListeningMode.ADAPTIVE.next())

        assertEquals(ListeningMode.TRANSPARENCY, ListeningMode.fromLabel("transparency"))
        assertEquals(ListeningMode.ANC, ListeningMode.fromLabel("ANC"))
        assertNull(ListeningMode.fromLabel("unknown"))
        assertNull(ListeningMode.fromLabel(null))
    }

    @Test
    fun podEntrySentinelsAndBleNibbles() {
        val level255Charging = PodEntry(255, AapProtocol.STATUS_CHARGING)
        assertTrue(level255Charging.isDisconnected)
        assertFalse(level255Charging.isCharging)

        val statusDisconnected = PodEntry(0, AapProtocol.STATUS_DISCONNECTED)
        assertTrue(statusDisconnected.isDisconnected)
        assertFalse(statusDisconnected.isCharging)

        val fullCharging = PodEntry(100, AapProtocol.STATUS_CHARGING)
        assertFalse(fullCharging.isDisconnected)
        assertTrue(fullCharging.isCharging)

        assertEquals(PodEntry(100, AapProtocol.STATUS_DISCHARGING), AapProtocol.bleNibbleToEntry(10, AapProtocol.STATUS_DISCHARGING))
        assertTrue(AapProtocol.bleNibbleToEntry(11, AapProtocol.STATUS_CHARGING).isDisconnected)
    }

    @Test
    fun parseAapBatteryRespectsCountAndRejectsMalformed() {
        assertNull(AapProtocol.parseAapBattery(byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x04, 0x00, 0x01)))
        assertNull(
            AapProtocol.parseAapBattery(
                byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x04, 0x00, 0x01, 0x7F, 0x01, 0x50, 0x02, 0x01),
            ),
        )

        // count=1 must ignore extra trailing bytes that could mimic another pod entry
        val singlePodWithTrailing = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x04, 0x00, 0x01,
            0x04, 0x01, 0x4B, 0x02, 0x01,
            0x02, 0x01, 0x32, 0x01, 0x01,
        )
        val parsed = AapProtocol.parseAapBattery(singlePodWithTrailing)!!
        assertEquals(PodEntry(75, AapProtocol.STATUS_DISCHARGING), parsed.left)
        assertNull(parsed.right)
        assertNull(parsed.casePod)
    }

    @Test
    fun splitAapPacketsHandlesEmptyUnknownAndFeaturesAck() {
        assertTrue(AapProtocol.splitAapPackets(byteArrayOf()).isEmpty())

        val unknown = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        assertEquals(1, AapProtocol.splitAapPackets(unknown).size)

        val featuresAck = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x2B, 0x00, 0x01, 0x00)
        val convOff = AapProtocol.conversationAwarenessPacket(false)
        val earClosed = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x06, 0x00, 0x00, 0x03)
        val frames = AapProtocol.splitAapPackets(featuresAck + convOff + earClosed)
        assertEquals(3, frames.size)
        assertTrue(frames[0].contentEquals(featuresAck))
        assertEquals(false, AapProtocol.parseAapConversationAwareness(frames[1]))
        assertEquals(0 to AapProtocol.EAR_DISCONNECTED, AapProtocol.parseAapEarDetection(frames[2]))
    }

    @Test
    fun parseBleBatteryRejectsInvalidAndParsesUnflippedDischarging() {
        assertNull(AapProtocol.parseBleBattery(ByteArray(26).apply {
            this[0] = 0x07
            this[1] = 0x19
        }))
        assertNull(AapProtocol.parseBleBattery(ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 0x18
        }))

        val unflipped = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 0x19
            this[5] = 0x20
            this[6] = 0x97.toByte() // podHi=9 (right), podLo=7 (left)
            this[7] = 0x08          // charging bits clear, case=8
        }
        val parsed = AapProtocol.parseBleBattery(unflipped)!!
        assertEquals(PodEntry(70, AapProtocol.STATUS_DISCHARGING), parsed.left)
        assertEquals(PodEntry(90, AapProtocol.STATUS_DISCHARGING), parsed.right)
        assertEquals(PodEntry(80, AapProtocol.STATUS_DISCHARGING), parsed.casePod)
        assertNull(parsed.detectedModel)
    }

    @Test
    fun detectAirPodsModelsFromBleAndMetadata() {
        val pro2Ble = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 0x19
            this[3] = 0x24
            this[4] = 0x20
            this[5] = 0x20
            this[6] = 0x88.toByte()
            this[7] = 0x07
        }
        val pro2Batt = AapProtocol.parseBleBattery(pro2Ble)!!
        assertEquals(AirPodsModel.AIRPODS_PRO_2, pro2Batt.detectedModel)
        assertNull(pro2Batt.headset)

        val maxBle = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 0x19
            this[3] = 0x1F
            this[4] = 0x20
            this[5] = 0x20
            this[6] = 0xF8.toByte()
            this[7] = 0x0F
        }
        val maxBatt = AapProtocol.parseBleBattery(maxBle)!!
        assertEquals(AirPodsModel.AIRPODS_MAX_USBC, maxBatt.detectedModel)
        assertEquals(PodEntry(80, AapProtocol.STATUS_DISCHARGING), maxBatt.headset)

        // AAP metadata packet (04 00 04 00 1D 00 ...) with null-terminated strings
        val metadata = AapProtocol.METADATA_PACKET_HEADER +
            byteArrayOf(0x00, 0x00) +
            "AirPods\u0000A2084\u0000Apple Inc.\u0000SERIAL123\u0000".encodeToByteArray()
        assertEquals(AirPodsModel.AIRPODS_PRO_1, AapProtocol.parseAapMetadataModel(metadata))

        val airpods4Metadata = AapProtocol.METADATA_PACKET_HEADER +
            "AirPods 4\u0000A3053\u0000Apple Inc.\u0000".encodeToByteArray()
        assertEquals(AirPodsModel.AIRPODS_4, AapProtocol.parseAapMetadataModel(airpods4Metadata))

        val airpods4AncMetadata = AapProtocol.METADATA_PACKET_HEADER +
            "AirPods 4\u0000A3056\u0000Apple Inc.\u0000".encodeToByteArray()
        assertEquals(AirPodsModel.AIRPODS_4_ANC, AapProtocol.parseAapMetadataModel(airpods4AncMetadata))

        assertEquals(AirPodsModel.AIRPODS_MAX_LIGHTNING, AapProtocol.modelFromModelNumber("A2096"))
        assertEquals(AirPodsModel.AIRPODS_MAX_USBC, AapProtocol.modelFromModelNumber("A3184"))
        assertNull(AapProtocol.inferModelFromDeviceName("Florin's AirPods Pro"))
        assertEquals(AirPodsModel.AIRPODS_MAX_LIGHTNING, AapProtocol.inferModelFromDeviceName("Florin's AirPods Max"))
    }

    @Test
    fun modelCapabilitiesAndSupportedModeCycling() {
        assertFalse(AirPodsModel.AIRPODS_2.supportsNoiseControl)
        assertFalse(AirPodsModel.AIRPODS_2.supportsConversationAwareness)
        assertNull(AirPodsModel.AIRPODS_2.nextSupportedMode(ListeningMode.ANC))

        assertTrue(AirPodsModel.AIRPODS_PRO_1.supportsNoiseControl)
        assertFalse(AirPodsModel.AIRPODS_PRO_1.supportsConversationAwareness)
        assertEquals(
            listOf(ListeningMode.OFF, ListeningMode.ANC, ListeningMode.TRANSPARENCY),
            AirPodsModel.AIRPODS_PRO_1.supportedModes,
        )
        assertEquals(ListeningMode.OFF, AirPodsModel.AIRPODS_PRO_1.nextSupportedMode(ListeningMode.TRANSPARENCY))
        assertEquals(ListeningMode.OFF, AirPodsModel.AIRPODS_PRO_1.nextSupportedMode(ListeningMode.ADAPTIVE))

        assertTrue(AirPodsModel.AIRPODS_4_ANC.supportsNoiseControl)
        assertTrue(AirPodsModel.AIRPODS_4_ANC.supportsConversationAwareness)
        assertEquals(4, AirPodsModel.AIRPODS_4_ANC.supportedModes.size)

        val maxAapBattery = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x04, 0x00, 0x01,
            0x01, 0x01, 0x50, 0x02, 0x01,
        )
        val parsedMax = AapProtocol.parseAapBattery(maxAapBattery)!!
        assertEquals(PodEntry(80, AapProtocol.STATUS_DISCHARGING), parsedMax.resolveHeadset())
    }

    @Test
    fun parseBleModelCoversAllAirPodsGenerationsAndInvalidInputs() {
        fun blePacketWithModel(hi: Int, lo: Int): ByteArray = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 0x19
            this[3] = hi.toByte()
            this[4] = lo.toByte()
        }

        val expected = mapOf(
            (0x02 to 0x20) to AirPodsModel.AIRPODS_1,
            (0x0F to 0x20) to AirPodsModel.AIRPODS_2,
            (0x13 to 0x20) to AirPodsModel.AIRPODS_3,
            (0x19 to 0x20) to AirPodsModel.AIRPODS_4,
            (0x1B to 0x20) to AirPodsModel.AIRPODS_4_ANC,
            (0x0E to 0x20) to AirPodsModel.AIRPODS_PRO_1,
            (0x14 to 0x20) to AirPodsModel.AIRPODS_PRO_2,
            (0x24 to 0x20) to AirPodsModel.AIRPODS_PRO_2,
            (0x27 to 0x20) to AirPodsModel.AIRPODS_PRO_3,
            (0x0A to 0x20) to AirPodsModel.AIRPODS_MAX_LIGHTNING,
            (0x1F to 0x20) to AirPodsModel.AIRPODS_MAX_USBC,
        )
        for ((bytes, model) in expected) {
            assertEquals(model, AapProtocol.parseBleModel(blePacketWithModel(bytes.first, bytes.second)))
        }

        assertNull(AapProtocol.parseBleModel(blePacketWithModel(0x99, 0x20)))
        assertNull(AapProtocol.parseBleModel(byteArrayOf(0x07, 0x19, 0x01, 0x24)))
        assertNull(AapProtocol.parseBleModel(byteArrayOf(0x07, 0x18, 0x01, 0x24, 0x20)))
    }

    @Test
    fun modelFromModelNumberAndNamePersistenceRoundTrip() {
        val modelCodes = mapOf(
            "A1523" to AirPodsModel.AIRPODS_1,
            "a1722" to AirPodsModel.AIRPODS_1,
            "A1602" to AirPodsModel.AIRPODS_1,
            "A2031" to AirPodsModel.AIRPODS_2,
            "A2032" to AirPodsModel.AIRPODS_2,
            "A1938" to AirPodsModel.AIRPODS_2,
            "A2564" to AirPodsModel.AIRPODS_3,
            "A2565" to AirPodsModel.AIRPODS_3,
            "A2566" to AirPodsModel.AIRPODS_3,
            "A3050" to AirPodsModel.AIRPODS_4,
            "A3053" to AirPodsModel.AIRPODS_4,
            "A3054" to AirPodsModel.AIRPODS_4,
            "A3055" to AirPodsModel.AIRPODS_4_ANC,
            "A3056" to AirPodsModel.AIRPODS_4_ANC,
            "A3057" to AirPodsModel.AIRPODS_4_ANC,
            "A2083" to AirPodsModel.AIRPODS_PRO_1,
            "A2084" to AirPodsModel.AIRPODS_PRO_1,
            "A2190" to AirPodsModel.AIRPODS_PRO_1,
            "A2698" to AirPodsModel.AIRPODS_PRO_2,
            "A2699" to AirPodsModel.AIRPODS_PRO_2,
            "A2700" to AirPodsModel.AIRPODS_PRO_2,
            "A2931" to AirPodsModel.AIRPODS_PRO_2,
            "A3047" to AirPodsModel.AIRPODS_PRO_2,
            "A3048" to AirPodsModel.AIRPODS_PRO_2,
            "A3049" to AirPodsModel.AIRPODS_PRO_2,
            "A2968" to AirPodsModel.AIRPODS_PRO_2,
            " A2096 " to AirPodsModel.AIRPODS_MAX_LIGHTNING,
            "A3184" to AirPodsModel.AIRPODS_MAX_USBC,
        )
        for ((code, model) in modelCodes) {
            assertEquals(model, AapProtocol.modelFromModelNumber(code))
        }
        assertNull(AapProtocol.modelFromModelNumber("A9999"))
        assertNull(AapProtocol.modelFromModelNumber(null))

        for (model in AirPodsModel.entries) {
            assertEquals(model, AirPodsModel.fromName(model.name))
            assertEquals(model, AirPodsModel.fromName(model.name.lowercase()))
        }
        assertNull(AirPodsModel.fromName("NO_SUCH_MODEL"))
        assertNull(AirPodsModel.fromName(null))
    }

    @Test
    fun inferModelFromDeviceNameOnlyMatchesUnambiguousModels() {
        assertEquals(AirPodsModel.AIRPODS_MAX_LIGHTNING, AapProtocol.inferModelFromDeviceName("AirPods Max"))
        assertEquals(AirPodsModel.AIRPODS_PRO_3, AapProtocol.inferModelFromDeviceName("Florin's AirPods Pro 3"))
        assertEquals(AirPodsModel.AIRPODS_PRO_2, AapProtocol.inferModelFromDeviceName("AirPods Pro 2"))
        assertEquals(AirPodsModel.AIRPODS_4_ANC, AapProtocol.inferModelFromDeviceName("AirPods 4 with ANC"))
        assertNull(AapProtocol.inferModelFromDeviceName("AirPods 4"))
        assertNull(AapProtocol.inferModelFromDeviceName("AirPods Pro"))
        assertNull(AapProtocol.inferModelFromDeviceName("AirPods"))
        assertNull(AapProtocol.inferModelFromDeviceName(null))
    }

    @Test
    fun parseAapMetadataModelInsideCoalescedStreamAndRejectsInvalid() {
        val featuresAck = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x2B, 0x00, 0x01, 0x00)
        val metadata = AapProtocol.METADATA_PACKET_HEADER +
            "Florin's AirPods\u0000A3048\u0000Apple Inc.\u0000123456\u00007B21\u0000".encodeToByteArray()
        val mode = ListeningMode.ADAPTIVE.toControlPacket()

        val frames = AapProtocol.splitAapPackets(featuresAck + metadata + mode)
        assertEquals(3, frames.size)
        assertEquals(AirPodsModel.AIRPODS_PRO_2, AapProtocol.parseAapMetadataModel(frames[1]))
        assertEquals(ListeningMode.ADAPTIVE, AapProtocol.parseAapMode(frames[2]))

        // Truncated or missing known model number returns null
        assertNull(AapProtocol.parseAapMetadataModel(AapProtocol.METADATA_PACKET_HEADER))
        assertNull(
            AapProtocol.parseAapMetadataModel(
                AapProtocol.METADATA_PACKET_HEADER + "UnknownPod\u0000A0000\u0000".encodeToByteArray(),
            ),
        )
    }

    @Test
    fun resolveHeadsetPrefersHeadsetThenConnectedLeftThenRight() {
        val headset = PodEntry(88, AapProtocol.STATUS_DISCHARGING)
        val left = PodEntry(60, AapProtocol.STATUS_CHARGING)
        val right = PodEntry(72, AapProtocol.STATUS_DISCHARGING)
        val disconnected = PodEntry(255, AapProtocol.STATUS_DISCONNECTED)

        assertEquals(
            headset,
            BatterySnapshot(left = left, right = right, headset = headset).resolveHeadset(),
        )
        assertEquals(
            left,
            BatterySnapshot(left = left, right = right, headset = disconnected).resolveHeadset(),
        )
        assertEquals(
            right,
            BatterySnapshot(left = disconnected, right = right, headset = null).resolveHeadset(),
        )
        assertEquals(
            disconnected,
            BatterySnapshot(left = disconnected, right = null, headset = null).resolveHeadset(),
        )
        assertNull(BatterySnapshot().resolveHeadset())

        // AirPods Max BLE packet reporting battery on the right nibble with left disconnected
        val maxRightNibbleBle = ByteArray(27).apply {
            this[0] = 0x07
            this[1] = 0x19
            this[3] = 0x0A
            this[4] = 0x20
            this[5] = 0x00 // flipped: podHi=left, podLo=right
            this[6] = 0xF6.toByte() // left=disconnected, right=60%
            this[7] = 0x1F // chgLo=charging, case=disconnected
        }
        val maxParsed = AapProtocol.parseBleBattery(maxRightNibbleBle)!!
        assertEquals(AirPodsModel.AIRPODS_MAX_LIGHTNING, maxParsed.detectedModel)
        assertEquals(PodEntry(60, AapProtocol.STATUS_CHARGING), maxParsed.headset)
        assertEquals(PodEntry(60, AapProtocol.STATUS_CHARGING), maxParsed.resolveHeadset())
    }

    @Test
    fun allAirPodsModelsCapabilityMatrixAndNextMode() {
        val nonAncModels = listOf(
            AirPodsModel.AIRPODS_1,
            AirPodsModel.AIRPODS_2,
            AirPodsModel.AIRPODS_3,
            AirPodsModel.AIRPODS_4,
        )
        for (model in nonAncModels) {
            assertFalse(model.supportsNoiseControl)
            assertFalse(model.supportsConversationAwareness)
            assertFalse(model.isHeadset)
            assertNull(model.nextSupportedMode(null))
        }

        val threeModeModels = listOf(
            AirPodsModel.AIRPODS_PRO_1,
            AirPodsModel.AIRPODS_MAX_LIGHTNING,
            AirPodsModel.AIRPODS_MAX_USBC,
        )
        for (model in threeModeModels) {
            assertTrue(model.supportsNoiseControl)
            assertFalse(model.supportsConversationAwareness)
            assertEquals(ListeningMode.OFF, model.nextSupportedMode(null))
            assertEquals(ListeningMode.ANC, model.nextSupportedMode(ListeningMode.OFF))
            assertEquals(ListeningMode.TRANSPARENCY, model.nextSupportedMode(ListeningMode.ANC))
            assertEquals(ListeningMode.OFF, model.nextSupportedMode(ListeningMode.TRANSPARENCY))
        }
        assertTrue(AirPodsModel.AIRPODS_MAX_LIGHTNING.isHeadset)
        assertTrue(AirPodsModel.AIRPODS_MAX_USBC.isHeadset)

        val fullModels = listOf(
            AirPodsModel.AIRPODS_4_ANC,
            AirPodsModel.AIRPODS_PRO_2,
            AirPodsModel.AIRPODS_PRO_3,
            AirPodsModel.UNKNOWN,
        )
        for (model in fullModels) {
            assertTrue(model.supportsNoiseControl)
            assertTrue(model.supportsConversationAwareness)
            assertFalse(model.isHeadset)
            assertEquals(ListeningMode.ADAPTIVE, model.nextSupportedMode(ListeningMode.TRANSPARENCY))
            assertEquals(ListeningMode.OFF, model.nextSupportedMode(ListeningMode.ADAPTIVE))
        }
    }
}
