package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MotionProfile
import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.DashSession
import io.github.saltmango.navbeam.dash.DashState
import io.github.saltmango.navbeam.nav.engine.CompiledRoute
import io.github.saltmango.navbeam.nav.engine.DefaultNavigationEngine
import io.github.saltmango.navbeam.nav.engine.Destination
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import io.github.saltmango.navbeam.dash.profile.DisplayConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Field

class NavigationModeControllerTest {

    private class FakeTimeSource : TimeSource {
        var timeMs = 1000L
        override fun wallTimeMs() = timeMs
        override fun monotonicNanos() = timeMs * 1_000_000L
    }

    private fun getPrivateField(obj: Any, fieldName: String): Any? {
        val field: Field = obj.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(obj)
    }

    @After
    fun tearDown() {
        DashProfileRepository.setActiveProfileForTest(DashProfile())
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun testArrowModeSymmetricRegression() {
        DashProfileRepository.setActiveProfileForTest(
            DashProfile(
                id = "test",
                name = "Test",
                maneuvers = mapOf("TURN_LEFT" to 0x11, "STRAIGHT" to 0x10, "BLANK" to 0x40),
            )
        )

        val timeSourceMap = FakeTimeSource()
        val engineMap = DefaultNavigationEngine(timeSourceMap)

        val timeSourceArrow = FakeTimeSource()
        val engineArrow = DefaultNavigationEngine(timeSourceArrow)

        val geom = listOf(
            GeoPoint(12.9716, 77.5946),
            GeoPoint(12.9726, 77.5956),
            GeoPoint(12.9736, 77.5966),
            GeoPoint(12.9746, 77.5976)
        )
        val cumulative = doubleArrayOf(0.0, 150.0, 300.0, 450.0)
        val maneuvers = listOf(
            Maneuver(ManeuverType.TURN_LEFT, "Turn Left", GeoPoint(12.9726, 77.5956), 150.0)
        )

        val route = CompiledRoute(
            geometry = geom,
            maneuvers = maneuvers,
            totalMeters = 450.0,
            totalSeconds = 90.0,
            cumulative = cumulative
        )

        val dest = Destination("Office", 12.9746, 77.5976)

        engineMap.setDestination(dest)
        engineMap.setRoute(route)

        engineArrow.setDestination(dest)
        engineArrow.setRoute(route)

        val scope = CoroutineScope(SupervisorJob())
        val sessionMap = DashSession(scope)
        val sessionArrow = DashSession(scope)

        val stateField = DashSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(sessionMap) as MutableStateFlow<DashState>).value = DashState.STREAMING
        (stateField.get(sessionArrow) as MutableStateFlow<DashState>).value = DashState.STREAMING

        sessionArrow.disableVideoProjection()

        val samples = listOf(
            NavigationLocation(12.9716, 77.5946, 5f, 45f, 5f, 1000L, 1_000_000_000L),
            NavigationLocation(12.9720, 77.5950, 8f, 45f, 5f, 3000L, 3_000_000_000L),
            NavigationLocation(12.9725, 77.5955, 10f, 45f, 5f, 5000L, 5_000_000_000L),
            NavigationLocation(12.9730, 77.5960, 5f, 45f, 5f, 8000L, 8_000_000_000L)
        )

        for (i in samples.indices) {
            val sample = samples[i]
            timeSourceMap.timeMs = sample.timeMs
            timeSourceArrow.timeMs = sample.timeMs

            val resultMap = engineMap.onLocation(sample)
            val resultArrow = engineArrow.onLocation(sample)

            assertEquals("Step $i NavigationState mismatch", resultMap.state.progress.remainingDistance, resultArrow.state.progress.remainingDistance)
            assertEquals("Step $i ETA mismatch", resultMap.state.progress.etaSeconds, resultArrow.state.progress.etaSeconds)
            if (resultMap.state.gps.matchedLat != null || resultArrow.state.gps.matchedLat != null) {
                assertEquals("Step $i snapping mismatch", resultMap.state.gps.matchedLat!!, resultArrow.state.gps.matchedLat!!, 1e-6)
            }

            if (resultMap.event != null || resultArrow.event != null) {
                assertNotNull(resultMap.event)
                assertNotNull(resultArrow.event)
                assertEquals(resultMap.event!!.javaClass, resultArrow.event!!.javaClass)
            }

            sessionMap.updateNavigation(resultMap.state)
            sessionArrow.updateNavigation(resultArrow.state)

            assertEquals("Step $i navManeuver mismatch", getPrivateField(sessionMap, "navManeuver"), getPrivateField(sessionArrow, "navManeuver"))
            assertEquals("Step $i navPrimaryDist mismatch", getPrivateField(sessionMap, "navPrimaryDist"), getPrivateField(sessionArrow, "navPrimaryDist"))
            assertEquals("Step $i navPrimaryUnit mismatch", getPrivateField(sessionMap, "navPrimaryUnit"), getPrivateField(sessionArrow, "navPrimaryUnit"))
            assertEquals("Step $i navTotalDist mismatch", getPrivateField(sessionMap, "navTotalDist"), getPrivateField(sessionArrow, "navTotalDist"))
            assertEquals("Step $i navTotalUnit mismatch", getPrivateField(sessionMap, "navTotalUnit"), getPrivateField(sessionArrow, "navTotalUnit"))
            assertEquals("Step $i navEta mismatch", getPrivateField(sessionMap, "navEta"), getPrivateField(sessionArrow, "navEta"))
        }

        assertEquals(true, getPrivateField(sessionMap, "videoProjectionEnabled"))
        assertEquals(false, getPrivateField(sessionArrow, "videoProjectionEnabled"))
    }

