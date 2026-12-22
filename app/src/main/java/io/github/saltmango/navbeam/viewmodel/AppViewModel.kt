package io.github.saltmango.navbeam.viewmodel

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.ImportedProfilePayload
import io.github.saltmango.navbeam.dash.profile.ProfileUrlImporter
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.update.GitHubRelease
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

enum class ConnectionState { Connected, Searching, Offline }
enum class ThemeMode { Light, Dark, System }

sealed interface AppEvent {
    data class ShowToast(val message: String) : AppEvent
    data class RequestInstallPermission(
        val primaryIntent: Intent,
        val fallbackIntent: Intent,
    ) : AppEvent
}

sealed interface IncomingProfileImportState {
    data object Idle : IncomingProfileImportState
    data class Loading(val sourceLabel: String) : IncomingProfileImportState
    data class UrlPrompt(val normalizedUrl: String, val targetHost: String) : IncomingProfileImportState
    data class Ready(val profile: DashProfile, val sourceLabel: String) : IncomingProfileImportState
    data class Error(val message: String, val sourceLabel: String) : IncomingProfileImportState
}

data class CrashReportUiState(
    val id: String,
    val summary: String,
    val isBusy: Boolean = false,
)

interface AppPreferencesPort {
    fun isOnboarded(): Boolean
    fun setOnboarded(value: Boolean)
    fun isProfileSkipped(): Boolean
    fun setProfileSkipped(value: Boolean)
    fun getTheme(): String
    fun setTheme(value: String)
    fun isNonLocationPermissionsPromptShown(): Boolean = false
    fun setNonLocationPermissionsPromptShown(value: Boolean) {}
}

interface AppProfileImportPort {
    fun uriDisplayLabel(uri: Uri): String
    suspend fun importFromUri(uri: Uri): Result<ImportedProfilePayload>
    fun validateAndNormalizeUrl(rawUrl: String): Result<URL>
}

interface AppCrashReportPort {
    fun findPendingCrash(): CrashReportUiState?
    fun markCrashPrompted(crashId: String)
    fun prepareGitHubIssueUrl(crashId: String): String?
    fun prepareShareZipIntent(crashId: String): Intent?
    fun openGitHubIssue(url: String): Boolean
    fun launchIntent(intent: Intent): Boolean
}

interface AppSystemPort {
    fun isIgnoringBatteryOptimizations(): Boolean
    fun shouldPromptBatteryExemption(): Boolean
    fun markBatteryExemptionAsked()
    fun isBatteryOptimizationModalNeverShow(): Boolean
    fun setBatteryOptimizationModalNeverShow(value: Boolean)
    fun batteryExemptionIntent(): Intent
    fun appSettingsIntent(): Intent
    fun isWifiEnabled(): Boolean
    fun wifiPanelIntent(): Intent
    fun areLocationProvidersEnabled(): Boolean
    fun requestCurrentLocation(onLocation: (Double, Double) -> Unit)
    fun logScreen(route: String)
    fun openExternalUrl(url: String): Boolean
}

/**
 * Root application ViewModel owning startup/onboarding state, theme mode, active profile stream,
 * incoming profile imports, crash reporting, and system readiness helpers.
 */
