package io.github.saltmango.navbeam.aa

import android.content.Context
import android.view.Surface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
) {
    val isActive: Boolean
        get() = connectionState == AaConnectionState.WAITING_FOR_SERVER ||
            connectionState == AaConnectionState.CONNECTING ||
            connectionState == AaConnectionState.CONNECTED ||
            connectionState == AaConnectionState.PROJECTING
}

/**
 * Modular facade owning the Android Auto head-unit-server session lifecycle, real AAP + Conscrypt
 * TLS handshake via [AapTransport], message dispatch via [AaMessageDispatcher], H.264 decoding
 * via [AaVideoDecoder] onto the preview [Surface], media/call cards, audio forwarding, and Gemini mic.
 */
class AaController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ports: AaHostPorts,
) {
    private val _state = MutableStateFlow(readInitialState())
    val state: StateFlow<AaUiState> = _state.asStateFlow()

    private val decoder = AaVideoDecoder(AaVideo.WIDTH, AaVideo.HEIGHT)
    private val phoneTouchStroke = PhoneTouch.Stroke()
    @Volatile private var previewWidth = 0
    @Volatile private var previewHeight = 0
    @Volatile private var activeTransport: AapTransport? = null
    @Volatile private var activeConnection: SocketAccessoryConnection? = null
    @Volatile private var activeVideo: AapVideo? = null
    @Volatile private var activeMicrophone: AaMicrophone? = null
    @Volatile private var activeAudioPlayer: AaAudioPlayer? = null
    private var sessionJob: Job? = null

    private fun readInitialState(): AaUiState {
        val pkg = AaPackageStatus.inspect(context)
        return AaUiState(
            gearheadInstalled = pkg.installed,
            gearheadVersion = pkg.versionName,
            config = ports.settings.loadConfig(),
        )
    }

    fun refreshStatus() {
        val pkg = AaPackageStatus.inspect(context)
        _state.update {
            it.copy(
                gearheadInstalled = pkg.installed,
                gearheadVersion = pkg.versionName,
                config = ports.settings.loadConfig(),
            )
        }
    }

    fun isProjecting(): Boolean =
        _state.value.connectionState == AaConnectionState.PROJECTING ||
            _state.value.connectionState == AaConnectionState.CONNECTED

    /** Attach or detach the phone preview [Surface] and track its size for [PhoneTouch]. */
    fun setPreviewSurface(surface: Surface?, width: Int = 0, height: Int = 0) {
        previewWidth = width
        previewHeight = height
        if (surface == null) {
            phoneTouchStroke.cancel()?.let { sent -> sendTouchAction(sent.action, sent.x, sent.y) }
            PhonePreview.hide()
        } else {
            PhonePreview.show(surface, width, height)
        }
        decoder.setSurface(surface)
    }

    /** Start the Android Auto session loop against the Head Unit Server (`host:port`). */
    fun start() {
        if (_state.value.isActive) return
        val pkg = AaPackageStatus.inspect(context)
        val initialCfg = ports.settings.loadConfig()
        _state.update {
            it.copy(
                connectionState = AaConnectionState.WAITING_FOR_SERVER,
                statusDetail = "Connecting to ${initialCfg.host}:${initialCfg.port}…",
                errorMessage = null,
                gearheadInstalled = pkg.installed,
                gearheadVersion = pkg.versionName,
                config = initialCfg,
            )
        }

        if (!pkg.installed) {
            _state.update {
                it.copy(
                    connectionState = AaConnectionState.ERROR,
                    statusDetail = "Android Auto is not installed",
                    errorMessage = "Install Android Auto (${AaPackageStatus.GEARHEAD_PACKAGE}) to use this tab.",
                )
            }
            return
        }

        ConscryptInitializer.initialize()
        sessionJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val cfg = ports.settings.loadConfig()
                var transport: AapTransport? = null
                var microphone: AaMicrophone? = null
                var audioPlayer: AaAudioPlayer? = null
                try {
                    _state.update {
                        it.copy(
                            connectionState = AaConnectionState.CONNECTING,
                            statusDetail = "Opening socket to ${cfg.host}:${cfg.port}…",
                            errorMessage = null,
                            config = cfg,
                        )
                    }
                    val socket = Socket()
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(cfg.host, cfg.port), CONNECT_TIMEOUT_MS)

                    val conn = SocketAccessoryConnection(socket)
                    activeConnection = conn
                    ports.logger.i(TAG, "TCP connected to ${cfg.host}:${cfg.port}; running AAP + TLS handshake")

                    transport = AapTransport(context = context)
                    activeTransport = transport
                    if (!transport.startHandshake(conn)) {
                        ports.logger.w(TAG, "AAP handshake failed")
                        _state.update {
                            it.copy(
                                connectionState = AaConnectionState.WAITING_FOR_SERVER,
                                statusDetail = "Handshake failed on ${cfg.host}:${cfg.port}",
                                errorMessage = "Ensure Developer mode → Start head unit server is running.",
                            )
                        }
                        closeActive()
                        if (isActive) delay(RECONNECT_DELAY_MS)
                        continue
                    }

                    val aaConfig = cfg.toAaConfig()

                    val video = AapVideo(
                        decode = decoder::decode,
                        onFrameCorrupted = {
                            transport.triggerFocusCycleRecovery()
                        },
                    )
                    activeVideo = video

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

                    val dispatcher = AaMessageDispatcher(
                        transport = transport,
                        config = aaConfig,
                        video = video,
                        onNavigation = { guidance ->
                            ports.navSink.onNavigationUpdate(
                                AaNavUpdate(
                                    maneuverCode = guidance.maneuverType.coerceAtLeast(0),
                                    distanceMeters = guidance.distanceToManeuverMeters.coerceAtLeast(0),
                                    distanceUnit = 0,
                                    roadName = guidance.road.ifBlank { null },
                                ),
                            )
                        },
                        onVideoFrame = {
                            if (_state.value.connectionState != AaConnectionState.PROJECTING) {
                                _state.update {
                                    it.copy(
                                        connectionState = AaConnectionState.PROJECTING,
                                        statusDetail = "Live Android Auto video (800×480)",
                                        errorMessage = null,
                                    )
                                }
                                ports.videoSink.onVideoStarted(AaVideo.WIDTH, AaVideo.HEIGHT)
                            }
                        },
                        microphone = microphone,
                        cards = cards,
                        audio = audioPlayer?.let { player -> player::play },
                    )

                    _state.update {
                        it.copy(
                            connectionState = AaConnectionState.CONNECTED,
                            statusDetail = "Connected · waiting for video stream",
                            errorMessage = null,
                        )
                    }

                    transport.startReading(dispatcher)

                    // Wait until the transport read loop stops or this coroutine is cancelled.
                    while (isActive && transport.isAlive) {
                        delay(500L)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ports.logger.w(TAG, "Android Auto server unreachable: ${e.message}")
                    _state.update {
                        it.copy(
                            connectionState = AaConnectionState.WAITING_FOR_SERVER,
                            statusDetail = "Waiting for Head Unit Server on ${cfg.host}:${cfg.port}",
                            errorMessage = "Open AA Settings → Developer mode → Start head unit server.",
                        )
                    }
                } finally {
                    microphone?.stop("session ended")
                    audioPlayer?.release()
                    transport?.let { runCatching { it.stop() } }
                    closeActive()
                    ports.videoSink.onVideoStopped()
                    clearSessionSinks()
                }
                if (isActive) delay(RECONNECT_DELAY_MS)
            }
        }
    }

    fun stop() {
        sessionJob?.cancel()
        sessionJob = null
        closeActive()
        ports.videoSink.onVideoStopped()
        clearSessionSinks()
        _state.update {
            it.copy(
                connectionState = AaConnectionState.IDLE,
                statusDetail = "Stopped",
                errorMessage = null,
            )
        }
    }

    /** Cleanly restart an active AA session so new `ServiceDiscoveryResponse` layout settings apply. */
    fun restartIfActive() {
        if (!_state.value.isActive) return
        val previousJob = sessionJob
        sessionJob = null
        closeActive()
        ports.videoSink.onVideoStopped()
        clearSessionSinks()
        _state.update {
            it.copy(
                connectionState = AaConnectionState.IDLE,
                statusDetail = "Restarting…",
                errorMessage = null,
            )
        }
        scope.launch {
            previousJob?.cancelAndJoin()
            delay(150L)
            start()
        }
    }

    /** Forward a rotary/joystick scroll step (-1 previous, +1 next). */
    fun sendScroll(delta: Int) {
        val t = activeTransport ?: return
        val input = AaInput(send = t::send, log = { msg -> ports.logger.d(TAG, msg) })
        input.sendScroll(delta)
    }

    /** Forward an Android Auto keycode (enter, back, home, media, etc.). */
    fun sendKey(keyCode: Int) {
        val t = activeTransport ?: return
        val input = AaInput(send = t::send, log = { msg -> ports.logger.d(TAG, msg) })
        input.sendKey(keyCode)
    }

    /** Handle raw touch from the phone preview through [PhoneTouch.Stroke] and [previewViewport]. */
    fun handlePhoneTouch(touch: PhoneTouch) {
        val viewport = previewViewport(AaVideo.WIDTH, AaVideo.HEIGHT, previewWidth, previewHeight)
        val sent = phoneTouchStroke.next(touch, viewport, AaVideo.WIDTH, AaVideo.HEIGHT) ?: return
        sendTouchAction(sent.action, sent.x, sent.y)
    }

    /** Forward a single-finger touch event at ([x], [y]) in 800x480 video coordinates. */
    private fun sendTouchAction(action: PhoneTouch.Action, x: Int, y: Int) {
        val t = activeTransport ?: return
        val input = AaInput(send = t::send, log = { msg -> ports.logger.d(TAG, msg) })
        input.sendTouch(action, x.coerceIn(0, AaVideo.WIDTH - 1), y.coerceIn(0, AaVideo.HEIGHT - 1))
    }

    private fun clearSessionSinks() {
        ports.navSink.onNavigationStopped()
        ports.mediaSink.onNowPlaying(AaMediaUpdate(title = null, album = "", artist = ""))
        ports.callSink.onCallUpdate(AaCallUpdate(callerName = null, incoming = false))
    }

    private fun closeActive() {
        activeMicrophone?.let { runCatching { it.stop("closed") } }
        activeMicrophone = null
        activeAudioPlayer?.let { runCatching { it.release() } }
        activeAudioPlayer = null
        activeTransport?.let { runCatching { it.stop() } }
        activeTransport = null
        activeVideo?.let { runCatching { it.release() } }
        activeVideo = null
        activeConnection?.let { runCatching { it.disconnect() } }
        activeConnection = null
    }

    companion object {
        private const val TAG = "AaController"
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val RECONNECT_DELAY_MS = 2_500L
    }
}
