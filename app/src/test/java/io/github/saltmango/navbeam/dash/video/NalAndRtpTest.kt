package io.github.saltmango.navbeam.dash.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NalAndRtpTest {

    @Test
    fun nalProcessor_respectsFlagsAndLevelIdc() {
        val bundledOut = mutableListOf<Pair<ByteArray, Boolean>>()
        val bundledProc = NalProcessor(
            prependSpsPpsToIdr = true,
            forceSpsBaseline = true,
            dropSeiAndAud = true,
            h264LevelIdc = NalProcessor.levelIdcFromString("3.1"),
        ) { nal, isKey -> bundledOut += nal to isKey }

        // Annex-B with SEI (6), AUD (9), SPS (7), PPS (8), IDR (5)
        val stream = byteArrayOf(
            0, 0, 0, 1, 0x06, 0x01,
            0, 0, 0, 1, 0x09, 0x10,
            0, 0, 0, 1, 0x67, 0x42, 0xC0.toByte(), 0x29,
            0, 0, 0, 1, 0x68, 0xCE.toByte(),
            0, 0, 0, 1, 0x65, 0x88.toByte(),
        )
        bundledProc.process(stream)
        assertEquals(1, bundledOut.size)
        assertTrue(bundledOut[0].second)
        assertEquals(0x00, bundledOut[0].first[2].toInt() and 0xFF)
        assertEquals(31, bundledOut[0].first[3].toInt() and 0xFF)
        val expectedBundled = byteArrayOf(
            0x67, 0x42, 0x00, 31,
            0, 0, 0, 1, 0x68, 0xCE.toByte(),
            0, 0, 0, 1, 0x65, 0x88.toByte(),
        )
        assertTrue(expectedBundled.contentEquals(bundledOut[0].first))

        val standaloneOut = mutableListOf<Pair<ByteArray, Boolean>>()
        val standaloneProc = NalProcessor(
            prependSpsPpsToIdr = false,
            forceSpsBaseline = false,
            dropSeiAndAud = false,
            h264LevelIdc = NalProcessor.levelIdcFromString("4.0"),
        ) { nal, isKey -> standaloneOut += nal to isKey }

        standaloneProc.process(stream)
        assertEquals(5, standaloneOut.size)
        assertEquals(0xC0, standaloneOut[2].first[2].toInt() and 0xFF)
        assertEquals(0x29, standaloneOut[2].first[3].toInt() and 0xFF)
        assertTrue(standaloneOut[4].second)
    }

    @Test
    fun rtpPacketizer_usesConfiguredPayloadTypeAndMtu() {
        val packets = mutableListOf<ByteArray>()
        val packetizer = RtpPacketizer(maxPayload = 300, payloadType = 102) { buf, len ->
            packets += buf.copyOf(len)
        }
        val nal = ByteArray(700) { idx -> (idx and 0xFF).toByte() }.apply {
            this[0] = 0x65
        }
        packetizer.packetize(nal, endOfAU = true, wallClockMs = 100L)

        assertEquals(3, packets.size)
        assertEquals(102, packets[0][1].toInt() and 0xFF)
        assertEquals(102, packets[1][1].toInt() and 0xFF)
        assertEquals(0x80 or 102, packets[2][1].toInt() and 0xFF)
        assertTrue(packets.all { it.size <= 312 })
    }

    @Test
    fun nalProcessor_zeroCopySliceMatchesByteArrayPacketizationWithThreeByteStartCodes() {
        val payloadA = ByteArray(600) { idx -> (idx and 0xFF).toByte() }.apply { this[0] = 0x41 }
        val annexB = byteArrayOf(0, 0, 1, 0x06, 0x01, 0, 0, 1) + payloadA

        val directPackets = mutableListOf<ByteArray>()
        val slicePackets = mutableListOf<ByteArray>()
        val directRtp = RtpPacketizer(maxPayload = 260, payloadType = 96) { buf, len ->
            directPackets += buf.copyOf(len)
        }
        val sliceRtp = RtpPacketizer(maxPayload = 260, payloadType = 96) { buf, len ->
            slicePackets += buf.copyOf(len)
        }

        NalProcessor(
            prependSpsPpsToIdr = false,
            forceSpsBaseline = false,
            dropSeiAndAud = true,
            h264LevelIdc = 41,
            onNal = { nal, _ -> directRtp.packetize(nal, endOfAU = true, wallClockMs = 250L) },
        ).process(annexB)

        NalProcessor(
            prependSpsPpsToIdr = false,
            forceSpsBaseline = false,
            dropSeiAndAud = true,
            h264LevelIdc = 41,
            onNalSlice = { buf, off, len, _ ->
                sliceRtp.packetize(buf, off, len, endOfAU = true, wallClockMs = 250L)
            },
            onNal = { _, _ -> },
        ).process(annexB)

        assertEquals(directPackets.size, slicePackets.size)
        assertEquals(3, slicePackets.size)
        for (i in directPackets.indices) {
            // Skip RTP header seq/ssrc/ts (bytes 0..11) and verify marker + FU-A payload bytes match.
            assertEquals(directPackets[i][1], slicePackets[i][1])
            assertTrue(
                directPackets[i].copyOfRange(12, directPackets[i].size)
                    .contentEquals(slicePackets[i].copyOfRange(12, slicePackets[i].size)),
            )
        }
    }
}
