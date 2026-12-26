package io.github.saltmango.navbeam.aa

import android.content.Context
import android.view.Surface
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

/** Snapshot exposed to the Android Auto tab UI. */
data class AaUiState(
    val connectionState: AaConnectionState = AaConnectionState.IDLE,
    val statusDetail: String = "Ready to connect",
    val errorMessage: String? = null,
    val gearheadInstalled: Boolean = false,
    val gearheadVersion: String? = null,
    val aaUpdatedServerOff: Boolean = false,
    val config: AaSessionConfig = AaSessionConfig(),
    val videoSilent: Boolean = false,
    val streamingToDash: Boolean = false,
    val serverOff: Boolean = false,
    val devSignals: AaDevSignalTuning = AaDevSignalTuning(),
) {
    val isActive: Boolean
        get() = connectionState == AaConnectionState.WAITING_FOR_SERVER ||
            connectionState == AaConnectionState.CONNECTING ||
            connectionState == AaConnectionState.CONNECTED ||
            connectionState == AaConnectionState.PROJECTING
}

/**
 * Owns the Android Auto head-unit-server session lifecycle, AAP + Conscrypt TLS handshake
 * ([AapTransport]), message dispatch ([AaMessageDispatcher]), H.264 decoding ([AaVideoSink] ->
 * [AaVideoPipe] -> [VideoDecoder]), media/call cards, audio forwarding, and Gemini mic.
 *
 * All socket, handshake, teardown, and restart work runs off the caller thread via [dispatchers],
 * with video focus withheld cleanly whenever no preview [Surface] is attached so Android Auto does
 * not encode/stream H.264 frames while unviewed.
 */
