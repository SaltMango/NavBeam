package io.github.saltmango.navbeam.system.google_shared

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.URL

/** Opens HTTP connections, allowing Google API requests to bind to a validated internet [Network]. */
fun interface GoogleUrlConnectionFactory {
    fun open(url: String): HttpURLConnection
}

internal object GoogleHttpTransport {
    fun findValidatedInternetNetwork(cm: ConnectivityManager?): Network? {
        cm ?: return null
        val active = cm.activeNetwork
        if (active != null && isValidatedInternet(cm, active)) {
            return active
        }
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { network -> isValidatedInternet(cm, network) }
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
