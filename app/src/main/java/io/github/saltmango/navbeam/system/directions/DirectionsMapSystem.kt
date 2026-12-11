package io.github.saltmango.navbeam.system.directions

import android.content.Context
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.core.map.MapKeyStore
import io.github.saltmango.navbeam.core.map.MapSystem
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.system.google_shared.GoogleAndroidHeaders
import io.github.saltmango.navbeam.system.google_shared.GoogleHttpTransport
import io.github.saltmango.navbeam.system.google_shared.GoogleMapFeatures
import io.github.saltmango.navbeam.system.google_shared.GoogleMapSupport
import kotlinx.coroutines.CoroutineScope

/** Binds Google map services to the Directions endpoint and its own key. */
internal class DirectionsMapSystem(
    keys: MapKeyStore,
    dispatchers: AppDispatchers,
    features: GoogleMapFeatures,
    fetch: (String, GeoPoint, List<GeoPoint>) -> RouteOutcome = { key, from, stops ->
        GoogleDirectionsRouter.fetch(key, from, stops)
    },
) : MapSystem by GoogleMapSupport(MapProviderMode.DIRECTIONS, keys, dispatchers, features, fetch) {
    constructor(
        context: Context,
        keys: MapKeyStore,
        scope: CoroutineScope,
        dispatchers: AppDispatchers,
        timeSource: TimeSource,
        routeOptionsProvider: () -> RouteOptions = { RouteOptions() },
    ) : this(
        keys,
        dispatchers,
        GoogleMapFeatures(context, MapProviderMode.DIRECTIONS, keys, scope, dispatchers, timeSource),
        buildFetch(context, routeOptionsProvider),
    )

    private companion object {
        fun buildFetch(
            context: Context,
            routeOptionsProvider: () -> RouteOptions,
        ): (String, GeoPoint, List<GeoPoint>) -> RouteOutcome {
            val androidIdentity = GoogleAndroidHeaders.resolve(context)
            val connectionFactory = GoogleHttpTransport.forContext(context)
            return { key, from, stops ->
                GoogleDirectionsRouter.fetch(
                    apiKey = key,
                    from = from,
                    stops = stops,
                    androidIdentity = androidIdentity,
                    options = routeOptionsProvider(),
                    connectionFactory = connectionFactory,
                )
            }
        }
    }
}