class AppViewModel(
    private val preferences: AppPreferencesPort,
    private val importPort: AppProfileImportPort,
    private val crashPort: AppCrashReportPort,
    private val systemPort: AppSystemPort,
    val activeProfile: StateFlow<DashProfile>,
    private val hasProfileProvider: () -> Boolean = { activeProfile.value.id.isNotBlank() },
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val updatePort: AppUpdatePort = NoOpAppUpdatePort,
) : ViewModel() {

    val updateState: StateFlow<AppUpdateState> = updatePort.state

    private val _showStartupUpdatePrompt = MutableStateFlow(false)
    val showStartupUpdatePrompt: StateFlow<Boolean> = _showStartupUpdatePrompt.asStateFlow()

    private val _conn = MutableStateFlow(ConnectionState.Connected)
    val conn: StateFlow<ConnectionState> = _conn.asStateFlow()

    private val _themeMode = MutableStateFlow(
        runCatching { ThemeMode.valueOf(preferences.getTheme()) }.getOrDefault(ThemeMode.System)
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _incomingProfileImport = MutableStateFlow<IncomingProfileImportState>(IncomingProfileImportState.Idle)
    val incomingProfileImport: StateFlow<IncomingProfileImportState> = _incomingProfileImport.asStateFlow()

    private val _pendingCrashReport = MutableStateFlow<CrashReportUiState?>(null)
    val pendingCrashReport: StateFlow<CrashReportUiState?> = _pendingCrashReport.asStateFlow()

    private val _batteryOptimizationIgnored = MutableStateFlow(systemPort.isIgnoringBatteryOptimizations())
    val batteryOptimizationIgnored: StateFlow<Boolean> = _batteryOptimizationIgnored.asStateFlow()

    private val _showBatteryOptimizationModal = MutableStateFlow(false)
    val showBatteryOptimizationModal: StateFlow<Boolean> = _showBatteryOptimizationModal.asStateFlow()

    private val _showFirstTimePermissionsModal = MutableStateFlow(false)
    val showFirstTimePermissionsModal: StateFlow<Boolean> = _showFirstTimePermissionsModal.asStateFlow()

    private val _events = MutableSharedFlow<AppEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<AppEvent> = _events.asSharedFlow()

    private var crashCheckRan = false
    private var batteryModalCheckRan = false
    private var firstTimePermissionsCheckRan = false
    private var startupUpdateCheckRan = false
    private var pendingStartupInstallApkPath: String? = null
    private var pendingAutoInstallTag: String? = null

    init {
        viewModelScope.launch(dispatchers.main) {
            updatePort.state.collect { state ->
                when (state) {
                    is AppUpdateState.ReadyToInstall -> {
                        if (pendingAutoInstallTag == state.release.tagName) {
                            pendingAutoInstallTag = null
                            installStartupUpdate(state.apkPath)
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

    fun setConn(state: ConnectionState) {
        _conn.value = state
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        preferences.setTheme(mode.name)
    }

    fun isOnboarded(): Boolean = preferences.isOnboarded()

    fun resolveStartDestination(
        loginRoute: String,
        profileSetupRoute: String,
        homeRoute: String,
    ): String = when {
        !preferences.isOnboarded() -> loginRoute
        !hasProfileProvider() && !preferences.isProfileSkipped() -> profileSetupRoute
        else -> homeRoute
    }

    /**
     * Skips onboarding profile setup when a profile (e.g. the seeded default) is already loaded.
     */
    fun continueFromLogin(
        profileSetupRoute: String,
        homeRoute: String,
    ): String = if (hasProfileProvider()) {
        completeOnboarding()
        homeRoute
    } else {
        profileSetupRoute
    }

    fun completeOnboarding() {
        preferences.setOnboarded(true)
        preferences.setProfileSkipped(false)
    }

    fun skipProfileSetup() {
        preferences.setOnboarded(true)
        preferences.setProfileSkipped(true)
    }

    fun logScreen(route: String) {
        systemPort.logScreen(route)
    }

    fun importProfileFromUri(uri: Uri) {
        val label = importPort.uriDisplayLabel(uri)
        _incomingProfileImport.value = IncomingProfileImportState.Loading(label)
        viewModelScope.launch {
            val outcome = withContext(dispatchers.networking) {
                importPort.importFromUri(uri)
            }
            _incomingProfileImport.value = outcome.fold(
                onSuccess = { payload ->
                    IncomingProfileImportState.Ready(
                        profile = payload.profile,
                        sourceLabel = payload.sourceLabel,
                    )
                },
                onFailure = { err ->
                    IncomingProfileImportState.Error(
                        message = err.message ?: "Unable to read the selected profile file.",
                        sourceLabel = label,
                    )
                },
            )
        }
    }

    /**
     * Validates an incoming deep-link URL offline without making any network request, then prompts
     * the user inside ProfileSetupScreen so they must explicitly confirm before downloading.
     */
    fun prepareProfileUrlImport(rawUrl: String) {
        val label = rawUrl.trim().take(120).ifBlank { "Profile URL" }
        _incomingProfileImport.value = importPort.validateAndNormalizeUrl(rawUrl).fold(
            onSuccess = { url ->
                IncomingProfileImportState.UrlPrompt(
                    normalizedUrl = url.toString(),
                    targetHost = url.host,
                )
            },
            onFailure = { err ->
                IncomingProfileImportState.Error(
                    message = err.message ?: ProfileUrlImporter.validateAndNormalizeUrl(rawUrl).exceptionOrNull()?.message ?: "Invalid profile URL.",
                    sourceLabel = label,
                )
            },
        )
    }

    fun clearIncomingProfileImport() {
        _incomingProfileImport.value = IncomingProfileImportState.Idle
    }

    fun checkPendingCrashReport() {
        if (crashCheckRan || _pendingCrashReport.value != null) return
        crashCheckRan = true
        viewModelScope.launch {
            val found = withContext(dispatchers.io) { crashPort.findPendingCrash() }
            _pendingCrashReport.value = found
        }
    }

    fun reportCrashOnGitHub() {
        val current = _pendingCrashReport.value ?: return
        if (current.isBusy) return
        _pendingCrashReport.value = current.copy(isBusy = true)
        viewModelScope.launch {
            val url = withContext(dispatchers.io) {
                crashPort.prepareGitHubIssueUrl(current.id)
            }
            crashPort.markCrashPrompted(current.id)
            if (url != null) {
                crashPort.openGitHubIssue(url)
            }
            _pendingCrashReport.value = null
        }
    }

    fun shareCrashZip() {
        val current = _pendingCrashReport.value ?: return
        if (current.isBusy) return
        _pendingCrashReport.value = current.copy(isBusy = true)
        viewModelScope.launch {
            val intent = withContext(dispatchers.io) {
                crashPort.prepareShareZipIntent(current.id)
            }
            crashPort.markCrashPrompted(current.id)
            if (intent != null) {
                crashPort.launchIntent(intent)
            }
            _pendingCrashReport.value = null
        }
    }

    fun dismissCrashReport() {
        val current = _pendingCrashReport.value ?: return
        if (current.isBusy) return
        crashPort.markCrashPrompted(current.id)
        _pendingCrashReport.value = null
    }

    fun refreshSystemReadiness() {
        val wasIgnoring = _batteryOptimizationIgnored.value
        val ignoring = systemPort.isIgnoringBatteryOptimizations()
        _batteryOptimizationIgnored.value = ignoring
        if (ignoring) {
            _showBatteryOptimizationModal.value = false
            if (!wasIgnoring) {
                _events.tryEmit(AppEvent.ShowToast("Background running enabled"))
            }
        }
    }

    fun checkBatteryOptimizationModal() {
        if (batteryModalCheckRan) return
        batteryModalCheckRan = true
        val ignoring = systemPort.isIgnoringBatteryOptimizations()
        _batteryOptimizationIgnored.value = ignoring
        if (!ignoring && !systemPort.isBatteryOptimizationModalNeverShow()) {
            _showBatteryOptimizationModal.value = true
        }
    }

    fun dismissBatteryOptimizationModal() {
        _showBatteryOptimizationModal.value = false
    }

    fun neverShowBatteryOptimizationModal() {
        systemPort.setBatteryOptimizationModalNeverShow(true)
        _showBatteryOptimizationModal.value = false
    }

    fun checkFirstTimePermissionsModal(): Boolean {
        if (firstTimePermissionsCheckRan) return _showFirstTimePermissionsModal.value
        firstTimePermissionsCheckRan = true
        if (!preferences.isNonLocationPermissionsPromptShown()) {
            _showFirstTimePermissionsModal.value = true
            return true
        }
        return false
    }

    fun dismissFirstTimePermissionsModal() {
        preferences.setNonLocationPermissionsPromptShown(true)
        _showFirstTimePermissionsModal.value = false
    }

    fun consumeBatteryExemptionPromptIfNeeded(): Intent? {
        if (!systemPort.shouldPromptBatteryExemption()) return null
        systemPort.markBatteryExemptionAsked()
        return systemPort.batteryExemptionIntent()
    }

    fun batteryExemptionIntent(): Intent = systemPort.batteryExemptionIntent()
    fun appSettingsIntent(): Intent = systemPort.appSettingsIntent()
    fun wifiPanelIntent(): Intent = systemPort.wifiPanelIntent()
    fun isWifiEnabled(): Boolean = systemPort.isWifiEnabled()
    fun areLocationProvidersEnabled(): Boolean = systemPort.areLocationProvidersEnabled()
    fun requestCurrentLocation(onLocation: (Double, Double) -> Unit) =
        systemPort.requestCurrentLocation(onLocation)

    fun openExternalUrl(url: String): Boolean = systemPort.openExternalUrl(url)

    fun checkUpdatesOnLaunchIfEnabled() {
        if (startupUpdateCheckRan) return
        startupUpdateCheckRan = true
        if (!updatePort.getAutoCheckUpdates()) return
        viewModelScope.launch {
            updatePort.checkForUpdates()
            val settled = updatePort.state.first {
                it !is AppUpdateState.Idle && it !is AppUpdateState.Checking
            }
            val releaseTag = when (settled) {
                is AppUpdateState.Available -> settled.release.tagName
                is AppUpdateState.ReadyToInstall -> settled.release.tagName
                else -> null
            }
            if (releaseTag != null && releaseTag != updatePort.getSkippedUpdateTag()) {
                _showStartupUpdatePrompt.value = true
            }
        }
    }

    fun retryStartupUpdateCheck() {
        updatePort.checkForUpdates()
    }

    fun dismissStartupUpdatePrompt() {
        pendingAutoInstallTag = null
        pendingStartupInstallApkPath = null
        _showStartupUpdatePrompt.value = false
        updatePort.dismissError()
    }

    fun skipStartupUpdateVersion(tagName: String) {
        pendingAutoInstallTag = null
        pendingStartupInstallApkPath = null
        updatePort.setSkippedUpdateTag(tagName)
        _showStartupUpdatePrompt.value = false
    }

    fun downloadStartupUpdate(release: GitHubRelease) {
        val current = updatePort.state.value
        if (current is AppUpdateState.ReadyToInstall && current.release.tagName == release.tagName) {
            installStartupUpdate(current.apkPath)
            return
        }
        pendingAutoInstallTag = release.tagName
        updatePort.downloadUpdate(release)
    }

    fun cancelStartupUpdateDownload() {
        pendingAutoInstallTag = null
        updatePort.cancelDownload()
    }

    fun canInstallUpdates(): Boolean = updatePort.canInstallPackages()

    fun requestStartupInstallPermission() {
        emitRequestStartupInstallPermission()
    }

    fun onStartupInstallPermissionResult() {
        val canInstall = updatePort.canInstallPackages()
        val pendingPath = pendingStartupInstallApkPath
        pendingStartupInstallApkPath = null
        if (canInstall && pendingPath != null) {
            if (!updatePort.launchInstall(pendingPath)) {
                _events.tryEmit(AppEvent.ShowToast("Unable to open Android package installer"))
            }
        }
    }

    fun installStartupUpdate(apkPath: String): Boolean {
        if (!updatePort.canInstallPackages()) {
            pendingStartupInstallApkPath = apkPath
            emitRequestStartupInstallPermission()
            return false
        }
        pendingStartupInstallApkPath = null
        val launched = updatePort.launchInstall(apkPath)
        if (!launched) {
            _events.tryEmit(AppEvent.ShowToast("Unable to open Android package installer"))
        }
        return launched
    }

    private fun emitRequestStartupInstallPermission() {
        _events.tryEmit(
            AppEvent.RequestInstallPermission(
                primaryIntent = updatePort.installPermissionSettingsIntent(forActivityResult = true),
                fallbackIntent = updatePort.fallbackInstallPermissionSettingsIntent(forActivityResult = true),
            )
        )
    }

    fun openUpdateReleasePage(url: String) {
        if (!updatePort.openReleaseUrl(url)) {
            _events.tryEmit(AppEvent.ShowToast("No browser app available"))
        }
    }
}
