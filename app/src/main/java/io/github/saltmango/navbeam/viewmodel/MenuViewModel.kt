package io.github.saltmango.navbeam.viewmodel

import io.github.saltmango.navbeam.core.map.DashStylePreference
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.diagnostics.DiagLogStore
import io.github.saltmango.navbeam.nav.offline.InstalledZone
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.nav.voice.VoiceMode
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.update.GitHubRelease
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MenuUiState(
    val autoConnect: Boolean = true,
    val screenOff: Boolean = true,
    val keepAwake: Boolean = true,
    val joystickCallAnswer: Boolean = false,
    val dashPhoneStatus: Boolean = true,
    val showFuelRangeOnDash: Boolean = false,
    val showGpsSpeedOnDash: Boolean = false,
    val dashCaller: Boolean = false,
    val dashCallCard: Boolean = false,
    val dashJoystick: JoystickBindings = JoystickBindings.DEFAULT,
    val dashActionEcho: Boolean = true,
    val dashStyle: DashStylePreference = DashStylePreference.Auto,
    val osmMapTheme: OsmMapTheme? = null,
    val units: String = "Kilometres",
    val bikeName: String = "My Bike",
    val mapProviderMode: MapProviderMode = MapProviderMode.DIRECTIONS,
    val apiKeys: Map<MapProviderMode, String> = emptyMap(),
    val maskedApiKeys: Map<MapProviderMode, String> = emptyMap(),
    val hasRequiredMapsKey: Boolean = false,
    val apiKeyVerifyingMode: MapProviderMode? = null,
    val apiKeyVerifyError: String? = null,
    val routeColorName: String = "Laser Purple",
    val customRouteColorHex: String = "#FF00FF",
    val routeLineWidth: Float = 8f,
    val routeLineAnimated: Boolean = true,
    val routeOptions: RouteOptions = RouteOptions(),
    val voiceMode: VoiceMode = VoiceMode.TONE,
    val mediaAccessGranted: Boolean = false,
    val showNotificationAccessDisclosure: Boolean = false,
    val diagSummary: DiagLogStore.DiagSummary = DiagLogStore.DiagSummary(0, 0, 0, 0L),
    val exportingDiag: Boolean = false,
    val appVersion: String = "0",
    val downloadedZones: Set<InstalledZone> = emptySet(),
    val autoCheckUpdates: Boolean = true,
    val canInstallUpdates: Boolean = false,
    val showUpdateDialog: Boolean = false,
    val showInstallPermissionDisclosure: Boolean = false,
    val showPermissionsDialog: Boolean = false,
) {
    val directionsApiKey get() = apiKeys[MapProviderMode.DIRECTIONS].orEmpty()
    val routesApiKey get() = apiKeys[MapProviderMode.ROUTES].orEmpty()
    val activeApiKey get() = apiKeys[mapProviderMode].orEmpty()
}

sealed interface MenuEvent {
    data class ShowToast(val message: String) : MenuEvent
    data class LaunchIntent(val intent: Intent, val fallbackToast: String? = null) : MenuEvent
    data class RequestInstallPermission(
        val primaryIntent: Intent,
        val fallbackIntent: Intent,
    ) : MenuEvent
}

