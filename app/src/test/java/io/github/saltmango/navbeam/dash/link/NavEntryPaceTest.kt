package io.github.saltmango.navbeam.dash.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavEntryPaceTest {

    @Test
    fun defaultsToQuickPaceAndExpectedPauseSchedules() {
        val pace = NavEntryPace { 0L }

        assertFalse(pace.oldIsNext)
        assertEquals(NavEntryPace.Pace.QUICK, pace.entryStarts())
        assertEquals(listOf(100L, 100L, 100L, 100L), NavEntryPace.pausesMs(NavEntryPace.Pace.QUICK))
        assertEquals(listOf(100L, 500L, 500L, 500L), NavEntryPace.pausesMs(NavEntryPace.Pace.OLD))
    }

    @Test
    fun earlyFailureBeforeStreamingFallsBackOnceThenReturnsToQuick() {
        var now = 1_000L
        val pace = NavEntryPace { now }

        pace.sessionStarts()
        assertEquals(NavEntryPace.Pace.QUICK, pace.entryStarts())

        now += 5_000L
        val log = pace.fell("lost link")
        assertNotNull(log)
        assertTrue(log!!.contains("before STREAMING"))
        assertTrue(pace.oldIsNext)

        pace.sessionStarts()
        assertEquals(NavEntryPace.Pace.OLD, pace.entryStarts())
        assertFalse(pace.oldIsNext)

        // Falling during a fallback entry must not keep the slow pace stuck on.
        now += 1_000L
        assertNull(pace.fell("lost again"))
        assertFalse(pace.oldIsNext)

        pace.sessionStarts()
        assertEquals(NavEntryPace.Pace.QUICK, pace.entryStarts())
    }

    @Test
    fun trialWindowResetsAtStreamStart() {
        var now = 0L
        val pace = NavEntryPace { now }

        pace.sessionStarts()
        assertEquals(NavEntryPace.Pace.QUICK, pace.entryStarts())

        // Even if STREAMING starts after > TRIAL_MS from entry, anchor the window to stream start.
        now = NavEntryPace.TRIAL_MS + 5_000L
        pace.streamStarts()

        now += NavEntryPace.TRIAL_MS
        val log = pace.fell("watchdog")
        assertNotNull(log)
        assertTrue(log!!.contains("in STREAMING"))
        assertTrue(pace.oldIsNext)
    }

    @Test
    fun failureAfterTrialWindowKeepsQuickPace() {
        var now = 0L
        val pace = NavEntryPace { now }

        pace.sessionStarts()
        assertEquals(NavEntryPace.Pace.QUICK, pace.entryStarts())
        now = 500L
        pace.streamStarts()

        now += NavEntryPace.TRIAL_MS + 1L
        assertNull(pace.fell("ignition off"))
        assertFalse(pace.oldIsNext)
    }

    @Test
    fun sessionStartClearsInFlightTrialWithoutDroppingPendingFallback() {
        var now = 0L
        val pace = NavEntryPace { now }

        pace.sessionStarts()
        assertEquals(NavEntryPace.Pace.QUICK, pace.entryStarts())
        now = 1_000L
        // New session replaces the previous trial without failing it.
        pace.sessionStarts()
        assertNull(pace.fell("stale failure"))
        assertFalse(pace.oldIsNext)

        assertEquals(NavEntryPace.Pace.QUICK, pace.entryStarts())
        now = 2_000L
        assertNotNull(pace.fell("early drop"))
        assertTrue(pace.oldIsNext)

        // Next connect preserves the armed fallback.
        pace.sessionStarts()
        assertTrue(pace.oldIsNext)
        assertEquals(NavEntryPace.Pace.OLD, pace.entryStarts())
    }

    @Test
    fun negativeClockDeltaDoesNotArmFallback() {
        var now = 10_000L
        val pace = NavEntryPace { now }

        pace.sessionStarts()
        assertEquals(NavEntryPace.Pace.QUICK, pace.entryStarts())
        now = 9_000L
        assertNull(pace.fell("clock moved back"))
        assertFalse(pace.oldIsNext)
    }
}
