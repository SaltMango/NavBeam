package io.github.saltmango.navbeam.system.osm

import android.content.Context
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.core.map.DashMapRenderer
import io.github.saltmango.navbeam.core.map.InAppMapRenderer
import io.github.saltmango.navbeam.core.map.MapSystem
import io.github.saltmango.navbeam.core.map.MapSystemCapabilities
import io.github.saltmango.navbeam.core.map.validatedRouteProvider
import io.github.saltmango.navbeam.dash.render.TileDashMapRenderer
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import kotlinx.coroutines.CoroutineScope
import org.mapsforge.map.android.graphics.AndroidGraphicFactory

/** Owns offline routing, POI search, and both Mapsforge rendering surfaces. */
internal class OsmMapSystem(
    val zoneStore: OfflineZoneStore,
    override val search: PlacesSearchService,
    override val dashRenderer: DashMapRenderer,
    override val inAppMap: InAppMapRenderer,
    dispatchers: AppDispatchers,
    fetch: (GeoPoint, List<GeoPoint>) -> RouteOutcome,
) : MapSystem {
    override val mode = MapProviderMode.OSM
    override val router = validatedRouteProvider(dispatchers.io, fetch)
    override val capabilities = CAPABILITIES

    override fun activate() = dashRenderer.activate()

    companion object {
        private val CAPABILITIES = MapSystemCapabilities(
            requiresApiKey = false,
            supportsLiveTraffic = false,
            requiresOfflineZones = true,
            osmAttribution = OsmAttribution.DASH_BADGE,
        ) {
            RouteOutcome.Failure(RouteError.INVALID_REQUEST, "OSM does not require an API key.")
        }

        fun create(
            context: Context,
            scope: CoroutineScope,
            dispatchers: AppDispatchers,
            timeSource: TimeSource,
            appVersion: String,
            appVersionCode: Int,
            biasLocationProvider: () -> GeoPoint?,
        ): OsmMapSystem {
            AndroidGraphicFactory.createInstance(context.applicationContext)
            val zones = AndroidOfflineZoneManager(context, scope, dispatchers, timeSource, appVersion)
            val router = OsmBrouterRouter(context, zones, appVersionCode)
            val poiSearch = OfflinePoiSearchService(zones, dispatchers, biasLocationProvider)
            return OsmMapSystem(
                zoneStore = zones,
                search = OsmPlacesSearchService(context, dispatchers, poiSearch),
                dashRenderer = TileDashMapRenderer(context, scope, dispatchers, timeSource, CAPABILITIES.osmAttribution) {
                    OsmTileSource(OsmTileRenderer(zones))
                },
                inAppMap = OsmInAppMapRenderer(zones),
                dispatchers = dispatchers,
                fetch = router::route,
            )
        }
    }
}
