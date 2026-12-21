package io.github.saltmango.navbeam.rides

import android.content.Context
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.NavBeamDb
import io.github.saltmango.navbeam.nav.data.AndroidGeocoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns recorded ride persistence and start-location reverse geocoding independently of
 * navigation routes/places so the nav and rides packages remain decoupled.
 */
class RideRepository(
    private val store: RideStore,
    private val resolveStartLocationName: suspend (lat: Double, lng: Double) -> String?,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
) {
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()

    fun rides(): List<Ride> = store.rides()

    /**
     * Persist a finished ride asynchronously on [scope] so the write survives ViewModel teardown
     * while optional reverse geocoding resolves off the main thread.
     */
    fun addRide(r: Ride) {
        scope.launch(dispatchers.io) {
            val resolvedRide = if (r.startLocationName.isNullOrBlank()) {
                val resolvedName = runCatching { resolveStartLocationName(r.startLat, r.startLng) }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: "Unknown Location"
                r.copy(startLocationName = resolvedName)
            } else {
                r
            }
            store.upsertRide(resolvedRide)
            _revision.update { it + 1 }
        }
    }

    fun deleteRide(r: Ride) {
        store.deleteRideBySid(r.sid)
        _revision.update { it + 1 }
    }

    companion object {
        fun geocoderResolver(
            context: Context,
            dispatchers: AppDispatchers = AppDispatchers,
        ): suspend (Double, Double) -> String? {
            val app = context.applicationContext
            return { lat, lng ->
                AndroidGeocoder.reverse(app, lat, lng, dispatchers)
            }
        }

        fun createFallback(context: Context): RideRepository {
            val app = context.applicationContext
            return RideRepository(
                store = SqliteRideStore(NavBeamDb.get(app)),
                resolveStartLocationName = geocoderResolver(app, AppDispatchers),
                scope = CoroutineScope(SupervisorJob() + AppDispatchers.io),
                dispatchers = AppDispatchers,
            )
        }
    }
}
