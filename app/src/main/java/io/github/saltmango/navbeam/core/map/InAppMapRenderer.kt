package io.github.saltmango.navbeam.core.map

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.offline.InstalledZone
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageResult
import io.github.saltmango.navbeam.nav.offline.ZoneKey
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.nav.routing.SharedLocation

/** Adapter between Compose and the selected phone map implementation. */
fun interface InAppMapRenderer {
    @Composable
    fun Render(preview: MapPreview, modifier: Modifier)
}

data class MapRouteOption(
    val geometry: List<GeoPoint>,
    val totalMeters: Double,
    val totalSeconds: Double,
)

data class MapPreview(
    val routePoints: List<GeoPoint>,
    val hasLocationPermission: Boolean,
    val routeColor: Color,
    val routeWidth: Float,
    val routeAnimated: Boolean = false,
    val routeOptions: List<MapRouteOption> = emptyList(),
    val selectedRouteIndex: Int = 0,
    val onSelectRouteOption: ((Int) -> Unit)? = null,
    val riderLat: Double? = null,
    val riderLng: Double? = null,
    val dest: Pair<Double, Double>? = null,
    val stops: List<SharedLocation> = emptyList(),
    val fitRoute: Boolean = false,
    val navMode: Boolean = false,
    val riderBearing: Float = 0f,
    val travelMode: RouteTravelMode? = null,
    val onTravelModeChange: ((RouteTravelMode) -> Unit)? = null,
    val osmMapTheme: OsmMapTheme? = null,
    val onOsmMapThemeChange: ((OsmMapTheme) -> Unit)? = null,
    val onRequestCurrentLocation: ((onLocated: (Double, Double) -> Unit) -> Unit)? = null,
    val onMapClick: ((Double, Double) -> Unit)? = null,
    val bottomOverlayOffsetPx: (() -> Int)? = null,
    val viewportPadding: PaddingValues = PaddingValues(0.dp),
    val offlineZones: OfflineZonePreview? = null,
    val zoomOverride: Int? = null,
    val panOffsetXPx: Float = 0f,
    val panOffsetYPx: Float = 0f,
    val showRecenterButton: Boolean = true,
    val showAttribution: Boolean = true,
)

data class OfflineZonePreview(
    val downloadedZones: Set<InstalledZone>,
    val coverageIssue: ZoneCoverageResult.Issue?,
    val onOpenOfflineZones: (ZoneKey?) -> Unit,
    val topOverlayOverlapPx: Int,
    val settledBottomOverlapPx: Int,
    val onOpenMapProviderSettings: (() -> Unit)? = null,
    val hasGoogleApiKey: Boolean = false,
)
