package io.github.saltmango.navbeam.maps

import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.nav.routing.PolylineCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JourneyMapRecorderTest {

    private class FakeTimeSource(var wallMs: Long = 1_700_000_000_000L) : TimeSource {
        override fun wallTimeMs(): Long = wallMs
        override fun monotonicNanos(): Long = wallMs * 1_000_000L
    }

    @Test
    fun stop_returnsNullWhenDistanceBelowMinimum() {
        val clock = FakeTimeSource()
        val recorder = JourneyMapRecorder(timeSource = clock, newSid = { "short-1" })
        recorder.start()
        recorder.add(lat = 12.9716, lng = 77.5946, speedMps = 4f, accuracyM = 5f, timeMs = clock.wallMs)
        clock.wallMs += 5_000L
        // ~11m north (below 20m minimum)
        recorder.add(lat = 12.9717, lng = 77.5946, speedMps = 4f, accuracyM = 5f, timeMs = clock.wallMs)

        assertNull(recorder.stop())
        assertFalse(recorder.isRecording)
    }

    @Test
    fun add_filtersInvalidAndNoisyFixes_andTracksElevationAndMovingTime() {
        val clock = FakeTimeSource(wallMs = 1_700_000_000_000L)
        val recorder = JourneyMapRecorder(timeSource = clock, newSid = { "map-42" })
        recorder.start()
        assertTrue(recorder.isRecording)

        // Invalid coords must be ignored
        assertNull(recorder.add(lat = Double.NaN, lng = 77.59, speedMps = 5f, accuracyM = 4f, timeMs = clock.wallMs))
        assertNull(recorder.add(lat = 95.0, lng = 77.59, speedMps = 5f, accuracyM = 4f, timeMs = clock.wallMs))

        // Valid start fix with altitude 900.0m
        val s1 = recorder.add(lat = 12.9716, lng = 77.5946, speedMps = 8f, accuracyM = 5f, altitudeM = 900.0, timeMs = clock.wallMs)
        assertNotNull(s1)
        assertEquals(1, s1!!.pointCount)

        // Noisy fix (>25m) ignored
        clock.wallMs += 5_000L
        assertNull(recorder.add(lat = 12.9800, lng = 77.5946, speedMps = 25f, accuracyM = 40f, altitudeM = 999.0, timeMs = clock.wallMs))

        // Tiny move (<5m) thinned out
        clock.wallMs += 2_000L
        assertNull(recorder.add(lat = 12.97161, lng = 77.5946, speedMps = 2f, accuracyM = 5f, altitudeM = 900.5, timeMs = clock.wallMs))

        // Climb +10m (~111m north)
        clock.wallMs += 10_000L
        recorder.add(lat = 12.9726, lng = 77.5946, speedMps = 10f, accuracyM = 5f, altitudeM = 910.0, timeMs = clock.wallMs)

        // Jitter +1.0m (<2.0m delta) should not inflate elevation gain
        clock.wallMs += 10_000L
        recorder.add(lat = 12.9736, lng = 77.5946, speedMps = 12f, accuracyM = 6f, altitudeM = 911.0, timeMs = clock.wallMs)

        // Descent then climb +5m
        clock.wallMs += 10_000L
        recorder.add(lat = 12.9746, lng = 77.5946, speedMps = 14f, accuracyM = 6f, altitudeM = 905.0, timeMs = clock.wallMs)
        clock.wallMs += 10_000L
        recorder.add(lat = 12.9756, lng = 77.5946, speedMps = 16f, accuracyM = 6f, altitudeM = 910.0, timeMs = clock.wallMs)

        val map = recorder.stop(style = JourneyMapStyle.LIGHT, routeColorArgb = 0xFF00AAFF.toInt(), title = "Hill Loop")
        assertNotNull(map)
        map!!
        assertEquals("map-42", map.sid)
        assertEquals("map-42.png", map.imageFileName)
        assertEquals("Hill Loop", map.title)
        assertEquals(JourneyMapStyle.LIGHT, map.style)
        assertEquals(0xFF00AAFF.toInt(), map.routeColorArgb)
        assertEquals(5, map.pointCount)
        assertEquals(5, PolylineCodec.decode(map.trackPolyline).size)
        assertEquals(5, JourneySamplesCodec.decode(map.samplesJson).size)
        assertEquals(47L, map.durationSec)
        assertEquals(16.0, map.maxSpeedMps, 0.01)
        assertNotNull(map.elevationGainM)
        assertEquals(15.0, map.elevationGainM!!, 0.5)
        assertTrue(map.distanceMeters in 420.0..470.0)

        // Second stop is idempotent
        assertNull(recorder.stop())
    }

    @Test
    fun stop_leavesElevationGainNullWithoutAltitudeFixes() {
        val clock = FakeTimeSource()
        val recorder = JourneyMapRecorder(timeSource = clock, newSid = { "no-alt" })
        recorder.start()
        recorder.add(lat = 12.9716, lng = 77.5946, speedMps = 10f, accuracyM = 5f, altitudeM = null, timeMs = clock.wallMs)
        clock.wallMs += 20_000L
        recorder.add(lat = 12.9736, lng = 77.5946, speedMps = 10f, accuracyM = 5f, altitudeM = null, timeMs = clock.wallMs)

        val map = recorder.stop()
        assertNotNull(map)
        assertNull(map!!.elevationGainM)
    }
}
