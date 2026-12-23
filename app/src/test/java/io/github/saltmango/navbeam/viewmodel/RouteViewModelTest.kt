package io.github.saltmango.navbeam.viewmodel

import io.github.saltmango.navbeam.core.map.EmptyPreview
import io.github.saltmango.navbeam.core.map.MapKeyStore
import io.github.saltmango.navbeam.core.map.MapSystem
import io.github.saltmango.navbeam.core.map.MapSystemCapabilities
import io.github.saltmango.navbeam.core.map.MapSystemRegistry
import io.github.saltmango.navbeam.core.map.RecordingDashRenderer
import io.github.saltmango.navbeam.core.map.testMapRegistry
import io.github.saltmango.navbeam.system.directions.DirectionsMapSystem
import io.github.saltmango.navbeam.system.google_shared.GoogleMapFeatures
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
import io.github.saltmango.navbeam.nav.offline.InstalledZone
import io.github.saltmango.navbeam.nav.offline.OfflineCatalogState
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageResult
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
import io.github.saltmango.navbeam.nav.offline.ZoneKey
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.core.map.RouteProvider
import io.github.saltmango.navbeam.nav.routing.SharedLinkResolver
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
import java.io.File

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

    private fun installedZone(countryId: String, zoneId: String, name: String): InstalledZone =
        InstalledZone(
            key = ZoneKey(countryId, zoneId),
            countryName = countryId.replaceFirstChar { it.uppercaseChar() },
            name = name,
            coverage = "",
            version = "$countryId-2026-12",
            sha256 = "a".repeat(64),
            pmtilesFile = "$zoneId.pmtiles",
            poiFile = "$zoneId.poi",
            rd5Count = 1,
            bbox = null,
            totalBytes = 1024L,
            downloadedAtMs = 1_700_000_000_000L,
        )

    private class FakeZoneStore(
        initialZones: Set<InstalledZone> = emptySet(),
    ) : OfflineZoneStore {
        override val catalogState: StateFlow<OfflineCatalogState> = MutableStateFlow(OfflineCatalogState())
        private val _zonesState = MutableStateFlow(emptyMap<ZoneKey, ZoneDownloadState>())
        override val zonesState: StateFlow<Map<ZoneKey, ZoneDownloadState>> = _zonesState.asStateFlow()
        private val _downloadedZones = MutableStateFlow(initialZones)
        override val downloadedZones: StateFlow<Set<InstalledZone>> = _downloadedZones.asStateFlow()

        fun setDownloadedZones(zones: Set<InstalledZone>) {
            _downloadedZones.value = zones
        }

        override fun refreshCatalog(force: Boolean) = Unit
        override fun downloadZone(key: ZoneKey) = Unit
        override fun cancelDownload(key: ZoneKey) = Unit
        override fun deleteZone(key: ZoneKey) = Unit
        override suspend fun importZoneFile(key: ZoneKey, uriString: String, displayName: String?): Result<String> =
            Result.success("ok")
        override fun mapFileFor(key: ZoneKey): File? = null
        override fun poiFileFor(key: ZoneKey): File? = null
        override fun segmentsDirFor(key: ZoneKey): File? = null
    }

    private fun createVm(
        origin: GeoPoint? = GeoPoint(12.9716, 77.5946),
        routeHandler: (GeoPoint, List<GeoPoint>) -> RouteOutcome = { from, stops ->
            RouteOutcome.Success(sampleRoute(from, stops.last()))
        },
        placeStore: FakePlaceStore = FakePlaceStore(),
        routeStore: FakeRouteStore = FakeRouteStore(),
        recentStore: FakeRecentStore = FakeRecentStore(),
        placesService: FakePlacesSearchService = FakePlacesSearchService(),
        offlineZoneStore: OfflineZoneStore? = null,
        mapSystems: MapSystemRegistry? = null,
        activeApiKeyProvider: (MapProviderMode) -> String = { "test-key" },
        linkResolver: SharedLinkResolver = SharedLinkResolver { null },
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
        val systems = mapSystems ?: testMapRegistry(
            MapProviderMode.DIRECTIONS,
            RouteProvider { from, stops -> routeHandler(from, stops) },
            placesService,
        )
        val timeSource = object : TimeSource {
            override fun wallTimeMs(): Long = 1_700_000_000_000L
            override fun monotonicNanos(): Long = 1_000_000L
        }
        return RouteViewModel(
            repo = repo,
            activeMapSystem = systems.activeSystem,
            lastKnownOriginProvider = { origin },
            dispatchers = dispatchers,
            timeSource = timeSource,
            offlineZoneStore = offlineZoneStore,
            activeApiKeyProvider = activeApiKeyProvider,
            onEvent = { _, _ -> },
            linkResolver = linkResolver,
        )
    }

    @Test
    fun handleSharedText_setsPendingNavigateAndComputesRoute() = runTest(mainRule.dispatcher) {
        val places = FakePlacesSearchService().apply { geocodedName = null }
        val vm = createVm(placesService = places)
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
    fun handleSharedText_shortGoogleMapsUrlExpandsAndUsesSharedLabel() = runTest(mainRule.dispatcher) {
        val vm = createVm(
            linkResolver = SharedLinkResolver { url ->
                assertEquals("https://maps.app.goo.gl/AbCdEf123", url)
                "https://www.google.com/maps/place/Club+46+Pitstop/@11.9800,75.3800,17z/data=!3m1!4b1!8m2!3d11.9812!4d75.3823"
            },
        )
        vm.handleSharedText("Club 46 Pitstop\nhttps://maps.app.goo.gl/AbCdEf123")
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.pendingNavigate)
        assertNotNull(state.route)
        assertEquals("Club 46 Pitstop", state.destination?.name)
        assertEquals(11.9812, state.destination!!.lat, 1e-4)
        assertEquals(75.3823, state.destination!!.lng, 1e-4)
    }

    @Test
    fun handleSharedText_directCoordsReverseGeocodesWhenNoTitleProvided() = runTest(mainRule.dispatcher) {
        val places = FakePlacesSearchService().apply { geocodedName = "Pannenpara Road" }
        val vm = createVm(placesService = places)
        vm.handleSharedText("https://maps.google.com/?q=11.88897,75.36100")
        advanceUntilIdle()

        assertEquals("Pannenpara Road", vm.state.value.destination?.name)
    }

    @Test
    fun handleSharedText_unresolvableShortUrlEmitsToastAndStopsRouting() = runTest(mainRule.dispatcher) {
        val places = FakePlacesSearchService().apply {
            nextResult = PlacesSearchResult.Error("Offline")
        }
        val vm = createVm(
            placesService = places,
            linkResolver = SharedLinkResolver { null },
        )
        val events = mutableListOf<RouteEvent>()
        val collectJob = launch { vm.events.collect { events.add(it) } }
        testScheduler.runCurrent()

        vm.handleSharedText("https://maps.app.goo.gl/OfflineLink")
        advanceUntilIdle()
        collectJob.cancel()

        assertFalse(vm.state.value.routing)
        assertNull(vm.state.value.destination)
        assertTrue(events.any { it is RouteEvent.ShowToast })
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
            assertTrue(prefetch.persistent)

            vm.loadSavedRoute(routeStore.items.first(), isReturn = true)
            advanceUntilIdle()

            assertEquals("Start Location", vm.state.value.destination?.name)
            assertEquals(2, emitted.size)
            val loaded = emitted[1] as RoutePrefetchCommand.SetDestinationAndPrefetch
            assertEquals("Start Location", loaded.name)
            assertEquals(12.9716, loaded.lat, 1e-4)
            assertTrue(loaded.persistent)

            collector.cancel()
        }

    @Test
    fun osmMode_blocksMissingAndCrossZoneDestinationsAndClearsWhenSwitchingToDirections() =
        runTest(mainRule.dispatcher) {
            val systems = testMapRegistry(
                MapProviderMode.OSM,
                RouteProvider { from, stops -> RouteOutcome.Success(sampleRoute(from, stops.last())) },
            )
            val zoneStore = FakeZoneStore(initialZones = emptySet())
            val vm = createVm(
                origin = GeoPoint(11.8745, 75.3704), // Kannur (Southern Zone)
                offlineZoneStore = zoneStore,
                mapSystems = systems,
            )
            advanceUntilIdle()

            // Selecting destination with no zone downloaded is rejected cleanly
            vm.computeRoute(9.9312, 76.2673, "Kochi")
            advanceUntilIdle()
            assertNull(vm.state.value.route)
            assertTrue(vm.state.value.zoneCoverageIssue is ZoneCoverageResult.Issue.NoZonesDownloaded)

            // Download Southern Zone, then attempt cross-zone Kannur -> Delhi (with Northern also downloaded)
            zoneStore.setDownloadedZones(
                setOf(
                    installedZone("india", "southern-zone", "Southern Zone"),
                    installedZone("india", "northern-zone", "Northern Zone"),
                ),
            )
            advanceUntilIdle()
            assertNull(vm.state.value.zoneCoverageIssue)

            vm.computeRoute(28.6139, 77.2090, "Delhi")
            advanceUntilIdle()
            assertNull(vm.state.value.route)
            assertTrue(vm.state.value.zoneCoverageIssue is ZoneCoverageResult.Issue.CrossZoneNotSupported)

            // Switching to Google Directions clears the OSM coverage issue and routes normally
            systems.selectMode(MapProviderMode.DIRECTIONS)
            vm.onMapProviderModeChanged()
            advanceUntilIdle()
            assertNull(vm.state.value.zoneCoverageIssue)
            assertNotNull(vm.state.value.route)
        }

    @Test
    fun switchingToOsmWhileGoogleRouteIsInFlightCancelsStaleRouteResult() =
        runTest(mainRule.dispatcher) {
            val zoneStore = FakeZoneStore(initialZones = emptySet())
            val dispatchers = testDispatchers(mainRule.dispatcher)
            val pendingRoute = CompletableDeferred<RouteOutcome>()
            val systems = testMapRegistry(
                MapProviderMode.DIRECTIONS,
                RouteProvider { _, _ -> pendingRoute.await() },
                FakePlacesSearchService(),
            )
            val repo = NavigationRepository(
                placeStore = FakePlaceStore(),
                routeStore = FakeRouteStore(),
                recentStore = FakeRecentStore(),
                dispatchers = dispatchers,
                sidGenerator = { "sid-1" },
            )
            val vm = RouteViewModel(
                repo = repo,
                activeMapSystem = systems.activeSystem,
                lastKnownOriginProvider = { GeoPoint(11.8745, 75.3704) },
                dispatchers = dispatchers,
                timeSource = object : TimeSource {
                    override fun wallTimeMs(): Long = 1_700_000_000_000L
                    override fun monotonicNanos(): Long = 1_000_000L
                },
                offlineZoneStore = zoneStore,
                onEvent = { _, _ -> },
            )
            advanceUntilIdle()

            // Start in-flight Google route, then switch to OSM before it completes
            vm.computeRoute(9.9312, 76.2673, "Kochi")
            systems.selectMode(MapProviderMode.OSM)
            vm.onMapProviderModeChanged()
            pendingRoute.complete(
                RouteOutcome.Success(sampleRoute(GeoPoint(11.8745, 75.3704), GeoPoint(9.9312, 76.2673)))
            )
            advanceUntilIdle()

            assertNull(vm.state.value.route)
            assertFalse(vm.state.value.routing)
            assertTrue(vm.state.value.zoneCoverageIssue is ZoneCoverageResult.Issue.NoZonesDownloaded)
        }

    @Test
    fun addingDirectionsApiKey_clearsSearchAndRouteErrorsAndRefreshesPredictionsAndRoute() =
        runTest(mainRule.dispatcher) {
            var currentKey = ""
            var searchCalls = 0
            var routeCalls = 0
            val places = object : PlacesSearchService {
                override suspend fun searchPredictions(query: String): PlacesSearchResult {
                    searchCalls++
                    return if (currentKey.isBlank()) {
                        PlacesSearchResult.Error("Directions API key missing. Add it in Menu settings.")
                    } else {
                        PlacesSearchResult.Success(listOf(PlacePrediction("p-1", "Nandi Hills", "Karnataka")))
                    }
                }

                override suspend fun fetchPlaceLocation(placeId: String, fallbackName: String): SharedLocation? = null
                override suspend fun reverseGeocode(lat: Double, lng: Double): String? = null
            }
            val dispatchers = testDispatchers(mainRule.dispatcher)
            val repo = NavigationRepository(
                placeStore = FakePlaceStore(),
                routeStore = FakeRouteStore(),
                recentStore = FakeRecentStore(),
                dispatchers = dispatchers,
            )
            val system = DirectionsMapSystem(
                MapKeyStore { currentKey },
                dispatchers,
                GoogleMapFeatures(places, RecordingDashRenderer(), EmptyPreview),
            ) { _, from, stops ->
                routeCalls++
                RouteOutcome.Success(sampleRoute(from, stops.last()))
            }
            val systems = MapSystemRegistry(mapOf(system.mode to system), system.mode)
            val testVm = RouteViewModel(
                repo = repo,
                activeMapSystem = systems.activeSystem,
                lastKnownOriginProvider = { GeoPoint(12.9716, 77.5946) },
                dispatchers = dispatchers,
                timeSource = object : TimeSource {
                    override fun wallTimeMs(): Long = 1_700_000_000_000L
                    override fun monotonicNanos(): Long = 1_000_000L
                },
                activeApiKeyProvider = { currentKey },
                onEvent = { _, _ -> },
            )

            // 1. User types search query before adding key -> searchError shown
            testVm.setSearchQuery("Nandi")
            advanceTimeBy(350L)
            advanceUntilIdle()
            assertEquals("Directions API key missing. Add it in Menu settings.", testVm.searchError.value)
            assertTrue(testVm.predictions.value.isEmpty())

            // 2. User selects a saved/dropped pin before adding key -> routeError shown
            testVm.computeRoute(13.3702, 77.6835, "Nandi Hills")
            advanceUntilIdle()
            assertNull(testVm.state.value.route)
            assertTrue(testVm.state.value.routeError?.contains("missing", ignoreCase = true) == true)

            // 3. User adds the Directions API key and refreshes provider state
            currentKey = "AIzaSyWorkingDirectionsKey"
            testVm.setActiveStopIndex(0)
            testVm.onMapProviderModeChanged()
            advanceUntilIdle()

            assertNull(testVm.searchError.value)
            assertEquals(1, testVm.predictions.value.size)
            assertNull(testVm.state.value.routeError)
            assertNotNull(testVm.state.value.route)
            assertEquals(1, routeCalls)

            // 4. Calling onMapProviderModeChanged again without mode/key changes does not refetch
            val callsBefore = searchCalls to routeCalls
            testVm.onMapProviderModeChanged()
            advanceUntilIdle()
            assertEquals(callsBefore, searchCalls to routeCalls)
        }

    @Test
    fun switchingGoogleModeOrKey_recomputesRouteAndDiscardsStaleInFlightResult() =
        runTest(mainRule.dispatcher) {
            var currentKey = "AIzaSyOldKey"
            val dispatchers = testDispatchers(mainRule.dispatcher)
            val firstRequest = CompletableDeferred<RouteOutcome>()
            var callIndex = 0
            val router = RouteProvider { from, stops ->
                callIndex++
                when (callIndex) {
                    1 -> firstRequest.await()
                    2 -> RouteOutcome.Success(sampleRoute(from, stops.last()).copy(totalMeters = 42_000.0))
                    else -> RouteOutcome.Success(sampleRoute(from, stops.last()).copy(totalMeters = 51_000.0))
                }
            }
            val systems = testMapRegistry(MapProviderMode.DIRECTIONS, router, FakePlacesSearchService())
            val repo = NavigationRepository(
                placeStore = FakePlaceStore(),
                routeStore = FakeRouteStore(),
                recentStore = FakeRecentStore(),
                dispatchers = dispatchers,
            )
            val vm = RouteViewModel(
                repo = repo,
                activeMapSystem = systems.activeSystem,
                lastKnownOriginProvider = { GeoPoint(12.9716, 77.5946) },
                dispatchers = dispatchers,
                timeSource = object : TimeSource {
                    override fun wallTimeMs(): Long = 1_700_000_000_000L
                    override fun monotonicNanos(): Long = 1_000_000L
                },
                activeApiKeyProvider = { currentKey },
                onEvent = { _, _ -> },
            )

            // Start route with old key and advance until in-flight, then update key before first request returns
            vm.computeRoute(13.0827, 80.2707, "Coast")
            testScheduler.runCurrent()
            currentKey = "AIzaSyNewKey"
            vm.onMapProviderModeChanged()
            advanceUntilIdle()
            assertEquals("42 km", vm.state.value.distanceText)

            // Late completion of first request must not clobber the newer route
            firstRequest.complete(
                RouteOutcome.Failure(RouteError.REQUEST_DENIED, "The provided API key is invalid.")
            )
            advanceUntilIdle()
            assertEquals("42 km", vm.state.value.distanceText)
            assertNull(vm.state.value.routeError)

            // Switching to Routes API mode recomputes using the new provider
            systems.selectMode(MapProviderMode.ROUTES)
            vm.onMapProviderModeChanged()
            advanceUntilIdle()
            assertEquals("51 km", vm.state.value.distanceText)
        }

    @Test
    fun onRouteOptionsChanged_recomputesRouteInOsmMode() =
        runTest(mainRule.dispatcher) {
            val dispatchers = testDispatchers(mainRule.dispatcher)
            val southernZone = InstalledZone(
                key = ZoneKey("india", "southern-zone"),
                countryName = "India",
                name = "Southern Zone",
                coverage = "Karnataka",
                version = "india-2026-12",
                sha256 = "a".repeat(64),
                pmtilesFile = "southern-zone.pmtiles",
                poiFile = "southern-zone.poi",
                rd5Count = 1,
                bbox = null,
                totalBytes = 1024L,
                downloadedAtMs = 1_700_000_000_000L,
            )
            val zoneStore = object : OfflineZoneStore {
                override val catalogState: StateFlow<OfflineCatalogState> = MutableStateFlow(OfflineCatalogState())
                override val zonesState: StateFlow<Map<ZoneKey, ZoneDownloadState>> = MutableStateFlow(emptyMap())
                override val downloadedZones: StateFlow<Set<InstalledZone>> = MutableStateFlow(setOf(southernZone))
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

            var routeCalls = 0
            val osmSystem = object : MapSystem {
                override val mode = MapProviderMode.OSM
                override val router = RouteProvider { from, stops ->
                    routeCalls++
                    val meters = if (routeCalls == 1) 18_000.0 else 22_000.0
                    RouteOutcome.Success(sampleRoute(from, stops.last()).copy(totalMeters = meters))
                }
                override val search = FakePlacesSearchService()
                override val dashRenderer = RecordingDashRenderer()
                override val inAppMap = EmptyPreview
                override val capabilities = MapSystemCapabilities(
                    requiresApiKey = false,
                    supportsLiveTraffic = false,
                    requiresOfflineZones = true,
                    osmAttribution = "OSM",
                ) { RouteOutcome.Failure(RouteError.INVALID_REQUEST, "unused") }
            }
            val repo = NavigationRepository(
                placeStore = FakePlaceStore(),
                routeStore = FakeRouteStore(),
                recentStore = FakeRecentStore(),
                dispatchers = dispatchers,
            )
            val vm = RouteViewModel(
                repo = repo,
                activeMapSystem = MutableStateFlow<MapSystem>(osmSystem).asStateFlow(),
                lastKnownOriginProvider = { GeoPoint(12.9716, 77.5946) },
                dispatchers = dispatchers,
                timeSource = object : TimeSource {
                    override fun wallTimeMs(): Long = 1_700_000_000_000L
                    override fun monotonicNanos(): Long = 1_000_000L
                },
                offlineZoneStore = zoneStore,
                onEvent = { _, _ -> },
            )

            vm.computeRoute(12.2958, 76.6394, "Mysuru")
            advanceUntilIdle()
            assertEquals(1, routeCalls)
            assertEquals("18 km", vm.state.value.distanceText)

            vm.onRouteOptionsChanged()
            advanceUntilIdle()
            assertEquals(2, routeCalls)
            assertEquals("22 km", vm.state.value.distanceText)
        }

    @Test
    fun routeOptions_populatesThreeOptionsAndSwitchesMetricsOnSelect() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(d)
        val origin = GeoPoint(12.9716, 77.5946)
        val dest = GeoPoint(12.2958, 76.6394)
        val opt0 = sampleRoute(origin, dest).copy(totalMeters = 10_000.0, totalSeconds = 600.0, staticSeconds = 540.0, summary = "NH 275")
        val opt1 = sampleRoute(origin, dest).copy(totalMeters = 12_000.0, totalSeconds = 780.0, staticSeconds = 720.0, summary = "Ring Rd")
        val opt2 = sampleRoute(origin, dest).copy(totalMeters = 15_000.0, totalSeconds = 900.0, staticSeconds = 900.0, summary = "SH 17")

        val system = object : MapSystem {
            override val mode = MapProviderMode.DIRECTIONS
            override val router = RouteProvider { _, _ ->
                RouteOutcome.Success(opt0, listOf(opt1, opt2))
            }
            override val search = FakePlacesSearchService()
            override val dashRenderer = RecordingDashRenderer()
            override val inAppMap = EmptyPreview
            override val capabilities = MapSystemCapabilities(
                requiresApiKey = false,
                supportsLiveTraffic = true,
                requiresOfflineZones = false,
                osmAttribution = null,
            ) { RouteOutcome.Failure(RouteError.INVALID_REQUEST, "unused") }
        }

        val vm = RouteViewModel(
            repo = NavigationRepository(
                placeStore = FakePlaceStore(),
                routeStore = FakeRouteStore(),
                recentStore = FakeRecentStore(),
                dispatchers = dispatchers,
            ),
            activeMapSystem = MutableStateFlow<MapSystem>(system).asStateFlow(),
            lastKnownOriginProvider = { origin },
            dispatchers = dispatchers,
            timeSource = object : TimeSource {
                override fun wallTimeMs(): Long = 1_700_000_000_000L
                override fun monotonicNanos(): Long = 1_000_000L
            },
            onEvent = { _, _ -> },
        )

        vm.computeRoute(dest.lat, dest.lng, "Mysuru")
        advanceUntilIdle()

        assertEquals(3, vm.state.value.routeOptions.size)
        assertEquals(0, vm.state.value.selectedRouteIndex)
        assertEquals(opt0, vm.state.value.route)
        assertEquals("10 km", vm.state.value.distanceText)
        assertEquals("10m", vm.state.value.durationText)

        vm.selectRouteOption(1)
        assertEquals(1, vm.state.value.selectedRouteIndex)
        assertEquals(opt1, vm.state.value.route)
        assertEquals("12 km", vm.state.value.distanceText)
        assertEquals("13m", vm.state.value.durationText)

        vm.selectRouteOption(2)
        assertEquals(2, vm.state.value.selectedRouteIndex)
        assertEquals(opt2, vm.state.value.route)
        assertEquals("15 km", vm.state.value.distanceText)
        assertEquals("15m", vm.state.value.durationText)

        // Out-of-bounds index is ignored cleanly
        vm.selectRouteOption(5)
        assertEquals(2, vm.state.value.selectedRouteIndex)
    }

    @Test
    fun selectSavedAndMapTap_clearStaleSearchAndCaptureTargetIndex() = runTest(mainRule.dispatcher) {
        val places = FakePlacesSearchService().apply {
            nextResult = PlacesSearchResult.Success(
                listOf(PlacePrediction("p-1", "Stale Result", "Area"))
            )
        }
        val vm = createVm(placesService = places)
        advanceUntilIdle()

        vm.setSearchQuery("Stale")
        advanceTimeBy(350L)
        advanceUntilIdle()
        assertEquals(1, vm.predictions.value.size)

        vm.selectSaved(SavedLocation(sid = "s1", name = "Home", lat = 12.9, lng = 77.5, note = ""))
        advanceUntilIdle()
        assertEquals("Home", vm.state.value.destination?.name)
        assertEquals("", vm.searchQuery.value)
        assertTrue(vm.predictions.value.isEmpty())

        // Adding a stop and tapping the map while reverse-geocode runs writes to the new stop
        vm.addStop()
        vm.setSearchQuery("Another")
        advanceTimeBy(350L)
        advanceUntilIdle()
        vm.selectLocationFromMap(13.1, 77.7)
        advanceUntilIdle()

        assertEquals(2, vm.state.value.stops.size)
        assertEquals("Resolved Map Pin", vm.state.value.stops[1].location?.name)
        assertEquals("", vm.searchQuery.value)
        assertTrue(vm.predictions.value.isEmpty())
    }
}
