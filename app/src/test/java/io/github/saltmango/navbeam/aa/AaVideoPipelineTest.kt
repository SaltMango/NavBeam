package io.github.saltmango.navbeam.aa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AaVideoPipelineTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private class SpsBits {
        private val bits = StringBuilder()
        fun bit(b: Int) = apply { bits.append(if (b != 0) '1' else '0') }
        fun u(value: Int, count: Int) = apply { for (i in count - 1 downTo 0) bit((value shr i) and 1) }
        fun ue(value: Int) = apply {
            val code = value + 1
            val len = 32 - Integer.numberOfLeadingZeros(code)
            repeat(len - 1) { bit(0) }
            u(code, len)
        }

        fun se(value: Int) = ue(if (value > 0) 2 * value - 1 else -2 * value)

        var lengthBeforeStop = 0
            private set

        fun bytes(): ByteArray {
            lengthBeforeStop = bits.length
            bit(1)
            while (bits.length % 8 != 0) bit(0)
            return ByteArray(bits.length / 8) { bits.substring(it * 8, it * 8 + 8).toInt(2).toByte() }
        }
    }

    private fun buildSps(
        widthMbs: Int,
        heightMapUnits: Int,
        profile: Int = 66,
        frameMbsOnly: Boolean = true,
        crop: List<Int>? = null,
        chroma: Int = 1,
        pocType: Int = 0,
        pocOffsets: List<Int> = emptyList(),
        scaling: (SpsBits) -> Unit = { it.bit(0) },
    ): Pair<ByteArray, Int> {
        val b = SpsBits().u(0x67, 8).u(profile, 8).u(0, 8).u(40, 8).ue(0)
        if (profile in listOf(100, 110, 122, 244, 44, 83, 86, 118, 128)) {
            b.ue(chroma)
            if (chroma == 3) b.bit(0)
            b.ue(0).ue(0).bit(0)
            scaling(b)
        }
        b.ue(0).ue(pocType)
        if (pocType == 0) b.ue(0)
        if (pocType == 1) {
            b.bit(0).se(-3).se(2).ue(pocOffsets.size)
            pocOffsets.forEach { b.se(it) }
        }
        b.ue(1).bit(0).ue(widthMbs - 1).ue(heightMapUnits - 1)
        b.bit(if (frameMbsOnly) 1 else 0)
        if (!frameMbsOnly) b.bit(0)
        b.bit(1)
        if (crop == null) {
            b.bit(0)
        } else {
            b.bit(1)
            crop.forEach { b.ue(it) }
        }
        b.bit(0)
        val raw = b.bytes()
        return raw to (b.lengthBeforeStop - 1)
    }

    @Test
    fun `VideoDecoder pure rules classify config NALs, chip quirks, frame limits, fps, and restarts`() {
        val sps4 = bytes(0, 0, 0, 1, 0x67, 1, 2, 3)
        val pps4 = bytes(0, 0, 0, 1, 0x68, 1, 2, 3)
        val sps3 = bytes(0, 0, 1, 0x67, 1, 2, 3, 4)
        val idr = bytes(0, 0, 0, 1, 0x65, 1, 2, 3)
        val pSlice = bytes(0, 0, 0, 1, 0x41, 1, 2, 3)

        assertTrue(VideoDecoder.isCodecConfigData(sps4, 0, sps4.size))
        assertTrue(VideoDecoder.isCodecConfigData(pps4, 0, pps4.size))
        assertTrue(VideoDecoder.isCodecConfigData(sps3, 0, sps3.size))
        assertFalse(VideoDecoder.isCodecConfigData(idr, 0, idr.size))
        assertFalse(VideoDecoder.isCodecConfigData(pSlice, 0, pSlice.size))
        assertFalse(VideoDecoder.isCodecConfigData(bytes(0, 0, 0, 1), 0, 4))

        val late = ByteArray(40) { 7 } + sps4
        assertFalse(VideoDecoder.isCodecConfigData(late, 0, late.size))
        assertTrue(VideoDecoder.isCodecConfigData(bytes(9, 9) + sps4, 2, sps4.size))

        assertTrue(VideoDecoder.alwaysFlagsConfig("OMX.rk.video_decoder.avc"))
        assertTrue(VideoDecoder.alwaysFlagsConfig("OMX.ALLWINNER.VIDEO.DECODER.AVC"))
        assertTrue(VideoDecoder.alwaysFlagsConfig("OMX.tcc.avc"))
        assertFalse(VideoDecoder.alwaysFlagsConfig("c2.qti.avc.decoder"))
        assertFalse(VideoDecoder.alwaysFlagsConfig(null))

        assertTrue(VideoDecoder.flagsAsConfig(isConfig = true, alwaysFlags = false, configured = false))
        assertTrue(VideoDecoder.flagsAsConfig(isConfig = true, alwaysFlags = true, configured = true))
        assertFalse(VideoDecoder.flagsAsConfig(isConfig = true, alwaysFlags = false, configured = true))
        assertFalse(VideoDecoder.flagsAsConfig(isConfig = false, alwaysFlags = true, configured = false))

        assertFalse(VideoDecoder.tooBig(100, 100))
        assertTrue(VideoDecoder.tooBig(101, 100))

        assertFalse(VideoDecoder.fpsWindowOver(999))
        assertTrue(VideoDecoder.fpsWindowOver(1_000))
        assertEquals(30, VideoDecoder.fpsOf(30, 1_000))

        assertFalse(VideoDecoder.restartAfterErrors(2))
        assertTrue(VideoDecoder.restartAfterErrors(3))

        assertFalse(VideoDecoder.startedMidChain(dropped = 0, startsOnKeyframe = false))
        assertTrue(VideoDecoder.startedMidChain(dropped = 2, startsOnKeyframe = false))
        assertFalse(VideoDecoder.startedMidChain(dropped = 2, startsOnKeyframe = true))
    }

    @Test
    fun `SpsParser extracts baseline, cropped, high profile, scaling-list, real 1080p, and rejects truncated SPS`() {
        val (sps800, bitsNeeded) = buildSps(widthMbs = 50, heightMapUnits = 30)
        assertEquals(SpsData(800, 480), SpsParser.parse(sps800, 0, sps800.size))
        assertEquals(SpsData(800, 480), SpsParser.parse(sps800, 0, (bitsNeeded + 7) / 8))
        assertNull(SpsParser.parse(sps800, 0, 4))

        val (sps1080, _) = buildSps(widthMbs = 120, heightMapUnits = 68, profile = 100, crop = listOf(0, 0, 0, 4))
        assertEquals(SpsData(1920, 1080), SpsParser.parse(sps1080, 0, sps1080.size))

        val (spsScaled, _) = buildSps(
            widthMbs = 50,
            heightMapUnits = 30,
            profile = 100,
            pocType = 1,
            pocOffsets = listOf(-7, 5),
            scaling = { b ->
                b.bit(1)
                b.bit(1).se(-8)
                repeat(7) { b.bit(0) }
            },
        )
        assertEquals(SpsData(800, 480), SpsParser.parse(spsScaled, 0, spsScaled.size))

        val real1080p = bytes(
            0x67, 0x64, 0x00, 0x28, 0xAC, 0xD9, 0x40, 0x78, 0x02, 0x27, 0xE5, 0xC0, 0x44,
            0x00, 0x00, 0x03, 0x00, 0x04, 0x00, 0x00, 0x03, 0x00, 0xF0, 0x3C, 0x60, 0xC6, 0x58,
        )
        assertEquals(SpsData(1920, 1080), SpsParser.parse(real1080p, 0, real1080p.size))
        assertNull(SpsParser.parse(ByteArray(0), 0, 0))
        assertNull(SpsParser.parse(bytes(0x67, 0x42), 0, 10))
    }

    @Test
    fun `NalSplitter normalizes 3-byte start codes and skips empty NAL units`() {
        val stream = bytes(
            0, 0, 1, 0x67, 0x42,
            0, 0, 0, 1,
            0, 0, 0, 1, 0x68, 0xCE,
        )
        val units = mutableListOf<Pair<ByteArray, Int>>()
        val skipped = NalSplitter.forEachNalUnit(stream, 0, stream.size) { data, headerLen ->
            units += data to headerLen
        }
        assertEquals(1, skipped)
        assertEquals(2, units.size)
        assertArrayEquals(bytes(0, 0, 0, 1, 0x67, 0x42), units[0].first)
        assertEquals(4, units[0].second)
        assertArrayEquals(bytes(0, 0, 0, 1, 0x68, 0xCE), units[1].first)
    }

    @Test
    fun `DecoderStartGuard backs off failures, clears failures on worked, and preserves stalls until reset`() {
        val guard = DecoderStartGuard()
        assertTrue(guard.mayTry(0L))
        assertTrue(guard.lowLatency)
        assertFalse(guard.useSoftware)

        guard.failed(1_000L)
        assertFalse(guard.mayTry(1_249L))
        assertTrue(guard.mayTry(1_250L))
        assertFalse(guard.lowLatency)
        assertFalse(guard.useSoftware)

        guard.failed(2_000L)
        assertTrue(guard.useSoftware)
        assertEquals(10_000L, DecoderStartGuard.backoffMs(5))

        guard.worked()
        assertFalse(guard.useSoftware)
        assertTrue(guard.lowLatency)

        assertFalse(guard.stalled())
        assertTrue(guard.stalled())
        assertTrue(guard.useSoftware)
        guard.worked()
        assertTrue("worked() keeps software fallback after repeated stalls", guard.useSoftware)
        guard.reset()
        assertFalse(guard.useSoftware)
    }

    @Test
    fun `DecoderStallWatch distinguishes continuous stall from idle pause and downstream busy`() {
        val watch = DecoderStallWatch()
        assertFalse(watch.isStalled(10_000L))

        var t = 1_000L
        while (t <= 4_000L) {
            watch.onInput(t)
            assertFalse(watch.isStalled(t))
            t += 33L
        }
        watch.onInput(4_001L)
        assertTrue(watch.isStalled(4_001L))
        assertTrue(watch.restartDue(4_001L, downstreamBusyMs = 0L))
        assertFalse(watch.restartDue(4_001L, downstreamBusyMs = DecoderStallWatch.DOWNSTREAM_BUSY_MS))
        var u = 4_034L
        while (u <= 16_000L) {
            watch.onInput(u)
            u += 33L
        }
        assertTrue(watch.restartDue(16_000L, downstreamBusyMs = 5_000L))

        watch.onOutput()
        assertEquals(0L, watch.waitingMs(16_050L))

        // Silence >= PAUSE_MS resets stall tracking cleanly on resume.
        watch.onInput(17_000L)
        watch.onInput(20_000L)
        assertFalse(watch.isStalled(20_005L))
    }

    @Test
    fun `FrameQueue and AaVideoPipe decouple producer, honor warming limit, and stop cleanly`() {
        val q = FrameQueue(capacity = 2)
        assertTrue(q.offer(bytes(1, 2), 0, 2))
        assertTrue(q.offer(bytes(3, 4), 0, 2))
        assertFalse(q.offer(bytes(5, 6), 0, 2, waitMs = 0L))
        val f1 = q.take(10L)
        assertNotNull(f1)
        assertArrayEquals(bytes(1, 2), f1!!.data.copyOf(f1.size))
        q.recycle(f1)
        q.clear()
        assertEquals(0, q.waiting)

        assertEquals(FrameQueue.WARMING_LIMIT, AaVideoPipe.limitFor(decoderReady = false, waiting = 0, capacity = 4))
        assertEquals(FrameQueue.WARMING_LIMIT, AaVideoPipe.limitFor(decoderReady = true, waiting = 5, capacity = 4))
        assertEquals(4, AaVideoPipe.limitFor(decoderReady = true, waiting = 4, capacity = 4))

        val decoded = CountDownLatch(2)
        val failed = AtomicInteger(0)
        val pipe = AaVideoPipe(
            decode = { buf, _, size ->
                if (buf[0] == 99.toByte()) throw IllegalStateException("bad frame")
                if (size > 0) decoded.countDown()
            },
            onDropped = {},
            onFailed = { failed.incrementAndGet() },
        )
        pipe.start()
        pipe.put(bytes(99, 1), 0, 2)
        pipe.put(bytes(1, 2), 0, 2)
        pipe.put(bytes(3, 4), 0, 2)
        assertTrue(decoded.await(2, TimeUnit.SECONDS))
        assertEquals(1, failed.get())
        pipe.stop()
        assertFalse(pipe.testOnlyThreadAlive())
    }

    @Test
    fun `AaStats, AaVideoMeter, AaStatsHandler, and VideoDetail track traffic accurately`() {
        var nowMs = 10_000L
        val stats = AaStats { nowMs }
        val baseUnits = AaVideoMeter.units.get()
        val baseBytes = AaVideoMeter.bytes.get()

        val verboseLogs = mutableListOf<String>()
        var forwarded = 0
        val handler = AaStatsHandler(
            stats = stats,
            next = object : AapMessageHandler {
                override fun handle(message: AapMessage) {
                    forwarded++
                }
            },
            nowMs = { nowMs },
            verboseEnabled = { true },
            emitVerbose = { verboseLogs += it },
        )

        val vid1 = AapMessage(Channel.ID_VID, 0x01, 0, 2, 100, ByteArray(100))
        val vid2 = AapMessage(Channel.ID_VID, 0x00, 0, 2, 50, ByteArray(50))
        val vid3 = AapMessage(Channel.ID_VID, 0x01, 0, 2, 20, ByteArray(20))
        val navMsg = AapMessage(Channel.ID_NAV, 0x03, 7, 2, 10, ByteArray(10))

        handler.handle(vid1)
        handler.handle(vid2)
        nowMs += 1_000L
        handler.handle(vid3)
        handler.handle(navMsg)

        assertEquals(4, forwarded)
        assertTrue(verboseLogs.any { it.startsWith("rx video 2 msgs (1 first or whole, 1 continuation) bytes=150") })
        assertTrue(verboseLogs.any { it == "rx ch=10 type=7 flags=0x03 size=10" })

        val idrUnit = bytes(0, 0, 0, 1, 0x67, 1, 0, 0, 1, 0x65, 2)
        assertTrue(AaStats.hasIdr(idrUnit, 0, idrUnit.size))
        assertFalse(AaStats.hasIdr(bytes(0, 0, 0, 1, 0x41, 2), 0, 6))

        stats.unit(bytes = 2_048, keyframe = true)
        stats.decoded(latencyUs = 12_000L)
        nowMs += 4_000L
        val line = stats.windowLine()
        assertTrue(line.contains("msgs=4 (ch2=3 ch10=1)"))
        assertTrue(line.contains("nav=1 units=1 bytes=2KB key=1"))
        assertTrue(line.contains("decoded=1 decode=12/12ms"))

        assertEquals(1L, AaVideoMeter.units.get() - baseUnits)
        assertEquals(2_048L, AaVideoMeter.bytes.get() - baseBytes)
    }
}
