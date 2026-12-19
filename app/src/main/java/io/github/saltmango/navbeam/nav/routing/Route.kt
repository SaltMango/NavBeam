package io.github.saltmango.navbeam.nav.routing

import io.github.saltmango.navbeam.core.GeoPoint

/** Canonical provider-agnostic maneuver types mapped to hardware bytes in `dash/protocol/ManeuverDashMapper.kt`. */
enum class ManeuverType {
    CONTINUE,
    TURN_LEFT,
    TURN_RIGHT,
    SLIGHT_LEFT,
    SLIGHT_RIGHT,
    SHARP_LEFT,
    SHARP_RIGHT,
    KEEP_LEFT,
    KEEP_RIGHT,
    TURN_KEEP_LEFT,
    TURN_KEEP_RIGHT,
    FORK_LEFT,
    FORK_RIGHT,
    MERGE_UNSPECIFIED,
    MERGE_LEFT,
    MERGE_RIGHT,
    ON_RAMP_UNSPECIFIED,
    ON_RAMP_LEFT,
    ON_RAMP_RIGHT,
    ON_RAMP_SLIGHT_LEFT,
    ON_RAMP_SLIGHT_RIGHT,
    ON_RAMP_SHARP_LEFT,
    ON_RAMP_SHARP_RIGHT,
    ON_RAMP_KEEP_LEFT,
    ON_RAMP_KEEP_RIGHT,
    OFF_RAMP_UNSPECIFIED,
    OFF_RAMP_LEFT,
    OFF_RAMP_RIGHT,
    OFF_RAMP_SLIGHT_LEFT,
    OFF_RAMP_SLIGHT_RIGHT,
    OFF_RAMP_SHARP_LEFT,
    OFF_RAMP_SHARP_RIGHT,
    OFF_RAMP_KEEP_LEFT,
    OFF_RAMP_KEEP_RIGHT,
    UTURN,
    UTURN_COUNTERCLOCKWISE,
    ROUNDABOUT,
    ROUNDABOUT_COUNTERCLOCKWISE,
    FERRY_BOAT,
    FERRY_TRAIN,
    DEPART,
    ARRIVE,
    ARRIVE_LEFT,
    ARRIVE_RIGHT;

    val isArrive: Boolean
        get() = this == ARRIVE || this == ARRIVE_LEFT || this == ARRIVE_RIGHT

    val isRoundabout: Boolean
        get() = this == ROUNDABOUT || this == ROUNDABOUT_COUNTERCLOCKWISE

