package io.github.saltmango.navbeam.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.nav.data.NavigationRepository
import io.github.saltmango.navbeam.nav.data.PlacePrediction
import io.github.saltmango.navbeam.nav.data.PlacesSearchResult
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.data.SavedLocation
import io.github.saltmango.navbeam.nav.data.SavedRoute
import io.github.saltmango.navbeam.nav.offline.InstalledZone
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageResult
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageValidator
import io.github.saltmango.navbeam.nav.routing.HttpGoogleMapsLinkResolver
import io.github.saltmango.navbeam.nav.routing.LocationParser
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteJsonCodec
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.core.map.MapSystem
import io.github.saltmango.navbeam.nav.routing.SharedLinkResolver
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import io.github.saltmango.navbeam.nav.routing.SharedLocationParser
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class RouteStop(
    val id: String = UUID.randomUUID().toString(),
    val location: SharedLocation? = null,
)

data class RouteState(
    val stops: List<RouteStop> = emptyList(),
    val pendingNavigate: Boolean = false,
    val route: Route? = null,
    val routeOptions: List<Route> = emptyList(),
    val selectedRouteIndex: Int = 0,
    val routing: Boolean = false,
    val routeError: String? = null,
    val distanceText: String? = null,
    val durationText: String? = null,
    val etaText: String? = null,
    val trafficDelaySeconds: Double = 0.0,
    val downloadedZones: Set<InstalledZone> = emptySet(),
    val zoneCoverageIssue: ZoneCoverageResult.Issue? = null,
) {
    val destination: SharedLocation?
        get() = stops.lastOrNull { it.location != null }?.location
}

/** One-shot prefetch/destination handoffs observed by navigation UI to notify DashViewModel without coupling VMs. */
sealed interface RoutePrefetchCommand {
    data class PrefetchCorridors(
        val geometries: List<List<GeoPoint>>,
        val persistent: Boolean = false,
    ) : RoutePrefetchCommand
    data class SetDestinationAndPrefetch(
        val name: String,
        val lat: Double,
        val lng: Double,
        val route: Route,
        val persistent: Boolean = false,
    ) : RoutePrefetchCommand {
        val geometry: List<GeoPoint> get() = route.geometry
    }
}

sealed interface RouteEvent {
    data class ShowToast(val message: String) : RouteEvent
}

