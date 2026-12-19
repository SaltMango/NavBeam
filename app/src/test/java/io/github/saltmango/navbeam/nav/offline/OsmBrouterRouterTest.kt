package io.github.saltmango.navbeam.nav.offline

import btools.router.ProfileCache
import btools.router.RoutingContext
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.system.osm.BrouterEngineOutcome
import io.github.saltmango.navbeam.system.osm.BrouterHint
import io.github.saltmango.navbeam.system.osm.BrouterRawTrack
import io.github.saltmango.navbeam.system.osm.OsmAttribution
import io.github.saltmango.navbeam.system.osm.OsmBrouterRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OsmBrouterRouterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val bengaluru = GeoPoint(12.9716, 77.5946)
    private val mysuru = GeoPoint(12.2958, 76.6394)
    private val delhi = GeoPoint(28.6139, 77.2090)

    private fun southernZone(): InstalledZone = InstalledZone(
        key = ZoneKey("india", "southern-zone"),
        countryName = "India",
        name = "Southern Zone",
        coverage = "Kerala, Tamil Nadu, Karnataka",
        version = "india-2026-12",
        sha256 = "a".repeat(64),
        pmtilesFile = "southern-zone.pmtiles",
        poiFile = "southern-zone.poi",
        rd5Count = 1,
        bbox = null,
        totalBytes = 1024L,
        downloadedAtMs = 1_700_000_000_000L,
    )

    private class FakeZoneStore(
        zones: Set<InstalledZone>,
        private val segmentsDirs: Map<ZoneKey, File> = emptyMap(),
    ) : OfflineZoneStore {
        override val catalogState: StateFlow<OfflineCatalogState> = MutableStateFlow(OfflineCatalogState())
        override val zonesState: StateFlow<Map<ZoneKey, ZoneDownloadState>> = MutableStateFlow(emptyMap())
        override val downloadedZones: StateFlow<Set<InstalledZone>> = MutableStateFlow(zones)
        override fun refreshCatalog(force: Boolean) = Unit
        override fun downloadZone(key: ZoneKey) = Unit
        override fun cancelDownload(key: ZoneKey) = Unit
        override fun deleteZone(key: ZoneKey) = Unit
        override suspend fun importZoneFile(key: ZoneKey, uriString: String, displayName: String?) =
            Result.failure<String>(UnsupportedOperationException())
        override fun mapFileFor(key: ZoneKey): File? = null
        override fun poiFileFor(key: ZoneKey): File? = null
        override fun segmentsDirFor(key: ZoneKey): File? = segmentsDirs[key]
    }

    @Test
    fun coordinateConversion_roundTripsWithMicrodegreePrecision() {
        val ilon = OsmBrouterRouter.degreesToBrouterLon(77.594612)
        val ilat = OsmBrouterRouter.degreesToBrouterLat(12.971645)
        assertEquals(77.594612, OsmBrouterRouter.brouterLonToDegrees(ilon), 1e-6)
        assertEquals(12.971645, OsmBrouterRouter.brouterLatToDegrees(ilat), 1e-6)
    }

    @Test
    fun mapVoiceHintCommandToManeuver_mapsTurnsAndLeftHandRoundabouts() {
        assertEquals(
            ManeuverType.TURN_LEFT to "Turn left",
            OsmBrouterRouter.mapVoiceHintCommandToManeuver(2, 0),
        )
        assertEquals(
            ManeuverType.SHARP_RIGHT to "Turn sharp right",
            OsmBrouterRouter.mapVoiceHintCommandToManeuver(7, 0),
        )
        assertEquals(
            ManeuverType.UTURN to "Make a U-turn",
            OsmBrouterRouter.mapVoiceHintCommandToManeuver(15, 0),
        )
        assertEquals(
            ManeuverType.ROUNDABOUT_COUNTERCLOCKWISE to "Take exit 3 at the roundabout",
            OsmBrouterRouter.mapVoiceHintCommandToManeuver(14, -3),
        )
        assertEquals(
            ManeuverType.ROUNDABOUT to "Take exit 2 at the roundabout",
            OsmBrouterRouter.mapVoiceHintCommandToManeuver(13, 2),
        )
        assertEquals(
            ManeuverType.KEEP_LEFT to "Keep left",
            OsmBrouterRouter.mapVoiceHintCommandToManeuver(8, 0),
        )
        assertEquals(
            ManeuverType.OFF_RAMP_RIGHT to "Take exit on the right",
            OsmBrouterRouter.mapVoiceHintCommandToManeuver(18, 0),
        )
        assertEquals(
            ManeuverType.ARRIVE to "Arrive at destination",
            OsmBrouterRouter.mapVoiceHintCommandToManeuver(100, 0),
        )
    }

    @Test
    fun route_rejectsMissingZonesCrossZoneAndMissingRd5Segments() {
        val southern = southernZone()
        val noZoneRouter = OsmBrouterRouter(
            zoneStore = FakeZoneStore(emptySet()),
            profileFileProvider = { tempFolder.newFile("car-vario.brf") },
            trackRunner = { _, _, _, _, _ -> error("should not execute") },
        )
        val noZoneOutcome = noZoneRouter.route(bengaluru, listOf(mysuru))
        assertEquals(RouteError.PROVIDER_UNAVAILABLE, (noZoneOutcome as RouteOutcome.Failure).error)

        val emptySegDir = tempFolder.newFolder("empty_segments")
        val missingRd5Router = OsmBrouterRouter(
            zoneStore = FakeZoneStore(setOf(southern), mapOf(southern.key to emptySegDir)),
            profileFileProvider = { tempFolder.newFile("car-vario2.brf") },
            trackRunner = { _, _, _, _, _ -> error("should not execute") },
        )
        val missingRd5Outcome = missingRd5Router.route(bengaluru, listOf(mysuru))
        assertEquals(RouteError.PROVIDER_UNAVAILABLE, (missingRd5Outcome as RouteOutcome.Failure).error)
        assertTrue(missingRd5Outcome.message.contains(".rd5"))

        val crossZoneOutcome = missingRd5Router.route(bengaluru, listOf(delhi))
        assertEquals(RouteError.PROVIDER_UNAVAILABLE, (crossZoneOutcome as RouteOutcome.Failure).error)
    }

    @Test
    fun route_buildsRouteWithDepartArriveAndCumulativeDistances() {
        val southern = southernZone()
        val segDir = tempFolder.newFolder("southern_segments")
        File(segDir, "E75_N10.rd5").writeText("rd5")
        val profileFile = tempFolder.newFile("car-vario-valid.brf")

        var capturedWaypoints: List<GeoPoint> = emptyList()
        val router = OsmBrouterRouter(
            zoneStore = FakeZoneStore(setOf(southern), mapOf(southern.key to segDir)),
            profileFileProvider = { profileFile },
            trackRunner = { _, _, waypoints, _, _ ->
                capturedWaypoints = waypoints
                BrouterEngineOutcome.Success(
                    BrouterRawTrack(
                        geometry = listOf(
                            GeoPoint(12.9716, 77.5946),
                            GeoPoint(12.9716, 77.5946), // duplicate vertex should be deduplicated
                            GeoPoint(12.9750, 77.5990),
                            GeoPoint(12.9800, 77.6050),
                        ),
                        hints = listOf(
                            BrouterHint(nodeIndex = 2, cmdIndex = 5, exitNumber = 0),
                        ),
                        totalMeters = 1_550.0,
                        totalSeconds = 180.0,
                    )
                )
            },
        )

        val outcome = router.route(bengaluru, listOf(mysuru))
        assertEquals(listOf(bengaluru, mysuru), capturedWaypoints)
        assertTrue(outcome is RouteOutcome.Success)
        val route = (outcome as RouteOutcome.Success).route

        assertEquals(3, route.geometry.size)
        assertEquals(3, route.cumulative.size)
        assertEquals(1_550.0, route.totalMeters, 0.01)
        assertEquals(180.0, route.totalSeconds, 0.01)
        assertEquals(180.0, route.staticSeconds, 0.01)

        assertEquals(3, route.maneuvers.size)
        assertEquals(ManeuverType.DEPART, route.maneuvers[0].type)
        assertEquals(0.0, route.maneuvers[0].cumulativeMeters, 0.01)

        assertEquals(ManeuverType.TURN_RIGHT, route.maneuvers[1].type)
        assertEquals("Turn right", route.maneuvers[1].instruction)
        assertEquals(route.cumulative[1], route.maneuvers[1].cumulativeMeters, 0.01)

        assertEquals(ManeuverType.ARRIVE, route.maneuvers[2].type)
        assertEquals(route.cumulative.last(), route.maneuvers[2].cumulativeMeters, 0.01)
    }

    @Test
    fun osmAttribution_containsMandatoryOdblAndLibraryCredits() {
        assertTrue(OsmAttribution.SHORT.contains("OpenStreetMap"))
        assertTrue(OsmAttribution.SHORT.contains("ODbL"))
        assertTrue(OsmAttribution.DASH_BADGE.contains("OpenStreetMap"))
        assertTrue(OsmAttribution.FULL.contains("ODbL 1.0"))
        assertTrue(OsmAttribution.FULL.contains("MapLibre Native (BSD-2-Clause)"))
        assertTrue(OsmAttribution.FULL.contains("BRouter"))
        assertTrue(OsmAttribution.COPYRIGHT_URL.startsWith("https://www.openstreetmap.org/copyright"))
        assertTrue(OsmAttribution.ODBL_URL.startsWith("https://opendatacommons.org/licenses/odbl"))
    }

    @Test
    fun route_passesSelectedTravelModeAndAvoidOptionsToEngine() {
        val southern = southernZone()
        val segDir = tempFolder.newFolder("southern_segments_modes")
        File(segDir, "E75_N10.rd5").writeText("rd5")
        val motoProfile = tempFolder.newFile("motorcycle.brf")
        val carProfile = tempFolder.newFile("car-vario.brf")

        var currentOptions = RouteOptions(
            avoidTolls = true,
            avoidHighways = true,
            avoidFerries = false,
            travelMode = RouteTravelMode.TWO_WHEELER,
        )
        val recorded = mutableListOf<Pair<File, RouteOptions>>()
        val router = OsmBrouterRouter(
            zoneStore = FakeZoneStore(setOf(southern), mapOf(southern.key to segDir)),
            routeOptionsProvider = { currentOptions },
            profileFileProvider = { mode ->
                when (mode) {
                    RouteTravelMode.TWO_WHEELER -> motoProfile
                    RouteTravelMode.CAR -> carProfile
                }
            },
            trackRunner = { _, profileFile, _, options, altIdx ->
                if (altIdx == 0) {
                    recorded += profileFile to options
                }
                BrouterEngineOutcome.Success(
                    BrouterRawTrack(
                        geometry = listOf(bengaluru, mysuru),
                        hints = emptyList(),
                        totalMeters = 1_000.0,
                        totalSeconds = 120.0,
                    )
                )
            },
        )

        assertTrue(router.route(bengaluru, listOf(mysuru)) is RouteOutcome.Success)
        currentOptions = RouteOptions(
            avoidTolls = false,
            avoidHighways = false,
            avoidFerries = true,
            travelMode = RouteTravelMode.CAR,
        )
        assertTrue(router.route(bengaluru, listOf(mysuru)) is RouteOutcome.Success)

        assertEquals(2, recorded.size)
        assertEquals(motoProfile, recorded[0].first)
        assertEquals(RouteTravelMode.TWO_WHEELER, recorded[0].second.travelMode)
        assertTrue(recorded[0].second.avoidTolls)
        assertTrue(recorded[0].second.avoidHighways)

        assertEquals(carProfile, recorded[1].first)
        assertEquals(RouteTravelMode.CAR, recorded[1].second.travelMode)
        assertTrue(recorded[1].second.avoidFerries)

        assertEquals("motorcycle.brf", OsmBrouterRouter.profileFileNameFor(RouteTravelMode.TWO_WHEELER))
        assertEquals("car-vario.brf", OsmBrouterRouter.profileFileNameFor(RouteTravelMode.CAR))
        val keyValues = OsmBrouterRouter.buildProfileKeyValues(
            RouteOptions(avoidTolls = true, avoidHighways = false, avoidFerries = true)
        )
        assertEquals("1", keyValues["avoid_toll"])
        assertFalse(keyValues.containsKey("avoid_motorways"))
        assertEquals("1", keyValues["avoid_ferries"])
    }

    private fun brouterAssetFile(name: String): File {
        val candidates = listOf(
            File("src/main/assets/brouter/$name"),
            File("app/src/main/assets/brouter/$name"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Missing BRouter asset file $name in ${File(".").absolutePath}")
    }

    private fun parseProfileAndEval(
        profileName: String,
        options: RouteOptions,
        isNode: Boolean,
        tags: Map<String, String>,
    ): Float {
        val profileFile = brouterAssetFile(profileName)
        val rc = RoutingContext().apply {
            localFunction = profileFile.absolutePath
            keyValues = OsmBrouterRouter.buildProfileKeyValues(options)
            turnInstructionMode = 3
        }
        ProfileCache.parseProfile(rc)
        return try {
            val fieldName = if (isNode) "expctxNode" else "expctxWay"
            val ctxObj = RoutingContext::class.java.getField(fieldName).get(rc)!!
            val ctxClass = Class.forName("btools.expressions.BExpressionContext")
            val createLookup = ctxClass.getMethod("createNewLookupData")
            val addLookup = ctxClass.getMethod("addLookupValue", String::class.java, String::class.java, IntArray::class.java)
            val evaluate = ctxClass.getMethod("evaluate", IntArray::class.java)
            val getVar = ctxClass.getMethod("getVariableValue", String::class.java, Float::class.javaPrimitiveType)
            val ld = createLookup.invoke(ctxObj) as IntArray
            tags.forEach { (k, v) -> addLookup.invoke(ctxObj, k, v, ld) }
            evaluate.invoke(ctxObj, ld)
            val varName = if (isNode) "initialcost" else "costfactor"
            getVar.invoke(ctxObj, varName, -1f) as Float
        } finally {
            ProfileCache.releaseProfile(rc)
        }
    }

    private fun evalWayCost(
        profileName: String,
        options: RouteOptions,
        tags: Map<String, String>,
    ): Float = parseProfileAndEval(profileName, options, isNode = false, tags = tags)

    private fun evalNodeInitialCost(
        profileName: String,
        options: RouteOptions,
        tags: Map<String, String>,
    ): Float = parseProfileAndEval(profileName, options, isNode = true, tags = tags)

    @Test
    fun brouterProfiles_evaluateMotorcycleVsCarAccessAndAvoidOptions() {
        val defaultOpts = RouteOptions()

        // Motorcar-restricted road open to motorcycles
        val motoOnlyRoad = mapOf("highway" to "primary", "motorcar" to "no", "motorcycle" to "yes")
        assertTrue(evalWayCost("motorcycle.brf", defaultOpts, motoOnlyRoad) < 100f)
        assertEquals(10000f, evalWayCost("car-vario.brf", defaultOpts, motoOnlyRoad), 0.01f)

        // Road explicitly closed to motorcycles
        val noMotoRoad = mapOf("highway" to "primary", "motorcycle" to "no")
        assertEquals(10000f, evalWayCost("motorcycle.brf", defaultOpts, noMotoRoad), 0.01f)

        // Motorcycle barrier blocks motorcycles on node check
        assertEquals(
            1000000f,
            evalNodeInitialCost("motorcycle.brf", defaultOpts, mapOf("barrier" to "motorcycle_barrier")),
            0.01f,
        )

        // Toll avoidance blocks toll=yes unless toll:motorcycle=no in motorcycle.brf
        val avoidTollOpts = RouteOptions(avoidTolls = true)
        assertEquals(
            10000f,
            evalWayCost("motorcycle.brf", avoidTollOpts, mapOf("highway" to "trunk", "toll" to "yes")),
            0.01f,
        )
        assertTrue(
            evalWayCost(
                "motorcycle.brf",
                avoidTollOpts,
                mapOf("highway" to "trunk", "toll" to "yes", "toll:motorcycle" to "no"),
            ) < 100f,
        )

        // Highway and ferry avoidance in both profiles
        val avoidHighwayOpts = RouteOptions(avoidHighways = true)
        assertTrue(evalWayCost("motorcycle.brf", avoidHighwayOpts, mapOf("highway" to "motorway")) >= 100f)
        assertTrue(evalWayCost("car-vario.brf", avoidHighwayOpts, mapOf("highway" to "motorway")) >= 100f)

        val avoidFerryOpts = RouteOptions(avoidFerries = true)
        assertEquals(
            10000f,
            evalWayCost("motorcycle.brf", avoidFerryOpts, mapOf("route" to "ferry")),
            0.01f,
        )
        assertEquals(
            10000f,
            evalWayCost("car-vario.brf", avoidFerryOpts, mapOf("route" to "ferry")),
            0.01f,
        )
        assertFalse(evalWayCost("motorcycle.brf", defaultOpts, mapOf("route" to "ferry")) >= 10000f)
    }

    @Test
    fun route_computesUpToThreeDistinctAlternativesForSingleStopAndOneForMultiStop() {
        val southern = southernZone()
        val segDir = tempFolder.newFolder("southern_segments_alt")
        File(segDir, "E75_N10.rd5").writeText("rd5")
        val profileFile = tempFolder.newFile("moto-alt.brf")

        val requestedAltIndices = mutableListOf<Int>()
        val router = OsmBrouterRouter(
            zoneStore = FakeZoneStore(setOf(southern), mapOf(southern.key to segDir)),
            profileFileProvider = { profileFile },
            trackRunner = { _, _, _, _, altIdx ->
                requestedAltIndices += altIdx
                val via = when (altIdx) {
                    0 -> GeoPoint(12.60, 77.10)
                    1 -> GeoPoint(12.65, 77.15)
                    else -> GeoPoint(12.70, 77.20)
                }
                BrouterEngineOutcome.Success(
                    BrouterRawTrack(
                        geometry = listOf(bengaluru, via, mysuru),
                        hints = emptyList(),
                        totalMeters = 10_000.0 + (altIdx * 1_000.0),
                        totalSeconds = 900.0 + (altIdx * 120.0),
                    )
                )
            },
        )

        val singleOutcome = router.route(bengaluru, listOf(mysuru)) as RouteOutcome.Success
        assertEquals(listOf(0, 1, 2), requestedAltIndices)
        assertEquals(3, singleOutcome.allRoutes.size)
        assertEquals(10_000.0, singleOutcome.route.totalMeters, 0.01)
        assertEquals(11_000.0, singleOutcome.alternatives[0].totalMeters, 0.01)
        assertEquals(12_000.0, singleOutcome.alternatives[1].totalMeters, 0.01)

        requestedAltIndices.clear()
        val multiOutcome = router.route(
            bengaluru,
            listOf(GeoPoint(12.50, 77.00), mysuru),
        ) as RouteOutcome.Success
        assertEquals(listOf(0), requestedAltIndices)
        assertEquals(1, multiOutcome.allRoutes.size)
    }
}
