package io.github.saltmango.navbeam.system.osm

import android.content.Context
import btools.router.OsmNodeNamed
import btools.router.OsmTrack
import btools.router.ProfileCache
import btools.router.RoutingContext
import btools.router.RoutingEngine
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageResult
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageValidator
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.nav.routing.RouterSupport
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class BrouterHint(
    val nodeIndex: Int,
    val cmdIndex: Int,
    val exitNumber: Int,
)

internal data class BrouterRawTrack(
    val geometry: List<GeoPoint>,
    val hints: List<BrouterHint>,
    val totalMeters: Double,
    val totalSeconds: Double,
)

internal sealed interface BrouterEngineOutcome {
    data class Success(val track: BrouterRawTrack) : BrouterEngineOutcome
    data class Failure(val error: RouteError, val message: String) : BrouterEngineOutcome
}

/**
 * Offline turn-by-turn router backed by BRouter (`brouter-core`) and downloaded `.rd5` segments
 * inside [OfflineZoneStore].
 */
class OsmBrouterRouter internal constructor(
    private val zoneStore: OfflineZoneStore,
    private val routeOptionsProvider: () -> RouteOptions = { RouteOptions() },
    private val profileFileProvider: (RouteTravelMode) -> File,
    private val trackRunner: (
        segmentsDir: File,
        profileFile: File,
        waypoints: List<GeoPoint>,
        options: RouteOptions,
        alternativeIdx: Int,
    ) -> BrouterEngineOutcome,
) {
    constructor(
        context: Context,
        zoneStore: OfflineZoneStore,
        appVersionCode: Int,
        routeOptionsProvider: () -> RouteOptions = { RouteOptions() },
    ) : this(
        zoneStore = zoneStore,
        routeOptionsProvider = routeOptionsProvider,
        profileFileProvider = { travelMode ->
            ensureProfileFiles(context.applicationContext, appVersionCode, travelMode)
        },
        trackRunner = ::runBrouterEngine,
    )

    fun route(
        from: GeoPoint,
        stops: List<GeoPoint>,
        options: RouteOptions = routeOptionsProvider(),
    ): RouteOutcome {
        if (stops.isEmpty()) {
            return RouteOutcome.Failure(RouteError.INVALID_REQUEST, "No destination provided.")
        }

        val coverage = ZoneCoverageValidator.validate(
            origin = from,
            stops = stops.mapIndexed { idx, pt -> "Stop ${idx + 1}" to pt },
            downloadedZones = zoneStore.downloadedZones.value,
            catalogZones = zoneStore.catalogState.value.catalog?.allZones()?.map { it.toDescriptor() }.orEmpty(),
        )
        if (coverage is ZoneCoverageResult.Issue) {
            return RouteOutcome.Failure(RouteError.PROVIDER_UNAVAILABLE, coverage.message)
        }

        val zone = (coverage as ZoneCoverageResult.Covered).zone
        val segmentsDir = zoneStore.segmentsDirFor(zone.key)
        val hasRd5 = segmentsDir?.listFiles { f ->
            f.isFile && f.name.endsWith(".rd5", ignoreCase = true) && f.length() > 0L
        }?.isNotEmpty() == true
        if (segmentsDir == null || !hasRd5) {
            return RouteOutcome.Failure(
                RouteError.PROVIDER_UNAVAILABLE,
                "Routing tiles (.rd5) are missing for ${zone.name}. Re-download or import the zone bundle.",
            )
        }

        val profileFile = try {
            profileFileProvider(options.travelMode)
        } catch (e: Exception) {
            AppLog.e(TAG, "Failed preparing BRouter profile assets", e)
            return RouteOutcome.Failure(
                RouteError.PROVIDER_UNAVAILABLE,
                "Offline routing profile could not be loaded.",
            )
        }

        val waypoints = ArrayList<GeoPoint>(stops.size + 1).apply {
            add(from)
            addAll(stops)
        }

        val maxOptions = if (stops.size <= 1) RouterSupport.MAX_ROUTE_OPTIONS else 1
        val routes = ArrayList<Route>(maxOptions)
        for (altIdx in 0 until maxOptions) {
            when (val engineResult = trackRunner(segmentsDir, profileFile, waypoints, options, altIdx)) {
                is BrouterEngineOutcome.Failure -> {
                    if (altIdx == 0) {
                        return RouteOutcome.Failure(engineResult.error, engineResult.message)
                    }
                    break
                }
                is BrouterEngineOutcome.Success -> {
                    when (val built = buildRouteOutcome(engineResult.track)) {
                        is RouteOutcome.Failure -> {
                            if (altIdx == 0) return built
                            break
                        }
                        is RouteOutcome.Success -> {
                            val r = built.route
                            if (routes.any { it.geometry == r.geometry }) {
                                break
                            }
                            routes.add(r)
                        }
                    }
                }
            }
        }
        return RouteOutcome.Success(
            route = routes.first(),
            alternatives = routes.drop(1),
        )
    }

    internal companion object {
        private const val TAG = "OsmBrouterRouter"
        private const val PROFILE_DIR_NAME = "brouter_profiles"
        private const val MOTORCYCLE_PROFILE_ASSET_PATH = "brouter/motorcycle.brf"
        private const val CAR_PROFILE_ASSET_PATH = "brouter/car-vario.brf"
        private const val LOOKUPS_ASSET_PATH = "brouter/lookups.dat"
        private const val MOTORCYCLE_PROFILE_FILE_NAME = "motorcycle.brf"
        private const val CAR_PROFILE_FILE_NAME = "car-vario.brf"
        private const val LOOKUPS_FILE_NAME = "lookups.dat"
        private const val VERSION_STAMP_FILE = ".assets_version"
        private const val ASSET_SCHEMA_VERSION = "v2"
        private const val MAX_ROUTING_TIME_MS = 45_000L
        private const val FALLBACK_SPEED_MPS = 12.5 // 45 km/h fallback when profile reports 0s

        private val profileLock = Any()
        private val engineLock = Any()

        internal fun profileFileNameFor(travelMode: RouteTravelMode): String = when (travelMode) {
            RouteTravelMode.TWO_WHEELER -> MOTORCYCLE_PROFILE_FILE_NAME
            RouteTravelMode.CAR -> CAR_PROFILE_FILE_NAME
        }

        // BRouter's expression parser parses keyValues via Float.parseFloat and KinematicModel mutates the map.
        // Omit false ("0") flags so RoutingContext.getKeyValueChecksum() differs across every flag subset
        // (its checksum sums key+value hashCodes without pairing them, which would collide if all keys were present).
        internal fun buildProfileKeyValues(options: RouteOptions): MutableMap<String, String> =
            HashMap<String, String>().apply {
                if (options.avoidTolls) put("avoid_toll", "1")
                if (options.avoidHighways) put("avoid_motorways", "1")
                if (options.avoidFerries) put("avoid_ferries", "1")
            }

        fun degreesToBrouterLon(lng: Double): Int = ((lng + 180.0) * 1_000_000.0).roundToInt()

        fun degreesToBrouterLat(lat: Double): Int = ((lat + 90.0) * 1_000_000.0).roundToInt()

        fun brouterLonToDegrees(ilon: Int): Double = (ilon / 1_000_000.0) - 180.0

        fun brouterLatToDegrees(ilat: Int): Double = (ilat / 1_000_000.0) - 90.0

        fun mapVoiceHintCommandToManeuver(cmdIndex: Int, exitNumber: Int): Pair<ManeuverType, String> {
            val cleanExit = abs(exitNumber)
            return when (cmdIndex) {
                1 -> ManeuverType.CONTINUE to "Continue straight"
                2 -> ManeuverType.TURN_LEFT to "Turn left"
                3 -> ManeuverType.SLIGHT_LEFT to "Turn slight left"
                4 -> ManeuverType.SHARP_LEFT to "Turn sharp left"
                5 -> ManeuverType.TURN_RIGHT to "Turn right"
                6 -> ManeuverType.SLIGHT_RIGHT to "Turn slight right"
                7 -> ManeuverType.SHARP_RIGHT to "Turn sharp right"
                8 -> ManeuverType.KEEP_LEFT to "Keep left"
                9 -> ManeuverType.KEEP_RIGHT to "Keep right"
                10, 11, 15 -> ManeuverType.UTURN to "Make a U-turn"
                12 -> ManeuverType.CONTINUE to "Stay on route"
                13 -> ManeuverType.ROUNDABOUT to if (cleanExit > 0) {
                    "Take exit $cleanExit at the roundabout"
                } else {
                    "Enter the roundabout"
                }
                14 -> ManeuverType.ROUNDABOUT_COUNTERCLOCKWISE to if (cleanExit > 0) {
                    "Take exit $cleanExit at the roundabout"
                } else {
                    "Enter the roundabout"
                }
                16 -> ManeuverType.CONTINUE to "Head toward destination"
                17 -> ManeuverType.OFF_RAMP_LEFT to "Take exit on the left"
                18 -> ManeuverType.OFF_RAMP_RIGHT to "Take exit on the right"
                100 -> ManeuverType.ARRIVE to "Arrive at destination"
                else -> ManeuverType.CONTINUE to "Continue"
            }
        }

        fun buildRouteOutcome(rawTrack: BrouterRawTrack): RouteOutcome {
            if (rawTrack.geometry.size < 2) {
                return RouteOutcome.Failure(
                    RouteError.ZERO_RESULTS,
                    "No offline road route found between these points.",
                )
            }

            val deduplicated = ArrayList<GeoPoint>(rawTrack.geometry.size)
            val indexMap = IntArray(rawTrack.geometry.size)
            for (i in rawTrack.geometry.indices) {
                val pt = rawTrack.geometry[i]
                if (deduplicated.isEmpty() || deduplicated.last() != pt) {
                    deduplicated.add(pt)
                }
                indexMap[i] = deduplicated.lastIndex
            }

            if (deduplicated.size < 2) {
                return RouteOutcome.Failure(
                    RouteError.ZERO_RESULTS,
                    "Origin and destination resolve to the same road point.",
                )
            }

            val cum = RouterSupport.buildCumulative(deduplicated)
            val maneuvers = ArrayList<Maneuver>(rawTrack.hints.size + 2)

            for (hint in rawTrack.hints) {
                if (hint.nodeIndex !in indexMap.indices) continue
                val mappedIdx = indexMap[hint.nodeIndex]
                val (type, instruction) = mapVoiceHintCommandToManeuver(hint.cmdIndex, hint.exitNumber)
                val roundaboutExit = if (type.isRoundabout) abs(hint.exitNumber).takeIf { it > 0 } else null
                maneuvers.add(
                    Maneuver(
                        type = type,
                        instruction = instruction,
                        location = deduplicated[mappedIdx],
                        cumulativeMeters = cum[mappedIdx],
                        roundaboutExit = roundaboutExit,
                    )
                )
            }

            if (maneuvers.firstOrNull()?.type != ManeuverType.DEPART) {
                maneuvers.add(
                    0,
                    Maneuver(
                        type = ManeuverType.DEPART,
                        instruction = "Head onto road",
                        location = deduplicated.first(),
                        cumulativeMeters = 0.0,
                    ),
                )
            }
            if (maneuvers.lastOrNull()?.type != ManeuverType.ARRIVE) {
                maneuvers.add(
                    Maneuver(
                        type = ManeuverType.ARRIVE,
                        instruction = "Arrive at destination",
                        location = deduplicated.last(),
                        cumulativeMeters = cum.last(),
                    )
                )
            }

            val totalMeters = if (rawTrack.totalMeters > 0.0) rawTrack.totalMeters else cum.last()
            val totalSeconds = if (rawTrack.totalSeconds > 0.0) {
                rawTrack.totalSeconds
            } else {
                (totalMeters / FALLBACK_SPEED_MPS).coerceAtLeast(1.0)
            }

            return RouteOutcome.Success(
                Route(
                    geometry = deduplicated,
                    maneuvers = maneuvers,
                    totalMeters = totalMeters,
                    totalSeconds = totalSeconds,
                    staticSeconds = totalSeconds,
                    cumulative = cum,
                )
            )
        }

        private fun ensureProfileFiles(
            context: Context,
            appVersionCode: Int,
            travelMode: RouteTravelMode,
        ): File = synchronized(profileLock) {
            val dir = File(context.filesDir, PROFILE_DIR_NAME).apply { mkdirs() }
            val lookupsFile = File(dir, LOOKUPS_FILE_NAME)
            val carProfileFile = File(dir, CAR_PROFILE_FILE_NAME)
            val motorcycleProfileFile = File(dir, MOTORCYCLE_PROFILE_FILE_NAME)
            val stampFile = File(dir, VERSION_STAMP_FILE)
            val currentStamp = "$appVersionCode:$ASSET_SCHEMA_VERSION"
            val stamped = runCatching { stampFile.readText(Charsets.UTF_8).trim() }.getOrNull()

            if (stamped != currentStamp ||
                !lookupsFile.isFile || lookupsFile.length() == 0L ||
                !carProfileFile.isFile || carProfileFile.length() == 0L ||
                !motorcycleProfileFile.isFile || motorcycleProfileFile.length() == 0L
            ) {
                copyAssetAtomically(context, LOOKUPS_ASSET_PATH, lookupsFile)
                copyAssetAtomically(context, CAR_PROFILE_ASSET_PATH, carProfileFile)
                copyAssetAtomically(context, MOTORCYCLE_PROFILE_ASSET_PATH, motorcycleProfileFile)
                stampFile.writeText(currentStamp, Charsets.UTF_8)
            }
            when (travelMode) {
                RouteTravelMode.TWO_WHEELER -> motorcycleProfileFile
                RouteTravelMode.CAR -> carProfileFile
            }
        }

        private fun copyAssetAtomically(context: Context, assetPath: String, dest: File) {
            val tmp = File(dest.parentFile, "${dest.name}.tmp")
            try {
                context.assets.open(assetPath).use { input ->
                    FileOutputStream(tmp, false).use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                }
                if (dest.exists() && !dest.delete()) {
                    throw IOException("Cannot replace ${dest.name}")
                }
                if (!tmp.renameTo(dest)) {
                    throw IOException("Cannot finalize ${dest.name}")
                }
            } finally {
                tmp.delete()
            }
        }

        private fun runBrouterEngine(
            segmentsDir: File,
            profileFile: File,
            waypoints: List<GeoPoint>,
            options: RouteOptions,
            alternativeIdx: Int,
        ): BrouterEngineOutcome = synchronized(engineLock) {
            val brouterWaypoints = waypoints.mapIndexed { idx, pt ->
                OsmNodeNamed().apply {
                    ilon = degreesToBrouterLon(pt.lng)
                    ilat = degreesToBrouterLat(pt.lat)
                    name = when (idx) {
                        0 -> "from"
                        waypoints.lastIndex -> "to"
                        else -> "via$idx"
                    }
                }
            }

            val rc = RoutingContext().apply {
                localFunction = profileFile.absolutePath
                keyValues = buildProfileKeyValues(options)
                carMode = true
                bikeMode = false
                footMode = false
                turnInstructionMode = 3
                this.alternativeIdx = alternativeIdx
            }

            return try {
                val engine = RoutingEngine(null, null, segmentsDir, brouterWaypoints, rc).apply {
                    quite = true
                }
                engine.doRun(MAX_ROUTING_TIME_MS)

                val errorMsg = engine.errorMessage
                val track: OsmTrack? = engine.foundTrack
                if (!errorMsg.isNullOrBlank()) {
                    AppLog.w(TAG, "BRouter routing error: $errorMsg")
                    val friendly = when {
                        errorMsg.contains("not mapped", ignoreCase = true) ||
                            errorMsg.contains("not found", ignoreCase = true) ||
                            errorMsg.contains("datafile", ignoreCase = true) ->
                            "Origin or destination is outside mapped road coverage ($errorMsg)."
                        else -> "Offline route calculation failed: $errorMsg"
                    }
                    return BrouterEngineOutcome.Failure(RouteError.ZERO_RESULTS, friendly)
                }

                if (track == null || track.nodes.size < 2) {
                    return BrouterEngineOutcome.Failure(
                        RouteError.ZERO_RESULTS,
                        "No offline road route found between these points.",
                    )
                }

                val geometry = ArrayList<GeoPoint>(track.nodes.size)
                val hints = ArrayList<BrouterHint>()
                for (i in track.nodes.indices) {
                    val node = track.nodes[i]
                    geometry.add(
                        GeoPoint(
                            lat = brouterLatToDegrees(node.iLat),
                            lng = brouterLonToDegrees(node.iLon),
                        )
                    )
                    val hint = track.getVoiceHint(i)
                    if (hint != null) {
                        hints.add(
                            BrouterHint(
                                nodeIndex = i,
                                cmdIndex = hint.getJsonCommandIndex(3),
                                exitNumber = hint.exitNumber,
                            )
                        )
                    }
                }

                BrouterEngineOutcome.Success(
                    BrouterRawTrack(
                        geometry = geometry,
                        hints = hints,
                        totalMeters = track.distance.toDouble(),
                        totalSeconds = track.totalSeconds.toDouble(),
                    )
                )
            } catch (e: Exception) {
                AppLog.e(TAG, "BRouter execution exception", e)
                BrouterEngineOutcome.Failure(
                    RouteError.PROVIDER_UNAVAILABLE,
                    "Offline routing failed: ${e.message ?: "unexpected error"}",
                )
            } finally {
                ProfileCache.releaseProfile(rc)
            }
        }
    }
}