@OptIn(FlowPreview::class)
class RouteViewModel(
    private val repo: NavigationRepository,
    val activeMapSystem: StateFlow<MapSystem>,
    private val lastKnownOriginProvider: () -> GeoPoint?,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val offlineZoneStore: OfflineZoneStore? = null,
    private val activeApiKeyProvider: (MapProviderMode) -> String = { "" },
    private val onEvent: (String, Array<Pair<String, Any?>>) -> Unit = { name, attrs ->
        AppLog.event(name, *attrs)
    },
    private val linkResolver: SharedLinkResolver = HttpGoogleMapsLinkResolver(dispatchers.io),
) : ViewModel() {

    private val _state = MutableStateFlow(
        RouteState(downloadedZones = offlineZoneStore?.downloadedZones?.value ?: emptySet())
    )
    val state = _state.asStateFlow()

    private val _predictions = MutableStateFlow<List<PlacePrediction>>(emptyList())
    val predictions = _predictions.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()

    private val _saved = MutableStateFlow<List<SavedLocation>>(emptyList())
    val saved = _saved.asStateFlow()

    private val _savedRoutes = MutableStateFlow<List<SavedRoute>>(emptyList())
    val savedRoutes = _savedRoutes.asStateFlow()

    private val _recents = MutableStateFlow<List<SharedLocation>>(emptyList())
    val recents = _recents.asStateFlow()

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError = _searchError.asStateFlow()

    private val _activeStopIndex = MutableStateFlow<Int?>(null)
    val activeStopIndex = _activeStopIndex.asStateFlow()

    private val _prefetchCommands = MutableSharedFlow<RoutePrefetchCommand>(extraBufferCapacity = 4)
    val prefetchCommands = _prefetchCommands.asSharedFlow()

    private val _events = MutableSharedFlow<RouteEvent>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    private val mapSystem: MapSystem get() = activeMapSystem.value
    private var predictionSearch: PlacesSearchService? = null

    private var routeJob: Job? = null
    private var searchRefreshJob: Job? = null
    private var shareResolveJob: Job? = null
    private var shareGeocodeJob: Job? = null
    private var lastProviderSignature: String = currentProviderSignature()

    init {
        reloadSaved()
        loadRecents()
        viewModelScope.launch { repo.revision.collect { reloadSaved() } }
        viewModelScope.launch(dispatchers.main) {
            activeMapSystem.collect { onMapProviderModeChanged() }
        }

        if (offlineZoneStore != null) {
            viewModelScope.launch(dispatchers.main) {
                offlineZoneStore.downloadedZones.collect { zones ->
                    _state.update { it.copy(downloadedZones = zones) }
                    evaluateOsmZoneCoverage(recomputeIfCovered = true)
                }
            }
            viewModelScope.launch(dispatchers.main) {
                offlineZoneStore.catalogState.collect {
                    evaluateOsmZoneCoverage(recomputeIfCovered = false)
                }
            }
        }

        viewModelScope.launch {
            _searchQuery
                .debounce(300)
                .distinctUntilChanged()
                .collect { query ->
                    fetchPredictions(query)
                }
        }
    }

    private fun reloadSaved() = viewModelScope.launch {
        _saved.value = withContext(dispatchers.io) { repo.savedLocations() }
        _savedRoutes.value = withContext(dispatchers.io) { repo.savedRoutes() }
    }

    private fun loadRecents() = viewModelScope.launch {
        _recents.value = withContext(dispatchers.io) { repo.recentLocations() }
    }

    fun setSearchQuery(query: String) {
        searchRefreshJob?.cancel()
        _searchQuery.value = query
        _searchError.value = null
    }

    fun clearSearch() {
        searchRefreshJob?.cancel()
        _searchQuery.value = ""
        _predictions.value = emptyList()
        predictionSearch = null
        _searchError.value = null
    }

    private suspend fun fetchPredictions(query: String) {
        if (query.isBlank()) {
            _predictions.value = emptyList()
            _searchError.value = null
            return
        }
        val system = mapSystem
        val signature = currentProviderSignature(system)
        when (val result = system.search.searchPredictions(query)) {
            is PlacesSearchResult.Success -> {
                if (_searchQuery.value == query && currentProviderSignature() == signature) {
                    predictionSearch = system.search
                    _predictions.value = result.predictions
                    _searchError.value = null
                }
            }
            is PlacesSearchResult.Error -> {
                if (_searchQuery.value == query && currentProviderSignature() == signature) {
                    predictionSearch = null
                    _predictions.value = emptyList()
                    _searchError.value = result.message
                }
            }
        }
    }

    fun selectRecent(loc: SharedLocation) {
        val index = _activeStopIndex.value ?: 0
        setStopLocation(index, loc)
        _activeStopIndex.value = null
        clearSearch()
    }

    fun selectPrediction(prediction: PlacePrediction) {
        val targetIndex = _activeStopIndex.value ?: 0
        viewModelScope.launch {
            val search = predictionSearch?.takeIf { prediction in _predictions.value } ?: mapSystem.search
            val resolved = search.fetchPlaceLocation(prediction.placeId, prediction.primaryText)
                ?: return@launch
            setStopLocation(targetIndex, resolved)
            _activeStopIndex.value = null
            clearSearch()
        }
    }

    fun saveCurrentDestination(name: String, note: String = "") {
        val d = _state.value.destination ?: return
        viewModelScope.launch {
            repo.addSaved(name.ifBlank { d.name }, d.lat, d.lng, note)
        }
    }

    fun renameSaved(loc: SavedLocation, name: String, note: String) {
        viewModelScope.launch { repo.renameSaved(loc, name, note) }
    }

    fun deleteSaved(loc: SavedLocation) {
        viewModelScope.launch { repo.deleteSaved(loc) }
    }

    fun selectSaved(loc: SavedLocation) {
        val index = _activeStopIndex.value ?: 0
        setStopLocation(index, SharedLocation(name = loc.name, lat = loc.lat, lng = loc.lng))
        _activeStopIndex.value = null
        clearSearch()
    }

    /**
     * Extracts destination coordinates from shared Google Maps text, shortened `maps.app.goo.gl`
     * links, `maps.google.com` URLs, or `geo:` URIs and opens the Route screen.
     */
    fun handleSharedText(text: String, subject: String? = null) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        shareResolveJob?.cancel()
        shareGeocodeJob?.cancel()

        val directCoords = LocationParser.extractCoords(trimmed)
        if (directCoords != null) {
            applySharedDestination(
                lat = directCoords.first,
                lng = directCoords.second,
                rawText = trimmed,
                resolvedUrl = null,
                subject = subject,
            )
            return
        }

        val shareUrl = SharedLocationParser.extractShareUrl(trimmed)
        if (shareUrl == null || !HttpGoogleMapsLinkResolver.isExpandableMapsShortUrl(shareUrl)) {
            AppLog.w(TAG, "Could not extract coordinates from shared text (len=${trimmed.length})")
            _events.tryEmit(RouteEvent.ShowToast("Could not read location from the shared link."))
            return
        }

        _state.update {
            it.copy(
                pendingNavigate = true,
                routing = true,
                routeError = null,
            )
        }
        shareResolveJob = viewModelScope.launch {
            val resolved = linkResolver.resolve(shareUrl)
            val resolvedCoords = resolved?.let { LocationParser.extractCoords(it) }
            if (resolvedCoords != null) {
                applySharedDestination(
                    lat = resolvedCoords.first,
                    lng = resolvedCoords.second,
                    rawText = trimmed,
                    resolvedUrl = resolved,
                    subject = subject,
                )
                return@launch
            }

            val fallbackQuery = SharedLocationParser.extractLabel(
                text = trimmed,
                resolvedUrl = resolved,
                subject = subject,
            )
            if (fallbackQuery != null) {
                val search = mapSystem.search
                val searchRes = search.searchPredictions(fallbackQuery)
                if (searchRes is PlacesSearchResult.Success && searchRes.predictions.isNotEmpty()) {
                    val top = searchRes.predictions.first()
                    val fetched = search.fetchPlaceLocation(top.placeId, top.primaryText)
                    if (fetched != null) {
                        _state.update {
                            RouteState(
                                stops = listOf(RouteStop(location = fetched)),
                                pendingNavigate = true,
                                downloadedZones = it.downloadedZones,
                            )
                        }
                        computeRouteFromCurrentStops()
                        return@launch
                    }
                }
            }

            _state.update { it.copy(routing = false) }
            _events.tryEmit(
                RouteEvent.ShowToast("Could not open shared Google Maps link. Check internet or share coordinates.")
            )
        }
    }

    private fun applySharedDestination(
        lat: Double,
        lng: Double,
        rawText: String,
        resolvedUrl: String?,
        subject: String?,
    ) {
        val extractedLabel = SharedLocationParser.extractLabel(
            text = rawText,
            resolvedUrl = resolvedUrl,
            subject = subject,
        )
        val initialName = extractedLabel ?: "Shared location"
        val dest = SharedLocation(name = initialName, lat = lat, lng = lng)
        _state.update {
            RouteState(
                stops = listOf(RouteStop(location = dest)),
                pendingNavigate = true,
                downloadedZones = it.downloadedZones,
            )
        }
        computeRouteFromCurrentStops()

        if (extractedLabel == null) {
            shareGeocodeJob = viewModelScope.launch {
                val geocoded = mapSystem.search.reverseGeocode(lat, lng)
                    ?.takeIf { it.isNotBlank() }
                    ?: return@launch
                _state.update { current ->
                    val updatedStops = current.stops.mapIndexed { idx, stop ->
                        if (idx == current.stops.lastIndex &&
                            stop.location?.lat == lat &&
                            stop.location.lng == lng &&
                            stop.location.name == "Shared location"
                        ) {
                            stop.copy(location = stop.location.copy(name = geocoded))
                        } else {
                            stop
                        }
                    }
                    current.copy(stops = updatedStops)
                }
            }
        }
    }

    fun computeRoute(destLat: Double, destLng: Double, name: String? = null) {
        val initialName = name ?: "Dropped pin"
        val dest = SharedLocation(name = initialName, lat = destLat, lng = destLng)
        _state.value = _state.value.copy(
            stops = listOf(RouteStop(location = dest)),
            routing = true,
        )
        computeRouteFromCurrentStops()
    }

    fun setActiveStopIndex(index: Int?) {
        _activeStopIndex.value = index
    }

    fun addStop() {
        val currentStops = _state.value.stops.toMutableList()
        currentStops.add(RouteStop(location = null))
        _state.value = _state.value.copy(stops = currentStops)
        _activeStopIndex.value = currentStops.lastIndex
        clearSearch()
    }

    fun removeStop(index: Int) {
        val currentStops = _state.value.stops.toMutableList()
        if (index in currentStops.indices) {
            currentStops.removeAt(index)
            _state.value = _state.value.copy(stops = currentStops)
            val active = _activeStopIndex.value
            if (active != null) {
                if (active >= currentStops.size) {
                    _activeStopIndex.value = if (currentStops.isNotEmpty()) currentStops.lastIndex else null
                } else if (active == index) {
                    _activeStopIndex.value = null
                }
            }
            computeRouteFromCurrentStops()
        }
    }

    fun moveStop(fromIndex: Int, toIndex: Int) {
        val currentStops = _state.value.stops.toMutableList()
        if (fromIndex in currentStops.indices && toIndex in currentStops.indices) {
            val removed = currentStops.removeAt(fromIndex)
            currentStops.add(toIndex, removed)
            _state.value = _state.value.copy(stops = currentStops)
            val active = _activeStopIndex.value
            if (active == fromIndex) {
                _activeStopIndex.value = toIndex
            } else if (active == toIndex) {
                _activeStopIndex.value = fromIndex
            }
        }
    }

    fun finalizeStopOrder() {
        computeRouteFromCurrentStops()
    }

    fun setStopLocation(index: Int, location: SharedLocation) {
        val currentStops = _state.value.stops.toMutableList()
        while (currentStops.size <= index) {
            currentStops.add(RouteStop())
        }
        currentStops[index] = currentStops[index].copy(location = location)
        _state.value = _state.value.copy(stops = currentStops)
        computeRouteFromCurrentStops()
    }

    fun selectLocationFromMap(lat: Double, lng: Double) {
        val currentStops = _state.value.stops
        val targetIndex = if (currentStops.isEmpty()) 0 else (_activeStopIndex.value ?: 0)
        if (currentStops.isEmpty()) {
            _activeStopIndex.value = 0
        }
        clearSearch()
        viewModelScope.launch {
            val name = mapSystem.search.reverseGeocode(lat, lng) ?: "Dropped pin"
            setStopLocation(targetIndex, SharedLocation(name, lat, lng))
            _activeStopIndex.value = null
        }
    }

    private fun currentProviderSignature(system: MapSystem = mapSystem): String {
        val key = if (system.capabilities.requiresApiKey) activeApiKeyProvider(system.mode).trim() else ""
        return "${system.mode.prefValue}:$key"
    }

    fun onMapProviderModeChanged() {
        val system = mapSystem
        val newSignature = currentProviderSignature(system)
        val providerChanged = newSignature != lastProviderSignature
        lastProviderSignature = newSignature

        if (providerChanged && _searchError.value != null) {
            _searchError.value = null
        }

        val query = _searchQuery.value
        val isSearchInputActive = _state.value.stops.isEmpty() || _activeStopIndex.value != null
        if (providerChanged && query.isNotBlank() && isSearchInputActive) {
            searchRefreshJob?.cancel()
            searchRefreshJob = viewModelScope.launch {
                fetchPredictions(query)
            }
        }

        if (system.capabilities.requiresOfflineZones) {
            evaluateOsmZoneCoverage(recomputeIfCovered = true, forceRecomputeIfCovered = providerChanged)
            return
        }

        val current = _state.value
        val hadOsmIssue = current.zoneCoverageIssue != null
        val resolvedStops = current.stops.mapNotNull { it.location }

        if (hadOsmIssue || (providerChanged && current.routeError != null)) {
            _state.update {
                it.copy(
                    zoneCoverageIssue = null,
                    routeError = null,
                )
            }
        }

        if (resolvedStops.isNotEmpty() && (hadOsmIssue || providerChanged)) {
            computeRouteFromCurrentStops()
        }
    }

    fun onRouteOptionsChanged() {
        if (_state.value.stops.any { it.location != null }) {
            computeRouteFromCurrentStops()
        }
    }

    private fun evaluateOsmZoneCoverage(
        recomputeIfCovered: Boolean,
        forceRecomputeIfCovered: Boolean = false,
    ) {
        val current = _state.value
        if (!mapSystem.capabilities.requiresOfflineZones) {
            val existingIssue = current.zoneCoverageIssue
            if (existingIssue != null) {
                _state.update {
                    it.copy(
                        zoneCoverageIssue = null,
                        routeError = if (it.routeError == existingIssue.message) null else it.routeError,
                    )
                }
            }
            if (recomputeIfCovered && existingIssue != null && current.stops.any { it.location != null }) {
                computeRouteFromCurrentStops()
            }
            return
        }

        val resolvedStops = current.stops.mapNotNull { it.location }
        val catalogDescriptors = offlineZoneStore?.catalogState?.value?.catalog
            ?.allZones()?.map { it.toDescriptor() }.orEmpty()
        val coverage = ZoneCoverageValidator.validate(
            origin = lastKnownOriginProvider(),
            stops = resolvedStops.map { it.name to GeoPoint(it.lat, it.lng) },
            downloadedZones = current.downloadedZones,
            catalogZones = catalogDescriptors,
        )
        when (coverage) {
            is ZoneCoverageResult.Issue -> {
                routeJob?.cancel()
                _state.update {
                    it.copy(
                        route = null,
                        routeOptions = emptyList(),
                        selectedRouteIndex = 0,
                        routing = false,
                        routeError = if (resolvedStops.isNotEmpty()) coverage.message else null,
                        distanceText = null,
                        durationText = null,
                        etaText = null,
                        trafficDelaySeconds = 0.0,
                        zoneCoverageIssue = coverage,
                    )
                }
            }
            is ZoneCoverageResult.Covered -> {
                val hadIssue = current.zoneCoverageIssue != null
                _state.update {
                    it.copy(
                        zoneCoverageIssue = null,
                        routeError = if (hadIssue) null else it.routeError,
                    )
                }
                if (recomputeIfCovered && (hadIssue || forceRecomputeIfCovered) && resolvedStops.isNotEmpty()) {
                    computeRouteFromCurrentStops()
                }
            }
        }
    }

    fun computeRouteFromCurrentStops() {
        routeJob?.cancel()
        val resolvedStops = _state.value.stops.mapNotNull { it.location }
        val catalogDescriptors = offlineZoneStore?.catalogState?.value?.catalog
            ?.allZones()?.map { it.toDescriptor() }.orEmpty()
        if (resolvedStops.isEmpty()) {
            val osmIssue = if (mapSystem.capabilities.requiresOfflineZones) {
                ZoneCoverageValidator.validate(
                    origin = lastKnownOriginProvider(),
                    stops = emptyList(),
                    downloadedZones = _state.value.downloadedZones,
                    catalogZones = catalogDescriptors,
                ) as? ZoneCoverageResult.Issue
            } else {
                null
            }
            _state.update {
                it.copy(
                    route = null,
                    routeOptions = emptyList(),
                    selectedRouteIndex = 0,
                    routing = false,
                    routeError = null,
                    distanceText = null,
                    durationText = null,
                    etaText = null,
                    trafficDelaySeconds = 0.0,
                    zoneCoverageIssue = osmIssue,
                )
            }
            return
        }

        val origin = lastKnownOriginProvider()

        if (mapSystem.capabilities.requiresOfflineZones) {
            val coverage = ZoneCoverageValidator.validate(
                origin = origin,
                stops = resolvedStops.map { it.name to GeoPoint(it.lat, it.lng) },
                downloadedZones = _state.value.downloadedZones,
                catalogZones = catalogDescriptors,
            )
            if (coverage is ZoneCoverageResult.Issue) {
                _state.update {
                    it.copy(
                        route = null,
                        routeOptions = emptyList(),
                        selectedRouteIndex = 0,
                        routing = false,
                        routeError = coverage.message,
                        distanceText = null,
                        durationText = null,
                        etaText = null,
                        trafficDelaySeconds = 0.0,
                        zoneCoverageIssue = coverage,
                    )
                }
                return
            }
            _state.update { it.copy(zoneCoverageIssue = null) }
        } else if (_state.value.zoneCoverageIssue != null) {
            _state.update { it.copy(zoneCoverageIssue = null) }
        }

        _state.update { it.copy(routing = true, routeError = null) }

        if (origin == null) {
            AppLog.w(TAG, "computeRouteFromCurrentStops: no last-known location — GPS not fixed yet")
            _state.update {
                it.copy(
                    route = null,
                    routeOptions = emptyList(),
                    selectedRouteIndex = 0,
                    routing = false,
                    routeError = "Waiting for GPS fix to calculate route.",
                    distanceText = null,
                    durationText = null,
                    etaText = null,
                    trafficDelaySeconds = 0.0,
                )
            }
            return
        }

        val requestedSystem = mapSystem
        val requestedSignature = currentProviderSignature(requestedSystem)
        routeJob = viewModelScope.launch {
            val stopGeoPoints = resolvedStops.map { GeoPoint(it.lat, it.lng) }
            val outcome = requestedSystem.router.route(origin, stopGeoPoints)
            if (currentProviderSignature() != requestedSignature) return@launch
            when (outcome) {
                is RouteOutcome.Success -> {
                    val options = outcome.allRoutes
                    val r = options.first()
                    val lastStop = resolvedStops.last()
                    _recents.value = repo.addRecent(lastStop)

                    _state.update {
                        it.copy(
                            route = r,
                            routeOptions = options,
                            selectedRouteIndex = 0,
                            routing = false,
                            routeError = null,
                            distanceText = fmtKm(r.totalMeters),
                            durationText = fmtDuration(r.totalSeconds),
                            etaText = fmtEta(r.totalSeconds),
                            trafficDelaySeconds = maxOf(0.0, r.totalSeconds - r.staticSeconds),
                        )
                    }
                }
                is RouteOutcome.Failure -> {
                    _state.update {
                        it.copy(
                            route = null,
                            routeOptions = emptyList(),
                            selectedRouteIndex = 0,
                            routing = false,
                            routeError = outcome.message,
                            distanceText = null,
                            durationText = null,
                            etaText = null,
                            trafficDelaySeconds = 0.0,
                        )
                    }
                }
            }
        }
    }

    fun selectRouteOption(index: Int) {
        val current = _state.value
        if (index !in current.routeOptions.indices || index == current.selectedRouteIndex) return
        val selected = current.routeOptions[index]
        _state.update {
            it.copy(
                route = selected,
                selectedRouteIndex = index,
                distanceText = fmtKm(selected.totalMeters),
                durationText = fmtDuration(selected.totalSeconds),
                etaText = fmtEta(selected.totalSeconds),
                trafficDelaySeconds = maxOf(0.0, selected.totalSeconds - selected.staticSeconds),
            )
        }
    }

    fun saveActiveRouteOffline(routeName: String = "") {
        val currentRoute = _state.value.route ?: return
        val currentDest = _state.value.destination ?: return
        val origin = currentRoute.geometry.firstOrNull() ?: return
        val dest = currentRoute.geometry.lastOrNull() ?: return

        viewModelScope.launch {
            val fromName = "Start Location"
            val toName = currentDest.name.ifBlank { "Destination" }
            val name = routeName.ifBlank { "$fromName to $toName" }

            val outboundJson = RouteJsonCodec.toJson(currentRoute)
            val returnRoute = (mapSystem.router.route(dest, listOf(origin)) as? RouteOutcome.Success)?.route
                ?: RouteJsonCodec.createReverseRoute(currentRoute)
            val returnJson = RouteJsonCodec.toJson(returnRoute)

            val savedItem = SavedRoute(
                name = name,
                fromName = fromName,
                toName = toName,
                fromLat = origin.lat,
                fromLng = origin.lng,
                toLat = dest.lat,
                toLng = dest.lng,
                distanceMeters = currentRoute.totalMeters,
                durationSeconds = currentRoute.totalSeconds,
                routeJson = outboundJson,
                returnRouteJson = returnJson,
                isDownloaded = true,
            )

            repo.addSavedRoute(savedItem)
            onEvent("offline_route_saved", arrayOf("distance_km" to (savedItem.distanceMeters / 1000.0)))
            _prefetchCommands.tryEmit(
                RoutePrefetchCommand.PrefetchCorridors(
                    geometries = listOf(currentRoute.geometry, returnRoute.geometry),
                    persistent = true,
                )
            )
        }
    }

    fun loadSavedRoute(savedRoute: SavedRoute, isReturn: Boolean = false) {
        val jsonStr = if (isReturn) savedRoute.returnRouteJson.ifBlank { savedRoute.routeJson } else savedRoute.routeJson
        val r = RouteJsonCodec.fromJson(jsonStr)
            ?: RouteJsonCodec.fromJson(savedRoute.routeJson)

        if (r == null) {
            AppLog.e(TAG, "Failed to load saved offline route ${savedRoute.name}")
            return
        }

        val destName = if (isReturn) savedRoute.fromName else savedRoute.toName
        val destLat = if (isReturn) savedRoute.fromLat else savedRoute.toLat
        val destLng = if (isReturn) savedRoute.fromLng else savedRoute.toLng

        val destLocation = SharedLocation(name = destName, lat = destLat, lng = destLng)

        val savedIssue = if (mapSystem.capabilities.requiresOfflineZones) {
            val originPt = if (isReturn) {
                GeoPoint(savedRoute.toLat, savedRoute.toLng)
            } else {
                GeoPoint(savedRoute.fromLat, savedRoute.fromLng)
            }
            val catalogDescriptors = offlineZoneStore?.catalogState?.value?.catalog
                ?.allZones()?.map { it.toDescriptor() }.orEmpty()
            ZoneCoverageValidator.validate(
                origin = originPt,
                stops = listOf(destName to GeoPoint(destLat, destLng)),
                downloadedZones = _state.value.downloadedZones,
                catalogZones = catalogDescriptors,
            ) as? ZoneCoverageResult.Issue
        } else {
            null
        }

        if (savedIssue != null) {
            _state.update {
                RouteState(
                    stops = listOf(RouteStop(location = destLocation)),
                    route = null,
                    routing = false,
                    routeError = savedIssue.message,
                    downloadedZones = it.downloadedZones,
                    zoneCoverageIssue = savedIssue,
                )
            }
            return
        }

        _state.update {
            RouteState(
                stops = listOf(RouteStop(location = destLocation)),
                route = r,
                routeOptions = listOf(r),
                selectedRouteIndex = 0,
                routing = false,
                distanceText = fmtKm(r.totalMeters),
                durationText = fmtDuration(r.totalSeconds),
                etaText = fmtEta(r.totalSeconds),
                trafficDelaySeconds = 0.0,
                downloadedZones = it.downloadedZones,
            )
        }

        _prefetchCommands.tryEmit(
            RoutePrefetchCommand.SetDestinationAndPrefetch(
                name = destName,
                lat = destLat,
                lng = destLng,
                route = r,
                persistent = true,
            )
        )
        onEvent(
            "offline_route_loaded",
            arrayOf("direction" to if (isReturn) "return" else "outbound"),
        )
    }

    fun deleteSavedRoute(savedRoute: SavedRoute) {
        viewModelScope.launch {
            repo.deleteSavedRoute(savedRoute)
        }
    }

    fun onNavigated() {
        _state.value = _state.value.copy(pendingNavigate = false)
    }

    fun clear() {
        routeJob?.cancel()
        val currentZones = _state.value.downloadedZones
        _state.value = RouteState(downloadedZones = currentZones)
        _activeStopIndex.value = null
        evaluateOsmZoneCoverage(recomputeIfCovered = false)
    }

    private fun fmtKm(m: Double) = "%.0f km".format(m / 1000.0)

    private fun fmtDuration(sec: Double): String {
        val total = (sec / 60.0).toInt()
        return if (total >= 60) "${total / 60}h ${total % 60}m" else "${total}m"
    }

    private fun fmtEta(sec: Double): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(
            Date(timeSource.wallTimeMs() + (sec * 1000).toLong())
        )

    private companion object {
        const val TAG = "RouteViewModel"
    }
}