    @Test
    fun testControllersArchitectureDecoupling() {
        val navContext = object : NavigationModeContext {
            var enterNavProj: Boolean? = null
            var stopped = false
            override fun enterNavigation(projection: Boolean) { enterNavProj = projection }
            override fun stopNavigation() { stopped = true }
            override fun isNavigationRunning(): Boolean = true
        }

        val renderingContext = object : RenderingContext {
            var startedStream = false
            var stoppedStream = false
            override suspend fun startStreamPipeline(initialBitrate: Int, forceSoftware: Boolean) { startedStream = true }
            override fun stopStreamPipeline() { stoppedStream = true }
            override fun updateBitrate(bitrate: Int) {}
            override fun setFrameDuration(durationMs: Long) {}
            override suspend fun renderAndSubmitFrame() {}
            override fun prefetch(lat: Double, lng: Double) {}
            override fun prefetchRoute(geometry: List<GeoPoint>) {}
            override fun getDisplayConfig(): DisplayConfig = DisplayConfig(
                width = 640,
                height = 480,
                frameDurationActiveMs = 250L,
                frameDurationIdleMs = 500L,
                activeBitrateBps = 200_000,
                idleBitrateBps = 100_000,
            )
            override fun getStreamQuality(): String = "Mid"
            override fun useSoftwareEncoder(): Boolean = false
            override fun isStreamingActive(): Boolean = true
            override fun isThermalThrottled(): Boolean = false
            override fun currentMotionProfile(): MotionProfile = MotionProfile.STOPPED
            override fun startMediaForwarding() {}
            override fun getCustomFps(profile: String): Int = 4
            override fun getCustomBitrate(profile: String): Int = 800
            override fun isTurnNear(): Boolean = false
        }

        val arrowController = ArrowModeController(navContext)
        val mapController = MapModeController(navContext, renderingContext)

        arrowController.start(CoroutineScope(SupervisorJob()))
        assertEquals(true, navContext.enterNavProj)

        arrowController.stop()
        assertTrue(navContext.stopped)

        navContext.enterNavProj = null
        navContext.stopped = false

        mapController.start(CoroutineScope(SupervisorJob()))
        assertEquals(true, navContext.enterNavProj)

        mapController.stop()
        assertTrue(navContext.stopped)
        assertTrue(renderingContext.stoppedStream)
    }
}
