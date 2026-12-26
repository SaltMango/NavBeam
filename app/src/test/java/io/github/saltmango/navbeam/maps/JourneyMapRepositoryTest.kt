package io.github.saltmango.navbeam.maps

import android.content.Intent
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.routing.PolylineCodec
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class JourneyMapRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryJourneyMapStore : JourneyMapStore {
        private val items = LinkedHashMap<String, JourneyMap>()

        override fun list(): List<JourneyMap> = items.values.sortedByDescending { it.startMs }
        override fun getBySid(sid: String): JourneyMap? = items[sid]
        override fun upsert(map: JourneyMap) {
            items[map.sid] = map
        }

        override fun updateMeta(
            sid: String,
            title: String,
            notes: String,
            style: JourneyMapStyle,
            routeColorArgb: Int,
        ): Int {
            val current = items[sid] ?: return 0
            items[sid] = current.copy(title = title, notes = notes, style = style, routeColorArgb = routeColorArgb)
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
    fun saveUpdateShareAndDelete_manageRecordsAndFilesSafely() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val mapsDir = tempFolder.newFolder("saved_maps")
        val exportDir = tempFolder.newFolder("shared_maps")
        val store = InMemoryJourneyMapStore()
        var renderCalls = 0
        var lastRenderedTitle: String? = null
        var lastSharedFile: File? = null
        var lastSharedMime: String? = null
        var lastSharedCaption: String? = null

        val repo = JourneyMapRepository(
            store = store,
            mapsDir = mapsDir,
            exportCacheDir = exportDir,
            renderPoster = { map, target, _ ->
                renderCalls++
                lastRenderedTitle = map.title
                target.writeBytes(byteArrayOf(1, 2, 3, 4))
                true
            },
            resolveLocationName = { lat, _ -> if (lat < 12.973) "Indiranagar" else "MG Road" },
            scope = this,
            dispatchers = testDispatchers(dispatcher),
            fileProviderAuthority = "io.github.saltmango.navbeam.fileprovider",
            gallerySaver = { file, name -> Result.success("Pictures/NavBeam/$name") },
            shareIntentBuilder = { file, mime, _, text, _ ->
                lastSharedFile = file
                lastSharedMime = mime
                lastSharedCaption = text
                Intent(Intent.ACTION_SEND)
            },
        )

        val poly = PolylineCodec.encode(listOf(GeoPoint(12.9716, 77.5946), GeoPoint(12.9756, 77.5946)))
        val recorded = JourneyMap(
            sid = "journey-12345678",
            title = "Morning Journey",
            startMs = 1_700_000_000_000L,
            endMs = 1_700_000_120_000L,
            distanceMeters = 1_500.0,
            durationSec = 120L,
            avgSpeedMps = 12.5,
            maxSpeedMps = 18.0,
            trackPolyline = poly,
            startLat = 12.9716,
            startLng = 77.5946,
            endLat = 12.9756,
            endLng = 77.5946,
            imageFileName = "journey-12345678.png",
            pointCount = 2,
        )

        var savedCallback: JourneyMap? = null
        repo.saveFromRecording(recorded, "Kilometres") { savedCallback = it }
        advanceUntilIdle()

        assertNotNull(savedCallback)
        assertEquals("Indiranagar", savedCallback!!.startLocationName)
        assertEquals("MG Road", savedCallback!!.endLocationName)
        assertEquals(1, renderCalls)
        assertTrue(repo.imageFile(savedCallback!!)!!.isFile)

        // Path traversal names must be rejected
        assertNull(repo.imageFile(recorded.copy(imageFileName = "../evil.png")))

        // Update metadata & re-render
        val updated = repo.updateAndRerender(
            sid = recorded.sid,
            title = "Sunrise Loop",
            notes = "Clear roads",
            style = JourneyMapStyle.LIGHT,
            routeColorArgb = 0xFF112233.toInt(),
            units = "Kilometres",
        )
        assertNotNull(updated)
        assertEquals("Sunrise Loop", updated!!.title)
        assertEquals("Sunrise Loop", lastRenderedTitle)
        assertEquals(2, renderCalls)

        // Share PNG image
        val shareImg = repo.createShareImageIntent(updated, "Kilometres")
        assertTrue(shareImg.isSuccess)
        assertEquals("image/png", lastSharedMime)
        assertTrue(lastSharedCaption!!.contains("Sunrise Loop"))

        // Export GPX and clean stale prior file
        val stale = File(exportDir, "old.gpx").apply { writeText("stale") }
        val shareGpx = repo.createShareGpxIntent(updated)
        assertTrue(shareGpx.isSuccess)
        assertFalse(stale.exists())
        assertEquals("application/gpx+xml", lastSharedMime)
        assertTrue(lastSharedFile!!.readText().contains("<gpx"))

        // Save to gallery
        val savedGallery = repo.saveToGallery(updated, "Kilometres")
        assertTrue(savedGallery.isSuccess)
        assertTrue(savedGallery.getOrThrow().startsWith("Pictures/NavBeam/"))

        // Delete removes store entry and disk PNG
        val pngFile = repo.imageFile(updated)!!
        assertTrue(pngFile.exists())
        repo.delete(updated)
        assertNull(repo.getBySid(updated.sid))
        assertFalse(pngFile.exists())
    }
}
