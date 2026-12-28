package io.github.saltmango.navbeam.dash.video

import android.graphics.Bitmap
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.protocol.DashTestProfiles
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class H264FrameStreamerTest {

    private class FakeEncoder(private val software: Boolean = false) : EncoderWrapper {
        var prepareCount = 0
        var renderFrameCount = 0
        var releaseCount = 0
        var requestBitrateCount = 0
        var tickTransitionsCount = 0
        var lastBitrate = 0
        var throwOnError = false
        val releasedLatch = CountDownLatch(1)

        override fun prepare() {
            prepareCount++
        }

        override fun renderFrame(drawBlock: (android.graphics.Canvas) -> Unit) {
            renderFrameCount++
            if (throwOnError) {
                throw IllegalStateException("Simulated MediaCodec failure")
            }
        }

        override fun requestBitrate(bitrate: Int) {
            requestBitrateCount++
            lastBitrate = bitrate
        }

        override fun requestSyncFrame() {}

        override fun drain() {}

        override fun isSoftware(): Boolean = software

        override fun tickTransitions() {
            tickTransitionsCount++
        }

        override fun release() {
            releaseCount++
            releasedLatch.countDown()
        }
    }

    private fun testDispatchers(dispatcher: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = dispatcher
        override val io: CoroutineDispatcher = dispatcher
        override val default: CoroutineDispatcher = dispatcher
        override val location: CoroutineDispatcher = dispatcher
        override val rendering: CoroutineDispatcher = dispatcher
        override val encoder: CoroutineDispatcher = dispatcher
        override val networking: CoroutineDispatcher = dispatcher
    }

    private class FakeTimeSource : TimeSource {
        var nowMs = 1000L
        override fun wallTimeMs(): Long = nowMs
        override fun monotonicNanos(): Long = nowMs * 1_000_000L
    }

    private fun createFakeBitmap(): Bitmap {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, Bitmap::class.java) as Bitmap
    }

    @Test
    fun testBasicStreamingAndPts() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var lastForceSoftware = false
        val encoders = mutableListOf<FakeEncoder>()
        val factory = { _: (ByteArray, Boolean) -> Unit, forceSoftware: Boolean ->
            val enc = FakeEncoder()
            lastForceSoftware = forceSoftware
            encoders.add(enc)
            enc
        }

        val dispatchers = testDispatchers(dispatcher)
        val streamer = H264FrameStreamer(
            dispatchers = dispatchers,
            timeSource = FakeTimeSource(),
            encoderFactory = factory,
        )
        val session = DashSession(
            scope = backgroundScope,
            profileProvider = { DashTestProfiles.testProfile() },
            dispatchers = dispatchers,
        )

        val config = StreamerConfig(
            session = session,
            initialBitrate = 250_000,
            initialFrameDurationMs = 250L,
            width = 640,
            height = 480,
            h264Level = "4.0",
            rtpMaxPayloadBytes = 1380,
            rtpPayloadType = 96,
        )

        streamer.start(config)

        assertEquals(1, encoders.size)
        val firstEnc = encoders[0]
        assertEquals(1, firstEnc.prepareCount)
        assertFalse(lastForceSoftware)

        val bitmap = createFakeBitmap()

        streamer.submitFrame(bitmap)
        assertEquals(1, firstEnc.renderFrameCount)

        streamer.stop()

        assertTrue("Streamer stop timed out", firstEnc.releasedLatch.await(2, TimeUnit.SECONDS))
        assertEquals(1, firstEnc.releaseCount)
    }

    @Test
    fun testFailureRecoveryAndListener() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val encoders = mutableListOf<FakeEncoder>()

        val factory = { _: (ByteArray, Boolean) -> Unit, _: Boolean ->
            val enc = FakeEncoder()
            encoders.add(enc)
            enc
        }

        val streamer = H264FrameStreamer(
            dispatchers = testDispatchers(dispatcher),
            timeSource = FakeTimeSource(),
            encoderFactory = factory,
        )
        val session = DashSession(backgroundScope)

        var failed = false
        streamer.setFailureListener(object : StreamFailureListener {
            override fun onStreamingFailed(cause: Throwable) {
                failed = true
            }
        })

        val config = StreamerConfig(
            session = session,
            initialBitrate = 250_000,
            initialFrameDurationMs = 250L,
            width = 640,
            height = 480,
            h264Level = "4.0",
            rtpMaxPayloadBytes = 1380,
            rtpPayloadType = 96,
        )

        streamer.start(config)

        val firstEnc = encoders[0]
        firstEnc.throwOnError = true

        val bitmap = createFakeBitmap()

        streamer.submitFrame(bitmap)
        assertEquals(2, encoders.size)
        assertFalse(failed)

        encoders[1].throwOnError = true
        streamer.submitFrame(bitmap)
        assertEquals(3, encoders.size)
        assertFalse(failed)

        encoders[2].throwOnError = true
        streamer.submitFrame(bitmap)
        assertTrue(failed)
        streamer.stop()
    }

    @Test
    fun testSubmitDrawAndStopIgnoresLateEncodedData() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var capturedCallback: ((ByteArray, Boolean) -> Unit)? = null
        val encoders = mutableListOf<FakeEncoder>()
        val dispatchers = testDispatchers(dispatcher)
        val streamer = H264FrameStreamer(
            dispatchers = dispatchers,
            timeSource = FakeTimeSource(),
            interPacketPaceNanos = 0L,
            encoderFactory = { onEncoded, _ ->
                capturedCallback = onEncoded
                FakeEncoder().also { encoders += it }
            },
        )
        val session = DashSession(
            scope = backgroundScope,
            profileProvider = { DashTestProfiles.testProfile() },
            dispatchers = dispatchers,
        )
        val config = StreamerConfig(
            session = session,
            initialBitrate = 450_000,
            initialFrameDurationMs = 250L,
            width = 800,
            height = 480,
            h264Level = "4.0",
            rtpMaxPayloadBytes = 1380,
            rtpPayloadType = 96,
        )

        streamer.start(config)
        streamer.submitDraw { }
        assertEquals(1, encoders.single().renderFrameCount)
        assertTrue(encoders.single().tickTransitionsCount >= 1)

        // Emit valid Annex-B SPS/PPS/IDR before stop: bytesSent increases.
        val idrStream = byteArrayOf(
            0, 0, 0, 1, 0x67, 0x42, 0x00, 0x28,
            0, 0, 0, 1, 0x68, 0xCE.toByte(),
            0, 0, 0, 1, 0x65, 0x88.toByte(),
        )
        capturedCallback?.invoke(idrStream, true)
        val bytesBeforeStop = streamer.getMetrics().totalBytesSent
        assertTrue(bytesBeforeStop > 0L)

        // After stop, late callbacks from an async MediaCodec thread are safely ignored.
        streamer.stop()
        capturedCallback?.invoke(idrStream, true)
        assertEquals(bytesBeforeStop, streamer.getMetrics().totalBytesSent)
        assertFalse(streamer.isRunning())
    }

    @Test
    fun getMetrics_reportsSoftwareWhenEncoderSelectsSoftwareDefault() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(dispatcher)
        val streamer = H264FrameStreamer(
            dispatchers = dispatchers,
            timeSource = FakeTimeSource(),
            encoderFactory = { _, _ -> FakeEncoder(software = true) },
        )
        val session = DashSession(
            scope = backgroundScope,
            profileProvider = { DashTestProfiles.testProfile() },
            dispatchers = dispatchers,
        )
        val config = StreamerConfig(
            session = session,
            initialBitrate = 250_000,
            initialFrameDurationMs = 250L,
            width = 640,
            height = 480,
            h264Level = "4.0",
            rtpMaxPayloadBytes = 1380,
            rtpPayloadType = 96,
            forceSoftware = false,
        )

        streamer.start(config)
        assertEquals("Software", streamer.getMetrics().encoderMode)
        streamer.stop()
    }
}
