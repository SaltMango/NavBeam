package io.github.saltmango.navbeam.viewmodel

import android.content.Intent
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.maps.JourneyMap
import io.github.saltmango.navbeam.maps.JourneyMapRepository
import io.github.saltmango.navbeam.maps.JourneyMapStore
import io.github.saltmango.navbeam.maps.JourneyMapStyle
import io.github.saltmango.navbeam.nav.routing.PolylineCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SavedMapsViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeStore(initial: List<JourneyMap> = emptyList()) : JourneyMapStore {
        private val items = LinkedHashMap<String, JourneyMap>().apply {
            initial.forEach { put(it.sid, it) }
        }
        override fun list(): List<JourneyMap> = items.values.sortedByDescending { it.startMs }
        override fun getBySid(sid: String): JourneyMap? = items[sid]
        override fun upsert(map: JourneyMap) { items[map.sid] = map }
        override fun updateMeta(sid: String, title: String, notes: String, style: JourneyMapStyle, routeColorArgb: Int): Int {
            val cur = items[sid] ?: return 0
            items[sid] = cur.copy(title = title, notes = notes, style = style, routeColorArgb = routeColorArgb)
            return 1
        }
        override fun deleteBySid(sid: String): Int = if (items.remove(sid) != null) 1 else 0
    }

    private fun testDispatchers(d: kotlinx.coroutines.CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: kotlinx.coroutines.CoroutineDispatcher = d
        override val io: kotlinx.coroutines.CoroutineDispatcher = d
        override val default: kotlinx.coroutines.CoroutineDispatcher = d
        override val location: kotlinx.coroutines.CoroutineDispatcher = d
        override val rendering: kotlinx.coroutines.CoroutineDispatcher = d
        override val encoder: kotlinx.coroutines.CoroutineDispatcher = d
        override val networking: kotlinx.coroutines.CoroutineDispatcher = d
    }

    @Test
    fun savedMapsViewModel_supportsSelectRestyleShareAndDelete() = runTest {
        val sample = JourneyMap(
            sid = "sid-1",
            title = "Evening Ride",
            startMs = 1_700_000_000_000L,
            endMs = 1_700_000_600_000L,
            distanceMeters = 5_000.0,
            durationSec = 600L,
            avgSpeedMps = 8.33,
            maxSpeedMps = 14.0,
            trackPolyline = PolylineCodec.encode(listOf(GeoPoint(12.97, 77.59), GeoPoint(12.98, 77.60))),
            imageFileName = "sid-1.png",
            style = JourneyMapStyle.DARK,
            pointCount = 2,
        )
        val store = FakeStore(listOf(sample))
        val repo = JourneyMapRepository(
            store = store,
            mapsDir = tempFolder.newFolder("maps"),
            exportCacheDir = tempFolder.newFolder("exports"),
            renderPoster = { _, file, _ -> file.writeBytes(byteArrayOf(1, 2, 3)); true },
            resolveLocationName = { _, _ -> null },
            scope = this,
            dispatchers = testDispatchers(testDispatcher),
            fileProviderAuthority = "io.github.saltmango.navbeam.fileprovider",
            gallerySaver = { _, name -> Result.success("Pictures/NavBeam/$name") },
            shareIntentBuilder = { _, _, _, _, _ -> Intent(Intent.ACTION_SEND) },
        )

        val vm = SavedMapsViewModel(
            repo = repo,
            unitsProvider = { "Kilometres" },
            dispatchers = testDispatchers(testDispatcher),
        )
        val events = mutableListOf<SavedMapsEvent>()
        val collectJob = launch { vm.events.collect { events.add(it) } }
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.maps.size)
        vm.selectMap("sid-1")
        assertEquals("sid-1", vm.uiState.value.selectedMap?.sid)

        vm.setMapStyle(sample, JourneyMapStyle.LIGHT)
        advanceUntilIdle()
        assertEquals(JourneyMapStyle.LIGHT, vm.uiState.value.selectedMap?.style)
        assertTrue(events.any { it is SavedMapsEvent.ShowToast && it.message == "Map updated" })

        vm.shareMapImage(vm.uiState.value.selectedMap!!)
        advanceUntilIdle()
        assertTrue(events.any { it is SavedMapsEvent.LaunchIntent })

        vm.shareGpx(vm.uiState.value.selectedMap!!)
        advanceUntilIdle()
        assertEquals(2, events.count { it is SavedMapsEvent.LaunchIntent })

        vm.saveToGallery(vm.uiState.value.selectedMap!!)
        advanceUntilIdle()
        assertTrue(events.any { it is SavedMapsEvent.ShowToast && it.message.startsWith("Saved to Pictures/NavBeam/") })

        vm.deleteMap(vm.uiState.value.selectedMap!!)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.maps.isEmpty())
        assertNull(vm.uiState.value.selectedMap)

        collectJob.cancel()
    }
}
