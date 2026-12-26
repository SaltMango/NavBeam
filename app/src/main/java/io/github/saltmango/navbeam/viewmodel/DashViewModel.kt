package io.github.saltmango.navbeam.viewmodel

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.aa.AaUiState
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MotionProfile
import io.github.saltmango.navbeam.dash.coordinator.DashConnectionCoordinator
import io.github.saltmango.navbeam.dash.coordinator.DashFramePipeline
import io.github.saltmango.navbeam.dash.coordinator.DashHardwareInputBridge
import io.github.saltmango.navbeam.dash.coordinator.DashNavigationCoordinator
import io.github.saltmango.navbeam.dash.coordinator.LinkConnectionStage
import io.github.saltmango.navbeam.core.map.PrefetchProgress
import io.github.saltmango.navbeam.nav.engine.NavigationGpsStatus
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ConnStage { OFFLINE, WIFI, AUTH, CONNECTED, STREAMING, ERROR }

enum class ApplicationState {
    DISCONNECTED,
    CONNECTED_FREE_ROAM,
    CONNECTED_NAVIGATION,
}

sealed interface NavigationMode {
    data object MapMode : NavigationMode
    data object ArrowMode : NavigationMode

    companion object {
        fun fromString(mode: String): NavigationMode = when (mode) {
            "Arrow" -> ArrowMode
            else -> MapMode
        }
    }
}

/**
 * GPS health shown to the rider so a bad signal degrades visibly instead of the marker
 * freezing in place.
 */
enum class GpsStatus { GOOD, WEAK, LOST }

data class DashUiState(
    val stage: ConnStage = ConnStage.OFFLINE,
    val frameCount: Int = 0,
    val lastButton: String? = null,
    val ssid: String = "",
    val ssidPrefix: String = "",
    val wifiPassword: String = "",
    val destinationName: String? = null,
    val errorMessage: String? = null,
    val retryAttempt: Int = 0,
    val mapZoom: Int = 16,
    val remainingKm: Double? = null,
    val routeProgressFraction: Float? = null,
    val etaMinutes: Int? = null,
    val etaArrival: String? = null,
    val maneuver: String? = null,
    val hasGps: Boolean = false,
    val gpsStatus: GpsStatus = GpsStatus.LOST,
    val hasRoute: Boolean = false,
    val offRoute: Boolean = false,
    val recalculating: Boolean = false,
    val arrived: Boolean = false,
    val headingUp: Boolean = true,
    val followMode: Boolean = true,
    val adjustMode: Boolean = true,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val thermal: String = "OK",
    val needsWifiOn: Boolean = false,
    val riderLat: Double? = null,
    val riderLng: Double? = null,
    val riderBearing: Float = 0f,
    val gpsSpeedMps: Float? = null,
    val destLatLng: Pair<Double, Double>? = null,
    val routePoints: List<GeoPoint> = emptyList(),
    val streamQuality: String = "Balanced",
    val navMode: String = "Map",
    val nextTurnDistanceM: Double? = null,
    val aaActive: Boolean = false,
    val mapStreamActive: Boolean = false,
    val isPreviewMode: Boolean = false,
    val castTrackerEnabled: Boolean = false,
    val isTrackingJourney: Boolean = false,
    val trackedDistanceM: Double = 0.0,
    val trackedDurationSec: Long = 0L,
    val trackedPointCount: Int = 0,
)

/** Settings abstraction injected into [DashViewModel] to avoid Android Context dependencies. */
interface DashSettingsPort {
    fun getStreamQuality(): String
    fun setStreamQuality(quality: String)
    fun getNavMode(): String
    fun setNavMode(mode: String)
    fun getCustomFps(profile: String): Int
    fun setCustomFps(profile: String, value: Int)
    fun getCustomBitrate(profile: String): Int
    fun setCustomBitrate(profile: String, value: Int)
    fun getCastTrackerMode(): Boolean = false
    fun setCastTrackerMode(enabled: Boolean) {}
    fun getDashPanX(): Float = 0f
    fun setDashPanX(value: Float) {}
    fun getDashPanY(): Float = 0f
    fun setDashPanY(value: Float) {}
    fun getDashZoom(): Int = 16
    fun setDashZoom(value: Int) {}
    fun getDashAdjustMode(): Boolean = true
    fun setDashAdjustMode(enabled: Boolean) {}
}

