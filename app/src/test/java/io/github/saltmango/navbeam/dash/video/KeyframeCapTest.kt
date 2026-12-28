package io.github.saltmango.navbeam.dash.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyframeCapTest {

    @Test
    fun overshoot_reducesBitrateFactorAimingUnderCap() {
        val cap = KeyframeCap(capBytes = 50_000)

        val change = cap.onKeyframe(100_000)

        assertNotNull(change)
        assertTrue(change!!.overCap)
        assertEquals(0.45, change.factor, 1e-4)
        assertEquals(450_000, cap.effective(1_000_000))
    }

    @Test
    fun hugeOvershoot_clampsToFloor() {
        val cap = KeyframeCap(capBytes = 50_000)

        val change = cap.onKeyframe(500_000)

        assertNotNull(change)
        assertEquals(KeyframeCap.FLOOR, change!!.factor, 1e-6)
        assertEquals(400_000, cap.effective(1_000_000))
    }

    @Test
    fun calmKeyframes_recoverAfterThreeConsecutiveCalmFrames() {
        val cap = KeyframeCap(capBytes = 50_000)
        cap.onKeyframe(100_000) // factor -> 0.45

        assertNull(cap.onKeyframe(20_000)) // calm 1
        assertNull(cap.onKeyframe(20_000)) // calm 2
        val recovery = cap.onKeyframe(20_000) // calm 3

        assertNotNull(recovery)
        assertFalse(recovery!!.overCap)
        assertEquals(0.50, recovery.factor, 1e-4)
    }

    @Test
    fun midRangeKeyframe_resetsCalmCounter() {
        val cap = KeyframeCap(capBytes = 50_000)
        cap.onKeyframe(100_000) // factor -> 0.45

        assertNull(cap.onKeyframe(20_000)) // calm 1
        assertNull(cap.onKeyframe(20_000)) // calm 2
        assertNull(cap.onKeyframe(45_000)) // between calm threshold (37.5k) and cap (50k)
        assertNull(cap.onKeyframe(20_000)) // calm 1 again
    }

    @Test
    fun startRamp_dropsToStartAndClimbsBackToPreviousGoal() {
        val cap = KeyframeCap(capBytes = 50_000)
        cap.onKeyframe(75_000) // 1.0 * 0.9 * 50k / 75k = 0.6

        val start = cap.startRamp()
        assertNotNull(start)
        assertTrue(start!!.ramp)
        assertEquals(KeyframeCap.RAMP_START, start.factor, 1e-6)

        // Second restart mid-ramp keeps the original 0.6 goal.
        val step1 = cap.onKeyframe(15_000)
        assertNotNull(step1)
        assertEquals(0.6, step1!!.factor, 1e-4)

        val restartAgain = cap.startRamp()
        assertNotNull(restartAgain)
        assertEquals(KeyframeCap.RAMP_START, restartAgain!!.factor, 1e-6)
        val climbAgain = cap.onKeyframe(15_000)
        assertNotNull(climbAgain)
        assertEquals(0.6, climbAgain!!.factor, 1e-4)
        assertNull(cap.onKeyframe(15_000)) // calm 1 at goal
    }

    @Test
    fun hysteresis_suppressesTinyAdjustmentsExceptEdges() {
        val cap = KeyframeCap(capBytes = 50_000, minChange = 0.1)
        // Small overshoot -> 0.9 * 50_000 / 51_000 ~= 0.882 (diff 0.118 >= 0.1)
        assertNotNull(cap.onKeyframe(51_000))

        val tight = KeyframeCap(capBytes = 50_000, minChange = 0.2)
        // 0.9 * 50_000 / 51_000 ~= 0.882 (diff 0.118 < 0.2) -> suppressed
        assertNull(tight.onKeyframe(51_000))
    }

    @Test
    fun disabledCap_neverChangesFactor() {
        val cap = KeyframeCap(enabled = false)
        assertNull(cap.onKeyframe(200_000))
        assertNull(cap.startRamp())
        assertEquals(1.0, cap.factor, 1e-6)
        assertEquals(800_000, cap.effective(800_000))
    }

    @Test
    fun sentBytes_countsParameterSetsOnlyWhenNotInline() {
        val idrOnly = byteArrayOf(0, 0, 0, 1, 0x65, 1, 2, 3)
        assertEquals(48, KeyframeCap.sentBytes(idrOnly, parameterSetBytes = 40))

        val spsPlusIdr = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0x00, 0x28)
        assertEquals(spsPlusIdr.size, KeyframeCap.sentBytes(spsPlusIdr, parameterSetBytes = 40))

        val ppsFirst = byteArrayOf(0, 0, 1, 0x68, 0xCE.toByte())
        assertEquals(ppsFirst.size, KeyframeCap.sentBytes(ppsFirst, parameterSetBytes = 40))
    }
}
