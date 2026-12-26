package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.core.TimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraControllerTest {

    private class FakeTimeSource : TimeSource {
        var wallMs = 1000L
        var monoNanos = 1_000_000_000L

        override fun wallTimeMs(): Long = wallMs
        override fun monotonicNanos(): Long = monoNanos

        fun advance(ms: Long) {
            wallMs += ms
            monoNanos += ms * 1_000_000L
        }
    }

    private fun testProject(lat: Double, lng: Double, bearingDeg: Double, distM: Double): Pair<Double, Double> {
        val r = 6371000.0
        val br = Math.toRadians(bearingDeg)
        val dr = distM / r
        val lat1 = Math.toRadians(lat)
        val lng1 = Math.toRadians(lng)
        val lat2 = Math.asin(Math.sin(lat1) * Math.cos(dr) + Math.cos(lat1) * Math.sin(dr) * Math.cos(br))
        val lng2 = lng1 + Math.atan2(
            Math.sin(br) * Math.sin(dr) * Math.cos(lat1),
            Math.cos(dr) - Math.sin(lat1) * Math.sin(lat2),
        )
        return Math.toDegrees(lat2) to Math.toDegrees(lng2)
    }

    @Test
    fun testManualPanTimeout() {
        val timeSource = FakeTimeSource()
        val controller = DefaultCameraController(timeSource)

        val loc = NavigationLocation(
            latitude = 37.7749,
            longitude = -122.4194,
            speedMps = 0f,
            bearing = 0f,
            accuracy = 10f,
            timeMs = 1000L,
            elapsedRealtimeNanos = 1_000_000_000L
        )
        val target = CameraTarget(loc, null, null)

        var pos = controller.update(target)
        assertTrue(pos.followMode)

        controller.panBy(50f, -50f)
        pos = controller.update(target)
        assertFalse(pos.followMode)
        assertEquals(50f, pos.panX, 0.01f)

        timeSource.advance(4000)
        pos = controller.update(target)
        assertFalse(pos.followMode)
        assertEquals(50f, pos.panX, 0.01f)

        timeSource.advance(5000)
        pos = controller.update(target)
        assertTrue(pos.followMode)
        assertEquals(0f, pos.panX, 0.01f)
        assertEquals(0f, pos.panY, 0.01f)
    }

    @Test
    fun testMathematicalRegression() {
        val timeSource = FakeTimeSource()
        val controller = DefaultCameraController(timeSource)

        var oldCamLat = 0.0
        var oldCamLng = 0.0
        var oldCamHdg = 0f
        var oldCamInit = false

        fun oldUpdate(targetLat: Double, targetLng: Double, rawHeading: Float, speed: Float, dt: Double, acc: Float) {
            val heading = if (speed >= 2.0f) rawHeading else if (oldCamInit) oldCamHdg else 0f
            val tau = when {
                acc > 30f -> DefaultCameraController.SMOOTH_TAU * 2.0
                acc > 15f -> DefaultCameraController.SMOOTH_TAU * 1.5
                else      -> DefaultCameraController.SMOOTH_TAU
            }
            val a = if (oldCamInit) (1.0 - Math.exp(-dt / tau)) else 1.0
            if (!oldCamInit) {
                oldCamLat = targetLat
                oldCamLng = targetLng
                oldCamHdg = heading
                oldCamInit = true
            } else {
                oldCamLat += (targetLat - oldCamLat) * a
                oldCamLng += (targetLng - oldCamLng) * a
                val dh = (((heading - oldCamHdg) % 360f) + 540f) % 360f - 180f
                oldCamHdg += dh * a.toFloat()
            }
        }

        val baseLat = 37.7749
        val baseLng = -122.4194
        var timeMs = 10000L
        timeSource.wallMs = timeMs
        timeSource.monoNanos = timeMs * 1_000_000L

        for (i in 1..100) {
            val rawLat = baseLat + (i * 0.0001)
            val rawLng = baseLng + (i * 0.0001)
            val heading = (i * 2.5f) % 360f
            val acc = 10f
            val dtMs = 250L
            val speed = if (i > 50) 5f else 0f

            val targetLat: Double
            val targetLng: Double
            if (speed > 0.5f) {
                val conf = ((60f - acc) / 30f).toDouble().coerceIn(0.25, 1.0)
                val dist = speed.toDouble() * (DefaultCameraController.SMOOTH_TAU + DefaultCameraController.DISPLAY_LEAD_S) * conf
                val proj = testProject(rawLat, rawLng, heading.toDouble(), dist)
                targetLat = proj.first
                targetLng = proj.second
            } else {
                targetLat = rawLat
                targetLng = rawLng
            }

            val loc = NavigationLocation(
                latitude = rawLat,
                longitude = rawLng,
                speedMps = speed,
                bearing = heading,
                accuracy = acc,
                timeMs = timeMs,
                elapsedRealtimeNanos = timeMs * 1_000_000L
            )
            val target = CameraTarget(loc, null, null)

            val pos = controller.update(target)

            val dt = if (i == 1) 0.042 else dtMs / 1000.0
            oldUpdate(targetLat, targetLng, heading, speed, dt, acc)

            assertEquals("Mismatch in Lat at step $i", oldCamLat, pos.center.lat, 1e-6)
            assertEquals("Mismatch in Lng at step $i", oldCamLng, pos.center.lng, 1e-6)
            assertEquals("Mismatch in Heading at step $i", oldCamHdg, pos.heading, 1e-2f)

            timeMs += dtMs
            timeSource.advance(dtMs)
        }
    }

    @Test
    fun highSpeedCamera_compensatesSmoothingLagWithoutTrailingRawGps() {
        val timeSource = FakeTimeSource()
        val controller = DefaultCameraController(timeSource)

        val speedMps = 22.2f // ~80 km/h moving due North
        var fixLat = 12.9716
        val fixLng = 77.5946
        var fixTimeMs = 1_000L
        var fixMonoNanos = 1_000_000_000L

        // Simulate 250 ms render ticks with 500 ms GPS fixes (moderate 20 m accuracy).
        for (tick in 0 until 20) {
            if (tick % 2 == 0 && tick > 0) {
                // Vehicle advanced 22.2 * 0.5 = 11.1 m North since last fix.
                fixLat = testProject(fixLat, fixLng, 0.0, speedMps * 0.5).first
                fixTimeMs = timeSource.wallTimeMs()
                fixMonoNanos = timeSource.monotonicNanos()
            }
            val elapsedSinceFixSec = (timeSource.monotonicNanos() - fixMonoNanos) / 1_000_000_000.0
            val trueLat = testProject(fixLat, fixLng, 0.0, speedMps * elapsedSinceFixSec).first
            val loc = NavigationLocation(
                latitude = fixLat,
                longitude = fixLng,
                speedMps = speedMps,
                bearing = 0f,
                accuracy = 20f,
                timeMs = fixTimeMs,
                elapsedRealtimeNanos = fixMonoNanos,
            )
            val pos = controller.update(CameraTarget(loc, null, null))
            if (tick >= 8) {
                // Smoothed camera must never trail behind the true real-time bike position.
                assertTrue(
                    "Tick $tick trailed true position: camLat=${pos.center.lat} trueLat=$trueLat",
                    pos.center.lat >= trueLat,
                )
            }
            timeSource.advance(250L)
        }
    }

    @Test
    fun persistentOffsetAndBaseZoom_surviveTimeoutZoomRecenterAndReset() {
        val timeSource = FakeTimeSource()
        val controller = DefaultCameraController(timeSource)
        val loc = NavigationLocation(
            latitude = 12.9716,
            longitude = 77.5946,
            speedMps = 0f,
            bearing = 0f,
            accuracy = 10f,
            timeMs = 1_000L,
            elapsedRealtimeNanos = 1_000_000_000L,
        )
        val target = CameraTarget(loc, null, null)

        controller.setBaseZoom(14)
        controller.setPanOffset(-12f, 8f)
        assertEquals(14, controller.getBaseZoom())
        assertEquals(-12f to 8f, controller.getPanOffset())

        // Temporary manual pan adds on top and times out back to the persistent offset.
        controller.panBy(20f, -10f)
        var pos = controller.update(target)
        assertFalse(pos.followMode)
        assertEquals(8f, pos.panX, 0.01f)
        assertEquals(-2f, pos.panY, 0.01f)

        timeSource.advance(9_000L)
        pos = controller.update(target)
        assertTrue(pos.followMode)
        assertEquals(-12f, pos.panX, 0.01f)
        assertEquals(8f, pos.panY, 0.01f)

        // Zoom and recenter preserve the persistent pixel offset.
        controller.zoomIn()
        controller.zoomOut()
        controller.recenter()
        pos = controller.getPosition()
        assertEquals(-12f, pos.panX, 0.01f)
        assertEquals(8f, pos.panY, 0.01f)

        // Reset preserves both persistent offset and base zoom.
        controller.reset()
        pos = controller.getPosition()
        assertEquals(14, pos.zoom)
        assertEquals(-12f, pos.panX, 0.01f)
        assertEquals(8f, pos.panY, 0.01f)

        // Non-finite inputs sanitize to 0 and zoom clamps to 11..20.
        controller.setPanOffset(Float.NaN, Float.POSITIVE_INFINITY)
        assertEquals(0f to 0f, controller.getPanOffset())
        controller.setBaseZoom(99)
        assertEquals(20, controller.getBaseZoom())
        controller.setBaseZoom(1)
        assertEquals(11, controller.getBaseZoom())
    }
}
