package io.github.saltmango.navbeam.dash.protocol

import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType

/**
 * Pure-Kotlin mapper from canonical provider-agnostic [Maneuver]s (Google or OSM/BRouter)
 * to hardware glyph codes defined in a [DashProfile].
 */
object ManeuverDashMapper {

    /** Returns the dash glyph byte for [maneuver] using [profile]. */
    fun dashCode(maneuver: Maneuver, profile: DashProfile): Int {
        fun lookup(key: String, vararg fallbackKeys: String): Int =
            profile.maneuvers[key]
                ?: fallbackKeys.firstNotNullOfOrNull { profile.maneuvers[it] }
                ?: profile.maneuvers["STRAIGHT"]
                ?: profile.maneuvers["UNKNOWN"]
                ?: 0

        val lowerInstr = maneuver.instruction.lowercase()
        val exitNumber = roundaboutExit(maneuver)

        return when (maneuver.type) {
            ManeuverType.ARRIVE -> profile.maneuvers["DESTINATION"] ?: 0
            ManeuverType.ARRIVE_LEFT -> lookup("DESTINATION_LEFT", "DESTINATION")
            ManeuverType.ARRIVE_RIGHT -> lookup("DESTINATION_RIGHT", "DESTINATION")
            ManeuverType.DEPART -> lookup("DEPART")
            ManeuverType.CONTINUE -> lookup("STRAIGHT")
            ManeuverType.TURN_LEFT -> lookup("TURN_LEFT")
            ManeuverType.TURN_RIGHT -> lookup("TURN_RIGHT")
            ManeuverType.SLIGHT_LEFT -> lookup("TURN_SLIGHT_LEFT", "TURN_LEFT")
            ManeuverType.SLIGHT_RIGHT -> lookup("TURN_SLIGHT_RIGHT", "TURN_RIGHT")
            ManeuverType.SHARP_LEFT -> lookup("TURN_SHARP_LEFT", "TURN_LEFT")
            ManeuverType.SHARP_RIGHT -> lookup("TURN_SHARP_RIGHT", "TURN_RIGHT")
            ManeuverType.KEEP_LEFT -> lookup("LANE_GUIDANCE_LEFT", "KEEP_LEFT", "TURN_KEEP_LEFT", "TURN_SLIGHT_LEFT", "TURN_LEFT")
            ManeuverType.KEEP_RIGHT -> lookup("LANE_GUIDANCE_RIGHT", "KEEP_RIGHT", "TURN_KEEP_RIGHT", "TURN_SLIGHT_RIGHT", "TURN_RIGHT")
            ManeuverType.TURN_KEEP_LEFT -> lookup("TURN_KEEP_LEFT", "TURN_SLIGHT_LEFT", "TURN_LEFT")
            ManeuverType.TURN_KEEP_RIGHT -> lookup("TURN_KEEP_RIGHT", "TURN_SLIGHT_RIGHT", "TURN_RIGHT")
            ManeuverType.FORK_LEFT -> when {
                "curved" in lowerInstr -> lookup("FORK_LEFT_CURVED", "FORK_LEFT", "TURN_SLIGHT_LEFT")
                "sharp" in lowerInstr -> lookup("FORK_LEFT_SHARP", "FORK_LEFT", "TURN_SHARP_LEFT")
                "parallel" in lowerInstr -> lookup("FORK_LEFT_PARALLEL", "FORK_LEFT", "TURN_SLIGHT_LEFT")
                "90" in lowerInstr || "right angle" in lowerInstr -> lookup("FORK_LEFT_90", "FORK_LEFT", "TURN_LEFT")
                else -> lookup("FORK_LEFT", "TURN_SLIGHT_LEFT", "TURN_LEFT")
            }
            ManeuverType.FORK_RIGHT -> when {
                "curved" in lowerInstr -> lookup("FORK_RIGHT_CURVED", "FORK_RIGHT", "TURN_SLIGHT_RIGHT")
                "sharp" in lowerInstr -> lookup("FORK_RIGHT_SHARP", "FORK_RIGHT", "TURN_SHARP_RIGHT")
                "parallel" in lowerInstr -> lookup("FORK_RIGHT_PARALLEL", "FORK_RIGHT", "TURN_SLIGHT_RIGHT")
                "90" in lowerInstr || "right angle" in lowerInstr -> lookup("FORK_RIGHT_90", "FORK_RIGHT", "TURN_RIGHT")
                else -> lookup("FORK_RIGHT", "TURN_SLIGHT_RIGHT", "TURN_RIGHT")
            }
            ManeuverType.MERGE_UNSPECIFIED -> lookup("MERGE_UNSPECIFIED", "STRAIGHT")
            ManeuverType.MERGE_LEFT -> when {
                "smooth" in lowerInstr -> lookup("MERGE_LEFT_SMOOTH", "MERGE_LEFT", "STRAIGHT")
                "smoother" in lowerInstr -> lookup("MERGE_LEFT_SMOOTHER", "MERGE_LEFT", "STRAIGHT")
                "sharp" in lowerInstr -> lookup("MERGE_LEFT_SHARP", "MERGE_LEFT", "STRAIGHT")
                "onto main" in lowerInstr -> lookup("MERGE_LEFT_MAIN", "MERGE_LEFT", "STRAIGHT")
                else -> lookup("MERGE_LEFT", "MERGE_UNSPECIFIED", "STRAIGHT")
            }
            ManeuverType.MERGE_RIGHT -> when {
                "smooth" in lowerInstr -> lookup("MERGE_RIGHT_SMOOTH", "MERGE_RIGHT", "STRAIGHT")
                "smoother" in lowerInstr -> lookup("MERGE_RIGHT_SMOOTHER", "MERGE_RIGHT", "STRAIGHT")
                "sharp" in lowerInstr -> lookup("MERGE_RIGHT_SHARP", "MERGE_RIGHT", "STRAIGHT")
                "onto main" in lowerInstr -> lookup("MERGE_RIGHT_MAIN", "MERGE_RIGHT", "STRAIGHT")
                else -> lookup("MERGE_RIGHT", "MERGE_UNSPECIFIED", "STRAIGHT")
            }
            ManeuverType.ON_RAMP_UNSPECIFIED -> lookup("ON_RAMP_UNSPECIFIED", "STRAIGHT")
            ManeuverType.ON_RAMP_LEFT -> lookup("ON_RAMP_LEFT", "TURN_LEFT")
            ManeuverType.ON_RAMP_RIGHT -> lookup("ON_RAMP_RIGHT", "TURN_RIGHT")
            ManeuverType.ON_RAMP_SLIGHT_LEFT -> lookup("ON_RAMP_SLIGHT_LEFT", "TURN_SLIGHT_LEFT", "TURN_LEFT")
            ManeuverType.ON_RAMP_SLIGHT_RIGHT -> lookup("ON_RAMP_SLIGHT_RIGHT", "TURN_SLIGHT_RIGHT", "TURN_RIGHT")
            ManeuverType.ON_RAMP_SHARP_LEFT -> lookup("ON_RAMP_SHARP_LEFT", "TURN_SHARP_LEFT", "TURN_LEFT")
            ManeuverType.ON_RAMP_SHARP_RIGHT -> lookup("ON_RAMP_SHARP_RIGHT", "TURN_SHARP_RIGHT", "TURN_RIGHT")
            ManeuverType.ON_RAMP_KEEP_LEFT -> lookup("ON_RAMP_KEEP_LEFT", "TURN_KEEP_LEFT", "TURN_SLIGHT_LEFT", "TURN_LEFT")
            ManeuverType.ON_RAMP_KEEP_RIGHT -> lookup("ON_RAMP_KEEP_RIGHT", "TURN_KEEP_RIGHT", "TURN_SLIGHT_RIGHT", "TURN_RIGHT")
            ManeuverType.OFF_RAMP_UNSPECIFIED -> lookup("OFF_RAMP_UNSPECIFIED", "STRAIGHT")
            ManeuverType.OFF_RAMP_LEFT -> lookup("OFF_RAMP_LEFT", "TURN_LEFT")
            ManeuverType.OFF_RAMP_RIGHT -> lookup("OFF_RAMP_RIGHT", "TURN_RIGHT")
            ManeuverType.OFF_RAMP_SLIGHT_LEFT -> lookup("OFF_RAMP_SLIGHT_LEFT", "OFF_RAMP_LEFT", "TURN_SLIGHT_LEFT", "TURN_LEFT")
            ManeuverType.OFF_RAMP_SLIGHT_RIGHT -> lookup("OFF_RAMP_SLIGHT_RIGHT", "OFF_RAMP_RIGHT", "TURN_SLIGHT_RIGHT", "TURN_RIGHT")
            ManeuverType.OFF_RAMP_SHARP_LEFT -> lookup("OFF_RAMP_SHARP_LEFT", "OFF_RAMP_LEFT", "TURN_SHARP_LEFT", "TURN_LEFT")
            ManeuverType.OFF_RAMP_SHARP_RIGHT -> lookup("OFF_RAMP_SHARP_RIGHT", "OFF_RAMP_RIGHT", "TURN_SHARP_RIGHT", "TURN_RIGHT")
            ManeuverType.OFF_RAMP_KEEP_LEFT -> lookup("OFF_RAMP_KEEP_LEFT", "OFF_RAMP_LEFT", "TURN_KEEP_LEFT", "TURN_LEFT")
            ManeuverType.OFF_RAMP_KEEP_RIGHT -> lookup("OFF_RAMP_KEEP_RIGHT", "OFF_RAMP_RIGHT", "TURN_KEEP_RIGHT", "TURN_RIGHT")
            ManeuverType.UTURN -> lookup("TURN_U_TURN_CLOCKWISE", "UTURN")
            ManeuverType.UTURN_COUNTERCLOCKWISE -> lookup("TURN_U_TURN_COUNTERCLOCKWISE", "UTURN")
            ManeuverType.ROUNDABOUT -> when (exitNumber) {
                in 1..9 -> lookup("ROUNDABOUT_$exitNumber", "ROUNDABOUT", "ROUNDABOUT_2")
                else -> lookup("ROUNDABOUT", "ROUNDABOUT_2", "ROUNDABOUT_1")
            }
            ManeuverType.ROUNDABOUT_COUNTERCLOCKWISE -> when (exitNumber) {
                in 1..9 -> lookup("ROUNDABOUT_CCW_$exitNumber", "ROUNDABOUT_CCW")
                else -> lookup("ROUNDABOUT_CCW")
            }
            ManeuverType.FERRY_BOAT -> lookup("FERRY_BOAT", "STRAIGHT")
            ManeuverType.FERRY_TRAIN -> lookup("FERRY_TRAIN", "FERRY_BOAT", "STRAIGHT")
        }
    }

    /** Roundabout exit number preferring structured [Maneuver.roundaboutExit], with instruction fallback (`0` if none). */
    fun roundaboutExit(maneuver: Maneuver): Int =
        maneuver.roundaboutExit?.takeIf { it > 0 } ?: ManeuverType.parseRoundaboutExit(maneuver.instruction)
}
