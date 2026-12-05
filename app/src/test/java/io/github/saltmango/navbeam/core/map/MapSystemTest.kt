package io.github.saltmango.navbeam.core.map

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.nav.data.PlacePrediction
import io.github.saltmango.navbeam.nav.data.PlacesSearchResult
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import io.github.saltmango.navbeam.system.directions.DirectionsMapSystem
import io.github.saltmango.navbeam.system.google_shared.GoogleMapFeatures
import android.graphics.Canvas
import io.github.saltmango.navbeam.system.osm.MapLibreDashRenderer
import io.github.saltmango.navbeam.system.osm.MarkerPositions
import io.github.saltmango.navbeam.system.osm.OsmMapSystem
import io.github.saltmango.navbeam.system.osm.VectorFrame
import io.github.saltmango.navbeam.system.osm.VectorSession
import io.github.saltmango.navbeam.system.routes.RoutesMapSystem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MapSystemTest {
    @Test
    fun osmRendererReleasesSessionsAndRejectsLateCallbacks() {
        val callbacks = mutableListOf<() -> Unit>()
        var closed = 0
        val renderer = MapLibreDashRenderer({ emptyList() }) { _, _, ready ->
            callbacks += ready
            object : VectorSession {
                override fun request(frame: VectorFrame) = Unit
                override fun present(canvas: Canvas): MarkerPositions? = null
                override fun close() { closed++ }
            }
        }
        assertNull(renderer.sessionFor(800, 480))
        renderer.activate()
        val first = renderer.sessionFor(800, 480)
        assertNotNull(first)
        assertSame(first, renderer.sessionFor(800, 480))
        val initial = renderer.revision
        callbacks.single().invoke()
        assertEquals(initial + 1, renderer.revision)

        renderer.onStreamStopped()
        assertEquals(1, closed)
        callbacks.single().invoke()
        assertEquals(initial + 1, renderer.revision)
        assertNotNull(renderer.sessionFor(480, 480))
        renderer.release()
        renderer.release()
        assertEquals(2, closed)
        assertNull(renderer.sessionFor(480, 480))
        renderer.activate()
        assertNotNull(renderer.sessionFor(480, 480))
        renderer.release()
        assertEquals(3, closed)
    }

    @Test
    fun systemsUseTheirInjectedRouteSearchAndPrefetchServices() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = object : AppDispatchers by AppDispatchers {
            override val networking = dispatcher
            override val io = dispatcher
        }
        val from = GeoPoint(12.97, 77.59)
        val stops = listOf(GeoPoint(12.98, 77.61), GeoPoint(12.99, 77.62))
        val geometry = listOf(from) + stops
        val expected = RouteOutcome.Success(Route(geometry, emptyList(), 100.0, 20.0, cumulative = doubleArrayOf(0.0, 50.0, 100.0)))
        val routed = mutableListOf<Pair<MapProviderMode, String?>>()
        val releasedSearch = mutableListOf<MapProviderMode>()

        for (mode in MapProviderMode.entries) {
            val renderer = RecordingDashRenderer()
            val prediction = PlacePrediction(mode.prefValue, mode.displayName, "Address")
            val location = SharedLocation(mode.displayName, stops.last().lat, stops.last().lng)
            val search = object : PlacesSearchService {
                override suspend fun searchPredictions(query: String): PlacesSearchResult {
                    assertEquals("Destination", query)
                    return PlacesSearchResult.Success(listOf(prediction))
                }
                override suspend fun fetchPlaceLocation(placeId: String, fallbackName: String): SharedLocation {
                    assertEquals(prediction.placeId, placeId)
                    return location
                }
                override suspend fun reverseGeocode(lat: Double, lng: Double) = location.name
            }
            val features = GoogleMapFeatures(search, renderer, EmptyPreview, releaseSearch = { releasedSearch += mode })
            val router: (String?, GeoPoint, List<GeoPoint>) -> RouteOutcome = { key, origin, requestedStops ->
                assertEquals(from, origin)
                assertEquals(stops, requestedStops)
                routed += mode to key
                expected
            }
            val system = when (mode) {
                MapProviderMode.DIRECTIONS -> DirectionsMapSystem(MapKeyStore { "directions-key" }, dispatchers, features, router)
                MapProviderMode.ROUTES -> RoutesMapSystem(MapKeyStore { "routes-key" }, dispatchers, features, router)
                MapProviderMode.OSM -> OsmMapSystem(EmptyZoneStore, search, renderer, EmptyPreview, dispatchers) { origin, points ->
                    router(null, origin, points)
                }
            }

            assertEquals(mode, system.mode)
            assertSame(EmptyPreview, system.inAppMap)
            assertSame(expected, system.router.route(from, stops))
            assertEquals(PlacesSearchResult.Success(listOf(prediction)), system.search.searchPredictions("Destination"))
            assertEquals(location, system.search.fetchPlaceLocation(prediction.placeId, prediction.primaryText))
            assertEquals(location.name, system.search.reverseGeocode(location.lat, location.lng))
            system.activate()
            system.dashRenderer.prefetch(stops.last().lat, stops.last().lng, from.lat, from.lng)
            system.dashRenderer.prefetchZoom(from.lat, from.lng, 15)
            system.dashRenderer.prefetchRoute(geometry)
            assertEquals(listOf(stops.last() to from), renderer.points)
            assertEquals(listOf(from to 15), renderer.zooms)
            assertEquals(listOf(geometry), renderer.routes)
            system.release()
            assertEquals(1, renderer.activations)
            assertEquals(1, renderer.releases)
            if (mode == MapProviderMode.OSM) {
                assertFalse(system.capabilities.requiresApiKey)
                assertFalse(system.capabilities.supportsLiveTraffic)
                assertTrue(system.capabilities.requiresOfflineZones)
                assertNotNull(system.capabilities.osmAttribution)
            } else {
                assertTrue(system.capabilities.requiresApiKey)
                assertTrue(system.capabilities.supportsLiveTraffic)
                assertFalse(system.capabilities.requiresOfflineZones)
                assertNull(system.capabilities.osmAttribution)
            }
        }
        assertEquals(
            listOf(MapProviderMode.DIRECTIONS to "directions-key", MapProviderMode.ROUTES to "routes-key", MapProviderMode.OSM to null),
            routed,
        )
        assertEquals(listOf(MapProviderMode.DIRECTIONS, MapProviderMode.ROUTES), releasedSearch)
    }
}