/**
 * Coordinates the live dash experience by projecting state from the 4 dash coordinators
 * into [ui] and [previewFrame] while keeping hardware, rendering, and navigation logic decoupled.
 */
class DashViewModel(
    private val connectionCoordinator: DashConnectionCoordinator,
    private val navigationCoordinator: DashNavigationCoordinator,
    private val framePipeline: DashFramePipeline,
    hardwareInputBridge: DashHardwareInputBridge,
    private val settingsPort: DashSettingsPort,
    private val attachSessionBridge: (DashHardwareInputBridge, onZoomIn: () -> Unit, onZoomOut: () -> Unit, onButtonLabel: (String) -> Unit) -> Unit,
    private val bindCoordinatorEvents: () -> Unit,
    private val currentLocationProvider: () -> io.github.saltmango.navbeam.core.NavigationLocation?,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val onClearUiCallbacks: () -> Unit = {},
    private val aaUiState: StateFlow<AaUiState> = MutableStateFlow(AaUiState()),
    private val onStopAa: () -> Unit = {},
) : ViewModel() {

    companion object {
        private const val TAG = "DashViewModel"
    }

    private val _ui = MutableStateFlow(
        DashUiState(
            ssid = connectionCoordinator.state.value.ssid,
            ssidPrefix = connectionCoordinator.state.value.ssidPrefix,
            wifiPassword = connectionCoordinator.state.value.wifiPassword,
            streamQuality = settingsPort.getStreamQuality(),
            navMode = settingsPort.getNavMode(),
            castTrackerEnabled = settingsPort.getCastTrackerMode(),
            mapZoom = settingsPort.getDashZoom(),
            panX = settingsPort.getDashPanX(),
            panY = settingsPort.getDashPanY(),
            adjustMode = settingsPort.getDashAdjustMode(),
        )
    )
    val ui: StateFlow<DashUiState> = _ui.asStateFlow()

    val previewFrame: StateFlow<Bitmap?> = framePipeline.previewFrame
    val prefetchProgress: StateFlow<PrefetchProgress> = framePipeline.prefetchProgress
    val motionProfile: StateFlow<MotionProfile> = framePipeline.motionProfile

    private val _appState = MutableStateFlow(ApplicationState.DISCONNECTED)
    val appState: StateFlow<ApplicationState> = _appState.asStateFlow()

    init {
        framePipeline.syncNavMode(
            _ui.value.navMode,
            streaming = connectionCoordinator.state.value.stage == LinkConnectionStage.STREAMING,
        )

        attachSessionBridge(
            hardwareInputBridge,
            { zoomIn() },
            { zoomOut() },
            { label -> _ui.update { it.copy(lastButton = label) } },
        )

        bindCoordinatorEvents()

        viewModelScope.launch(dispatchers.main) {
            combine(
                connectionCoordinator.state,
                navigationCoordinator.state,
                aaUiState,
            ) { conn, nav, aa -> Triple(conn, nav, aa) }.collect { (conn, nav, aa) ->
                if (!aa.isActive && conn.errorMessage == DashConnectionCoordinator.AA_ACTIVE_ERROR) {
                    connectionCoordinator.clearModeConflictError()
                }
                val visibleError = if (!aa.isActive && conn.errorMessage == DashConnectionCoordinator.AA_ACTIVE_ERROR) {
                    null
                } else {
                    conn.errorMessage
                }
                val stage = conn.stage.toUiStage()
                val gpsStatus = when (nav.gpsStatus) {
                    NavigationGpsStatus.GOOD -> GpsStatus.GOOD
                    NavigationGpsStatus.WEAK -> GpsStatus.WEAK
                    NavigationGpsStatus.LOST -> GpsStatus.LOST
                }
                _ui.update { current ->
                    current.copy(
                        stage = stage,
                        ssid = conn.ssid,
                        ssidPrefix = conn.ssidPrefix,
                        wifiPassword = conn.wifiPassword,
                        errorMessage = visibleError,
                        retryAttempt = conn.retryAttempt,
                        needsWifiOn = conn.needsWifiOn,
                        destinationName = nav.destinationName,
                        destLatLng = nav.destLatLng,
                        hasRoute = nav.hasRoute,
                        routePoints = nav.routePoints,
                        hasGps = nav.hasGps,
                        gpsStatus = gpsStatus,
                        riderLat = nav.riderLat,
                        riderLng = nav.riderLng,
                        riderBearing = nav.riderBearing,
                        gpsSpeedMps = nav.gpsSpeedMps,
                        remainingKm = nav.remainingKm,
                        routeProgressFraction = nav.routeProgressFraction,
                        etaMinutes = nav.etaMinutes,
                        etaArrival = nav.etaArrival,
                        maneuver = nav.maneuver,
                        offRoute = nav.offRoute,
                        recalculating = nav.recalculating,
                        arrived = nav.arrived,
                        nextTurnDistanceM = nav.nextTurnDistanceM,
                        aaActive = aa.isActive,
                        mapStreamActive = conn.mapStreamActive,
                        isPreviewMode = conn.isPreviewMode,
                        isTrackingJourney = conn.isTrackingJourney,
                        trackedDistanceM = conn.trackedDistanceM,
                        trackedDurationSec = conn.trackedDurationSec,
                        trackedPointCount = conn.trackedPointCount,
                    )
                }

                val newAppState = if (stage == ConnStage.STREAMING) {
                    if (nav.hasDestination) ApplicationState.CONNECTED_NAVIGATION
                    else ApplicationState.CONNECTED_FREE_ROAM
                } else {
                    ApplicationState.DISCONNECTED
                }
                if (_appState.value != newAppState) {
                    _appState.value = newAppState
                    AppLog.i(TAG) { "ApplicationState: $newAppState" }
                    if (newAppState == ApplicationState.DISCONNECTED) {
                        framePipeline.updateMotionProfile(MotionProfile.DISCONNECTED)
                    } else {
                        framePipeline.evaluateMotionProfile(currentLocationProvider())
                    }
                }
            }
        }
    }

    // ── Connection & Projection ───────────────────────────────────────────

    fun connect(autoStartProj: Boolean = false, trackJourney: Boolean = false) =
        connectionCoordinator.connect(autoStartProj, trackJourney)

    fun startProjection(trackJourney: Boolean? = null) =
        connectionCoordinator.startProjection(trackJourney)

    fun startLocalPreview(trackJourney: Boolean = false) =
        connectionCoordinator.startLocalPreview(trackJourney)

    fun setCastTrackerEnabled(enabled: Boolean) {
        settingsPort.setCastTrackerMode(enabled)
        _ui.update { it.copy(castTrackerEnabled = enabled) }
    }

    fun setJourneyTrackingActive(enabled: Boolean) {
        setCastTrackerEnabled(enabled)
        connectionCoordinator.setJourneyTracking(enabled)
    }

    fun stopProjection() = connectionCoordinator.stopProjection()

    fun disconnect() = connectionCoordinator.disconnect()

    fun stopAa() {
        onStopAa()
        connectionCoordinator.clearModeConflictError()
    }

    // ── Dash Settings ─────────────────────────────────────────────────────

    fun setSsid(s: String) = connectionCoordinator.setSsid(s)

    fun setSsidPrefix(prefix: String) = connectionCoordinator.setSsidPrefix(prefix)

    fun setWifiPassword(p: String) = connectionCoordinator.setWifiPassword(p)

    fun forgetDash() = connectionCoordinator.forgetDash()

    fun setStreamQuality(q: String) {
        settingsPort.setStreamQuality(q)
        _ui.update { it.copy(streamQuality = q) }
        if (_ui.value.stage == ConnStage.STREAMING) {
            framePipeline.evaluateMotionProfile(currentLocationProvider())
        }
    }

    fun setNavMode(mode: String) {
        settingsPort.setNavMode(mode)
        _ui.update { it.copy(navMode = mode) }
        framePipeline.syncNavMode(mode, streaming = _ui.value.stage == ConnStage.STREAMING)
    }

    fun getCustomFps(profile: String): Int = settingsPort.getCustomFps(profile)

    fun getCustomBitrate(profile: String): Int = settingsPort.getCustomBitrate(profile)

    fun setCustomFps(profile: String, value: Int) {
        settingsPort.setCustomFps(profile, value)
        if (_ui.value.streamQuality == "Custom") {
            framePipeline.evaluateMotionProfile(currentLocationProvider())
        }
    }

    fun setCustomBitrate(profile: String, value: Int) {
        settingsPort.setCustomBitrate(profile, value)
        if (_ui.value.streamQuality == "Custom") {
            framePipeline.evaluateMotionProfile(currentLocationProvider())
        }
    }

    // ── Navigation & Routing ──────────────────────────────────────────────

    fun prefetchTiles(lat: Double, lng: Double) {
        framePipeline.onLocationUpdated(lat, lng)
    }

    fun prefetchRoute(geometry: List<GeoPoint>, persistent: Boolean = false) {
        framePipeline.prefetchRoute(geometry, persistent)
    }

    fun setDestination(
        name: String,
        lat: Double?,
        lng: Double?,
        stops: List<SharedLocation> = emptyList(),
        precomputedRoute: Route? = null,
    ) {
        navigationCoordinator.setDestination(name, lat, lng, stops, precomputedRoute)
        if (lat != null && lng != null) {
            framePipeline.onDestinationUpdated(lat, lng)
        }
    }

    /** Clears any active destination/route while keeping the link and projection alive for free-map riding. */
    fun clearDestination() {
        navigationCoordinator.exitNavigation()
        framePipeline.recenter()
        framePipeline.invalidateFrameSignature()
        _ui.update { it.copy(followMode = true) }
    }

    fun exitNavigation() {
        navigationCoordinator.exitNavigation()
        framePipeline.resetCamera()
        _ui.update { it.copy(followMode = true) }
        stopProjection()
    }

    // ── Map Camera Controls ───────────────────────────────────────────────

    fun zoomIn() = framePipeline.zoomIn()

    fun zoomOut() = framePipeline.zoomOut()

    fun panBy(dx: Float, dy: Float) {
        framePipeline.panBy(dx, dy)
        _ui.update { it.copy(followMode = false) }
    }

    fun nudgePanOffset(dx: Float, dy: Float) {
        framePipeline.nudgePanOffset(dx, dy)
    }

    fun resetPanOffset() {
        framePipeline.resetPanOffset()
        _ui.update { it.copy(followMode = true) }
    }

    fun recenter() {
        framePipeline.recenter()
        _ui.update { it.copy(followMode = true) }
    }

    fun toggleHeadingUp() {
        framePipeline.toggleHeadingUp()
    }

    fun setAdjustMode(enabled: Boolean) {
        settingsPort.setDashAdjustMode(enabled)
        _ui.update { it.copy(adjustMode = enabled) }
    }

    internal fun onZoomUpdated(zoom: Int) {
        val clamped = zoom.coerceIn(11, 20)
        settingsPort.setDashZoom(clamped)
        _ui.update { it.copy(mapZoom = clamped) }
    }

    internal fun onFollowModeUpdated(follow: Boolean) {
        if (_ui.value.followMode != follow) {
            _ui.update { it.copy(followMode = follow) }
        }
    }

    internal fun onHeadingUpUpdated(headingUp: Boolean) {
        _ui.update { it.copy(headingUp = headingUp) }
    }

    internal fun onPanUpdated(panX: Float, panY: Float) {
        val safeX = if (panX.isFinite()) panX else 0f
        val safeY = if (panY.isFinite()) panY else 0f
        settingsPort.setDashPanX(safeX)
        settingsPort.setDashPanY(safeY)
        if (_ui.value.panX != safeX || _ui.value.panY != safeY) {
            _ui.update { it.copy(panX = safeX, panY = safeY) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        // Dash connection, projection, and foreground keep-alive are process-wide in AppContainer
        // so closing MainActivity never interrupts an active ride stream; only release ViewModel UI hooks.
        onClearUiCallbacks()
    }

    private fun LinkConnectionStage.toUiStage(): ConnStage = when (this) {
        LinkConnectionStage.OFFLINE -> ConnStage.OFFLINE
        LinkConnectionStage.WIFI -> ConnStage.WIFI
        LinkConnectionStage.AUTH -> ConnStage.AUTH
        LinkConnectionStage.CONNECTED -> ConnStage.CONNECTED
        LinkConnectionStage.STREAMING -> ConnStage.STREAMING
        LinkConnectionStage.ERROR -> ConnStage.ERROR
    }
}
