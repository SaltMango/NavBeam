package io.github.saltmango.navbeam.nav.data

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.NavBeamDb
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Navigation feature repository owning bookmarked places, offline saved routes,
 * and recent destinations. Kept strictly separate from `rides` to preserve an acyclic DAG.
 */
class NavigationRepository(
    private val placeStore: SavedPlaceStore,
    private val routeStore: SavedRouteStore,
    private val recentStore: RecentPlaceStore,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val sidGenerator: () -> String = NavBeamDb::newSid,
) {
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private fun bump() {
        _revision.update { it + 1 }
    }

    suspend fun savedLocations(): List<SavedLocation> =
        withContext(dispatchers.io) { placeStore.savedLocations() }

    suspend fun savedRoutes(): List<SavedRoute> =
        withContext(dispatchers.io) { routeStore.savedRoutes() }

    suspend fun recentLocations(): List<SharedLocation> =
        withContext(dispatchers.io) { recentStore.recentLocations() }

    suspend fun addRecent(loc: SharedLocation): List<SharedLocation> = withContext(dispatchers.io) {
        val list = recentStore.recentLocations().toMutableList()
        list.removeAll { it.lat == loc.lat && it.lng == loc.lng }
        list.add(0, loc)
        while (list.size > MAX_RECENTS) {
            list.removeAt(list.lastIndex)
        }
        recentStore.saveRecentLocations(list)
        list
    }

    suspend fun addSavedRoute(r: SavedRoute) = withContext(dispatchers.io) {
        val route = if (r.sid.isBlank()) r.copy(sid = sidGenerator()) else r
        routeStore.upsertSavedRoute(route)
        bump()
    }

    suspend fun deleteSavedRoute(s: SavedRoute) = withContext(dispatchers.io) {
        routeStore.deleteSavedRouteBySid(s.sid)
        bump()
    }

    suspend fun addSaved(name: String, lat: Double, lng: Double, note: String) = withContext(dispatchers.io) {
        val s = SavedLocation(sid = sidGenerator(), name = name, lat = lat, lng = lng, note = note)
        placeStore.upsertSaved(s)
        bump()
    }

    suspend fun renameSaved(s: SavedLocation, name: String, note: String) = withContext(dispatchers.io) {
        placeStore.upsertSaved(s.copy(name = name, note = note))
        bump()
    }

    suspend fun deleteSaved(s: SavedLocation) = withContext(dispatchers.io) {
        placeStore.deleteSavedBySid(s.sid)
        bump()
    }

    private companion object {
        const val MAX_RECENTS = 3
    }
}
