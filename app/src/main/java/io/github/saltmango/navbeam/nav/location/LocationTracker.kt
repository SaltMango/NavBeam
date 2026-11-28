package io.github.saltmango.navbeam.nav.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.MotionProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * GPS position wrapper that selects the best available provider at construction
 * time and applies a two-layer jitter filter before publishing fixes:
 *
 *   1. Physics-based outlier gate (teleport / impossible-speed check).
 *   2. Adaptive accuracy-scaled displacement gate to suppress stationary GPS noise.
 */
class LocationTracker(
    private val context: Context,
    scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "LocationTracker"
        private const val GPS_STALE_MS = 10_000L
    }

    private val provider: LocationProvider = run {
        val available = GoogleApiAvailability.getInstance()
            .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        if (available) {
            AppLog.i(TAG) { "Using FusedLocationProvider" }
            FusedLocationProvider(context)
        } else {
            AppLog.i(TAG) { "Play Services unavailable — using AndroidLocationProvider" }
            AndroidLocationProvider(context)
        }
    }

    private val _location = MutableStateFlow<Location?>(null)
    val location = _location.asStateFlow()

    private var rejectStreak = 0
    @Volatile private var profileThresholdM = 5.0f

    init {
        scope.launch {
            provider.locations.collect { loc ->
                val cur = _location.value
                if (acceptFix(cur, loc) && passesJitterGate(cur, loc)) {
                    _location.value = loc
                    AppLog.d(TAG) { "fix ${loc.provider} acc=${loc.accuracy} (${loc.latitude},${loc.longitude})" }
                }
            }
        }
    }

    fun start() {
        AppLog.i("Location") { "Location START" }
        seedLastKnown()
        provider.start()
    }

    fun stop() {
        AppLog.i("Location") { "Location STOP" }
        provider.stop()
    }

    fun setProfile(profile: MotionProfile) {
        profileThresholdM = when (profile) {
            MotionProfile.HIGHWAY,
            MotionProfile.CITY         -> 1.5f
            MotionProfile.SLOW         -> 3.0f
            MotionProfile.STOPPED,
            MotionProfile.DISCONNECTED -> 5.0f
        }
        provider.setProfile(profile)
    }

    /** Best last-known fix without starting updates (for routing before connecting). */
    @SuppressLint("MissingPermission")
    fun lastKnown(): Location? = try {
        _location.value
            ?: with(context.getSystemService(Context.LOCATION_SERVICE) as LocationManager) {
                getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                    ?: getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)
            }
    } catch (_: Exception) {
        null
    }

    /**
     * Resolves current coordinates for UI map centering (last-known fix immediately if present,
     * followed by a fresh high-accuracy Play Services fix when available).
     */
    @SuppressLint("MissingPermission")
    fun requestCurrentLocation(onLocation: (Double, Double) -> Unit) {
        lastKnown()?.let { onLocation(it.latitude, it.longitude) }
        val available = GoogleApiAvailability.getInstance()
            .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        if (available) {
            runCatching {
                LocationServices.getFusedLocationProviderClient(context)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                    .addOnSuccessListener { fresh ->
                        if (fresh != null) {
                            onLocation(fresh.latitude, fresh.longitude)
                        }
                    }
            }
        }
    }

    private fun passesJitterGate(cur: Location?, loc: Location): Boolean {
        if (cur == null) return true
        // Allow updates every 4s so the engine/dash do not time out to "GPS lost" while stationary.
        val timeSinceLastMs = loc.time - cur.time
        if (timeSinceLastMs >= 4000L) {
            AppLog.d(TAG) { "jitter gate: allow update due to time freshness (${timeSinceLastMs}ms)" }
            return true
        }
        val threshold = maxOf(profileThresholdM, loc.accuracy * 0.5f)
        val displacement = cur.distanceTo(loc)
        if (displacement < threshold) {
            AppLog.d(TAG) { "jitter gate: skip displacement=${displacement}m threshold=${threshold}m" }
            return false
        }
        return true
    }

    private fun acceptFix(cur: Location?, loc: Location): Boolean {
        if (cur == null) { rejectStreak = 0; return true }
        val isGps = loc.provider == LocationManager.GPS_PROVIDER
        if (!isGps && cur.provider == LocationManager.GPS_PROVIDER &&
            loc.time - cur.time < GPS_STALE_MS
        ) return false
        if (loc.time < cur.time) return false
        val dt   = (loc.time - cur.time) / 1000.0
        val jump = cur.distanceTo(loc)
        if (dt > 0 && jump > 200f && jump / dt > 85.0) return reject()
        if (dt in 0.0..6.0 && rejectStreak < 3) {
            val plausibleSpeed = maxOf(cur.speed, loc.speed).coerceAtLeast(1f)
            val expected = plausibleSpeed * dt
            val noise    = (loc.accuracy + cur.accuracy)
            val gate     = expected + noise * 1.5 + 12f
            if (jump > gate && jump > 25f) return reject()
        }
        rejectStreak = 0
        return true
    }

    private fun reject(): Boolean { rejectStreak++; return false }

    @SuppressLint("MissingPermission")
    private fun seedLastKnown() {
        if (_location.value != null) return
        _location.value = lastKnown()
    }
}
