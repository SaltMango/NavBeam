package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.core.MotionProfile
import io.github.saltmango.navbeam.dash.profile.DisplayConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionProfileEvaluatorTest {

    private val display = DisplayConfig(
        width = 480,
        height = 480,
        frameDurationActiveMs = 250L,
        frameDurationIdleMs = 1000L,
        activeBitrateBps = 200_000,
        idleBitrateBps = 100_000,
    )

    @Test
    fun stepHysteresis_enforcesThresholdsAndStoppedDwell() {
        // Null fix falls back to STOPPED
        assertEquals(MotionProfile.STOPPED, MotionProfileEvaluator.stepHysteresis(MotionProfile.CITY, null, 0L, 1000L).first)

        // HIGHWAY exits < 35 km/h (~9.72 m/s), holds at 36 km/h (10.0 m/s)
        assertEquals(MotionProfile.HIGHWAY, MotionProfileEvaluator.stepHysteresis(MotionProfile.HIGHWAY, 10.0f, 0L, 1000L).first)
        assertEquals(MotionProfile.CITY, MotionProfileEvaluator.stepHysteresis(MotionProfile.HIGHWAY, 9.5f, 0L, 1000L).first)

        // CITY enters HIGHWAY >= 40 km/h (~11.11 m/s) and drops to SLOW < 8 km/h (~2.22 m/s)
        assertEquals(MotionProfile.HIGHWAY, MotionProfileEvaluator.stepHysteresis(MotionProfile.CITY, 11.2f, 0L, 1000L).first)
        assertEquals(MotionProfile.SLOW, MotionProfileEvaluator.stepHysteresis(MotionProfile.CITY, 2.0f, 0L, 1000L).first)

        // SLOW requires 10s dwell below 2 km/h before STOPPED
        val (p1, since1) = MotionProfileEvaluator.stepHysteresis(MotionProfile.SLOW, 0.2f, 0L, 10_000L)
        assertEquals(MotionProfile.SLOW, p1)
        assertEquals(10_000L, since1)

        val (p2, _) = MotionProfileEvaluator.stepHysteresis(MotionProfile.SLOW, 0.2f, since1, 20_000L)
        assertEquals(MotionProfile.STOPPED, p2)
    }

    @Test
    fun transitionCooldown_turnBoost_and_thermalThrottle() {
        // Turn near boosts non-disconnected to HIGHWAY
        assertEquals(MotionProfile.HIGHWAY, MotionProfileEvaluator.resolveEffectiveProfile(MotionProfile.SLOW, isTurnNear = true))
        assertEquals(MotionProfile.DISCONNECTED, MotionProfileEvaluator.resolveEffectiveProfile(MotionProfile.DISCONNECTED, isTurnNear = true))

        // Cooldown blocks rapid CITY -> HIGHWAY switch within 5s, except out of STOPPED or thermal throttle
        assertFalse(MotionProfileEvaluator.shouldApplyTransition(MotionProfile.CITY, MotionProfile.HIGHWAY, 10_000L, 12_000L, false))
        assertTrue(MotionProfileEvaluator.shouldApplyTransition(MotionProfile.CITY, MotionProfile.HIGHWAY, 10_000L, 15_000L, false))
        assertTrue(MotionProfileEvaluator.shouldApplyTransition(MotionProfile.STOPPED, MotionProfile.SLOW, 10_000L, 10_500L, false))
        assertTrue(MotionProfileEvaluator.shouldApplyTransition(MotionProfile.CITY, MotionProfile.CITY, 10_000L, 10_500L, true))
    }

    @Test
    fun customStreamingUsesEachProfileAndCorneringWithoutOverridingThermalLimits() {
        val rates = mapOf(
            "STOPPED" to (1 to 100),
            "SLOW" to (2 to 120),
            "CITY" to (3 to 150),
            "HIGHWAY" to (4 to 180),
            "CORNERING" to (5 to 200),
        )
        for (profile in listOf(MotionProfile.STOPPED, MotionProfile.SLOW, MotionProfile.CITY, MotionProfile.HIGHWAY)) {
            for (turn in listOf(false, true)) {
                val (fps, kbps) = rates.getValue(if (turn) "CORNERING" else profile.name)
                assertEquals(1000L / fps, MotionProfileEvaluator.resolveFrameDurationMs(
                    profile, display, "Custom", turn, false,
                ) { rates.getValue(it).first })
                assertEquals(kbps * 1000, MotionProfileEvaluator.resolveBitrateBps(
                    profile, display, "Custom", turn, false,
                ) { rates.getValue(it).second })
            }
        }
        assertEquals(2000L, MotionProfileEvaluator.resolveFrameDurationMs(
            MotionProfile.CITY, display, "Custom", true, true,
        ) { error("Thermal limit takes priority over custom FPS") })
        assertEquals(display.idleBitrateBps, MotionProfileEvaluator.resolveBitrateBps(
            MotionProfile.CITY, display, "Custom", true, true,
        ) { error("Thermal limit takes priority over custom bitrate") })
    }

    @Test
    fun bitrateAndFrameDuration_presetsMatchSpec() {
        assertEquals(
            200_000,
            MotionProfileEvaluator.resolveBitrateBps(MotionProfile.HIGHWAY, display, "Balanced", false, false) { 500 }
        )
        assertEquals(
            400_000,
            MotionProfileEvaluator.resolveBitrateBps(MotionProfile.HIGHWAY, display, "Max", false, false) { 500 }
        )
        assertEquals(
            100_000,
            MotionProfileEvaluator.resolveBitrateBps(MotionProfile.HIGHWAY, display, "Balanced", true, true) { 500 }
        )
        assertEquals(
            750_000,
            MotionProfileEvaluator.resolveBitrateBps(MotionProfile.SLOW, display, "Custom", true, false) { key ->
                if (key == "CORNERING") 750 else 300
            }
        )

        assertEquals(
            250L,
            MotionProfileEvaluator.resolveFrameDurationMs(MotionProfile.HIGHWAY, display, "Balanced", false, false) { 4 }
        )
        assertEquals(
            2000L,
            MotionProfileEvaluator.resolveFrameDurationMs(MotionProfile.HIGHWAY, display, "Balanced", false, true) { 4 }
        )
        assertEquals(
            200L,
            MotionProfileEvaluator.resolveFrameDurationMs(MotionProfile.CITY, display, "Custom", true, false) { key ->
                if (key == "CORNERING") 5 else 2
            }
        )
    }

    @Test
    fun unconfiguredAndBoundaryDisplayConfigsDoNotCrash() {
        val configs = listOf(
            DisplayConfig(), // Default unconfigured profile (0 ms / 0 bps) on fresh install
            DisplayConfig(frameDurationActiveMs = 50L, frameDurationIdleMs = 100L),
            DisplayConfig(frameDurationActiveMs = 75L, frameDurationIdleMs = 100L),
            DisplayConfig(frameDurationActiveMs = 1500L, frameDurationIdleMs = 500L),
        )
        val qualities = listOf("Balanced", "Max", "Battery Saver", "Custom")

        for (cfg in configs) {
            for (quality in qualities) {
                for (profile in MotionProfile.entries) {
                    for (turnNear in listOf(false, true)) {
                        for (thermal in listOf(false, true)) {
                            val frameMs = MotionProfileEvaluator.resolveFrameDurationMs(
                                profile = profile,
                                display = cfg,
                                quality = quality,
                                isTurnNear = turnNear,
                                thermalThrottled = thermal,
                            ) { 4 }
                            assertTrue("Invalid frameMs=$frameMs for $cfg", frameMs in 50L..5000L)

                            val bitrateBps = MotionProfileEvaluator.resolveBitrateBps(
                                profile = profile,
                                display = cfg,
                                quality = quality,
                                isTurnNear = turnNear,
                                thermalThrottled = thermal,
                            ) { 200 }
                            assertTrue("Invalid bitrateBps=$bitrateBps for $cfg", bitrateBps >= 0)
                        }
                    }
                }
            }
        }
    }
}
