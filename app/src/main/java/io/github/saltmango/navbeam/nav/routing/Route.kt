package io.github.saltmango.navbeam.nav.routing

import io.github.saltmango.navbeam.core.GeoPoint

/** Maneuver glyph codes are mapped to hardware profile bytes in `dash/protocol/ManeuverDashMapper.kt`. */
enum class ManeuverType {
    CONTINUE,
    TURN_LEFT,
    TURN_RIGHT,
    SLIGHT_LEFT,
    SLIGHT_RIGHT,
    SHARP_LEFT,
    SHARP_RIGHT,
    UTURN,
    ROUNDABOUT,
    DEPART,
    ARRIVE;

    companion object {
        /** Map an OSRM or Google step maneuver (type + modifier) to our enum. */
        fun fromOsrm(type: String?, modifier: String?): ManeuverType = when (type) {
            "depart" -> DEPART
            "arrive" -> ARRIVE
            "roundabout", "rotary" -> ROUNDABOUT
            "fork", "end of road", "turn", "new name", "continue", "merge", "on ramp", "off ramp" ->
                when (modifier) {
                    "left" -> TURN_LEFT
                    "right" -> TURN_RIGHT
                    "slight left" -> SLIGHT_LEFT
                    "slight right" -> SLIGHT_RIGHT
                    "sharp left" -> SHARP_LEFT
                    "sharp right" -> SHARP_RIGHT
                    "uturn" -> UTURN
                    else -> CONTINUE
                }
            else -> CONTINUE
        }

        fun fromGoogle(maneuver: String?, instruction: String? = null): ManeuverType {
            val token = maneuver?.lowercase()?.replace("_", "-")
            if (token != null) {
                val matched = when (token) {
                    "turn-left" -> TURN_LEFT
                    "turn-right" -> TURN_RIGHT
                    "turn-slight-left" -> SLIGHT_LEFT
                    "turn-slight-right" -> SLIGHT_RIGHT
                    "turn-sharp-left" -> SHARP_LEFT
                    "turn-sharp-right" -> SHARP_RIGHT
                    "uturn-left", "uturn-right" -> UTURN
                    "roundabout-left", "roundabout-right" -> ROUNDABOUT
                    "ramp-left" -> SLIGHT_LEFT
                    "ramp-right" -> SLIGHT_RIGHT
                    "merge" -> CONTINUE
                    "straight" -> CONTINUE
                    "fork-left" -> SLIGHT_LEFT
                    "fork-right" -> SLIGHT_RIGHT
                    "destination" -> ARRIVE
                    else -> null
                }
                if (matched != null) return matched
            }

            if (instruction != null) {
                val lower = instruction.lowercase()
                return when {
                    "destination" in lower || "arrive" in lower || "reached" in lower -> ARRIVE
                    "u-turn" in lower || "uturn" in lower -> UTURN
                    "roundabout" in lower || "rotary" in lower -> ROUNDABOUT
                    "slight left" in lower -> SLIGHT_LEFT
                    "slight right" in lower -> SLIGHT_RIGHT
                    "sharp left" in lower -> SHARP_LEFT
                    "sharp right" in lower -> SHARP_RIGHT
                    "turn left" in lower || "take left" in lower || "bear left" in lower || "keep left" in lower -> TURN_LEFT
                    "turn right" in lower || "take right" in lower || "bear right" in lower || "keep right" in lower -> TURN_RIGHT
                    else -> CONTINUE
                }
            }
            return CONTINUE
        }
    }
}

/** One routing instruction located at a point along the geometry. */
data class Maneuver(
    val type: ManeuverType,
    val instruction: String,
    val location: GeoPoint,
    /** Cumulative distance (m) from the route start to this maneuver's location. */
    val cumulativeMeters: Double,
    val rawGoogleManeuver: String? = null,
)

/** Vehicle routing profile used when computing routes. */
enum class RouteTravelMode(
    val prefValue: String,
    val label: String,
) {
    TWO_WHEELER(prefValue = "two_wheeler", label = "Two-Wheeler"),
    CAR(prefValue = "car", label = "Car");

    companion object {
        fun fromPref(value: String?): RouteTravelMode =
            entries.firstOrNull { it.prefValue.equals(value?.trim(), ignoreCase = true) }
                ?: TWO_WHEELER

        fun fromLabel(label: String): RouteTravelMode =
            entries.firstOrNull { it.label == label } ?: TWO_WHEELER
    }
}

/** Preferences controlling vehicle profile and which road features a computed route avoids. */
data class RouteOptions(
    val avoidTolls: Boolean = false,
    val avoidHighways: Boolean = false,
    val avoidFerries: Boolean = false,
    val travelMode: RouteTravelMode = RouteTravelMode.TWO_WHEELER,
)

/** A computed road route from origin to destination. */
data class Route(
    val geometry: List<GeoPoint>,
    val maneuvers: List<Maneuver>,
    val totalMeters: Double,
    val totalSeconds: Double,
    val staticSeconds: Double = totalSeconds,
    /** Cumulative distance (m) at each geometry vertex — same length as [geometry]. */
    val cumulative: DoubleArray,
    /** Optional short road/corridor summary (e.g. `"NH 66"`). */
    val summary: String = "",
) {
    val destination: GeoPoint? get() = geometry.lastOrNull()
}
