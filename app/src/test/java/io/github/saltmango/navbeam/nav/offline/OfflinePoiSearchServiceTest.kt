package io.github.saltmango.navbeam.nav.offline

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.data.PlacesSearchResult
import io.github.saltmango.navbeam.system.osm.OfflinePoiSearchService
import io.github.saltmango.navbeam.system.osm.PoiDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class OfflinePoiSearchServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testDispatchers(d: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = d
        override val io: CoroutineDispatcher = d
        override val default: CoroutineDispatcher = d
        override val location: CoroutineDispatcher = d
        override val rendering: CoroutineDispatcher = d
        override val encoder: CoroutineDispatcher = d
        override val networking: CoroutineDispatcher = d
    }

    private fun installedZone(
        countryId: String,
        zoneId: String,
        name: String = zoneId,
    ): InstalledZone = InstalledZone(
        key = ZoneKey(countryId, zoneId),
        countryName = countryId.replaceFirstChar { it.uppercaseChar() },
        name = name,
        coverage = "",
        version = "$countryId-2026-12",
        sha256 = "a".repeat(64),
        pmtilesFile = "$zoneId.pmtiles",
        poiFile = "$zoneId.poi",
        rd5Count = 1,
        bbox = null,
        totalBytes = 1024L,
        downloadedAtMs = 1_700_000_000_000L,
    )

    private class FakeZoneStore(
        zones: Set<InstalledZone>,
        private val poiFiles: Map<ZoneKey, File> = emptyMap(),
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
        override fun poiFileFor(key: ZoneKey): File? = poiFiles[key]
        override fun segmentsDirFor(key: ZoneKey): File? = null
    }

    private class FakePoiDb(
        private val tables: Set<String>,
        private val indexColumns: Set<String>,
        private val onQuery: (sql: String, args: Array<String>) -> List<Array<String?>>,
    ) : PoiDatabase {
        override fun tableNames(): Set<String> = tables
        override fun columnNames(table: String): Set<String> =
            if (table == "poi_index") indexColumns else setOf("id", "data")
        override fun query(sql: String, selectionArgs: Array<String>): List<Array<String?>> =
            onQuery(sql, selectionArgs)
        override fun close() = Unit
    }

    @Test
    fun searchPredictions_returnsErrorWhenNoZonesDownloaded() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val service = OfflinePoiSearchService(
            zoneStore = FakeZoneStore(emptySet()),
            dispatchers = testDispatchers(d),
        )
        val result = service.searchPredictions("Coffee")
        assertTrue(result is PlacesSearchResult.Error)
    }

    @Test
    fun searchPredictions_supportsPointIndexFtsAndProximityRanking() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val poiFile = tempFolder.newFile("southern.poi").apply { writeText("stub") }
        val southern = installedZone("india", "southern-zone", "Southern Zone")
        val store = FakeZoneStore(setOf(southern), mapOf(southern.key to poiFile))
        var recordedSql = ""

        val service = OfflinePoiSearchService(
            zoneStore = store,
            dispatchers = testDispatchers(d),
            biasLocationProvider = { GeoPoint(12.9716, 77.5946) },
            databaseOpener = {
                FakePoiDb(
                    tables = setOf("poi_data", "poi_index", "poi_data_fts"),
                    indexColumns = setOf("id", "lat", "lon"),
                ) { sql, _ ->
                    recordedSql = sql
                    listOf(
                        arrayOf("20", "name=Indiranagar Cafe\namenity=cafe\naddr:city=Bengaluru", "12.9784", "77.6408"),
                        arrayOf("10", "name=MG Road Cafe\namenity=cafe\naddr:city=Bengaluru", "12.9756", "77.6066"),
                        arrayOf("30", "name=Cafe\namenity=cafe\naddr:city=Chennai", "13.0827", "80.2707"),
                    )
                }
            },
        )

        val result = service.searchPredictions("Cafe")
        assertTrue(recordedSql.contains("poi_data_fts MATCH ?"))
        assertTrue(result is PlacesSearchResult.Success)
        val preds = (result as PlacesSearchResult.Success).predictions
        assertEquals(3, preds.size)
        // Exact name "Cafe" scores highest despite being farther, followed by closer "MG Road Cafe".
        assertEquals("osm:india/southern-zone:30", preds[0].placeId)
        assertEquals("Cafe", preds[0].primaryText)
        assertTrue(preds[0].secondaryText.contains("Chennai"))
        assertEquals("osm:india/southern-zone:10", preds[1].placeId)
        assertEquals("MG Road Cafe", preds[1].primaryText)
    }

    @Test
    fun searchPredictions_supportsLegacyRTreeSchemaAndFtsFallbackToLike() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val poiFile = tempFolder.newFile("western.poi").apply { writeText("stub") }
        val western = installedZone("india", "western-zone", "Western Zone")
        val store = FakeZoneStore(setOf(western), mapOf(western.key to poiFile))
        var likeSqlSeen = false
        var likeArgSeen = ""

        val service = OfflinePoiSearchService(
            zoneStore = store,
            dispatchers = testDispatchers(d),
            databaseOpener = {
                FakePoiDb(
                    tables = setOf("poi_data", "poi_index", "poi_data_fts"),
                    indexColumns = setOf("id", "minLat", "maxLat", "minLon", "maxLon"),
                ) { sql, args ->
                    if (sql.contains("poi_data_fts")) {
                        throw IllegalStateException("corrupt fts index")
                    }
                    likeSqlSeen = sql.contains("LIKE ? ESCAPE")
                    likeArgSeen = args.joinToString("|")
                    listOf(
                        arrayOf("77", "name=100% Fuel_Stop\namenity=fuel\naddr:city=Pune", "18.5204", "73.8567"),
                    )
                }
            },
        )

        val result = service.searchPredictions("100% Fuel_Stop")
        assertTrue(likeSqlSeen)
        assertTrue(likeArgSeen.contains("\\%"))
        assertTrue(likeArgSeen.contains("\\_"))
        val preds = (result as PlacesSearchResult.Success).predictions
        assertEquals(1, preds.size)
        assertEquals("osm:india/western-zone:77", preds[0].placeId)
        assertEquals("100% Fuel_Stop", preds[0].primaryText)
    }

    @Test
    fun fetchPlaceLocation_resolvesEncodedOsmPlaceIdAcrossCountriesWithSharedZoneId() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val indiaPoi = tempFolder.newFile("india_central.poi").apply { writeText("india") }
        val ukPoi = tempFolder.newFile("uk_central.poi").apply { writeText("uk") }
        val indiaCentral = installedZone("india", "central-zone", "Central Zone")
        val ukCentral = installedZone("uk", "central-zone", "Midlands")
        val store = FakeZoneStore(
            setOf(indiaCentral, ukCentral),
            mapOf(indiaCentral.key to indiaPoi, ukCentral.key to ukPoi),
        )

        val service = OfflinePoiSearchService(
            zoneStore = store,
            dispatchers = testDispatchers(d),
            databaseOpener = { file ->
                FakePoiDb(
                    tables = setOf("poi_data", "poi_index"),
                    indexColumns = setOf("id", "lat", "lon"),
                ) { _, args ->
                    assertEquals("42", args[0])
                    if (file == ukPoi) {
                        listOf(arrayOf("name=Birmingham New Street\nrailway=station", "52.4778", "-1.8990"))
                    } else {
                        listOf(arrayOf("name=Upper Lake\nnatural=water", "23.2485", "77.3720"))
                    }
                }
            },
        )

        val ukLoc = service.fetchPlaceLocation("osm:uk/central-zone:42", "Fallback")
        assertNotNull(ukLoc)
        assertEquals("Birmingham New Street", ukLoc?.name)
        assertEquals(52.4778, ukLoc!!.lat, 1e-4)
        assertEquals(-1.8990, ukLoc.lng, 1e-4)

        val indiaLoc = service.fetchPlaceLocation("osm:india/central-zone:42", "Fallback")
        assertEquals("Upper Lake", indiaLoc?.name)

        assertNull(service.fetchPlaceLocation("ChIJGooglePlaceId", "Fallback"))
    }

    @Test
    fun reverseGeocode_picksNearestNamedPoiWithCity() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val poiFile = tempFolder.newFile("southern.poi").apply { writeText("stub") }
        val southern = installedZone("india", "southern-zone", "Southern Zone")
        val store = FakeZoneStore(setOf(southern), mapOf(southern.key to poiFile))

        val service = OfflinePoiSearchService(
            zoneStore = store,
            dispatchers = testDispatchers(d),
            databaseOpener = {
                FakePoiDb(
                    tables = setOf("poi_data", "poi_index"),
                    indexColumns = setOf("id", "lat", "lon"),
                ) { _, _ ->
                    listOf(
                        arrayOf("name=Far Landmark\naddr:city=Bengaluru", "12.9900", "77.6100"),
                        arrayOf("name=Town Hall\naddr:city=Bengaluru", "12.9634", "77.5855"),
                    )
                }
            },
        )

        val label = service.reverseGeocode(12.9635, 77.5856)
        assertEquals("Town Hall, Bengaluru", label)
    }

    @Test
    fun searchPredictions_supportsAddressOnlyPoiEntriesWithoutNameTag() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val poiFile = tempFolder.newFile("southern_addr.poi").apply { writeText("stub") }
        val southern = installedZone("india", "southern-zone", "Southern Zone")
        val store = FakeZoneStore(setOf(southern), mapOf(southern.key to poiFile))

        val service = OfflinePoiSearchService(
            zoneStore = store,
            dispatchers = testDispatchers(d),
            databaseOpener = {
                FakePoiDb(
                    tables = setOf("poi_data", "poi_index"),
                    indexColumns = setOf("id", "lat", "lon"),
                ) { _, _ ->
                    listOf(
                        arrayOf(
                            "91",
                            "addr:housenumber=42\naddr:street=12th Main Road\naddr:suburb=Indiranagar\naddr:city=Bengaluru\naddr:postcode=560038",
                            "12.9718",
                            "77.6412",
                        ),
                    )
                }
            },
        )

        val result = service.searchPredictions("12th Main 560038")
        assertTrue(result is PlacesSearchResult.Success)
        val preds = (result as PlacesSearchResult.Success).predictions
        assertEquals(1, preds.size)
        assertEquals("osm:india/southern-zone:91", preds[0].placeId)
        assertEquals("42 12th Main Road, Bengaluru", preds[0].primaryText)
        assertTrue(preds[0].secondaryText.contains("560038"))
    }

    @Test
    fun helperParsers_escapeLikeAndDecodePlaceIds() {
        assertEquals("a\\%b\\_c\\\\d", OfflinePoiSearchService.escapeSqlLike("a%b_c\\d"))
        assertEquals("mg* road*", OfflinePoiSearchService.buildFtsMatchQuery(listOf("mg", "road!")))
        assertEquals(
            ZoneKey("india", "eastern-zone") to 12345L,
            OfflinePoiSearchService.decodePlaceId("osm:india/eastern-zone:12345"),
        )
        assertNull(OfflinePoiSearchService.decodePlaceId("osm:eastern-zone:12345"))
        assertNull(OfflinePoiSearchService.decodePlaceId("not-an-osm-id"))
    }
}
