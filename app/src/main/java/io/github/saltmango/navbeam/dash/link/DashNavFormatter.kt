package io.github.saltmango.navbeam.dash.link

import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.protocol.DashCommands
import io.github.saltmango.navbeam.dash.protocol.ManeuverDashMapper
import io.github.saltmango.navbeam.nav.engine.NavigationState
import java.util.Calendar

/** Immutable snapshot of formatted turn-by-turn fields ready for dash protocol packets. */
data class NavInfoSnapshot(
    val maneuver: Int = 0,
    val secondaryManeuver: Int = 0,
    val secondaryDist: Int = 0,
    val secondaryUnit: Int = 0,
    val primaryDist: Int = 0,
    val primaryUnit: Int = 0,
    val totalDist: Int = 0,
    val totalUnit: Int = 0,
    val etaHHMM: String? = null,
    val instruction: String? = null,
    val active: Boolean = false,
)

/**
 * Pure-Kotlin navigation packet formatter translating [NavigationState] into display-ready
 * distances, ETA strings, sanitized road names, and dash protocol packets.
 */
object DashNavFormatter {

    fun initialSnapshot(profile: DashProfile): NavInfoSnapshot = NavInfoSnapshot(
        maneuver = DashCommands.maneuverCode(profile, "DEPART"),
        secondaryManeuver = DashCommands.maneuverCode(profile, "BLANK"),
        secondaryDist = 0,
        secondaryUnit = DashCommands.unitMeters(profile),
        primaryDist = 0,
        active = false,
    )

    /** Metres -> (value, dash unit). `<1 km` -> metres; `>=1 km` -> tenths of km. */
    fun toDashDistance(profile: DashProfile, meters: Double): Pair<Int, Int> =
        if (meters < 1000.0) {
            meters.toInt().coerceIn(0, 0xFFFF) to DashCommands.unitMeters(profile)
        } else {
            (meters / 100.0).toInt().coerceIn(0, 0xFFFF) to DashCommands.unitKmTenths(profile)
        }

    fun formatEtaHHMM(etaSeconds: Int?, nowWallMs: Long): String? = etaSeconds?.let { sec ->
        val arrival = Calendar.getInstance().apply {
            timeInMillis = nowWallMs
            add(Calendar.SECOND, sec)
        }
        "%02d%02d".format(arrival.get(Calendar.HOUR_OF_DAY), arrival.get(Calendar.MINUTE))
    }

    fun sanitizeRoadName(instruction: String?): String? = instruction?.let { instr ->
        val ontoIndex = instr.indexOf("onto ", ignoreCase = true)
        var road = if (ontoIndex != -1) instr.substring(ontoIndex + 5).trim() else instr
        val parenIndex = road.indexOf("(")
        if (parenIndex != -1) {
            road = road.substring(0, parenIndex).trim()
        }
        val slashIndex = road.indexOf("/")
        if (slashIndex != -1) {
            road = road.substring(0, slashIndex).trim()
        }
        if (road.length > 25) road.take(22).trim() + "..." else road
    }

    fun formatNavSnapshot(
        state: NavigationState,
        profile: DashProfile,
        nowWallMs: Long,
    ): NavInfoSnapshot? {
        val progress = state.progress
        val remainingDistance = progress.remainingDistance ?: return null

        val nextManeuver = state.maneuver.nextManeuver
        val secondaryManeuver = state.maneuver.secondaryManeuver
        val nextTurnM = if (nextManeuver != null) {
            (nextManeuver.cumulativeMeters - progress.progress).coerceAtLeast(0.0)
        } else {
            remainingDistance
        }
        val secondaryTurnM = if (secondaryManeuver != null) {
            (secondaryManeuver.cumulativeMeters - progress.progress).coerceAtLeast(0.0)
        } else {
            0.0
        }

        val (pv, pu) = toDashDistance(profile, nextTurnM)
        val (tv, tu) = toDashDistance(profile, remainingDistance)
        val etaHHMM = formatEtaHHMM(progress.etaSeconds, nowWallMs)
        val (sv, su) = toDashDistance(profile, secondaryTurnM)

        val primaryCode = nextManeuver?.let { ManeuverDashMapper.dashCode(it, profile) }
            ?: if (state.destination.destination != null) {
                DashCommands.maneuverCode(profile, "DESTINATION")
            } else {
                DashCommands.maneuverCode(profile, "STRAIGHT")
            }

        val secCode: Int
        val finalSv: Int
        val finalSu: Int
        if (secondaryManeuver != null) {
            secCode = ManeuverDashMapper.dashCode(secondaryManeuver, profile)
            // Keep secondary distance strictly after primary when sharing the same display unit.
            finalSv = if (su == pu && sv <= pv) pv + 1 else sv
            finalSu = su
        } else {
            secCode = DashCommands.maneuverCode(profile, "BLANK")
            finalSv = 0
            finalSu = DashCommands.unitMeters(profile)
        }

        return NavInfoSnapshot(
            maneuver = primaryCode,
            secondaryManeuver = secCode,
            secondaryDist = finalSv,
            secondaryUnit = finalSu,
            primaryDist = pv,
            primaryUnit = pu,
            totalDist = tv,
            totalUnit = tu,
            etaHHMM = etaHHMM,
            instruction = sanitizeRoadName(nextManeuver?.instruction),
            active = true,
        )
    }

    fun buildRouteCardPacket(
        profile: DashProfile,
        destinationName: String,
        snapshot: NavInfoSnapshot,
        projectionOn: Boolean,
        forceUnknownManeuver: Boolean = false,
    ): ByteArray {
        val maneuver = if (forceUnknownManeuver) {
            DashCommands.maneuverCode(profile, "UNKNOWN", snapshot.maneuver)
        } else {
            snapshot.maneuver
        }
        val titleText = snapshot.instruction ?: destinationName
        return if (snapshot.active) {
            DashCommands.routeCard(
                profile = profile,
                title = titleText,
                projectionOn = projectionOn,
                maneuver = maneuver,
                secondaryManeuver = snapshot.secondaryManeuver,
                secondaryDist = snapshot.secondaryDist,
                secondaryUnit = snapshot.secondaryUnit,
                primaryDist = snapshot.primaryDist,
                primaryUnit = snapshot.primaryUnit,
                totalDist = snapshot.totalDist,
                totalUnit = snapshot.totalUnit,
                etaHHMM = snapshot.etaHHMM,
            )
        } else {
            DashCommands.routeCard(profile, destinationName, projectionOn)
        }
    }

    fun buildActiveNavPacket(
        profile: DashProfile,
        snapshot: NavInfoSnapshot,
        projectionOn: Boolean,
        forceUnknownManeuver: Boolean = false,
    ): ByteArray {
        val maneuver = if (forceUnknownManeuver) {
            DashCommands.maneuverCode(profile, "UNKNOWN", snapshot.maneuver)
        } else {
            snapshot.maneuver
        }
        return DashCommands.activeNavPacket(
            profile = profile,
            maneuver = maneuver,
            primaryDist = snapshot.primaryDist,
            primaryUnit = snapshot.primaryUnit,
            totalDist = snapshot.totalDist,
            totalUnit = snapshot.totalUnit,
            secondaryManeuver = snapshot.secondaryManeuver,
            secondaryDist = snapshot.secondaryDist,
            secondaryUnit = snapshot.secondaryUnit,
            projectionOn = projectionOn,
            roadName = snapshot.instruction,
        )
    }
}
