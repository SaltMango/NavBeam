package io.github.saltmango.navbeam.aa

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AaLifecycleHelpersTest {

    @After
    fun tearDown() {
        AaRestartGap.testOnlyNewProcess()
    }

    @Test
    fun `DialPace grows 5s 10s 20s 30s on mutes and resets on hurry or answered`() {
        val pace = DialPace()
        assertEquals(0, pace.mutes)
        assertEquals(5_000L, pace.afterMute())
        assertEquals(10_000L, pace.afterMute())
        assertEquals(20_000L, pace.afterMute())
        assertEquals(30_000L, pace.afterMute())
        assertEquals(30_000L, pace.afterMute())
        assertEquals(5, pace.mutes)

        pace.hurry()
        assertEquals(0, pace.mutes)
        assertEquals(5_000L, pace.afterMute())

        pace.answered()
        assertEquals(0, pace.mutes)
    }

    @Test
    fun `RefusedDials rate-limits progress logs to 10s and summarizes on connect`() {
        val r = RefusedDials()
        r.refused(1_000L)
        assertNull(r.progress(5_000L))
        r.refused(11_000L)
        val prog = r.progress(11_000L)
        assertNotNull(prog)
        assertTrue(prog!!.contains("2 dial(s) refused"))

        assertNull(r.progress(15_000L))
        val connected = r.connected(16_000L)
        assertNotNull(connected)
        assertTrue(connected!!.contains("connected at last after 2 dial(s) refused"))
        assertEquals(0, r.count)
    }

    @Test
    fun `HandshakeStreak handles normal and quick thresholds and resets after success`() {
        val normal = HandshakeStreak(quick = false)
        assertFalse(normal.after(false))
        assertFalse(normal.after(false))
        assertTrue(normal.after(false))
        assertFalse(normal.everAnswered)

        assertFalse(normal.after(true))
        assertTrue(normal.everAnswered)
        assertEquals(0, normal.inARow)

        val quick = HandshakeStreak(quick = true)
        assertEquals(1, quick.threshold)
        assertTrue(quick.after(false))
        assertFalse(quick.after(true))
        assertEquals(3, quick.threshold)
    }

    @Test
    fun `PreviousSessionClosing distinguishes closing window from unresponsive`() {
        assertTrue(PreviousSessionClosing.within(nowMs = 150_000L, stoppedAtMs = 50_000L))
        assertFalse(PreviousSessionClosing.within(nowMs = 200_000L, stoppedAtMs = 50_000L))

        assertEquals(
            1_000L,
            PreviousSessionClosing.restoredStop(
                savedWallMs = 10_000L,
                savedElapsedMs = 1_000L,
                nowWallMs = 20_000L,
                nowElapsedMs = 11_000L,
            ),
        )
        assertNull(
            PreviousSessionClosing.restoredStop(
                savedWallMs = 10_000L,
                savedElapsedMs = 5_000L,
                nowWallMs = 30_000L,
                nowElapsedMs = 6_000L,
            ),
        )

        assertEquals(
            AaMuteKind.CLOSING_PREVIOUS,
            PreviousSessionClosing.unansweredState(
                nowMs = 60_000L,
                stoppedAtMs = 10_000L,
                answeredSinceStart = false,
            ),
        )
        assertEquals(
            AaMuteKind.UNRESPONSIVE,
            PreviousSessionClosing.unansweredState(
                nowMs = 60_000L,
                stoppedAtMs = 10_000L,
                answeredSinceStart = true,
            ),
        )
        assertTrue(PreviousSessionClosing.windowEnded(AaMuteKind.CLOSING_PREVIOUS, AaMuteKind.UNRESPONSIVE))
        assertEquals(
            AaMuteKind.CLOSING_PREVIOUS,
            PreviousSessionClosing.stateOnAccept(
                current = AaMuteKind.CLOSING_PREVIOUS,
                nowMs = 60_000L,
                stoppedAtMs = 10_000L,
                answeredSinceStart = false,
            ),
        )
    }

    @Test
    fun `AaRestartGap enforces 1s gap and restores previous-process stop across restarts`() {
        val prefs = InMemorySharedPreferences()
        AaRestartGap.stopped(prefs, nowElapsedMs = 5_000L, nowWallMs = 100_000L)
        assertEquals(1_000L, AaRestartGap.delayMs(5_000L, AaRestartGap.lastStoppedAtMs))
        assertEquals(400L, AaRestartGap.delayMs(5_600L, AaRestartGap.lastStoppedAtMs))
        assertEquals(0L, AaRestartGap.delayMs(6_000L, AaRestartGap.lastStoppedAtMs))

        AaRestartGap.testOnlyNewProcess()
        val msg = AaRestartGap.restore(prefs, nowElapsedMs = 25_000L, nowWallMs = 120_000L)
        assertNotNull(msg)
        assertTrue(msg!!.contains("counting closing window"))
        assertEquals(5_000L, AaRestartGap.lastStoppedAtMs)
        assertEquals(5_000L, AaRestartGap.lastEndedAtMs)

        AaRestartGap.reset(prefs)
        assertNull(AaRestartGap.lastStoppedAtMs)
        assertNull(AaRestartGap.lastEndedAtMs)
    }

    @Test
    fun `AaWake wakes once in standby window and once after mute negotiation`() = runTest {
        assertFalse(AaWake.due(15_000L, 10_000L))
        assertTrue(AaWake.due(20_000L, 10_000L))
        assertFalse(AaWake.due(60L * 60_000L, 10_000L))

        var wakes = 0
        val pauses = mutableListOf<Long>()
        val wake = AaWake(
            enabled = { true },
            wake = { wakes++ },
            pause = { pauses += it },
            say = {},
            waitMs = 700L,
        )

        var now = 25_000L
        val endedAt = 10_000L
        wake.dialing({ now }, { endedAt }) { "first" }
        assertEquals(1, wakes)
        assertEquals(listOf(700L), pauses)

        wake.dialing({ now }, { endedAt }) { "second-no-wake" }
        assertEquals(1, wakes)

        wake.muteNegotiation()
        now += 1_000L
        wake.dialing({ now }, { endedAt }) { "third-mute-wake" }
        assertEquals(2, wakes)

        wake.muteNegotiation()
        wake.dialing({ now }, { endedAt }) { "fourth-capped" }
        assertEquals(2, wakes)
    }

    @Test
    fun `SessionNegotiation coalesces changes until settled or ceiling and drops on over`() {
        var now = 0L
        val timers = mutableListOf<Pair<Long, () -> Unit>>()
        var ended = 0
        val logs = mutableListOf<String>()
        val neg = SessionNegotiation(
            ceilingMs = 5_000L,
            now = { now },
            later = { delayMs, action ->
                val entry = (now + delayMs) to action
                timers += entry
                { timers.remove(entry) }
            },
            say = { logs += it },
            end = { ended++ },
        )

        neg.begin()
        now = 200L
        neg.request()
        now = 800L
        neg.request()
        assertEquals(0, ended)
        assertEquals(1, timers.size)

        now = 1_200L
        neg.settled("first video frame")
        assertEquals(1, timers.size)
        val pending = timers.removeAt(0)
        pending.second()
        assertEquals(1, ended)
        assertTrue(logs.single().contains("settled via first video frame"))

        // Outside negotiation, request fires immediately.
        neg.request()
        assertEquals(2, ended)

        // Over drops waiting restart without calling end().
        neg.begin()
        now = 2_000L
        neg.request()
        now = 2_500L
        neg.over()
        assertTrue(timers.isEmpty())
        assertEquals(2, ended)

        // Ceiling expires cleanly.
        neg.begin()
        now = 3_000L
        neg.request()
        now = 8_000L
        val ceilingTimer = timers.removeAt(0)
        ceilingTimer.second()
        assertEquals(3, ended)
    }

    @Test
    fun `VideoSilence triggers after silent window and restarts cleanly on focus hold`() {
        val silence = VideoSilence(silentAfterMs = 10_000L)
        assertNull(silence.check(1_000L, 0L))
        assertNull(silence.check(10_999L, 0L))
        assertEquals(true, silence.check(11_000L, 0L))
        assertTrue(silence.isSilent)
        assertEquals(false, silence.check(12_000L, 1L))
        assertFalse(silence.isSilent)

        assertEquals(true, silence.check(25_000L, 0L))
        assertTrue(silence.restart(26_000L))
        assertFalse(silence.isSilent)
        assertNull(silence.check(35_999L, 0L))
        assertEquals(true, silence.check(36_000L, 0L))
    }

    @Test
    fun `AndroidAuto open falls back to App Details and DialLog formats events`() {
        assertEquals("Android Auto is not installed", AndroidAuto.describe(null))
        assertEquals("Android Auto 13.4 is installed", AndroidAuto.describe("13.4"))

        val logs = mutableListOf<String>()
        val ownIntent = Intent("OWN")
        val detailsIntent = Intent("DETAILS")
        val opened = AndroidAuto.open(
            start = { intent ->
                if (intent === ownIntent) throw ActivityNotFoundException("blocked")
            },
            say = { logs += it },
            own = { ownIntent },
            details = { detailsIntent },
        )
        assertEquals(AndroidAuto.Opened.APP_DETAILS, opened)
        assertTrue(logs.single().contains("plan B"))

        val failedBoth = AndroidAuto.open(
            start = { throw SecurityException("denied") },
            say = { logs += it },
            own = { ownIntent },
            details = { detailsIntent },
        )
        assertEquals(AndroidAuto.Opened.NOTHING, failedBoth)

        assertTrue(DialLog.accepted(1, 250L).contains("no socket open for 250 ms"))
        assertTrue(DialLog.answered(2, 42L).contains("answered handshake of dial 2 after 42 ms"))
        assertTrue(DialLog.mute(3, 4_000L, 2, 10_000L).contains("mute 2 in a row"))
        assertTrue(DialLog.hurried("manual retry").contains("starts from 5 s again"))
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {}
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) map.clear()
                for ((k, v) in pending) {
                    if (v == null) map.remove(k) else map[k] = v
                }
            }
        }
    }
}
