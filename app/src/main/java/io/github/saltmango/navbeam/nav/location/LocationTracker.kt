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
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MotionProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class LocationSample(
    val provider: String?,
    val latitude: Double,
    val longitude: Double,
    val speedMps: Float,
    val hasSpeed: Boolean,
    val accuracy: Float,
    val timeMs: Long,
)

/**
 * Pure-Kotlin two-layer fix gate:
 *   1. Physics-based outlier rejection (keeps both GPS and Fused providers eligible).
 *   2. Stationary jitter gate (automatically bypassed when moving so high-speed fixes are never dropped).
 */
internal class LocationFixFilter {
    companion object {
        private const val TAG = "LocationTracker"
        private const val GPS_STALE_MS = 10_000L
        private const val MOVING_SPEED_MPS = 1.5f
        private const val STATIONARY_HEARTBEAT_MS = 4_000L
    }

    private var rejectStreak = 0
    @Volatile var profileThresholdM = 5.0f
        private set

    fun setProfile(profile: MotionProfile) {
        profileThresholdM = when (profile) {
            MotionProfile.HIGHWAY,
            MotionProfile.CITY         -> 1.5f
            MotionProfile.SLOW         -> 3.0f
            MotionProfile.STOPPED,
            MotionProfile.DISCONNECTED -> 5.0f
        }
    }

    fun shouldAccept(cur: LocationSample?, loc: LocationSample): Boolean =
        acceptFix(cur, loc) && passesJitterGate(cur, loc)

    private fun passesJitterGate(cur: LocationSample?, loc: LocationSample): Boolean {
        if (cur == null) return true
        // Never suppress fixes while moving; accuracy-scaled thresholds drop 2-4 Hz highway/city fixes.
        if ((loc.hasSpeed && loc.speedMps >= MOVING_SPEED_MPS) ||
            (cur.hasSpeed && cur.speedMps >= MOVING_SPEED_MPS)
        ) {
            return true
        }
        // Allow stationary heartbeats every 4 s so the engine does not mark GPS lost.
        val timeSinceLastMs = loc.timeMs - cur.timeMs
        if (timeSinceLastMs >= STATIONARY_HEARTBEAT_MS) {
            return true
        }
        val threshold = maxOf(profileThresholdM, loc.accuracy * 0.5f)
        val displacement = GeoPoint.distMeters(
            GeoPoint(cur.latitude, cur.longitude),
            GeoPoint(loc.latitude, loc.longitude),
        )
        if (displacement < threshold) {
            AppLog.d(TAG) { "jitter gate: skip displacement=${displacement}m threshold=${threshold}m" }
            return false
        }
        return true
    }

    private fun acceptFix(cur: LocationSample?, loc: LocationSample): Boolean {
        if (cur == null) { rejectStreak = 0; return true }
        val isPrimary = isPrimaryProvider(loc.provider)
        val curIsPrimary = isPrimaryProvider(cur.provider)
        if (!isPrimary && curIsPrimary && loc.timeMs - cur.timeMs < GPS_STALE_MS) return false
        if (loc.timeMs < cur.timeMs) return false
        val dt = (loc.timeMs - cur.timeMs) / 1000.0
        val jump = GeoPoint.distMeters(
            GeoPoint(cur.latitude, cur.longitude),
            GeoPoint(loc.latitude, loc.longitude),
        )
        if (dt > 0 && jump > 200.0 && jump / dt > 85.0) return reject()
        if (dt in 0.0..6.0 && rejectStreak < 3) {
            val plausibleSpeed = maxOf(cur.speedMps, loc.speedMps).coerceAtLeast(1f)
            val expected = plausibleSpeed * dt
            val noise = loc.accuracy + cur.accuracy
            val gate = expected + noise * 1.5 + 12.0
            if (jump > gate && jump > 25.0) return reject()
        }
        rejectStreak = 0
        return true
    }

    private fun isPrimaryProvider(provider: String?): Boolean =
        provider == LocationManager.GPS_PROVIDER || provider == "fused"

    private fun reject(): Boolean { rejectStreak++; return false }
}

/**
 * GPS position wrapper that selects the best available provider at construction
 * time and applies [LocationFixFilter] before publishing fixes.
 */
class LocationTracker internal constructor(
    private val context: Context,
    scope: CoroutineScope,
    providerOverride: LocationProvider?,
) {
    constructor(context: Context, scope: CoroutineScope) : this(context, scope, null)

    companion object {
        private const val TAG = "LocationTracker"
    }

    private val provider: LocationProvider = providerOverride ?: run {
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

    private val filter = LocationFixFilter()

    init {
        scope.launch {
            provider.locations.collect { loc ->
                val cur = _location.value
                if (filter.shouldAccept(cur?.toSample(), loc.toSample())) {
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
        filter.setProfile(profile)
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

    @SuppressLint("MissingPermission")
    private fun seedLastKnown() {
        if (_location.value != null) return
        _location.value = lastKnown()
    }

    private fun Location.toSample(): LocationSample = LocationSample(
        provider = provider,
        latitude = latitude,
        longitude = longitude,
        speedMps = speed,
        hasSpeed = hasSpeed(),
        accuracy = accuracy,
        timeMs = time,
    )
}
