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
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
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
 * [disconnect] is called.
 */
class DashWifiManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers = AppDispatchers,
) : DashWifiPort {
    companion object {
        private const val TAG = "DashWifiManager"
        private const val CONNECT_TIMEOUT = 45_000
        private const val RECONNECT_DELAY = 4_000L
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
    private var reconnectJob: Job? = null
    private var everConnected = false
    private var wantConnected = false
    private var pendingSsid = ""
    private var pendingPassword = ""
    private var pendingPrefix = false
    private var resolvedSsid: String? = null

    override var onSsidResolved: ((String) -> Unit)? = null

    override fun connect(ssid: String, password: String, prefixMatch: Boolean) {
        wantConnected = true
        everConnected = false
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
        AppLog.i(TAG) {
            "Requesting WiFi: '$pendingSsid' " +
                "(${if (pendingPrefix) "prefix" else "exact"}, password=${if (pendingPassword.isBlank()) "none" else "set"})"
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
            cm.requestNetwork(request, cb, mainHandler, CONNECT_TIMEOUT)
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
            reconnectJob?.cancel()
            watchAlreadyConnectedLoss(candidate)
            AppLog.i(TAG) { "Reusing already-connected WiFi  ssid='$candidateSsid' network=$candidate" }
            if (candidateSsid != pendingSsid) onSsidResolved?.invoke(candidateSsid)
            _state.value = WifiState(status = WifiConnStatus.CONNECTED, ssid = candidateSsid)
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
                if (passiveLossCallback !== this || network != watchedNetwork || !wantConnected) return
                AppLog.w(TAG, "Already-connected WiFi link lost — reconnecting in ${RECONNECT_DELAY}ms")
                this@DashWifiManager.network = null
                _state.value = WifiState(
                    status = WifiConnStatus.REQUESTING,
                    ssid = pendingSsid,
                    error = "Link lost — reconnecting...",
                )
                scheduleReconnect()
            }
        }
        passiveLossCallback = cb
        runCatching { cm.registerNetworkCallback(watchRequest, cb) }
            .onFailure { passiveLossCallback = null }
    }

    private inner class BikeCallback : ConnectivityManager.NetworkCallback {
        constructor() : super()

        @RequiresApi(Build.VERSION_CODES.S)
        constructor(flags: Int) : super(flags)

        override fun onAvailable(network: Network) {
            if (!wantConnected || networkCallback !== this) return
            this@DashWifiManager.network = network
            everConnected = true
            reconnectJob?.cancel()
            val resolved = resolveSsid(network).takeIf { it.isNotBlank() } ?: pendingSsid
            AppLog.i(TAG) { "WiFi connected  ssid='$resolved' network=$network" }
            if (resolved.isNotBlank() && resolved != pendingSsid) onSsidResolved?.invoke(resolved)
            _state.value = WifiState(status = WifiConnStatus.CONNECTED, ssid = resolved)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!wantConnected || networkCallback !== this) return
            val info = caps.transportInfo as? WifiInfo ?: return
            val ssid = normalizeSsid(info.ssid)
            if (ssid.isBlank() || ssid == resolvedSsid) return
            resolvedSsid = ssid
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
            if (everConnected) {
                AppLog.w(TAG, "WiFi unavailable mid-session — dash AP missing, retrying in ${RECONNECT_DELAY}ms")
                _state.value = WifiState(
                    status = WifiConnStatus.REQUESTING,
                    ssid = pendingSsid,
                    error = "Dash WiFi lost — reconnecting...",
                )
                scheduleReconnect()
                return
            }
            AppLog.w(TAG, "WiFi unavailable — SSID not found or user declined")
            _state.value = WifiState(
                status = WifiConnStatus.ERROR,
                ssid = pendingSsid,
                error = "Could not connect to '$pendingSsid' — network not found or wrong password",
            )
            wantConnected = false
        }

        override fun onLost(network: Network) {
            if (!wantConnected || networkCallback !== this) return
            AppLog.w(TAG, "WiFi link lost — reconnecting in ${RECONNECT_DELAY}ms")
            this@DashWifiManager.network = null
            _state.value = WifiState(
                status = WifiConnStatus.REQUESTING,
                ssid = pendingSsid,
                error = "Link lost — reconnecting...",
            )
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch(dispatchers.io) {
            delay(RECONNECT_DELAY)
            if (wantConnected) requestNetwork()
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
