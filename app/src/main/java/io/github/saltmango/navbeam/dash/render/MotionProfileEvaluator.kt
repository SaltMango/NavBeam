package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.core.MotionProfile
import io.github.saltmango.navbeam.dash.profile.DisplayConfig

/**
 * Pure-Kotlin speed hysteresis, transition cooldown, frame cadence, and bitrate policy
 * shared by [MapModeController] and `DashFramePipeline`.
 */
object MotionProfileEvaluator {
    const val PROFILE_COOLDOWN_MS = 5_000L
    const val STOPPED_DWELL_MS = 10_000L
    const val TURN_NEAR_METERS = 300.0

    fun isTurnNear(nextTurnDistanceM: Double?): Boolean =
        nextTurnDistanceM != null && nextTurnDistanceM <= TURN_NEAR_METERS

    /**
     * Evaluates the next raw [MotionProfile] using speed hysteresis and standstill dwell time.
     * Returns `Pair(nextProfile, updatedStoppedSinceMs)`.
     */
    fun stepHysteresis(
        current: MotionProfile,
        speedMps: Float?,
        stoppedSinceMs: Long,
        nowMs: Long,
    ): Pair<MotionProfile, Long> {
        if (speedMps == null) {
            return MotionProfile.STOPPED to stoppedSinceMs
        }
        val speedKmh = speedMps * 3.6
        return when (current) {
            MotionProfile.HIGHWAY -> {
                if (speedKmh < 35.0) MotionProfile.CITY to stoppedSinceMs
                else MotionProfile.HIGHWAY to stoppedSinceMs
            }
            MotionProfile.CITY -> when {
                speedKmh >= 40.0 -> MotionProfile.HIGHWAY to stoppedSinceMs
                speedKmh < 8.0 -> MotionProfile.SLOW to stoppedSinceMs
                else -> MotionProfile.CITY to stoppedSinceMs
            }
            MotionProfile.SLOW -> when {
                speedKmh >= 10.0 -> MotionProfile.CITY to stoppedSinceMs
                speedKmh < 2.0 -> {
                    val since = if (stoppedSinceMs == 0L) nowMs else stoppedSinceMs
                    val next = if (nowMs - since >= STOPPED_DWELL_MS) MotionProfile.STOPPED else MotionProfile.SLOW
                    next to since
                }
                else -> MotionProfile.SLOW to 0L
            }
            MotionProfile.STOPPED, MotionProfile.DISCONNECTED -> {
                if (speedKmh >= 2.0) MotionProfile.SLOW to 0L
                else MotionProfile.STOPPED to stoppedSinceMs
            }
        }
    }

    fun resolveEffectiveProfile(candidate: MotionProfile, isTurnNear: Boolean): MotionProfile =
        if (isTurnNear && candidate != MotionProfile.DISCONNECTED) MotionProfile.HIGHWAY else candidate

    /**
     * Enforces a 5 s cooldown between active moving profiles (`HIGHWAY`, `CITY`, `SLOW`),
     * while allowing immediate transitions into/out of `DISCONNECTED`, out of `STOPPED`, or
     * under thermal throttling.
     */
    fun shouldApplyTransition(
        current: MotionProfile,
        effective: MotionProfile,
        lastTransitionMs: Long,
        nowMs: Long,
        thermalThrottled: Boolean,
    ): Boolean {
        if (current == effective && !thermalThrottled) return false
        val isMovingCurrent =
            current == MotionProfile.HIGHWAY || current == MotionProfile.CITY || current == MotionProfile.SLOW
        if (isMovingCurrent &&
            effective != MotionProfile.DISCONNECTED &&
            !thermalThrottled &&
            nowMs - lastTransitionMs < PROFILE_COOLDOWN_MS
        ) {
            return false
        }
        return true
    }

    fun resolveLocationProfile(effective: MotionProfile, thermalThrottled: Boolean): MotionProfile =
        if (thermalThrottled && effective != MotionProfile.DISCONNECTED) MotionProfile.STOPPED else effective

    fun resolveSocketTimeoutMs(effective: MotionProfile, thermalThrottled: Boolean): Int = when (effective) {
        MotionProfile.HIGHWAY, MotionProfile.CITY -> if (thermalThrottled) 1000 else 500
        MotionProfile.SLOW, MotionProfile.STOPPED, MotionProfile.DISCONNECTED -> 1000
    }

