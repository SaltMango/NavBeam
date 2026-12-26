package io.github.saltmango.navbeam.dash.coordinator

import android.graphics.Bitmap
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.MotionProfile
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
import io.github.saltmango.navbeam.core.map.DashMapStyle
import io.github.saltmango.navbeam.core.map.DashStylePreference
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.core.map.hudHalfWidth
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import io.github.saltmango.navbeam.dash.render.CameraPosition
import io.github.saltmango.navbeam.nav.engine.NavigationGpsStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashFramePipelineTest {
    @Test
    fun stationaryOsmIsDirtyWhenStyleTilesOrRouteChange() {
        val vector = VectorRenderState(
            style = DashStylePreference.Auto.resolve(false), shape = DisplayShape.RECTANGLE,
            revision = 0, headingUp = false, route = listOf(GeoPoint(13.0, 77.0)),
            routeColor = 0, routeWidth = 8f, gps = NavigationGpsStatus.GOOD,
            eta = null, arrival = 0, recalculating = false, caller = null,
        )
        val stationary = RenderState(0, 0, 15, 0, routePointsSize = 1, panX = 0f, panY = 0f,
            renderer = RecordingDashRenderer(), vectorState = vector)
        assertEquals(stationary, stationary.copy(vectorState = vector.copy()))
        assertNotEquals(stationary, stationary.copy(routeWidth = 14f))
        assertNotEquals(stationary, stationary.copy(routeColor = 0x112233))
        assertNotEquals(stationary, stationary.copy(vectorState = vector.copy(routeWidth = 14f)))
        assertNotEquals(stationary, stationary.copy(vectorState = vector.copy(revision = 1)))
        assertNotEquals(stationary, stationary.copy(vectorState = vector.copy(
            style = DashStylePreference.Auto.resolve(true),
        )))
        assertNotEquals(stationary, stationary.copy(vectorState = vector.copy(shape = DisplayShape.CIRCLE)))
        assertNotEquals(stationary, stationary.copy(vectorState = vector.copy(route = listOf(GeoPoint(14.0, 77.0)))))
        assertNotEquals(stationary, stationary.copy(vectorState = vector.copy(osmTheme = OsmMapTheme.MIDNIGHT)))
        assertEquals(DashStylePreference.Day.resolve(false), DashStylePreference.Day.resolve(true))
        assertEquals(DashStylePreference.Night.resolve(false), DashStylePreference.Night.resolve(true))
    }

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
        var thermallyLimited = true
        val pipeline = DashFramePipeline(
            session = DashSession(backgroundScope, { profile }, dispatchers, clock),
            activeMapSystem = registry.activeSystem,
            cameraController = DefaultCameraController(clock),
            frameStreamer = NoFrames,
            scope = backgroundScope,
            dispatchers = dispatchers,
            timeSource = clock,
            profileProvider = { profile },
            osmThermalStatusProvider = { thermallyLimited },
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
        assertEquals(false, pipeline.isThermalThrottled())
        val directions = registry.activeSystem.value.dashRenderer as RecordingDashRenderer
        pipeline.prefetch(0.0, 0.0)
        directions.prefetchProgress.value = PrefetchProgress(true, 1, 2)
        runCurrent()
        assertEquals(listOf(origin to null), directions.points)
        assertEquals(50, pipeline.prefetchProgress.value.percentage)

        registry.selectMode(MapProviderMode.OSM)
        assertEquals(true, pipeline.isThermalThrottled())
        thermallyLimited = false
        assertEquals(false, pipeline.isThermalThrottled())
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

    @Test
    fun googleDashFrameReceivesNightStyleCircleBezelTilt3dAndManeuver() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = object : AppDispatchers by AppDispatchers {
            override val main = dispatcher
            override val default = dispatcher
            override val rendering = dispatcher
        }
        val clock = object : TimeSource {
            override fun wallTimeMs() = 1_700_000_000_000L
            override fun monotonicNanos() = 1_000_000_000L
        }
        val registry = testMapRegistry(MapProviderMode.ROUTES)
        val baseProfile = DashTestProfiles.testProfile()
        val profile = baseProfile.copy(display = baseProfile.display.copy(shape = DisplayShape.CIRCLE))
        val pipeline = DashFramePipeline(
            session = DashSession(backgroundScope, { profile }, dispatchers, clock),
            activeMapSystem = registry.activeSystem,
            cameraController = DefaultCameraController(clock),
            frameStreamer = NoFrames,
            scope = backgroundScope,
            dispatchers = dispatchers,
            timeSource = clock,
            profileProvider = { profile },
            mapStyleProvider = { DashMapStyle.Night },
            streamQualityProvider = { "Balanced" },
            navModeProvider = { "Map" },
            routeColorProvider = { 0xFF38BDF8.toInt() },
            routeWidthProvider = { 10f },
            customFpsProvider = { 4 },
            customBitrateProvider = { 200 },
            navigationStateProvider = { NavigationState() },
            navigationRouteProvider = { null },
            navSnapshotProvider = { NavCoordinatorSnapshot(etaMinutes = 12, maneuver = "Turn right") },
            locationProvider = { null },
            lastKnownLocationProvider = { null },
            incomingCallCallerProvider = { "Rider" },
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

        val frame = pipeline.buildDashMapFrame(
            centerLat = 12.97,
            centerLng = 77.59,
            heading = 90f,
            remainingM = 1250.0,
            camPos = CameraPosition(GeoPoint(12.97, 77.59), 90f, 16, 0f, 0f, true),
            locPresent = true,
            navState = NavigationState(),
            route = null,
            snap = NavCoordinatorSnapshot(etaMinutes = 12, maneuver = "Turn right"),
            headingUp = true,
            maneuverText = "250 m · Turn right",
        )
        assertEquals(DashMapStyle.Night, frame.mapStyle)
        assertEquals(DisplayShape.CIRCLE, frame.displayShape)
        assertTrue(frame.tilt3d)
        assertEquals("250 m · Turn right", frame.maneuverText)
        assertEquals("Rider", frame.incomingCallCaller)

        val baseState = RenderState(
            centerLatBucket = 0,
            centerLngBucket = 0,
            zoom = 16,
            bearingBucket = 0,
            mapStyle = DashMapStyle.Day.name,
            routePointsSize = 2,
            panX = 0f,
            panY = 0f,
            renderer = registry.activeSystem.value.dashRenderer,
            displayShape = DisplayShape.RECTANGLE,
            maneuverText = "100 m · Left",
        )
        assertNotEquals(baseState, baseState.copy(mapStyle = DashMapStyle.Night.name))
        assertNotEquals(baseState, baseState.copy(displayShape = DisplayShape.CIRCLE))
        assertNotEquals(baseState, baseState.copy(maneuverText = "50 m · Right"))

        val edgeHalf = hudHalfWidth(480, 480, 40f, 70f, circle = true)
        val centerHalf = hudHalfWidth(480, 480, 220f, 260f, circle = true)
        assertTrue(edgeHalf < centerHalf)
        assertEquals(232f, hudHalfWidth(480, 480, 40f, 70f, circle = false), 0.01f)
        registry.release()
    }

    @Test
    fun renderState_detectsRendererRevisionAndDeduplicatesSubMinuteEtaJitter() {
        val renderer = RecordingDashRenderer()
        val base = RenderState(
            centerLatBucket = 100L,
            centerLngBucket = 200L,
            zoom = 16,
            bearingBucket = 0,
            routePointsSize = 2,
            panX = 0f,
            panY = 0f,
            renderer = renderer,
            etaMinutes = 12,
            etaArrivalMinuteBucket = 1_700_000_000_000L / 60_000L,
            rendererRevision = 1L,
        )
        // Jitter within the same minute keeps RenderState equal.
        val sameMinute = base.copy(etaArrivalMinuteBucket = (1_700_000_000_000L + 15_000L) / 60_000L)
        assertEquals(base, sameMinute)

        // Crossing a minute boundary or loading a new tile revision marks frame dirty.
        assertNotEquals(base, base.copy(etaArrivalMinuteBucket = base.etaArrivalMinuteBucket + 1L))
        assertNotEquals(base, base.copy(rendererRevision = 2L))
    }

    @Test
    fun renderAndSubmitFrame_usesDirectCanvasDrawWhenNoPreviewSubscribers() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = object : AppDispatchers by AppDispatchers {
            override val main = dispatcher
            override val default = dispatcher
            override val rendering = dispatcher
            override val encoder = dispatcher
        }
        val clock = object : TimeSource {
            override fun wallTimeMs() = 1_000L
            override fun monotonicNanos() = 1_000_000_000L
        }
        val registry = testMapRegistry(MapProviderMode.ROUTES)
        val profile = DashTestProfiles.testProfile()
        var submitDrawCalls = 0
        var submitFrameCalls = 0
        val locationProfiles = mutableListOf<MotionProfile>()
        val recordingStreamer = object : FrameStreamer {
            private var running = false
            override suspend fun start(config: StreamerConfig) { running = true }
            override suspend fun submitFrame(bitmap: Bitmap) { submitFrameCalls++ }
            override suspend fun submitDraw(drawBlock: (android.graphics.Canvas) -> Unit) { submitDrawCalls++ }
            override fun setFrameDuration(durationMs: Long) = Unit
            override fun stop() { running = false }
            override fun updateBitrate(bitrate: Int) = Unit
            override fun setFailureListener(listener: StreamFailureListener) = Unit
            override fun getMetrics() = StreamerMetrics(0, 0, 0, 0, 0, 0, "Hardware")
            override fun isRunning() = running
        }

        val pipeline = DashFramePipeline(
            session = DashSession(backgroundScope, { profile }, dispatchers, clock),
            activeMapSystem = registry.activeSystem,
            cameraController = DefaultCameraController(clock),
            frameStreamer = recordingStreamer,
            scope = backgroundScope,
            dispatchers = dispatchers,
            timeSource = clock,
            profileProvider = { profile },
            streamQualityProvider = { "Max" },
            navModeProvider = { "Map" },
            routeColorProvider = { 0 },
            routeWidthProvider = { 8f },
            customFpsProvider = { 4 },
            customBitrateProvider = { 200 },
            navigationStateProvider = { NavigationState() },
            navigationRouteProvider = { null },
            navSnapshotProvider = { NavCoordinatorSnapshot() },
            locationProvider = { null },
            lastKnownLocationProvider = { null },
            incomingCallCallerProvider = { null },
            userWantsProjectionProvider = { true },
            onStartMediaForwarding = {},
            onStopMediaForwarding = {},
            onLocationProfileChanged = { locationProfiles += it },
            onFollowModeChanged = {},
            onZoomChanged = {},
            onHeadingUpChanged = {},
            onReconnectCounted = {},
            onFatalStreamFailure = {},
        )

        pipeline.startStreamPipeline(initialBitrate = 450_000, forceSoftware = false)
        pipeline.renderAndSubmitFrame()
        pipeline.renderAndSubmitFrame()

        assertEquals(listOf(MotionProfile.HIGHWAY), locationProfiles)
        assertEquals(2, submitDrawCalls)
        assertEquals(0, submitFrameCalls)
        pipeline.stopStreamPipeline()
        registry.release()
    }

    @Test
    fun renderAndSubmitFrame_callsPrepareFrameBeforeLockingHardwareCanvas() = runTest {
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
        val events = mutableListOf<String>()
        val probeRenderer = object : io.github.saltmango.navbeam.core.map.DashMapRenderer {
            override val prefetchProgress = kotlinx.coroutines.flow.MutableStateFlow(PrefetchProgress())
            override fun prefetch(lat: Double, lng: Double, fromLat: Double?, fromLng: Double?) = Unit
            override fun prefetchZoom(lat: Double, lng: Double, zoom: Int) = Unit
            override fun prefetchRoute(route: List<GeoPoint>) = Unit
            override fun prepareFrame(frame: io.github.saltmango.navbeam.core.map.DashMapFrame) {
                events += "prepareFrame"
            }
            override fun draw(canvas: android.graphics.Canvas, frame: io.github.saltmango.navbeam.core.map.DashMapFrame) {
                events += "draw"
            }
            override fun release() = Unit
        }
        val delegateRegistry = testMapRegistry(MapProviderMode.OSM)
        val baseOsm = delegateRegistry.activeSystem.value
        val mapSystem = object : io.github.saltmango.navbeam.core.map.MapSystem {
            override val mode = MapProviderMode.OSM
            override val capabilities = baseOsm.capabilities
            override val search = baseOsm.search
            override val router = baseOsm.router
            override val dashRenderer = probeRenderer
            override val inAppMap = baseOsm.inAppMap
            override fun release() = Unit
        }
        val systemFlow = kotlinx.coroutines.flow.MutableStateFlow<io.github.saltmango.navbeam.core.map.MapSystem>(mapSystem)
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val dummyCanvas = unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, android.graphics.Canvas::class.java) as android.graphics.Canvas
        val streamer = object : FrameStreamer {
            private var running = false
            override suspend fun start(config: StreamerConfig) { running = true }
            override suspend fun submitFrame(bitmap: Bitmap) = Unit
            override suspend fun submitDraw(drawBlock: (android.graphics.Canvas) -> Unit) {
                events += "lockCanvas"
                drawBlock(dummyCanvas)
                events += "unlockCanvas"
            }
            override fun setFrameDuration(durationMs: Long) = Unit
            override fun stop() { running = false }
            override fun updateBitrate(bitrate: Int) = Unit
            override fun setFailureListener(listener: StreamFailureListener) = Unit
            override fun getMetrics() = StreamerMetrics(0, 0, 0, 0, 0, 0, "Hardware")
            override fun isRunning() = running
        }
        val profile = DashTestProfiles.testProfile()
        val pipeline = DashFramePipeline(
            session = DashSession(backgroundScope, { profile }, dispatchers, clock),
            activeMapSystem = systemFlow,
            cameraController = DefaultCameraController(clock),
            frameStreamer = streamer,
            scope = backgroundScope,
            dispatchers = dispatchers,
            timeSource = clock,
            profileProvider = { profile },
            streamQualityProvider = { "Max" },
            navModeProvider = { "Map" },
            routeColorProvider = { 0 },
            routeWidthProvider = { 8f },
            customFpsProvider = { 4 },
            customBitrateProvider = { 200 },
            navigationStateProvider = { NavigationState() },
            navigationRouteProvider = { null },
            navSnapshotProvider = { NavCoordinatorSnapshot() },
            locationProvider = { null },
            lastKnownLocationProvider = { null },
            incomingCallCallerProvider = { null },
            userWantsProjectionProvider = { true },
            onStartMediaForwarding = {},
            onStopMediaForwarding = {},
            onLocationProfileChanged = {},
            onFollowModeChanged = {},
            onZoomChanged = {},
            onHeadingUpChanged = {},
            onReconnectCounted = {},
            onFatalStreamFailure = {},
        )

        pipeline.startStreamPipeline(initialBitrate = 450_000, forceSoftware = false)
        pipeline.renderAndSubmitFrame()

        assertEquals(listOf("prepareFrame", "lockCanvas", "draw", "unlockCanvas"), events)
        pipeline.stopStreamPipeline()
        delegateRegistry.release()
    }

    @Test
    fun buildDashMapFrame_propagatesRouteAnimatedAndPhaseWhenEnabled() = runTest {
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
        val profile = DashTestProfiles.testProfile()
        val registry = testMapRegistry(MapProviderMode.DIRECTIONS)
        var animated = false
        val pipeline = DashFramePipeline(
            session = DashSession(backgroundScope, { profile }, dispatchers, clock),
            activeMapSystem = registry.activeSystem,
            cameraController = DefaultCameraController(clock),
            frameStreamer = NoFrames,
            scope = backgroundScope,
            dispatchers = dispatchers,
            timeSource = clock,
            profileProvider = { profile },
            streamQualityProvider = { "Balanced" },
            navModeProvider = { "Map" },
            routeColorProvider = { 0 },
            routeWidthProvider = { 8f },
            routeAnimatedProvider = { animated },
            customFpsProvider = { 4 },
            customBitrateProvider = { 200 },
            navigationStateProvider = { NavigationState() },
            navigationRouteProvider = { null },
            navSnapshotProvider = { NavCoordinatorSnapshot() },
            locationProvider = { null },
            lastKnownLocationProvider = { null },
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

        val camPos = CameraPosition(
            center = GeoPoint(12.97, 77.59),
            heading = 0f,
            zoom = 15,
            panX = 0f,
            panY = 0f,
            followMode = true,
        )

        val disabledFrame = pipeline.buildDashMapFrame(
            centerLat = 12.97,
            centerLng = 77.59,
            heading = 0f,
            remainingM = null,
            camPos = camPos,
            locPresent = false,
            navState = NavigationState(),
            route = null,
            snap = NavCoordinatorSnapshot(),
        )
        assertFalse(disabledFrame.routeAnimated)

        animated = true
        val enabledFrame = pipeline.buildDashMapFrame(
            centerLat = 12.97,
            centerLng = 77.59,
            heading = 0f,
            remainingM = null,
            camPos = camPos,
            locPresent = false,
            navState = NavigationState(),
            route = null,
            snap = NavCoordinatorSnapshot(),
            routeAnimPhase = 0.5f,
        )
        assertTrue(enabledFrame.routeAnimated)
        assertEquals(0.5f, enabledFrame.routeAnimPhase, 0.001f)
        val themedFrame = pipeline.buildDashMapFrame(
            centerLat = 12.97,
            centerLng = 77.59,
            heading = 0f,
            remainingM = null,
            camPos = camPos,
            locPresent = false,
            navState = NavigationState(),
            route = null,
            snap = NavCoordinatorSnapshot(),
            osmTheme = OsmMapTheme.POSITRON,
        )
        assertEquals(OsmMapTheme.POSITRON, themedFrame.osmMapTheme)
        registry.release()
    }

    @Test
    fun previewMode_routesPipelineThroughPreviewStreamerAndSkipsMediaForwarding() = runTest {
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
        val registry = testMapRegistry(MapProviderMode.ROUTES)
        val profile = DashTestProfiles.testProfile()
        var mediaForwardingStarts = 0
        val previewStreamer = io.github.saltmango.navbeam.dash.video.PreviewOnlyFrameStreamer()
        val pipeline = DashFramePipeline(
            session = DashSession(backgroundScope, { profile }, dispatchers, clock),
            activeMapSystem = registry.activeSystem,
            cameraController = DefaultCameraController(clock),
            frameStreamer = NoFrames,
            previewFrameStreamer = previewStreamer,
            scope = backgroundScope,
            dispatchers = dispatchers,
            timeSource = clock,
            profileProvider = { profile },
            streamQualityProvider = { "Balanced" },
            navModeProvider = { "Map" },
            routeColorProvider = { 0 },
            routeWidthProvider = { 8f },
            customFpsProvider = { 4 },
            customBitrateProvider = { 200 },
            navigationStateProvider = { NavigationState() },
            navigationRouteProvider = { null },
            navSnapshotProvider = { NavCoordinatorSnapshot() },
            locationProvider = { null },
            lastKnownLocationProvider = { null },
            incomingCallCallerProvider = { null },
            userWantsProjectionProvider = { true },
            onStartMediaForwarding = { mediaForwardingStarts++ },
            onStopMediaForwarding = {},
            onLocationProfileChanged = {},
            onFollowModeChanged = {},
            onZoomChanged = {},
            onHeadingUpChanged = {},
            onReconnectCounted = {},
            onFatalStreamFailure = {},
        )

        pipeline.setPreviewMode(true)
        assertTrue(pipeline.isPreviewMode())
        assertFalse(pipeline.isStreamingActive())

        // NoFrames throws if start/submitFrame/submitDraw/getMetrics are touched.
        pipeline.startStreamPipeline(initialBitrate = 400_000, forceSoftware = false)
        assertTrue(previewStreamer.isRunning())
        assertTrue(pipeline.isStreamingActive())
        assertEquals("PREVIEW", pipeline.getStreamerMetricsOrNull()?.encoderMode)

        pipeline.updateBitrate(300_000)
        pipeline.setFrameDuration(100L)
        pipeline.startMediaForwarding()
        assertEquals(0, mediaForwardingStarts)

        // renderAndSubmitFrame must not touch NoFrames even with zero preview subscribers.
        pipeline.renderAndSubmitFrame()

        pipeline.stopStreamPipeline()
        assertFalse(previewStreamer.isRunning())
        assertFalse(pipeline.isStreamingActive())

        // Restarting preview streamer then disabling preview mode stops the preview streamer
        // and restores normal media forwarding behavior.
        pipeline.startStreamPipeline(initialBitrate = 400_000, forceSoftware = false)
        assertTrue(previewStreamer.isRunning())

        pipeline.setPreviewMode(false)
        assertFalse(pipeline.isPreviewMode())
        assertFalse(previewStreamer.isRunning())

        pipeline.startMediaForwarding()
        assertEquals(1, mediaForwardingStarts)
        registry.release()
    }

    @Test
    fun setPreviewMode_staysDisabledWhenNoPreviewStreamerProvided() = runTest {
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
        val registry = testMapRegistry(MapProviderMode.ROUTES)
        val profile = DashTestProfiles.testProfile()
        val pipeline = DashFramePipeline(
            session = DashSession(backgroundScope, { profile }, dispatchers, clock),
            activeMapSystem = registry.activeSystem,
            cameraController = DefaultCameraController(clock),
            frameStreamer = NoFrames,
            scope = backgroundScope,
            dispatchers = dispatchers,
            timeSource = clock,
            profileProvider = { profile },
            streamQualityProvider = { "Balanced" },
            navModeProvider = { "Map" },
            routeColorProvider = { 0 },
            routeWidthProvider = { 8f },
            customFpsProvider = { 4 },
            customBitrateProvider = { 200 },
            navigationStateProvider = { NavigationState() },
            navigationRouteProvider = { null },
            navSnapshotProvider = { NavCoordinatorSnapshot() },
            locationProvider = { null },
            lastKnownLocationProvider = { null },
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

        pipeline.setPreviewMode(true)
        assertFalse(pipeline.isPreviewMode())
        registry.release()
    }

    @Test
    fun panZoomRecenterAndReset_reportUpdatedPanCoordinates() = runTest {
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
        val registry = testMapRegistry(MapProviderMode.ROUTES)
        val profile = DashTestProfiles.testProfile()
        val panUpdates = mutableListOf<Pair<Float, Float>>()
        val pipeline = DashFramePipeline(
            session = DashSession(backgroundScope, { profile }, dispatchers, clock),
            activeMapSystem = registry.activeSystem,
            cameraController = DefaultCameraController(clock),
            frameStreamer = NoFrames,
            scope = backgroundScope,
            dispatchers = dispatchers,
            timeSource = clock,
            profileProvider = { profile },
            streamQualityProvider = { "Balanced" },
            navModeProvider = { "Map" },
            routeColorProvider = { 0 },
            routeWidthProvider = { 8f },
            customFpsProvider = { 4 },
            customBitrateProvider = { 200 },
            navigationStateProvider = { NavigationState() },
            navigationRouteProvider = { null },
            navSnapshotProvider = { NavCoordinatorSnapshot() },
            locationProvider = { null },
            lastKnownLocationProvider = { null },
            incomingCallCallerProvider = { null },
            userWantsProjectionProvider = { false },
            onStartMediaForwarding = {},
            onStopMediaForwarding = {},
            onLocationProfileChanged = {},
            onFollowModeChanged = {},
            onZoomChanged = {},
            onHeadingUpChanged = {},
            onPanChanged = { x, y -> panUpdates += x to y },
            onReconnectCounted = {},
            onFatalStreamFailure = {},
        )

        pipeline.nudgePanOffset(10f, -1f)
        pipeline.panBy(50f, 50f)
        pipeline.zoomIn()
        pipeline.zoomOut()
        pipeline.recenter()
        pipeline.nudgePanOffset(-10f, 11f)
        pipeline.resetCamera()
        pipeline.resetPanOffset()

        assertEquals(
            listOf(
                10f to -1f,
                0f to 10f,
                0f to 0f,
            ),
            panUpdates,
        )
        registry.release()
    }

    private object NoFrames : FrameStreamer {
        override suspend fun start(config: StreamerConfig) = error("Streaming should not start")
        override suspend fun submitFrame(bitmap: Bitmap) = error("No frames should be submitted")
        override suspend fun submitDraw(drawBlock: (android.graphics.Canvas) -> Unit) =
            error("No frames should be submitted")
        override fun setFrameDuration(durationMs: Long) = Unit
        override fun stop() = Unit
        override fun updateBitrate(bitrate: Int) = Unit
        override fun setFailureListener(listener: StreamFailureListener) = Unit
        override fun getMetrics(): StreamerMetrics = error("Streaming should not start")
        override fun isRunning() = false
    }
}
