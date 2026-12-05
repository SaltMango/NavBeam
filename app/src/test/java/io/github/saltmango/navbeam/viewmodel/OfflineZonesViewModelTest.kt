package io.github.saltmango.navbeam.viewmodel

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.nav.offline.InstalledZone
import io.github.saltmango.navbeam.nav.offline.OfflineCatalog
import io.github.saltmango.navbeam.nav.offline.OfflineCatalogState
import io.github.saltmango.navbeam.nav.offline.OfflineCountry
import io.github.saltmango.navbeam.nav.offline.OfflineZone
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
import io.github.saltmango.navbeam.nav.offline.ZoneKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineZonesViewModelTest {

    class MainDispatcherRule(
        val dispatcher: TestDispatcher = StandardTestDispatcher(),
    ) : TestWatcher() {
        override fun starting(description: Description) {
            Dispatchers.setMain(dispatcher)
        }

        override fun finished(description: Description) {
            Dispatchers.resetMain()
        }
    }

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)

    private fun zoneSpec(
        countryId: String,
        countryName: String,
        countryVersion: String,
        zoneId: String,
        zoneName: String,
        sha256: String = shaA,
        sizeBytes: Long = 512L * 1024L * 1024L,
    ): OfflineZone = OfflineZone(
        id = zoneId,
        countryId = countryId,
        countryName = countryName,
        countryVersion = countryVersion,
        name = zoneName,
        coverage = "$zoneName region",
        fileName = "$zoneId.zip",
        downloadUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/$countryVersion/$zoneId.zip",
        sizeBytes = sizeBytes,
        sha256 = sha256,
        pmtilesFile = "$zoneId.pmtiles",
        poiFile = "$zoneId.poi",
        rd5Count = 4,
        bbox = null,
    )

    private fun sampleCatalog(): OfflineCatalog = OfflineCatalog(
        schemaVersion = 1,
        updatedAtUtc = "2026-12-05T10:00:00Z",
        countries = listOf(
            OfflineCountry(
                id = "india",
                name = "India",
                version = "india-2026-12",
                generatedAtUtc = "2026-12-01T04:15:00Z",
                zones = listOf(
                    zoneSpec("india", "India", "india-2026-12", "southern-zone", "Southern Zone"),
                    zoneSpec("india", "India", "india-2026-12", "western-zone", "Western Zone"),
                ),
            ),
            OfflineCountry(
                id = "uk",
                name = "United Kingdom",
                version = "uk-2026-12",
                generatedAtUtc = "2026-12-02T04:15:00Z",
                zones = listOf(
                    zoneSpec("uk", "United Kingdom", "uk-2026-12", "england-south", "Southern England"),
                    zoneSpec("uk", "United Kingdom", "uk-2026-12", "scotland", "Scotland"),
                ),
            ),
        ),
    )

    private class FakeOfflineZoneStore(
        initialCatalog: OfflineCatalog?,
    ) : OfflineZoneStore {
        private val _catalogState = MutableStateFlow(OfflineCatalogState(catalog = initialCatalog))
        override val catalogState: StateFlow<OfflineCatalogState> = _catalogState.asStateFlow()

        private val _zonesState = MutableStateFlow<Map<ZoneKey, ZoneDownloadState>>(
            initialCatalog?.allZones()?.associate { it.key to ZoneDownloadState.NotDownloaded }.orEmpty(),
        )
        override val zonesState: StateFlow<Map<ZoneKey, ZoneDownloadState>> = _zonesState.asStateFlow()

        private val _downloadedZones = MutableStateFlow<Set<InstalledZone>>(emptySet())
        override val downloadedZones: StateFlow<Set<InstalledZone>> = _downloadedZones.asStateFlow()

        var importResult: Result<String> = Result.success("Imported southern-zone.pmtiles into Southern Zone.")
        val refreshCalls = mutableListOf<Boolean>()
        val startedDownloads = mutableListOf<ZoneKey>()
        val cancelledDownloads = mutableListOf<ZoneKey>()
        val deletedZones = mutableListOf<ZoneKey>()

        override fun refreshCatalog(force: Boolean) {
            refreshCalls.add(force)
        }

        fun setCatalogState(state: OfflineCatalogState) {
            _catalogState.value = state
        }

        override fun downloadZone(key: ZoneKey) {
            startedDownloads.add(key)
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(key, ZoneDownloadState.Downloading(50L, 100L, "Downloading…"))
            }
        }

        fun completeDownload(
            key: ZoneKey,
            version: String = "${key.countryId}-2026-12",
            sha256: String = "a".repeat(64),
            totalBytes: Long = 450_000_000L,
        ) {
            val installed = InstalledZone(
                key = key,
                countryName = key.countryId.replaceFirstChar { it.uppercaseChar() },
                name = key.zoneId,
                coverage = "",
                version = version,
                sha256 = sha256,
                pmtilesFile = "${key.zoneId}.pmtiles",
                poiFile = "${key.zoneId}.poi",
                rd5Count = 4,
                bbox = null,
                totalBytes = totalBytes,
                downloadedAtMs = 1_700_000_000_000L,
            )
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(key, ZoneDownloadState.Downloaded(installed))
            }
            _downloadedZones.value = _downloadedZones.value + installed
        }

        fun setState(key: ZoneKey, state: ZoneDownloadState) {
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(key, state)
            }
        }

        override fun cancelDownload(key: ZoneKey) {
            cancelledDownloads.add(key)
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(key, ZoneDownloadState.NotDownloaded)
            }
        }

        override fun deleteZone(key: ZoneKey) {
            deletedZones.add(key)
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(key, ZoneDownloadState.NotDownloaded)
            }
            _downloadedZones.value = _downloadedZones.value.filterNot { it.key == key }.toSet()
        }

        override suspend fun importZoneFile(key: ZoneKey, uriString: String, displayName: String?): Result<String> =
            importResult

        override fun mapFileFor(key: ZoneKey): File? = null
        override fun poiFileFor(key: ZoneKey): File? = null
        override fun segmentsDirFor(key: ZoneKey): File? = null
    }

    private fun testDispatchers(d: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = d
        override val io: CoroutineDispatcher = d
        override val default: CoroutineDispatcher = d
        override val location: CoroutineDispatcher = d
        override val rendering: CoroutineDispatcher = d
        override val encoder: CoroutineDispatcher = d
        override val networking: CoroutineDispatcher = d
    }

    @Test
    fun `exposes dynamic multi-country catalog and tracks accordion, download, highlight, cancel, and delete`() =
        runTest(mainRule.dispatcher) {
            val southernKey = ZoneKey("india", "southern-zone")
            val westernKey = ZoneKey("india", "western-zone")
            val englandSouthKey = ZoneKey("uk", "england-south")

            val store = FakeOfflineZoneStore(sampleCatalog())
            val vm = OfflineZonesViewModel(store, testDispatchers(mainRule.dispatcher))
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }

            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.countries.size)
            assertEquals("India", vm.uiState.value.countries[0].countryName)
            assertEquals("United Kingdom", vm.uiState.value.countries[1].countryName)
            assertEquals(4, vm.uiState.value.totalZonesCount)
            assertEquals(0, vm.uiState.value.downloadedCount)

            // Collapsing UK then highlighting a UK zone auto-expands it.
            vm.toggleCountryExpanded("uk")
            advanceUntilIdle()
            assertFalse(vm.uiState.value.countries[1].isExpanded)

            vm.setHighlightedZone(englandSouthKey.value)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.countries[1].isExpanded)
            assertTrue(
                vm.uiState.value.countries[1].zones.first { it.key == englandSouthKey }.isHighlighted,
            )

            vm.downloadZone(southernKey)
            advanceUntilIdle()
            assertEquals(listOf(southernKey), store.startedDownloads)
            assertTrue(
                vm.uiState.value.countries[0].zones.first { it.key == southernKey }.state is ZoneDownloadState.Downloading,
            )

            vm.cancelDownload(southernKey)
            advanceUntilIdle()
            assertEquals(listOf(southernKey), store.cancelledDownloads)

            store.completeDownload(westernKey, totalBytes = 512L * 1024L * 1024L)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.downloadedCount)
            assertEquals(512L * 1024L * 1024L, vm.uiState.value.totalUsedBytes)

            vm.deleteZone(westernKey)
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.downloadedCount)
            assertFalse(
                vm.uiState.value.countries[0].zones.first { it.key == westernKey }.state is ZoneDownloadState.Downloaded,
            )

            collector.cancel()
        }

    @Test
    fun `detects update available when sha256 or country version differs from catalog`() =
        runTest(mainRule.dispatcher) {
            val southernKey = ZoneKey("india", "southern-zone")
            val westernKey = ZoneKey("india", "western-zone")
            val scotlandKey = ZoneKey("uk", "scotland")

            val store = FakeOfflineZoneStore(sampleCatalog())
            val vm = OfflineZonesViewModel(store, testDispatchers(mainRule.dispatcher))
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }

            // Up-to-date zone: both version and sha256 match
            store.completeDownload(southernKey, version = "india-2026-12", sha256 = shaA)
            // Stale sha256
            store.completeDownload(westernKey, version = "india-2026-12", sha256 = shaB)
            // Stale version
            store.completeDownload(scotlandKey, version = "uk-2026-11", sha256 = shaA)
            advanceUntilIdle()

            val indiaZones = vm.uiState.value.countries[0].zones
            val ukZones = vm.uiState.value.countries[1].zones
            assertFalse(indiaZones.first { it.key == southernKey }.hasUpdate)
            assertTrue(indiaZones.first { it.key == westernKey }.hasUpdate)
            assertTrue(ukZones.first { it.key == scotlandKey }.hasUpdate)

            collector.cancel()
        }

    @Test
    fun `preserves installed zones offline when catalog is unavailable and surfaces cache status`() =
        runTest(mainRule.dispatcher) {
            val southernKey = ZoneKey("india", "southern-zone")
            val store = FakeOfflineZoneStore(initialCatalog = null)
            store.completeDownload(southernKey, totalBytes = 200_000_000L)
            store.setCatalogState(
                OfflineCatalogState(
                    catalog = null,
                    isLoading = false,
                    isFromCache = false,
                    errorMessage = "Network offline",
                ),
            )

            val vm = OfflineZonesViewModel(store, testDispatchers(mainRule.dispatcher))
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }
            advanceUntilIdle()

            assertEquals(1, vm.uiState.value.countries.size)
            assertEquals(1, vm.uiState.value.downloadedCount)
            assertEquals("Network offline", vm.uiState.value.catalogError)

            vm.refreshCatalog(force = true)
            assertEquals(listOf(true), store.refreshCalls)

            collector.cancel()
        }

    @Test
    fun `importZoneFile surfaces success and failure messages and clears cleanly`() =
        runTest(mainRule.dispatcher) {
            val southernKey = ZoneKey("india", "southern-zone")
            val store = FakeOfflineZoneStore(sampleCatalog())
            val vm = OfflineZonesViewModel(store, testDispatchers(mainRule.dispatcher))
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }

            vm.importZoneFile(southernKey, "content://downloads/southern-zone.pmtiles", "southern-zone.pmtiles")
            advanceUntilIdle()
            assertEquals("Imported southern-zone.pmtiles into Southern Zone.", vm.uiState.value.statusMessage)

            vm.clearStatusMessage()
            advanceUntilIdle()
            assertNull(vm.uiState.value.statusMessage)

            store.importResult = Result.failure(IllegalArgumentException("Unsupported file."))
            vm.importZoneFile(southernKey, "content://downloads/bad.txt", "bad.txt")
            advanceUntilIdle()
            assertEquals("Unsupported file.", vm.uiState.value.statusMessage)

            collector.cancel()
        }

    @Test
    fun `partial and failed zones expose usage and can be deleted`() =
        runTest(mainRule.dispatcher) {
            val southernKey = ZoneKey("india", "southern-zone")
            val westernKey = ZoneKey("india", "western-zone")
            val store = FakeOfflineZoneStore(sampleCatalog())
            val vm = OfflineZonesViewModel(store, testDispatchers(mainRule.dispatcher))
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }

            store.setState(southernKey, ZoneDownloadState.Failed("Import southern-zone.pmtiles to update this map."))
            store.setState(westernKey, ZoneDownloadState.Partial(128L * 1024L * 1024L))
            advanceUntilIdle()

            assertEquals(0, vm.uiState.value.downloadedCount)
            assertEquals(128L * 1024L * 1024L, vm.uiState.value.totalUsedBytes)

            vm.deleteZone(southernKey)
            vm.deleteZone(westernKey)
            advanceUntilIdle()

            assertEquals(listOf(southernKey, westernKey), store.deletedZones)
            assertEquals(0L, vm.uiState.value.totalUsedBytes)
            val indiaZones = vm.uiState.value.countries[0].zones
            assertTrue(indiaZones.first { it.key == southernKey }.state is ZoneDownloadState.NotDownloaded)
            assertTrue(indiaZones.first { it.key == westernKey }.state is ZoneDownloadState.NotDownloaded)

            collector.cancel()
        }
}
