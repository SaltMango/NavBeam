package io.github.saltmango.navbeam.nav.offline

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.system.osm.BrouterEngineOutcome
import io.github.saltmango.navbeam.system.osm.BrouterHint
import io.github.saltmango.navbeam.system.osm.BrouterRawTrack
import io.github.saltmango.navbeam.system.osm.OsmAttribution
import io.github.saltmango.navbeam.system.osm.OsmBrouterRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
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
            ManeuverType.ROUNDABOUT to "Take exit 3 at the roundabout",
            OsmBrouterRouter.mapVoiceHintCommandToManeuver(14, -3),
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
            trackRunner = { _, _, _ -> error("should not execute") },
        )
        val noZoneOutcome = noZoneRouter.route(bengaluru, listOf(mysuru))
        assertEquals(RouteError.PROVIDER_UNAVAILABLE, (noZoneOutcome as RouteOutcome.Failure).error)

        val emptySegDir = tempFolder.newFolder("empty_segments")
        val missingRd5Router = OsmBrouterRouter(
            zoneStore = FakeZoneStore(setOf(southern), mapOf(southern.key to emptySegDir)),
            profileFileProvider = { tempFolder.newFile("car-vario2.brf") },
            trackRunner = { _, _, _ -> error("should not execute") },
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
            trackRunner = { _, _, waypoints ->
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
}