interface MenuSettingsPort {
    fun getAutoConnect(): Boolean
    fun setAutoConnect(value: Boolean)
    fun getScreenOff(): Boolean
    fun setScreenOff(value: Boolean)
    fun getKeepAwake(): Boolean
    fun setKeepAwake(value: Boolean)
    fun getJoystickCallAnswerEnabled(): Boolean
    fun setJoystickCallAnswerEnabled(value: Boolean)
    fun getDashPhoneStatusEnabled(): Boolean
    fun setDashPhoneStatusEnabled(value: Boolean)
    fun getShowFuelRangeOnDash(): Boolean = false
    fun setShowFuelRangeOnDash(value: Boolean) {}
    fun getShowGpsSpeedOnDash(): Boolean = false
    fun setShowGpsSpeedOnDash(value: Boolean) {}
    fun getDashCallerEnabled(): Boolean
    fun setDashCallerEnabled(value: Boolean)
    fun getDashCallCardEnabled(): Boolean
    fun setDashCallCardEnabled(value: Boolean)
    fun getDashJoystickBindings(): String = ""
    fun setDashJoystickBindings(value: String) {}
    fun getDashActionEchoEnabled(): Boolean = true
    fun setDashActionEchoEnabled(value: Boolean) {}
    fun getDashStyle(): DashStylePreference
    fun setDashStyle(value: DashStylePreference)
    fun getOsmMapTheme(): OsmMapTheme? = null
    fun setOsmMapTheme(value: OsmMapTheme?) {}
    fun getUnits(): String
    fun setUnits(value: String)
    fun getBikeName(): String
    fun setBikeName(value: String)
    fun getMapProviderMode(): MapProviderMode
    fun setMapProviderMode(mode: MapProviderMode)
    fun getApiKey(mode: MapProviderMode): String
    fun setApiKey(mode: MapProviderMode, value: String): Boolean
    fun applyMapsKey()
    fun hasRequiredMapsKey(): Boolean
    fun requiresApiKey(mode: MapProviderMode): Boolean
    suspend fun verifyApiKey(mode: MapProviderMode, key: String): RouteOutcome
    fun maskKey(key: String): String
    fun getRouteColor(): String
    fun setRouteColor(value: String)
    fun getCustomRouteColorHex(): String
    fun setCustomRouteColorHex(value: String)
    fun getRouteLineWidth(): Float
    fun setRouteLineWidth(value: Float)
    fun isRouteLineAnimated(): Boolean = true
    fun setRouteLineAnimated(value: Boolean) {}
    fun getRouteOptions(): RouteOptions = RouteOptions()
    fun setRouteOptions(options: RouteOptions) {}
    val voiceMode: StateFlow<VoiceMode>
    fun setVoiceMode(mode: VoiceMode)
    fun isMediaAccessGranted(): Boolean
    fun mediaAccessSettingsIntent(): Intent
    fun appVersionName(): String
}

interface MenuDiagnosticsPort {
    fun summary(): DiagLogStore.DiagSummary
    fun prepareGitHubIssue(): Pair<String, String?>
    fun openGitHubIssue(url: String): Boolean
    fun shareZipIntent(): Intent?
    fun clearLogs(): Int
}

/**
 * Owns rider preferences, map provider/API key state, voice guidance mode, route appearance,
 * media notification access, and diagnostics export actions across Menu, Home, Route, and Dash.
 */
