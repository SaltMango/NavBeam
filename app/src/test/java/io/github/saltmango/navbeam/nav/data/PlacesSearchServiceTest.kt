package io.github.saltmango.navbeam.nav.data

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import io.github.saltmango.navbeam.nav.offline.OfflinePoiSearchService
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.PoiDatabase
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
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
class PlacesSearchServiceTest {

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

    private class StubPoiDb(
        private val onQuery: (sql: String, args: Array<String>) -> List<Array<String?>>,
    ) : PoiDatabase {
        override fun tableNames(): Set<String> = setOf("poi_data", "poi_index")
        override fun columnNames(table: String): Set<String> = setOf("id", "lat", "lon")
        override fun query(sql: String, selectionArgs: Array<String>): List<Array<String?>> =
            onQuery(sql, selectionArgs)
        override fun close() = Unit
    }

    @Test
    fun osmHybridSearch_parsesDirectCoordinatesWithoutZonesAndResolvesGeoPlaceId() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val offlinePoi = OfflinePoiSearchService(
            zoneStore = FakeZoneStore(emptySet()),
            dispatchers = testDispatchers(d),
        )
        var geocoderCalled = false
        val service = AndroidPlacesSearchService(
            appContext = null,
            offlinePoiSearchService = offlinePoi,
            modeProvider = { MapProviderMode.OSM },
            forwardGeocoder = {
                geocoderCalled = true
                emptyList()
            },
            reverseGeocoder = { _, _ -> null },
        )

        val result = service.searchPredictions("12.9716, 77.5946")
        assertTrue(!geocoderCalled)
        val preds = (result as PlacesSearchResult.Success).predictions
        assertEquals(1, preds.size)
        assertTrue(preds[0].placeId.startsWith("geo:"))

        val resolved = service.fetchPlaceLocation(preds[0].placeId, preds[0].primaryText)
        assertNotNull(resolved)
        assertEquals(12.9716, resolved!!.lat, 1e-4)
        assertEquals(77.5946, resolved.lng, 1e-4)
    }

    @Test
    fun osmHybridSearch_mergesLocalPoiAndAndroidGeocoderResultsAndHandlesErrorsGracefully() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val poiFile = tempFolder.newFile("southern.poi").apply { writeText("stub") }
        val offlinePoi = OfflinePoiSearchService(
            zoneStore = FakeZoneStore(setOf(IndiaZone.SOUTHERN), mapOf(IndiaZone.SOUTHERN to poiFile)),
            dispatchers = testDispatchers(d),
            databaseOpener = {
                StubPoiDb { _, _ ->
                    listOf(
                        arrayOf("10", "name=Indiranagar Metro\naddr:city=Bengaluru", "12.9783", "77.6387"),
                    )
                }
            },
        )
        val service = AndroidPlacesSearchService(
            appContext = null,
            offlinePoiSearchService = offlinePoi,
            modeProvider = { MapProviderMode.OSM },
            forwardGeocoder = {
                listOf(
                    GeocoderCandidate(
                        primaryText = "12th Main Road",
                        secondaryText = "Indiranagar, Bengaluru, Karnataka 560038",
                        lat = 12.9718,
                        lng = 77.6412,
                    ),
                )
            },
            reverseGeocoder = { _, _ -> "12th Main Road, Bengaluru" },
        )

        val result = service.searchPredictions("Indiranagar")
        val preds = (result as PlacesSearchResult.Success).predictions
        assertEquals(2, preds.size)
        assertEquals("osm:southern-zone:10", preds[0].placeId)
        assertEquals("Indiranagar Metro", preds[0].primaryText)
        assertEquals("12th Main Road", preds[1].primaryText)
        assertTrue(preds[1].placeId.startsWith("geo:"))

        val resolved = service.fetchPlaceLocation(preds[1].placeId, preds[1].primaryText)
        assertEquals("12th Main Road", resolved?.name)
        assertEquals(12.9718, resolved!!.lat, 1e-4)
        assertEquals(77.6412, resolved.lng, 1e-4)
    }

    @Test
    fun osmHybridSearch_survivesGeocoderFailureAndPrefersOfflineReverseGeocodeBeforeFallback() = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val poiFile = tempFolder.newFile("southern_rev.poi").apply { writeText("stub") }
        val offlinePoi = OfflinePoiSearchService(
            zoneStore = FakeZoneStore(setOf(IndiaZone.SOUTHERN), mapOf(IndiaZone.SOUTHERN to poiFile)),
            dispatchers = testDispatchers(d),
            databaseOpener = {
                StubPoiDb { sql, _ ->
                    if (sql.contains("SELECT d.id")) {
                        listOf(arrayOf("55", "name=Cubbon Park\naddr:city=Bengaluru", "12.9763", "77.5929"))
                    } else {
                        listOf(arrayOf("name=Cubbon Park\naddr:city=Bengaluru", "12.9763", "77.5929"))
                    }
                }
            },
        )
        var reverseFallbackCount = 0
        val service = AndroidPlacesSearchService(
            appContext = null,
            offlinePoiSearchService = offlinePoi,
            modeProvider = { MapProviderMode.OSM },
            forwardGeocoder = { throw IllegalStateException("offline") },
            reverseGeocoder = { _, _ ->
                reverseFallbackCount++
                "Online Fallback Street, Bengaluru"
            },
        )

        // Should still return offline POI matches cleanly when Android Geocoder throws offline.
        val searchOutcome = service.searchPredictions("Cubbon")
        assertTrue(searchOutcome is PlacesSearchResult.Success)
        val preds = (searchOutcome as PlacesSearchResult.Success).predictions
        assertEquals(1, preds.size)
        assertEquals("Cubbon Park", preds[0].primaryText)

        // Offline reverse geocode succeeds without calling fallback.
        val offlineAddr = service.reverseGeocode(12.9763, 77.5929)
        assertEquals("Cubbon Park, Bengaluru", offlineAddr)
        assertEquals(0, reverseFallbackCount)

        // When offline DB yields nothing, Android Geocoder fallback supplies address.
        val emptyPoiService = AndroidPlacesSearchService(
            appContext = null,
            offlinePoiSearchService = OfflinePoiSearchService(
                zoneStore = FakeZoneStore(emptySet()),
                dispatchers = testDispatchers(d),
            ),
            modeProvider = { MapProviderMode.OSM },
            forwardGeocoder = { emptyList() },
            reverseGeocoder = { _, _ ->
                reverseFallbackCount++
                "Online Fallback Street, Bengaluru"
            },
        )
        assertEquals("Online Fallback Street, Bengaluru", emptyPoiService.reverseGeocode(12.9763, 77.5929))
        assertEquals(1, reverseFallbackCount)

        assertNull(AndroidPlacesSearchService.decodeGeoPlaceId("geo:95.0,77.0"))
        assertNull(AndroidPlacesSearchService.parseDirectCoordinates("12th Main Road"))
    }
}
