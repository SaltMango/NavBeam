package io.github.saltmango.navbeam.core

import android.content.Context
import io.github.saltmango.navbeam.media.CallController
import io.github.saltmango.navbeam.media.MediaInfoProvider
import io.github.saltmango.navbeam.nav.data.AndroidPlacesSearchService
import io.github.saltmango.navbeam.nav.data.NavigationRepository
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.data.RecentPlaceStore
import io.github.saltmango.navbeam.nav.data.SavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SavedRouteStore
import io.github.saltmango.navbeam.nav.data.SharedPrefsRecentPlaceStore
import io.github.saltmango.navbeam.nav.data.SqliteSavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SqliteSavedRouteStore
import io.github.saltmango.navbeam.nav.location.LocationTracker
import io.github.saltmango.navbeam.nav.routing.RouteRouter
import io.github.saltmango.navbeam.nav.voice.VoiceManager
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
    val recentPlaceStore: RecentPlaceStore by lazy { SharedPrefsRecentPlaceStore(appContext) }
    val rideStore: RideStore by lazy { SqliteRideStore(db) }

    val navigationRepository: NavigationRepository by lazy {
        NavigationRepository(
            placeStore = savedPlaceStore,
            routeStore = savedRouteStore,
            recentStore = recentPlaceStore,
            dispatchers = appDispatchers,
        )
    }

    val rideRepository: RideRepository by lazy {
        RideRepository(
            store = rideStore,
            resolveStartLocationName = RideRepository.geocoderResolver(appContext),
            scope = applicationScope,
            dispatchers = appDispatchers,
        )
    }

    val placesSearchService: PlacesSearchService by lazy {
        AndroidPlacesSearchService(appContext, appDispatchers)
    }

    val routeRouter: RouteRouter by lazy {
        RouteRouter(
            activeModeProvider = { MapsKeyManager.activeMode(appContext) },
            apiKeyProvider = { mode -> MapsKeyManager.getKey(appContext, mode) },
            dispatchers = appDispatchers,
        )
    }

    val locationTracker: LocationTracker by lazy {
        LocationTracker(appContext, applicationScope)
    }

    val voiceManager: VoiceManager by lazy { VoiceManager.get(appContext) }
    val mediaInfoProvider: MediaInfoProvider by lazy { MediaInfoProvider(appContext) }
    val callController: CallController by lazy { CallController(appContext) }
}
