package io.github.saltmango.navbeam.dash.coordinator

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.VibrationEffect
import android.os.Vibrator
import io.github.saltmango.navbeam.BuildConfig
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.DeviceIdentity
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.link.DashKeepAliveService
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.link.DashState
import io.github.saltmango.navbeam.dash.link.DashWifiConfig
import io.github.saltmango.navbeam.dash.link.DashWifiPort
import io.github.saltmango.navbeam.dash.link.WifiConnStatus
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import io.github.saltmango.navbeam.core.map.DashMapStyle
import io.github.saltmango.navbeam.dash.video.StreamerMetrics
import io.github.saltmango.navbeam.maps.JourneyMapRecorder
import io.github.saltmango.navbeam.maps.JourneyMapRepository
import io.github.saltmango.navbeam.maps.JourneyMapSaveResult
import io.github.saltmango.navbeam.maps.JourneyMapStyle
import io.github.saltmango.navbeam.nav.location.LocationTracker
import io.github.saltmango.navbeam.nav.voice.VoiceManager
import io.github.saltmango.navbeam.rides.RideRecorder
import io.github.saltmango.navbeam.rides.RideRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Connection lifecycle snapshot exposed by [DashConnectionCoordinator]. */
enum class LinkConnectionStage { OFFLINE, WIFI, AUTH, CONNECTED, STREAMING, ERROR }

data class ConnectionCoordinatorState(
    val stage: LinkConnectionStage = LinkConnectionStage.OFFLINE,
    val ssid: String = "",
    val ssidPrefix: String = "",
    val wifiPassword: String = "",
    val errorMessage: String? = null,
    val retryAttempt: Int = 0,
    val needsWifiOn: Boolean = false,
    val mapStreamActive: Boolean = false,
    val isPreviewMode: Boolean = false,
    val isTrackingJourney: Boolean = false,
    val trackedDistanceM: Double = 0.0,
    val trackedDurationSec: Long = 0L,
    val trackedPointCount: Int = 0,
)

/**
 * Coordinates Wi-Fi discovery, [DashSession] auth retries, reconnect-giveup & sustained link-loss
 * rider alerts, [DashKeepAliveService] wake/wifi locks, and [RideRecorder] telemetry persistence.
 */