    fun resolveBitrateBps(
        profile: MotionProfile,
        display: DisplayConfig,
        quality: String,
        isTurnNear: Boolean,
        thermalThrottled: Boolean,
        customBitrateKbps: (String) -> Int,
    ): Int {
        val activeBps = display.activeBitrateBps.coerceIn(50_000, 3_000_000)
        val idleBps = display.idleBitrateBps.coerceIn(50_000, activeBps)
        val cityBps = ((activeBps * 3) / 4).coerceIn(idleBps, activeBps)
        val maxBps = (activeBps * 2).coerceAtMost(3_000_000)
        val maxCityBps = ((activeBps * 3) / 2).coerceAtMost(maxBps)

        if (profile == MotionProfile.DISCONNECTED) return 0
        if (thermalThrottled) return idleBps

        if (isTurnNear) {
            return when (quality) {
                "Max" -> 600_000
                "RE Stock" -> 614_400
                "Custom" -> customBitrateKbps("CORNERING") * 1000
                else -> 600_000
            }
        }

        return when (profile) {
            MotionProfile.HIGHWAY -> when (quality) {
                "Max" -> maxBps
                "Smooth" -> 400_000
                "RE Stock" -> 204_800
                "Battery Saver" -> idleBps
                "Custom" -> customBitrateKbps("HIGHWAY") * 1000
                else -> activeBps
            }
            MotionProfile.CITY -> when (quality) {
                "Max" -> maxCityBps
                "Smooth" -> 400_000
                "RE Stock" -> 204_800
                "Battery Saver" -> idleBps
                "Custom" -> customBitrateKbps("CITY") * 1000
                else -> activeBps
            }
            MotionProfile.SLOW -> when (quality) {
                "Max" -> activeBps
                "Smooth" -> 400_000
                "RE Stock" -> 102_400
                "Battery Saver" -> idleBps
                "Custom" -> customBitrateKbps("SLOW") * 1000
                else -> idleBps
            }
            MotionProfile.STOPPED -> when (quality) {
                "Max" -> cityBps
                "Smooth" -> 400_000
                "RE Stock" -> 102_400
                "Battery Saver" -> idleBps
                "Custom" -> customBitrateKbps("STOPPED") * 1000
                else -> idleBps
            }
            MotionProfile.DISCONNECTED -> 0
        }
    }

    fun resolveFrameDurationMs(
        profile: MotionProfile,
        display: DisplayConfig,
        quality: String,
        isTurnNear: Boolean,
        thermalThrottled: Boolean,
        customFps: (String) -> Int,
    ): Long {
        val activeMs = display.frameDurationActiveMs.coerceIn(50L, 2000L)
        val idleMs = display.frameDurationIdleMs.coerceIn(maxOf(100L, activeMs), 5000L)
        val cityMs = ((activeMs * 4L) / 3L).coerceIn(activeMs, idleMs)
        val stoppedMs = (idleMs * 2L).coerceIn(idleMs, 5000L)
        // activeMs can be as low as 50 ms (unconfigured default DisplayConfig or 20 FPS profiles),
        // so keep the lower bound <= activeMs to avoid an empty coerceIn range.
        val maxFastMs = (activeMs / 2L).coerceIn(50L, activeMs)
        val maxCityMs = ((maxFastMs * 4L) / 3L).coerceIn(maxFastMs, activeMs)

        if (thermalThrottled && profile != MotionProfile.DISCONNECTED) {
            return stoppedMs
        }
        if (isTurnNear) {
            return when (quality) {
                "Max" -> 125L
                "RE Stock" -> 250L
                "Custom" -> (1000L / customFps("CORNERING").coerceAtLeast(1)).coerceIn(100L, 2000L)
                else -> 167L
            }
        }
        return when (quality) {
            "Max" -> when (profile) {
                MotionProfile.HIGHWAY -> maxFastMs
                MotionProfile.CITY -> maxCityMs
                MotionProfile.SLOW -> activeMs
                MotionProfile.STOPPED, MotionProfile.DISCONNECTED -> idleMs
            }
            "Smooth" -> when (profile) {
                MotionProfile.HIGHWAY, MotionProfile.CITY -> 167L
                MotionProfile.SLOW, MotionProfile.STOPPED, MotionProfile.DISCONNECTED -> 333L
            }
            "RE Stock" -> when (profile) {
                MotionProfile.HIGHWAY, MotionProfile.CITY -> 250L
                MotionProfile.SLOW, MotionProfile.STOPPED, MotionProfile.DISCONNECTED -> 500L
            }
            "Battery Saver" -> when (profile) {
                MotionProfile.HIGHWAY -> idleMs
                MotionProfile.CITY -> idleMs
                MotionProfile.SLOW -> stoppedMs
                MotionProfile.STOPPED, MotionProfile.DISCONNECTED -> stoppedMs
            }
            "Custom" -> when (profile) {
                MotionProfile.HIGHWAY -> (1000L / customFps("HIGHWAY").coerceAtLeast(1)).coerceIn(100L, 2000L)
                MotionProfile.CITY -> (1000L / customFps("CITY").coerceAtLeast(1)).coerceIn(100L, 2000L)
                MotionProfile.SLOW -> (1000L / customFps("SLOW").coerceAtLeast(1)).coerceIn(100L, 2000L)
                MotionProfile.STOPPED, MotionProfile.DISCONNECTED -> (1000L / customFps("STOPPED").coerceAtLeast(1)).coerceIn(100L, 2000L)
            }
            else -> when (profile) {
                MotionProfile.HIGHWAY -> activeMs
                MotionProfile.CITY -> activeMs
                MotionProfile.SLOW -> idleMs
                MotionProfile.STOPPED, MotionProfile.DISCONNECTED -> stoppedMs
            }
        }
    }
}
