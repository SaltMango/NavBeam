package io.github.saltmango.navbeam.core

import io.github.saltmango.navbeam.core.map.DashStylePreference
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import android.content.ClipData
import android.content.Context
import android.os.PowerManager
import android.content.Intent
import android.graphics.Color
import android.location.Location
import android.net.Uri
import android.net.wifi.WifiManager
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import io.github.saltmango.navbeam.BuildConfig
import io.github.saltmango.navbeam.dash.coordinator.DashConnectionCoordinator
import io.github.saltmango.navbeam.dash.coordinator.DashFramePipeline
import io.github.saltmango.navbeam.dash.coordinator.DashHardwareInputBridge
import io.github.saltmango.navbeam.dash.coordinator.DashNavigationCoordinator
import io.github.saltmango.navbeam.dash.link.DashKeepAliveService
import io.github.saltmango.navbeam.dash.link.DashLiveNotificationState
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.link.DashWifiConfig
import io.github.saltmango.navbeam.dash.link.DashWifiManager
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DashProfileJsonCodec
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import io.github.saltmango.navbeam.dash.profile.DashProfileSummary
import io.github.saltmango.navbeam.dash.profile.ImportedProfilePayload
import io.github.saltmango.navbeam.dash.profile.ProfileFileImporter
import io.github.saltmango.navbeam.dash.profile.ProfileUrlImporter
import io.github.saltmango.navbeam.dash.render.CameraController
import io.github.saltmango.navbeam.dash.render.DefaultCameraController
import io.github.saltmango.navbeam.dash.profile.DisplayConfig
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import io.github.saltmango.navbeam.dash.video.H264FrameStreamer
import io.github.saltmango.navbeam.dash.video.PreviewOnlyFrameStreamer
import io.github.saltmango.navbeam.diagnostics.DiagExporter
import io.github.saltmango.navbeam.diagnostics.DiagLogStore
import io.github.saltmango.navbeam.media.CallController
import io.github.saltmango.navbeam.media.MediaInfoProvider
import io.github.saltmango.navbeam.nav.data.NavigationRepository
import io.github.saltmango.navbeam.nav.data.RecentPlaceStore
import io.github.saltmango.navbeam.nav.data.SavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SavedRouteStore
import io.github.saltmango.navbeam.nav.data.SharedPrefsRecentPlaceStore
import io.github.saltmango.navbeam.nav.data.SqliteSavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SqliteSavedRouteStore
import io.github.saltmango.navbeam.nav.engine.DefaultNavigationEngine
import io.github.saltmango.navbeam.nav.engine.NavigationEngine
import io.github.saltmango.navbeam.nav.location.LocationTracker
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.voice.VoiceManager
import io.github.saltmango.navbeam.nav.voice.VoiceMode
import io.github.saltmango.navbeam.maps.JourneyMapImageRenderer
import io.github.saltmango.navbeam.maps.JourneyMapRepository
import io.github.saltmango.navbeam.maps.JourneyMapSaveResult
import io.github.saltmango.navbeam.maps.JourneyMapStore
import io.github.saltmango.navbeam.maps.SqliteJourneyMapStore
import io.github.saltmango.navbeam.rides.RideRepository
import io.github.saltmango.navbeam.rides.RideStore
import io.github.saltmango.navbeam.rides.SqliteRideStore
import io.github.saltmango.navbeam.update.AndroidApkInstaller
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.update.GitHubAppUpdater
import io.github.saltmango.navbeam.update.GitHubRelease
import io.github.saltmango.navbeam.viewmodel.AppCrashReportPort
import io.github.saltmango.navbeam.viewmodel.AppPreferencesPort
import io.github.saltmango.navbeam.viewmodel.AppProfileImportPort
import io.github.saltmango.navbeam.viewmodel.AppSystemPort
import io.github.saltmango.navbeam.viewmodel.AppUpdatePort
import io.github.saltmango.navbeam.viewmodel.CrashReportUiState
import io.github.saltmango.navbeam.viewmodel.DashSettingsPort
import io.github.saltmango.navbeam.viewmodel.MenuDiagnosticsPort
import io.github.saltmango.navbeam.viewmodel.MenuSettingsPort
import io.github.saltmango.navbeam.viewmodel.ProfileImportActionsPort
import io.github.saltmango.navbeam.viewmodel.ProfileStorePort
import io.github.saltmango.navbeam.core.map.MapKeyStore
import io.github.saltmango.navbeam.core.map.MapSystemRegistry
import io.github.saltmango.navbeam.core.map.RouteProvider
import io.github.saltmango.navbeam.system.directions.DirectionsMapSystem
import io.github.saltmango.navbeam.system.google_shared.MapsKeyManager
import io.github.saltmango.navbeam.system.osm.OsmMapSystem
import io.github.saltmango.navbeam.system.routes.RoutesMapSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Manual dependency graph owned by [io.github.saltmango.navbeam.NavBeamApplication].
 * Holds process-wide dispatchers, scopes, SQLite stores, feature repositories, ViewModel ports,
 * and dash coordinators without Hilt.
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
    val journeyMapStore: JourneyMapStore by lazy { SqliteJourneyMapStore(db) }

    private val _journeyMapEvents = kotlinx.coroutines.flow.MutableSharedFlow<JourneyMapSaveResult>(extraBufferCapacity = 8)
    val journeyMapEvents: kotlinx.coroutines.flow.SharedFlow<JourneyMapSaveResult> = _journeyMapEvents

    val journeyMapImageRenderer: JourneyMapImageRenderer by lazy {
        JourneyMapImageRenderer(
            context = appContext,
            osmArchivesProvider = {
                // Only invoke MapLibre archive rendering when OSM mode is already active so Google
                // mode never triggers unnecessary native MapLibre library initialization.
                if (mapSystems.activeSystem.value.mode == MapProviderMode.OSM) {
                    osmSystem.archivesProvider()
                } else {
                    emptyList()
                }
            },
        )
    }

    val journeyMapRepository: JourneyMapRepository by lazy {
        JourneyMapRepository.createAndroid(
            context = appContext,
            store = journeyMapStore,
            renderPoster = journeyMapImageRenderer::renderToFile,
            resolveLocationName = RideRepository.geocoderResolver(appContext, appDispatchers),
            scope = applicationScope,
            dispatchers = appDispatchers,
        )
    }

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
            resolveStartLocationName = RideRepository.geocoderResolver(appContext, appDispatchers),
            scope = applicationScope,
            dispatchers = appDispatchers,
        )
    }

    private val routeOptionsProvider: () -> RouteOptions = { SettingsStore.getRouteOptions(appContext) }

    private val osmSystem by lazy {
        OsmMapSystem.create(
            appContext, applicationScope, appDispatchers, timeSource,
            BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
            routeOptionsProvider = routeOptionsProvider,
        ) {
            locationTracker.lastKnown()?.let { GeoPoint(it.latitude, it.longitude) }
        }
    }

    val offlineZoneStore: OfflineZoneStore get() = osmSystem.zoneStore

    val mapSystems: MapSystemRegistry by lazy {
        val directionsKey = MapKeyStore { SettingsStore.getApiKey(appContext, MapProviderMode.DIRECTIONS) }
        val routesKey = MapKeyStore { SettingsStore.getApiKey(appContext, MapProviderMode.ROUTES) }
        val directions = DirectionsMapSystem(
            context = appContext,
            keys = directionsKey,
            scope = applicationScope,
            dispatchers = appDispatchers,
            timeSource = timeSource,
            routeOptionsProvider = routeOptionsProvider,
        )
        val routes = RoutesMapSystem(
            context = appContext,
            keys = routesKey,
            scope = applicationScope,
            dispatchers = appDispatchers,
            timeSource = timeSource,
            routeOptionsProvider = routeOptionsProvider,
        )
        MapSystemRegistry(
            listOf(directions, routes, osmSystem).associateBy { it.mode },
            SettingsStore.getMapProviderMode(appContext),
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

    private val _nearbyGasStations = kotlinx.coroutines.flow.MutableStateFlow<List<io.github.saltmango.navbeam.nav.data.PlacePrediction>>(emptyList())
    val nearbyGasStations: StateFlow<List<io.github.saltmango.navbeam.nav.data.PlacePrediction>> = _nearbyGasStations

    val dashSession: DashSession by lazy {
        val phoneStatusReader = io.github.saltmango.navbeam.dash.link.PhoneStatusReader(appContext)
        DashSession(
            scope = applicationScope,
            profileProvider = { DashProfileRepository.activeProfile.value },
            dispatchers = appDispatchers,
            timeSource = timeSource,
            phoneStatusProvider = {
                if (SettingsStore.getDashPhoneStatusEnabled(appContext)) phoneStatusReader.read() else null
            },
            callerEnabledProvider = { SettingsStore.getDashCallerEnabled(appContext) },
            callCardEnabledProvider = { SettingsStore.getDashCallCardEnabled(appContext) },
            actionEchoEnabledProvider = { SettingsStore.getDashActionEchoEnabled(appContext) },
        ).also { session ->
            session.onLowFuel = {
                AppLog.i("Fuel") { "Low-fuel reminder (0C:05=55) — searching nearby gas stations" }
                applicationScope.launch(appDispatchers.io) {
                    val result = runCatching {
                        mapSystems.activeSystem.value.search.searchPredictions("gas station")
                    }.getOrNull()
                    if (result is io.github.saltmango.navbeam.nav.data.PlacesSearchResult.Success) {
                        _nearbyGasStations.value = result.predictions
                        AppLog.i("Fuel") { "Found ${result.predictions.size} nearby gas station result(s)" }
                    }
                }
            }
        }
    }

    val cameraController: CameraController by lazy {
        DefaultCameraController(timeSource).apply {
            setBaseZoom(SettingsStore.getDashZoom(appContext))
            setPanOffset(
                SettingsStore.getDashPanX(appContext),
                SettingsStore.getDashPanY(appContext),
            )
        }
    }
    val frameStreamer: H264FrameStreamer by lazy { H264FrameStreamer(appDispatchers, timeSource) }
    private val previewFrameStreamer: PreviewOnlyFrameStreamer? by lazy {
        if (BuildConfig.DEBUG) PreviewOnlyFrameStreamer() else null
    }
    private val previewFallbackProfile: DashProfile by lazy {
        DashProfile(
            display = DisplayConfig(
                width = 526,
                height = 300,
                shape = DisplayShape.CIRCLE,
                frameDurationActiveMs = 100L,
                frameDurationIdleMs = 250L,
                activeBitrateBps = 600_000,
                idleBitrateBps = 250_000,
            ),
        )
    }
    private val projectionModeLock = Any()

    val aaController: io.github.saltmango.navbeam.aa.AaController by lazy {
        io.github.saltmango.navbeam.aa.AaLog.sink = { line ->
            DiagLogStore.log("aa", line)
        }
        io.github.saltmango.navbeam.aa.AaLog.phoneNow = {
            val pm = appContext.getSystemService(PowerManager::class.java)
            val interactive = pm?.isInteractive ?: true
            val doze = pm?.isDeviceIdleMode ?: false
            "screen=${if (interactive) "on" else "off"}, doze=$doze"
        }
        val logger = object : io.github.saltmango.navbeam.aa.AaLogger {
            override fun d(tag: String, message: String) { AppLog.d(tag) { message } }
            override fun i(tag: String, message: String) { AppLog.i(tag) { message } }
            override fun w(tag: String, message: String, error: Throwable?) { AppLog.w(tag, message) }
            override fun e(tag: String, message: String, error: Throwable?) { AppLog.e(tag, message, error) }
        }
        val settings = object : io.github.saltmango.navbeam.aa.AaSettingsPort {
            override fun loadConfig() = SettingsStore.loadAaSessionConfig(appContext)
        }
        val navSink = object : io.github.saltmango.navbeam.aa.AaNavSink {
            @Volatile private var aaOwnedNav = false

            override fun onNavigationUpdate(update: io.github.saltmango.navbeam.aa.AaNavUpdate) {
                if (navigationEngine.currentRoute() != null) return
                aaOwnedNav = true
                val profile = DashProfileRepository.activeProfile.value
                val (primaryDist, primaryUnit) = io.github.saltmango.navbeam.dash.link.DashNavFormatter.toDashDistance(
                    profile,
                    update.distanceMeters.toDouble(),
                )
                val (totalDist, totalUnit) = if (update.distanceRemainingMeters >= 0) {
                    io.github.saltmango.navbeam.dash.link.DashNavFormatter.toDashDistance(
                        profile,
                        update.distanceRemainingMeters.toDouble(),
                    )
                } else {
                    0 to io.github.saltmango.navbeam.dash.protocol.DashCommands.unitMeters(profile)
                }
                val etaHHMM = update.estimatedTimeAtArrival
                    ?: update.timeToArrivalSeconds.takeIf { it >= 0L }?.let { sec ->
                        io.github.saltmango.navbeam.dash.link.DashNavFormatter.formatEtaHHMM(
                            sec.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                            timeSource.wallTimeMs(),
                        )
                    }
                dashSession.updateNavInfo(
                    maneuver = update.maneuverCode,
                    primaryDist = primaryDist,
                    primaryUnit = primaryUnit,
                    totalDist = totalDist,
                    totalUnit = totalUnit,
                    etaHHMM = etaHHMM,
                )
            }

            override fun onNavigationStopped() {
                if (!aaOwnedNav) return
                aaOwnedNav = false
                if (navigationEngine.currentRoute() == null) {
                    dashSession.resetNavForNewRoute()
                }
            }
        }
        val mediaSink = object : io.github.saltmango.navbeam.aa.AaMediaSink {
            override fun onNowPlaying(update: io.github.saltmango.navbeam.aa.AaMediaUpdate) {
                dashSession.updateNowPlaying(update.title, update.album, update.artist)
            }
        }
        val callSink = object : io.github.saltmango.navbeam.aa.AaCallSink {
            override fun onCallUpdate(update: io.github.saltmango.navbeam.aa.AaCallUpdate) {
                dashSession.updateCall(update.callerName, update.incoming)
            }
        }
        val videoSink = object : io.github.saltmango.navbeam.aa.AaVideoOutputSink {
            override fun onVideoStarted(width: Int, height: Int) {
                AppLog.i("AndroidAuto") { "AA video active (${width}x${height})" }
            }
            override fun onVideoStopped() {
                AppLog.i("AndroidAuto") { "AA video stopped" }
            }
        }
        io.github.saltmango.navbeam.aa.AaController(
            context = appContext,
            scope = applicationScope,
            ports = io.github.saltmango.navbeam.aa.AaHostPorts(
                logger = logger,
                settings = settings,
                navSink = navSink,
                mediaSink = mediaSink,
                callSink = callSink,
                videoSink = videoSink,
            ),
            dispatchers = appDispatchers,
            timeSource = timeSource,
            isMapStreamActive = { dashConnectionCoordinator.isMapStreamActive() },
            modeGuardLock = projectionModeLock,
        )
    }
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
            override fun getCastTrackerMode(): Boolean = SettingsStore.getCastTrackerMode(appContext)
            override fun setCastTrackerMode(enabled: Boolean) = SettingsStore.setCastTrackerMode(appContext, enabled)
            override fun getDashPanX(): Float = SettingsStore.getDashPanX(appContext)
            override fun setDashPanX(value: Float) = SettingsStore.setDashPanX(appContext, value)
            override fun getDashPanY(): Float = SettingsStore.getDashPanY(appContext)
            override fun setDashPanY(value: Float) = SettingsStore.setDashPanY(appContext, value)
            override fun getDashZoom(): Int = SettingsStore.getDashZoom(appContext)
            override fun setDashZoom(value: Int) = SettingsStore.setDashZoom(appContext, value)
            override fun getDashAdjustMode(): Boolean = SettingsStore.getDashAdjustMode(appContext)
            override fun setDashAdjustMode(enabled: Boolean) = SettingsStore.setDashAdjustMode(appContext, enabled)
        }
    }

    val profileStorePort: ProfileStorePort by lazy {
        object : ProfileStorePort {
            override val activeProfile: StateFlow<DashProfile> = DashProfileRepository.activeProfile
            override val availableProfiles: StateFlow<List<DashProfileSummary>> = DashProfileRepository.availableProfiles
            override fun selectProfile(id: String): Boolean = DashProfileRepository.selectProfile(id)
            override fun saveAndActivate(profile: DashProfile): Result<DashProfile> =
                DashProfileRepository.saveAndActivate(profile)
            override fun deleteCustomProfile(id: String): Boolean =
                DashProfileRepository.deleteCustomProfile(id)
        }
    }

    val profileImportActionsPort: ProfileImportActionsPort by lazy {
        object : ProfileImportActionsPort {
            override val maxProfileBytes: Int = DashProfileJsonCodec.MAX_PROFILE_BYTES
            override val maxUrlLength: Int = ProfileUrlImporter.MAX_URL_LENGTH

            override suspend fun importFromUri(uri: Uri): Result<ImportedProfilePayload> =
                ProfileFileImporter.importFromUri(appContext, uri)

            override suspend fun importFromUrl(rawUrl: String): Result<ImportedProfilePayload> =
                ProfileUrlImporter.importFromUrl(rawUrl)

            override fun validateAndNormalizeUrl(rawUrl: String): Result<URL> =
                ProfileUrlImporter.validateAndNormalizeUrl(rawUrl)

            override suspend fun parseJson(raw: String): Result<DashProfile> =
                DashProfileJsonCodec.fromJson(raw)

            override suspend fun createShareIntent(
                profile: DashProfile,
                redactPassword: Boolean,
            ): Result<Intent> = runCatching {
                val exportDir = File(appContext.cacheDir, "shared_profiles").apply { mkdirs() }
                exportDir.listFiles()?.forEach { runCatching { it.delete() } }
                val fileName = ProfileFileImporter.sanitizeExportFileName(profile.id)
                val outFile = File(exportDir, fileName)
                val canonicalDir = exportDir.canonicalPath
                val canonicalFile = outFile.canonicalPath
                if (!canonicalFile.startsWith("$canonicalDir${File.separator}")) {
                    throw SecurityException("Invalid export path.")
                }
                outFile.writeText(DashProfileJsonCodec.toJson(profile), Charsets.UTF_8)
                val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", outFile)
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "*/*"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "NavBeam Hardware Profile: ${profile.name}")
                    clipData = ClipData.newRawUri(fileName, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                Intent.createChooser(sendIntent, "Share ${profile.name}")
            }
        }
    }

    val appPreferencesPort: AppPreferencesPort by lazy {
        object : AppPreferencesPort {
            override fun isOnboarded(): Boolean = SettingsStore.isOnboarded(appContext)
            override fun setOnboarded(value: Boolean) = SettingsStore.setOnboarded(appContext, value)
            override fun isProfileSkipped(): Boolean = SettingsStore.isProfileSkipped(appContext)
            override fun setProfileSkipped(value: Boolean) = SettingsStore.setProfileSkipped(appContext, value)
            override fun getTheme(): String = SettingsStore.getTheme(appContext)
            override fun setTheme(value: String) = SettingsStore.setTheme(appContext, value)
            override fun isNonLocationPermissionsPromptShown(): Boolean =
                SettingsStore.isNonLocationPermissionsPromptShown(appContext)
            override fun setNonLocationPermissionsPromptShown(value: Boolean) =
                SettingsStore.setNonLocationPermissionsPromptShown(appContext, value)
        }
    }

    val appProfileImportPort: AppProfileImportPort by lazy {
        object : AppProfileImportPort {
            override fun uriDisplayLabel(uri: Uri): String =
                uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "Shared profile"

            override suspend fun importFromUri(uri: Uri): Result<ImportedProfilePayload> =
                ProfileFileImporter.importFromUri(appContext, uri)

            override fun validateAndNormalizeUrl(rawUrl: String): Result<URL> =
                ProfileUrlImporter.validateAndNormalizeUrl(rawUrl)
        }
    }

    val appCrashReportPort: AppCrashReportPort by lazy {
        val cachedCrashFiles = ConcurrentHashMap<String, File>()
        object : AppCrashReportPort {
            override fun findPendingCrash(): CrashReportUiState? {
                val file = DiagExporter.pendingCrashReport(appContext) ?: return null
                cachedCrashFiles[file.name] = file
                return CrashReportUiState(
                    id = file.name,
                    summary = DiagExporter.summarizeCrash(file),
                )
            }

            override fun markCrashPrompted(crashId: String) {
                val file = cachedCrashFiles[crashId]
                DiagExporter.markCrashPrompted(appContext, file)
            }

            override fun prepareGitHubIssueUrl(crashId: String): String? {
                val file = cachedCrashFiles[crashId]
                val zip = DiagLogStore.exportZip(appContext)
                val savedPath = zip?.let { DiagExporter.saveZipToDownloads(appContext, it) }
                return DiagExporter.buildGitHubIssueUri(appContext, file, savedPath).toString()
            }

            override fun prepareShareZipIntent(crashId: String): Intent? {
                val zip = DiagLogStore.exportZip(appContext) ?: return null
                return DiagExporter.shareZipIntent(appContext, zip)
            }

            override fun openGitHubIssue(url: String): Boolean =
                DiagExporter.openGitHubIssue(appContext, url.toUri())

            override fun launchIntent(intent: Intent): Boolean = runCatching {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    }

    val appSystemPort: AppSystemPort by lazy {
        object : AppSystemPort {
            override fun isIgnoringBatteryOptimizations(): Boolean =
                DeviceReadiness.isIgnoringBatteryOptimizations(appContext)

            override fun shouldPromptBatteryExemption(): Boolean =
                DeviceReadiness.shouldPromptBatteryExemption(appContext)

            override fun markBatteryExemptionAsked() =
                DeviceReadiness.markBatteryExemptionAsked(appContext)

            override fun isBatteryOptimizationModalNeverShow(): Boolean =
                DeviceReadiness.isBatteryOptimizationModalNeverShow(appContext)

            override fun setBatteryOptimizationModalNeverShow(value: Boolean) =
                DeviceReadiness.setBatteryOptimizationModalNeverShow(appContext, value)

            override fun batteryExemptionIntent(): Intent =
                DeviceReadiness.batteryExemptionIntent(appContext)

            override fun appSettingsIntent(): Intent =
                DeviceReadiness.appSettingsIntent(appContext)

            override fun isWifiEnabled(): Boolean = runCatching {
                (appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled
            }.getOrDefault(false)

            override fun wifiPanelIntent(): Intent =
                Intent(Settings.Panel.ACTION_WIFI)

            override fun areLocationProvidersEnabled(): Boolean =
                DeviceReadiness.locationServicesEnabled(appContext)

            override fun requestCurrentLocation(onLocation: (Double, Double) -> Unit) =
                locationTracker.requestCurrentLocation(onLocation)

            override fun logScreen(route: String) =
                DiagLogStore.logScreen(route)

            override fun openExternalUrl(url: String): Boolean = runCatching {
                appContext.startActivity(
                    Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            }.getOrDefault(false)
        }
    }

    val menuSettingsPort: MenuSettingsPort by lazy {
        object : MenuSettingsPort {
            override fun getAutoConnect(): Boolean = SettingsStore.getAutoConnect(appContext)
            override fun setAutoConnect(value: Boolean) {
                SettingsStore.setAutoConnect(appContext, value)
                dashConnectionCoordinator.syncWifiSuggestion()
            }
            override fun getScreenOff(): Boolean = SettingsStore.getScreenOff(appContext)
            override fun setScreenOff(value: Boolean) = SettingsStore.setScreenOff(appContext, value)
            override fun getKeepAwake(): Boolean = SettingsStore.getKeepAwake(appContext)
            override fun setKeepAwake(value: Boolean) = SettingsStore.setKeepAwake(appContext, value)
            override fun getJoystickCallAnswerEnabled(): Boolean = SettingsStore.getJoystickCallAnswerEnabled(appContext)
            override fun setJoystickCallAnswerEnabled(value: Boolean) =
                SettingsStore.setJoystickCallAnswerEnabled(appContext, value)
            override fun getDashPhoneStatusEnabled(): Boolean = SettingsStore.getDashPhoneStatusEnabled(appContext)
            override fun setDashPhoneStatusEnabled(value: Boolean) =
                SettingsStore.setDashPhoneStatusEnabled(appContext, value)
            override fun getShowFuelRangeOnDash(): Boolean = SettingsStore.getShowFuelRangeOnDash(appContext)
            override fun setShowFuelRangeOnDash(value: Boolean) =
                SettingsStore.setShowFuelRangeOnDash(appContext, value)
            override fun getShowGpsSpeedOnDash(): Boolean = SettingsStore.getShowGpsSpeedOnDash(appContext)
            override fun setShowGpsSpeedOnDash(value: Boolean) =
                SettingsStore.setShowGpsSpeedOnDash(appContext, value)
            override fun getDashCallerEnabled(): Boolean = SettingsStore.getDashCallerEnabled(appContext)
            override fun setDashCallerEnabled(value: Boolean) =
                SettingsStore.setDashCallerEnabled(appContext, value)
            override fun getDashCallCardEnabled(): Boolean = SettingsStore.getDashCallCardEnabled(appContext)
            override fun setDashCallCardEnabled(value: Boolean) =
                SettingsStore.setDashCallCardEnabled(appContext, value)
            override fun getDashJoystickBindings(): String = SettingsStore.getDashJoystickBindings(appContext)
            override fun setDashJoystickBindings(value: String) =
                SettingsStore.setDashJoystickBindings(appContext, value)
            override fun getDashActionEchoEnabled(): Boolean = SettingsStore.getDashActionEchoEnabled(appContext)
            override fun setDashActionEchoEnabled(value: Boolean) =
                SettingsStore.setDashActionEchoEnabled(appContext, value)
            override fun getUnits(): String = SettingsStore.getUnits(appContext)
            override fun setUnits(value: String) = SettingsStore.setUnits(appContext, value)
            override fun getBikeName(): String = SettingsStore.getBikeName(appContext)
            override fun setBikeName(value: String) = SettingsStore.setBikeName(appContext, value)
            override fun getMapProviderMode(): MapProviderMode = mapSystems.activeSystem.value.mode
            override fun setMapProviderMode(mode: MapProviderMode) {
                mapSystems.selectMode(mode)
                SettingsStore.setMapProviderMode(appContext, mode)
            }
            override fun getApiKey(mode: MapProviderMode): String = SettingsStore.getApiKey(appContext, mode)
            override fun setApiKey(mode: MapProviderMode, value: String): Boolean =
                SettingsStore.setApiKey(appContext, mode, value)
            override fun applyMapsKey() = mapSystems.activeSystem.value.applyConfig()
            override fun hasRequiredMapsKey(): Boolean {
                val system = mapSystems.activeSystem.value
                return !system.capabilities.requiresApiKey || getApiKey(system.mode).isNotBlank()
            }
            override fun requiresApiKey(mode: MapProviderMode): Boolean =
                mapSystems.systemFor(mode).capabilities.requiresApiKey
            override suspend fun verifyApiKey(mode: MapProviderMode, key: String): RouteOutcome =
                mapSystems.systemFor(mode).capabilities.verifyConfig(key)
            override fun maskKey(key: String): String = MapsKeyManager.maskKey(key)
            override fun getDashStyle() = SettingsStore.getDashStyle(appContext)
            override fun setDashStyle(value: DashStylePreference) = SettingsStore.setDashStyle(appContext, value)
            override fun getOsmMapTheme(): OsmMapTheme? = SettingsStore.getOsmMapTheme(appContext)
            override fun setOsmMapTheme(value: OsmMapTheme?) = SettingsStore.setOsmMapTheme(appContext, value)
            override fun getRouteColor(): String = SettingsStore.getRouteColor(appContext)
            override fun setRouteColor(value: String) = SettingsStore.setRouteColor(appContext, value)
            override fun getCustomRouteColorHex(): String = SettingsStore.getCustomRouteColorHex(appContext)
            override fun setCustomRouteColorHex(value: String) = SettingsStore.setCustomRouteColorHex(appContext, value)
                override fun getRouteLineWidth(): Float = SettingsStore.getRouteLineWidth(appContext)
            override fun setRouteLineWidth(value: Float) = SettingsStore.setRouteLineWidth(appContext, value)
            override fun isRouteLineAnimated(): Boolean = SettingsStore.isRouteLineAnimated(appContext)
            override fun setRouteLineAnimated(value: Boolean) = SettingsStore.setRouteLineAnimated(appContext, value)
            override fun getRouteOptions(): RouteOptions = SettingsStore.getRouteOptions(appContext)
            override fun setRouteOptions(options: RouteOptions) = SettingsStore.setRouteOptions(appContext, options)
            override val voiceMode: StateFlow<VoiceMode> = voiceManager.mode
            override fun setVoiceMode(mode: VoiceMode) = voiceManager.setMode(mode)
            override fun isMediaAccessGranted(): Boolean = MediaInfoProvider.isAccessGranted(appContext)
            override fun mediaAccessSettingsIntent(): Intent = MediaInfoProvider.accessSettingsIntent()
            override fun appVersionName(): String = BuildConfig.VERSION_NAME
        }
    }

    val menuDiagnosticsPort: MenuDiagnosticsPort by lazy {
        object : MenuDiagnosticsPort {
            override fun summary(): DiagLogStore.DiagSummary = DiagLogStore.summary(appContext)

            override fun prepareGitHubIssue(): Pair<String, String?> {
                val zip = DiagLogStore.exportZip(appContext)
                val path = zip?.let { DiagExporter.saveZipToDownloads(appContext, it) }
                return DiagExporter.buildGitHubIssueUri(appContext, savedZipDisplayPath = path).toString() to path
            }

            override fun openGitHubIssue(url: String): Boolean =
                DiagExporter.openGitHubIssue(appContext, url.toUri())

            override fun shareZipIntent(): Intent? {
                val zip = DiagLogStore.exportZip(appContext) ?: return null
                return DiagExporter.shareZipIntent(appContext, zip)
            }

            override fun clearLogs(): Int = DiagLogStore.clearLogs(appContext)
        }
    }

    val apkInstaller: AndroidApkInstaller by lazy {
        AndroidApkInstaller(appContext)
    }

    val appUpdater: GitHubAppUpdater by lazy {
        GitHubAppUpdater(
            updatesDir = File(appContext.cacheDir, "updates"),
            currentVersionProvider = { BuildConfig.VERSION_NAME },
            scope = applicationScope,
            dispatchers = appDispatchers,
            timeSource = timeSource,
            apkPackageValidator = { apkFile -> apkInstaller.isValidNavBeamApk(apkFile) },
            apkInstallExecutor = { apkFile -> apkInstaller.installWithPackageInstaller(apkFile) },
            canInstallPackages = { apkInstaller.canInstallPackages() },
            installEvents = io.github.saltmango.navbeam.update.AppUpdateInstallEvents.events,
        )
    }

    val appUpdatePort: AppUpdatePort by lazy {
        object : AppUpdatePort {
            override val state: StateFlow<AppUpdateState> = appUpdater.state
            override fun currentVersionName(): String = BuildConfig.VERSION_NAME
            override fun getAutoCheckUpdates(): Boolean = SettingsStore.getAutoCheckUpdates(appContext)
            override fun setAutoCheckUpdates(enabled: Boolean) = SettingsStore.setAutoCheckUpdates(appContext, enabled)
            override fun getSkippedUpdateTag(): String = SettingsStore.getSkippedUpdateTag(appContext)
            override fun setSkippedUpdateTag(tag: String) = SettingsStore.setSkippedUpdateTag(appContext, tag)
            override fun checkForUpdates() = appUpdater.checkForUpdates()
            override fun downloadUpdate(release: GitHubRelease) =
                appUpdater.downloadUpdate(release, autoInstall = true)
            override fun cancelDownload() = appUpdater.cancelDownload()
            override fun dismissError() = appUpdater.dismissError()
            override fun canInstallPackages(): Boolean = apkInstaller.canInstallPackages()
            override fun installPermissionSettingsIntent(forActivityResult: Boolean): Intent =
                apkInstaller.installPermissionSettingsIntent(forActivityResult)
            override fun fallbackInstallPermissionSettingsIntent(forActivityResult: Boolean): Intent =
                apkInstaller.fallbackInstallPermissionSettingsIntent(forActivityResult)
            override fun launchInstall(apkPath: String): Boolean = appUpdater.installUpdate(apkPath)
            override fun openReleaseUrl(url: String): Boolean = appSystemPort.openExternalUrl(url)
        }
    }

    val dashHardwareInputBridge: DashHardwareInputBridge by lazy {
        DashHardwareInputBridge(
            mediaInfo = mediaInfoProvider,
            callController = callController,
            profileProvider = { DashProfileRepository.activeProfile.value },
            hasNotificationAccess = { MediaInfoProvider.isAccessGranted(appContext) },
            joystickCallAnswerEnabled = { SettingsStore.getJoystickCallAnswerEnabled(appContext) },
            joystickBindingsProvider = {
                io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.decode(
                    SettingsStore.getDashJoystickBindings(appContext),
                )
            },
            onVolumeAdjust = { step ->
                val audio = appContext.getSystemService(android.media.AudioManager::class.java)
                val dir = if (step >= 0) android.media.AudioManager.ADJUST_RAISE else android.media.AudioManager.ADJUST_LOWER
                runCatching { audio?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, 0) }
            },
            aaActiveProvider = { aaController.isProjecting() },
            onAaScroll = { delta -> aaController.sendScroll(delta) },
            onAaKey = { key -> aaController.sendKey(key) },
            dispatchers = appDispatchers,
            scope = applicationScope,
        )
    }

    val dashNavigationCoordinator: DashNavigationCoordinator by lazy {
        DashNavigationCoordinator(
            navEngine = navigationEngine,
            routeProvider = RouteProvider { from, stops -> mapSystems.activeSystem.value.router.route(from, stops) },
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
    var onPanChanged: ((Float, Float) -> Unit)? = null

    val dashFramePipeline: DashFramePipeline by lazy {
        DashFramePipeline(
            session = dashSession,
            activeMapSystem = mapSystems.activeSystem,
            cameraController = cameraController,
            frameStreamer = frameStreamer,
            scope = applicationScope,
            dispatchers = appDispatchers,
            timeSource = timeSource,
            profileProvider = {
                val active = DashProfileRepository.activeProfile.value
                if (BuildConfig.DEBUG && dashConnectionCoordinator.state.value.isPreviewMode && !active.isConfigured) {
                    previewFallbackProfile
                } else {
                    active
                }
            },
            streamQualityProvider = { SettingsStore.getStreamQuality(appContext) },
            navModeProvider = { SettingsStore.getNavMode(appContext) },
            mapStyleProvider = {
                SettingsStore.getDashStyle(appContext).resolve(
                    appContext.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES,
                )
            },
            osmThermalStatusProvider = {
                val power = appContext.getSystemService(PowerManager::class.java)
                power != null && power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            },
            osmMapThemeProvider = { SettingsStore.getOsmMapTheme(appContext) },
            routeColorProvider = ::resolveRouteColorInt,
            routeWidthProvider = { SettingsStore.getRouteLineWidth(appContext) },
            routeAnimatedProvider = { SettingsStore.isRouteLineAnimated(appContext) },
            customFpsProvider = { profile -> SettingsStore.getCustomFps(appContext, profile) },
            customBitrateProvider = { profile -> SettingsStore.getCustomBitrate(appContext, profile) },
            navigationStateProvider = { dashNavigationCoordinator.currentNavigationState() },
            navigationRouteProvider = { dashNavigationCoordinator.currentRoute() },
            navSnapshotProvider = { dashNavigationCoordinator.state.value },
            locationProvider = { locationTracker.location.value?.toNavigationLocation() },
            lastKnownLocationProvider = { locationTracker.lastKnown()?.toNavigationLocation() },
            incomingCallCallerProvider = {
                if (SettingsStore.getDashCallerEnabled(appContext) && SettingsStore.getDashCallCardEnabled(appContext)) {
                    dashHardwareInputBridge.currentIncomingCallCaller()
                } else {
                    null
                }
            },
            fuelRangeTextProvider = {
                if (SettingsStore.getShowFuelRangeOnDash(appContext)) {
                    dashSession.fuelRangeKm.value?.let { km ->
                        if (SettingsStore.getUnits(appContext) == "Miles") {
                            "Range ${Math.round(km * 0.621371)} mi"
                        } else {
                            "Range $km km"
                        }
                    }
                } else {
                    null
                }
            },
            lowFuelProvider = { dashSession.lowFuel.value },
            speedTextProvider = {
                if (SettingsStore.getShowGpsSpeedOnDash(appContext)) {
                    locationTracker.location.value?.toNavigationLocation()?.speedMps?.let { mps ->
                        val v = mps.coerceAtLeast(0f)
                        if (SettingsStore.getUnits(appContext) == "Miles") {
                            "${Math.round(v * 2.23694f)} mph"
                        } else {
                            "${Math.round(v * 3.6f)} km/h"
                        }
                    }
                } else {
                    null
                }
            },
            userWantsProjectionProvider = { dashConnectionCoordinator.userWantsProjection },
            onStartMediaForwarding = { dashHardwareInputBridge.startMediaForwarding(dashSession) },
            onStopMediaForwarding = { dashHardwareInputBridge.stopMediaForwarding(dashSession) },
            onLocationProfileChanged = { profile -> locationTracker.setProfile(profile) },
            onFollowModeChanged = { follow -> onFollowModeChanged?.invoke(follow) },
            onZoomChanged = { zoom -> onZoomChanged?.invoke(zoom) },
            onHeadingUpChanged = { headingUp -> onHeadingUpChanged?.invoke(headingUp) },
            onPanChanged = { panX, panY -> onPanChanged?.invoke(panX, panY) },
            onReconnectCounted = { dashConnectionCoordinator.incrementReconnectCount() },
            onFatalStreamFailure = { dashConnectionCoordinator.stopProjection() },
            previewFrameStreamer = previewFrameStreamer,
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
            onStartActiveModeController = {
                if (!aaController.isModeActive()) {
                    dashFramePipeline.startActiveController()
                }
            },
            onTeardownPipeline = { dashFramePipeline.teardown() },
            destinationNameProvider = { dashNavigationCoordinator.state.value.destinationName },
            stopNamesProvider = { dashNavigationCoordinator.currentStopNames() },
            navTelemetryProvider = { dashNavigationCoordinator.telemetryStats() },
            onResetNavTelemetry = { dashNavigationCoordinator.resetTelemetryMetrics() },
            streamerMetricsProvider = { dashFramePipeline.getStreamerMetricsOrNull() },
            navModeProvider = { SettingsStore.getNavMode(appContext) },
            streamQualityProvider = { SettingsStore.getStreamQuality(appContext) },
            thermalThrottledProvider = { dashFramePipeline.isThermalThrottled() },
            aaActiveProvider = { aaController.isModeActive() },
            autoConnectProvider = { SettingsStore.getAutoConnect(appContext) },
            modeGuardLock = projectionModeLock,
            debugPreviewEnabled = BuildConfig.DEBUG,
            onSetPreviewMode = { enabled -> dashFramePipeline.setPreviewMode(enabled) },
            journeyMapRepo = journeyMapRepository,
            unitsProvider = { SettingsStore.getUnits(appContext) },
            routeColorProvider = ::resolveRouteColorInt,
            mapStyleProvider = {
                SettingsStore.getDashStyle(appContext).resolve(
                    appContext.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES,
                )
            },
            onJourneyMapResult = { result -> _journeyMapEvents.tryEmit(result) },
        )
    }

    private var liveNotificationObserverStarted = false
    private val aaBridgeLock = Any()
    private var aaDashVideoBridge: io.github.saltmango.navbeam.aa.AaDashVideoBridge? = null

    private fun getOrCreateAaDashVideoBridge(): io.github.saltmango.navbeam.aa.AaDashVideoBridge? {
        synchronized(aaBridgeLock) {
            aaDashVideoBridge?.let { return it }
            val compositor = aaController.compositorOrNull() ?: return null
            return io.github.saltmango.navbeam.aa.AaDashVideoBridge(
                scope = applicationScope,
                compositor = compositor,
                dashSession = dashSession,
                dispatchers = appDispatchers,
                profileProvider = { DashProfileRepository.activeProfile.value },
                configProvider = { aaController.state.value.config },
                qualityProvider = { SettingsStore.getStreamQuality(appContext) },
                customBitrateProvider = { profile -> SettingsStore.getCustomBitrate(appContext, profile) },
                customFpsProvider = { profile -> SettingsStore.getCustomFps(appContext, profile) },
            ).also { aaDashVideoBridge = it }
        }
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

        if (!liveNotificationObserverStarted) {
            liveNotificationObserverStarted = true
            applicationScope.launch(appDispatchers.default) {
                combine(
                    dashSession.state,
                    aaController.state,
                    dashConnectionCoordinator.state,
                ) { dState, aaState, connState ->
                    Triple(dState, aaState, connState)
                }.collect { (dState, aaState, connState) ->
                    val aaLive = aaState.connectionState == io.github.saltmango.navbeam.aa.AaConnectionState.CONNECTED ||
                        aaState.connectionState == io.github.saltmango.navbeam.aa.AaConnectionState.PROJECTING
                    val dashReady = dState == io.github.saltmango.navbeam.dash.link.DashState.CONNECTED ||
                        dState == io.github.saltmango.navbeam.dash.link.DashState.PROJECTING ||
                        dState == io.github.saltmango.navbeam.dash.link.DashState.STREAMING
                    if (aaLive && dashReady && !connState.mapStreamActive) {
                        aaController.setDashOutputActive(true)
                        getOrCreateAaDashVideoBridge()?.let { bridge ->
                            if (!bridge.isRunning) {
                                bridge.start()
                            } else {
                                bridge.updateConfig(aaState.config)
                            }
                        }
                    } else {
                        synchronized(aaBridgeLock) { aaDashVideoBridge }?.stop()
                        aaController.setDashOutputActive(false)
                    }
                }
            }
            applicationScope.launch(appDispatchers.default) {
                combine(
                    dashConnectionCoordinator.state,
                    dashNavigationCoordinator.state,
                ) { conn, nav ->
                    DashLiveNotificationState(
                        stage = conn.stage,
                        destinationName = nav.destinationName,
                        hasDestination = nav.hasDestination,
                        hasRoute = nav.hasRoute,
                        maneuver = nav.maneuver,
                        nextTurnDistanceM = nav.nextTurnDistanceM,
                        remainingMeters = nav.remainingMeters,
                        routeProgressFraction = nav.routeProgressFraction,
                        etaMinutes = nav.etaMinutes,
                        etaArrival = nav.etaArrival,
                        etaArrivalMs = nav.etaArrivalMs,
                        offRoute = nav.offRoute,
                        recalculating = nav.recalculating,
                        arrived = nav.arrived,
                    )
                }.collect { liveState ->
                    DashKeepAliveService.updateLiveState(appContext, liveState)
                }
            }
        }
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