class DashConnectionCoordinator(
    context: Context,
    private val wifiManager: DashWifiPort,
    private val session: DashSession,
    private val dashConfig: DashWifiConfig,
    private val locationTracker: LocationTracker,
    private val voiceManager: VoiceManager,
    private val rideRepo: RideRepository,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val apkShaProvider: (Context) -> String = { "" },
    private val onDiagLifecycle: (action: String, reason: String) -> Unit = { _, _ -> },
    private val onStartProjection: () -> Unit,
    private val onStartActiveModeController: () -> Unit,
    private val onTeardownPipeline: () -> Unit,
    private val destinationNameProvider: () -> String?,
    private val stopNamesProvider: () -> List<String>,
    private val navTelemetryProvider: () -> NavigationTelemetryStats,
    private val onResetNavTelemetry: () -> Unit,
    private val streamerMetricsProvider: () -> StreamerMetrics?,
    private val navModeProvider: () -> String,
    private val streamQualityProvider: () -> String,
    private val thermalThrottledProvider: () -> Boolean,
    private val startKeepAlive: (Context) -> Unit = DashKeepAliveService::start,
    private val stopKeepAlive: (Context) -> Unit = DashKeepAliveService::stop,
    private val aaActiveProvider: () -> Boolean = { false },
    private val autoConnectProvider: () -> Boolean = { true },
    private val modeGuardLock: Any = Any(),
    private val debugPreviewEnabled: Boolean = false,
    private val onSetPreviewMode: (Boolean) -> Unit = {},
    private val journeyMapRepo: JourneyMapRepository? = null,
    private val unitsProvider: () -> String = { "Kilometres" },
    private val routeColorProvider: () -> Int = { io.github.saltmango.navbeam.maps.JourneyMap.DEFAULT_ROUTE_COLOR_ARGB },
    private val mapStyleProvider: () -> DashMapStyle = { DashMapStyle.Night },
    private val onJourneyMapResult: (JourneyMapSaveResult) -> Unit = {},
    private val onVoiceAlert: (String) -> Unit = voiceManager::alert,
) {
    companion object {
        private const val TAG = "DashConnCoordinator"
        private const val RECONNECT_GIVEUP_MS = 120_000L
        private const val CONN_LOST_ALERT_MS = 12_000L
        private const val WIFI_SETTLE_DELAY_MS = 1_200L
        internal const val WIFI_OFF_ALERT_DELAY_MS = 5_000L
        private const val MISSING_PROFILE_ERROR =
            "No hardware profile loaded. Upload a dash profile JSON in Settings first."
        internal const val AA_ACTIVE_ERROR =
            "Android Auto is active. Stop Android Auto before starting Map Stream."
    }

    private val appContext = context.applicationContext
    private val recorder = RideRecorder()
    private val batteryLowWatch = BatteryLowWatch()
    private val journeyRecorder = JourneyMapRecorder(timeSource)
    @Volatile private var requestedTrackJourney = false
    private var journeyRecordJob: Job? = null

    private val _state = MutableStateFlow(
        ConnectionCoordinatorState(
            ssid = dashConfig.ssid,
            ssidPrefix = dashConfig.ssidPrefix,
            wifiPassword = dashConfig.password,
        )
    )
    val state: StateFlow<ConnectionCoordinatorState> = _state.asStateFlow()

    @Volatile var userWantsConnection: Boolean = false
        private set
    @Volatile var userWantsProjection: Boolean = false
        private set
    private var autoStartProjectionOnConnect = false
    private var authAttempts = 0
    private var reconnectCount = 0

    private var giveupJob: Job? = null
    private var connLostAlertJob: Job? = null
    private var connLostAlerted = false
    private var wifiOffAlertJob: Job? = null
    private var batteryWatchJob: Job? = null
    private var wifiConnectJob: Job? = null
    @Volatile private var networkLostSinceConnect = false
    private var recordJob: Job? = null
    private var jobsStarted = false

    fun bind() {
        if (jobsStarted) return
        jobsStarted = true

        wifiManager.onSsidResolved = { learned ->
            dashConfig.ssid = learned
            _state.update { it.copy(ssid = learned) }
            syncWifiSuggestion()
        }
        wifiManager.onNetworkLost = { lost ->
            networkLostSinceConnect = true
            session.onNetworkLost(lost)
        }
        wifiManager.onNetworkAvailable = {
            scope.launch(dispatchers.main) {
                if (userWantsConnection &&
                    wifiManager.state.value.status == WifiConnStatus.CONNECTED
                ) {
                    connectSessionAfterWifiReady(immediate = networkLostSinceConnect || session.isSocketSilenced())
                }
            }
        }
        syncWifiSuggestion()

        session.onError = { msg ->
            AppLog.diag("error", msg)
            _state.update { it.copy(errorMessage = msg) }
            refreshStage()
        }

        scope.launch(dispatchers.main) {
            var prevId = DashProfileRepository.activeProfile.value.id
            DashProfileRepository.activeProfile.collect { profile ->
                if (prevId.isNotBlank() && profile.isConfigured && prevId != profile.id) {
                    dashConfig.forgetDash()
                }
                prevId = profile.id
                _state.update { s ->
                    val clearMissingProfileErr = profile.isConfigured &&
                        s.stage == LinkConnectionStage.ERROR &&
                        s.errorMessage == MISSING_PROFILE_ERROR
                    s.copy(
                        ssid = dashConfig.ssid,
                        ssidPrefix = dashConfig.ssidPrefix,
                        wifiPassword = dashConfig.password,
                        errorMessage = if (clearMissingProfileErr) null else s.errorMessage,
                    )
                }
                if (profile.isConfigured &&
                    _state.value.stage == LinkConnectionStage.ERROR &&
                    _state.value.errorMessage == null
                ) {
                    refreshStage()
                }
            }
        }

        scope.launch(dispatchers.main) {
            wifiManager.isWifiEnabledFlow.collect { enabled ->
                if (enabled) {
                    cancelWifiOffAlert()
                    if (_state.value.needsWifiOn) {
                        _state.update { it.copy(needsWifiOn = false) }
                        if (userWantsConnection) connect()
                    }
                } else if (userWantsConnection && !_state.value.needsWifiOn) {
                    armWifiOffAlert()
                }
            }
        }

        scope.launch(dispatchers.main) {
            wifiManager.state.collect { ws ->
                AppLog.diag(
                    "wifi",
                    ws.status.toString() +
                        (if (ws.ssid.isNotBlank()) " hasSsid=true" else "") +
                        (ws.error?.let { " err=$it" } ?: ""),
                )
                when (ws.status) {
                    WifiConnStatus.CONNECTED -> {
                        refreshStage()
                        if (userWantsConnection) {
                            connectSessionAfterWifiReady(
                                immediate = networkLostSinceConnect || session.isSocketSilenced(),
                            )
                        }
                    }
                    WifiConnStatus.ERROR -> {
                        cancelWifiConnect()
                        cancelWifiOffAlert()
                        networkLostSinceConnect = false
                        stopRecording()
                        stopJourneyRecording()
                        userWantsConnection = false
                        releaseBackgroundResources("wifi error: ${ws.error}")
                        session.disconnect()
                        _state.update { it.copy(errorMessage = ws.error) }
                        refreshStage()
                        onDiagLifecycle("stop", "wifi error / dash gone")
                    }
                    else -> refreshStage()
                }
            }
        }

        scope.launch(dispatchers.main) {
            session.state.collect { sessionState ->
                AppLog.diag("session", "-> $sessionState")
                refreshStage()
                if (sessionState == DashState.STREAMING || sessionState == DashState.CONNECTED) {
                    cancelReconnectGiveup()
                    cancelConnLostAlert()
                    startBatteryWatch()
                } else {
                    stopBatteryWatch()
                    if (userWantsConnection) {
                        armReconnectGiveup()
                        armConnLostAlert()
                    }
                }
                when (sessionState) {
                    DashState.CONNECTED -> {
                        authAttempts = 0
                        _state.update { it.copy(retryAttempt = 0, errorMessage = null) }
                        val shouldStartProj = synchronized(modeGuardLock) {
                            userWantsProjection || autoStartProjectionOnConnect
                        }
                        if (shouldStartProj) {
                            onStartProjection()
                        } else {
                            onTeardownPipeline()
                        }
                    }
                    DashState.PROJECTING -> {
                        authAttempts = 0
                        _state.update { it.copy(retryAttempt = 0) }
                        if (!aaActiveProvider()) {
                            onStartActiveModeController()
                        }
                    }
                    DashState.STREAMING -> {
                        authAttempts = 0
                        _state.update { it.copy(retryAttempt = 0, errorMessage = null) }
                        AppLog.event("dash_streaming")
                    }
                    DashState.ERROR -> {
                        val maxAuthAttempts = DashProfileRepository
                            .activeProfile.value.protocol.maxAuthAttempts.coerceAtLeast(1)
                        if (userWantsConnection &&
                            wifiManager.state.value.status == WifiConnStatus.CONNECTED &&
                            authAttempts < maxAuthAttempts
                        ) {
                            authAttempts++
                            _state.update { it.copy(retryAttempt = authAttempts, errorMessage = null) }
                            delay(1_500L)
                            if (userWantsConnection &&
                                wifiManager.state.value.status == WifiConnStatus.CONNECTED
                            ) {
                                session.connect(
                                    _state.value.ssid,
                                    wifiManager.network,
                                    DeviceIdentity.getDeviceLabel(appContext),
                                )
                            }
                        } else {
                            _state.update { it.copy(retryAttempt = 0) }
                            if (userWantsConnection &&
                                authAttempts >= maxAuthAttempts &&
                                wifiManager.state.value.status == WifiConnStatus.CONNECTED
                            ) {
                                AppLog.e(TAG, "Auth retries exhausted ($authAttempts attempts)")
                                giveUp("auth exhausted after $authAttempts attempts")
                            }
                        }
                    }
                    else -> {}
                }
            }
        }
    }

    /** True while Map Stream projection is active, starting, or queued to auto-start on connect. */
    fun isMapStreamActive(): Boolean = synchronized(modeGuardLock) {
        isMapStreamActiveLocked()
    }

    private fun isMapStreamActiveLocked(): Boolean =
        !aaActiveProvider() && (
            userWantsProjection ||
                (userWantsConnection && autoStartProjectionOnConnect) ||
                session.state.value == DashState.PROJECTING ||
                session.state.value == DashState.STREAMING ||
                _state.value.isPreviewMode
            )

    /** Clear any mode-conflict error banner once Android Auto is no longer active. */
    fun clearModeConflictError() {
        if (!aaActiveProvider()) {
            _state.update {
                if (it.errorMessage == AA_ACTIVE_ERROR) it.copy(errorMessage = null) else it
            }
        }
    }

    fun connect(autoStartProj: Boolean = false, trackJourney: Boolean = false) {
        if (_state.value.isPreviewMode) {
            stopProjection()
        }
        if (!DashProfileRepository.hasProfile()) {
            synchronized(modeGuardLock) {
                userWantsConnection = false
                autoStartProjectionOnConnect = false
            }
            requestedTrackJourney = false
            authAttempts = 0
            _state.update {
                it.copy(
                    stage = LinkConnectionStage.ERROR,
                    errorMessage = MISSING_PROFILE_ERROR,
                    retryAttempt = 0,
                    needsWifiOn = false,
                    mapStreamActive = false,
                )
            }
            return
        }
        if (autoStartProj) {
            val blockedByAa = synchronized(modeGuardLock) {
                if (aaActiveProvider()) {
                    autoStartProjectionOnConnect = false
                    true
                } else {
                    userWantsConnection = true
                    autoStartProjectionOnConnect = true
                    requestedTrackJourney = trackJourney
                    false
                }
            }
            if (blockedByAa) {
                AppLog.w(TAG, "Blocked Map Stream connect: Android Auto mode is active")
                _state.update {
                    it.copy(
                        errorMessage = AA_ACTIVE_ERROR,
                        mapStreamActive = isMapStreamActive(),
                    )
                }
                return
            }
        } else {
            synchronized(modeGuardLock) {
                userWantsConnection = true
                autoStartProjectionOnConnect = false
                requestedTrackJourney = trackJourney
            }
        }
        authAttempts = 0
        _state.update {
            it.copy(
                errorMessage = null,
                retryAttempt = 0,
                needsWifiOn = false,
                mapStreamActive = isMapStreamActive(),
            )
        }

        if (!wifiManager.isWifiEnabled()) {
            _state.update { it.copy(needsWifiOn = true) }
            return
        }

        onDiagLifecycle("init", "")
        onDiagLifecycle("start", "connect")
        AppLog.diag(
            "build",
            "apk=${apkShaProvider(appContext)} vc=${BuildConfig.VERSION_CODE} name=${BuildConfig.VERSION_NAME}",
        )
        AppLog.diag(
            "connect",
            "hasSsid=${dashConfig.ssid.isNotBlank()} needsDiscovery=${dashConfig.needsDiscovery} " +
                "hasDest=${!destinationNameProvider().isNullOrBlank()}",
        )

        startKeepAlive(appContext)

        if (dashConfig.needsDiscovery) {
            wifiManager.findDashSsid(dashConfig.ssidPrefix)?.let { found ->
                dashConfig.ssid = found
                _state.update { it.copy(ssid = found) }
                syncWifiSuggestion()
            }
        }

        when {
            wifiManager.state.value.status == WifiConnStatus.CONNECTED ->
                session.connect(_state.value.ssid, wifiManager.network, DeviceIdentity.getDeviceLabel(appContext))
            dashConfig.ssid.isNotBlank() ->
                wifiManager.connect(dashConfig.ssid, dashConfig.password)
            else ->
                wifiManager.connect(dashConfig.ssidPrefix, dashConfig.password, prefixMatch = true)
        }
    }

    /**
     * Starts a debug-only local preview stream that renders real off-screen map/navigation frames
     * without binding dash Wi-Fi, opening UDP sockets, recording telemetry, or holding wake locks.
     * When [trackJourney] is enabled, opt-in journey map tracking still records GPS fixes so the
     * Saved Maps flow can be validated without a physical dash.
     */
    fun startLocalPreview(trackJourney: Boolean = false) {
        if (!debugPreviewEnabled) return
        if (aaActiveProvider()) {
            AppLog.w(TAG, "Blocked local preview: Android Auto mode is active")
            _state.update {
                it.copy(
                    errorMessage = AA_ACTIVE_ERROR,
                    mapStreamActive = isMapStreamActive(),
                )
            }
            return
        }
        cancelReconnectGiveup()
        cancelConnLostAlert()
        cancelWifiOffAlert()
        cancelWifiConnect()
        networkLostSinceConnect = false
        stopRecording()
        stopJourneyRecording()
        session.disconnect()
        wifiManager.disconnect()
        stopKeepAlive(appContext)
        synchronized(modeGuardLock) {
            userWantsConnection = false
            userWantsProjection = true
            autoStartProjectionOnConnect = false
        }
        requestedTrackJourney = trackJourney
        onSetPreviewMode(true)
        _state.update {
            it.copy(
                stage = LinkConnectionStage.STREAMING,
                errorMessage = null,
                retryAttempt = 0,
                needsWifiOn = false,
                mapStreamActive = true,
                isPreviewMode = true,
            )
        }
        locationTracker.start()
        if (trackJourney) {
            startJourneyRecording()
        }
        onStartActiveModeController()
    }

    /** Enables or stops opt-in journey tracking during an active stream or preview session. */
    fun setJourneyTracking(enabled: Boolean) {
        requestedTrackJourney = enabled
        val streamingNow = _state.value.stage == LinkConnectionStage.STREAMING ||
            _state.value.isPreviewMode ||
            session.state.value == DashState.PROJECTING ||
            session.state.value == DashState.STREAMING
        if (enabled && streamingNow) {
            startJourneyRecording()
        } else if (!enabled && journeyRecorder.isRecording) {
            stopJourneyRecording()
        }
    }

    fun startProjection(trackJourney: Boolean? = null) {
        if (trackJourney != null) {
            requestedTrackJourney = trackJourney
        }
        if (_state.value.isPreviewMode) return
        val blockedByAa = synchronized(modeGuardLock) {
            val s = session.state.value
            if (s == DashState.PROJECTING || s == DashState.STREAMING) {
                autoStartProjectionOnConnect = false
                if (requestedTrackJourney && !journeyRecorder.isRecording) {
                    startJourneyRecording()
                }
                return
            }
            if (s != DashState.CONNECTED) {
                AppLog.w(TAG, "Cannot start projection: state is $s")
                return
            }
            if (aaActiveProvider()) {
                userWantsProjection = false
                autoStartProjectionOnConnect = false
                true
            } else {
                userWantsProjection = true
                autoStartProjectionOnConnect = false
                false
            }
        }
        if (blockedByAa) {
            AppLog.w(TAG, "Blocked Map Stream startProjection: Android Auto mode is active")
            _state.update {
                it.copy(
                    errorMessage = AA_ACTIVE_ERROR,
                    mapStreamActive = isMapStreamActive(),
                )
            }
            return
        }
        _state.update {
            it.copy(
                errorMessage = if (it.errorMessage == AA_ACTIVE_ERROR) null else it.errorMessage,
                mapStreamActive = isMapStreamActive(),
            )
        }
        // Re-promote the foreground service now that location permission is guaranteed so
        // Android 14+ includes FOREGROUND_SERVICE_TYPE_LOCATION even if connect() ran earlier.
        startKeepAlive(appContext)
        locationTracker.start()
        startRecording()
        if (requestedTrackJourney) {
            startJourneyRecording()
        }
        onStartActiveModeController()
    }

    fun stopProjection() {
        val wasPreview = _state.value.isPreviewMode
        synchronized(modeGuardLock) {
            userWantsProjection = false
            autoStartProjectionOnConnect = false
        }
        if (wasPreview) {
            _state.update { it.copy(isPreviewMode = false) }
            onSetPreviewMode(false)
        }
        locationTracker.stop()
        stopRecording()
        stopJourneyRecording()
        onTeardownPipeline()
        refreshStage()
    }

    fun disconnect() {
        userWantsConnection = false
        cancelReconnectGiveup()
        cancelWifiOffAlert()
        stopBatteryWatch()
        cancelWifiConnect()
        networkLostSinceConnect = false
        AppLog.diag("connect", "user disconnect")
        stopProjection()
        session.disconnect()
        wifiManager.disconnect()
        releaseBackgroundResources("user disconnect")
        refreshStage()
        onDiagLifecycle("stop", "disconnect")
        AppLog.event("dash_disconnected")
    }

    fun shutdown() {
        cancelWifiOffAlert()
        stopBatteryWatch()
        cancelWifiConnect()
        stopRecording()
        stopJourneyRecording()
        session.disconnect()
        wifiManager.disconnect()
        releaseBackgroundResources("viewModel cleared")
        onDiagLifecycle("stop", "app closed")
    }

    fun setSsid(s: String) {
        val trimmed = s.trim()
        dashConfig.ssid = trimmed
        _state.update { it.copy(ssid = trimmed) }
        syncWifiSuggestion()
    }

    fun setSsidPrefix(prefix: String) {
        dashConfig.ssidPrefix = prefix
        _state.update { it.copy(ssidPrefix = dashConfig.ssidPrefix) }
    }

    fun setWifiPassword(p: String) {
        dashConfig.password = p
        _state.update { it.copy(wifiPassword = dashConfig.password) }
        syncWifiSuggestion()
    }

    fun forgetDash() {
        dashConfig.forgetDash()
        _state.update { it.copy(ssid = "") }
        syncWifiSuggestion()
    }

    fun syncWifiSuggestion() {
        wifiManager.syncSuggestion(
            enabled = autoConnectProvider(),
            ssid = dashConfig.ssid,
            password = dashConfig.password,
        )
    }

    fun incrementReconnectCount() {
        reconnectCount++
    }

    private fun refreshStage() {
        if (_state.value.isPreviewMode) {
            _state.update { it.copy(stage = LinkConnectionStage.STREAMING, mapStreamActive = isMapStreamActive()) }
            return
        }
        val wifi = wifiManager.state.value.status
        val dash = session.state.value
        val stage = when {
            dash == DashState.STREAMING -> LinkConnectionStage.STREAMING
            dash == DashState.CONNECTED -> LinkConnectionStage.CONNECTED
            dash == DashState.ERROR || wifi == WifiConnStatus.ERROR -> LinkConnectionStage.ERROR
            dash == DashState.AUTHENTICATING || dash == DashState.CONNECTING || dash == DashState.PROJECTING -> LinkConnectionStage.AUTH
            wifi == WifiConnStatus.REQUESTING || wifi == WifiConnStatus.CONNECTED -> LinkConnectionStage.WIFI
            _state.value.stage == LinkConnectionStage.ERROR && _state.value.errorMessage == MISSING_PROFILE_ERROR ->
                LinkConnectionStage.ERROR
            else -> LinkConnectionStage.OFFLINE
        }
        _state.update { it.copy(stage = stage, mapStreamActive = isMapStreamActive()) }
    }

    private fun releaseBackgroundResources(reason: String) {
        AppLog.i(TAG) { "releaseBackgroundResources: $reason" }
        val wasPreview = _state.value.isPreviewMode
        synchronized(modeGuardLock) {
            userWantsProjection = false
            autoStartProjectionOnConnect = false
        }
        if (wasPreview) {
            onSetPreviewMode(false)
        }
        onTeardownPipeline()
        locationTracker.stop()
        stopKeepAlive(appContext)
        _state.update { it.copy(isPreviewMode = false, mapStreamActive = isMapStreamActive()) }
    }

    private fun giveUp(reason: String) {
        cancelReconnectGiveup()
        cancelWifiOffAlert()
        cancelWifiConnect()
        networkLostSinceConnect = false
        userWantsConnection = false
        session.disconnect()
        wifiManager.disconnect()
        releaseBackgroundResources("gave up: $reason")
        refreshStage()
        AppLog.diag("error", "gave up: $reason — background released")
        onDiagLifecycle("stop", reason)
    }

    private fun connectSessionAfterWifiReady(immediate: Boolean) {
        if (session.isSocketSilenced()) {
            session.disconnect()
        }
        if (session.state.value !in listOf(DashState.IDLE, DashState.ERROR)) return
        if (immediate) {
            cancelWifiConnect()
            networkLostSinceConnect = false
            session.connect(
                _state.value.ssid,
                wifiManager.network,
                DeviceIdentity.getDeviceLabel(appContext),
            )
            return
        }
        if (wifiConnectJob?.isActive == true) return
        wifiConnectJob = scope.launch(dispatchers.main) {
            delay(WIFI_SETTLE_DELAY_MS)
            if (userWantsConnection &&
                wifiManager.state.value.status == WifiConnStatus.CONNECTED &&
                session.state.value in listOf(DashState.IDLE, DashState.ERROR)
            ) {
                session.connect(
                    _state.value.ssid,
                    wifiManager.network,
                    DeviceIdentity.getDeviceLabel(appContext),
                )
            }
        }
    }

    private fun cancelWifiConnect() {
        wifiConnectJob?.cancel()
        wifiConnectJob = null
    }

    private fun armWifiOffAlert() {
        if (wifiOffAlertJob?.isActive == true) return
        wifiOffAlertJob = scope.launch(dispatchers.main) {
            delay(WIFI_OFF_ALERT_DELAY_MS)
            if (userWantsConnection && !wifiManager.isWifiEnabled()) {
                AppLog.diag("wifi", "phone Wi-Fi off for ${WIFI_OFF_ALERT_DELAY_MS / 1000}s -> voice alert")
                onVoiceAlert("Phone Wi-Fi is off. Turn on Wi-Fi to reconnect.")
            }
        }
    }

    private fun cancelWifiOffAlert() {
        wifiOffAlertJob?.cancel()
        wifiOffAlertJob = null
    }

    private fun startBatteryWatch() {
        if (batteryWatchJob?.isActive == true) return
        batteryWatchJob = scope.launch(dispatchers.default) {
            while (true) {
                val bState = getBatteryState()
                val pct = bState.level.takeIf { it >= 0 }
                if (batteryLowWatch.offer(pct, bState.charging)) {
                    val msg = if (bState.charging == true) {
                        "Phone battery low ($pct%). Still dropping on charger."
                    } else {
                        "Phone battery low ($pct%). Plug in soon."
                    }
                    AppLog.diag("battery", "low alert: pct=$pct charging=${bState.charging} draining=${batteryLowWatch.drainingOnCharger}")
                    onVoiceAlert(msg)
                }
                delay(BatteryLowWatch.CHECK_INTERVAL_MS)
            }
        }
    }

    private fun stopBatteryWatch() {
        batteryWatchJob?.cancel()
        batteryWatchJob = null
    }

    private fun armReconnectGiveup() {
        if (giveupJob?.isActive == true) return
        giveupJob = scope.launch(dispatchers.main) {
            delay(RECONNECT_GIVEUP_MS)
            if (session.state.value != DashState.STREAMING) giveUp("reconnect window elapsed")
        }
    }

    private fun cancelReconnectGiveup() {
        giveupJob?.cancel()
        giveupJob = null
    }

    private fun armConnLostAlert() {
        if (connLostAlertJob?.isActive == true || connLostAlerted) return
        connLostAlertJob = scope.launch(dispatchers.main) {
            delay(CONN_LOST_ALERT_MS)
            if (session.state.value != DashState.STREAMING && userWantsConnection) {
                connLostAlerted = true
                AppLog.diag("connect", "sustained link loss -> rider alert (vibrate + voice)")
                runCatching {
                    val v = appContext.getSystemService(Vibrator::class.java)
                    v?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 200, 300, 200, 300), -1))
                }
                voiceManager.alert("Dash disconnected. Restart the dash to reconnect.")
            }
        }
    }

    private fun cancelConnLostAlert() {
        connLostAlertJob?.cancel()
        connLostAlertJob = null
        if (connLostAlerted) {
            connLostAlerted = false
            voiceManager.alert("Dash reconnected")
        }
    }

    private fun startRecording() {
        if (recorder.isRecording) return
        onResetNavTelemetry()
        reconnectCount = 0
        val bState = getBatteryState()
        recorder.start(
            startBattery = bState.level,
            startBatteryTemp = bState.temp,
            destinationName = destinationNameProvider(),
            stopNames = stopNamesProvider(),
        )
        recordJob = scope.launch(dispatchers.default) {
            locationTracker.location.collect { loc ->
                if (loc != null) {
                    recorder.add(loc.latitude, loc.longitude, loc.speed, loc.accuracy, loc.time)
                }
            }
        }
    }

    private fun stopRecording() {
        recordJob?.cancel()
        recordJob = null
        if (!recorder.isRecording) return

        val bState = getBatteryState()
        val metrics = streamerMetricsProvider()
        val navStats = navTelemetryProvider()

        val avgFps = if (metrics != null) {
            val durationS = ((timeSource.wallTimeMs() - recorder.startPointTimeMs) / 1000.0).coerceAtLeast(1.0)
            metrics.encoderTimeCount.toDouble() / durationS
        } else 0.0

        val avgEncodeTimeMs = if (metrics != null && metrics.encoderTimeCount > 0) {
            metrics.encoderTimeSum.toDouble() / metrics.encoderTimeCount
        } else 0.0

        val avgNetworkLatencyMs = if (metrics != null && metrics.rtpLatencyCount > 0) {
            metrics.rtpLatencySum.toDouble() / metrics.rtpLatencyCount
        } else 0.0

        val ride = recorder.stop(
            endBattery = bState.level,
            endBatteryTemp = bState.temp,
            thermalThrottled = thermalThrottledProvider(),
            reconnectCount = reconnectCount,
            gpsAccuracyAvg = navStats.gpsAccuracyAvg,
            gpsFixCount = navStats.gpsFixCount,
            gpsIntervalAvgMs = navStats.gpsIntervalAvgMs,
            gpsDropsCount = navStats.gpsDropsCount,
            recalcCount = navStats.rerouteCount,
            avgFps = avgFps,
            skippedFrames = metrics?.encoderSkippedCount ?: 0,
            totalBytesSent = metrics?.totalBytesSent ?: 0L,
            avgEncodeTimeMs = avgEncodeTimeMs,
            avgNetworkLatencyMs = avgNetworkLatencyMs,
            encoderMode = metrics?.encoderMode ?: "",
            navMode = navModeProvider(),
            streamQuality = streamQualityProvider(),
        ) ?: return

        rideRepo.addRide(ride)
        AppLog.i(TAG) { "Ride saved: ${"%.1f".format(ride.distanceKm)} km, ${ride.durationSec}s" }
    }

    private fun startJourneyRecording() {
        if (journeyRecorder.isRecording) return
        journeyRecorder.start()
        _state.update {
            it.copy(
                isTrackingJourney = true,
                trackedDistanceM = 0.0,
                trackedDurationSec = 0L,
                trackedPointCount = 0,
            )
        }
        journeyRecordJob = scope.launch(dispatchers.default) {
            locationTracker.location.collect { loc ->
                if (loc != null) {
                    val alt = if (loc.hasAltitude()) loc.altitude else null
                    val snap = journeyRecorder.add(
                        lat = loc.latitude,
                        lng = loc.longitude,
                        speedMps = loc.speed,
                        accuracyM = loc.accuracy,
                        altitudeM = alt,
                        timeMs = loc.time,
                    )
                    if (snap != null) {
                        _state.update {
                            it.copy(
                                isTrackingJourney = snap.active,
                                trackedDistanceM = snap.distanceMeters,
                                trackedDurationSec = snap.durationSec,
                                trackedPointCount = snap.pointCount,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun stopJourneyRecording() {
        journeyRecordJob?.cancel()
        journeyRecordJob = null
        requestedTrackJourney = false
        if (!journeyRecorder.isRecording) {
            if (_state.value.isTrackingJourney) {
                _state.update {
                    it.copy(
                        isTrackingJourney = false,
                        trackedDistanceM = 0.0,
                        trackedDurationSec = 0L,
                        trackedPointCount = 0,
                    )
                }
            }
            return
        }
        val style = if (mapStyleProvider() == DashMapStyle.Night) JourneyMapStyle.DARK else JourneyMapStyle.LIGHT
        val recorded = journeyRecorder.stop(
            style = style,
            routeColorArgb = routeColorProvider(),
        )
        _state.update {
            it.copy(
                isTrackingJourney = false,
                trackedDistanceM = 0.0,
                trackedDurationSec = 0L,
                trackedPointCount = 0,
            )
        }
        if (recorded == null) {
            onJourneyMapResult(JourneyMapSaveResult.TooShort)
            return
        }
        val repo = journeyMapRepo ?: return
        repo.saveFromRecording(recorded, unitsProvider()) { saved ->
            onJourneyMapResult(JourneyMapSaveResult.Saved(saved))
        }
        AppLog.i(TAG) { "Journey map queued: ${"%.2f".format(recorded.distanceKm)} km, ${recorded.pointCount} pts" }
    }

    private data class BatteryState(val level: Int, val temp: Double, val charging: Boolean?)

    private fun getBatteryState(): BatteryState {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            val charging = when (status) {
                BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
                BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
                else -> null
            }
            return BatteryState(pct, tempTenths / 10.0, charging)
        }
        return BatteryState(-1, 0.0, null)
    }
}
