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
    }
}
