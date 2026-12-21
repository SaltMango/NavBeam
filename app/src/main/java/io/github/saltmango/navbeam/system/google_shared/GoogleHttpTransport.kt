package io.github.saltmango.navbeam.system.google_shared

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/** Opens HTTP connections, allowing Google API requests to bind to a validated internet [Network]. */
fun interface GoogleUrlConnectionFactory {
    fun open(url: String): HttpURLConnection
}

internal object GoogleHttpTransport {
    private val trackedStates = Collections.synchronizedMap(WeakHashMap<ConnectivityManager, MutableSet<Network>>())

    fun findValidatedInternetNetwork(cm: ConnectivityManager?): Network? {
        cm ?: return null
        val active = cm.activeNetwork
        if ((active != null) && isValidatedInternet(cm, active)) {
            return active
        }
        val tracked = ensureNetworkTracking(cm)
        val iterator = tracked.iterator()
        while (iterator.hasNext()) {
            val network = iterator.next()
            if (isValidatedInternet(cm, network)) {
                return network
            }
            iterator.remove()
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            return cm.allNetworks.firstOrNull { network -> isValidatedInternet(cm, network) }
        }
        return null
    }

    private fun ensureNetworkTracking(cm: ConnectivityManager): MutableSet<Network> {
        synchronized(trackedStates) {
            trackedStates[cm]?.let { return it }
            val networks = ConcurrentHashMap.newKeySet<Network>()
            trackedStates[cm] = networks
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    networks.add(network)
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ) {
                        networks.add(network)
                    } else {
                        networks.remove(network)
                    }
                }

                override fun onLost(network: Network) {
                    networks.remove(network)
                }
            }
            runCatching { cm.registerNetworkCallback(request, callback) }
            return networks
        }
    }

    private fun isValidatedInternet(cm: ConnectivityManager, network: Network): Boolean {
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * Routes Google API requests over a validated internet network (e.g. cellular) so they continue
     * working while a dash Wi-Fi specifier network without internet is active.
     */
    fun forContext(context: Context): GoogleUrlConnectionFactory {
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        cm?.let(::ensureNetworkTracking)
        return GoogleUrlConnectionFactory { urlString ->
            val url = URL(urlString)
            val net = findValidatedInternetNetwork(cm)
            (net?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        }
    }

    val defaultFactory = GoogleUrlConnectionFactory { urlString ->
        URL(urlString).openConnection() as HttpURLConnection
    }
}
