package io.github.saltmango.navbeam.ui.components

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.MapRouteOption
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun destinationTipIsNearBottomOfPin() {
        assertEquals(0.94f, ROUTE_DEST_PIN_TIP_Y_FRACTION, 0.001f)
    }

    @Test
    fun buildRouteCallouts_placesSeparatedCalloutsWithDurationAndDelta() {
        val origin = GeoPoint(12.9716, 77.5946)
        val dest = GeoPoint(13.0716, 77.5946)
        val opt0 = MapRouteOption(
            geometry = listOf(origin, GeoPoint(13.0216, 77.5946), dest),
            totalMeters = 11_000.0,
            totalSeconds = 18 * 60.0,
        )
        val opt1 = MapRouteOption(
            geometry = listOf(origin, GeoPoint(13.0216, 77.6246), dest),
            totalMeters = 13_000.0,
            totalSeconds = 22 * 60.0,
        )
        val opt2 = MapRouteOption(
            geometry = listOf(origin, GeoPoint(13.0216, 77.5646), dest),
            totalMeters = 15_000.0,
            totalSeconds = 75 * 60.0,
        )

        val callouts = buildRouteCallouts(listOf(opt0, opt1, opt2), selectedIndex = 0)
        assertEquals(3, callouts.size)

        assertTrue(callouts[0].selected)
        assertEquals("18 min", callouts[0].durationText)
        assertNull(callouts[0].deltaText)

        assertEquals(false, callouts[1].selected)
        assertEquals("22 min", callouts[1].durationText)
        assertEquals("+4 min", callouts[1].deltaText)

        assertEquals("1h 15m", callouts[2].durationText)
        assertEquals("+57 min", callouts[2].deltaText)

        // Each callout picks a separated point on its diverging corridor.
        assertTrue(GeoPoint.distMeters(GeoPoint(callouts[0].lat, callouts[0].lng), GeoPoint(callouts[1].lat, callouts[1].lng)) > 500.0)
        assertTrue(GeoPoint.distMeters(GeoPoint(callouts[0].lat, callouts[0].lng), GeoPoint(callouts[2].lat, callouts[2].lng)) > 500.0)
    }
}
