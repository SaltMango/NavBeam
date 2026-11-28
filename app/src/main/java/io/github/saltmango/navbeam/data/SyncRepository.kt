package io.github.saltmango.navbeam.data

import android.content.Context
import io.github.saltmango.navbeam.core.NavBeamDb
import io.github.saltmango.navbeam.nav.data.SavedLocation
import io.github.saltmango.navbeam.nav.data.SavedRoute
import io.github.saltmango.navbeam.nav.data.SqliteSavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SqliteSavedRouteStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Transitional repository delegating saved places and offline routes to feature stores
 * (replaced by `nav/data/NavigationRepository.kt` in Batch 5).
 */
class SyncRepository private constructor(context: Context) {
    companion object {
        @Volatile private var instance: SyncRepository? = null
        fun get(context: Context): SyncRepository =
            instance ?: synchronized(this) {
                instance ?: SyncRepository(context.applicationContext).also { instance = it }
            }
    }

    private val db = NavBeamDb.get(context)
    private val placeStore = SqliteSavedPlaceStore(db)
    private val routeStore = SqliteSavedRouteStore(db)

    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()
    private fun bump() { _revision.update { it + 1 } }

    fun savedLocations(): List<SavedLocation> = placeStore.savedLocations()
    fun savedRoutes(): List<SavedRoute> = routeStore.savedRoutes()

    fun addSavedRoute(r: SavedRoute) {
        val route = if (r.sid.isBlank()) r.copy(sid = NavBeamDb.newSid()) else r
        routeStore.upsertSavedRoute(route)
        bump()
    }

    fun deleteSavedRoute(s: SavedRoute) {
        routeStore.deleteSavedRouteBySid(s.sid)
        bump()
    }

    fun addSaved(name: String, lat: Double, lng: Double, note: String) {
        val s = SavedLocation(sid = NavBeamDb.newSid(), name = name, lat = lat, lng = lng, note = note)
        placeStore.upsertSaved(s)
        bump()
    }

    fun renameSaved(s: SavedLocation, name: String, note: String) {
        placeStore.upsertSaved(s.copy(name = name, note = note))
        bump()
    }

    fun deleteSaved(s: SavedLocation) {
        placeStore.deleteSavedBySid(s.sid)
        bump()
    }
}
