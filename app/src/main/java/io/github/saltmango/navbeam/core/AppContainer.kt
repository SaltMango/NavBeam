package io.github.saltmango.navbeam.core

import android.content.Context
import android.graphics.Color
import android.location.Location
import io.github.saltmango.navbeam.dash.coordinator.DashConnectionCoordinator
import io.github.saltmango.navbeam.dash.coordinator.DashFramePipeline
import io.github.saltmango.navbeam.dash.coordinator.DashHardwareInputBridge
import io.github.saltmango.navbeam.dash.coordinator.DashNavigationCoordinator
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.link.DashWifiConfig
import io.github.saltmango.navbeam.dash.link.DashWifiManager
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import io.github.saltmango.navbeam.dash.render.CameraController
import io.github.saltmango.navbeam.dash.render.DefaultCameraController
import io.github.saltmango.navbeam.dash.render.MapRenderer
import io.github.saltmango.navbeam.dash.render.TileCache
import io.github.saltmango.navbeam.dash.render.TileProvider
import io.github.saltmango.navbeam.dash.video.H264FrameStreamer
import io.github.saltmango.navbeam.diagnostics.DiagLogStore
import io.github.saltmango.navbeam.media.CallController
import io.github.saltmango.navbeam.media.MediaInfoProvider
import io.github.saltmango.navbeam.nav.data.AndroidPlacesSearchService
import io.github.saltmango.navbeam.nav.data.NavigationRepository
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.data.RecentPlaceStore
import io.github.saltmango.navbeam.nav.data.SavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SavedRouteStore
import io.github.saltmango.navbeam.nav.data.SharedPrefsRecentPlaceStore
import io.github.saltmango.navbeam.nav.data.SqliteSavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SqliteSavedRouteStore
import io.github.saltmango.navbeam.nav.engine.DefaultNavigationEngine
import io.github.saltmango.navbeam.nav.engine.NavigationEngine
import io.github.saltmango.navbeam.nav.location.LocationTracker
import io.github.saltmango.navbeam.nav.routing.RouteRouter
import io.github.saltmango.navbeam.nav.voice.VoiceManager
import io.github.saltmango.navbeam.rides.RideRepository
import io.github.saltmango.navbeam.rides.RideStore
import io.github.saltmango.navbeam.rides.SqliteRideStore
import io.github.saltmango.navbeam.viewmodel.DashSettingsPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map

