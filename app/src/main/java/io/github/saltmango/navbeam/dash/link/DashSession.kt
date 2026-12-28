package io.github.saltmango.navbeam.dash.link

import android.net.Network
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import io.github.saltmango.navbeam.dash.profile.NetworkConfig
import io.github.saltmango.navbeam.dash.profile.ProtocolConfig
import io.github.saltmango.navbeam.dash.profile.TlvSpec
import io.github.saltmango.navbeam.dash.protocol.AuthEvent
import io.github.saltmango.navbeam.dash.protocol.DashAuth
import io.github.saltmango.navbeam.dash.protocol.DashCommands
import io.github.saltmango.navbeam.dash.protocol.DashPacket
import io.github.saltmango.navbeam.dash.protocol.Tlv
import io.github.saltmango.navbeam.nav.engine.NavigationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.BindException
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

enum class DashState { IDLE, CONNECTING, AUTHENTICATING, CONNECTED, PROJECTING, STREAMING, ERROR }

/** Diagnostic overrides passed into [DashSession] so transport never reads ViewModel constants. */
data class DashSessionDebugOptions(
    val forceUnknownManeuver: Boolean = false,
    val suppressNavInfo: Boolean = false,
)

/**
 * Hardware dash session control flow driven by the active [DashProfile]:
 *   1. Open sockets (RX bound first).
 *   2. Send initial burst on control TX port.
 *   3. If auth is enabled, RX loop ingests pubkey TLVs -> sends encrypted session key -> waits for confirm.
 *   4. Nav entry: route-card x4 -> projectionFrame -> navPlaceholder -> navStart -> route-card.
 *   5. Start RTP + projection keep-alive + route-card keep-alive.
 * The RX loop runs continuously to handle auth, frame-decoded acks, and button events.
 */
