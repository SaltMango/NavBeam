package io.github.saltmango.navbeam.nav.location

import android.location.Location
import io.github.saltmango.navbeam.core.MotionProfile
import kotlinx.coroutines.flow.Flow

/**
 * Common contract for location providers.
 *
 * Two implementations exist:
 *   • [FusedLocationProvider]   — Google Play Services (preferred)
 *   • [AndroidLocationProvider] — platform LocationManager fallback
 *
 * The active provider is selected once in [LocationTracker] based on
 * Play Services availability and never swapped at runtime.
 */
interface LocationProvider {
    /** Hot [Flow] of accepted location fixes. Starts emitting after [start]. */
    val locations: Flow<Location>

    /** Begin requesting location updates. Safe to call multiple times. */
    fun start()

    /** Stop updates and free all resources. */
    fun stop()

    /**
     * Switch to the pre-configured request parameters for [profile].
     *
     * Implementations MUST be idempotent: if [profile] == currentProfile,
     * return immediately without re-registering the listener.
     */
    fun setProfile(profile: MotionProfile)
}
