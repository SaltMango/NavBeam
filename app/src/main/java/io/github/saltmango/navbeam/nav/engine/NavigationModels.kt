package io.github.saltmango.navbeam.nav.engine

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.nav.routing.Maneuver

enum class NavigationGpsStatus {
    GOOD,
    WEAK,
    LOST,
}

data class RouteProgress(
    val progress: Double = 0.0,
    val remainingDistance: Double? = null,
    val etaSeconds: Int? = null,
    val etaArrivalMs: Long = 0L,
    val offRoute: Boolean = false,
    val recalculating: Boolean = false,
)

data class ManeuverState(
    val nextManeuver: Maneuver? = null,
    val secondaryManeuver: Maneuver? = null,
)

data class GpsState(
    val matchedLat: Double? = null,
    val matchedLng: Double? = null,
    val riderBearing: Float = 0f,
    val gpsStatus: NavigationGpsStatus = NavigationGpsStatus.LOST,
)

data class Destination(
    val name: String,
    val latitude: Double,
    val longitude: Double,
)

data class DestinationState(
    val destination: Destination? = null,
    val arrived: Boolean = false,
)

data class NavigationState(
    val progress: RouteProgress = RouteProgress(),
    val maneuver: ManeuverState = ManeuverState(),
    val gps: GpsState = GpsState(),
    val destination: DestinationState = DestinationState(),
)

data class CompiledRoute(
    val geometry: List<GeoPoint>,
    val maneuvers: List<Maneuver>,
    val totalMeters: Double,
    val totalSeconds: Double,
    val cumulative: DoubleArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as CompiledRoute
        if (geometry != other.geometry) return false
        if (maneuvers != other.maneuvers) return false
        if (totalMeters != other.totalMeters) return false
        if (totalSeconds != other.totalSeconds) return false
        if (!cumulative.contentEquals(other.cumulative)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = geometry.hashCode()
        result = 31 * result + maneuvers.hashCode()
        result = 31 * result + totalMeters.hashCode()
        result = 31 * result + totalSeconds.hashCode()
        result = 31 * result + cumulative.contentHashCode()
        return result
    }
}

sealed interface NavigationEvent {
    data class ManeuverAnnounce(
        val maneuver: Maneuver?,
        val distanceM: Double,
        val remainingM: Double,
    ) : NavigationEvent

    data class Arrived(
        val remainingM: Double,
    ) : NavigationEvent

    data class RequestReroute(
        val location: NavigationLocation,
        val destination: Destination,
    ) : NavigationEvent
}

data class NavigationResult(
    val state: NavigationState,
    val event: NavigationEvent? = null,
)
