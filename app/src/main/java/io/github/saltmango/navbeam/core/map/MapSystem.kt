package io.github.saltmango.navbeam.core.map

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouterSupport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Routes through a single provider with the caller's ordered stops. */
fun interface RouteProvider {
    suspend fun route(from: GeoPoint, stops: List<GeoPoint>): RouteOutcome
}

/** Key lookup is bound to one provider by the composition root. */
fun interface MapKeyStore {
    fun getKey(): String
}

data class MapSystemCapabilities(
    val requiresApiKey: Boolean,
    val supportsLiveTraffic: Boolean,
    val requiresOfflineZones: Boolean,
    val osmAttribution: String? = null,
    val verifyConfig: suspend (key: String) -> RouteOutcome,
)

/** Owns provider resources while selected and can be activated again after release. */
interface MapSystem {
    val mode: MapProviderMode
    val router: RouteProvider
    val search: PlacesSearchService
    val dashRenderer: DashMapRenderer
    val inAppMap: InAppMapRenderer
    val capabilities: MapSystemCapabilities

    fun activate() = Unit
    fun applyConfig() = Unit
    fun release() = dashRenderer.release()
}

/** Validates requests consistently before calling a blocking routing engine. */
internal fun validatedRouteProvider(
    dispatcher: CoroutineDispatcher,
    fetch: (GeoPoint, List<GeoPoint>) -> RouteOutcome,
): RouteProvider = RouteProvider { from, stops ->
    withContext(dispatcher) {
        when {
            stops.isEmpty() -> RouteOutcome.Failure(RouteError.INVALID_REQUEST, "No destination provided.")
            !RouterSupport.isValidPoint(from) || stops.any { !RouterSupport.isValidPoint(it) } ->
                RouteOutcome.Failure(RouteError.INVALID_REQUEST, "Invalid route coordinates.")
            else -> fetch(from, stops)
        }
    }
}
