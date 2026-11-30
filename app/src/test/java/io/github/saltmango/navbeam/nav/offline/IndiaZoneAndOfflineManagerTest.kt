package io.github.saltmango.navbeam.nav.offline

import android.content.Context
import android.content.ContextWrapper
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class IndiaZoneAndOfflineManagerTest {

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

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class TestFileContext(private val rootFilesDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootFilesDir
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

    private val fixedTimeSource = object : TimeSource {
        override fun wallTimeMs(): Long = 1_700_000_000_000L
        override fun monotonicNanos(): Long = 1_000L
    }

    @Test
    fun indiaZone_urlsAndSegmentsAreValidAndUnique() {
        val ids = IndiaZone.entries.map { it.id }.toSet()
        assertEquals(6, ids.size)

        for (zone in IndiaZone.entries) {
            assertEquals(zone, IndiaZone.fromId(zone.id.uppercase()))
            assertTrue(zone.rd5Segments.isNotEmpty())
            assertTrue(zone.rd5Segments.all { Regex("^E\\d+_N\\d+\\.rd5$").matches(it) })
            assertTrue(zone.mapDownloadUrls.all { it.startsWith("https://") && it.endsWith(zone.mapFileName) })
            assertTrue(zone.poiDownloadUrls.all { it.startsWith("https://") && it.endsWith(zone.poiFileName) })
            assertTrue(zone.rd5DownloadUrl(zone.rd5Segments.first()).startsWith("https://brouter.de/"))
        }
        assertNull(IndiaZone.fromId("unknown-zone"))
    }

    @Test
    fun manager_restoresValidZoneFromDiskAndDeletesCleanly() = runTest(mainRule.dispatcher) {
        val zoneDir = File(tempFolder.root, "offline_maps/${IndiaZone.SOUTHERN.id}").apply { mkdirs() }
        val segDir = File(zoneDir, "segments").apply { mkdirs() }
        File(zoneDir, IndiaZone.SOUTHERN.mapFileName).writeBytes(ByteArray(1024) { 1 })
        File(zoneDir, IndiaZone.SOUTHERN.poiFileName).writeBytes(ByteArray(512) { 2 })
        File(segDir, IndiaZone.SOUTHERN.rd5Segments.first()).writeBytes(ByteArray(256) { 3 })
        File(zoneDir, "manifest.json").writeText(
            JSONObject().apply {
                put("zoneId", IndiaZone.SOUTHERN.id)
                put("totalBytes", 1792L)
                put("downloadedAtMs", 1_700_000_000_000L)
            }.toString(),
            Charsets.UTF_8,
        )

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = AndroidOfflineZoneManager(
            context = TestFileContext(tempFolder.root),
            scope = scope,
            dispatchers = testDispatchers(mainRule.dispatcher),
            timeSource = fixedTimeSource,
            freeSpaceProvider = { 10L * 1024L * 1024L * 1024L },
        )
        advanceUntilIdle()

        assertEquals(setOf(IndiaZone.SOUTHERN), manager.downloadedZones.value)
        val state = manager.zonesState.value[IndiaZone.SOUTHERN] as ZoneDownloadState.Downloaded
        assertEquals(1792L, state.totalBytes)
        assertNotNull(manager.mapFileFor(IndiaZone.SOUTHERN))
        assertNotNull(manager.poiFileFor(IndiaZone.SOUTHERN))
        assertNotNull(manager.segmentsDirFor(IndiaZone.SOUTHERN))
        assertNull(manager.mapFileFor(IndiaZone.NORTHERN))

        manager.deleteZone(IndiaZone.SOUTHERN)
        advanceUntilIdle()

        assertTrue(manager.downloadedZones.value.isEmpty())
        assertTrue(manager.zonesState.value[IndiaZone.SOUTHERN] is ZoneDownloadState.NotDownloaded)
        assertFalse(zoneDir.exists())
    }

    @Test
    fun manager_validatesAllowedMirrorHostsStrictly() = runTest(mainRule.dispatcher) {
        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = AndroidOfflineZoneManager(
            context = TestFileContext(tempFolder.root),
            scope = scope,
            dispatchers = testDispatchers(mainRule.dispatcher),
            timeSource = fixedTimeSource,
            freeSpaceProvider = { 10L * 1024L * 1024L * 1024L },
        )
        advanceUntilIdle()

        assertTrue(manager.isAllowedDownloadUrl(IndiaZone.SOUTHERN.mapDownloadUrls.first()))
        assertTrue(manager.isAllowedDownloadUrl(IndiaZone.SOUTHERN.mapDownloadUrls.last()))
        assertTrue(manager.isAllowedDownloadUrl(IndiaZone.SOUTHERN.rd5DownloadUrl("E75_N10.rd5")))

        assertFalse(manager.isAllowedDownloadUrl("http://ftp-stud.hs-esslingen.de/maps/file.map"))
        assertFalse(manager.isAllowedDownloadUrl("https://evil.example.com/southern-zone.map"))
        assertFalse(manager.isAllowedDownloadUrl("file:///etc/passwd"))
        assertFalse(manager.isAllowedDownloadUrl("not a url"))
    }
}
