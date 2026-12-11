package io.github.saltmango.navbeam.nav.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.MotionProfile
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Platform [LocationManager] fallback for devices without Google Play Services
 * (e.g. GrapheneOS with sandboxed Play Services disabled).
 *
 * Uses GPS_PROVIDER for moving profiles and PASSIVE_PROVIDER for DISCONNECTED,
 * mirroring the behaviour of [FusedLocationProvider] as closely as the platform
 * API allows. Interval/distance parameters are mapped from [MotionProfile].
 */
class AndroidLocationProvider(context: Context) : LocationProvider {

    companion object {
        private const val TAG = "AndroidLocationProvider"
    }

    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @Volatile private var currentProfile: MotionProfile? = null
    @Volatile private var activeListener: LocationListener? = null

    override val locations: Flow<Location> = callbackFlow {
        val listener = LocationListener { loc ->
            AppLog.i("Location") { "GPS update: $loc" }
            trySend(loc)
        }
        activeListener = listener
        awaitClose {
            lm.removeUpdates(listener)
            activeListener = null
        }
    }

    override fun start() {
        val listener = activeListener ?: return
        AppLog.i(TAG) { "Starting platform updates (profile=${currentProfile ?: MotionProfile.STOPPED})" }
        registerListener(listener, currentProfile ?: MotionProfile.STOPPED)
    }

    override fun stop() {
        activeListener?.let {
            AppLog.i(TAG) { "Stopping platform updates" }
            lm.removeUpdates(it)
        }
        currentProfile = null
    }

    override fun setProfile(profile: MotionProfile) {
        if (profile == currentProfile) return
        val listener = activeListener ?: return
        currentProfile = profile
        if (profile == MotionProfile.DISCONNECTED) {
            lm.removeUpdates(listener)
        } else {
            registerListener(listener, profile)
        }
        AppLog.d(TAG) { "Profile -> $profile (platform fallback)" }
    }

    @SuppressLint("MissingPermission")
    private fun registerListener(listener: LocationListener, profile: MotionProfile) {
        val (provider, intervalMs, minDistM) = profileParams(profile)
        val enabledProviders = lm.allProviders
        val target = if (provider in enabledProviders) provider
        else LocationManager.GPS_PROVIDER.takeIf { it in enabledProviders }
            ?: LocationManager.NETWORK_PROVIDER.takeIf { it in enabledProviders }
            ?: return

        runCatching {
            lm.requestLocationUpdates(target, intervalMs, minDistM, listener, Looper.getMainLooper())
        }.onFailure {
            AppLog.w(TAG, "requestLocationUpdates failed for $profile / $target: ${it.message}")
        }
    }

    /** Map [MotionProfile] -> (provider, minTimeMs, minDistM). */
    private fun profileParams(profile: MotionProfile): Triple<String, Long, Float> = when (profile) {
        MotionProfile.HIGHWAY      -> Triple(LocationManager.GPS_PROVIDER,     250L,   0f)
        MotionProfile.CITY         -> Triple(LocationManager.GPS_PROVIDER,     500L,   0f)
        MotionProfile.SLOW         -> Triple(LocationManager.GPS_PROVIDER,     500L,   0f)
        MotionProfile.STOPPED      -> Triple(LocationManager.GPS_PROVIDER,     1_000L, 0f)
        MotionProfile.DISCONNECTED -> Triple(LocationManager.PASSIVE_PROVIDER, 0L,     0f)
    }
}