    companion object {
        private val ORDINAL_EXIT_REGEX = Regex("""\b([1-9])(?:st|nd|rd|th)\s+exit\b""")
        private val WORD_EXITS = listOf(
            "first exit" to 1,
            "second exit" to 2,
            "third exit" to 3,
            "fourth exit" to 4,
            "fifth exit" to 5,
            "sixth exit" to 6,
            "seventh exit" to 7,
            "eighth exit" to 8,
            "ninth exit" to 9,
        )
        private val NUMBERED_EXIT_REGEX = Regex("""\bexit\s+([1-9])\b""")

        /** Parse a 1..9 roundabout exit number from [instruction], or `0` if none is present. */
        fun parseRoundaboutExit(instruction: String?): Int {
            val lower = instruction?.lowercase()?.takeIf { it.isNotBlank() } ?: return 0
            ORDINAL_EXIT_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            for ((phrase, num) in WORD_EXITS) {
                if (phrase in lower) return num
            }
            NUMBERED_EXIT_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            return 0
        }

        /** Map an OSRM step maneuver `(type, modifier)` to canonical [ManeuverType]. */
        fun fromOsrm(type: String?, modifier: String?): ManeuverType {
            val normType = type?.trim()?.lowercase()
            val normMod = modifier?.trim()?.lowercase()
            return when (normType) {
                "depart" -> DEPART
                "arrive" -> when (normMod) {
                    "left", "slight left", "sharp left" -> ARRIVE_LEFT
                    "right", "slight right", "sharp right" -> ARRIVE_RIGHT
                    else -> ARRIVE
                }
                "roundabout", "rotary" -> when (normMod) {
                    "left", "slight left", "sharp left" -> ROUNDABOUT_COUNTERCLOCKWISE
                    else -> ROUNDABOUT
                }
                "fork" -> when (normMod) {
                    "left", "sharp left" -> FORK_LEFT
                    "right", "sharp right" -> FORK_RIGHT
                    "slight left" -> KEEP_LEFT
                    "slight right" -> KEEP_RIGHT
                    else -> CONTINUE
                }
                "merge" -> when (normMod) {
                    "left", "slight left", "sharp left" -> MERGE_LEFT
                    "right", "slight right", "sharp right" -> MERGE_RIGHT
                    else -> MERGE_UNSPECIFIED
                }
                "on ramp" -> when (normMod) {
                    "left" -> ON_RAMP_LEFT
                    "right" -> ON_RAMP_RIGHT
                    "slight left" -> ON_RAMP_SLIGHT_LEFT
                    "slight right" -> ON_RAMP_SLIGHT_RIGHT
                    "sharp left" -> ON_RAMP_SHARP_LEFT
                    "sharp right" -> ON_RAMP_SHARP_RIGHT
                    "uturn" -> UTURN
                    else -> ON_RAMP_UNSPECIFIED
                }
                "off ramp" -> when (normMod) {
                    "left" -> OFF_RAMP_LEFT
                    "right" -> OFF_RAMP_RIGHT
                    "slight left" -> OFF_RAMP_SLIGHT_LEFT
                    "slight right" -> OFF_RAMP_SLIGHT_RIGHT
                    "sharp left" -> OFF_RAMP_SHARP_LEFT
                    "sharp right" -> OFF_RAMP_SHARP_RIGHT
                    "uturn" -> UTURN
                    else -> OFF_RAMP_UNSPECIFIED
                }
                "end of road", "turn", "new name", "continue" -> when (normMod) {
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
        }

        /** Map a Google Routes API v2 or Directions API v1 maneuver token (with instruction fallback). */
        fun fromGoogle(maneuver: String?, instruction: String? = null): ManeuverType {
            val token = maneuver?.trim()?.uppercase()?.replace("-", "_")
            if (!token.isNullOrEmpty()) {
                val matched = when (token) {
                    "DEPART" -> DEPART
                    "DESTINATION" -> ARRIVE
                    "DESTINATION_LEFT" -> ARRIVE_LEFT
                    "DESTINATION_RIGHT" -> ARRIVE_RIGHT
                    "STRAIGHT", "NAME_CHANGE" -> CONTINUE
                    "TURN_LEFT" -> TURN_LEFT
                    "TURN_RIGHT" -> TURN_RIGHT
                    "TURN_SLIGHT_LEFT" -> SLIGHT_LEFT
                    "TURN_SLIGHT_RIGHT" -> SLIGHT_RIGHT
                    "TURN_SHARP_LEFT" -> SHARP_LEFT
                    "TURN_SHARP_RIGHT" -> SHARP_RIGHT
                    "KEEP_LEFT" -> KEEP_LEFT
                    "KEEP_RIGHT" -> KEEP_RIGHT
                    "TURN_KEEP_LEFT" -> TURN_KEEP_LEFT
                    "TURN_KEEP_RIGHT" -> TURN_KEEP_RIGHT
                    "FORK_LEFT" -> FORK_LEFT
                    "FORK_RIGHT" -> FORK_RIGHT
                    "MERGE", "MERGE_UNSPECIFIED" -> MERGE_UNSPECIFIED
                    "MERGE_LEFT" -> MERGE_LEFT
                    "MERGE_RIGHT" -> MERGE_RIGHT
                    "ON_RAMP_UNSPECIFIED" -> ON_RAMP_UNSPECIFIED
                    "ON_RAMP_LEFT", "RAMP_LEFT" -> ON_RAMP_LEFT
                    "ON_RAMP_RIGHT", "RAMP_RIGHT" -> ON_RAMP_RIGHT
                    "ON_RAMP_SLIGHT_LEFT" -> ON_RAMP_SLIGHT_LEFT
                    "ON_RAMP_SLIGHT_RIGHT" -> ON_RAMP_SLIGHT_RIGHT
                    "ON_RAMP_SHARP_LEFT" -> ON_RAMP_SHARP_LEFT
                    "ON_RAMP_SHARP_RIGHT" -> ON_RAMP_SHARP_RIGHT
                    "ON_RAMP_KEEP_LEFT" -> ON_RAMP_KEEP_LEFT
                    "ON_RAMP_KEEP_RIGHT" -> ON_RAMP_KEEP_RIGHT
                    "OFF_RAMP_UNSPECIFIED" -> OFF_RAMP_UNSPECIFIED
                    "OFF_RAMP_LEFT" -> OFF_RAMP_LEFT
                    "OFF_RAMP_RIGHT" -> OFF_RAMP_RIGHT
                    "OFF_RAMP_SLIGHT_LEFT" -> OFF_RAMP_SLIGHT_LEFT
                    "OFF_RAMP_SLIGHT_RIGHT" -> OFF_RAMP_SLIGHT_RIGHT
                    "OFF_RAMP_SHARP_LEFT" -> OFF_RAMP_SHARP_LEFT
                    "OFF_RAMP_SHARP_RIGHT" -> OFF_RAMP_SHARP_RIGHT
                    "OFF_RAMP_KEEP_LEFT" -> OFF_RAMP_KEEP_LEFT
                    "OFF_RAMP_KEEP_RIGHT" -> OFF_RAMP_KEEP_RIGHT
                    "UTURN_LEFT",
                    "UTURN_RIGHT",
                    "TURN_U_TURN_CLOCKWISE",
                    "OFF_RAMP_U_TURN_CLOCKWISE",
                    "ON_RAMP_U_TURN_CLOCKWISE" -> UTURN
                    "TURN_U_TURN_COUNTERCLOCKWISE",
                    "OFF_RAMP_U_TURN_COUNTERCLOCKWISE",
                    "ON_RAMP_U_TURN_COUNTERCLOCKWISE" -> UTURN_COUNTERCLOCKWISE
                    "ROUNDABOUT_CLOCKWISE",
                    "ROUNDABOUT_EXIT_CLOCKWISE",
                    "ROUNDABOUT_LEFT_CLOCKWISE",
                    "ROUNDABOUT_RIGHT_CLOCKWISE",
                    "ROUNDABOUT_SHARP_LEFT_CLOCKWISE",
                    "ROUNDABOUT_SHARP_RIGHT_CLOCKWISE",
                    "ROUNDABOUT_SLIGHT_LEFT_CLOCKWISE",
                    "ROUNDABOUT_SLIGHT_RIGHT_CLOCKWISE",
                    "ROUNDABOUT_STRAIGHT_CLOCKWISE",
                    "ROUNDABOUT_U_TURN_CLOCKWISE",
                    "ROUNDABOUT_RIGHT" -> ROUNDABOUT
                    "ROUNDABOUT_COUNTERCLOCKWISE",
                    "ROUNDABOUT_EXIT_COUNTERCLOCKWISE",
                    "ROUNDABOUT_LEFT_COUNTERCLOCKWISE",
                    "ROUNDABOUT_RIGHT_COUNTERCLOCKWISE",
                    "ROUNDABOUT_SHARP_LEFT_COUNTERCLOCKWISE",
                    "ROUNDABOUT_SHARP_RIGHT_COUNTERCLOCKWISE",
                    "ROUNDABOUT_SLIGHT_LEFT_COUNTERCLOCKWISE",
                    "ROUNDABOUT_SLIGHT_RIGHT_COUNTERCLOCKWISE",
                    "ROUNDABOUT_STRAIGHT_COUNTERCLOCKWISE",
                    "ROUNDABOUT_U_TURN_COUNTERCLOCKWISE",
                    "ROUNDABOUT_LEFT" -> ROUNDABOUT_COUNTERCLOCKWISE
                    "FERRY", "FERRY_BOAT" -> FERRY_BOAT
                    "FERRY_TRAIN" -> FERRY_TRAIN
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
                    "keep left" in lower -> KEEP_LEFT
                    "keep right" in lower -> KEEP_RIGHT
                    "slight left" in lower -> SLIGHT_LEFT
                    "slight right" in lower -> SLIGHT_RIGHT
                    "sharp left" in lower -> SHARP_LEFT
                    "sharp right" in lower -> SHARP_RIGHT
                    "turn left" in lower || "take left" in lower || "bear left" in lower -> TURN_LEFT
                    "turn right" in lower || "take right" in lower || "bear right" in lower -> TURN_RIGHT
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
    /** 1-based exit number for roundabout maneuvers, or null if unspecified/not a roundabout. */
    val roundaboutExit: Int? = null,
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
