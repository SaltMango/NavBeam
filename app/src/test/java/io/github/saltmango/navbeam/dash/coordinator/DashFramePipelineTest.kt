package io.github.saltmango.navbeam.dash.coordinator

import android.graphics.Bitmap
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.core.map.PrefetchProgress
import io.github.saltmango.navbeam.core.map.RecordingDashRenderer
import io.github.saltmango.navbeam.core.map.testMapRegistry
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.protocol.DashTestProfiles
import io.github.saltmango.navbeam.dash.render.DefaultCameraController
import io.github.saltmango.navbeam.dash.video.FrameStreamer
import io.github.saltmango.navbeam.dash.video.StreamFailureListener
import io.github.saltmango.navbeam.dash.video.StreamerConfig
import io.github.saltmango.navbeam.dash.video.StreamerMetrics
import io.github.saltmango.navbeam.nav.engine.NavigationState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashFramePipelineTest {
    @Test
    fun prefetchAndProgressFollowSelectedRenderer() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = object : AppDispatchers by AppDispatchers {
            override val main = dispatcher
            override val default = dispatcher
            override val rendering = dispatcher
        }
        val clock = object : TimeSource {
            override fun wallTimeMs() = 1_000L
            override fun monotonicNanos() = 1_000_000_000L
        }
        val registry = testMapRegistry(MapProviderMode.DIRECTIONS)
        val profile = DashTestProfiles.testProfile()
        val origin = GeoPoint(12.97, 77.59)
        val stop = GeoPoint(12.98, 77.61)
        val location = NavigationLocation(origin.lat, origin.lng, 0f, 0f, 5f, clock.wallTimeMs(), clock.monotonicNanos())
        val pipeline = DashFramePipeline(
            session = DashSession(backgroundScope, { profile }, dispatchers, clock),
            activeMapSystem = registry.activeSystem,
            cameraController = DefaultCameraController(clock),
            frameStreamer = NoFrames,
            scope = backgroundScope,
            dispatchers = dispatchers,
            timeSource = clock,
            profileProvider = { profile },
            streamQualityProvider = { "Auto" },
            navModeProvider = { "Map" },
            routeColorProvider = { 0 },
            routeWidthProvider = { 8f },
            customFpsProvider = { 4 },
            customBitrateProvider = { 200 },
            navigationStateProvider = { NavigationState() },
            navigationRouteProvider = { null },
            navSnapshotProvider = { NavCoordinatorSnapshot() },
            locationProvider = { location },
            lastKnownLocationProvider = { location },
            incomingCallCallerProvider = { null },
            userWantsProjectionProvider = { false },
            onStartMediaForwarding = {},
            onStopMediaForwarding = {},
            onLocationProfileChanged = {},
            onFollowModeChanged = {},
            onZoomChanged = {},
            onHeadingUpChanged = {},
            onReconnectCounted = {},
            onFatalStreamFailure = {},
        )
        val directions = registry.activeSystem.value.dashRenderer as RecordingDashRenderer
        pipeline.prefetch(0.0, 0.0)
        directions.prefetchProgress.value = PrefetchProgress(true, 1, 2)
        runCurrent()
        assertEquals(listOf(origin to null), directions.points)
        assertEquals(50, pipeline.prefetchProgress.value.percentage)

        registry.selectMode(MapProviderMode.OSM)
        val osm = registry.activeSystem.value.dashRenderer as RecordingDashRenderer
        pipeline.prefetch(stop.lat, stop.lng)
        pipeline.prefetchRoute(listOf(origin, stop))
        osm.prefetchProgress.value = PrefetchProgress(true, 1, 4)
        runCurrent()
        assertEquals(listOf(stop to origin), osm.points)
        assertEquals(listOf(listOf(origin, stop)), osm.routes)
        assertEquals(25, pipeline.prefetchProgress.value.percentage)
        assertEquals(1, directions.releases)

        directions.prefetchProgress.value = PrefetchProgress(true, 2, 3)
        runCurrent()
        assertEquals(25, pipeline.prefetchProgress.value.percentage)
        registry.release()
    }

    private object NoFrames : FrameStreamer {
        override suspend fun start(config: StreamerConfig) = error("Streaming should not start")
        override suspend fun submitFrame(bitmap: Bitmap) = error("No frames should be submitted")
        override fun setFrameDuration(durationMs: Long) = Unit
        override fun stop() = Unit
        override fun updateBitrate(bitrate: Int) = Unit
        override fun setFailureListener(listener: StreamFailureListener) = Unit
        override fun getMetrics(): StreamerMetrics = error("Streaming should not start")
        override fun isRunning() = false
    }
}
