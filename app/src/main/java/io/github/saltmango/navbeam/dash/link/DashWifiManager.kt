package io.github.saltmango.navbeam.dash.link

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PatternMatcher
import androidx.annotation.RequiresApi
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

enum class WifiConnStatus { IDLE, REQUESTING, CONNECTED, ERROR }

data class WifiState(
    val status: WifiConnStatus = WifiConnStatus.IDLE,
    val ssid: String = "",
    val error: String? = null,
)

/** Abstraction over dash Wi-Fi link operations for [io.github.saltmango.navbeam.dash.coordinator.DashConnectionCoordinator]. */
interface DashWifiPort {
    val isWifiEnabledFlow: Flow<Boolean>
    val state: StateFlow<WifiState>
    val network: Network?
    var onSsidResolved: ((String) -> Unit)?
    /** Called immediately when Android reports a dash network lost, before state or reconnect updates. */
    var onNetworkLost: ((Network) -> Unit)?
    /** Called each time a dash network becomes available (after [state] updates to [WifiConnStatus.CONNECTED]). */
    var onNetworkAvailable: (() -> Unit)?
    fun isWifiEnabled(): Boolean
    fun connect(ssid: String, password: String = "", prefixMatch: Boolean = false)
    fun findDashSsid(prefix: String): String?
    fun syncSuggestion(enabled: Boolean, ssid: String, password: String) = Unit
    fun disconnect()
}

/**
 * Programmatically connects to the dash Wi-Fi hotspot using
 * [WifiNetworkSpecifier] + [ConnectivityManager.requestNetwork].
 *
 * Exposes [network] so UDP sockets can be bound individually without breaking internet
 * access for routing/geocoding on cellular. Auto-reconnects on mid-ride link loss until
 * [disconnect] is called, backing off exponentially when a visible dash repeatedly refuses
 * joins and resetting after a sustained absence.
 */
class DashWifiManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
) : DashWifiPort {
    companion object {
        private const val TAG = "DashWifiManager"
        private const val ABSENCE_POLL_MS = 2_000L
        private const val PREFS_APPROVAL = "dash_wifi_approval"
        private const val KEY_APPROVED_SSIDS = "approved_ssids"
        private const val WifiManagerUnknownSsid = "<unknown ssid>"

        @SuppressLint("InlinedApi")
        internal const val CALLBACK_FLAGS_INCLUDE_LOCATION =
            ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO

        internal fun normalizeSsid(raw: String?): String =
            raw.orEmpty().trim().trim('"').let { if (it == WifiManagerUnknownSsid) "" else it }

        internal fun decodeWifiSsid(bytes: ByteArray?, fallbackToString: String?): String {
            if (bytes != null && bytes.isNotEmpty()) {
                val utf8 = bytes.toString(Charsets.UTF_8).let(::normalizeSsid)
                if (utf8.isNotBlank()) return utf8
            }
            return normalizeSsid(fallbackToString)
        }

        internal fun matchesSsid(candidate: String, pendingSsid: String, prefixMatch: Boolean): Boolean =
            candidate.isNotBlank() && pendingSsid.isNotBlank() &&
                if (prefixMatch) candidate.startsWith(pendingSsid) else candidate == pendingSsid

        internal fun buildNetworkRequest(specifier: WifiNetworkSpecifier): NetworkRequest =
            NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()
    }

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val approvalPrefs by lazy {
        context.applicationContext.getSharedPreferences(PREFS_APPROVAL, Context.MODE_PRIVATE)
    }

    override fun isWifiEnabled(): Boolean = wifi.isWifiEnabled

    override val isWifiEnabledFlow: Flow<Boolean> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == WifiManager.WIFI_STATE_CHANGED_ACTION) {
                    trySend(isWifiEnabled())
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION))
        trySend(isWifiEnabled())
        awaitClose { context.unregisterReceiver(receiver) }
    }

    private val _state = MutableStateFlow(WifiState())
    override val state: StateFlow<WifiState> = _state.asStateFlow()

    @Volatile override var network: Network? = null
        private set

    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var passiveLossCallback: ConnectivityManager.NetworkCallback? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refusalBackoff = RefusalBackoff()
    private var reconnectJob: Job? = null
    private var lossWatchJob: Job? = null
    @Volatile private var everConnected = false
    @Volatile private var joinedOnce = false
    @Volatile private var wantConnected = false
    @Volatile private var requestStartMs = 0L
    @Volatile private var requestTimeoutMs = JoinRefusalPolicy.CONNECT_TIMEOUT_MS
    @Volatile private var requestFirstApproval = false
    @Volatile private var quickRefusals = 0
    @Volatile private var pendingSsid = ""
    @Volatile private var pendingPassword = ""
    @Volatile private var pendingPrefix = false
    @Volatile private var resolvedSsid: String? = null

    override var onSsidResolved: ((String) -> Unit)? = null
    @Volatile override var onNetworkLost: ((Network) -> Unit)? = null
    @Volatile override var onNetworkAvailable: (() -> Unit)? = null

    private fun nowMs(): Long = timeSource.monotonicNanos() / 1_000_000L

    private fun readApprovedSsids(): Set<String>? = runCatching {
        approvalPrefs.getStringSet(KEY_APPROVED_SSIDS, emptySet())?.toSet().orEmpty()
    }.getOrNull()

    private fun rememberApprovedSsid(ssid: String) {
        if (ssid.isBlank() || !matchesSsid(ssid, pendingSsid, pendingPrefix)) return
        runCatching {
            val current = approvalPrefs.getStringSet(KEY_APPROVED_SSIDS, emptySet())?.toMutableSet() ?: mutableSetOf()
            if (current.add(ssid)) {
                approvalPrefs.edit().putStringSet(KEY_APPROVED_SSIDS, current).apply()
            }
        }.onFailure { e ->
            AppLog.w(TAG, "Failed to persist approved SSID: ${e.message}")
        }
    }

    override fun connect(ssid: String, password: String, prefixMatch: Boolean) {
        wantConnected = true
        everConnected = false
        joinedOnce = false
        quickRefusals = 0
        refusalBackoff.reset()
        lossWatchJob?.cancel()
        lossWatchJob = null
        pendingSsid = ssid
        pendingPassword = password
        pendingPrefix = prefixMatch
        resolvedSsid = null
        requestNetwork()
    }

    @SuppressLint("MissingPermission")
    override fun findDashSsid(prefix: String): String? = try {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val found = wm.scanResults
            .mapNotNull { scan ->
                val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    decodeWifiSsid(scan.wifiSsid?.bytes, scan.wifiSsid?.toString())
                } else {
                    @Suppress("DEPRECATION")
                    normalizeSsid(scan.SSID)
                }
                ssid.takeIf { it.isNotBlank() }
            }
            .firstOrNull { matchesSsid(it, prefix, prefixMatch = true) }
        if (found == null) {
            @Suppress("DEPRECATION")
            runCatching { wm.startScan() }
        }
        AppLog.i(TAG) { "Scan lookup for '$prefix*' -> ${found ?: "not found"}" }
        found
    } catch (e: Exception) {
        AppLog.w(TAG, "Scan lookup failed: ${e.message}")
        null
    }

    @SuppressLint("MissingPermission")
    override fun syncSuggestion(enabled: Boolean, ssid: String, password: String) {
        val cleanSsid = ssid.trim()
        if (!enabled || cleanSsid.isBlank()) {
            runCatching { wifi.removeNetworkSuggestions(emptyList()) }
                .onFailure { AppLog.w(TAG, "removeNetworkSuggestions failed: ${it.message}") }
            return
        }
        val suggestion = try {
            WifiNetworkSuggestion.Builder()
                .setSsid(cleanSsid)
                .apply { if (password.isNotBlank()) setWpa2Passphrase(password) }
                .build()
        } catch (e: Exception) {
            AppLog.w(TAG, "Invalid WifiNetworkSuggestion for '$cleanSsid': ${e.message}")
            return
        }
        runCatching {
            wifi.removeNetworkSuggestions(emptyList())
            val status = wifi.addNetworkSuggestions(listOf(suggestion))
            AppLog.i(TAG) { "Synced WifiNetworkSuggestion for '$cleanSsid' -> status=$status" }
        }.onFailure { e ->
            AppLog.w(TAG, "addNetworkSuggestions failed: ${e.message}")
        }
    }

    override fun disconnect() {
        AppLog.i(TAG) { "Disconnect requested" }
        wantConnected = false
        reconnectJob?.cancel()
        reconnectJob = null
        lossWatchJob?.cancel()
        lossWatchJob = null
        refusalBackoff.reset()
        quickRefusals = 0
        release()
        _state.value = WifiState()
    }

    private fun requestNetwork() {
        release()
        if (pendingSsid.isBlank()) {
            _state.value = WifiState(
                status = WifiConnStatus.ERROR,
                ssid = pendingSsid,
                error = "Dash Wi-Fi SSID/prefix is blank",
            )
            wantConnected = false
            return
        }
        val approved = readApprovedSsids()
        requestFirstApproval = !everConnected && JoinRefusalPolicy.needsApproval(approved, pendingSsid, pendingPrefix)
        requestTimeoutMs = JoinRefusalPolicy.timeoutForAttempt(everConnected, requestFirstApproval)
        requestStartMs = nowMs()
        AppLog.i(TAG) {
            "Requesting WiFi: '$pendingSsid' " +
                "(${if (pendingPrefix) "prefix" else "exact"}, password=${if (pendingPassword.isBlank()) "none" else "set"}, " +
                "timeout=${requestTimeoutMs}ms${if (requestFirstApproval) ", first approval" else ""})"
        }
        _state.value = WifiState(status = WifiConnStatus.REQUESTING, ssid = pendingSsid)

        if (useAlreadyConnectedNetwork()) return

        val request = try {
            val specBuilder = WifiNetworkSpecifier.Builder()
            if (pendingPrefix) specBuilder.setSsidPattern(PatternMatcher(pendingSsid, PatternMatcher.PATTERN_PREFIX))
            else specBuilder.setSsid(pendingSsid)
            if (pendingPassword.isNotBlank()) specBuilder.setWpa2Passphrase(pendingPassword)
            buildNetworkRequest(specBuilder.build())
        } catch (e: Exception) {
            AppLog.e(TAG, "Failed to build WiFi request: ${e.message}", e)
            _state.value = WifiState(
                status = WifiConnStatus.ERROR,
                ssid = pendingSsid,
                error = "${e.javaClass.simpleName}: ${e.message}",
            )
            wantConnected = false
            return
        }

        val cb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BikeCallback(CALLBACK_FLAGS_INCLUDE_LOCATION)
        } else {
            BikeCallback()
        }

        networkCallback = cb
        try {
            cm.requestNetwork(request, cb, mainHandler, requestTimeoutMs)
        } catch (e: Exception) {
            networkCallback = null
            AppLog.e(TAG, "requestNetwork threw: ${e.message}", e)
            _state.value = WifiState(
                status = WifiConnStatus.ERROR,
                ssid = pendingSsid,
                error = "${e.javaClass.simpleName}: ${e.message}",
            )
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun useAlreadyConnectedNetwork(): Boolean {
        val fallbackSsid = runCatching { normalizeSsid(wifi.connectionInfo?.ssid) }.getOrDefault("")
        for (candidate in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(candidate) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val candidateSsid = normalizeSsid((caps.transportInfo as? WifiInfo)?.ssid).ifBlank { fallbackSsid }
            if (!matchesSsid(candidateSsid, pendingSsid, pendingPrefix)) continue

            network = candidate
            resolvedSsid = candidateSsid
            everConnected = true
            joinedOnce = true
            quickRefusals = 0
            refusalBackoff.reset()
            lossWatchJob?.cancel()
            lossWatchJob = null
            reconnectJob?.cancel()
            watchAlreadyConnectedLoss(candidate)
            AppLog.i(TAG) { "Reusing already-connected WiFi  ssid='$candidateSsid' network=$candidate" }
            if (candidateSsid != pendingSsid) onSsidResolved?.invoke(candidateSsid)
            _state.value = WifiState(status = WifiConnStatus.CONNECTED, ssid = candidateSsid)
            onNetworkAvailable?.invoke()
            return true
        }
        return false
    }

    private fun watchAlreadyConnectedLoss(watchedNetwork: Network) {
        val watchRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                val reaction = NetworkLoss.ofWatcher(
                    lost = network,
                    watched = watchedNetwork,
                    held = this@DashWifiManager.network,
                    inForce = passiveLossCallback === this,
                )
                handleNetworkLoss(network, reaction)
            }
        }
        passiveLossCallback = cb
        runCatching { cm.registerNetworkCallback(watchRequest, cb) }
            .onFailure { passiveLossCallback = null }
    }

    private fun handleNetworkLoss(lost: Network, reaction: NetworkLoss.Reaction) {
        if (reaction.tellSockets) {
            runCatching { onNetworkLost?.invoke(lost) }
                .onFailure { e -> AppLog.w(TAG, "onNetworkLost callback failed: ${e.message}") }
        }
        if (!reaction.linkLost || !wantConnected) return
        val delayMs = refusalBackoff.pauseMs()
        AppLog.w(TAG, "WiFi link lost — reconnecting in ${delayMs}ms")
        this@DashWifiManager.network = null
        _state.value = WifiState(
            status = WifiConnStatus.REQUESTING,
            ssid = pendingSsid,
            error = "Link lost — reconnecting...",
        )
        scheduleReconnect()
        watchForAbsenceReset()
    }

    private inner class BikeCallback : ConnectivityManager.NetworkCallback {
        constructor() : super()

        @RequiresApi(Build.VERSION_CODES.S)
        constructor(flags: Int) : super(flags)

        override fun onAvailable(network: Network) {
            if (!wantConnected || networkCallback !== this) return
            this@DashWifiManager.network = network
            everConnected = true
            joinedOnce = true
            quickRefusals = 0
            refusalBackoff.reset()
            lossWatchJob?.cancel()
            lossWatchJob = null
            reconnectJob?.cancel()
            val resolved = resolveSsid(network).takeIf { it.isNotBlank() } ?: pendingSsid
            rememberApprovedSsid(resolved)
            AppLog.i(TAG) { "WiFi connected  ssid='$resolved' network=$network" }
            if (resolved.isNotBlank() && resolved != pendingSsid) onSsidResolved?.invoke(resolved)
            _state.value = WifiState(status = WifiConnStatus.CONNECTED, ssid = resolved)
            onNetworkAvailable?.invoke()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!wantConnected || networkCallback !== this) return
            val info = caps.transportInfo as? WifiInfo ?: return
            val ssid = normalizeSsid(info.ssid)
            if (ssid.isBlank() || ssid == resolvedSsid) return
            resolvedSsid = ssid
            rememberApprovedSsid(ssid)
            this@DashWifiManager.network = network
            AppLog.i(TAG) { "Resolved dash SSID: '$ssid'" }
            onSsidResolved?.invoke(ssid)
            _state.value = WifiState(status = WifiConnStatus.CONNECTED, ssid = ssid)
        }

        override fun onUnavailable() {
            if (networkCallback !== this) return
            networkCallback = null
            this@DashWifiManager.network = null
            if (!wantConnected) return
            val tookMs = (nowMs() - requestStartMs).coerceAtLeast(0L)
            if (everConnected) {
                val entries = readCachedScanEntries()
                val look = DashScanPolicy.look(entries, pendingSsid, pendingPrefix, nowMs())
                val prevPause = refusalBackoff.pauseMs()
                refusalBackoff.refused(look, nowMs())
                val nextPause = refusalBackoff.pauseMs()
                if (nextPause > prevPause) {
                    AppLog.diag(
                        "wifi",
                        "refused ${refusalBackoff.count()}x while visible (${look.sighting}) — backing off to ${nextPause / 1000}s",
                    )
                }
                AppLog.w(TAG, "WiFi unavailable mid-session (${tookMs}ms, scan=${look.sighting}) — retrying in ${nextPause}ms")
                _state.value = WifiState(
                    status = WifiConnStatus.REQUESTING,
                    ssid = pendingSsid,
                    error = "Dash WiFi lost — reconnecting...",
                )
                scheduleReconnect()
                watchForAbsenceReset()
                return
            }

            val entries = readCachedScanEntries()
            val now = nowMs()
            val seenInScan = DashScanPolicy.seenInScan(entries, pendingSsid, pendingPrefix, now)
            val approved = JoinRefusalPolicy.amongApproved(readApprovedSsids(), pendingSsid, pendingPrefix)
            val awaitingApproval = JoinRefusalPolicy.awaitingApproval(requestFirstApproval, joinedOnce, approved)
            quickRefusals = JoinRefusalPolicy.earlyInARow(quickRefusals, tookMs, requestTimeoutMs, awaitingApproval)
            val refusal = JoinRefusalPolicy.classifyInitialRefusal(
                seenInScan = seenInScan,
                tookMs = tookMs,
                timeoutMs = requestTimeoutMs,
                joinedBefore = joinedOnce,
                earlyInARow = quickRefusals,
                awaitingApproval = awaitingApproval,
            )
            val message = when (refusal) {
                JoinRefusalPolicy.InitialRefusal.CANCELLED_APPROVAL ->
                    "Connection request cancelled"
                JoinRefusalPolicy.InitialRefusal.DASH_STUCK ->
                    "Dash Wi-Fi appears stuck — restart the dash to reconnect"
                JoinRefusalPolicy.InitialRefusal.GONE_AFTER_JOIN ->
                    "Dash Wi-Fi '$pendingSsid' went away"
                JoinRefusalPolicy.InitialRefusal.NOT_FOUND ->
                    "Could not find dash Wi-Fi '$pendingSsid'"
                JoinRefusalPolicy.InitialRefusal.SEEN_NOT_JOINED ->
                    "Found '$pendingSsid' but could not join — check Wi-Fi password"
                JoinRefusalPolicy.InitialRefusal.UNKNOWN ->
                    "Could not connect to '$pendingSsid' — network not found or wrong password"
            }
            AppLog.w(TAG, "WiFi unavailable (${tookMs}ms) — seen=$seenInScan awaitingApproval=$awaitingApproval refusal=$refusal")
            AppLog.diag("wifi", "initial unavailable took=${tookMs}ms seen=$seenInScan awaitingApproval=$awaitingApproval refusal=$refusal")
            _state.value = WifiState(
                status = WifiConnStatus.ERROR,
                ssid = pendingSsid,
                error = message,
            )
            wantConnected = false
        }

        override fun onLost(network: Network) {
            val reaction = NetworkLoss.ofRequest(lost = network, held = this@DashWifiManager.network)
            handleNetworkLoss(network, reaction)
        }
    }

    @SuppressLint("MissingPermission")
    private fun readCachedScanEntries(): List<ScanEntry>? = try {
        wifi.scanResults.mapNotNull { scan ->
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                decodeWifiSsid(scan.wifiSsid?.bytes, scan.wifiSsid?.toString())
            } else {
                @Suppress("DEPRECATION")
                normalizeSsid(scan.SSID)
            }
            ssid.takeIf { it.isNotBlank() }?.let {
                ScanEntry(ssid = it, levelDbm = scan.level, timestampMs = scan.timestamp / 1_000L)
            }
        }
    } catch (e: Exception) {
        AppLog.w(TAG, "Cached scan read failed: ${e.message}")
        null
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        val delayMs = refusalBackoff.pauseMs()
        reconnectJob = scope.launch(dispatchers.io) {
            delay(delayMs)
            if (wantConnected && network == null) requestNetwork()
        }
    }

    /**
     * Reads cached scan results while backing off so an ignition cycle (absence >= 20 s)
     * resets refusal backoff and triggers an immediate reconnect instead of riding out the cap.
     */
    private fun watchForAbsenceReset() {
        if (lossWatchJob?.isActive == true) return
        lossWatchJob = scope.launch(dispatchers.io) {
            while (wantConnected && network == null) {
                delay(ABSENCE_POLL_MS)
                if (!wantConnected || network != null) break
                if (!refusalBackoff.isActive()) continue
                val entries = readCachedScanEntries()
                val now = nowMs()
                val look = DashScanPolicy.look(entries, pendingSsid, pendingPrefix, now)
                if (refusalBackoff.noteScan(look, now)) {
                    AppLog.diag("wifi", "dash absent >= ${RefusalBackoff.ABSENCE_RESET_MS / 1000}s — backoff reset, retrying now")
                    reconnectJob?.cancel()
                    requestNetwork()
                    break
                }
            }
        }
    }

    private fun resolveSsid(network: Network): String {
        val caps = cm.getNetworkCapabilities(network) ?: return ""
        val info = caps.transportInfo as? WifiInfo ?: return ""
        return normalizeSsid(info.ssid)
    }

    private fun release() {
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        networkCallback = null
        passiveLossCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        passiveLossCallback = null
        network = null
    }
}
