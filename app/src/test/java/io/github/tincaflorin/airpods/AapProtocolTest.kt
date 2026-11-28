package io.github.tincaflorin.airpods

import io.github.tincaflorin.airpods.protocol.AapProtocol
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
    }
}
