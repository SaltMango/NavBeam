package io.github.saltmango.navbeam.dash.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitionGuardTest {

    private val both = CodecAccepts(intraRefresh = true, qpBounds = true)
    private val refreshOnly = CodecAccepts(intraRefresh = true, qpBounds = false)
    private val qpOnly = CodecAccepts(intraRefresh = false, qpBounds = true)

    @Test
    fun policy_gradualRefreshOnlyInStreamWhenOpen() {
        assertEquals(Containment.GRADUAL, TransitionPolicy.containment(TransitionKind.BLACK_SCREEN_RETURN, both, streamOpen = true))
        assertEquals(Containment.HARD_CAP, TransitionPolicy.containment(TransitionKind.BLACK_SCREEN_RETURN, both, streamOpen = false))
        assertEquals(Containment.HARD_CAP, TransitionPolicy.containment(TransitionKind.OPENING, both, streamOpen = true))
        assertEquals(Containment.HARD_CAP, TransitionPolicy.containment(TransitionKind.RECONNECTION, both, streamOpen = true))
        assertEquals(Containment.HARD_CAP, TransitionPolicy.containment(TransitionKind.ANALOG_RETURN, both, streamOpen = true))
        assertEquals(Containment.NONE, TransitionPolicy.containment(TransitionKind.OPENING, refreshOnly, streamOpen = false))
    }

    @Test
    fun policy_qpBoundsRequiresApi31() {
        assertFalse(TransitionPolicy.acceptsFrom(sdkInt = 30, qpBounds = true, intraRefresh = true).qpBounds)
        assertTrue(TransitionPolicy.acceptsFrom(sdkInt = 31, qpBounds = true, intraRefresh = true).qpBounds)
        assertTrue(TransitionPolicy.acceptsFrom(sdkInt = 29, qpBounds = false, intraRefresh = true).intraRefresh)
    }

    @Test
    fun gradualWindow_doesNotRequestUpfrontIdr_andTriggersSafetyKeyframeAfterOneSecond() {
        val guard = TransitionGuard(safetyAsks = true)
        val token = guard.opened(TransitionKind.OPENING, Containment.HARD_CAP, both, TransitionPolicy.QP_I_MIN_RELAXED)
        // First keyframe opens the stream so in-stream transitions may use gradual refresh.
        guard.keyframe(nowMs = 100L, bytes = 12_000, from = token)
        // Close opening window.
        guard.tick(nowMs = 2_700L)

        val begin = guard.begin(TransitionKind.BLACK_SCREEN_RETURN, nowMs = 5_000L)
        assertEquals(Containment.GRADUAL, begin.containment)
        assertFalse(begin.askSync)
        assertTrue(guard.gradualOn)
        assertTrue(TransitionAct.REFRESH_ON in begin.acts)
        assertTrue(TransitionAct.QP_FLOOR_ON in begin.acts)

        // Before 1 s: no safety keyframe.
        assertFalse(guard.tick(nowMs = 5_999L).safetyKeyframe)

        // At 1 s with no keyframe emitted: safety fallback requests exactly one sync frame.
        val atOneSec = guard.tick(nowMs = 6_000L)
        assertTrue(atOneSec.safetyKeyframe)
        assertNotNull(atOneSec.line)

        // Subsequent ticks within window do not repeat the safety keyframe.
        assertFalse(guard.tick(nowMs = 6_500L).safetyKeyframe)

        // Window ends at 2.5 s: turns off refresh/floor and requests one clean sync frame.
        val end = guard.tick(nowMs = 7_500L)
        assertFalse(guard.gradualOn)
        assertTrue(TransitionAct.REFRESH_OFF in end.acts)
        assertTrue(TransitionAct.QP_FLOOR_OFF in end.acts)
        assertTrue(TransitionAct.SYNC_FRAME in end.acts)
    }

    @Test
    fun gradualWindow_suppressesSafetyKeyframeWhenKeyframeAlreadyEmitted() {
        val guard = TransitionGuard(safetyAsks = true)
        val token = guard.opened(TransitionKind.OPENING, Containment.NONE, refreshOnly, TransitionPolicy.QP_I_MIN_RELAXED)
        guard.keyframe(nowMs = 100L, bytes = 10_000, from = token)

        val begin = guard.begin(TransitionKind.BLACK_SCREEN_RETURN, nowMs = 1_000L)
        assertEquals(Containment.GRADUAL, begin.containment)
        assertFalse(begin.askSync)

        // Encoder emits its own keyframe at 1.4 s.
        guard.keyframe(nowMs = 1_400L, bytes = 18_000, from = token)

        val atOneSec = guard.tick(nowMs = 2_000L)
        assertFalse(atOneSec.safetyKeyframe)
        assertNull(atOneSec.line)
    }

    @Test
    fun fallback_stepsDownFromGradualToHardCapToNone() {
        val guard = TransitionGuard(safetyAsks = true)
        val token = guard.opened(TransitionKind.OPENING, Containment.HARD_CAP, both, TransitionPolicy.QP_I_MIN_RELAXED)
        guard.keyframe(nowMs = 100L, bytes = 10_000, from = token)
        guard.tick(nowMs = 3_000L)

        assertEquals(Containment.GRADUAL, guard.begin(TransitionKind.BLACK_SCREEN_RETURN, nowMs = 4_000L).containment)

        val fb1 = guard.fallback(nowMs = 4_010L)
        assertEquals(Containment.HARD_CAP, fb1.containment)
        assertTrue(fb1.askSync)

        val fb2 = guard.fallback(nowMs = 4_020L)
        assertEquals(Containment.NONE, fb2.containment)
        assertTrue(fb2.askSync)
    }

    @Test
    fun rampQuietWindow_suppressesBackToBackRamps() {
        val guard = TransitionGuard()
        assertTrue(guard.rampWanted(nowMs = 1_000L))
        guard.rampStarted(nowMs = 1_000L)
        assertFalse(guard.rampWanted(nowMs = 10_999L))
        assertTrue(guard.rampWanted(nowMs = 11_000L))
    }

    @Test
    fun oldEncoderKeyframe_isIgnoredAfterNewEncoderOpens() {
        val guard = TransitionGuard()
        val first = guard.opened(TransitionKind.OPENING, Containment.NONE, qpOnly, TransitionPolicy.QP_I_MIN_RELAXED)
        val second = guard.opened(TransitionKind.RECONNECTION, Containment.HARD_CAP, qpOnly, TransitionPolicy.QP_I_MIN_RELAXED)

        assertNull(guard.keyframe(nowMs = 100L, bytes = 20_000, from = first).line)
        assertNotNull(guard.keyframe(nowMs = 200L, bytes = 20_000, from = second).line)
    }
}
