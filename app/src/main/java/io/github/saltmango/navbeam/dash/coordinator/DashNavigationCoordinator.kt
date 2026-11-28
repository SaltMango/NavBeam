package io.github.saltmango.navbeam.dash.coordinator

import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.nav.engine.CompiledRoute
import io.github.saltmango.navbeam.nav.engine.Destination
import io.github.saltmango.navbeam.nav.engine.NavigationEngine
import io.github.saltmango.navbeam.nav.engine.NavigationEvent
import io.github.saltmango.navbeam.nav.engine.NavigationGpsStatus
import io.github.saltmango.navbeam.nav.engine.NavigationResult
import io.github.saltmango.navbeam.nav.engine.NavigationState
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouteRouter
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Snapshot of navigation coordinator outputs mapped into ViewModel UI state and render frames. */
data class NavCoordinatorSnapshot(
    val destinationName: String? = null,
    val destLatLng: Pair<Double, Double>? = null,
    val hasDestination: Boolean = false,
    val hasRoute: Boolean = false,
    val routePoints: List<GeoPoint> = emptyList(),
    val hasGps: Boolean = false,
    val gpsStatus: NavigationGpsStatus = NavigationGpsStatus.LOST,
    val riderLat: Double? = null,
    val riderLng: Double? = null,
    val riderBearing: Float = 0f,
    val remainingMeters: Double? = null,
    val remainingKm: Double? = null,
    val etaMinutes: Int? = null,
    val etaArrival: String? = null,
    val etaArrivalMs: Long = 0L,
    val maneuver: String? = null,
    val offRoute: Boolean = false,
    val recalculating: Boolean = false,
    val nextTurnDistanceM: Double? = null,
)

/** GPS and reroute telemetry aggregated over a single ride session. */
data class NavigationTelemetryStats(
    val gpsAccuracyAvg: Double,
    val gpsFixCount: Int,
    val gpsIntervalAvgMs: Long,
    val gpsDropsCount: Int,
    val rerouteCount: Int,
)

/**
 * Coordinates location stream updates, 1 Hz GPS-loss watchdog ticks, turn-by-turn engine
 * progression, voice cue announcements, and debounced off-route rerouting.
 */