class MenuViewModel(
    private val settings: MenuSettingsPort,
    private val diagnostics: MenuDiagnosticsPort,
    val activeProfile: StateFlow<DashProfile>,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val downloadedZonesFlow: StateFlow<Set<InstalledZone>> = MutableStateFlow(emptySet()),
    private val updatePort: AppUpdatePort = NoOpAppUpdatePort,
) : ViewModel() {

    val updateState: StateFlow<AppUpdateState> = updatePort.state

    private val _uiState = MutableStateFlow(readInitialState())
    val uiState: StateFlow<MenuUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<MenuEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<MenuEvent> = _events.asSharedFlow()

    private var pendingInstallApkPath: String? = null
    private var pendingAutoInstallTag: String? = null

    init {
        viewModelScope.launch(dispatchers.main) {
            settings.voiceMode.collect { vm ->
                _uiState.update { it.copy(voiceMode = vm) }
            }
        }
        viewModelScope.launch(dispatchers.main) {
            downloadedZonesFlow.collect { zones ->
                _uiState.update { it.copy(downloadedZones = zones) }
            }
        }
        viewModelScope.launch(dispatchers.main) {
            updatePort.state.collect { state ->
                when (state) {
                    is AppUpdateState.ReadyToInstall -> {
                        if (pendingAutoInstallTag == state.release.tagName) {
                            pendingAutoInstallTag = null
                            installUpdate(state.apkPath)
                        }
                    }
                    is AppUpdateState.Installing,
                    is AppUpdateState.UpToDate,
                    is AppUpdateState.Idle,
                    is AppUpdateState.Error,
                    -> {
                        pendingAutoInstallTag = null
                    }
                    is AppUpdateState.Available -> {
                        if (pendingAutoInstallTag == state.release.tagName) {
                            pendingAutoInstallTag = null
                        }
                    }
                    is AppUpdateState.Checking,
                    is AppUpdateState.Downloading,
                    -> Unit
                }
            }
        }
    }

    private fun readApiKeys(): Map<MapProviderMode, String> =
        MapProviderMode.entries.filter(settings::requiresApiKey).associateWith(settings::getApiKey)

    private fun readInitialState(): MenuUiState {
        val keys = readApiKeys()
        return MenuUiState(
            autoConnect = settings.getAutoConnect(),
            screenOff = settings.getScreenOff(),
            keepAwake = settings.getKeepAwake(),
            joystickCallAnswer = settings.getJoystickCallAnswerEnabled(),
            dashPhoneStatus = settings.getDashPhoneStatusEnabled(),
            showFuelRangeOnDash = settings.getShowFuelRangeOnDash(),
            showGpsSpeedOnDash = settings.getShowGpsSpeedOnDash(),
            dashCaller = settings.getDashCallerEnabled(),
            dashCallCard = settings.getDashCallCardEnabled(),
            dashJoystick = JoystickBindings.decode(settings.getDashJoystickBindings()),
            dashActionEcho = settings.getDashActionEchoEnabled(),
            dashStyle = settings.getDashStyle(),
            osmMapTheme = settings.getOsmMapTheme(),
            units = settings.getUnits(),
            bikeName = settings.getBikeName().ifBlank { "My Bike" },
            mapProviderMode = settings.getMapProviderMode(),
            apiKeys = keys,
            maskedApiKeys = keys.mapValues { (_, key) -> settings.maskKey(key) },
            hasRequiredMapsKey = settings.hasRequiredMapsKey(),
            routeColorName = settings.getRouteColor(),
            customRouteColorHex = settings.getCustomRouteColorHex(),
            routeLineWidth = settings.getRouteLineWidth(),
            routeLineAnimated = settings.isRouteLineAnimated(),
            routeOptions = settings.getRouteOptions(),
            voiceMode = settings.voiceMode.value,
            mediaAccessGranted = settings.isMediaAccessGranted(),
            appVersion = settings.appVersionName(),
            downloadedZones = downloadedZonesFlow.value,
            autoCheckUpdates = updatePort.getAutoCheckUpdates(),
            canInstallUpdates = updatePort.canInstallPackages(),
        )
    }

    fun refreshState() {
        val keys = readApiKeys()
        _uiState.update { current ->
            current.copy(
                autoConnect = settings.getAutoConnect(),
                screenOff = settings.getScreenOff(),
                keepAwake = settings.getKeepAwake(),
                joystickCallAnswer = settings.getJoystickCallAnswerEnabled(),
                dashPhoneStatus = settings.getDashPhoneStatusEnabled(),
                showFuelRangeOnDash = settings.getShowFuelRangeOnDash(),
                showGpsSpeedOnDash = settings.getShowGpsSpeedOnDash(),
                dashCaller = settings.getDashCallerEnabled(),
                dashCallCard = settings.getDashCallCardEnabled(),
                dashJoystick = JoystickBindings.decode(settings.getDashJoystickBindings()),
                dashActionEcho = settings.getDashActionEchoEnabled(),
                dashStyle = settings.getDashStyle(),
                osmMapTheme = settings.getOsmMapTheme(),
                units = settings.getUnits(),
                bikeName = settings.getBikeName().ifBlank { "My Bike" },
                mapProviderMode = settings.getMapProviderMode(),
                apiKeys = keys,
                maskedApiKeys = keys.mapValues { (_, key) -> settings.maskKey(key) },
                hasRequiredMapsKey = settings.hasRequiredMapsKey(),
                routeColorName = settings.getRouteColor(),
                customRouteColorHex = settings.getCustomRouteColorHex(),
                routeLineWidth = settings.getRouteLineWidth(),
                routeLineAnimated = settings.isRouteLineAnimated(),
                routeOptions = settings.getRouteOptions(),
                voiceMode = settings.voiceMode.value,
                mediaAccessGranted = settings.isMediaAccessGranted(),
                autoCheckUpdates = updatePort.getAutoCheckUpdates(),
                canInstallUpdates = updatePort.canInstallPackages(),
            )
        }
        refreshDiagSummary()
    }

    fun refreshDiagSummary() {
        viewModelScope.launch {
            val summary = withContext(dispatchers.io) { diagnostics.summary() }
            _uiState.update { it.copy(diagSummary = summary) }
        }
    }

    fun setDashStyle(value: DashStylePreference) {
        settings.setDashStyle(value)
        settings.setOsmMapTheme(null)
        _uiState.update { it.copy(dashStyle = value, osmMapTheme = null) }
    }

    fun setOsmMapTheme(value: OsmMapTheme) {
        settings.setOsmMapTheme(value)
        _uiState.update { it.copy(osmMapTheme = value) }
    }

    fun setAutoConnect(enabled: Boolean) {
        settings.setAutoConnect(enabled)
        _uiState.update { it.copy(autoConnect = enabled) }
    }

    fun setScreenOff(enabled: Boolean) {
        settings.setScreenOff(enabled)
        _uiState.update { it.copy(screenOff = enabled) }
    }

    fun setKeepAwake(enabled: Boolean) {
        settings.setKeepAwake(enabled)
        _uiState.update { it.copy(keepAwake = enabled) }
    }

    fun setJoystickCallAnswer(enabled: Boolean) {
        settings.setJoystickCallAnswerEnabled(enabled)
        _uiState.update { it.copy(joystickCallAnswer = enabled) }
    }

    fun setDashPhoneStatus(enabled: Boolean) {
        settings.setDashPhoneStatusEnabled(enabled)
        _uiState.update { it.copy(dashPhoneStatus = enabled) }
    }

    fun setShowFuelRangeOnDash(enabled: Boolean) {
        settings.setShowFuelRangeOnDash(enabled)
        _uiState.update { it.copy(showFuelRangeOnDash = enabled) }
    }

    fun setShowGpsSpeedOnDash(enabled: Boolean) {
        settings.setShowGpsSpeedOnDash(enabled)
        _uiState.update { it.copy(showGpsSpeedOnDash = enabled) }
    }

    fun setDashCaller(enabled: Boolean) {
        settings.setDashCallerEnabled(enabled)
        _uiState.update { it.copy(dashCaller = enabled) }
    }

    fun setDashCallCard(enabled: Boolean) {
        settings.setDashCallCardEnabled(enabled)
        _uiState.update { it.copy(dashCallCard = enabled) }
    }

    fun setDashJoystickBinding(slot: JoystickBindings.Slot, action: JoystickBindings.Action) {
        val updated = _uiState.value.dashJoystick.with(slot, action)
        settings.setDashJoystickBindings(updated.encode())
        _uiState.update { it.copy(dashJoystick = updated) }
    }

    fun resetDashJoystickBindings() {
        settings.setDashJoystickBindings("")
        _uiState.update { it.copy(dashJoystick = JoystickBindings.DEFAULT) }
    }

    fun setDashActionEcho(enabled: Boolean) {
        settings.setDashActionEchoEnabled(enabled)
        _uiState.update { it.copy(dashActionEcho = enabled) }
    }

    fun setUnits(units: String) {
        settings.setUnits(units)
        _uiState.update { it.copy(units = units) }
    }

    fun setBikeName(rawName: String) {
        val trimmed = rawName.trim().ifBlank { "My Bike" }
        settings.setBikeName(trimmed)
        _uiState.update { it.copy(bikeName = trimmed) }
    }

    fun setMapProviderMode(mode: MapProviderMode) {
        settings.setMapProviderMode(mode)
        settings.applyMapsKey()
        _uiState.update {
            it.copy(
                mapProviderMode = mode,
                hasRequiredMapsKey = settings.hasRequiredMapsKey(),
            )
        }
    }

    fun saveApiKey(mode: MapProviderMode, rawKey: String, alsoSelectMode: Boolean = false): Boolean {
        val trimmed = rawKey.trim()
        val requiresKey = settings.requiresApiKey(mode)
        val persisted = if (requiresKey) {
            settings.setApiKey(mode, trimmed)
        } else {
            true
        }
        // Publish the selected system after its key is available to route and search observers.
        if (alsoSelectMode) {
            settings.setMapProviderMode(mode)
        }
        settings.applyMapsKey()
        val effectiveKey = if (persisted) trimmed else settings.getApiKey(mode)
        val masked = settings.maskKey(effectiveKey)
        _uiState.update { current ->
            current.copy(
                mapProviderMode = if (alsoSelectMode) mode else current.mapProviderMode,
                apiKeys = if (requiresKey) current.apiKeys + (mode to effectiveKey) else current.apiKeys,
                maskedApiKeys = if (requiresKey) current.maskedApiKeys + (mode to masked) else current.maskedApiKeys,
                hasRequiredMapsKey = settings.hasRequiredMapsKey(),
            )
        }
        if (!persisted) {
            _events.tryEmit(MenuEvent.ShowToast("Failed to save ${mode.displayName} key securely."))
        }
        return persisted
    }

    fun clearApiKeyVerifyError() {
        if (_uiState.value.apiKeyVerifyError != null) {
            _uiState.update { it.copy(apiKeyVerifyError = null) }
        }
    }

    fun verifyAndSaveApiKey(
        mode: MapProviderMode,
        rawKey: String,
        onVerified: () -> Unit = {},
    ) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            _uiState.update {
                it.copy(
                    apiKeyVerifyingMode = null,
                    apiKeyVerifyError = "Please enter a ${mode.displayName} key.",
                )
            }
            return
        }
        if (_uiState.value.apiKeyVerifyingMode != null) return

        _uiState.update {
            it.copy(
                apiKeyVerifyingMode = mode,
                apiKeyVerifyError = null,
            )
        }

        viewModelScope.launch(dispatchers.main) {
            val outcome = settings.verifyApiKey(mode, trimmed)
            when (outcome) {
                is RouteOutcome.Success -> {
                    val saved = saveApiKey(mode, trimmed, alsoSelectMode = true)
                    if (saved) {
                        _uiState.update {
                            it.copy(
                                apiKeyVerifyingMode = null,
                                apiKeyVerifyError = null,
                            )
                        }
                        _events.tryEmit(MenuEvent.ShowToast("${mode.displayName} key verified and saved"))
                        onVerified()
                    } else {
                        _uiState.update {
                            it.copy(
                                apiKeyVerifyingMode = null,
                                apiKeyVerifyError = "Key verified, but failed to save securely. Try again.",
                            )
                        }
                    }
                }
                is RouteOutcome.Failure -> {
                    _uiState.update {
                        it.copy(
                            apiKeyVerifyingMode = null,
                            apiKeyVerifyError = outcome.message.ifBlank {
                                "API key verification failed."
                            },
                        )
                    }
                }
            }
        }
    }

    fun setRouteColor(name: String) {
        settings.setRouteColor(name)
        _uiState.update { it.copy(routeColorName = name) }
    }

    fun setCustomRouteColor(hex: String) {
        settings.setCustomRouteColorHex(hex)
        settings.setRouteColor("Custom")
        _uiState.update {
            it.copy(
                customRouteColorHex = hex,
                routeColorName = "Custom",
            )
        }
    }

    fun setRouteLineWidth(width: Float) {
        settings.setRouteLineWidth(width)
        _uiState.update { it.copy(routeLineWidth = width) }
    }

    fun setRouteLineAnimated(animated: Boolean) {
        settings.setRouteLineAnimated(animated)
        _uiState.update { it.copy(routeLineAnimated = animated) }
    }

    fun setAvoidTolls(avoid: Boolean) = updateRouteOptions { it.copy(avoidTolls = avoid) }

    fun setAvoidHighways(avoid: Boolean) = updateRouteOptions { it.copy(avoidHighways = avoid) }

    fun setAvoidFerries(avoid: Boolean) = updateRouteOptions { it.copy(avoidFerries = avoid) }

    fun setTravelMode(mode: RouteTravelMode) = updateRouteOptions { it.copy(travelMode = mode) }

    private fun updateRouteOptions(transform: (RouteOptions) -> RouteOptions) {
        val updated = transform(_uiState.value.routeOptions)
        if (updated == _uiState.value.routeOptions) return
        settings.setRouteOptions(updated)
        _uiState.update { it.copy(routeOptions = updated) }
    }

    fun setVoiceMode(mode: VoiceMode) {
        settings.setVoiceMode(mode)
        _uiState.update { it.copy(voiceMode = mode) }
    }

    fun cycleVoiceMode() {
        val next = when (_uiState.value.voiceMode) {
            VoiceMode.OFF -> VoiceMode.TONE
            VoiceMode.TONE -> VoiceMode.FULL
            VoiceMode.FULL -> VoiceMode.OFF
        }
        setVoiceMode(next)
    }

    fun requestNotificationAccessSettings() {
        _uiState.update { it.copy(showNotificationAccessDisclosure = true) }
    }

    fun dismissNotificationAccessDisclosure() {
        _uiState.update { it.copy(showNotificationAccessDisclosure = false) }
    }

    fun confirmNotificationAccessSettings() {
        _uiState.update { it.copy(showNotificationAccessDisclosure = false) }
        _events.tryEmit(
            MenuEvent.LaunchIntent(
                intent = settings.mediaAccessSettingsIntent(),
                fallbackToast = "Unable to open Notification access settings",
            )
        )
    }

    fun openPermissionsDialog() {
        _uiState.update { it.copy(showPermissionsDialog = true) }
    }

    fun dismissPermissionsDialog() {
        _uiState.update { it.copy(showPermissionsDialog = false) }
    }

    fun reportDiagnosticsOnGitHub() {
        if (_uiState.value.exportingDiag) return
        _uiState.update { it.copy(exportingDiag = true) }
        viewModelScope.launch {
            val (uri, savedPath) = withContext(dispatchers.io) {
                diagnostics.prepareGitHubIssue()
            }
            _uiState.update { it.copy(exportingDiag = false) }
            if (!savedPath.isNullOrBlank()) {
                _events.tryEmit(MenuEvent.ShowToast("Saved zip to $savedPath"))
            }
            if (!diagnostics.openGitHubIssue(uri)) {
                _events.tryEmit(MenuEvent.ShowToast("No browser app available"))
            }
        }
    }

    fun shareDiagnosticsZip() {
        if (_uiState.value.exportingDiag) return
        _uiState.update { it.copy(exportingDiag = true) }
        viewModelScope.launch {
            val intent = withContext(dispatchers.io) { diagnostics.shareZipIntent() }
            _uiState.update { it.copy(exportingDiag = false) }
            if (intent == null) {
                _events.tryEmit(MenuEvent.ShowToast("Failed to bundle diagnostics"))
            } else {
                _events.tryEmit(
                    MenuEvent.LaunchIntent(
                        intent = intent,
                        fallbackToast = "No app available to share diagnostics",
                    )
                )
            }
        }
    }

    fun clearDiagLogs() {
        if (_uiState.value.diagSummary.fileCount == 0) return
        viewModelScope.launch {
            withContext(dispatchers.io) { diagnostics.clearLogs() }
            val summary = withContext(dispatchers.io) { diagnostics.summary() }
            _uiState.update { it.copy(diagSummary = summary) }
            _events.tryEmit(MenuEvent.ShowToast("Diagnostic logs cleared"))
        }
    }

    fun openUpdateDialog() {
        _uiState.update {
            it.copy(
                showUpdateDialog = true,
                canInstallUpdates = updatePort.canInstallPackages(),
            )
        }
        val current = updatePort.state.value
        if (current is AppUpdateState.Idle ||
            current is AppUpdateState.UpToDate ||
            current is AppUpdateState.Error
        ) {
            updatePort.checkForUpdates()
        }
    }

    fun dismissUpdateDialog() {
        pendingAutoInstallTag = null
        pendingInstallApkPath = null
        _uiState.update { it.copy(showUpdateDialog = false) }
        updatePort.dismissError()
    }

    fun checkForUpdates() {
        updatePort.checkForUpdates()
    }

    fun downloadUpdate(release: GitHubRelease) {
        val current = updatePort.state.value
        if (current is AppUpdateState.ReadyToInstall && current.release.tagName == release.tagName) {
            installUpdate(current.apkPath)
            return
        }
        pendingAutoInstallTag = release.tagName
        updatePort.downloadUpdate(release)
    }

    fun cancelUpdateDownload() {
        pendingAutoInstallTag = null
        updatePort.cancelDownload()
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        updatePort.setAutoCheckUpdates(enabled)
        _uiState.update { it.copy(autoCheckUpdates = enabled) }
        if (enabled && !updatePort.canInstallPackages()) {
            _uiState.update { it.copy(showInstallPermissionDisclosure = true) }
        }
    }

    fun requestInstallPermissionSettings() {
        _uiState.update {
            it.copy(
                canInstallUpdates = updatePort.canInstallPackages(),
                showInstallPermissionDisclosure = true,
            )
        }
    }

    fun dismissInstallPermissionDisclosure() {
        _uiState.update { it.copy(showInstallPermissionDisclosure = false) }
    }

    fun confirmInstallPermissionSettings() {
        _uiState.update { it.copy(showInstallPermissionDisclosure = false) }
        emitRequestInstallPermission()
    }

    fun requestInstallPermissionFromUpdateDialog() {
        emitRequestInstallPermission()
    }

    fun onInstallPermissionResult() {
        val canInstall = updatePort.canInstallPackages()
        _uiState.update { it.copy(canInstallUpdates = canInstall) }
        val pendingPath = pendingInstallApkPath
        pendingInstallApkPath = null
        if (canInstall && pendingPath != null) {
            if (!updatePort.launchInstall(pendingPath)) {
                _events.tryEmit(MenuEvent.ShowToast("Unable to open Android package installer"))
            }
        }
    }

    private fun emitRequestInstallPermission() {
        _events.tryEmit(
            MenuEvent.RequestInstallPermission(
                primaryIntent = updatePort.installPermissionSettingsIntent(forActivityResult = true),
                fallbackIntent = updatePort.fallbackInstallPermissionSettingsIntent(forActivityResult = true),
            )
        )
    }

    fun installUpdate(apkPath: String) {
        val canInstall = updatePort.canInstallPackages()
        _uiState.update { it.copy(canInstallUpdates = canInstall) }
        if (!canInstall) {
            pendingInstallApkPath = apkPath
            emitRequestInstallPermission()
            return
        }
        pendingInstallApkPath = null
        if (!updatePort.launchInstall(apkPath)) {
            _events.tryEmit(MenuEvent.ShowToast("Unable to open Android package installer"))
        }
    }

    fun openUpdateReleasePage(url: String) {
        if (!updatePort.openReleaseUrl(url)) {
            _events.tryEmit(MenuEvent.ShowToast("No browser app available"))
        }
    }
}
