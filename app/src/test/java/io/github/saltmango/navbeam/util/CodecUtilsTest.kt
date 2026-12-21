package io.github.saltmango.navbeam.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class CodecUtilsTest {

    @After
    fun tearDown() {
        CodecNames.testOnlyForget()
    }

    @Test
    fun `BoundedRelease returns true on quick completion and false on throw or timeout`() {
        val stuck = AtomicBoolean(false)
        assertTrue(BoundedRelease.run(task = {}, joinMs = 500L, onStuck = { stuck.set(true) }))
        assertFalse(stuck.get())

        assertFalse(
            BoundedRelease.run(
                task = { error("boom") },
                joinMs = 500L,
                onStuck = { stuck.set(true) },
            ),
        )
        assertFalse(stuck.get())

        val unblock = CountDownLatch(1)
        try {
            assertFalse(
                BoundedRelease.run(
                    task = { unblock.await(2, TimeUnit.SECONDS) },
                    joinMs = 20L,
                    onStuck = { stuck.set(true) },
                ),
            )
            assertTrue(stuck.get())
        } finally {
            unblock.countDown()
        }
    }

    @Test
    fun `CodecErrors describes detail kinds, diagnostics, and codec name`() {
        val transient = CodecErrors.Detail(
            errorCode = 1100,
            recoverable = false,
            transient = true,
            diagnosticInfo = "  busy resource  ",
        )
        val transientLine = CodecErrors.describe("CodecException", "failed", transient, "c2.qti.avc.decoder")
        assertTrue(transientLine.contains("codec=c2.qti.avc.decoder"))
        assertTrue(transientLine.contains("kind=transient(try-again-later)"))
        assertTrue(transientLine.contains("diagnostic=busy resource"))

        val recoverable = CodecErrors.Detail(errorCode = 1101, recoverable = true, transient = false, diagnosticInfo = null)
        assertEquals("recoverable(stop-configure-start)", CodecErrors.kind(recoverable))

        val fatal = CodecErrors.Detail(errorCode = 999, recoverable = false, transient = false, diagnosticInfo = "")
        assertEquals("fatal(release)", CodecErrors.kind(fatal))

        assertEquals("IllegalStateException: broken", CodecErrors.describe(IllegalStateException("broken")))
    }

    @Test
    fun `CodecMetrics formats known, latency, and extra keys and respects bounded timeout`() {
        val line = CodecMetrics.line(
            role = "decoder",
            name = "c2.android.avc.decoder",
            values = mapOf(
                "android.media.mediacodec.width" to 800,
                "android.media.mediacodec.height" to 480,
                "android.media.mediacodec.latency.n" to 10L,
                "android.media.mediacodec.latency.avg" to 2_500.0,
                "vendor.frames-dropped" to 2,
                "unrelated.flag" to true,
            ),
        )
        assertTrue(line.startsWith("codec metrics (decoder c2.android.avc.decoder): "))
        assertTrue(line.contains("width=800"))
        assertTrue(line.contains("height=480"))
        assertTrue(line.contains("latency=n 10 avg 2.5ms"))
        assertTrue(line.contains("vendor.frames-dropped=2"))
        assertTrue(line.contains("+1 keys"))

        assertEquals("codec metrics (decoder ?): none", CodecMetrics.line("decoder", null, emptyMap()))

        val logs = mutableListOf<String>()
        val gate = CountDownLatch(1)
        val loggedLate = CountDownLatch(1)
        CodecMetrics.logBounded(
            role = "decoder",
            name = "hung.codec",
            read = {
                gate.await(2, TimeUnit.SECONDS)
                emptyMap()
            },
            joinMs = 20L,
            log = {
                logs += it
                if (it.contains("late:")) loggedLate.countDown()
            },
        )
        assertTrue(logs.any { it.contains("no answer in 20 ms, given up") })
        gate.countDown()
        assertTrue(loggedLate.await(2, TimeUnit.SECONDS))
        assertTrue(logs.any { it.contains("late:") })
    }

    @Test
    fun `CodecNames caches chosen codec names including null until forgotten`() {
        val calls = AtomicInteger(0)
        assertEquals("c2.hw.avc", CodecNames.pick("k1") { calls.incrementAndGet(); "c2.hw.avc" })
        assertEquals("c2.hw.avc", CodecNames.pick("k1") { calls.incrementAndGet(); "other" })
        assertEquals(1, calls.get())

        assertNull(CodecNames.pick("k2") { calls.incrementAndGet(); null })
        assertNull(CodecNames.pick("k2") { calls.incrementAndGet(); "now-present" })
        assertEquals(2, calls.get())

        CodecNames.testOnlyForget()
        assertEquals("now-present", CodecNames.pick("k2") { calls.incrementAndGet(); "now-present" })
        assertEquals(3, calls.get())
    }

    @Test
    fun `CodecReport formats candidates, line, and echoed format differences`() {
        val cands = CodecReport.candidates(
            listOf(
                CodecReport.Candidate("c2.hw", hardware = true, sizeSupported = true, baselineSupported = true),
                CodecReport.Candidate("c2.sw", hardware = false, sizeSupported = false, baselineSupported = null),
            ),
        )
        assertEquals("c2.hw(hw size=ok baseline=ok) c2.sw(sw size=no baseline=?)", cands)
        assertEquals("none", CodecReport.candidates(emptyList()))

        val summary = CodecReport.line("decoder", "video/avc", "800x480", cands, "c2.hw", true)
        assertTrue(summary.contains("codecs: decoder video/avc 800x480"))
        assertTrue(summary.contains("chosen=c2.hw (hw)"))

        val accepted = CodecReport.accepted(
            asked = mapOf("latency" to 1, "bitrate-mode" to 2, "frame-rate" to 30),
            got = CodecReport.overlay(
                first = { key -> if (key == "bitrate-mode") 1 else null },
                then = { key -> if (key == "frame-rate") 30 else null },
            ),
        )
        assertTrue(accepted.contains("bitrate-mode=VBR"))
        assertTrue(accepted.contains("frame-rate=30"))
        assertTrue(accepted.contains("not echoed: latency"))
        assertTrue(accepted.contains("differs: bitrate-mode asked 2 got 1"))
    }
}