/**
 * Manual dependency graph owned by [io.github.saltmango.navbeam.NavBeamApplication].
 * Holds process-wide dispatchers, scopes, SQLite stores, feature repositories, and
 * dash coordinators without Hilt.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val appDispatchers: AppDispatchers = AppDispatchers
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + appDispatchers.default)
    val timeSource: TimeSource = AndroidTimeSource

    val db: NavBeamDb by lazy { NavBeamDb.get(appContext) }
    val savedPlaceStore: SavedPlaceStore by lazy { SqliteSavedPlaceStore(db) }
    val savedRouteStore: SavedRouteStore by lazy { SqliteSavedRouteStore(db) }
    val recentPlaceStore: RecentPlaceStore by lazy { SharedPrefsRecentPlaceStore(appContext) }
    val rideStore: RideStore by lazy { SqliteRideStore(db) }

    val navigationRepository: NavigationRepository by lazy {
        NavigationRepository(
            placeStore = savedPlaceStore,
            routeStore = savedRouteStore,
            recentStore = recentPlaceStore,
            dispatchers = appDispatchers,
        )
    }

    val rideRepository: RideRepository by lazy {
        RideRepository(
            store = rideStore,
            resolveStartLocationName = RideRepository.geocoderResolver(appContext),
            scope = applicationScope,
            dispatchers = appDispatchers,
        )
    }

    val placesSearchService: PlacesSearchService by lazy {
        AndroidPlacesSearchService(appContext, appDispatchers)
    }

    val routeRouter: RouteRouter by lazy {
        RouteRouter(
            activeModeProvider = { MapsKeyManager.activeMode(appContext) },
            apiKeyProvider = { mode -> MapsKeyManager.getKey(appContext, mode) },
            dispatchers = appDispatchers,
        )
    }

    val locationTracker: LocationTracker by lazy {
        LocationTracker(appContext, applicationScope)
    }

    val voiceManager: VoiceManager by lazy { VoiceManager.get(appContext) }
    val mediaInfoProvider: MediaInfoProvider by lazy { MediaInfoProvider(appContext) }
    val callController: CallController by lazy { CallController(appContext) }

    val dashWifiConfig: DashWifiConfig by lazy {
        DashWifiConfig(appContext) { DashProfileRepository.activeProfile.value }
    }

    val dashWifiManager: DashWifiManager by lazy {
        DashWifiManager(appContext, applicationScope, appDispatchers)
    }

    val dashSession: DashSession by lazy {
        DashSession(
            scope = applicationScope,
            profileProvider = { DashProfileRepository.activeProfile.value },
            dispatchers = appDispatchers,
            timeSource = timeSource,
        )
    }

    val tileCache: TileCache by lazy { TileCache(appContext, timeSource) }
    val tileProvider: TileProvider by lazy {
        TileProvider(appContext, applicationScope, appDispatchers, timeSource, tileCache)
    }
    val mapRenderer: MapRenderer by lazy { MapRenderer(tileProvider) }
    val cameraController: CameraController by lazy { DefaultCameraController(timeSource) }
    val frameStreamer: H264FrameStreamer by lazy { H264FrameStreamer(appDispatchers, timeSource) }
    val navigationEngine: NavigationEngine by lazy { DefaultNavigationEngine(timeSource) }

    val dashSettingsPort: DashSettingsPort by lazy {
        object : DashSettingsPort {
            override fun getStreamQuality(): String = SettingsStore.getStreamQuality(appContext)
            override fun setStreamQuality(quality: String) = SettingsStore.setStreamQuality(appContext, quality)
            override fun getNavMode(): String = SettingsStore.getNavMode(appContext)
            override fun setNavMode(mode: String) = SettingsStore.setNavMode(appContext, mode)
            override fun getCustomFps(profile: String): Int = SettingsStore.getCustomFps(appContext, profile)
            override fun setCustomFps(profile: String, value: Int) = SettingsStore.setCustomFps(appContext, profile, value)
            override fun getCustomBitrate(profile: String): Int = SettingsStore.getCustomBitrate(appContext, profile)
            override fun setCustomBitrate(profile: String, value: Int) = SettingsStore.setCustomBitrate(appContext, profile, value)
        }
    }

    val dashHardwareInputBridge: DashHardwareInputBridge by lazy {
        DashHardwareInputBridge(
            mediaInfo = mediaInfoProvider,
            callController = callController,
            profileProvider = { DashProfileRepository.activeProfile.value },
            hasNotificationAccess = { MediaInfoProvider.isAccessGranted(appContext) },
            joystickCallAnswerEnabled = { SettingsStore.getJoystickCallAnswerEnabled(appContext) },
            dispatchers = appDispatchers,
            scope = applicationScope,
        )
    }

    val dashNavigationCoordinator: DashNavigationCoordinator by lazy {
        DashNavigationCoordinator(
            navEngine = navigationEngine,
            routeRouter = routeRouter,
            announceCue = voiceManager::maybeAnnounce,
            lastKnownLocationProvider = { locationTracker.lastKnown()?.toNavigationLocation() },
            timeSource = timeSource,
            dispatchers = appDispatchers,
            scope = applicationScope,
        )
    }

    var onFollowModeChanged: ((Boolean) -> Unit)? = null
    var onZoomChanged: ((Int) -> Unit)? = null
    var onHeadingUpChanged: ((Boolean) -> Unit)? = null

    val dashFramePipeline: DashFramePipeline by lazy {
        DashFramePipeline(
            session = dashSession,
            tiles = tileProvider,
            mapRenderer = mapRenderer,
            cameraController = cameraController,
            frameStreamer = frameStreamer,
            scope = applicationScope,
            dispatchers = appDispatchers,
            timeSource = timeSource,
            profileProvider = { DashProfileRepository.activeProfile.value },
            streamQualityProvider = { SettingsStore.getStreamQuality(appContext) },
            navModeProvider = { SettingsStore.getNavMode(appContext) },
            routeColorProvider = ::resolveRouteColorInt,
            routeWidthProvider = { SettingsStore.getRouteLineWidth(appContext) },
            customFpsProvider = { profile -> SettingsStore.getCustomFps(appContext, profile) },
            customBitrateProvider = { profile -> SettingsStore.getCustomBitrate(appContext, profile) },
            navigationStateProvider = { dashNavigationCoordinator.currentNavigationState() },
            navigationRouteProvider = { dashNavigationCoordinator.currentRoute() },
            navSnapshotProvider = { dashNavigationCoordinator.state.value },
            locationProvider = { locationTracker.location.value?.toNavigationLocation() },
            lastKnownLocationProvider = { locationTracker.lastKnown()?.toNavigationLocation() },
            incomingCallCallerProvider = { dashHardwareInputBridge.currentIncomingCallCaller() },
            userWantsProjectionProvider = { dashConnectionCoordinator.userWantsProjection },
            onStartMediaForwarding = { dashHardwareInputBridge.startMediaForwarding(dashSession) },
            onStopMediaForwarding = { dashHardwareInputBridge.stopMediaForwarding(dashSession) },
            onLocationProfileChanged = { profile -> locationTracker.setProfile(profile) },
            onFollowModeChanged = { follow -> onFollowModeChanged?.invoke(follow) },
            onZoomChanged = { zoom -> onZoomChanged?.invoke(zoom) },
            onHeadingUpChanged = { headingUp -> onHeadingUpChanged?.invoke(headingUp) },
            onReconnectCounted = { dashConnectionCoordinator.incrementReconnectCount() },
            onFatalStreamFailure = { dashConnectionCoordinator.stopProjection() },
        )
    }

    val dashConnectionCoordinator: DashConnectionCoordinator by lazy {
        DashConnectionCoordinator(
            context = appContext,
            wifiManager = dashWifiManager,
            session = dashSession,
            dashConfig = dashWifiConfig,
            locationTracker = locationTracker,
            voiceManager = voiceManager,
            rideRepo = rideRepository,
            scope = applicationScope,
            dispatchers = appDispatchers,
            timeSource = timeSource,
            apkShaProvider = { ctx -> DiagLogStore.apkSha12(ctx) },
            onDiagLifecycle = { action, reason ->
                when (action) {
                    "init" -> DiagLogStore.init(appContext)
                    "start" -> DiagLogStore.start(reason)
                    "stop" -> DiagLogStore.stop(reason)
                }
            },
            onStartProjection = { dashConnectionCoordinator.startProjection() },
            onStartActiveModeController = { dashFramePipeline.startActiveController() },
            onTeardownPipeline = { dashFramePipeline.teardown() },
            destinationNameProvider = { dashNavigationCoordinator.state.value.destinationName },
            stopNamesProvider = { dashNavigationCoordinator.currentStopNames() },
            navTelemetryProvider = { dashNavigationCoordinator.telemetryStats() },
            onResetNavTelemetry = { dashNavigationCoordinator.resetTelemetryMetrics() },
            streamerMetricsProvider = { dashFramePipeline.getStreamerMetricsOrNull() },
            navModeProvider = { SettingsStore.getNavMode(appContext) },
            streamQualityProvider = { SettingsStore.getStreamQuality(appContext) },
            thermalThrottledProvider = { dashFramePipeline.isThermalThrottled() },
        )
    }

    fun bindDashCoordinators() {
        dashNavigationCoordinator.onNavigationState = { navState -> dashSession.updateNavigation(navState) }
        dashNavigationCoordinator.onLocationUpdated = { loc -> dashFramePipeline.evaluateMotionProfile(loc) }
        dashNavigationCoordinator.onRouteGeometryUpdated = { geom -> dashFramePipeline.onRouteUpdated(geom) }
        dashNavigationCoordinator.onRouteReset = { dashSession.resetNavForNewRoute() }
        dashNavigationCoordinator.onDestinationCardChanged = { name, _, _ -> dashSession.updateRouteCard(name) }
        dashNavigationCoordinator.onClearFrameSignature = { dashFramePipeline.invalidateFrameSignature() }

        dashNavigationCoordinator.bind(
            locationTracker.location.map { it?.toNavigationLocation() }
        )
        dashConnectionCoordinator.bind()
    }

    private fun resolveRouteColorInt(): Int {
        val colorName = SettingsStore.getRouteColor(appContext)
        val hex = when (colorName) {
            "Laser Purple" -> "#BF00FF"
            "Acid Pink" -> "#FF007F"
            "Fuchsia" -> "#FF00FF"
            "Black" -> "#000000"
            "Default Blue" -> "#4285F4"
            else -> SettingsStore.getCustomRouteColorHex(appContext)
        }
        return try {
            val cleanHex = hex.trim().removePrefix("#")
            val longVal = cleanHex.toLong(16)
            if (cleanHex.length <= 6) (0xFF000000 or longVal).toInt() else longVal.toInt()
        } catch (_: Exception) {
            Color.rgb(160, 64, 255)
        }
    }

    private fun Location.toNavigationLocation(): NavigationLocation = NavigationLocation(
        latitude = latitude,
        longitude = longitude,
        speedMps = speed,
        bearing = bearing,
        accuracy = accuracy,
        timeMs = time,
        elapsedRealtimeNanos = elapsedRealtimeNanos,
    )
}