class DashNavigationCoordinator(
    private val navEngine: NavigationEngine,
    private val routeRouter: RouteRouter,
    private val announceCue: (Maneuver?, Double, Double) -> Unit,
    private val lastKnownLocationProvider: () -> NavigationLocation?,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "DashNavCoordinator"
        private const val WATCHDOG_INTERVAL_MS = 1_000L
    }

    private val _state = MutableStateFlow(NavCoordinatorSnapshot())
    val state: StateFlow<NavCoordinatorSnapshot> = _state.asStateFlow()

    var onNavigationState: ((NavigationState) -> Unit)? = null
    var onLocationUpdated: ((NavigationLocation?) -> Unit)? = null
    var onRouteGeometryUpdated: ((List<GeoPoint>) -> Unit)? = null
    var onRouteReset: (() -> Unit)? = null
    var onDestinationCardChanged: ((name: String, lat: Double?, lng: Double?) -> Unit)? = null
    var onClearFrameSignature: (() -> Unit)? = null

    @Volatile private var currentStops: List<SharedLocation> = emptyList()
    @Volatile private var rerouting = false
    @Volatile private var latestLoc: NavigationLocation? = null

    private var lastGpsStatus = NavigationGpsStatus.LOST
    private var gpsAccuracySum = 0.0
    private var gpsAccuracyCount = 0
    private var lastGpsFixTimeMs = 0L
    private var gpsFixIntervalSumMs = 0L
    private var gpsFixIntervalCount = 0
    private var gpsDropsCount = 0
    private var rerouteCount = 0

    private var locationJob: Job? = null
    private var watchdogJob: Job? = null

    fun bind(locationFlow: Flow<NavigationLocation?>) {
        if (locationJob != null) return
        locationJob = scope.launch(dispatchers.location) {
            locationFlow.collect { loc -> onLocationSample(loc) }
        }
        watchdogJob = scope.launch(dispatchers.default) {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                onWatchdogTick()
            }
        }
    }

    fun onLocationSample(loc: NavigationLocation?) {
        latestLoc = loc
        if (loc != null) {
            gpsAccuracySum += loc.accuracy
            gpsAccuracyCount++
            val lastFix = lastGpsFixTimeMs
            val fixTime = loc.timeMs
            if (lastFix > 0L) {
                val interval = fixTime - lastFix
                if (interval > 0L) {
                    gpsFixIntervalSumMs += interval
                    gpsFixIntervalCount++
                }
            }
            lastGpsFixTimeMs = fixTime
        }
        val result = navEngine.onLocation(loc)
        processNavigationResult(result)
    }

    fun onWatchdogTick() {
        val result = navEngine.onLocation(null)
        processNavigationResult(result)
    }

    fun setDestination(
        name: String,
        lat: Double?,
        lng: Double?,
        stops: List<SharedLocation> = emptyList(),
    ) {
        currentStops = stops
        _state.update {
            it.copy(
                destinationName = name,
                destLatLng = if (lat != null && lng != null) lat to lng else null,
                hasDestination = lat != null && lng != null,
                hasRoute = false,
                routePoints = emptyList(),
            )
        }
        if (lat != null && lng != null) {
            onDestinationCardChanged?.invoke(name, lat, lng)
            navEngine.setDestination(Destination(name, lat, lng))
            fetchRoute(lat, lng, stops)
        } else {
            navEngine.clearDestination()
            onDestinationCardChanged?.invoke("NavBeam", null, null)
        }
    }

    fun exitNavigation() {
        currentStops = emptyList()
        navEngine.clearDestination()
        navEngine.clearRoute()
        onClearFrameSignature?.invoke()
        _state.update {
            it.copy(
                destinationName = null,
                destLatLng = null,
                hasDestination = false,
                hasRoute = false,
                routePoints = emptyList(),
                remainingMeters = null,
                remainingKm = null,
                etaMinutes = null,
                etaArrival = null,
                etaArrivalMs = 0L,
                maneuver = null,
                offRoute = false,
                recalculating = false,
                nextTurnDistanceM = null,
            )
        }
        onDestinationCardChanged?.invoke("NavBeam", null, null)
    }

    fun currentNavigationState(): NavigationState = navEngine.currentState()

    fun currentRoute(): CompiledRoute? = navEngine.currentRoute()

    fun currentStopNames(): List<String> = currentStops.map { it.name }

    fun resetTelemetryMetrics() {
        gpsAccuracySum = 0.0
        gpsAccuracyCount = 0
        rerouteCount = 0
        lastGpsFixTimeMs = 0L
        gpsFixIntervalSumMs = 0L
        gpsFixIntervalCount = 0
        gpsDropsCount = 0
    }

    fun telemetryStats(): NavigationTelemetryStats = NavigationTelemetryStats(
        gpsAccuracyAvg = if (gpsAccuracyCount > 0) gpsAccuracySum / gpsAccuracyCount else 0.0,
        gpsFixCount = gpsAccuracyCount,
        gpsIntervalAvgMs = if (gpsFixIntervalCount > 0) gpsFixIntervalSumMs / gpsFixIntervalCount else 0L,
        gpsDropsCount = gpsDropsCount,
        rerouteCount = rerouteCount,
    )

    fun shutdown() {
        locationJob?.cancel()
        locationJob = null
        watchdogJob?.cancel()
        watchdogJob = null
    }

    private fun fetchRoute(destLat: Double, destLng: Double, stops: List<SharedLocation>) {
        val loc = lastKnownLocationProvider()
        if (loc == null) {
            AppLog.w(TAG, "fetchRoute: no origin location yet")
            return
        }
        scope.launch(dispatchers.main) {
            val stopPoints = if (stops.isNotEmpty()) {
                stops.map { GeoPoint(it.lat, it.lng) }
            } else {
                listOf(GeoPoint(destLat, destLng))
            }
            when (val outcome = routeRouter.routeWithOutcome(GeoPoint(loc.latitude, loc.longitude), stopPoints)) {
                is RouteOutcome.Success -> {
                    val r = outcome.route
                    val compRoute = CompiledRoute(
                        geometry = r.geometry,
                        maneuvers = r.maneuvers,
                        totalMeters = r.totalMeters,
                        totalSeconds = r.totalSeconds,
                        cumulative = r.cumulative,
                    )
                    onRouteReset?.invoke()
                    navEngine.setRoute(compRoute)
                    onRouteGeometryUpdated?.invoke(r.geometry)
                    _state.update { it.copy(hasRoute = true, routePoints = r.geometry) }
                    AppLog.i(TAG) { "Route ready: ${r.geometry.size} pts, ${r.totalMeters.toInt()} m" }
                }
                is RouteOutcome.Failure -> {
                    AppLog.w(TAG, "Router failed (${outcome.error}): ${outcome.message}")
                    AppLog.diag("route", "FAILED (${outcome.error}): ${outcome.message}")
                }
            }
        }
    }

    private fun processNavigationResult(result: NavigationResult) {
        val navState = result.state
        val nextGps = navState.gps.gpsStatus
        if ((nextGps == NavigationGpsStatus.WEAK || nextGps == NavigationGpsStatus.LOST) &&
            lastGpsStatus == NavigationGpsStatus.GOOD
        ) {
            gpsDropsCount++
        }
        lastGpsStatus = nextGps

        val nextTurnM = navState.maneuver.nextManeuver?.let {
            (it.cumulativeMeters - navState.progress.progress).coerceAtLeast(0.0)
        } ?: navState.progress.remainingDistance

        val etaArrivalMs = navState.progress.etaArrivalMs
        val etaArrivalFormatted = if (etaArrivalMs > 0L) {
            SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(etaArrivalMs))
        } else {
            null
        }

        _state.update {
            it.copy(
                hasGps = latestLoc != null,
                gpsStatus = nextGps,
                riderLat = navState.gps.matchedLat,
                riderLng = navState.gps.matchedLng,
                riderBearing = navState.gps.riderBearing,
                remainingMeters = navState.progress.remainingDistance,
                remainingKm = navState.progress.remainingDistance?.let { d -> d / 1000.0 },
                etaMinutes = navState.progress.etaSeconds?.let { s -> (s / 60.0).roundToInt() },
                etaArrival = etaArrivalFormatted,
                etaArrivalMs = etaArrivalMs,
                maneuver = navState.maneuver.nextManeuver?.instruction,
                offRoute = navState.progress.offRoute,
                recalculating = navState.progress.recalculating,
                nextTurnDistanceM = nextTurnM,
                hasDestination = navState.destination.destination != null,
            )
        }

        onNavigationState?.invoke(navState)
        onLocationUpdated?.invoke(latestLoc)

        when (val event = result.event) {
            is NavigationEvent.ManeuverAnnounce -> announceCue(event.maneuver, event.distanceM, event.remainingM)
            is NavigationEvent.Arrived -> announceCue(null, 0.0, event.remainingM)
            is NavigationEvent.RequestReroute -> triggerReroute(event.location, event.destination)
            null -> {}
        }
    }

    private fun triggerReroute(loc: NavigationLocation, dest: Destination) {
        if (rerouting) return
        rerouteCount++
        rerouting = true
        AppLog.i(TAG) { "Off-route -> rerouting" }
        AppLog.diag("reroute", "requesting new route")
        val startMs = timeSource.wallTimeMs()
        scope.launch(dispatchers.main) {
            try {
                val stopPoints = if (currentStops.isNotEmpty()) {
                    currentStops.map { GeoPoint(it.lat, it.lng) }
                } else {
                    listOf(GeoPoint(dest.latitude, dest.longitude))
                }
                val outcome = routeRouter.routeWithOutcome(
                    GeoPoint(loc.latitude, loc.longitude),
                    stopPoints,
                )
                val took = timeSource.wallTimeMs() - startMs
                when (outcome) {
                    is RouteOutcome.Success -> {
                        val r = outcome.route
                        val compRoute = CompiledRoute(
                            geometry = r.geometry,
                            maneuvers = r.maneuvers,
                            totalMeters = r.totalMeters,
                            totalSeconds = r.totalSeconds,
                            cumulative = r.cumulative,
                        )
                        onRouteReset?.invoke()
                        navEngine.setRoute(compRoute)
                        onRouteGeometryUpdated?.invoke(r.geometry)
                        _state.update { it.copy(hasRoute = true, routePoints = r.geometry) }
                        AppLog.i(TAG) { "Reroute ok: ${r.geometry.size} pts, ${r.totalMeters.toInt()} m" }
                        AppLog.diag("reroute", "new route in ${took}ms (${r.geometry.size} pts, ${r.totalMeters.toInt()} m)")
                    }
                    is RouteOutcome.Failure -> {
                        AppLog.w(TAG, "Reroute failed (${outcome.error}): ${outcome.message}")
                        AppLog.diag("reroute", "FAILED after ${took}ms (${outcome.error})")
                    }
                }
            } finally {
                rerouting = false
            }
        }
    }
}
