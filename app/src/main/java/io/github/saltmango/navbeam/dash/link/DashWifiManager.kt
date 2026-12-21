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
import android.os.Build
import android.os.PatternMatcher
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
        private const val CONNECT_TIMEOUT = 30_000
        private const val RECONNECT_DELAY = 4_000L
        private const val WifiManagerUnknownSsid = "<unknown ssid>"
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

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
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
        wm.scanResults
            .mapNotNull { scan ->
                val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    scan.wifiSsid?.toString()
                } else {
                    @Suppress("DEPRECATION")
                    scan.SSID
                }
                raw?.trim('"')?.takeIf { s -> s.isNotBlank() }
            }
            .firstOrNull { it.startsWith(prefix) }
            .also { found ->
                AppLog.i(TAG) { "Scan lookup for '$prefix*' -> ${found ?: "not found"}" }
            }
    } catch (e: Exception) {
        AppLog.w(TAG, "Scan lookup failed: ${e.message}")
        null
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
        AppLog.i(TAG) {
            "Requesting WiFi: '$pendingSsid' " +
                "(${if (pendingPrefix) "prefix" else "exact"}, password=${if (pendingPassword.isBlank()) "none" else "set"})"
        }
        _state.value = WifiState(status = WifiConnStatus.REQUESTING, ssid = pendingSsid)

        val specBuilder = WifiNetworkSpecifier.Builder()
        if (pendingPrefix) specBuilder.setSsidPattern(PatternMatcher(pendingSsid, PatternMatcher.PATTERN_PREFIX))
        else specBuilder.setSsid(pendingSsid)
        if (pendingPassword.isNotBlank()) specBuilder.setWpa2Passphrase(pendingPassword)

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .setNetworkSpecifier(specBuilder.build())
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                this@DashWifiManager.network = network
                everConnected = true
                reconnectJob?.cancel()
                val resolved = resolveSsid(network).takeIf { it.isNotBlank() } ?: pendingSsid
                AppLog.i(TAG) { "WiFi connected  ssid='$resolved' network=$network" }
                if (resolved.isNotBlank() && resolved != pendingSsid) onSsidResolved?.invoke(resolved)
                _state.value = WifiState(status = WifiConnStatus.CONNECTED, ssid = resolved)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val info = caps.transportInfo as? WifiInfo ?: return
                val ssid = info.ssid.orEmpty().trim('"')
                if (ssid.isBlank() || ssid == WifiManagerUnknownSsid) return
                if (ssid == resolvedSsid) return
                resolvedSsid = ssid
                this@DashWifiManager.network = network
                AppLog.i(TAG) { "Resolved dash SSID: '$ssid'" }
                onSsidResolved?.invoke(ssid)
                _state.value = WifiState(status = WifiConnStatus.CONNECTED, ssid = ssid)
            }

            override fun onUnavailable() {
                this@DashWifiManager.network = null
                if (everConnected && wantConnected) {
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
                AppLog.w(TAG, "WiFi link lost — reconnecting in ${RECONNECT_DELAY}ms")
                this@DashWifiManager.network = null
                _state.value = WifiState(
                    status = WifiConnStatus.REQUESTING,
                    ssid = pendingSsid,
                    error = "Link lost — reconnecting...",
                )
                if (wantConnected) scheduleReconnect()
            }
        }

        networkCallback = cb
        try {
            cm.requestNetwork(request, cb, CONNECT_TIMEOUT)
        } catch (e: Exception) {
            AppLog.e(TAG, "requestNetwork threw: ${e.message}", e)
            _state.value = WifiState(
                status = WifiConnStatus.ERROR,
                ssid = pendingSsid,
                error = "${e.javaClass.simpleName}: ${e.message}",
            )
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
        return info.ssid.orEmpty().trim('"').let { if (it == WifiManagerUnknownSsid) "" else it }
    }

    private fun release() {
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        networkCallback = null
        network = null
    }
}
