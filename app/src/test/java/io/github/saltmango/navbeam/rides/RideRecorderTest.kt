package io.github.saltmango.navbeam.rides

import io.github.saltmango.navbeam.core.TimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideRecorderTest {

    private class FakeTimeSource(var wallMs: Long = 1_000_000L) : TimeSource {
        override fun wallTimeMs(): Long = wallMs
        override fun monotonicNanos(): Long = wallMs * 1_000_000L
    }

    @Test
    fun stop_returnsNullForShortOrStationarySessions() {
        val clock = FakeTimeSource()
        val recorder = RideRecorder(
            timeSource = clock,
            newSid = { "sid-1" },
            deviceModel = "TestPhone",
            androidVersion = "15",
            onRideRecorded = {},
        )

        recorder.start(startBattery = 90, startBatteryTemp = 28.0, destinationName = "Cafe", stopNames = emptyList())
        assertTrue(recorder.isRecording)

        // Two fixes only ~50m apart (below 150m minimum)
        recorder.add(lat = 12.9716, lng = 77.5946, speedMps = 5f, accuracyM = 5f, timeMs = clock.wallMs)
        clock.wallMs += 10_000L
        recorder.add(lat = 12.97205, lng = 77.5946, speedMps = 5f, accuracyM = 5f, timeMs = clock.wallMs)
        clock.wallMs += 10_000L

        val ride = stopWithDefaults(recorder)
        assertNull("Short <150m session should not be persisted", ride)
        assertFalse(recorder.isRecording)
    }

    @Test
    fun add_filtersNoisyFixesAndStationaryDrift_thenProducesCompleteRide() {
        val clock = FakeTimeSource(wallMs = 1_000_000L)
        var recordedEventCount = 0
        val recorder = RideRecorder(
            timeSource = clock,
            newSid = { "sid-ride-42" },
            deviceModel = "Pixel",
            androidVersion = "15",
            onRideRecorded = { recordedEventCount++ },
        )

        recorder.start(
            startBattery = 88,
            startBatteryTemp = 29.5,
            destinationName = "Nandi Hills",
            stopNames = listOf("Fuel Stop", "Viewpoint"),
        )

        // Initial valid fix
        recorder.add(lat = 12.9716, lng = 77.5946, speedMps = 12f, accuracyM = 4f, timeMs = clock.wallMs)
        // Imprecise fix (>20m) must be ignored completely
        clock.wallMs += 5_000L
        recorder.add(lat = 12.9800, lng = 77.5946, speedMps = 30f, accuracyM = 45f, timeMs = clock.wallMs)
        // Stationary drift (<0.7 m/s) moves reference point without adding distance
        clock.wallMs += 5_000L
        recorder.add(lat = 12.9718, lng = 77.5946, speedMps = 0.2f, accuracyM = 5f, timeMs = clock.wallMs)
        // Genuine ride movement (~222m north per 0.002 deg lat)
        clock.wallMs += 50_000L
        recorder.add(lat = 12.9738, lng = 77.5946, speedMps = 15f, accuracyM = 5f, timeMs = clock.wallMs)

        val ride = recorder.stop(
            endBattery = 85,
            endBatteryTemp = 33.0,
            thermalThrottled = false,
            reconnectCount = 1,
            gpsAccuracyAvg = 4.8,
            gpsFixCount = 3,
            gpsIntervalAvgMs = 1000L,
            gpsDropsCount = 0,
            recalcCount = 0,
            avgFps = 18.0,
            skippedFrames = 2,
            totalBytesSent = 300_000L,
            avgEncodeTimeMs = 7.5,
            avgNetworkLatencyMs = 3.2,
            encoderMode = "Hardware",
            navMode = "Map",
            streamQuality = "Balanced",
        )

        assertNotNull(ride)
        ride!!
        assertEquals("sid-ride-42", ride.sid)
        assertEquals(60L, ride.durationSec)
        assertEquals(15.0, ride.maxSpeedMps, 0.01)
        assertEquals(3, ride.batteryUsed)
        assertEquals(3.0, ride.batteryUsedPerMin, 0.001)
        assertEquals(40.0, ride.avgBitrateKbps, 0.01)
        assertEquals("Nandi Hills", ride.destinationName)
        assertEquals("Fuel Stop, Viewpoint", ride.stops)
        assertEquals("Pixel", ride.deviceModel)
        assertEquals("15", ride.androidVersion)
        assertEquals(1, recordedEventCount)
        assertTrue("Track polyline must be populated", ride.trackPolyline.isNotBlank())
        assertTrue("Distance should exclude stationary drift & noisy jump", ride.distanceMeters in 200.0..245.0)
    }

    private fun stopWithDefaults(recorder: RideRecorder): Ride? = recorder.stop(
        endBattery = 89,
        endBatteryTemp = 29.0,
        thermalThrottled = false,
        reconnectCount = 0,
        gpsAccuracyAvg = 5.0,
        gpsFixCount = 2,
        gpsIntervalAvgMs = 1000L,
        gpsDropsCount = 0,
        recalcCount = 0,
        avgFps = 15.0,
        skippedFrames = 0,
        totalBytesSent = 1000L,
        avgEncodeTimeMs = 5.0,
        avgNetworkLatencyMs = 2.0,
        encoderMode = "Hardware",
        navMode = "Map",
        streamQuality = "Balanced",
    )
}
