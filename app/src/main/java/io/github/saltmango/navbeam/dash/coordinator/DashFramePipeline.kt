package io.github.saltmango.navbeam.dash.coordinator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import io.github.saltmango.navbeam.BuildConfig
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.map.DashMapStyle
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import io.github.saltmango.navbeam.core.MotionProfile
import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.link.DashState
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DisplayConfig
import io.github.saltmango.navbeam.dash.render.ArrowModeController
import io.github.saltmango.navbeam.dash.render.CameraController
import io.github.saltmango.navbeam.dash.render.CameraPosition
import io.github.saltmango.navbeam.dash.render.CameraTarget
import io.github.saltmango.navbeam.dash.render.MapModeController
import io.github.saltmango.navbeam.dash.render.Mercator
import io.github.saltmango.navbeam.dash.render.MotionProfileEvaluator
import io.github.saltmango.navbeam.dash.render.NavigationModeContext
import io.github.saltmango.navbeam.dash.render.NavigationModeController
import io.github.saltmango.navbeam.core.map.PrefetchProgress
import io.github.saltmango.navbeam.core.map.DashMapFrame
import io.github.saltmango.navbeam.core.map.DashMapRenderer
import io.github.saltmango.navbeam.core.map.MapSystem
import io.github.saltmango.navbeam.dash.render.RenderingContext
import io.github.saltmango.navbeam.dash.video.FrameStreamer
import io.github.saltmango.navbeam.dash.video.StreamFailureListener
import io.github.saltmango.navbeam.dash.video.StreamerConfig
import io.github.saltmango.navbeam.dash.video.StreamerMetrics
import io.github.saltmango.navbeam.nav.engine.CompiledRoute
import io.github.saltmango.navbeam.nav.engine.NavigationGpsStatus
import io.github.saltmango.navbeam.nav.engine.NavigationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RenderState(
    val centerLatBucket: Long,
    val centerLngBucket: Long,
    val zoom: Int,
    val bearingBucket: Int,
    val trafficEnabled: Boolean = false,
    val mapStyle: String = "",
    val routePointsSize: Int,
    val panX: Float,
    val panY: Float,
    val cameraAnimating: Boolean = false,
    val riderLat: Double? = null,
    val riderLng: Double? = null,
    val destLat: Double? = null,
    val destLng: Double? = null,
    val routeColor: Int = 0,
    val routeWidth: Float = 8f,
    val routeAnimated: Boolean = false,
    val routeAnimPhaseBucket: Int = 0,
    val renderer: DashMapRenderer,
    val vectorState: VectorRenderState? = null,
    val displayShape: DisplayShape? = null,
    val headingUp: Boolean = false,
    val maneuverText: String? = null,
    val gpsStatus: NavigationGpsStatus = NavigationGpsStatus.LOST,
    val etaMinutes: Int? = null,
    val etaArrivalMinuteBucket: Long = 0L,
    val rendererRevision: Long = 0L,
    val recalculating: Boolean = false,
    val incomingCallCaller: String? = null,
    val fuelRangeText: String? = null,
    val lowFuel: Boolean = false,
    val speedText: String? = null,
)

data class VectorRenderState(
    val style: DashMapStyle,
    val shape: DisplayShape?,
    val revision: Long,
    val headingUp: Boolean,
    val route: List<GeoPoint>,
    val routeColor: Int,
    val routeWidth: Float,
    val gps: NavigationGpsStatus,
    val eta: Int?,
    val arrival: Long,
    val recalculating: Boolean,
    val caller: String?,
    val fuelRangeText: String? = null,
    val lowFuel: Boolean = false,
    val speedText: String? = null,
    val osmTheme: OsmMapTheme? = null,
)

/**
 * Owns off-screen bitmap reuse, [RenderState] dirty hashing, camera updates, [DashMapRenderer] draws,
 * [MotionProfileEvaluator] adaptive bitrate/FPS control, and H.264 submission via [FrameStreamer].
 */