@Suppress("TooManyFunctions")
class AaController internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ports: AaHostPorts,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val inspectPackage: () -> AaPackageStatus = { AaPackageStatus.inspect(context) },
    private val initConscrypt: () -> Unit = { ConscryptInitializer.initialize() },
    private val wakeAa: (() -> Unit)? = null,
    private val dialConnection: suspend (String, Int, (Socket) -> Unit) -> AccessoryConnection =
        { host, port, trackSocket -> connectTcp(host, port, trackSocket) },
    private val acceptCallInConnection: suspend (Int, Int, () -> Unit, (ServerSocket) -> Unit) -> AccessoryConnection? =
        { port, waitMs, poke, trackServer -> acceptCallIn(port, waitMs, poke, trackServer) },
    private val pokeCallsIn: () -> Unit = {
        AaCallsIn.poke(context) { msg -> ports.logger.i(TAG, msg) }
    },
    private val isMapStreamActive: () -> Boolean = { false },
    private val modeGuardLock: Any = Any(),
    private val firstOfProcess: () -> Boolean = { FirstOfProcess.projection.take() },
    private val createCompositor: ((log: (String) -> Unit) -> AaGlCompositor?) = { log ->
        AaGlCompositor(log).takeIf { it.start() }
    },
) {
    constructor(
        context: Context,
        scope: CoroutineScope,
        ports: AaHostPorts,
        dispatchers: AppDispatchers = AppDispatchers,
        timeSource: TimeSource = AndroidTimeSource,
        isMapStreamActive: () -> Boolean = { false },
        modeGuardLock: Any = Any(),
    ) : this(
        context = context,
        scope = scope,
        ports = ports,
        dispatchers = dispatchers,
        timeSource = timeSource,
        inspectPackage = { AaPackageStatus.inspect(context) },
        isMapStreamActive = isMapStreamActive,
        modeGuardLock = modeGuardLock,
    )

    private val _state = MutableStateFlow(readInitialState())
    val state: StateFlow<AaUiState> = _state.asStateFlow()

    private val stateLock = Any()
    private val compositorLock = Any()
    private val lifecycleMutex = Mutex()
    private val phoneTouchStroke = PhoneTouch.Stroke()
    private val pokeChannel = Channel<Unit>(Channel.CONFLATED)

    private var desiredRunning = false
    private var generation = 0
    private var sessionJob: Job? = null
    private var stopJob: Job? = null
    private var currentSurface: Surface? = null
    private var previewWidth = 0
    private var previewHeight = 0
    private var dashOutputActive = false
    private var compositorAttempted = false
    @Volatile private var compositor: AaGlCompositor? = null
    @Volatile private var devSignalTuning = AaDevSignalTuning()

    private var dialledSocket: Socket? = null
    private var callInServerSocket: ServerSocket? = null
    @Volatile private var activeTransport: AapTransport? = null
    @Volatile private var activeConnection: AccessoryConnection? = null
    @Volatile private var activeVideoSink: AaVideoSink? = null
    @Volatile private var activeMicrophone: AaMicrophone? = null
    @Volatile private var activeAudioPlayer: AaAudioPlayer? = null
    @Volatile private var activeInput: AaInput? = null

    private var timerScope: CoroutineScope? = null

    private val negotiation = SessionNegotiation(
        ceilingMs = SessionNegotiation.CEILING_MS,
        now = ::elapsedMs,
        later = { delayMs, action ->
            val job = (timerScope ?: scope).launch(dispatchers.io) {
                if (delayMs > 0L) delay(delayMs)
                action()
            }
            val cancel: () -> Unit = { job.cancel() }
            cancel
        },
        say = { msg -> ports.logger.i(TAG, msg) },
        end = {
            // Negotiated restart ends the current transport with a clean ByeBye; the outer dial loop immediately starts the next session with the updated config.
            val t = activeTransport
            if (t == null) {
                ports.logger.i(TAG, "New AA configuration queued; next session will apply it")
            } else {
                ports.logger.i(TAG, "Restarting AA session for updated configuration")
                scope.launch(dispatchers.io) { runCatching { t.stop() } }
            }
        },
    )

    private fun elapsedMs(): Long = timeSource.monotonicNanos() / NANOS_PER_MS

    private fun readInitialState(): AaUiState {
        val pkg = inspectPackage()
        return AaUiState(
            gearheadInstalled = pkg.installed,
            gearheadVersion = pkg.versionName,
            config = ports.settings.loadConfig(),
        )
    }

    fun refreshStatus() {
        scope.launch(dispatchers.io) {
            val pkg = inspectPackage()
            val cfg = ports.settings.loadConfig()
            val streamActive = isMapStreamActive()
            _state.update { current ->
                val waiting = current.connectionState == AaConnectionState.WAITING_FOR_SERVER
                val updatedOff = if (waiting) AaUpdatedServerOff.now(context, serverWaiting = true) else false
                current.copy(
                    gearheadInstalled = pkg.installed,
                    gearheadVersion = pkg.versionName,
                    aaUpdatedServerOff = updatedOff,
                    config = cfg,
                    errorMessage = if (!streamActive && current.errorMessage == MAP_STREAM_ACTIVE_ERROR) null else current.errorMessage,
                )
            }
        }
    }

    /** Clear any mode-conflict error banner once the conflicting Map Stream mode has stopped. */
    fun clearModeConflictError() {
        if (!isMapStreamActive()) {
            _state.update {
                if (it.errorMessage == MAP_STREAM_ACTIVE_ERROR) {
                    it.copy(errorMessage = null, statusDetail = if (it.isActive) it.statusDetail else "Ready to connect")
                } else {
                    it
                }
            }
        }
    }

    /** True while Android Auto is running or trying to connect/project. */
    fun isModeActive(): Boolean = synchronized(stateLock) { desiredRunning || _state.value.isActive }

    /** Cut short any reconnect backoff wait (e.g. user returned from Android Auto developer settings). */
    fun dialSoon() {
        pokeChannel.trySend(Unit)
    }

    fun isProjecting(): Boolean =
        _state.value.connectionState == AaConnectionState.PROJECTING ||
            _state.value.connectionState == AaConnectionState.CONNECTED

    internal fun compositorOrNull(): AaGlCompositor? = ensureCompositor()

    private fun ensureCompositor(): AaGlCompositor? = synchronized(compositorLock) {
        if (!compositorAttempted) {
            compositorAttempted = true
            val created = createCompositor { msg -> ports.logger.i(TAG, msg) }
            compositor = created
            if (created != null) {
                val preview: Surface?
                val w: Int
                val h: Int
                synchronized(stateLock) {
                    preview = currentSurface
                    w = previewWidth
                    h = previewHeight
                }
                if (preview != null && w > 0 && h > 0) {
                    created.setPreview(preview, w, h)
                }
            }
        }
        compositor
    }

    private fun hasVideoConsumerLocked(): Boolean =
        dashOutputActive || currentSurface != null || compositor?.inputSurface != null

    private fun activeVideoTargetSurfaceLocked(): Surface? =
        compositor?.inputSurface ?: currentSurface

    /**
     * Enable or disable the bike Dash encoder as a consumer of Android Auto decoded video.
     * Keeps AA video focus active whenever either Dash or Phone Preview is consuming video.
     */
    fun setDashOutputActive(active: Boolean) {
        if (active) ensureCompositor()
        val transport: AapTransport?
        val sink: AaVideoSink?
        val hasConsumer: Boolean
        val targetSurface: Surface?
        val shouldDropProjecting: Boolean
        synchronized(stateLock) {
            if (dashOutputActive == active && _state.value.streamingToDash == active) return
            dashOutputActive = active
            hasConsumer = hasVideoConsumerLocked()
            targetSurface = activeVideoTargetSurfaceLocked()
            transport = activeTransport
            sink = activeVideoSink
            shouldDropProjecting = !hasConsumer && _state.value.connectionState == AaConnectionState.PROJECTING
        }
        _state.update { current ->
            current.copy(
                streamingToDash = active,
                statusDetail = when {
                    active && current.connectionState == AaConnectionState.PROJECTING ->
                        "Streaming Android Auto to Dash"
                    !active && current.connectionState == AaConnectionState.PROJECTING && currentSurface != null ->
                        "Live Android Auto video (800×480)"
                    else -> current.statusDetail
                },
            )
        }
        if (hasConsumer) {
            sink?.setSurface(targetSurface)
            transport?.releaseVideoFocus()
        } else {
            transport?.holdVideoFocus()
            sink?.setSurface(null)
            if (shouldDropProjecting) {
                _state.update {
                    if (it.connectionState == AaConnectionState.PROJECTING) {
                        it.copy(
                            connectionState = AaConnectionState.CONNECTED,
                            statusDetail = "Connected · video paused (preview closed)",
                            videoSilent = false,
                        )
                    } else {
                        it
                    }
                }
                ports.videoSink.onVideoStopped()
            }
        }
    }

    /**
     * Attach or detach the phone preview [Surface] and track its size for [PhoneTouch].
     *
     * When neither the phone preview nor Dash output is active, video focus is held away from
     * Android Auto and the decoder stops so frames are not decoded unnecessarily.
     */
    fun setPreviewSurface(surface: Surface?, width: Int = 0, height: Int = 0) {
        val comp = if (surface != null) ensureCompositor() else compositor
        val transport: AapTransport?
        val sink: AaVideoSink?
        val hasConsumer: Boolean
        val targetSurface: Surface?
        val shouldDropProjecting: Boolean
        synchronized(stateLock) {
            previewWidth = width
            previewHeight = height
            currentSurface = surface
            hasConsumer = hasVideoConsumerLocked()
            targetSurface = activeVideoTargetSurfaceLocked()
            transport = activeTransport
            sink = activeVideoSink
            shouldDropProjecting = !hasConsumer &&
                _state.value.connectionState == AaConnectionState.PROJECTING
        }
        if (surface == null) {
            phoneTouchStroke.cancel()?.let { sent -> sendTouchAction(sent.action, sent.x, sent.y) }
            PhonePreview.hide()
            comp?.clearPreview()
            if (!hasConsumer) {
                transport?.holdVideoFocus()
                sink?.setSurface(null)
                if (shouldDropProjecting) {
                    _state.update {
                        if (it.connectionState == AaConnectionState.PROJECTING) {
                            it.copy(
                                connectionState = AaConnectionState.CONNECTED,
                                statusDetail = "Connected · video paused (preview closed)",
                                videoSilent = false,
                            )
                        } else {
                            it
                        }
                    }
                    ports.videoSink.onVideoStopped()
                }
            }
        } else {
            PhonePreview.show(surface, width, height)
            comp?.setPreview(surface, width, height)
            sink?.setSurface(targetSurface)
            transport?.releaseVideoFocus()
        }
    }

    /** Start the Android Auto session loop against the Head Unit Server (`host:port`). */
    fun start() {
        val mine: Int
        val initialCfg = ports.settings.loadConfig()
        synchronized(modeGuardLock) {
            if (isMapStreamActive()) {
                ports.logger.w(TAG, "Blocked Android Auto start: Map Stream mode is active")
                _state.update {
                    it.copy(
                        errorMessage = MAP_STREAM_ACTIVE_ERROR,
                        statusDetail = "Stop Map Stream on Dash before starting Android Auto.",
                    )
                }
                return
            }
            synchronized(stateLock) {
                if (desiredRunning && _state.value.isActive) return
                desiredRunning = true
                mine = ++generation
                _state.update {
                    it.copy(
                        connectionState = AaConnectionState.CONNECTING,
                        statusDetail = "Connecting to Android Auto…",
                        errorMessage = null,
                        aaUpdatedServerOff = false,
                        config = initialCfg,
                        videoSilent = false,
                    )
                }
            }
        }

        val launched = scope.launch(dispatchers.io) {
            val previousTeardown = synchronized(stateLock) { stopJob }
            previousTeardown?.join()

            val pkg = inspectPackage()
            if (!isCurrent(mine)) return@launch
            if (!pkg.installed) {
                updateIfCurrent(mine) {
                    it.copy(
                        connectionState = AaConnectionState.ERROR,
                        statusDetail = "Android Auto is not installed",
                        errorMessage = "Install Android Auto (${AaPackageStatus.GEARHEAD_PACKAGE}) to use this tab.",
                        gearheadInstalled = false,
                        gearheadVersion = null,
                    )
                }
                synchronized(stateLock) {
                    if (generation == mine) desiredRunning = false
                }
                return@launch
            }

            updateIfCurrent(mine) {
                it.copy(
                    gearheadInstalled = true,
                    gearheadVersion = pkg.versionName,
                )
            }
            initConscrypt()
            ports.logger.i(TAG, AndroidAuto.describe(pkg.versionName))
            runDialLoop(mine, pkg.versionName)
        }
        synchronized(stateLock) {
            if (generation == mine) sessionJob = launched
        }
    }

    /**
     * Stop Android Auto immediately from the UI/caller perspective without blocking the caller thread.
     *
     * Aborts any pending dial/accept socket synchronously, sends `ByeByeRequest` and tears down
     * the active transport/session **outside** [lifecycleMutex] so [stop] can never deadlock against
     * [runDialLoop]. Any subsequent [start] joins `stopJob` before opening a fresh loop.
     */
    fun stop() {
        val prevStop: Job?
        val jobToCancel: Job?
        val transport: AapTransport?
        val conn: AccessoryConnection?
        val dialSocket: Socket?
        val callInServer: ServerSocket?
        synchronized(stateLock) {
            if (!desiredRunning && !_state.value.isActive && sessionJob == null) return
            desiredRunning = false
            generation++
            prevStop = stopJob
            jobToCancel = sessionJob
            sessionJob = null
            transport = activeTransport
            activeTransport = null
            conn = activeConnection
            dialSocket = dialledSocket
            dialledSocket = null
            callInServer = callInServerSocket
            callInServerSocket = null
        }
        pokeChannel.trySend(Unit)
        runCatching { dialSocket?.close() }
        runCatching { callInServer?.close() }
        _state.update {
            it.copy(
                connectionState = AaConnectionState.IDLE,
                statusDetail = "Stopped",
                errorMessage = null,
                aaUpdatedServerOff = false,
                videoSilent = false,
                serverOff = false,
            )
        }
        val cleanup = scope.launch(dispatchers.io) {
            prevStop?.join()
            transport?.let { runCatching { it.stop() } }
            conn?.let { runCatching { it.disconnect() } }
            jobToCancel?.cancelAndJoin()
            lifecycleMutex.withLock {
                closeActiveResources()
                ports.videoSink.onVideoStopped()
                clearSessionSinks()
                AaRestartGap.stopped(context, elapsedMs(), timeSource.wallTimeMs())
                ports.logger.i(TAG, "AaController: stopped")
            }
        }
        synchronized(stateLock) { stopJob = cleanup }
    }

    /** Cleanly restart an active AA session so new `ServiceDiscoveryResponse` layout settings apply. */
    fun restartIfActive() {
        if (!_state.value.isActive) return
        negotiation.request()
    }

    /** Forward a rotary/joystick scroll step (-1 previous, +1 next). */
    fun sendScroll(delta: Int) {
        activeInput?.sendScroll(delta)
    }

    /** Forward an Android Auto keycode (enter, back, home, media, etc.). */
    fun sendKey(keyCode: Int) {
        activeInput?.sendKey(keyCode)
    }

    /** Update developer AA signal/driving tuning and push immediately if a session is active. */
    fun setDevSignalTuning(tuning: AaDevSignalTuning) {
        val prev = devSignalTuning
        devSignalTuning = tuning
        _state.update { it.copy(devSignals = tuning) }
        sendDevSignalsNow()
        if ((prev.announceParkingBrake != tuning.announceParkingBrake ||
                prev.rightHandDrive != tuning.rightHandDrive ||
                prev.announceStopSignals != tuning.announceStopSignals) &&
            _state.value.isActive
        ) {
            restartIfActive()
        }
    }

    /** Re-send configured DrivingStatus, NightMode, and any AA-started vehicle sensors on the active transport. */
    fun sendDevSignalsNow() {
        val transport = activeTransport ?: return
        val tuning = devSignalTuning
        transport.send(DrivingStatusEvent(tuning.drivingStatus.protoStatus))
        if (transport.isSensorStarted(io.github.saltmango.navbeam.aa.proto.Sensors.SensorType.PARKING_BRAKE_VALUE)) {
            transport.send(ParkingBrakeEvent(engaged = tuning.parkingBrakeEngaged))
        }
        if (transport.isSensorStarted(io.github.saltmango.navbeam.aa.proto.Sensors.SensorType.CAR_SPEED_VALUE)) {
            transport.send(CarSpeedEvent(if (tuning.speedZero) 0 else 4_000))
        }
        if (transport.isSensorStarted(io.github.saltmango.navbeam.aa.proto.Sensors.SensorType.GEAR_VALUE)) {
            transport.send(GearEvent(tuning.gear.protoGear))
        }
        if (transport.isSensorStarted(io.github.saltmango.navbeam.aa.proto.Sensors.SensorType.RPM_VALUE)) {
            transport.send(RpmEvent(if (tuning.rpmZero) 0 else 1_500))
        }
        transport.sendNightMode(tuning.nightMode)
    }

    /** Send a Navigation Focus notification (projected vs native) on the control channel. */
    fun sendDevNavFocus(projected: Boolean) {
        val transport = activeTransport ?: return
        val focusType = if (projected) {
            io.github.saltmango.navbeam.aa.proto.Control.NavFocusType.NAV_FOCUS_2
        } else {
            io.github.saltmango.navbeam.aa.proto.Control.NavFocusType.NAV_FOCUS_1
        }
        val msg = io.github.saltmango.navbeam.aa.proto.Control.NavFocusNotification.newBuilder()
            .setFocusType(focusType)
            .build()
        transport.send(
            AapMessage(
                io.github.saltmango.navbeam.aa.Channel.ID_CTR,
                io.github.saltmango.navbeam.aa.proto.Control.ControlMsgType.MESSAGE_NAV_FOCUS_NOTIFICATION_VALUE,
                msg,
            ),
        )
    }

    /** Trigger an immediate video focus cycle (keyframe recovery) if a session is active. */
    fun triggerDevFocusCycle() {
        activeTransport?.triggerFocusCycleRecovery()
    }

    /** Handle raw touch from the phone preview through [PhoneTouch.Stroke] and [previewViewport]. */
    fun handlePhoneTouch(touch: PhoneTouch) {
        val w: Int
        val h: Int
        synchronized(stateLock) {
            w = previewWidth
            h = previewHeight
        }
        val viewport = previewViewport(AaVideo.WIDTH, AaVideo.HEIGHT, w, h)
        val sent = phoneTouchStroke.next(touch, viewport, AaVideo.WIDTH, AaVideo.HEIGHT) ?: return
        sendTouchAction(sent.action, sent.x, sent.y)
    }

    private fun sendTouchAction(action: PhoneTouch.Action, x: Int, y: Int) {
        activeInput?.sendTouch(action, x.coerceIn(0, AaVideo.WIDTH - 1), y.coerceIn(0, AaVideo.HEIGHT - 1))
    }

    private suspend fun runDialLoop(mine: Int, gearheadVersion: String?) = lifecycleMutex.withLock {
        val usesCallIn = AndroidAuto.dialsIn(gearheadVersion)
        val quickUnresponsive = !usesCallIn && firstOfProcess()
        if (quickUnresponsive) {
            AaLog.i("AaController: first projection of this process; first unanswered handshake flags unresponsive")
        }

        AaRestartGap.restore(context, elapsedMs(), timeSource.wallTimeMs())?.let { ports.logger.i(TAG, it) }
        val waitAfterStop = AaRestartGap.delayMs(elapsedMs(), AaRestartGap.lastStoppedAtMs)
        if (waitAfterStop > 0L) {
            ports.logger.i(TAG, "Waiting $waitAfterStop ms after previous stop before dialing")
            pauseWait(mine, waitAfterStop)
        }
        if (!isCurrent(mine)) return@withLock

        if (!usesCallIn && !quickUnresponsive) {
            AaRestartGap.dialBegun(elapsedMs())
        }
        val refused = RefusedDials(callIn = usesCallIn)
        val unanswered = HandshakeStreak(quick = quickUnresponsive)
        val pace = DialPace()
        val waking = AaWake(
            enabled = { !usesCallIn && wakeAa != null },
            wake = { wakeAa?.invoke() },
            pause = { ms -> pauseWait(mine, ms) },
            say = { msg -> ports.logger.i(TAG, msg) },
        )

        var muteKind = AaMuteKind.CONNECTING
        var lastUnansweredKind: AaMuteKind? = null
        var dials = 0
        var lastSocketClosedAtMs: Long? = null

        try {
            while (isCurrent(mine)) {
                val cfg = ports.settings.loadConfig()
                val attemptStartedMs = elapsedMs()
                val conn = waking.dialing(::elapsedMs, { AaRestartGap.lastEndedAtMs }) {
                    nextConnection(mine, cfg, usesCallIn, firstTry = refused.count == 0)
                }
                if (!isCurrent(mine)) {
                    runCatching { conn?.disconnect() }
                    break
                }
                if (conn == null) {
                    refused.refused(elapsedMs())
                    refused.progress(elapsedMs())?.let { ports.logger.i(TAG, it) }
                    if (!usesCallIn) AaRestartGap.portRefused()
                    val updatedServerOff = !usesCallIn && AaUpdatedServerOff.now(context, serverWaiting = true)
                    if (updatedServerOff && refused.count == 1) {
                        ports.logger.w(TAG, AaUpdatedServerOff.LOG_LINE)
                    }
                    updateWaitingState(mine, cfg, usesCallIn, refused.count, updatedServerOff)
                    val fastFailure = (elapsedMs() - attemptStartedMs) < REDIAL_DELAY_MS
                    if (!usesCallIn || fastFailure) pauseWait(mine, REDIAL_DELAY_MS)
                    continue
                }

                if (!usesCallIn) runCatching { AaUpdatedServerOff.markSeenOn(context) }
                refused.connected(elapsedMs())?.let { ports.logger.i(TAG, it) }
                val acceptNow = elapsedMs()
                muteKind = PreviousSessionClosing.stateOnAccept(
                    current = muteKind,
                    nowMs = acceptNow,
                    stoppedAtMs = AaRestartGap.lastStoppedAtMs,
                    answeredSinceStart = unanswered.everAnswered,
                    maybeSinceMs = AaRestartGap.maybeClosingSinceMs,
                )
                dials++
                ports.logger.i(TAG, DialLog.accepted(dials, lastSocketClosedAtMs?.let { acceptNow - it }))
                if (muteKind == AaMuteKind.CONNECTING) {
                    updateIfCurrent(mine) {
                        it.copy(
                            connectionState = AaConnectionState.CONNECTING,
                            statusDetail = "Opening Android Auto session…",
                            errorMessage = null,
                            aaUpdatedServerOff = false,
                            config = cfg,
                            videoSilent = false,
                            serverOff = false,
                        )
                    }
                }

                val outcome = runSession(mine, conn, cfg, dials, acceptNow)
                val closedAt = elapsedMs()
                lastSocketClosedAtMs = closedAt

                if (!isCurrent(mine)) break

                if (outcome == HandshakeOutcome.MUTE) {
                    waking.muteNegotiation()
                    reportMuteProcessState(unanswered.inARow + 1, acceptNow, cfg.port)
                }
                val handshook = (outcome == HandshakeOutcome.DONE)
                unanswered.after(handshook)

                if (handshook) {
                    pace.answered()
                    muteKind = AaMuteKind.CONNECTING
                    lastUnansweredKind = null
                    AaRestartGap.sessionEnded(context, closedAt, timeSource.wallTimeMs())
                    pauseWait(mine, AFTER_DROP_DELAY_MS)
                } else {
                    val now = elapsedMs()
                    val nextKind = PreviousSessionClosing.unansweredState(
                        nowMs = now,
                        stoppedAtMs = AaRestartGap.lastStoppedAtMs,
                        answeredSinceStart = unanswered.everAnswered,
                        maybeSinceMs = AaRestartGap.maybeClosingSinceMs,
                    )
                    if (PreviousSessionClosing.windowEnded(lastUnansweredKind, nextKind)) {
                        ports.logger.w(
                            TAG,
                            "Closing window (${PreviousSessionClosing.WINDOW_MS / 1_000} s) elapsed while Android Auto stayed mute",
                        )
                    }
                    lastUnansweredKind = nextKind
                    muteKind = if (unanswered.inARow >= unanswered.threshold) nextKind else AaMuteKind.CONNECTING

                    val (detail, err) = muteStatusText(muteKind, cfg)
                    updateIfCurrent(mine) {
                        it.copy(
                            connectionState = AaConnectionState.WAITING_FOR_SERVER,
                            statusDetail = detail,
                            errorMessage = err,
                            aaUpdatedServerOff = false,
                            config = cfg,
                            videoSilent = false,
                            serverOff = false,
                        )
                    }

                    val waitMs = if (outcome == HandshakeOutcome.MUTE) pace.afterMute() else REDIAL_DELAY_MS
                    if (outcome == HandshakeOutcome.MUTE) {
                        ports.logger.w(TAG, DialLog.mute(dials, closedAt - acceptNow, unanswered.inARow, waitMs))
                    }
                    if (pauseWait(mine, waitMs)) {
                        pace.hurry()
                        ports.logger.i(TAG, DialLog.hurried("user returned / manual retry"))
                    }
                }
            }
        } finally {
            closeCallInServer()
        }
    }

    private suspend fun nextConnection(
        mine: Int,
        cfg: AaSessionConfig,
        usesCallIn: Boolean,
        firstTry: Boolean,
    ): AccessoryConnection? {
        if (usesCallIn) {
            return try {
                acceptCallInConnection(AaCallsIn.PORT, AaCallsIn_WAIT_MS, pokeCallsIn) { server ->
                    synchronized(stateLock) {
                        if (!isCurrent(mine)) runCatching { server.close() } else callInServerSocket = server
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (firstTry) ports.logger.w(TAG, "Call-in accept failed on :${AaCallsIn.PORT}: ${e.message}")
                null
            } finally {
                closeCallInServer()
            }
        }
        return tryDial(mine, cfg, firstTry)
    }

    private fun updateWaitingState(
        mine: Int,
        cfg: AaSessionConfig,
        usesCallIn: Boolean,
        refusedCount: Int,
        updatedServerOff: Boolean,
    ) {
        val (detail, error) = when {
            usesCallIn && refusedCount >= CALL_IN_TRIES_BEFORE_SAYING ->
                "Waiting for Android Auto call-in" to
                    "Android Auto is not calling back. Tap Retry or open Android Auto settings."
            usesCallIn ->
                "Asking Android Auto to connect…" to null
            updatedServerOff ->
                "Android Auto was updated · Head Unit Server is off" to
                    "Enable Developer mode → Start head unit server in Android Auto settings."
            else ->
                "Head Unit Server is not running" to
                    "Enable Developer mode → Start head unit server in Android Auto settings."
        }
        updateIfCurrent(mine) {
            it.copy(
                connectionState = AaConnectionState.WAITING_FOR_SERVER,
                statusDetail = detail,
                errorMessage = error,
                aaUpdatedServerOff = updatedServerOff,
                config = cfg,
                videoSilent = false,
                serverOff = !usesCallIn,
            )
        }
    }

    private fun muteStatusText(kind: AaMuteKind, cfg: AaSessionConfig): Pair<String, String> = when (kind) {
        AaMuteKind.CLOSING_PREVIOUS ->
            "Android Auto is closing previous session…" to
                "Previous session still shutting down (~70 s); retrying automatically."
        AaMuteKind.UNRESPONSIVE ->
            "Android Auto is not answering" to
                "Port ${cfg.port} accepted connection without replying. Close any other head unit app (e.g. REau) or restart Head Unit Server."
        AaMuteKind.CONNECTING ->
            "Port ${cfg.port} accepted, waiting for AA reply…" to
                "If another head unit app (e.g. REau) is running, stop it first — retrying automatically."
    }

    private fun reportMuteProcessState(inARow: Int, acceptNow: Long, port: Int) {
        val now = elapsedMs()
        val sinceGoodEnd = AaRestartGap.lastEndedAtMs?.let { now - it }?.takeIf { it >= 0 }
        AaProcessState.report(
            AaProcessState.Mute(inARow, now - acceptNow, sinceGoodEnd, port, context.packageName),
            read = { AaProcessState.read(context, timeSource.wallTimeMs()) },
            say = { line -> ports.logger.i(TAG, line) },
        )
    }

    @Suppress("LongMethod")
    private suspend fun runSession(
        mine: Int,
        conn: AccessoryConnection,
        cfg: AaSessionConfig,
        dialNumber: Int,
        acceptedAtMs: Long,
    ): HandshakeOutcome {
        negotiation.begin()
        ensureCompositor()
        val transport = AapTransport(context = context)
        val stats = AaStats(nowMs = ::elapsedMs)
        transport.stats = stats
        stats.onKeyframe = transport::keyframeArrived
        // Set initial video focus hold WITHOUT transmitting on an unopened Channel 3 before Service Discovery.
        val hasConsumerAtStart = synchronized(stateLock) { hasVideoConsumerLocked() }
        transport.setInitialVideoFocusHeld(!hasConsumerAtStart)

        val sink = AaVideoSink(
            stats = stats,
            compositorBusyMs = { compositor?.busyMs() ?: 0L },
        ) { transport.triggerFocusCycleRecovery() }
        val silence = VideoSilence()
        var microphone: AaMicrophone? = null
        var audioPlayer: AaAudioPlayer? = null
        var handshook = false

        activeConnection = conn
        activeVideoSink = sink
        activeInput = AaInput(send = transport::send, log = { msg -> ports.logger.d(TAG, msg) })

        val sessionEnded = CompletableDeferred<Boolean>()
        transport.onQuit = { clean -> sessionEnded.complete(clean) }

        try {
            if (!transport.startHandshake(conn)) {
                ports.logger.w(TAG, "AAP handshake failed")
                return if (transport.versionAnswered) HandshakeOutcome.FAILED else HandshakeOutcome.MUTE
            }
            handshook = true
            AaRestartGap.answered(context)
            ports.logger.i(TAG, DialLog.answered(dialNumber, elapsedMs() - acceptedAtMs))

            synchronized(stateLock) { activeVideoTargetSurfaceLocked() }?.let { sink.setSurface(it) }

            val aaConfig = cfg.toAaConfig().copy(
                announceParkingBrake = devSignalTuning.announceParkingBrake,
                rightHandDrive = devSignalTuning.rightHandDrive,
                announceStopSignals = devSignalTuning.announceStopSignals,
            )
            microphone = if (cfg.geminiMic) {
                AaMicrophone(
                    source = PhoneVoice(context) { msg -> ports.logger.i(TAG, msg) },
                    send = transport::send,
                    log = { msg -> ports.logger.i(TAG, msg) },
                ).also { activeMicrophone = it }
            } else {
                null
            }

            audioPlayer = if (cfg.audioForwarding) {
                AaAudioPlayer { msg -> ports.logger.i(TAG, msg) }.also { activeAudioPlayer = it }
            } else {
                null
            }

            val cards = buildCards(cfg)
            var firstPictureSettled = false
            val videoProcessor: (AapMessage) -> Boolean = { msg ->
                sink.process(msg).also { isVideo ->
                    if (isVideo && !firstPictureSettled) {
                        firstPictureSettled = true
                        negotiation.settled("first video frame")
                    }
                }
            }

            val dispatcher = AaMessageDispatcher(
                transport = transport,
                config = aaConfig,
                processVideo = videoProcessor,
                onNavigation = { guidance -> dispatchGuidance(guidance) },
                onVideoFrame = {
                    if (!transport.videoFocusHeld && _state.value.connectionState != AaConnectionState.PROJECTING) {
                        val toDash = synchronized(stateLock) { dashOutputActive }
                        updateIfCurrent(mine) {
                            it.copy(
                                connectionState = AaConnectionState.PROJECTING,
                                statusDetail = if (toDash) {
                                    "Streaming Android Auto to Dash"
                                } else {
                                    "Live Android Auto video (800×480)"
                                },
                                errorMessage = null,
                                videoSilent = false,
                            )
                        }
                        ports.videoSink.onVideoStarted(AaVideo.WIDTH, AaVideo.HEIGHT)
                    }
                },
                microphone = microphone,
                cards = cards,
                audio = audioPlayer?.let { player -> player::play },
                signalTuning = { devSignalTuning },
            )

            transport.startReading(AaStatsHandler(stats, dispatcher, nowMs = timeSource::wallTimeMs))
            // Only publish activeTransport after handshake + read loop are up (so mid-handshake stop() aborts socket immediately).
            activeTransport = if (isCurrent(mine)) transport else null
            if (!isCurrent(mine)) {
                runCatching { transport.stop() }
                return HandshakeOutcome.DONE
            }

            // Re-sync focus/surface if Preview or Dash opened/closed while the handshake was running.
            val hasConsumerNow = synchronized(stateLock) { hasVideoConsumerLocked() }
            val targetNow = synchronized(stateLock) { activeVideoTargetSurfaceLocked() }
            if (!hasConsumerNow) {
                transport.holdVideoFocus()
                negotiation.settled("headless session")
            } else {
                sink.setSurface(targetNow)
                transport.releaseVideoFocus()
            }

            updateIfCurrent(mine) {
                val toDash = synchronized(stateLock) { dashOutputActive }
                val alreadyLive = it.connectionState == AaConnectionState.PROJECTING
                it.copy(
                    connectionState = if (alreadyLive) AaConnectionState.PROJECTING else AaConnectionState.CONNECTED,
                    statusDetail = when {
                        transport.videoFocusHeld -> "Connected · video paused (preview closed)"
                        alreadyLive && toDash -> "Streaming Android Auto to Dash"
                        alreadyLive -> "Live Android Auto video (800×480)"
                        toDash -> "Connected · starting Dash stream…"
                        else -> "Connected · waiting for video stream"
                    },
                    errorMessage = null,
                    aaUpdatedServerOff = false,
                    serverOff = false,
                )
            }

            coroutineScope {
                timerScope = this
                val tickJob = launch(dispatchers.io) {
                    var seconds = 0
                    while (isActive) {
                        delay(TICK_INTERVAL_MS)
                        seconds++
                        transport.keyframeTick()
                        checkSilence(mine, transport, silence, stats)
                        if (seconds % STATS_INTERVAL_TICKS == 0) {
                            AaLog.i(stats.windowLine())
                        }
                    }
                }
                try {
                    sessionEnded.await()
                } finally {
                    timerScope = null
                    tickJob.cancel()
                }
            }
            return HandshakeOutcome.DONE
        } catch (e: CancellationException) {
            throw e
        } finally {
            negotiation.over()
            AaLog.i(stats.windowLine() + " (session end)")
            withContext(kotlinx.coroutines.NonCancellable) {
                if (activeTransport === transport) activeTransport = null
                microphone?.stop("session ended")
                awaitReadLoopGone(transport)
                if (handshook && transport.isAlive) {
                    runCatching { transport.stop() }
                } else {
                    runCatching { transport.quit() }
                }
                // Close the socket BEFORE releasing MediaCodec so a slow vendor decoder never leaves AA serving silence.
                conn.disconnect()
                sink.release()
                audioPlayer?.release()
                clearRefsIfOwned(transport, conn, sink, microphone, audioPlayer)
                ports.videoSink.onVideoStopped()
                clearSessionSinks()
            }
        }
    }

    private fun buildCards(cfg: AaSessionConfig): AapCards? {
        if (!cfg.mediaChannel && !cfg.phoneChannel) return null
        return AapCards(
            onNowPlaying = if (cfg.mediaChannel) {
                { np ->
                    ports.mediaSink.onNowPlaying(
                        AaMediaUpdate(
                            title = np?.song,
                            album = np?.album.orEmpty(),
                            artist = np?.artist.orEmpty(),
                        ),
                    )
                }
            } else {
                null
            },
            onCaller = if (cfg.phoneChannel) {
                { caller ->
                    ports.callSink.onCallUpdate(
                        AaCallUpdate(
                            callerName = caller?.let { it.name.ifBlank { "Private number" } },
                            incoming = caller != null && !caller.inCall,
                        ),
                    )
                }
            } else {
                null
            },
        )
    }

    private fun dispatchGuidance(guidance: NavGuidance) {
        if (!guidance.active) {
            if (!guidance.rerouting) {
                ports.navSink.onNavigationStopped()
            }
            return
        }
        ports.navSink.onNavigationUpdate(
            AaNavUpdate(
                maneuverCode = guidance.maneuverType.coerceAtLeast(0),
                distanceMeters = guidance.distanceToManeuverMeters.coerceAtLeast(0),
                distanceUnit = 0,
                roadName = guidance.road.ifBlank { null },
                distanceRemainingMeters = guidance.distanceRemainingMeters,
                timeToArrivalSeconds = guidance.timeToArrivalSeconds,
                estimatedTimeAtArrival = guidance.estimatedTimeAtArrival.ifBlank { null },
            ),
        )
    }

    private suspend fun awaitReadLoopGone(transport: AapTransport) {
        val deadline = elapsedMs() + READ_LOOP_EXIT_MS
        while (transport.isAlive && elapsedMs() < deadline) {
            delay(READ_LOOP_POLL_MS)
        }
    }

    private fun checkSilence(
        mine: Int,
        transport: AapTransport,
        silence: VideoSilence,
        stats: AaStats,
    ) {
        if (transport.videoFocusHeld) {
            if (silence.restart(elapsedMs())) {
                updateIfCurrent(mine) { it.copy(videoSilent = false) }
            }
            return
        }
        silence.check(elapsedMs(), stats.totals().units)?.let { silent ->
            if (silent) {
                AaLog.w("AaController: session open with no video frames for ${VideoSilence.SILENT_AFTER_MS / 1_000} s")
            } else {
                AaLog.i("AaController: Android Auto video frames resumed")
            }
            updateIfCurrent(mine) { it.copy(videoSilent = silent) }
        }
    }

    private suspend fun tryDial(mine: Int, cfg: AaSessionConfig, firstTry: Boolean): AccessoryConnection? {
        if (!isCurrent(mine)) return null
        return try {
            dialConnection(cfg.host, cfg.port) { sock ->
                synchronized(stateLock) {
                    if (!isCurrent(mine)) {
                        runCatching { sock.close() }
                    } else {
                        dialledSocket = sock
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (firstTry) {
                ports.logger.w(TAG, "Android Auto server unreachable on ${cfg.host}:${cfg.port}: ${e.message}")
            }
            null
        } finally {
            synchronized(stateLock) { dialledSocket = null }
        }
    }

    private fun closeCallInServer() {
        val server = synchronized(stateLock) {
            callInServerSocket.also { callInServerSocket = null }
        } ?: return
        runCatching { server.close() }
    }

    /** Wait up to [ms], returning `true` if woken early by [dialSoon]. */
    private suspend fun pauseWait(mine: Int, ms: Long): Boolean {
        if (!isCurrent(mine) || ms <= 0L) return false
        while (pokeChannel.tryReceive().isSuccess) { /* Drain stale pokes before sleeping. */ }
        val poked = withTimeoutOrNull(ms) {
            pokeChannel.receive()
            true
        } ?: false
        return poked && isCurrent(mine)
    }

    private fun isCurrent(mine: Int): Boolean = synchronized(stateLock) {
        desiredRunning && generation == mine
    }

    private fun updateIfCurrent(mine: Int, transform: (AaUiState) -> AaUiState) {
        synchronized(stateLock) {
            if (!isCurrent(mine)) return
            _state.update(transform)
        }
    }

    private fun clearRefsIfOwned(
        transport: AapTransport,
        conn: AccessoryConnection,
        sink: AaVideoSink,
        mic: AaMicrophone?,
        audio: AaAudioPlayer?,
    ) {
        if (activeTransport === transport) activeTransport = null
        if (activeConnection === conn) activeConnection = null
        if (activeVideoSink === sink) activeVideoSink = null
        if (activeMicrophone === mic) activeMicrophone = null
        if (activeAudioPlayer === audio) activeAudioPlayer = null
        activeInput = null
    }

    private fun closeActiveResources() {
        activeMicrophone?.let { runCatching { it.stop("closed") } }
        activeMicrophone = null
        activeAudioPlayer?.let { runCatching { it.release() } }
        activeAudioPlayer = null
        activeTransport?.let { runCatching { it.stop() } }
        activeTransport = null
        activeVideoSink?.let { runCatching { it.release() } }
        activeVideoSink = null
        activeConnection?.let { runCatching { it.disconnect() } }
        activeConnection = null
        activeInput = null
    }

    private fun clearSessionSinks() {
        ports.navSink.onNavigationStopped()
        ports.mediaSink.onNowPlaying(AaMediaUpdate(title = null, album = "", artist = ""))
        ports.callSink.onCallUpdate(AaCallUpdate(callerName = null, incoming = false))
    }

    private enum class HandshakeOutcome {
        DONE,
        FAILED,
        MUTE,
    }

    companion object {
        private const val TAG = "AaController"
        internal const val MAP_STREAM_ACTIVE_ERROR =
            "Map Stream is active. Stop Map Stream before starting Android Auto."
        private const val NANOS_PER_MS = 1_000_000L
        private const val LOOPBACK_CONNECT_TIMEOUT_MS = 800
        private const val CUSTOM_HOST_CONNECT_TIMEOUT_MS = 3_000
        private const val REDIAL_DELAY_MS = 2_000L
        private const val AFTER_DROP_DELAY_MS = 1_000L
        private const val TICK_INTERVAL_MS = 1_000L
        private const val STATS_INTERVAL_TICKS = 5
        private const val READ_LOOP_EXIT_MS = 1_500L
        private const val READ_LOOP_POLL_MS = 10L
        private const val AaCallsIn_WAIT_MS = 8_000
        private const val CALL_IN_TRIES_BEFORE_SAYING = 5
        private val IPV4_LOOPBACK = byteArrayOf(127, 0, 0, 1)

        private fun connectTcp(host: String, port: Int, trackSocket: (Socket) -> Unit): AccessoryConnection {
            val socket = Socket()
            socket.tcpNoDelay = true
            trackSocket(socket)
            try {
                val isLoopback = host == "127.0.0.1" || host.equals("localhost", ignoreCase = true)
                val target = if (isLoopback) {
                    InetSocketAddress(InetAddress.getByAddress(IPV4_LOOPBACK), port)
                } else {
                    InetSocketAddress(host, port)
                }
                val timeoutMs = if (isLoopback) LOOPBACK_CONNECT_TIMEOUT_MS else CUSTOM_HOST_CONNECT_TIMEOUT_MS
                socket.connect(target, timeoutMs)
                return SocketAccessoryConnection(socket)
            } catch (e: IOException) {
                runCatching { socket.close() }
                throw e
            }
        }

        private fun acceptCallIn(
            port: Int,
            waitMs: Int,
            poke: () -> Unit,
            trackServer: (ServerSocket) -> Unit,
        ): AccessoryConnection? {
            val server = try {
                ServerSocket(port, 1, InetAddress.getByAddress(IPV4_LOOPBACK))
            } catch (e: IOException) {
                AaLog.w("AaController: call-in port $port could not be opened (${e.message})")
                return null
            }
            trackServer(server)
            server.soTimeout = waitMs
            poke()
            return try {
                val accepted = server.accept()
                accepted.tcpNoDelay = true
                SocketAccessoryConnection(accepted)
            } catch (_: SocketTimeoutException) {
                null
            } catch (_: IOException) {
                null
            } finally {
                runCatching { server.close() }
            }
        }
    }
}
