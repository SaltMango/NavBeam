package io.github.saltmango.navbeam.core

import android.content.Context
import io.github.saltmango.navbeam.media.CallController
import io.github.saltmango.navbeam.media.MediaInfoProvider
import io.github.saltmango.navbeam.nav.data.SavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SavedRouteStore
import io.github.saltmango.navbeam.nav.data.SqliteSavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SqliteSavedRouteStore
import io.github.saltmango.navbeam.rides.RideRepository
import io.github.saltmango.navbeam.rides.RideStore
import io.github.saltmango.navbeam.rides.SqliteRideStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/**
 * Manual dependency graph owned by [io.github.saltmango.navbeam.NavBeamApplication].
 * Holds process-wide dispatchers, scopes, SQLite stores, and feature repositories without Hilt.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val appDispatchers: AppDispatchers = AppDispatchers
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + appDispatchers.default)
    val timeSource: TimeSource = AndroidTimeSource

    val db: NavBeamDb by lazy { NavBeamDb.get(appContext) }
    val savedPlaceStore: SavedPlaceStore by lazy { SqliteSavedPlaceStore(db) }
    val savedRouteStore: SavedRouteStore by lazy { SqliteSavedRouteStore(db) }
    val rideStore: RideStore by lazy { SqliteRideStore(db) }

    val rideRepository: RideRepository by lazy {
        RideRepository(
            store = rideStore,
            resolveStartLocationName = RideRepository.geocoderResolver(appContext),
            scope = applicationScope,
            dispatchers = appDispatchers,
        )
    }

    val mediaInfoProvider: MediaInfoProvider by lazy { MediaInfoProvider(appContext) }
    val callController: CallController by lazy { CallController(appContext) }
}