class DashFramePipeline(
    private val session: DashSession,
    private val activeMapSystem: StateFlow<MapSystem>,
    private val cameraController: CameraController,
    private val frameStreamer: FrameStreamer,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val profileProvider: () -> DashProfile,
    private val streamQualityProvider: () -> String,
    private val navModeProvider: () -> String,
    private val routeColorProvider: () -> Int,
    private val routeWidthProvider: () -> Float,
    private val routeAnimatedProvider: () -> Boolean = { true },
    private val customFpsProvider: (String) -> Int,
    private val customBitrateProvider: (String) -> Int,
    private val navigationStateProvider: () -> NavigationState,
    private val navigationRouteProvider: () -> CompiledRoute?,
    private val navSnapshotProvider: () -> NavCoordinatorSnapshot,
    private val locationProvider: () -> NavigationLocation?,
    private val lastKnownLocationProvider: () -> NavigationLocation?,
    private val incomingCallCallerProvider: () -> String?,
    private val fuelRangeTextProvider: () -> String? = { null },
    private val lowFuelProvider: () -> Boolean = { false },
    private val speedTextProvider: () -> String? = { null },
    private val userWantsProjectionProvider: () -> Boolean,
    private val onStartMediaForwarding: () -> Unit,
    private val onStopMediaForwarding: () -> Unit,
    private val onLocationProfileChanged: (MotionProfile) -> Unit,
    private val onFollowModeChanged: (Boolean) -> Unit,
    private val onZoomChanged: (Int) -> Unit,
    private val onHeadingUpChanged: (Boolean) -> Unit,
    private val onPanChanged: (Float, Float) -> Unit = { _, _ -> },
    private val onReconnectCounted: () -> Unit,
    private val onFatalStreamFailure: () -> Unit,
    private val debugBlackFrameMode: Boolean = false,
    private val mapStyleProvider: () -> DashMapStyle = { DashMapStyle.Day },
    private val osmThermalStatusProvider: () -> Boolean = { false },
    private val osmMapThemeProvider: () -> OsmMapTheme? = { null },
    private val previewFrameStreamer: FrameStreamer? = null,
) : NavigationModeContext, RenderingContext {

    companion object {
        private const val TAG = "DashFramePipeline"
        private val FORCE_REDRAW_MS = if (BuildConfig.DEBUG) 3_000L else 10_000L
        private const val PREVIEW_POOL_SIZE = 3
        private const val GPS_WAKE_MIN_INTERVAL_MS = 100L
    }

    private data class TickResult(
        val renderer: DashMapRenderer,
        val frame: DashMapFrame?,
        val shouldDraw: Boolean,
    )

    private val _previewFrame = MutableStateFlow<Bitmap?>(null)
    val previewFrame: StateFlow<Bitmap?> = _previewFrame.asStateFlow()

    private val _motionProfile = MutableStateFlow(MotionProfile.DISCONNECTED)
    val motionProfile: StateFlow<MotionProfile> = _motionProfile.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val prefetchProgress: StateFlow<PrefetchProgress> = activeMapSystem
        .flatMapLatest { it.dashRenderer.prefetchProgress }
        .stateIn(scope, SharingStarted.Eagerly, activeMapSystem.value.dashRenderer.prefetchProgress.value)

    private val mapModeController = MapModeController(this, this, dispatchers, timeSource)
    private val arrowModeController = ArrowModeController(this)
    @Volatile private var activeModeController: NavigationModeController = mapModeController

    private var useSoftwareEncoder = false
    @Volatile private var previewMode = false
    @Volatile private var thermalThrottled = false
    private var stoppedTimeMs = 0L
    private var lastProfileTransitionTime = 0L
    private var lastGpsWakeAtMs = 0L

    private fun currentStreamer(): FrameStreamer =
        if (previewMode && previewFrameStreamer != null) previewFrameStreamer else frameStreamer

    fun setPreviewMode(enabled: Boolean) {
        val next = enabled && previewFrameStreamer != null
        if (previewMode && !next) {
            previewFrameStreamer?.stop()
        }
        previewMode = next
    }

    fun isPreviewMode(): Boolean = previewMode

    private val frameLock = Any()
    private var mapStreamRunning = false
    private var frameBitmap: Bitmap? = null
    private val previewPool = arrayOfNulls<Bitmap>(PREVIEW_POOL_SIZE)
    private var previewPoolIndex = 0
    private var previousRenderState: RenderState? = null
    private var cachedDashMapFrame: DashMapFrame? = null
    private var lastRedrawAt = 0L

    private val timeFormatLock = Any()
    private var cachedTimeFormatLocale: Locale? = null
    private var cachedTimeFormat: SimpleDateFormat? = null

    @Volatile private var frameRiderLat: Double? = null
    @Volatile private var frameRiderLng: Double? = null

    init {
        frameStreamer.setFailureListener(object : StreamFailureListener {
            override fun onStreamingFailed(cause: Throwable) {
                scope.launch(dispatchers.main) {
                    AppLog.e(TAG, "Fatal streaming error reported by FrameStreamer", cause)
                    onFatalStreamFailure()
                }
            }
        })
        syncNavMode(navModeProvider(), streaming = false)
    }

    fun startActiveController() {
        activeModeController.start(scope)
    }

    fun teardown() {
        activeModeController.stop()
        onStopMediaForwarding()
        useSoftwareEncoder = false
    }

    fun syncNavMode(mode: String, streaming: Boolean) {
        val next = if (mode == "Arrow") arrowModeController else mapModeController
        val prev = activeModeController
        if (prev != next) {
            if (streaming) {
                scope.launch(dispatchers.default) {
                    activeModeController = next
                    prev.stop()
                    next.start(scope)
                }
            } else {
                activeModeController = next
            }
        }
    }

    fun resetCamera() {
        cameraController.recenter()
        invalidateFrameSignature()
    }

    fun invalidateFrameSignature() {
        synchronized(frameLock) {
            previousRenderState = null
        }
    }

    fun onLocationUpdated(lat: Double, lng: Double) {
        activeModeController.onLocationUpdated(lat, lng)
    }

    fun onRouteUpdated(geometry: List<GeoPoint>) {
        activeModeController.onRouteUpdated(geometry)
    }

    fun onDestinationUpdated(lat: Double, lng: Double) {
        activeModeController.onDestinationUpdated(lat, lng)
    }

    fun zoomIn() {
        cameraController.zoomIn()
        val pos = cameraController.getPosition()
        onZoomChanged(cameraController.getBaseZoom())
        invalidateFrameSignature()
        if (pos.center.lat != 0.0) activeMapSystem.value.dashRenderer.prefetchZoom(pos.center.lat, pos.center.lng, pos.zoom)
        mapModeController.requestImmediateFrame()
    }

    fun zoomOut() {
        cameraController.zoomOut()
        val pos = cameraController.getPosition()
        onZoomChanged(cameraController.getBaseZoom())
        invalidateFrameSignature()
        if (pos.center.lat != 0.0) activeMapSystem.value.dashRenderer.prefetchZoom(pos.center.lat, pos.center.lng, pos.zoom)
        mapModeController.requestImmediateFrame()
    }

    fun panBy(dx: Float, dy: Float) {
        cameraController.panBy(dx, dy)
        onFollowModeChanged(false)
        mapModeController.requestImmediateFrame()
    }

    fun setPanOffset(x: Float, y: Float) {
        cameraController.setPanOffset(x, y)
        val (ox, oy) = cameraController.getPanOffset()
        onPanChanged(ox, oy)
        invalidateFrameSignature()
        mapModeController.requestImmediateFrame()
    }

    fun nudgePanOffset(dx: Float, dy: Float) {
        val (ox, oy) = cameraController.getPanOffset()
        setPanOffset(ox + dx, oy + dy)
    }

    fun resetPanOffset() {
        cameraController.setPanOffset(0f, 0f)
        cameraController.recenter()
        onFollowModeChanged(true)
        onPanChanged(0f, 0f)
        invalidateFrameSignature()
        mapModeController.requestImmediateFrame()
    }

    fun recenter() {
        cameraController.recenter()
        onFollowModeChanged(true)
        mapModeController.requestImmediateFrame()
    }

    fun toggleHeadingUp() {
        val next = !cameraController.isHeadingUp()
        cameraController.setHeadingUp(next)
        onHeadingUpChanged(next)
        mapModeController.requestImmediateFrame()
    }

    fun evaluateMotionProfile(loc: NavigationLocation?) {
        val current = _motionProfile.value
        if (loc == null) {
            updateMotionProfile(MotionProfile.STOPPED)
            return
        }
        val now = timeSource.wallTimeMs()
        val (nextProfile, updatedStoppedSince) = MotionProfileEvaluator.stepHysteresis(
            current = current,
            speedMps = loc.speedMps,
            stoppedSinceMs = stoppedTimeMs,
            nowMs = now,
        )
        stoppedTimeMs = updatedStoppedSince
        updateMotionProfile(nextProfile)
        if (loc.speedMps >= 1.5f && frameStreamer.isRunning() && now - lastGpsWakeAtMs >= GPS_WAKE_MIN_INTERVAL_MS) {
            lastGpsWakeAtMs = now
            mapModeController.requestImmediateFrame()
        }
    }

    fun updateMotionProfile(newProfile: MotionProfile) = applyMotionProfile(newProfile, force = false)

    private fun applyMotionProfile(newProfile: MotionProfile, force: Boolean) {
        val turnNear = isTurnNear()
        val effectiveProfile = MotionProfileEvaluator.resolveEffectiveProfile(newProfile, turnNear)
        val current = _motionProfile.value
        val now = timeSource.wallTimeMs()
        if (!force && !MotionProfileEvaluator.shouldApplyTransition(
                current, effectiveProfile, lastProfileTransitionTime, now, thermalThrottled,
            )) {
            return
        }

        val oldProfile = current
        _motionProfile.value = effectiveProfile
        lastProfileTransitionTime = now
        AppLog.i(TAG) { "MotionProfile: $oldProfile -> $effectiveProfile (thermalThrottled=$thermalThrottled, turnNear=$turnNear)" }

        onLocationProfileChanged(MotionProfileEvaluator.resolveLocationProfile(effectiveProfile, thermalThrottled))
        session.setReceiveTimeout(MotionProfileEvaluator.resolveSocketTimeoutMs(effectiveProfile, thermalThrottled))

        val disp = profileProvider().display
        val quality = streamQualityProvider()
        val targetBitrate = MotionProfileEvaluator.resolveBitrateBps(
            profile = effectiveProfile,
            display = disp,
            quality = quality,
            isTurnNear = turnNear,
            thermalThrottled = thermalThrottled,
            customBitrateKbps = customBitrateProvider,
        )
        if (targetBitrate > 0) {
            currentStreamer().updateBitrate(targetBitrate)
        }
        val targetFrameDurationMs = MotionProfileEvaluator.resolveFrameDurationMs(
            profile = effectiveProfile,
            display = disp,
            quality = quality,
            isTurnNear = turnNear,
            thermalThrottled = thermalThrottled,
            customFps = customFpsProvider,
        )
        currentStreamer().setFrameDuration(targetFrameDurationMs)
        if (effectiveProfile != MotionProfile.DISCONNECTED && oldProfile != effectiveProfile) {
            mapModeController.requestImmediateFrame()
        }
        AppLog.diag("profile", "$oldProfile -> $effectiveProfile (quality=$quality, targetBitrate=${targetBitrate / 1000}Kbps, turnNear=$turnNear)")
    }

    fun getStreamerMetricsOrNull(): StreamerMetrics? =
        runCatching { currentStreamer().getMetrics() }.getOrNull()

    // ── NavigationModeContext ─────────────────────────────────────────────

    override fun enterNavigation(projection: Boolean) {
        session.enterNavigation(projection)
    }

    override fun stopNavigation() {
        session.stopNavigation()
    }

    override fun isNavigationRunning(): Boolean = session.isNavigationRunning()

    // ── RenderingContext ──────────────────────────────────────────────────

    override suspend fun startStreamPipeline(initialBitrate: Int, forceSoftware: Boolean) {
        AppLog.i(TAG) { "startStreamPipeline — frameStreamer starting" }
        val disp = profileProvider().display
        if (disp.width <= 0 || disp.height <= 0) {
            throw IllegalStateException("Cannot start stream: invalid display dimensions (${disp.width}x${disp.height})")
        }
        onReconnectCounted()
        synchronized(frameLock) {
            previousRenderState = null
            cachedDashMapFrame = null
        }
        cameraController.reset()

        val initialProfile = _motionProfile.value.let {
            if (it == MotionProfile.DISCONNECTED) MotionProfile.HIGHWAY else it
        }
        onLocationProfileChanged(MotionProfileEvaluator.resolveLocationProfile(initialProfile, thermalThrottled))
        val initialFrameDurationMs = MotionProfileEvaluator.resolveFrameDurationMs(
            profile = initialProfile,
            display = disp,
            quality = streamQualityProvider(),
            isTurnNear = isTurnNear(),
            thermalThrottled = thermalThrottled,
            customFps = customFpsProvider,
        )

        val config = StreamerConfig(
            session = session,
            initialBitrate = initialBitrate,
            initialFrameDurationMs = initialFrameDurationMs,
            width = disp.width,
            height = disp.height,
            h264Level = disp.h264Level,
            prependSpsPpsToIdr = disp.prependSpsPpsToIdr,
            forceSpsBaseline = disp.forceSpsBaseline,
            dropSeiAndAud = disp.dropSeiAndAud,
            rtpMaxPayloadBytes = disp.rtpMaxPayloadBytes,
            rtpPayloadType = disp.rtpPayloadType,
            forceSoftware = forceSoftware,
        )
        currentStreamer().start(config)
        synchronized(frameLock) { mapStreamRunning = true }
    }

    override fun stopStreamPipeline() {
        currentStreamer().stop()
        synchronized(frameLock) {
            mapStreamRunning = false
            activeMapSystem.value.dashRenderer.onStreamStopped()
            // Avoid Bitmap.recycle() here because Compose preview or async encoder cleanup
            // may briefly read the last published reference; clear references for GC instead.
            frameBitmap = null
            previewPool.fill(null)
            cachedDashMapFrame = null
            previousRenderState = null
            _previewFrame.value = null
        }
    }

    override fun updateBitrate(bitrate: Int) {
        currentStreamer().updateBitrate(bitrate)
    }

    override fun setFrameDuration(durationMs: Long) {
        currentStreamer().setFrameDuration(durationMs)
    }

    override suspend fun renderAndSubmitFrame() {
        if (!userWantsProjectionProvider()) return

        val streamer = currentStreamer()
        val hasPreviewSubscribers = previewMode || _previewFrame.subscriptionCount.value > 0
        val useDirectCanvas = !hasPreviewSubscribers && !useSoftwareEncoder

        if (debugBlackFrameMode || navModeProvider() == "Arrow") {
            if (useDirectCanvas) {
                streamer.submitDraw { canvas -> canvas.drawColor(Color.BLACK) }
            } else {
                val bmp = synchronized(frameLock) {
                    if (!mapStreamRunning) return
                    ensureFrameBitmapLocked()?.also {
                        it.eraseColor(Color.BLACK)
                        if (hasPreviewSubscribers) publishPreviewBitmapLocked(it)
                    }
                } ?: return
                streamer.submitFrame(bmp)
            }
        } else if (useDirectCanvas) {
            val tickResult = synchronized(frameLock) {
                if (!mapStreamRunning) return
                tick(drawIntoBitmap = false, publishPreview = false)
            }
            val frame = tickResult.frame
            if (frame != null) {
                val renderer = tickResult.renderer
                renderer.prepareFrame(frame)
                streamer.submitDraw { canvas ->
                    renderer.draw(canvas, frame)
                }
            }
        } else {
            val bmp = synchronized(frameLock) {
                if (!mapStreamRunning) return
                ensureFrameBitmapLocked()
                tick(drawIntoBitmap = true, publishPreview = hasPreviewSubscribers)
                frameBitmap
            } ?: return
            streamer.submitFrame(bmp)
        }

        if (!previewMode && session.state.value == DashState.PROJECTING) {
            session.startStreaming()
        }
    }

    override fun prefetch(lat: Double, lng: Double) {
        val renderer = activeMapSystem.value.dashRenderer
        val loc = locationProvider()
        if (lat == 0.0 && lng == 0.0) {
            loc?.let { renderer.prefetch(it.latitude, it.longitude) }
        } else {
            renderer.prefetch(lat, lng, loc?.latitude, loc?.longitude)
        }
    }

    override fun prefetchRoute(geometry: List<GeoPoint>) = prefetchRoute(geometry, persistent = false)

    fun prefetchRoute(geometry: List<GeoPoint>, persistent: Boolean) {
        activeMapSystem.value.dashRenderer.prefetchRoute(geometry, persistent)
    }

    override fun getDisplayConfig(): DisplayConfig = profileProvider().display

    override fun getStreamQuality(): String = streamQualityProvider()

    override fun useSoftwareEncoder(): Boolean = useSoftwareEncoder

    override fun isStreamingActive(): Boolean = currentStreamer().isRunning()

    override fun isThermalThrottled(): Boolean {
        val throttled = activeMapSystem.value.mode == MapProviderMode.OSM && osmThermalStatusProvider()
        if (throttled != thermalThrottled) {
            thermalThrottled = throttled
            if (currentStreamer().isRunning()) applyMotionProfile(_motionProfile.value, force = true)
        }
        return throttled
    }

    override fun currentMotionProfile(): MotionProfile = _motionProfile.value

    override fun startMediaForwarding() {
        if (!previewMode) {
            onStartMediaForwarding()
        }
    }

    override fun getCustomFps(profile: String): Int = customFpsProvider(profile)

    override fun getCustomBitrate(profile: String): Int = customBitrateProvider(profile)

    override fun isTurnNear(): Boolean =
        MotionProfileEvaluator.isTurnNear(navSnapshotProvider().nextTurnDistanceM)

    // ── Offscreen frame tick & draw ───────────────────────────────────────

    private fun ensureFrameBitmapLocked(): Bitmap? {
        val disp = profileProvider().display
        if (disp.width <= 0 || disp.height <= 0) return null
        val existing = frameBitmap
        if (existing != null && existing.width == disp.width && existing.height == disp.height) {
            return existing
        }
        // Freshly allocated backing bitmap needs an immediate draw even if camera is stationary.
        previousRenderState = null
        return Bitmap.createBitmap(disp.width, disp.height, Bitmap.Config.ARGB_8888).also {
            frameBitmap = it
        }
    }

    private fun tick(drawIntoBitmap: Boolean, publishPreview: Boolean): TickResult {
        val loc = locationProvider()
        val navState = navigationStateProvider()
        val r = navigationRouteProvider()
        val dState = navState.destination
        val dLat = dState.destination?.latitude
        val dLng = dState.destination?.longitude
        val snap = navSnapshotProvider()

        val bestLoc = loc ?: lastKnownLocationProvider()
        val rawTarget = when {
            bestLoc != null -> bestLoc
            dLat != null && dLng != null -> NavigationLocation(
                latitude = dLat,
                longitude = dLng,
                speedMps = 0f,
                bearing = 0f,
                accuracy = 10f,
                timeMs = timeSource.wallTimeMs(),
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos(),
            )
            else -> null
        }

        val target = CameraTarget(
            raw = rawTarget,
            matchedLat = navState.gps.matchedLat,
            matchedLng = navState.gps.matchedLng,
            nextTurnDistanceM = snap.nextTurnDistanceM,
        )

        val camPos = cameraController.update(target)
        onFollowModeChanged(camPos.followMode)

        val system = activeMapSystem.value
        val offline = system.mode == MapProviderMode.OSM
        frameRiderLat = if (loc != null) camPos.center.lat else bestLoc?.latitude
        frameRiderLng = if (loc != null) camPos.center.lng else bestLoc?.longitude

        val headingUp = cameraController.isHeadingUp() && loc != null
        val routeColor = routeColorProvider()
        val routeWidth = routeWidthProvider()
        val routeAnimated = routeAnimatedProvider()
        val animStepCount = 14
        val animCycleMs = 1_400L
        val routeAnimPhaseBucket = if (routeAnimated && !offline && (r?.geometry?.size ?: 0) >= 2) {
            ((timeSource.wallTimeMs() % animCycleMs) * animStepCount / animCycleMs).toInt()
        } else {
            0
        }
        val routeAnimPhase = routeAnimPhaseBucket.toFloat() / animStepCount.toFloat()
        val style = mapStyleProvider()
        val osmTheme = if (offline) osmMapThemeProvider() else null
        val shape = profileProvider().display.shape
        val caller = incomingCallCallerProvider()
        val fuelRangeText = fuelRangeTextProvider()
        val lowFuel = lowFuelProvider()
        val speedText = speedTextProvider()
        val rendererRevision = system.dashRenderer.revision
        val etaMinuteBucket = if (navState.progress.etaArrivalMs > 0L) {
            navState.progress.etaArrivalMs / 60_000L
        } else {
            0L
        }
        val maneuverText = if (r != null && !snap.maneuver.isNullOrBlank() && !snap.recalculating) {
            snap.nextTurnDistanceM?.let { "${fmtDist(it)} · ${snap.maneuver}" } ?: snap.maneuver
        } else {
            null
        }
        val vector = if (offline) VectorRenderState(
            style = style,
            shape = shape,
            revision = rendererRevision,
            headingUp = headingUp,
            route = r?.geometry.orEmpty(),
            routeColor = routeColor,
            routeWidth = routeWidth,
            gps = navState.gps.gpsStatus,
            eta = snap.etaMinutes,
            arrival = etaMinuteBucket,
            recalculating = snap.recalculating,
            caller = caller,
            fuelRangeText = fuelRangeText,
            lowFuel = lowFuel,
            speedText = speedText,
            osmTheme = osmTheme,
        ) else null
        val newState = RenderState(
            centerLatBucket = (Mercator.latToTileY(camPos.center.lat, 19) * 25.6).toLong(),
            centerLngBucket = (Mercator.lngToTileX(camPos.center.lng, 19) * 25.6).toLong(),
            zoom = camPos.zoom,
            bearingBucket = Math.round(camPos.heading * 2f),
            trafficEnabled = system.capabilities.supportsLiveTraffic,
            mapStyle = style.name,
            routePointsSize = r?.geometry?.size ?: 0,
            panX = camPos.panX,
            panY = camPos.panY,
            riderLat = frameRiderLat,
            riderLng = frameRiderLng,
            destLat = dLat,
            destLng = dLng,
            routeColor = routeColor,
            routeWidth = routeWidth,
            routeAnimated = routeAnimated,
            routeAnimPhaseBucket = routeAnimPhaseBucket,
            renderer = system.dashRenderer,
            vectorState = vector,
            displayShape = shape,
            headingUp = headingUp,
            maneuverText = maneuverText,
            gpsStatus = navState.gps.gpsStatus,
            etaMinutes = snap.etaMinutes,
            etaArrivalMinuteBucket = etaMinuteBucket,
            rendererRevision = rendererRevision,
            recalculating = snap.recalculating,
            incomingCallCaller = caller,
            fuelRangeText = fuelRangeText,
            lowFuel = lowFuel,
            speedText = speedText,
        )
        val contentChanged = newState != previousRenderState

        val now = timeSource.wallTimeMs()
        val shouldRebuildFrame = contentChanged || now - lastRedrawAt > FORCE_REDRAW_MS || cachedDashMapFrame == null
        if (shouldRebuildFrame) {
            previousRenderState = newState
            lastRedrawAt = now
            val frame = buildDashMapFrame(
                centerLat = camPos.center.lat,
                centerLng = camPos.center.lng,
                heading = camPos.heading,
                remainingM = navState.progress.remainingDistance,
                camPos = camPos,
                locPresent = loc != null,
                navState = navState,
                route = r,
                snap = snap,
                headingUp = headingUp,
                maneuverText = maneuverText,
                routeColor = routeColor,
                routeWidth = routeWidth,
                routeAnimated = routeAnimated,
                routeAnimPhase = routeAnimPhase,
                caller = caller,
                shape = shape,
                style = style,
                osmTheme = osmTheme,
            )
            cachedDashMapFrame = frame
            if (drawIntoBitmap) {
                redrawFrameLocked(newState.renderer, frame, publishPreview)
            }
        } else if (drawIntoBitmap && publishPreview && _previewFrame.value == null) {
            frameBitmap?.let { publishPreviewBitmapLocked(it) }
        }
        return TickResult(newState.renderer, cachedDashMapFrame, shouldRebuildFrame)
    }

    internal fun buildDashMapFrame(
        centerLat: Double,
        centerLng: Double,
        heading: Float,
        remainingM: Double?,
        camPos: CameraPosition,
        locPresent: Boolean,
        navState: NavigationState,
        route: CompiledRoute?,
        snap: NavCoordinatorSnapshot,
        headingUp: Boolean = cameraController.isHeadingUp() && locPresent,
        maneuverText: String? = null,
        routeColor: Int = routeColorProvider(),
        routeWidth: Float = routeWidthProvider(),
        routeAnimated: Boolean = routeAnimatedProvider(),
        routeAnimPhase: Float = 0f,
        caller: String? = incomingCallCallerProvider(),
        fuelRangeText: String? = fuelRangeTextProvider(),
        lowFuel: Boolean = lowFuelProvider(),
        speedText: String? = speedTextProvider(),
        shape: DisplayShape? = profileProvider().display.shape,
        style: DashMapStyle = mapStyleProvider(),
        osmTheme: OsmMapTheme? = osmMapThemeProvider(),
    ): DashMapFrame {
        val mins = snap.etaMinutes
        val arriving = mins != null && mins <= 0
        val recalculating = snap.recalculating
        val etaPrimary = when {
            recalculating && route != null -> "Recalculating"
            mins != null && navState.progress.etaArrivalMs > 0L -> when {
                arriving -> "Arriving"
                mins >= 60 -> "${mins / 60}h ${mins % 60}m"
                else -> "$mins min"
            }
            else -> null
        }
        val etaSecondary = if (etaPrimary != null && !arriving && !recalculating) {
            formatArrivalTime(navState.progress.etaArrivalMs)
        } else {
            null
        }
        return DashMapFrame(
            centerLat = centerLat,
            centerLng = centerLng,
            zoom = camPos.zoom,
            panX = camPos.panX,
            panY = camPos.panY,
            headingUp = headingUp,
            heading = heading,
            riderLat = frameRiderLat,
            riderLng = frameRiderLng,
            destLat = navState.destination.destination?.latitude,
            destLng = navState.destination.destination?.longitude,
            destName = snap.destinationName,
            route = route?.geometry ?: emptyList(),
            maneuverText = maneuverText,
            remainingText = remainingM?.let { fmtDist(it) },
            tilt3d = headingUp,
            etaPrimary = etaPrimary,
            etaSecondary = etaSecondary,
            gpsWeak = navState.gps.gpsStatus == NavigationGpsStatus.WEAK,
            gpsLost = navState.gps.gpsStatus == NavigationGpsStatus.LOST,
            routeColor = routeColor,
            routeWidth = routeWidth,
            routeAnimated = routeAnimated,
            routeAnimPhase = routeAnimPhase,
            incomingCallCaller = caller,
            fuelRangeText = fuelRangeText,
            lowFuel = lowFuel,
            speedText = speedText,
            displayShape = shape,
            mapStyle = style,
            osmMapTheme = osmTheme,
        )
    }

    private fun formatArrivalTime(arrivalMs: Long): String = synchronized(timeFormatLock) {
        val locale = Locale.getDefault()
        val fmt = if (locale == cachedTimeFormatLocale && cachedTimeFormat != null) {
            cachedTimeFormat!!
        } else {
            SimpleDateFormat("h:mm a", locale).also {
                cachedTimeFormatLocale = locale
                cachedTimeFormat = it
            }
        }
        fmt.format(Date(arrivalMs))
    }

    private fun redrawFrameLocked(
        renderer: DashMapRenderer,
        frame: DashMapFrame,
        publishPreview: Boolean,
    ) {
        val bmp = frameBitmap ?: return
        val canvas = Canvas(bmp)
        renderer.draw(canvas, frame)
        if (publishPreview) {
            publishPreviewBitmapLocked(bmp)
        }
    }

    private fun publishPreviewBitmapLocked(bmp: Bitmap) {
        // Rotate across pre-allocated bitmaps so StateFlow sees distinct references without GC churn.
        val existing = previewPool[previewPoolIndex]
        val slot = if (existing != null && existing.width == bmp.width && existing.height == bmp.height) {
            existing
        } else {
            Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also {
                previewPool[previewPoolIndex] = it
            }
        }
        Canvas(slot).drawBitmap(bmp, 0f, 0f, null)
        previewPoolIndex = (previewPoolIndex + 1) % PREVIEW_POOL_SIZE
        _previewFrame.value = slot
    }

    private fun fmtDist(m: Double): String =
        if (m < 1000) "${m.toInt()} m" else "%.1f km".format(m / 1000.0)
}
