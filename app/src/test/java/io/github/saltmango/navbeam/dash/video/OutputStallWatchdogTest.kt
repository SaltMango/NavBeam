package io.github.saltmango.navbeam.dash.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OutputStallWatchdogTest {

    @Test
    fun triggersAtFiveSeconds_whenFramesActiveAndDashAlive() {
        var nowMs = 1_000L
        val watchdog = OutputStallWatchdog(
            clockMs = { nowMs },
            throttle = OutputStallWatchdog.Throttle(),
        )

        watchdog.frameProduced()
        watchdog.sendStarted()

        nowMs = 5_999L
        watchdog.frameProduced()
        assertNull(watchdog.check(dashHeardAgoMs = 200L))

        nowMs = 6_000L
        assertEquals(5_000L, watchdog.check(dashHeardAgoMs = 200L))
    }

    @Test
    fun ignoresStall_whenDashDeadOrFramesIdle() {
        var nowMs = 1_000L
        val watchdog = OutputStallWatchdog(
            clockMs = { nowMs },
            throttle = OutputStallWatchdog.Throttle(),
        )

        watchdog.frameProduced()
        watchdog.sendStarted()

        nowMs = 7_000L
        // Frames haven't been produced for 6 s -> idle producer, don't trigger.
        assertNull(watchdog.check(dashHeardAgoMs = 100L))

        // Frames active, dash silent / null -> link watchdog owns it, don't trigger.
        watchdog.frameProduced()
        assertNull(watchdog.check(dashHeardAgoMs = null))
        assertNull(watchdog.check(dashHeardAgoMs = OutputStallWatchdog.DASH_ALIVE_MS + 1L))
    }

    @Test
    fun rateLimitsTriggersToOncePerSixtySecondsAcrossRestarts() {
        var nowMs = 1_000L
        val sharedThrottle = OutputStallWatchdog.Throttle()

        val first = OutputStallWatchdog(clockMs = { nowMs }, throttle = sharedThrottle)
        first.sendStarted()
        nowMs = 6_000L
        first.frameProduced()
        assertNotNull(first.check(dashHeardAgoMs = 100L))

        // Same stuck send never fires twice.
        nowMs = 70_000L
        first.frameProduced()
        assertNull(first.check(dashHeardAgoMs = 100L))

        // New watchdog sharing throttle is blocked until 60 s after the first trigger (66_000 ms).
        val second = OutputStallWatchdog(clockMs = { nowMs }, throttle = sharedThrottle)
        nowMs = 60_000L
        second.sendStarted()
        nowMs = 65_999L
        second.frameProduced()
        assertNull(second.check(dashHeardAgoMs = 100L))

        val third = OutputStallWatchdog(clockMs = { nowMs }, throttle = sharedThrottle)
        nowMs = 61_000L
        third.sendStarted()
        nowMs = 66_000L
        third.frameProduced()
        assertEquals(5_000L, third.check(dashHeardAgoMs = 100L))
    }

    @Test
    fun sendFinished_clearsInFlightStall() {
        var nowMs = 1_000L
        val watchdog = OutputStallWatchdog(
            clockMs = { nowMs },
            throttle = OutputStallWatchdog.Throttle(),
        )

        watchdog.sendStarted()
        nowMs = 2_000L
        watchdog.sendFinished()

        nowMs = 10_000L
        watchdog.frameProduced()
        assertNull(watchdog.check(dashHeardAgoMs = 100L))
    }
}
