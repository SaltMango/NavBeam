package io.github.saltmango.navbeam.viewmodel

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.nav.data.NavigationRepository
import io.github.saltmango.navbeam.nav.data.PlacePrediction
import io.github.saltmango.navbeam.nav.data.PlacesSearchResult
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.data.RecentPlaceStore
import io.github.saltmango.navbeam.nav.data.SavedLocation
import io.github.saltmango.navbeam.nav.data.SavedPlaceStore
import io.github.saltmango.navbeam.nav.data.SavedRoute
import io.github.saltmango.navbeam.nav.data.SavedRouteStore
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouteRouter
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class RouteViewModelTest {

    class MainDispatcherRule(
        val dispatcher: TestDispatcher = StandardTestDispatcher(),
    ) : TestWatcher() {
        override fun starting(description: Description) {
            Dispatchers.setMain(dispatcher)
        }

        override fun finished(description: Description) {
            Dispatchers.resetMain()
        }
    }

    @get:Rule
    val mainRule = MainDispatcherRule()

    private class FakePlaceStore : SavedPlaceStore {
        val items = mutableListOf<SavedLocation>()
        override fun savedLocations(): List<SavedLocation> = items.toList()
        override fun upsertSaved(s: SavedLocation) {
            items.removeAll { it.sid == s.sid }
            items.add(0, s)
        }
        override fun deleteSavedBySid(sid: String): Int =
            if (items.removeAll { it.sid == sid }) 1 else 0
    }

    private class FakeRouteStore : SavedRouteStore {
        val items = mutableListOf<SavedRoute>()
        override fun savedRoutes(): List<SavedRoute> = items.toList()
        override fun upsertSavedRoute(r: SavedRoute) {
            items.removeAll { it.sid == r.sid }
            items.add(0, r)
        }
        override fun deleteSavedRouteBySid(sid: String): Int =
            if (items.removeAll { it.sid == sid }) 1 else 0
    }

    private class FakeRecentStore : RecentPlaceStore {
        var recents: List<SharedLocation> = emptyList()
        override fun recentLocations(): List<SharedLocation> = recents
        override fun saveRecentLocations(locations: List<SharedLocation>) {
            recents = locations
        }
    }

    private class FakePlacesSearchService : PlacesSearchService {
        var nextResult: PlacesSearchResult = PlacesSearchResult.Success(emptyList())
        var resolvedPlace: SharedLocation? = null
        var geocodedName: String? = "Resolved Map Pin"

        override suspend fun searchPredictions(query: String): PlacesSearchResult = nextResult
        override suspend fun fetchPlaceLocation(placeId: String, fallbackName: String): SharedLocation? = resolvedPlace
        override suspend fun reverseGeocode(lat: Double, lng: Double): String? = geocodedName
    }

    private fun testDispatchers(d: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = d
        override val io: CoroutineDispatcher = d
        override val default: CoroutineDispatcher = d
        override val location: CoroutineDispatcher = d
        override val rendering: CoroutineDispatcher = d
        override val encoder: CoroutineDispatcher = d
        override val networking: CoroutineDispatcher = d
    }

    private fun sampleRoute(
        origin: GeoPoint = GeoPoint(12.9716, 77.5946),
        dest: GeoPoint = GeoPoint(13.0827, 80.2707),
    ): Route = Route(
        geometry = listOf(origin, dest),
        maneuvers = listOf(
            Maneuver(ManeuverType.DEPART, "Start", origin, 0.0),
            Maneuver(ManeuverType.ARRIVE, "Arrive", dest, 35_000.0),
        ),
        totalMeters = 35_000.0,
        totalSeconds = 3600.0,
        staticSeconds = 3000.0,
        cumulative = doubleArrayOf(0.0, 35_000.0),
    )

    private fun createVm(
        origin: GeoPoint? = GeoPoint(12.9716, 77.5946),
        routeHandler: (GeoPoint, List<GeoPoint>) -> RouteOutcome = { from, stops ->
            RouteOutcome.Success(sampleRoute(from, stops.last()))
        },
        placeStore: FakePlaceStore = FakePlaceStore(),
        routeStore: FakeRouteStore = FakeRouteStore(),
        recentStore: FakeRecentStore = FakeRecentStore(),
        placesService: FakePlacesSearchService = FakePlacesSearchService(),
    ): RouteViewModel {
        val dispatchers = testDispatchers(mainRule.dispatcher)
        var sidCounter = 0
        val repo = NavigationRepository(
            placeStore = placeStore,
            routeStore = routeStore,
            recentStore = recentStore,
            dispatchers = dispatchers,
            sidGenerator = { "sid-${++sidCounter}" },
        )
        val router = RouteRouter(
            activeModeProvider = { MapProviderMode.DIRECTIONS },
            apiKeyProvider = { "test-key" },
            dispatchers = dispatchers,
            directionsFetcher = { _, from, stops -> routeHandler(from, stops) },
        )
        val timeSource = object : TimeSource {
            override fun wallTimeMs(): Long = 1_700_000_000_000L
            override fun monotonicNanos(): Long = 1_000_000L
        }
        return RouteViewModel(
            repo = repo,
            placesSearchService = placesService,
            routeRouter = router,
            lastKnownOriginProvider = { origin },
            dispatchers = dispatchers,
            timeSource = timeSource,
            onEvent = { _, _ -> },
        )
    }

    @Test
    fun handleSharedText_setsPendingNavigateAndComputesRoute() = runTest(mainRule.dispatcher) {
        val vm = createVm()
        vm.handleSharedText("https://maps.google.com/?q=13.0100,77.6200")
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.pendingNavigate)
        assertNotNull(state.route)
        assertEquals("Shared location", state.destination?.name)
        assertEquals("35 km", state.distanceText)
        assertEquals("1h 0m", state.durationText)
        assertEquals(600.0, state.trafficDelaySeconds, 0.01)
    }

    @Test
    fun computeRoute_withoutGpsOriginSetsWaitingError() = runTest(mainRule.dispatcher) {
        val vm = createVm(origin = null)
        vm.computeRoute(13.0, 77.6, "Hills")
        advanceUntilIdle()

        val state = vm.state.value
        assertNull(state.route)
        assertFalse(state.routing)
        assertEquals("Waiting for GPS fix to calculate route.", state.routeError)
    }

    @Test
    fun searchQuery_debouncesAndSelectPredictionUpdatesStop() = runTest(mainRule.dispatcher) {
        val places = FakePlacesSearchService().apply {
            nextResult = PlacesSearchResult.Success(
                listOf(PlacePrediction("p-1", "Nandi Hills", "Karnataka"))
            )
            resolvedPlace = SharedLocation("Nandi Hills", 13.3702, 77.6835)
        }
        val vm = createVm(placesService = places)
        advanceUntilIdle()

        vm.setSearchQuery("Nandi")
        advanceTimeBy(350L)
        advanceUntilIdle()
        assertEquals(1, vm.predictions.value.size)

        vm.selectPrediction(vm.predictions.value.first())
        advanceUntilIdle()

        assertEquals("Nandi Hills", vm.state.value.destination?.name)
        assertTrue(vm.predictions.value.isEmpty())
        assertEquals("", vm.searchQuery.value)
    }

    @Test
    fun saveActiveRouteOffline_and_loadSavedRoute_emitPrefetchCommandsWithoutDashVmCoupling() =
        runTest(mainRule.dispatcher) {
            val routeStore = FakeRouteStore()
            val vm = createVm(
                routeStore = routeStore,
                routeHandler = { from, stops ->
                    if (from.lat == 12.9716) {
                        RouteOutcome.Success(sampleRoute(from, stops.last()))
                    } else {
                        RouteOutcome.Failure(RouteError.ZERO_RESULTS, "offline fallback")
                    }
                },
            )
            val emitted = mutableListOf<RoutePrefetchCommand>()
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.prefetchCommands.collect { emitted.add(it) }
            }

            vm.computeRoute(13.0827, 80.2707, "Coast")
            advanceUntilIdle()

            vm.saveActiveRouteOffline("Weekend Ride")
            advanceUntilIdle()

            assertEquals(1, routeStore.items.size)
            assertEquals("Weekend Ride", routeStore.items.first().name)
            assertEquals(1, emitted.size)
            val prefetch = emitted[0] as RoutePrefetchCommand.PrefetchCorridors
            assertEquals(2, prefetch.geometries.size)

            vm.loadSavedRoute(routeStore.items.first(), isReturn = true)
            advanceUntilIdle()

            assertEquals("Start Location", vm.state.value.destination?.name)
            assertEquals(2, emitted.size)
            val loaded = emitted[1] as RoutePrefetchCommand.SetDestinationAndPrefetch
            assertEquals("Start Location", loaded.name)
            assertEquals(12.9716, loaded.lat, 1e-4)

            collector.cancel()
        }
}
