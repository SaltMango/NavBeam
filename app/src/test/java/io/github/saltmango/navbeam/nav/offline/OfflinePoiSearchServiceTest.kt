package io.github.saltmango.navbeam.nav.offline

import io.github.saltmango.navbeam.system.osm.PoiDatabase
import io.github.saltmango.navbeam.system.osm.OfflinePoiSearchService
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.data.PlacesSearchResult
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

    private class FakeZoneStore(
        zones: Set<IndiaZone>,
        private val poiFiles: Map<IndiaZone, File> = emptyMap(),
    ) : OfflineZoneStore {
        override val zonesState: StateFlow<Map<IndiaZone, ZoneDownloadState>> = MutableStateFlow(emptyMap())
        override val downloadedZones: StateFlow<Set<IndiaZone>> = MutableStateFlow(zones)
        override fun downloadZone(zone: IndiaZone) = Unit
        override fun cancelDownload(zone: IndiaZone) = Unit
        override fun deleteZone(zone: IndiaZone) = Unit
        override suspend fun importZoneFile(zone: IndiaZone, uriString: String, displayName: String?) =
            Result.failure<String>(UnsupportedOperationException())
        override fun mapFileFor(zone: IndiaZone): File? = null
        override fun poiFileFor(zone: IndiaZone): File? = poiFiles[zone]
        override fun segmentsDirFor(zone: IndiaZone): File? = null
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
        val store = FakeZoneStore(setOf(IndiaZone.SOUTHERN), mapOf(IndiaZone.SOUTHERN to poiFile))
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
        assertEquals("osm:southern-zone:30", preds[0].placeId)
        assertEquals("Cafe", preds[0].primaryText)
        assertTrue(preds[0].secondaryText.contains("Chennai"))
        assertEquals("osm:southern-zone:10", preds[1].placeId)
        assertEquals("MG Road Cafe", preds[1].primaryText)
    }

    @Test
    fun searchPredictions_supportsLegacyRTreeSchemaAndFtsFallbackToLike() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val poiFile = tempFolder.newFile("western.poi").apply { writeText("stub") }
        val store = FakeZoneStore(setOf(IndiaZone.WESTERN), mapOf(IndiaZone.WESTERN to poiFile))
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
        assertEquals("osm:western-zone:77", preds[0].placeId)
        assertEquals("100% Fuel_Stop", preds[0].primaryText)
    }

    @Test
    fun fetchPlaceLocation_resolvesEncodedOsmPlaceId() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val poiFile = tempFolder.newFile("southern.poi").apply { writeText("stub") }
        val store = FakeZoneStore(setOf(IndiaZone.SOUTHERN), mapOf(IndiaZone.SOUTHERN to poiFile))

        val service = OfflinePoiSearchService(
            zoneStore = store,
            dispatchers = testDispatchers(d),
            databaseOpener = {
                FakePoiDb(
                    tables = setOf("poi_data", "poi_index"),
                    indexColumns = setOf("id", "lat", "lon"),
                ) { _, args ->
                    assertEquals("42", args[0])
                    listOf(arrayOf("name=Cubbon Park\nleisure=park", "12.9763", "77.5929"))
                }
            },
        )

        val loc = service.fetchPlaceLocation("osm:southern-zone:42", "Fallback")
        assertNotNull(loc)
        assertEquals("Cubbon Park", loc?.name)
        assertEquals(12.9763, loc!!.lat, 1e-4)
        assertEquals(77.5929, loc.lng, 1e-4)

        assertNull(service.fetchPlaceLocation("ChIJGooglePlaceId", "Fallback"))
    }

    @Test
    fun reverseGeocode_picksNearestNamedPoiWithCity() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val poiFile = tempFolder.newFile("southern.poi").apply { writeText("stub") }
        val store = FakeZoneStore(setOf(IndiaZone.SOUTHERN), mapOf(IndiaZone.SOUTHERN to poiFile))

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
        val store = FakeZoneStore(setOf(IndiaZone.SOUTHERN), mapOf(IndiaZone.SOUTHERN to poiFile))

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
        assertEquals("osm:southern-zone:91", preds[0].placeId)
        assertEquals("42 12th Main Road, Bengaluru", preds[0].primaryText)
        assertTrue(preds[0].secondaryText.contains("560038"))
    }

    @Test
    fun helperParsers_escapeLikeAndDecodePlaceIds() {
        assertEquals("a\\%b\\_c\\\\d", OfflinePoiSearchService.escapeSqlLike("a%b_c\\d"))
        assertEquals("mg* road*", OfflinePoiSearchService.buildFtsMatchQuery(listOf("mg", "road!")))
        assertEquals(
            IndiaZone.EASTERN to 12345L,
            OfflinePoiSearchService.decodePlaceId("osm:eastern-zone:12345"),
        )
        assertNull(OfflinePoiSearchService.decodePlaceId("not-an-osm-id"))
    }
}
