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
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import kotlinx.coroutines.CoroutineScope
import java.io.File
import org.maplibre.android.LibraryLoader
import org.maplibre.android.MapLibre
import org.maplibre.android.ModuleProviderImpl
import org.maplibre.android.http.HttpRequest
import org.maplibre.android.http.HttpResponder

/** Owns offline routing, POI search, and both MapLibre rendering surfaces. */
internal class OsmMapSystem(
    val zoneStore: OfflineZoneStore,
    override val search: PlacesSearchService,
    override val dashRenderer: DashMapRenderer,
    override val inAppMap: InAppMapRenderer,
    dispatchers: AppDispatchers,
    val archivesProvider: () -> List<File> = { emptyList() },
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
            routeOptionsProvider: () -> RouteOptions = { RouteOptions() },
            biasLocationProvider: () -> GeoPoint?,
        ): OsmMapSystem {
            initializeMapLibre(context)
            val styles = OsmStyles(context.applicationContext)
            val zones = AndroidOfflineZoneManager(context, scope, dispatchers, timeSource, appVersion)
            val router = OsmBrouterRouter(context, zones, appVersionCode, routeOptionsProvider)
            val poiSearch = OfflinePoiSearchService(zones, dispatchers, biasLocationProvider)
            return OsmMapSystem(
                zoneStore = zones,
                search = OsmPlacesSearchService(context, dispatchers, poiSearch),
                dashRenderer = MapLibreDashRenderer({ zones.archives.value }) { width, height, invalidate ->
                    NativeMapSession(width, height, styles, invalidate)
                },
                inAppMap = OsmInAppMapRenderer(zones.archives, styles, dispatchers),
                dispatchers = dispatchers,
                archivesProvider = { zones.archives.value },
                fetch = { from, stops -> router.route(from, stops) },
            )
        }
    }
}

/** MapLibre is exclusively used for local OSM. Google providers use their own SDKs. */
private fun initializeMapLibre(context: Context) {
    LibraryLoader.setLibraryLoader(object : LibraryLoader() {
        override fun load(name: String) = System.loadLibrary("navbeam_maplibre")
    })
    MapLibre.setModuleProvider(object : ModuleProviderImpl() {
        override fun createHttpRequest(): HttpRequest = object : HttpRequest {
            override fun executeRequest(
                httpRequest: HttpResponder, nativePtr: Long, resourceUrl: String,
                dataRange: String?, etag: String?, modified: String?, offlineUsage: Boolean,
            ) {
                httpRequest.handleFailure(HttpRequest.PERMANENT_ERROR, "NavBeam OSM uses local resources.")
            }

            override fun cancelRequest() = Unit
        }
    })
    MapLibre.getInstance(context.applicationContext)
}
