package io.github.saltmango.navbeam.ui.components

import io.github.saltmango.navbeam.system.osm.routeDestPinMapsforgeVerticalOffset
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteMapMarkersTest {

    @Test
    fun singleDestination_emitsStartDotAndRedEndPinWithoutStopA() {
        val markers = buildRouteMapMarkers(
            routePoints = listOf(
                GeoPoint(11.874, 75.370),
                GeoPoint(11.889, 75.361),
            ),
            stops = listOf(SharedLocation("Pannenpara Road, Kannur", 11.889, 75.361)),
            dest = 11.889 to 75.361,
        )

        assertEquals(
            listOf(
                RouteMapMarker(11.874, 75.370, RouteMarkerKind.Start),
                RouteMapMarker(11.889, 75.361, RouteMarkerKind.End),
            ),
            markers,
        )
    }

    @Test
    fun multipleStops_labelsFirstStopAsAAndFinalAsEnd() {
        val markers = buildRouteMapMarkers(
            routePoints = listOf(
                GeoPoint(11.874, 75.370),
                GeoPoint(11.880, 75.365),
                GeoPoint(11.900, 75.350),
            ),
            stops = listOf(
                SharedLocation("Stop One", 11.880, 75.365),
                SharedLocation("Stop Two", 11.890, 75.358),
                SharedLocation("Final Destination", 11.900, 75.350),
            ),
            dest = 11.900 to 75.350,
        )

        assertEquals(
            listOf(
                RouteMapMarker(11.874, 75.370, RouteMarkerKind.Start),
                RouteMapMarker(11.880, 75.365, RouteMarkerKind.Stop("A")),
                RouteMapMarker(11.890, 75.358, RouteMarkerKind.Stop("B")),
                RouteMapMarker(11.900, 75.350, RouteMarkerKind.End),
            ),
            markers,
        )
    }

    @Test
    fun navModeHidesStartDotAndFallsBackToDestPin() {
        val markers = buildRouteMapMarkers(
            routePoints = listOf(
                GeoPoint(11.874, 75.370),
                GeoPoint(11.889, 75.361),
            ),
            stops = emptyList(),
            dest = 11.889 to 75.361,
            showStartMarker = false,
        )

        assertEquals(
            listOf(RouteMapMarker(11.889, 75.361, RouteMarkerKind.End)),
            markers,
        )
    }

    @Test
    fun mapsforgeDestPinOffsetAnchorsTipAtCoordinate() {
        assertEquals(-40, routeDestPinMapsforgeVerticalOffset(bitmapHeightPx = 92))
    }
}
