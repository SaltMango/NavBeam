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
import java.net.Socket

/** Snapshot exposed to the Android Auto tab UI. */
data class AaUiState(
    val connectionState: AaConnectionState = AaConnectionState.IDLE,
    val statusDetail: String = "Ready to connect",
    val errorMessage: String? = null,
    val gearheadInstalled: Boolean = false,
    val gearheadVersion: String? = null,
    val config: AaSessionConfig = AaSessionConfig(),
    val videoSilent: Boolean = false,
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
 * with video focus held away whenever no preview [Surface] is attached so Android Auto does not
 * encode/stream H.264 frames while unviewed.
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
    private val wakeAa: () -> Unit = {
        AndroidAuto.openSettings(context, say = { msg -> ports.logger.i("AaController", msg) })
    },
    private val dialConnection: suspend (String, Int, (Socket) -> Unit) -> AccessoryConnection =
        { host, port, trackSocket -> connectTcp(host, port, trackSocket) },
    private val isMapStreamActive: () -> Boolean = { false },
    private val modeGuardLock: Any = Any(),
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

    private var dialledSocket: Socket? = null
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
            _state.update {
                it.copy(
                    gearheadInstalled = pkg.installed,
                    gearheadVersion = pkg.versionName,
                    config = cfg,
                    errorMessage = if (!streamActive && it.errorMessage == MAP_STREAM_ACTIVE_ERROR) null else it.errorMessage,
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

    /**
     * Attach or detach the phone preview [Surface] and track its size for [PhoneTouch].
     *
     * When detached (`surface == null`), video focus is held away from Android Auto and the
     * `MediaCodec` decoder is stopped immediately so the phone does not render/decode 800×480 H.264
     * frames while nobody is viewing the screen.
     */
    fun setPreviewSurface(surface: Surface?, width: Int = 0, height: Int = 0) {
        val transport: AapTransport?
        val sink: AaVideoSink?
        val shouldDropProjecting: Boolean
        synchronized(stateLock) {
            previewWidth = width
            previewHeight = height
            val hadSurface = currentSurface != null
            currentSurface = surface
            transport = activeTransport
            sink = activeVideoSink
            shouldDropProjecting = hadSurface && surface == null &&
                _state.value.connectionState == AaConnectionState.PROJECTING
        }
        if (surface == null) {
            phoneTouchStroke.cancel()?.let { sent -> sendTouchAction(sent.action, sent.x, sent.y) }
            PhonePreview.hide()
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
        } else {
            PhonePreview.show(surface, width, height)
            sink?.setSurface(surface)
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
                        connectionState = AaConnectionState.WAITING_FOR_SERVER,
                        statusDetail = "Connecting to ${initialCfg.host}:${initialCfg.port}…",
                        errorMessage = null,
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
            runDialLoop(mine)
        }
        synchronized(stateLock) {
            if (generation == mine) sessionJob = launched
        }
    }

    /**
     * Stop Android Auto immediately from the UI/caller perspective without blocking the caller thread.
     * Socket disconnect, `ByeByeRequest`, thread joins, and `MediaCodec` release run asynchronously
     * on [AppDispatchers.io] and are awaited by any subsequent [start].
     */
    fun stop() {
        val jobToCancel: Job?
        val transport: AapTransport?
        val conn: AccessoryConnection?
        val dialSocket: Socket?
        synchronized(stateLock) {
            if (!desiredRunning && !_state.value.isActive && sessionJob == null) return
            desiredRunning = false
            generation++
            jobToCancel = sessionJob
            sessionJob = null
            transport = activeTransport
            conn = activeConnection
            dialSocket = dialledSocket
            dialledSocket = null
        }
        pokeChannel.trySend(Unit)
        // Abort any in-flight TCP connect() or read() immediately, then send clean ByeBye off Main.
        runCatching { dialSocket?.close() }
        _state.update {
            it.copy(
                connectionState = AaConnectionState.IDLE,
                statusDetail = "Stopped",
                errorMessage = null,
                videoSilent = false,
            )
        }
        val cleanup = scope.launch(dispatchers.io) {
            lifecycleMutex.withLock {
                transport?.let { runCatching { it.stop() } }
                conn?.let { runCatching { it.disconnect() } }
                jobToCancel?.cancelAndJoin()
                closeActiveResources()
                ports.videoSink.onVideoStopped()
                clearSessionSinks()
                AaRestartGap.stopped(context, elapsedMs(), timeSource.wallTimeMs())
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

    private suspend fun runDialLoop(mine: Int) = lifecycleMutex.withLock {
        AaRestartGap.restore(context, elapsedMs(), timeSource.wallTimeMs())?.let { ports.logger.i(TAG, it) }
        val waitAfterStop = AaRestartGap.delayMs(elapsedMs(), AaRestartGap.lastStoppedAtMs)
        if (waitAfterStop > 0L) {
            ports.logger.i(TAG, "Waiting $waitAfterStop ms after previous stop before dialing")
            pauseWait(mine, waitAfterStop)
        }
        if (!isCurrent(mine)) return@withLock

        AaRestartGap.dialBegun(elapsedMs())
        val refused = RefusedDials(callIn = false)
        val unanswered = HandshakeStreak()
        val pace = DialPace()
        val waking = AaWake(
            enabled = { true },
            wake = wakeAa,
            pause = { ms -> pauseWait(mine, ms) },
            say = { msg -> ports.logger.i(TAG, msg) },
        )

        var muteKind = AaMuteKind.CONNECTING
        var lastUnansweredKind: AaMuteKind? = null
        var dials = 0
        var lastSocketClosedAtMs: Long? = null

        while (isCurrent(mine)) {
            val cfg = ports.settings.loadConfig()
            val conn = waking.dialing(::elapsedMs, { AaRestartGap.lastEndedAtMs }) {
                tryDial(mine, cfg, firstTry = refused.count == 0)
            }
            if (!isCurrent(mine)) {
                runCatching { conn?.disconnect() }
                break
            }
            if (conn == null) {
                refused.refused(elapsedMs())
                refused.progress(elapsedMs())?.let { ports.logger.i(TAG, it) }
                AaRestartGap.portRefused()
                updateIfCurrent(mine) {
                    it.copy(
                        connectionState = AaConnectionState.WAITING_FOR_SERVER,
                        statusDetail = "Waiting for Head Unit Server on ${cfg.host}:${cfg.port}",
                        errorMessage = "Open AA Settings → Developer mode → Start head unit server.",
                        config = cfg,
                        videoSilent = false,
                    )
                }
                pauseWait(mine, REDIAL_DELAY_MS)
                continue
            }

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
                        statusDetail = "Opening session on ${cfg.host}:${cfg.port}…",
                        errorMessage = null,
                        config = cfg,
                        videoSilent = false,
                    )
                }
            }

            val outcome = runSession(mine, conn, cfg, dials, acceptNow)
            val closedAt = elapsedMs()
            lastSocketClosedAtMs = closedAt

            if (!isCurrent(mine)) break

            if (outcome == HandshakeOutcome.MUTE) {
                waking.muteNegotiation()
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

                val detail: String
                val err: String
                when (muteKind) {
                    AaMuteKind.CLOSING_PREVIOUS -> {
                        detail = "Android Auto is closing previous session on ${cfg.host}:${cfg.port}…"
                        err = "Previous session still shutting down (~70 s); retrying automatically."
                    }
                    AaMuteKind.UNRESPONSIVE -> {
                        detail = "Android Auto not answering on ${cfg.host}:${cfg.port}"
                        err = "Stop & restart Head Unit Server in Android Auto Developer settings."
                    }
                    AaMuteKind.CONNECTING -> {
                        detail = "Handshake failed on ${cfg.host}:${cfg.port}"
                        err = "Ensure Developer mode → Start head unit server is running."
                    }
                }
                updateIfCurrent(mine) {
                    it.copy(
                        connectionState = AaConnectionState.WAITING_FOR_SERVER,
                        statusDetail = detail,
                        errorMessage = err,
                        config = cfg,
                        videoSilent = false,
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
        val transport = AapTransport(context = context)
        val stats = AaStats(nowMs = ::elapsedMs)
        transport.stats = stats
        stats.onKeyframe = transport::keyframeArrived
        val sink = AaVideoSink(stats = stats) { transport.triggerFocusCycleRecovery() }
        val silence = VideoSilence()
        var microphone: AaMicrophone? = null
        var audioPlayer: AaAudioPlayer? = null

        activeConnection = conn
        activeTransport = transport
        activeVideoSink = sink
        activeInput = AaInput(send = transport::send, log = { msg -> ports.logger.d(TAG, msg) })

        val sessionEnded = CompletableDeferred<Boolean>()
        transport.onQuit = { clean -> sessionEnded.complete(clean) }

        try {
            if (!transport.startHandshake(conn)) {
                ports.logger.w(TAG, "AAP handshake failed")
                return if (transport.versionAnswered) HandshakeOutcome.FAILED else HandshakeOutcome.MUTE
            }
            AaRestartGap.answered(context)
            ports.logger.i(TAG, DialLog.answered(dialNumber, elapsedMs() - acceptedAtMs))

            val attachedSurface = synchronized(stateLock) { currentSurface }
            if (attachedSurface == null) {
                transport.holdVideoFocus()
            } else {
                sink.setSurface(attachedSurface)
            }

            val aaConfig = cfg.toAaConfig()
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

            val cards = if (cfg.mediaChannel || cfg.phoneChannel) {
                AapCards(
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
            } else {
                null
            }

            var firstPictureSettled = false
            val videoProcessor: (AapMessage) -> Boolean = { msg ->
                sink.process(msg).also { isVideo ->
                    if (isVideo && !firstPictureSettled) {
                        firstPictureSettled = true
                        negotiation.settled("first video frame")
                    }
                }
            }
            val countingVideo = object {
                fun process(message: AapMessage): Boolean = videoProcessor(message)
            }

            val dispatcher = AaMessageDispatcher(
                transport = transport,
                config = aaConfig,
                processVideo = countingVideo::process,
                onNavigation = { guidance ->
                    if (!guidance.active) {
                        if (!guidance.rerouting) {
                            ports.navSink.onNavigationStopped()
                        }
                    } else {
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
                },
                onVideoFrame = {
                    if (!transport.videoFocusHeld && _state.value.connectionState != AaConnectionState.PROJECTING) {
                        updateIfCurrent(mine) {
                            it.copy(
                                connectionState = AaConnectionState.PROJECTING,
                                statusDetail = "Live Android Auto video (800×480)",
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
            )

            transport.startReading(AaStatsHandler(stats, dispatcher, nowMs = timeSource::wallTimeMs))
            // Re-sync focus hold state if preview surface attached or detached during handshake.
            val shouldHoldNow = synchronized(stateLock) { currentSurface == null }
            if (shouldHoldNow) {
                transport.holdVideoFocus()
                negotiation.settled("headless session")
            } else {
                transport.releaseVideoFocus()
            }

            updateIfCurrent(mine) {
                it.copy(
                    connectionState = AaConnectionState.CONNECTED,
                    statusDetail = if (transport.videoFocusHeld) {
                        "Connected · video paused (preview closed)"
                    } else {
                        "Connected · waiting for video stream"
                    },
                    errorMessage = null,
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
                microphone?.stop("session ended")
                audioPlayer?.release()
                if (transport.isAlive) runCatching { transport.stop() }
                conn.disconnect()
                sink.release()
                clearRefsIfOwned(transport, conn, sink, microphone, audioPlayer)
                ports.videoSink.onVideoStopped()
                clearSessionSinks()
            }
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
    }
}
