package io.github.saltmango.navbeam.nav.location

import android.location.LocationManager
import io.github.saltmango.navbeam.core.MotionProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationFixFilterTest {

    @Test
    fun fusedFixesAreAcceptedImmediatelyAfterGpsSeed_whileNetworkFixesWait() {
        val filter = LocationFixFilter()
        val seededGps = LocationSample(
            provider = LocationManager.GPS_PROVIDER,
            latitude = 12.9716,
            longitude = 77.5946,
            speedMps = 0f,
            hasSpeed = true,
            accuracy = 10f,
            timeMs = 1_000L,
        )
        // 500 ms later, FusedLocationProvider delivers a moving fix: must NOT be blocked by GPS_STALE_MS.
        val fusedFix = LocationSample(
            provider = "fused",
            latitude = 12.9717,
            longitude = 77.5946,
            speedMps = 12f,
            hasSpeed = true,
            accuracy = 12f,
            timeMs = 1_500L,
        )
        assertTrue(filter.shouldAccept(seededGps, fusedFix))

        // Low-accuracy network fix arriving shortly after a primary fix is suppressed.
        val networkFix = LocationSample(
            provider = LocationManager.NETWORK_PROVIDER,
            latitude = 12.9718,
            longitude = 77.5946,
            speedMps = 12f,
            hasSpeed = true,
            accuracy = 30f,
            timeMs = 2_000L,
        )
        assertFalse(filter.shouldAccept(fusedFix, networkFix))
    }

    @Test
    fun movingFixesBypassAccuracyJitterGate_whileStationaryDriftIsFiltered() {
        val filter = LocationFixFilter().apply { setProfile(MotionProfile.HIGHWAY) }
        val start = LocationSample(
            provider = "fused",
            latitude = 12.97160,
            longitude = 77.59460,
            speedMps = 15f, // 54 km/h
            hasSpeed = true,
            accuracy = 24f, // stationary jitter threshold would be 12 m
            timeMs = 10_000L,
        )
        // 250 ms later at 15 m/s -> ~3.75 m (< 12 m): must STILL be accepted when moving.
        val movingStep = start.copy(
            latitude = 12.971634,
            timeMs = 10_250L,
        )
        assertTrue(filter.shouldAccept(start, movingStep))

        // Stationary small drift (< threshold and < 4 s) is suppressed.
        val stationaryStart = start.copy(speedMps = 0f)
        val stationaryDrift = stationaryStart.copy(
            latitude = 12.971620, // ~2.2 m < 12 m threshold
            timeMs = 10_500L,
        )
        assertFalse(filter.shouldAccept(stationaryStart, stationaryDrift))

        // After 4 s heartbeat window, stationary fix is allowed through.
        assertTrue(filter.shouldAccept(stationaryStart, stationaryDrift.copy(timeMs = 14_500L)))
    }

    @Test
    fun impossibleTeleportJumpIsRejected() {
        val filter = LocationFixFilter()
        val cur = LocationSample(
            provider = "fused",
            latitude = 12.9716,
            longitude = 77.5946,
            speedMps = 20f,
            hasSpeed = true,
            accuracy = 10f,
            timeMs = 1_000L,
        )
        // > 1 km in 1 second (> 85 m/s) is rejected.
        val teleport = cur.copy(
            latitude = 12.9820,
            timeMs = 2_000L,
        )
        assertFalse(filter.shouldAccept(cur, teleport))
    }
}
