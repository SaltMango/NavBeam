package io.github.saltmango.navbeam.viewmodel

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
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

    private class FakeOfflineZoneStore : OfflineZoneStore {
        private val _zonesState = MutableStateFlow(
            IndiaZone.entries.associateWith<IndiaZone, ZoneDownloadState> { ZoneDownloadState.NotDownloaded }
        )
        override val zonesState: StateFlow<Map<IndiaZone, ZoneDownloadState>> = _zonesState.asStateFlow()

        private val _downloadedZones = MutableStateFlow<Set<IndiaZone>>(emptySet())
        override val downloadedZones: StateFlow<Set<IndiaZone>> = _downloadedZones.asStateFlow()

        var importResult: Result<String> = Result.success("Imported southern-zone.pmtiles into Southern Zone.")
        val startedDownloads = mutableListOf<IndiaZone>()
        val cancelledDownloads = mutableListOf<IndiaZone>()
        val deletedZones = mutableListOf<IndiaZone>()

        override fun downloadZone(zone: IndiaZone) {
            startedDownloads.add(zone)
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(zone, ZoneDownloadState.Downloading(50L, 100L, "Vector map (1/17)"))
            }
        }

        fun completeDownload(zone: IndiaZone, totalBytes: Long = 450_000_000L) {
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(zone, ZoneDownloadState.Downloaded(totalBytes, 1_700_000_000_000L))
            }
            _downloadedZones.value = _downloadedZones.value + zone
        }

        fun setState(zone: IndiaZone, state: ZoneDownloadState) {
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(zone, state)
            }
        }

        override fun cancelDownload(zone: IndiaZone) {
            cancelledDownloads.add(zone)
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(zone, ZoneDownloadState.NotDownloaded)
            }
        }

        override fun deleteZone(zone: IndiaZone) {
            deletedZones.add(zone)
            _zonesState.value = _zonesState.value.toMutableMap().apply {
                put(zone, ZoneDownloadState.NotDownloaded)
            }
            _downloadedZones.value = _downloadedZones.value - zone
        }

        override suspend fun importZoneFile(zone: IndiaZone, uriString: String, displayName: String?): Result<String> =
            importResult

        override fun mapFileFor(zone: IndiaZone): File? = null
        override fun poiFileFor(zone: IndiaZone): File? = null
        override fun segmentsDirFor(zone: IndiaZone): File? = null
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
    fun `exposes all 6 zones and tracks download, highlight, cancel, and delete`() =
        runTest(mainRule.dispatcher) {
            val store = FakeOfflineZoneStore()
            val vm = OfflineZonesViewModel(store, testDispatchers(mainRule.dispatcher))
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }

            advanceUntilIdle()
            assertEquals(IndiaZone.entries.size, vm.uiState.value.zones.size)
            assertEquals(0, vm.uiState.value.downloadedCount)

            vm.setHighlightedZone("southern-zone")
            advanceUntilIdle()
            val southernItem = vm.uiState.value.zones.first { it.zone == IndiaZone.SOUTHERN }
            assertTrue(southernItem.isHighlighted)

            vm.downloadZone(IndiaZone.SOUTHERN)
            advanceUntilIdle()
            assertEquals(listOf(IndiaZone.SOUTHERN), store.startedDownloads)
            assertTrue(
                vm.uiState.value.zones.first { it.zone == IndiaZone.SOUTHERN }.state is ZoneDownloadState.Downloading
            )

            vm.cancelDownload(IndiaZone.SOUTHERN)
            advanceUntilIdle()
            assertEquals(listOf(IndiaZone.SOUTHERN), store.cancelledDownloads)

            store.completeDownload(IndiaZone.WESTERN, 512L * 1024L * 1024L)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.downloadedCount)
            assertEquals(512L * 1024L * 1024L, vm.uiState.value.totalUsedBytes)

            vm.deleteZone(IndiaZone.WESTERN)
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.downloadedCount)
            assertFalse(vm.uiState.value.zones.first { it.zone == IndiaZone.WESTERN }.state is ZoneDownloadState.Downloaded)

            collector.cancel()
        }

    @Test
    fun `importZoneFile surfaces success and failure messages and clears cleanly`() =
        runTest(mainRule.dispatcher) {
            val store = FakeOfflineZoneStore()
            val vm = OfflineZonesViewModel(store, testDispatchers(mainRule.dispatcher))
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }

            vm.importZoneFile(IndiaZone.SOUTHERN, "content://downloads/southern-zone.pmtiles", "southern-zone.pmtiles")
            advanceUntilIdle()
            assertEquals("Imported southern-zone.pmtiles into Southern Zone.", vm.uiState.value.statusMessage)

            vm.clearStatusMessage()
            advanceUntilIdle()
            assertNull(vm.uiState.value.statusMessage)

            store.importResult = Result.failure(IllegalArgumentException("Unsupported file."))
            vm.importZoneFile(IndiaZone.SOUTHERN, "content://downloads/bad.txt", "bad.txt")
            advanceUntilIdle()
            assertEquals("Unsupported file.", vm.uiState.value.statusMessage)

            collector.cancel()
        }

    @Test
    fun `partial and failed zones expose usage and can be deleted`() =
        runTest(mainRule.dispatcher) {
            val store = FakeOfflineZoneStore()
            val vm = OfflineZonesViewModel(store, testDispatchers(mainRule.dispatcher))
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }

            store.setState(IndiaZone.SOUTHERN, ZoneDownloadState.Failed("Import southern-zone.pmtiles to update this map."))
            store.setState(IndiaZone.NORTHERN, ZoneDownloadState.Partial(128L * 1024L * 1024L))
            advanceUntilIdle()

            assertEquals(0, vm.uiState.value.downloadedCount)
            assertEquals(128L * 1024L * 1024L, vm.uiState.value.totalUsedBytes)

            vm.deleteZone(IndiaZone.SOUTHERN)
            vm.deleteZone(IndiaZone.NORTHERN)
            advanceUntilIdle()

            assertEquals(listOf(IndiaZone.SOUTHERN, IndiaZone.NORTHERN), store.deletedZones)
            assertEquals(0L, vm.uiState.value.totalUsedBytes)
            assertTrue(vm.uiState.value.zones.first { it.zone == IndiaZone.SOUTHERN }.state is ZoneDownloadState.NotDownloaded)
            assertTrue(vm.uiState.value.zones.first { it.zone == IndiaZone.NORTHERN }.state is ZoneDownloadState.NotDownloaded)

            collector.cancel()
        }
}
