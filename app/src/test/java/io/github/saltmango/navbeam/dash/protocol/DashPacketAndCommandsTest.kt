package io.github.saltmango.navbeam.dash.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class DashPacketAndCommandsTest {

    @Test
    fun packetBuildAndPatchSeq_useExplicitProtocolHeaderAndMagic() {
        val profile = DashTestProfiles.testProfile()

        val pkt = DashPacket.build(profile.protocol, DashPacket.tlv(0x08, 0x04, 0x01))
        val patched = DashPacket.patchSeq(pkt, 0x2A, profile.protocol)

        // outer_len (2B) + seg_count (2B) + fixedHeader (8B) + magic (4B) + seq (1B) + TLV (5B) = 22B
        assertEquals(22, patched.size)
        assertEquals(0x00, patched[0].toInt() and 0xFF)
        assertEquals(22, patched[1].toInt() and 0xFF)
        assertEquals(0x00, patched[2].toInt() and 0xFF)
        assertEquals(2, patched[3].toInt() and 0xFF)

        assertArrayEquals(
            byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
            patched.copyOfRange(4, 12)
        )
        assertEquals("TEST", String(patched.copyOfRange(12, 16), Charsets.US_ASCII))
        assertEquals(0x2A, patched[16].toInt() and 0xFF)
    }

    @Test
    fun parseIncoming_usesConfiguredHeaderOffset() {
        val raw = byteArrayOf(
            0x00, 15,
            0x00, 1,
            0xAA.toByte(), 0xBB.toByte(),
            0x03, 0x01, 0x00, 0x01, 0x14
        )
        val tlvs = DashPacket.parseIncoming(raw, headerOffset = 6)
        assertEquals(1, tlvs.size)
        assertEquals(0x03, tlvs[0].type)
        assertEquals(0x01, tlvs[0].sub)
        assertArrayEquals(byteArrayOf(0x14), tlvs[0].value)
    }

    @Test
    fun parseIncoming_capsMaximumParsedTlvs() {
        val tlvCount = 100
        val out = ByteArrayOutputStream()
        out.write(0); out.write(0)
        out.write(0); out.write(tlvCount)
        out.write(ByteArray(4))
        repeat(tlvCount) {
            out.write(0x03); out.write(0x01); out.write(0x00); out.write(0x01); out.write(0x14)
        }
        val parsed = DashPacket.parseIncoming(out.toByteArray(), headerOffset = 8)
        assertEquals(DashPacket.MAX_INCOMING_TLVS, parsed.size)
    }

    @Test
    fun commandsAndRouteCard_drivenByExplicitProfileConfig() {
        val profile = DashTestProfiles.testProfile()

        val burst = DashCommands.initialBurst(profile, hostname = "RiderPhone")
        assertEquals(2, burst.size)
        assertTrue(DashPacket.indexOfBytes(burst[1], byteArrayOf(0x00, 0x09, 0x00, 0x01, 0x7F)) >= 0)

        val hb = DashCommands.heartbeat(profile, tempC = 25)
        assertTrue(DashPacket.indexOfBytes(hb, byteArrayOf(0x00, 0x08, 0x00, 0x01, 0x23)) >= 0)

        val pkt = DashCommands.routeCard(profile, "TestDest", projectionOn = true, primaryDist = 0x0123)
        val target = byteArrayOf(0x10, 0x04, 0x00, 0x02, 0x01, 0x23)
        assertTrue(
            "routeCard with primaryDist must use configured primaryDistTag",
            DashPacket.indexOfBytes(pkt, target) >= 0
        )
    }
}
