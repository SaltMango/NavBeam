package io.github.saltmango.navbeam.core

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.location.Location
import android.net.Uri
import android.net.wifi.WifiManager
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import io.github.saltmango.navbeam.dash.coordinator.DashConnectionCoordinator
import io.github.saltmango.navbeam.dash.coordinator.DashFramePipeline
import io.github.saltmango.navbeam.dash.coordinator.DashHardwareInputBridge
import io.github.saltmango.navbeam.dash.coordinator.DashNavigationCoordinator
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
import io.github.saltmango.navbeam.dash.render.MapRenderer
import io.github.saltmango.navbeam.dash.render.TileCache
import io.github.saltmango.navbeam.dash.render.TileProvider
import io.github.saltmango.navbeam.dash.video.H264FrameStreamer
import io.github.saltmango.navbeam.diagnostics.DiagExporter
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
import io.github.saltmango.navbeam.nav.offline.AndroidOfflineZoneManager
import io.github.saltmango.navbeam.nav.offline.OfflinePoiSearchService
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.OsmBrouterRouter
import io.github.saltmango.navbeam.nav.offline.OsmTileRenderer
import io.github.saltmango.navbeam.nav.routing.GoogleApiKeyVerifier
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouteRouter
import io.github.saltmango.navbeam.nav.voice.VoiceManager
import io.github.saltmango.navbeam.nav.voice.VoiceMode
import io.github.saltmango.navbeam.rides.RideRepository
import io.github.saltmango.navbeam.rides.RideStore
import io.github.saltmango.navbeam.rides.SqliteRideStore
import io.github.saltmango.navbeam.updates.ApkInstaller
import io.github.saltmango.navbeam.updates.GitHubReleaseClient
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
import io.github.saltmango.navbeam.viewmodel.UpdateCandidate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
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

    val offlineZoneStore: OfflineZoneStore by lazy {
        AndroidOfflineZoneManager(
            context = appContext,
            scope = applicationScope,
            dispatchers = appDispatchers,
            timeSource = timeSource,
            appVersion = GitHubReleaseClient.currentVersionName(appContext),
        )
    }

    val offlinePoiSearchService: OfflinePoiSearchService by lazy {
        OfflinePoiSearchService(
            zoneStore = offlineZoneStore,
            dispatchers = appDispatchers,
            biasLocationProvider = {
                locationTracker.lastKnown()?.let { GeoPoint(it.latitude, it.longitude) }
            },
        )
    }

    val osmBrouterRouter: OsmBrouterRouter by lazy {
        OsmBrouterRouter(
            context = appContext,
            zoneStore = offlineZoneStore,
        )
    }

    val osmTileRenderer: OsmTileRenderer by lazy {
        OsmTileRenderer(
            context = appContext,
            zoneStore = offlineZoneStore,
        )
    }

    val placesSearchService: PlacesSearchService by lazy {
        AndroidPlacesSearchService(
            context = appContext,
            dispatchers = appDispatchers,
            offlinePoiSearchService = offlinePoiSearchService,
            modeProvider = { MapsKeyManager.activeMode(appContext) },
        )
    }

    val routeRouter: RouteRouter by lazy {
        RouteRouter(
            activeModeProvider = { MapsKeyManager.activeMode(appContext) },
            apiKeyProvider = { mode -> MapsKeyManager.getKey(appContext, mode) },
            dispatchers = appDispatchers,
            osmFetcher = osmBrouterRouter::route,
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
        TileProvider(
            context = appContext,
            scope = applicationScope,
            dispatchers = appDispatchers,
            timeSource = timeSource,
            cache = tileCache,
            activeModeProvider = { MapsKeyManager.activeMode(appContext) },
            osmTileRenderer = osmTileRenderer::renderTile,
        )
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

    val appUpdatePort: AppUpdatePort by lazy {
        val releaseCache = ConcurrentHashMap<String, GitHubReleaseClient.ReleaseInfo>()
        object : AppUpdatePort {
            override fun fetchLatest(): UpdateCandidate? {
                val info = GitHubReleaseClient.fetchLatest() ?: return null
                releaseCache[info.versionName] = info
                return UpdateCandidate(
                    versionName = info.versionName,
                    title = info.title,
                    notes = info.notes,
                    apkUrl = info.apkUrl,
                    apkSize = info.apkSize,
                    sha256 = info.sha256,
                )
            }

            override fun shouldOffer(candidate: UpdateCandidate): Boolean {
                val info = releaseCache[candidate.versionName] ?: GitHubReleaseClient.ReleaseInfo(
                    versionName = candidate.versionName,
                    title = candidate.title,
                    notes = candidate.notes,
                    apkUrl = candidate.apkUrl,
                    apkSize = candidate.apkSize,
                    sha256 = candidate.sha256,
                )
                return GitHubReleaseClient.shouldOffer(appContext, info)
            }

            override fun download(candidate: UpdateCandidate, onProgress: (Float) -> Unit): File? =
                GitHubReleaseClient.download(appContext, candidate.apkUrl, candidate.sha256, onProgress)

            override fun install(file: File): Boolean =
                ApkInstaller.install(appContext, file)

            override fun openReleasesPage() {
                ApkInstaller.openReleasesPage(appContext)
            }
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
            override fun setAutoConnect(value: Boolean) = SettingsStore.setAutoConnect(appContext, value)
            override fun getScreenOff(): Boolean = SettingsStore.getScreenOff(appContext)
            override fun setScreenOff(value: Boolean) = SettingsStore.setScreenOff(appContext, value)
            override fun getKeepAwake(): Boolean = SettingsStore.getKeepAwake(appContext)
            override fun setKeepAwake(value: Boolean) = SettingsStore.setKeepAwake(appContext, value)
            override fun getJoystickCallAnswerEnabled(): Boolean = SettingsStore.getJoystickCallAnswerEnabled(appContext)
            override fun setJoystickCallAnswerEnabled(value: Boolean) =
                SettingsStore.setJoystickCallAnswerEnabled(appContext, value)
            override fun getUnits(): String = SettingsStore.getUnits(appContext)
            override fun setUnits(value: String) = SettingsStore.setUnits(appContext, value)
            override fun getBikeName(): String = SettingsStore.getBikeName(appContext)
            override fun setBikeName(value: String) = SettingsStore.setBikeName(appContext, value)
            override fun getMapProviderMode(): MapProviderMode = SettingsStore.getMapProviderMode(appContext)
            override fun setMapProviderMode(mode: MapProviderMode) = SettingsStore.setMapProviderMode(appContext, mode)
            override fun getApiKey(mode: MapProviderMode): String = SettingsStore.getApiKey(appContext, mode)
            override fun setApiKey(mode: MapProviderMode, value: String): Boolean =
                SettingsStore.setApiKey(appContext, mode, value)
            override fun applyMapsKey() = MapsKeyManager.applyKey(appContext)
            override fun hasRequiredMapsKey(): Boolean = MapsKeyManager.hasRequiredKey(appContext)
            override fun verifyApiKey(mode: MapProviderMode, key: String): RouteOutcome =
                GoogleApiKeyVerifier.verify(mode, key)
            override fun maskKey(key: String): String = MapsKeyManager.maskKey(key)
            override fun getRouteColor(): String = SettingsStore.getRouteColor(appContext)
            override fun setRouteColor(value: String) = SettingsStore.setRouteColor(appContext, value)
            override fun getCustomRouteColorHex(): String = SettingsStore.getCustomRouteColorHex(appContext)
            override fun setCustomRouteColorHex(value: String) = SettingsStore.setCustomRouteColorHex(appContext, value)
            override fun getRouteLineWidth(): Float = SettingsStore.getRouteLineWidth(appContext)
            override fun setRouteLineWidth(value: Float) = SettingsStore.setRouteLineWidth(appContext, value)
            override val voiceMode: StateFlow<VoiceMode> = voiceManager.mode
            override fun setVoiceMode(mode: VoiceMode) = voiceManager.setMode(mode)
            override fun isMediaAccessGranted(): Boolean = MediaInfoProvider.isAccessGranted(appContext)
            override fun mediaAccessSettingsIntent(): Intent = MediaInfoProvider.accessSettingsIntent()
            override fun appVersionName(): String = GitHubReleaseClient.currentVersionName(appContext)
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
            osmAttributionProvider = { MapsKeyManager.activeMode(appContext) == MapProviderMode.OSM },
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
