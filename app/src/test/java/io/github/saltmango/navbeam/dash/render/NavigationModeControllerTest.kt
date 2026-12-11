package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MotionProfile
import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.link.DashState
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DisplayConfig
import io.github.saltmango.navbeam.nav.engine.CompiledRoute
import io.github.saltmango.navbeam.nav.engine.DefaultNavigationEngine
import io.github.saltmango.navbeam.nav.engine.Destination
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationModeControllerTest {

    private class FakeTimeSource : TimeSource {
        var timeMs = 1000L
        override fun wallTimeMs() = timeMs
        override fun monotonicNanos() = timeMs * 1_000_000L
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun testArrowModeSymmetricRegression() {
        val profile = DashProfile(
            id = "test",
            name = "Test",
            maneuvers = mapOf("TURN_LEFT" to 0x11, "STRAIGHT" to 0x10, "BLANK" to 0x40),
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
        val sessionMap = DashSession(scope, profileProvider = { profile }, timeSource = timeSourceMap)
        val sessionArrow = DashSession(scope, profileProvider = { profile }, timeSource = timeSourceArrow)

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

            val mapSnap = sessionMap.currentNavSnapshot()
            val arrowSnap = sessionArrow.currentNavSnapshot()
            assertEquals("Step $i navManeuver mismatch", mapSnap.maneuver, arrowSnap.maneuver)
            assertEquals("Step $i navPrimaryDist mismatch", mapSnap.primaryDist, arrowSnap.primaryDist)
            assertEquals("Step $i navPrimaryUnit mismatch", mapSnap.primaryUnit, arrowSnap.primaryUnit)
            assertEquals("Step $i navTotalDist mismatch", mapSnap.totalDist, arrowSnap.totalDist)
            assertEquals("Step $i navTotalUnit mismatch", mapSnap.totalUnit, arrowSnap.totalUnit)
            assertEquals("Step $i navEta mismatch", mapSnap.etaHHMM, arrowSnap.etaHHMM)
        }

        assertEquals(true, sessionMap.isVideoProjectionEnabled())
        assertEquals(false, sessionArrow.isVideoProjectionEnabled())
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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun mapModeController_requestImmediateFrameWakesSleepingLoopImmediately() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = object : AppDispatchers by AppDispatchers {
            override val main = dispatcher
            override val default = dispatcher
            override val rendering = dispatcher
            override val encoder = dispatcher
        }
        val clock = object : TimeSource {
            override fun wallTimeMs(): Long = testScheduler.currentTime
            override fun monotonicNanos(): Long = testScheduler.currentTime * 1_000_000L
        }
        val navContext = object : NavigationModeContext {
            override fun enterNavigation(projection: Boolean) {}
            override fun stopNavigation() {}
            override fun isNavigationRunning() = true
        }
        var renderedFrames = 0
        val renderingContext = object : RenderingContext {
            override suspend fun startStreamPipeline(initialBitrate: Int, forceSoftware: Boolean) {}
            override fun stopStreamPipeline() {}
            override fun updateBitrate(bitrate: Int) {}
            override fun setFrameDuration(durationMs: Long) {}
            override suspend fun renderAndSubmitFrame() { renderedFrames++ }
            override fun prefetch(lat: Double, lng: Double) {}
            override fun prefetchRoute(geometry: List<GeoPoint>) {}
            override fun getDisplayConfig() = DisplayConfig(
                width = 800,
                height = 480,
                frameDurationActiveMs = 1000L,
                frameDurationIdleMs = 1000L,
                activeBitrateBps = 450_000,
                idleBitrateBps = 220_000,
            )
            override fun getStreamQuality() = "Auto"
            override fun useSoftwareEncoder() = false
            override fun isStreamingActive() = true
            override fun isThermalThrottled() = false
            override fun currentMotionProfile() = MotionProfile.HIGHWAY
            override fun startMediaForwarding() {}
            override fun getCustomFps(profile: String) = 4
            override fun getCustomBitrate(profile: String) = 800
            override fun isTurnNear() = false
        }

        val controller = MapModeController(navContext, renderingContext, dispatchers, clock)
        controller.start(backgroundScope)
        runCurrent()
        assertEquals(1, renderedFrames)

        // Advance only 100 ms into a 1000 ms frame sleep: no frame yet.
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(1, renderedFrames)

        // Joystick/profile wakeup interrupts the sleep and renders immediately.
        controller.requestImmediateFrame()
        runCurrent()
        assertEquals(2, renderedFrames)

        // Subsequent frame respects the full 1000 ms interval from the wakeup time.
        advanceTimeBy(999L)
        runCurrent()
        assertEquals(2, renderedFrames)
        advanceTimeBy(2L)
        runCurrent()
        assertEquals(3, renderedFrames)

        controller.stop()
    }
}
