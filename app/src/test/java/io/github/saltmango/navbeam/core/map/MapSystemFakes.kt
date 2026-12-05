package io.github.saltmango.navbeam.core.map

import android.graphics.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.nav.data.PlacesSearchResult
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.offline.InstalledZone
import io.github.saltmango.navbeam.nav.offline.OfflineCatalogState
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
import io.github.saltmango.navbeam.nav.offline.ZoneKey
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

internal class RecordingDashRenderer : DashMapRenderer {
    override val prefetchProgress = MutableStateFlow(PrefetchProgress())
    var activations = 0
    var releases = 0
    val points = mutableListOf<Pair<GeoPoint, GeoPoint?>>()
    val routes = mutableListOf<List<GeoPoint>>()
    val zooms = mutableListOf<Pair<GeoPoint, Int>>()
    override fun activate() { activations++ }
    override fun release() { releases++ }
    override fun prefetch(lat: Double, lng: Double, fromLat: Double?, fromLng: Double?) {
        points += GeoPoint(lat, lng) to if (fromLat != null && fromLng != null) GeoPoint(fromLat, fromLng) else null
    }
    override fun prefetchRoute(route: List<GeoPoint>) { routes += route }
    override fun prefetchZoom(lat: Double, lng: Double, zoom: Int) { zooms += GeoPoint(lat, lng) to zoom }
    override fun draw(canvas: Canvas, frame: DashMapFrame) = Unit
}

internal object EmptyPreview : InAppMapRenderer {
    @Composable
    override fun Render(preview: MapPreview, modifier: Modifier) = Unit
}

internal object EmptySearch : PlacesSearchService {
    override suspend fun searchPredictions(query: String) = PlacesSearchResult.Success(emptyList())
    override suspend fun fetchPlaceLocation(placeId: String, fallbackName: String): SharedLocation? = null
    override suspend fun reverseGeocode(lat: Double, lng: Double): String? = null
}

internal object EmptyZoneStore : OfflineZoneStore {
    override val catalogState = MutableStateFlow(OfflineCatalogState())
    override val zonesState = MutableStateFlow<Map<ZoneKey, ZoneDownloadState>>(emptyMap())
    override val downloadedZones = MutableStateFlow<Set<InstalledZone>>(emptySet())
    override fun refreshCatalog(force: Boolean) = Unit
    override fun downloadZone(key: ZoneKey) = Unit
    override fun cancelDownload(key: ZoneKey) = Unit
    override fun deleteZone(key: ZoneKey) = Unit
    override suspend fun importZoneFile(key: ZoneKey, uriString: String, displayName: String?) =
        Result.failure<String>(UnsupportedOperationException())
    override fun mapFileFor(key: ZoneKey): File? = null
    override fun poiFileFor(key: ZoneKey): File? = null
    override fun segmentsDirFor(key: ZoneKey): File? = null
}

internal fun testMapRegistry(
    initialMode: MapProviderMode,
    router: RouteProvider = RouteProvider { _, _ -> error("Unexpected route request") },
    search: PlacesSearchService = EmptySearch,
): MapSystemRegistry {
    val systems = MapProviderMode.entries.associateWith { mapMode ->
        object : MapSystem {
            override val mode = mapMode
            override val router = router
            override val search = search
            override val dashRenderer = RecordingDashRenderer()
            override val inAppMap = EmptyPreview
            override val capabilities = MapSystemCapabilities(
                requiresApiKey = mode.requiresGoogleKey,
                supportsLiveTraffic = mode.requiresGoogleKey,
                requiresOfflineZones = mode == MapProviderMode.OSM,
            ) { RouteOutcome.Failure(RouteError.INVALID_REQUEST, "No verification configured") }

            override fun activate() = dashRenderer.activate()
        }
    }
    return MapSystemRegistry(systems, initialMode)
}