class DashSession(
    private val scope: CoroutineScope,
    private val profileProvider: () -> DashProfile = { DashProfileRepository.activeProfile.value },
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val debugOptions: DashSessionDebugOptions = DashSessionDebugOptions(),
    private val socketFactory: (Network?, NetworkConfig, ProtocolConfig) -> DashTransport = { net, netCfg, protoCfg ->
        DashSocket(net, netCfg, protoCfg, dispatchers)
    },
    private val phoneStatusProvider: () -> DashCommands.PhoneStatus? = { null },
    private val callerEnabledProvider: () -> Boolean = { false },
    private val callCardEnabledProvider: () -> Boolean = { false },
    private val actionEchoEnabledProvider: () -> Boolean = { true },
) {
    companion object {
        private const val TAG = "DashSession"
        const val ACTION_ECHO_MS = 1_500L
        const val ACTION_ECHO_MAX_LEN = 32
    }

    private val activeProfile: DashProfile get() = profileProvider()
    private val activeProtocol get() = activeProfile.protocol
    private val authTimeoutMs get() = activeProtocol.authTimeoutMs
    private val projHbMs get() = activeProtocol.projKeepAliveMs
    private val routeCardMs get() = activeProtocol.routeCardKeepAliveMs
    private val burstPauseMs get() = activeProtocol.burstPauseMs
    private val rxWatchdogMs get() = activeProtocol.rxWatchdogMs

    private val _state = MutableStateFlow(DashState.IDLE)
    val state = _state.asStateFlow()

    @Volatile private var videoProjectionEnabled = true

    fun isNavigationRunning(): Boolean {
        val s = _state.value
        return s == DashState.PROJECTING || s == DashState.STREAMING
    }

    @Volatile private var socket: DashTransport? = null
    private var auth: DashAuth? = null
    private val navEntryPace = NavEntryPace { timeSource.monotonicNanos() / 1_000_000L }
    @Volatile private var authConfirmed = false
    @Volatile private var authRetries = 0
    @Volatile private var lastRxMs = 0L
    @Volatile private var loggedFirstAck = false

    var onButton: ((Byte) -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var onLowFuel: (() -> Unit)? = null

    private val _lowFuel = MutableStateFlow(false)
    val lowFuel = _lowFuel.asStateFlow()

    private val _fuelRangeKm = MutableStateFlow<Int?>(null)
    val fuelRangeKm = _fuelRangeKm.asStateFlow()

    @Volatile var destinationName: String = "NavBeam"

    private var sessionJob: Job? = null
    private var rxJob: Job? = null
    private var projHbJob: Job? = null
    private var routeCardJob: Job? = null
    private var heartbeatJob: Job? = null
    private var navInfoJob: Job? = null
    private var mediaInfoJob: Job? = null

    @Volatile private var npTitle: String? = null
    @Volatile private var npAlbum = ""
    @Volatile private var npArtist = ""
    @Volatile private var caller: String? = null
    @Volatile private var callState: DashCommands.CallState = DashCommands.CallState.NONE
    @Volatile private var echoText: String? = null
    @Volatile private var echoUntilMs: Long = 0L

    @Volatile private var navSnapshot: NavInfoSnapshot = NavInfoSnapshot()

    fun currentNavSnapshot(): NavInfoSnapshot = navSnapshot
    fun isVideoProjectionEnabled(): Boolean = videoProjectionEnabled

    /** Push the latest now-playing metadata; sent to the dash while streaming (null title = hide). */
    fun updateNowPlaying(title: String?, album: String, artist: String) {
        npTitle = title?.takeIf { it.isNotBlank() }
        npAlbum = album
        npArtist = artist
    }

    /** Push the current call caller name and state (null clears it). */
    fun updateCall(callerName: String?, incoming: Boolean = true) {
        val clean = callerName?.takeIf { it.isNotBlank() }
        caller = clean
        callState = when {
            clean == null -> DashCommands.CallState.NONE
            incoming -> DashCommands.CallState.RINGING
            else -> DashCommands.CallState.IN_CALL
        }
    }

    /** Reset nav glyph back to DEPART when loading a fresh route before the first GPS fix arrives. */
    fun resetNavForNewRoute() {
        navSnapshot = DashNavFormatter.initialSnapshot(activeProfile)
        AppLog.d(TAG) {
            "resetNavForNewRoute: primary=0x%02X, secondary=0x%02X".format(
                navSnapshot.maneuver,
                navSnapshot.secondaryManeuver,
            )
        }
    }

    /** Push explicit turn-by-turn figures; sent to the dash at 1 Hz. */
    fun updateNavInfo(
        maneuver: Int,
        primaryDist: Int,
        primaryUnit: Int,
        totalDist: Int,
        totalUnit: Int,
        etaHHMM: String? = null,
    ) {
        navSnapshot = navSnapshot.copy(
            maneuver = maneuver,
            primaryDist = primaryDist,
            primaryUnit = primaryUnit,
            totalDist = totalDist,
            totalUnit = totalUnit,
            etaHHMM = etaHHMM,
            active = true,
        )
    }

    /** Temporarily show the triggered joystick action name in the dash route-card title. */
    fun showActionEcho(label: String, durationMs: Long = ACTION_ECHO_MS) {
        if (!actionEchoEnabledProvider()) return
        val clean = label.trim().take(ACTION_ECHO_MAX_LEN)
        if (clean.isEmpty()) return
        echoText = clean
        echoUntilMs = timeSource.wallTimeMs() + durationMs
        if (isNavigationRunning()) {
            scope.launch(dispatchers.networking) {
                socket?.send(liveRouteCard(projectionOn = videoProjectionEnabled))
            }
        }
    }

    private fun effectiveDestinationName(): String =
        echoText?.takeIf { timeSource.wallTimeMs() < echoUntilMs } ?: destinationName

    private fun liveRouteCard(projectionOn: Boolean): ByteArray =
        DashNavFormatter.buildRouteCardPacket(
            profile = activeProfile,
            destinationName = effectiveDestinationName(),
            snapshot = navSnapshot,
            projectionOn = projectionOn,
            forceUnknownManeuver = debugOptions.forceUnknownManeuver,
        )

    // ── Public API ────────────────────────────────────────────────────────

    fun connect(ssid: String, network: Network? = null, hostname: String = "NavBeam") {
        if (_state.value != DashState.IDLE && _state.value != DashState.ERROR) return
        navEntryPace.sessionStarts()
        AppLog.i(TAG) { "connect() — network=$network" }
        AppLog.diag("session", "connect(hostnameLen=${hostname.length})")
        sessionJob = scope.launch(dispatchers.networking) { runSession(ssid, network, hostname) }
    }

    fun enableVideoProjection() {
        if (videoProjectionEnabled) return
        videoProjectionEnabled = true
        AppLog.i(TAG) { "Video projection enabled" }
        if (isNavigationRunning()) {
            launchProjectionHeartbeat()
            scope.launch(dispatchers.networking) {
                socket?.let { sock ->
                    sock.send(liveRouteCard(projectionOn = true))
                    if (navSnapshot.active) {
                        sock.send(
                            DashNavFormatter.buildActiveNavPacket(
                                profile = activeProfile,
                                snapshot = navSnapshot,
                                projectionOn = true,
                                forceUnknownManeuver = debugOptions.forceUnknownManeuver,
                            )
                        )
                    }
                }
            }
        }
    }

    fun disableVideoProjection() {
        if (!videoProjectionEnabled) return
        videoProjectionEnabled = false
        AppLog.i(TAG) { "Video projection disabled" }
        projHbJob?.cancel()
        projHbJob = null

        scope.launch(dispatchers.networking) {
            val profile = activeProfile
            socket?.let { sock ->
                runCatching { sock.send(DashCommands.projectionStop(profile)) }
                runCatching { sock.send(DashCommands.projectionOff(profile)) }
                if (isNavigationRunning()) {
                    sock.send(liveRouteCard(projectionOn = false))
                    if (navSnapshot.active) {
                        sock.send(
                            DashNavFormatter.buildActiveNavPacket(
                                profile = profile,
                                snapshot = navSnapshot,
                                projectionOn = false,
                                forceUnknownManeuver = debugOptions.forceUnknownManeuver,
                            )
                        )
                    }
                }
            }
        }
    }

    fun enterNavigation(projection: Boolean) {
        if (socket == null) return
        if (_state.value == DashState.IDLE || _state.value == DashState.ERROR) return

        if (isNavigationRunning()) {
            if (projection) enableVideoProjection() else disableVideoProjection()
            return
        }

        if (_state.value != DashState.CONNECTED) return

        if (projection) {
            enableVideoProjection()
            startVideoProjection()
        } else {
            disableVideoProjection()
            startNavigationOnly()
        }
    }

    private fun startVideoProjection() {
        val sock = socket ?: return
        navSnapshot = navSnapshot.copy(active = true)
        sessionJob?.cancel()
        sessionJob = scope.launch(dispatchers.networking) {
            try {
                enterNavMode(sock)
                _state.value = DashState.PROJECTING
                AppLog.i(TAG) { "PROJECTING" }
                AppLog.diag("session", "nav-mode kick sent — PROJECTING (waiting for video pipeline)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e(TAG, "Projection start failed", e)
                fail("Failed to start projection: ${e.message}")
            }
        }
    }

    private fun startNavigationOnly() {
        val sock = socket ?: return
        navSnapshot = navSnapshot.copy(active = true)
        sessionJob?.cancel()
        sessionJob = scope.launch(dispatchers.networking) {
            try {
                enterNavMode(sock)
                _state.value = DashState.STREAMING
                navEntryPace.streamStarts()
                AppLog.i(TAG) { "STREAMING (Navigation only)" }
                AppLog.diag("session", "nav-mode kick sent — STREAMING (Navigation only)")
                withContext(dispatchers.main) {
                    launchRouteCardKeepAlive()
                    launchNavInfo()
                    launchMediaInfo()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e(TAG, "Navigation start failed", e)
                fail("Failed to start navigation: ${e.message}")
            }
        }
    }

    fun stopNavigation() {
        if (_state.value != DashState.PROJECTING && _state.value != DashState.STREAMING) return

        _state.value = DashState.CONNECTED

        projHbJob?.cancel(); projHbJob = null
        routeCardJob?.cancel(); routeCardJob = null
        navInfoJob?.cancel(); navInfoJob = null
        mediaInfoJob?.cancel(); mediaInfoJob = null
        navSnapshot = navSnapshot.copy(active = false)

        scope.launch(dispatchers.networking) {
            val profile = activeProfile
            socket?.let {
                runCatching { it.send(DashCommands.projectionStop(profile)) }
                runCatching { it.send(DashCommands.projectionOff(profile)) }
            }
        }
    }

    fun startStreaming() {
        if (_state.value != DashState.PROJECTING) return
        _state.value = DashState.STREAMING
        navEntryPace.streamStarts()
        launchProjectionHeartbeat()
        launchRouteCardKeepAlive()
        launchNavInfo()
        launchMediaInfo()
    }

    fun sendRtp(data: ByteArray, length: Int) {
        socket?.sendRtp(data, length)
    }

    /** Immediately mutes the active socket if it was opened on [network], so sends cannot leak onto another Wi-Fi. */
    fun onNetworkLost(network: Network?) {
        silenceIfBoundTo(network)
    }

    internal fun silenceIfBoundTo(lost: Any?) {
        val sock = socket ?: return
        if (lost == null || sock.boundTo(lost)) {
            sock.networkLost()
        }
    }

    fun isSocketSilenced(): Boolean = socket?.isSilenced() == true

    /** Milliseconds since the last dash packet arrived, or null when never heard or socket is silenced. */
    fun heardAgoMs(): Long? {
        val last = lastRxMs
        if (last <= 0L || isSocketSilenced()) return null
        return (timeSource.wallTimeMs() - last).coerceAtLeast(0L)
    }

    /** Tears down an active stream whose outbound video stalled while the dash stayed alive so it can reconnect. */
    fun reportOutputStall(stalledMs: Long) {
        val current = _state.value
        if (current != DashState.STREAMING && current != DashState.PROJECTING) return
        val secs = String.format(java.util.Locale.US, "%.1f", stalledMs / 1000.0)
        AppLog.w(TAG, "Output watchdog: no video left phone for ${secs}s with dash alive — link lost")
        AppLog.diag("error", "output watchdog: stalled ${secs}s -> link lost")
        fail("Video stopped leaving the phone — reconnecting")
    }

    fun setReceiveTimeout(ms: Int) {
        socket?.setReceiveTimeout(ms)
    }

    fun getSocketMetrics(): Triple<Int, Int, Int>? = socket?.getAndResetMetrics()

    fun updateRouteCard(name: String) {
        destinationName = name.ifBlank { "NavBeam" }
        navSnapshot = navSnapshot.copy(active = false)
        if (isNavigationRunning()) {
            scope.launch(dispatchers.networking) {
                val sock = socket ?: return@launch
                val profile = activeProfile
                sock.send(liveRouteCard(projectionOn = videoProjectionEnabled))
                if (destinationName != "NavBeam") {
                    delay(100)
                    sock.send(DashCommands.navStart(profile))
                    delay(100)
                    sock.send(liveRouteCard(projectionOn = videoProjectionEnabled))
                }
            }
        }
    }

    fun disconnect() {
        sessionJob?.cancel(); sessionJob = null
        rxJob?.cancel(); projHbJob?.cancel(); routeCardJob?.cancel()
        heartbeatJob?.cancel(); navInfoJob?.cancel(); mediaInfoJob?.cancel()
        navSnapshot = navSnapshot.copy(active = false)
        val profile = activeProfile
        socket?.let {
            runCatching { it.send(DashCommands.projectionStop(profile)) }
            runCatching { it.send(DashCommands.projectionOff(profile)) }
            it.close()
        }
        socket = null
        _lowFuel.value = false
        _fuelRangeKm.value = null
        _state.value = DashState.IDLE
        AppLog.i(TAG) { "Disconnected" }
    }

    // ── Internal ──────────────────────────────────────────────────────────

    private suspend fun runSession(ssid: String, network: Network? = null, hostname: String = "NavBeam") {
        try {
            _state.value = DashState.CONNECTING
            val profile = activeProfile
            val sock = try {
                socketFactory(network, profile.network, profile.protocol).also { socket = it }
            } catch (e: BindException) {
                fail("Port in use (${e.message})")
                return
            }

            auth = DashAuth(ssid, profile)
            authConfirmed = false
            authRetries = 0
            loggedFirstAck = false
            lastRxMs = 0L

            launchReceiveLoop(sock)

            _state.value = DashState.AUTHENTICATING
            AppLog.i(TAG) { "Starting session handshake..." }

            val burst = DashCommands.initialBurst(profile, hostname)
            for ((idx, pkt) in burst.withIndex()) {
                sock.send(pkt)
                if (idx < burst.lastIndex && burstPauseMs > 0) delay(burstPauseMs)
            }

            val requiresAuth = activeProtocol.authType != "NONE"
            if (requiresAuth) {
                AppLog.diag("auth", "burst sent — waiting up to ${authTimeoutMs}ms for confirmation")
                AppLog.i(TAG) { "Waiting up to ${authTimeoutMs}ms for auth confirmation..." }
                val deadline = timeSource.wallTimeMs() + authTimeoutMs
                while (!authConfirmed && timeSource.wallTimeMs() < deadline) delay(100)

                if (!authConfirmed) {
                    fail("Auth timed out — no confirmation from display. Check SSID matches '$ssid'.")
                    return
                }
                AppLog.i(TAG) { "Authenticated" }
                AppLog.diag("auth", "authenticated — entering nav mode")

                sock.send(DashCommands.hostnameAnnounce(profile, hostname))
                if (burstPauseMs > 0) delay(burstPauseMs)
            } else {
                authConfirmed = true
                AppLog.diag("auth", "auth bypassed (authType=NONE)")
            }

            launchStatusHeartbeat(sock)
            _state.value = DashState.CONNECTED
            AppLog.i(TAG) { "CONNECTED" }
            AppLog.diag("session", "CONNECTED (heartbeat only)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e(TAG, "Session error", e)
            fail("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private suspend fun enterNavMode(sock: DashTransport) {
        val profile = activeProfile
        if (profile.commands.navContext.isNotEmpty()) {
            sock.send(DashCommands.navContext(profile)); delay(40)
        }
        if (profile.commands.emptyLists.isNotEmpty()) {
            sock.send(DashCommands.emptyLists(profile)); delay(40)
        }

        val pace = navEntryPace.entryStarts()
        val pauses = NavEntryPace.pausesMs(pace)
        val paceLabel = if (pace == NavEntryPace.Pace.QUICK) "fast (4x100 ms)" else "normal (100/500/500/500 ms)"
        AppLog.i(TAG) { "nav entry: $paceLabel" }
        AppLog.diag("session", "nav entry: $paceLabel")
        for (pauseMs in pauses) {
            sock.send(DashCommands.routeCard(profile, destinationName, projectionOn = false))
            delay(pauseMs)
        }
        if (videoProjectionEnabled) {
            sock.send(DashCommands.projectionFrame(profile)); delay(60)
        }
        if (profile.commands.navPlaceholder.isNotEmpty()) {
            sock.send(DashCommands.navPlaceholder(profile)); delay(10)
        }
        sock.send(DashCommands.navStart(profile)); delay(40)
        sock.send(DashCommands.routeCard(profile, destinationName, projectionOn = videoProjectionEnabled))
        AppLog.i(TAG) { "Nav mode kick sent" }
    }

    private fun launchReceiveLoop(sock: DashTransport) {
        rxJob = scope.launch(dispatchers.networking) {
            while (isActive) {
                val pkt = try {
                    sock.receive()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w(TAG, "RX loop stopped — socket error: ${e.message}")
                    AppLog.diag("error", "RX loop stopped — socket error: ${e.message}")
                    fail("Lost connection to dash")
                    break
                } ?: continue
                lastRxMs = timeSource.wallTimeMs()
                dispatchIncoming(pkt, sock)
            }
        }
    }

    private fun dispatchIncoming(pkt: ByteArray, sock: DashTransport) {
        val profile = activeProfile
        val cmd = profile.commands
        val tlvs = DashPacket.parseIncoming(pkt, profile.protocol.incomingHeaderOffset)
        val idrNotify = cmd.frameDecodedIdrNotify
        val pNotify = cmd.frameDecodedPNotify

        fun isTlvMatch(tlv: Tlv, spec: TlvSpec): Boolean =
            tlv.type == spec.type && tlv.sub == spec.sub &&
                (spec.value.isEmpty() || tlv.value.startsWithBytes(spec.value))

        val onlyAcks = tlvs.isNotEmpty() && tlvs.all { isTlvMatch(it, idrNotify) || isTlvMatch(it, pNotify) }
        if (!onlyAcks) AppLog.i(TAG) { "RX RAW (${pkt.size}B): ${pkt.toHexFull()}" }

        val maxAuthRetries = profile.protocol.maxAuthAttempts.coerceAtLeast(1)
        val isAuthPacketType = { t: Tlv ->
            (t.type == cmd.authModulusTag.type && t.sub == cmd.authModulusTag.sub) ||
                (t.type == cmd.authExponentTag.type && t.sub == cmd.authExponentTag.sub) ||
                (t.type == cmd.authStatusTag.type && t.sub == cmd.authStatusTag.sub)
        }

        var idrAckSent = false
        var pAckSent = false
        var buttonHandled = false
        for (tlv in tlvs) {
            if (isAuthPacketType(tlv)) {
                when (val ev = auth?.ingest(tlv)) {
                    is AuthEvent.SendKey -> {
                        AppLog.i(TAG) { "Got RSA pubkey — sending session key" }
                        AppLog.diag("auth", "RSA pubkey received -> sending session key")
                        sock.send(ev.packet)
                    }
                    AuthEvent.Confirmed -> authConfirmed = true
                    AuthEvent.Rejected -> {
                        authRetries++
                        AppLog.w(TAG, "Auth rejected — retry #$authRetries")
                        AppLog.diag("auth", "REJECTED — retry #$authRetries")
                        auth?.reset()
                        if (authRetries <= maxAuthRetries) sock.send(DashCommands.authRequest(profile))
                    }
                    else -> {}
                }
                continue
            }
            if (isTlvMatch(tlv, idrNotify)) {
                if (!idrAckSent) {
                    idrAckSent = true
                    if (!loggedFirstAck) {
                        loggedFirstAck = true
                        AppLog.diag("dash", "display DECODED first IDR — video accepted")
                    }
                    sock.send(DashCommands.frameDecodedIdr(profile))
                }
                continue
            }
            if (isTlvMatch(tlv, pNotify)) {
                if (!pAckSent) {
                    pAckSent = true
                    sock.send(DashCommands.frameDecodedP(profile))
                }
                continue
            }
            if (tlv.type == cmd.buttonEventTag.type && tlv.sub == cmd.buttonEventTag.sub && tlv.value.isNotEmpty()) {
                if (!buttonHandled) {
                    buttonHandled = true
                    val btn = tlv.value.last()
                    AppLog.i(TAG) {
                        "INPUT EVENT -> code 0x${(btn.toInt() and 0xFF).toString(16).uppercase()}  full=${tlv.value.toHexFull()}"
                    }
                    sock.send(DashCommands.buttonAck(profile, btn))
                    scope.launch(dispatchers.main) { onButton?.invoke(btn) }
                }
                continue
            }
            if (tlv.type == cmd.telemetryEncryptedType) {
                val key = auth?.sessionKey
                val plain = key?.let { aesDecryptCbc(tlv.value, it) }
                AppLog.i(TAG) {
                    "DASH TELEMETRY (enc) sub=0x%02X enc(%dB)=%s  dec=%s".format(
                        tlv.sub,
                        tlv.value.size,
                        tlv.value.toHexFull(),
                        plain?.toHexFull() ?: "<key=${key != null}; decrypt failed>",
                    )
                }
                continue
            }
            if (tlv.type == cmd.telemetryPlainType) {
                if (tlv.sub == 0x05 && tlv.value.isNotEmpty()) {
                    val active = when (tlv.value[0].toInt() and 0xFF) {
                        0x55 -> true
                        0xAA -> false
                        else -> null
                    }
                    if (active != null) {
                        val wasLow = _lowFuel.value
                        _lowFuel.value = active
                        AppLog.i(TAG) { "DASH FUEL lowFuel=$active (0C:05=0x%02X)".format(tlv.value[0].toInt() and 0xFF) }
                        if (active && !wasLow) {
                            scope.launch(dispatchers.main) { onLowFuel?.invoke() }
                        }
                    }
                    continue
                }
                if (tlv.sub == 0x07 && tlv.value.size == 2) {
                    val km = ((tlv.value[0].toInt() and 0xFF) shl 8) or (tlv.value[1].toInt() and 0xFF)
                    _fuelRangeKm.value = km
                    AppLog.i(TAG) { "DASH FUEL rangeKm=$km (0C:07)" }
                    continue
                }
                AppLog.i(TAG) {
                    "DASH TELEMETRY sub=0x%02X (%dB) val=%s"
                        .format(tlv.sub, tlv.value.size, tlv.value.toHexFull())
                }
                continue
            }
            AppLog.i(TAG) {
                "DASH EVENT type=0x%02X sub=0x%02X (%dB) val=%s"
                    .format(tlv.type, tlv.sub, tlv.value.size, tlv.value.toHexFull())
            }
        }
    }

    private fun ByteArray.startsWithBytes(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        for (i in prefix.indices) if (this[i] != prefix[i]) return false
        return true
    }

    private fun launchStatusHeartbeat(sock: DashTransport) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(dispatchers.networking) {
            var n = 0
            while (isActive) {
                val profile = activeProfile
                runCatching {
                    val effectiveCallState = if (!callerEnabledProvider() || callCardEnabledProvider()) {
                        DashCommands.CallState.NONE
                    } else {
                        callState
                    }
                    sock.send(DashCommands.heartbeat(profile, status = phoneStatusProvider(), callState = effectiveCallState))
                }
                if (n++ % 30 == 0) runCatching { sock.send(DashCommands.timeSync(profile)) }
                val now = timeSource.wallTimeMs()
                if ((_state.value == DashState.STREAMING || _state.value == DashState.CONNECTED) &&
                    lastRxMs > 0L && now - lastRxMs > rxWatchdogMs
                ) {
                    val silent = (now - lastRxMs) / 1000
                    AppLog.w(TAG, "RX watchdog: no display packets for ${silent}s — link lost")
                    AppLog.diag("error", "RX watchdog: display silent ${silent}s -> link lost")
                    fail("Display stopped responding — connection lost")
                    break
                }
                delay(1_000)
            }
        }
    }

    fun updateNavigation(state: NavigationState) {
        if (_state.value != DashState.STREAMING) return
        val formatted = DashNavFormatter.formatNavSnapshot(
            state = state,
            profile = activeProfile,
            nowWallMs = timeSource.wallTimeMs(),
        ) ?: return

        val nextM = state.maneuver.nextManeuver
        val secM = state.maneuver.secondaryManeuver
        AppLog.d(TAG) {
            "Navigation Update: " +
                "Primary: {type=${nextM?.type}, exit=${nextM?.roundaboutExit}, instr=\"${nextM?.instruction}\"} -> dashCode=0x%02X (dist=${formatted.primaryDist}). "
                    .format(formatted.maneuver) +
                "Secondary: {type=${secM?.type}, exit=${secM?.roundaboutExit}, instr=\"${secM?.instruction}\"} -> dashCode=0x%02X (dist=${formatted.secondaryDist}, unit=${formatted.secondaryUnit})"
                    .format(formatted.secondaryManeuver)
        }
        navSnapshot = formatted
    }

    private fun launchProjectionHeartbeat() {
        projHbJob?.cancel()
        if (!videoProjectionEnabled) return
        projHbJob = scope.launch(dispatchers.networking) {
            var cachedProfile: DashProfile? = null
            var cachedPkt: ByteArray? = null
            while (isActive && _state.value == DashState.STREAMING && videoProjectionEnabled) {
                val profile = activeProfile
                val existing = cachedPkt
                val pkt = if (existing != null && profile === cachedProfile) {
                    existing
                } else {
                    DashCommands.projectionFrame(profile).also {
                        cachedProfile = profile
                        cachedPkt = it
                    }
                }
                socket?.send(pkt)
                delay(projHbMs)
            }
        }
    }

    private fun launchRouteCardKeepAlive() {
        routeCardJob?.cancel()
        routeCardJob = scope.launch(dispatchers.networking) {
            var cachedProfile: DashProfile? = null
            var cachedDest: String? = null
            var cachedSnap: NavInfoSnapshot? = null
            var cachedProj = false
            var cachedPkt: ByteArray? = null
            while (isActive && _state.value == DashState.STREAMING) {
                val profile = activeProfile
                val dest = effectiveDestinationName()
                val snap = navSnapshot
                val proj = videoProjectionEnabled
                val existing = cachedPkt
                val pkt = if (existing != null &&
                    profile === cachedProfile &&
                    dest == cachedDest &&
                    snap == cachedSnap &&
                    proj == cachedProj
                ) {
                    existing
                } else {
                    DashNavFormatter.buildRouteCardPacket(
                        profile = profile,
                        destinationName = dest,
                        snapshot = snap,
                        projectionOn = proj,
                        forceUnknownManeuver = debugOptions.forceUnknownManeuver,
                    ).also {
                        cachedProfile = profile
                        cachedDest = dest
                        cachedSnap = snap
                        cachedProj = proj
                        cachedPkt = it
                    }
                }
                socket?.send(pkt)
                delay(routeCardMs)
            }
        }
    }

    private fun launchNavInfo() {
        navInfoJob?.cancel()
        navInfoJob = scope.launch(dispatchers.networking) {
            var cachedProfile: DashProfile? = null
            var cachedSnap: NavInfoSnapshot? = null
            var cachedProj = false
            var cachedPkt: ByteArray? = null
            while (isActive && _state.value == DashState.STREAMING) {
                val snap = navSnapshot
                if (!debugOptions.suppressNavInfo && snap.active) {
                    val profile = activeProfile
                    val proj = videoProjectionEnabled
                    val existing = cachedPkt
                    val pkt = if (existing != null &&
                        profile === cachedProfile &&
                        snap == cachedSnap &&
                        proj == cachedProj
                    ) {
                        existing
                    } else {
                        DashNavFormatter.buildActiveNavPacket(
                            profile = profile,
                            snapshot = snap,
                            projectionOn = proj,
                            forceUnknownManeuver = debugOptions.forceUnknownManeuver,
                        ).also {
                            cachedProfile = profile
                            cachedSnap = snap
                            cachedProj = proj
                            cachedPkt = it
                        }
                    }
                    socket?.send(pkt)
                }
                delay(routeCardMs)
            }
        }
    }

    private fun launchMediaInfo() {
        mediaInfoJob?.cancel()
        mediaInfoJob = scope.launch(dispatchers.networking) {
            var prevCaller: String? = null
            var loggedNp = false
            var loggedCall = false
            var cachedNpProfile: DashProfile? = null
            var cachedNpTitle: String? = null
            var cachedNpAlbum: String? = null
            var cachedNpArtist: String? = null
            var cachedNpPkt: ByteArray? = null
            while (isActive && _state.value == DashState.STREAMING) {
                val profile = activeProfile
                val c = if (!callerEnabledProvider() || callCardEnabledProvider()) null else caller
                val cs = callState
                when {
                    c != null -> {
                        runCatching { socket?.send(DashCommands.callState(profile, cs)) }
                        runCatching { socket?.send(DashCommands.callStateAfter(profile)) }
                        runCatching { socket?.send(DashCommands.callNotify(profile, c, auth?.sessionKey)) }
                        if (!loggedCall) {
                            loggedCall = true
                            AppLog.diag("media", "TX call card (active, state=$cs, encrypted=${auth?.sessionKey != null})")
                        }
                    }
                    prevCaller != null -> {
                        runCatching { socket?.send(DashCommands.callState(profile, DashCommands.CallState.NONE)) }
                        runCatching { socket?.send(DashCommands.callStateAfter(profile)) }
                        runCatching { socket?.send(DashCommands.callClear(profile)) }
                        loggedCall = false
                    }
                }
                prevCaller = c
                val title = npTitle
                if (title != null) {
                    val album = npAlbum
                    val artist = npArtist
                    val existing = cachedNpPkt
                    val pkt = if (existing != null &&
                        profile === cachedNpProfile &&
                        title == cachedNpTitle &&
                        album == cachedNpAlbum &&
                        artist == cachedNpArtist
                    ) {
                        existing
                    } else {
                        DashCommands.nowPlaying(profile, title, album, artist).also {
                            cachedNpProfile = profile
                            cachedNpTitle = title
                            cachedNpAlbum = album
                            cachedNpArtist = artist
                            cachedNpPkt = it
                        }
                    }
                    runCatching { socket?.send(pkt) }
                    if (!loggedNp) {
                        loggedNp = true
                        AppLog.diag("media", "TX now-playing (active)")
                    }
                }
                delay(routeCardMs)
            }
        }
    }

    private fun fail(msg: String) {
        AppLog.e(TAG, "ERROR — $msg")
        AppLog.diag("error", "session fail: $msg")
        navEntryPace.fell(msg)?.let { note ->
            AppLog.w(TAG, note)
            AppLog.diag("session", note)
        }
        rxJob?.cancel()
        heartbeatJob?.cancel()
        socket?.close()
        socket = null
        _state.value = DashState.ERROR
        onError?.invoke(msg)
    }

    private fun ByteArray.toHexFull(): String =
        joinToString(" ") { "%02X".format(it) }

    private fun aesDecryptCbc(ivAndCt: ByteArray, key: ByteArray): ByteArray? = runCatching {
        if (key.size != 32 || ivAndCt.size <= 16 || (ivAndCt.size - 16) % 16 != 0) return null
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(ivAndCt.copyOfRange(0, 16)),
        )
        cipher.doFinal(ivAndCt.copyOfRange(16, ivAndCt.size))
    }.getOrNull()
}
