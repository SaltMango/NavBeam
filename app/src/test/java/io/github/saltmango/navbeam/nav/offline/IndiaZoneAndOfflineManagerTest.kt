package io.github.saltmango.navbeam.nav.offline

import io.github.saltmango.navbeam.system.osm.AndroidOfflineZoneManager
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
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
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL

@OptIn(ExperimentalCoroutinesApi::class)
class IndiaZoneAndOfflineManagerTest {

    class MainDispatcherRule : TestWatcher() {
        val dispatcher: TestDispatcher = StandardTestDispatcher()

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

    private class TestFileContext(root: File) : ContextWrapper(null) {
        private val rootFilesDir = root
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

    private val validPoiTables = setOf("metadata", "poi_categories", "poi_category_map", "poi_data")

    private fun manifestJson(
        zone: IndiaZone,
        sizeBytes: Long,
        sha256: String,
    ): String = JSONObject().apply {
        put("version", "india-2026-12")
        put(
            "zones",
            JSONArray().apply {
                put(
                    JSONObject().apply {
                        put("id", zone.id)
                        put("fileName", zone.bundleFileName)
                        put("sizeBytes", sizeBytes)
                        put("sha256", sha256)
                    },
                )
            },
        )
    }.toString()

    private fun createManager(
        scope: CoroutineScope,
        httpOpener: AndroidOfflineZoneManager.HttpOpener = AndroidOfflineZoneManager.HttpOpener { _, _, _ ->
            error("Unexpected network call in offline unit test")
        },
        uriStreamOpener: (Context, String) -> java.io.InputStream? = { _, _ -> null },
        freeSpaceBytes: Long = 10L * 1024L * 1024L * 1024L,
    ): AndroidOfflineZoneManager = AndroidOfflineZoneManager(
        context = TestFileContext(tempFolder.root),
        scope = scope,
        dispatchers = testDispatchers(mainRule.dispatcher),
        timeSource = fixedTimeSource,
        freeSpaceProvider = { freeSpaceBytes },
        httpOpener = httpOpener,
        poiTableInspector = { validPoiTables },
        uriStreamOpener = uriStreamOpener,
    )

    @Test
    fun indiaZone_urlsAndSegmentsAreValidAndUnique() {
        val ids = IndiaZone.entries.map { it.id }.toSet()
        assertEquals(6, ids.size)
        assertEquals(
            "https://github.com/SaltMango/navbeam-maps/releases/latest/download/manifest.json",
            IndiaZone.manifestUrl,
        )

        for (zone in IndiaZone.entries) {
            assertEquals(zone, IndiaZone.fromId(zone.id.uppercase()))
            assertTrue(zone.rd5Segments.isNotEmpty())
            assertTrue(zone.rd5Segments.all { Regex("^E\\d+_N\\d+\\.rd5$").matches(it) })
            assertEquals("${zone.id}.zip", zone.bundleFileName)
            assertEquals(
                "https://github.com/SaltMango/navbeam-maps/releases/latest/download/${zone.id}.zip",
                zone.bundleDownloadUrl,
            )
        }
        assertNull(IndiaZone.fromId("unknown-zone"))
    }

    @Test
    fun managerKeepsLegacyRoutingAndPoiWhenVectorMapNeedsReplacement() = runTest(mainRule.dispatcher) {
        val zone = IndiaZone.SOUTHERN
        val directory = File(tempFolder.root, "offline_maps/${zone.id}").apply { mkdirs() }
        File(directory, "${zone.id}.map").writeText("legacy archive")
        File(directory, "manifest.json").writeText("{}")
        File(directory, zone.poiFileName).writeBytes(OfflineMapTestFixtures.buildSqlitePoiBytes())
        File(directory, "segments").mkdir()
        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope)
        advanceUntilIdle()
        assertTrue(manager.archives.value.isEmpty())
        assertTrue(manager.zonesState.value[zone] is ZoneDownloadState.Failed)
        assertNotNull(manager.poiFileFor(zone))
        assertNotNull(manager.segmentsDirFor(zone))

        manager.deleteZone(zone)
        advanceUntilIdle()
        assertEquals(ZoneDownloadState.NotDownloaded, manager.zonesState.value[zone])
        assertFalse(zone in manager.downloadedZones.value)
        assertFalse(directory.exists())
    }

    @Test
    fun managerSurfacesPartialDownloadOnDiskAndDeletesCleanly() = runTest(mainRule.dispatcher) {
        val zone = IndiaZone.SOUTHERN
        val offlineRoot = File(tempFolder.root, "offline_maps").apply { mkdirs() }
        val tmpZip = File(offlineRoot, "${zone.id}.zip.tmp").apply { writeBytes(ByteArray(2048) { 0x42 }) }
        val tmpMeta = File(offlineRoot, "${zone.id}.zip.tmp.meta").apply { writeText("v1|abc|4096") }

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope)
        advanceUntilIdle()

        val state = manager.zonesState.value[zone] as ZoneDownloadState.Partial
        assertEquals(2048L, state.downloadedBytes)
        assertFalse(zone in manager.downloadedZones.value)

        manager.deleteZone(zone)
        advanceUntilIdle()

        assertEquals(ZoneDownloadState.NotDownloaded, manager.zonesState.value[zone])
        assertFalse(tmpZip.exists())
        assertFalse(tmpMeta.exists())
    }

    @Test
    fun managerDeletesObsoleteLegacyMapOnceValidPmtilesExists() = runTest(mainRule.dispatcher) {
        val zone = IndiaZone.SOUTHERN
        val directory = File(tempFolder.root, "offline_maps/${zone.id}").apply { mkdirs() }
        val legacyMap = File(directory, "${zone.id}.map").apply { writeText("legacy archive") }
        File(directory, zone.mapFileName).writeBytes(OfflineMapTestFixtures.buildValidMapBytes())
        File(directory, zone.poiFileName).writeBytes(OfflineMapTestFixtures.buildSqlitePoiBytes())
        File(directory, "segments").mkdir()
        File(directory, "manifest.json").writeText("{}")
        val manager = createManager(backgroundScope)
        runCurrent()
        assertFalse(legacyMap.exists())
        assertTrue(manager.archives.value.isNotEmpty())
        assertTrue(manager.zonesState.value[zone] is ZoneDownloadState.Downloaded)
    }

    @Test
    fun manager_restoresValidZoneFromDiskAndDeletesCleanly() = runTest(mainRule.dispatcher) {
        val zoneDir = File(tempFolder.root, "offline_maps/${IndiaZone.SOUTHERN.id}").apply { mkdirs() }
        val segDir = File(zoneDir, "segments").apply { mkdirs() }
        File(zoneDir, IndiaZone.SOUTHERN.mapFileName).writeBytes(OfflineMapTestFixtures.buildValidMapBytes())
        File(zoneDir, IndiaZone.SOUTHERN.poiFileName).writeBytes(OfflineMapTestFixtures.buildSqlitePoiBytes())
        File(segDir, IndiaZone.SOUTHERN.rd5Segments.first()).writeBytes(OfflineMapTestFixtures.buildValidRd5Bytes())
        File(zoneDir, "manifest.json").writeText(
            JSONObject().apply {
                put("zoneId", IndiaZone.SOUTHERN.id)
                put("totalBytes", 1792L)
                put("downloadedAtMs", 1_700_000_000_000L)
            }.toString(),
            Charsets.UTF_8,
        )

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope)
        advanceUntilIdle()

        assertEquals(setOf(IndiaZone.SOUTHERN), manager.downloadedZones.value)
        val state = manager.zonesState.value[IndiaZone.SOUTHERN] as ZoneDownloadState.Downloaded
        assertTrue(state.totalBytes > 0L)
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
    fun manager_validatesAllowedGitHubHostsStrictly() = runTest(mainRule.dispatcher) {
        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope)
        advanceUntilIdle()

        assertTrue(manager.isAllowedDownloadUrl(IndiaZone.manifestUrl))
        assertTrue(manager.isAllowedDownloadUrl(IndiaZone.SOUTHERN.bundleDownloadUrl))
        assertTrue(manager.isAllowedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(manager.isAllowedDownloadUrl("https://release-assets.githubusercontent.com/assets/southern-zone.zip"))
        assertTrue(manager.isAllowedDownloadUrl("https://github-releases.githubusercontent.com/123/southern-zone.zip"))

        assertFalse(manager.isAllowedDownloadUrl("http://github.com/SaltMango/navbeam-maps/releases/latest/download/southern-zone.zip"))
        assertFalse(manager.isAllowedDownloadUrl("https://user:pass@github.com/SaltMango/navbeam-maps/releases/latest/download/southern-zone.zip"))
        assertFalse(manager.isAllowedDownloadUrl("https://github.com:8443/SaltMango/navbeam-maps/releases/latest/download/southern-zone.zip"))
        assertFalse(manager.isAllowedDownloadUrl("https://ftp-stud.hs-esslingen.de/maps/file.map"))
        assertFalse(manager.isAllowedDownloadUrl("https://download.mapsforge.org/maps/v5/asia/india.map"))
        assertFalse(manager.isAllowedDownloadUrl("https://brouter.de/brouter/segments4/E75_N10.rd5"))
        assertFalse(manager.isAllowedDownloadUrl("https://evil.example.com/southern-zone.zip"))
        assertFalse(manager.isAllowedDownloadUrl("file:///etc/passwd"))
        assertFalse(manager.isAllowedDownloadUrl("not a url"))
    }

    @Test
    fun manager_downloadsFollowsGitHubRedirectVerifiesSha256AndExtractsZone() = runTest(mainRule.dispatcher) {
        val zone = IndiaZone.SOUTHERN
        val zipFile = tempFolder.newFile("bundle-src.zip")
        OfflineMapTestFixtures.writeZoneZip(
            dest = zipFile,
            zone = zone,
            segmentNames = listOf(zone.rd5Segments.first(), zone.rd5Segments[1]),
        )
        val zipBytes = zipFile.readBytes()
        val sha256 = OfflineMapTestFixtures.sha256Hex(zipBytes)
        val manifestBytes = manifestJson(zone, zipBytes.size.toLong(), sha256)
            .toByteArray(Charsets.UTF_8)

        val cdnManifestUrl = "https://objects.githubusercontent.com/navbeam/manifest.json"
        val cdnBundleUrl = "https://release-assets.githubusercontent.com/navbeam/${zone.bundleFileName}"

        val opener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, _ ->
            when (url.toString()) {
                IndiaZone.manifestUrl -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 302,
                    contentLength = 0L,
                    contentRange = null,
                    locationHeader = cdnManifestUrl,
                    contentType = null,
                    bodyStream = null,
                )
                cdnManifestUrl -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = manifestBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/json",
                    bodyStream = ByteArrayInputStream(manifestBytes),
                )
                zone.bundleDownloadUrl -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 302,
                    contentLength = 0L,
                    contentRange = null,
                    locationHeader = cdnBundleUrl,
                    contentType = null,
                    bodyStream = null,
                )
                cdnBundleUrl -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = zipBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/zip",
                    bodyStream = ByteArrayInputStream(zipBytes),
                )
                else -> error("Unexpected URL: $url")
            }
        }

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope, httpOpener = opener)
        advanceUntilIdle()

        manager.downloadZone(zone)
        advanceUntilIdle()

        assertTrue(manager.zonesState.value[zone] is ZoneDownloadState.Downloaded)
        assertEquals(setOf(zone), manager.downloadedZones.value)
        assertTrue(manager.mapFileFor(zone)?.isFile == true)
        assertTrue(manager.poiFileFor(zone)?.isFile == true)
        assertEquals(2, manager.segmentsDirFor(zone)?.listFiles()?.size)

        val localManifest = JSONObject(
            File(tempFolder.root, "offline_maps/${zone.id}/manifest.json").readText(Charsets.UTF_8),
        )
        assertEquals("india-2026-12", localManifest.getString("releaseVersion"))
        assertEquals(sha256, localManifest.getString("bundleSha256"))
        assertFalse(File(tempFolder.root, "offline_maps/${zone.id}.zip.tmp").exists())
        assertFalse(File(tempFolder.root, "offline_maps/${zone.id}.zip.tmp.meta").exists())
    }

    @Test
    fun manager_rejectsSha256MismatchAndDeletesCorruptDownload() = runTest(mainRule.dispatcher) {
        val zone = IndiaZone.WESTERN
        val zipFile = tempFolder.newFile("western.zip")
        OfflineMapTestFixtures.writeZoneZip(dest = zipFile, zone = zone)
        val zipBytes = zipFile.readBytes()
        val wrongSha = "0".repeat(64)
        val manifestBytes = manifestJson(zone, zipBytes.size.toLong(), wrongSha)
            .toByteArray(Charsets.UTF_8)

        val opener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, _ ->
            when (url.toString()) {
                IndiaZone.manifestUrl -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = manifestBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/json",
                    bodyStream = ByteArrayInputStream(manifestBytes),
                )
                zone.bundleDownloadUrl -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = zipBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/zip",
                    bodyStream = ByteArrayInputStream(zipBytes),
                )
                else -> error("Unexpected URL: $url")
            }
        }

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope, httpOpener = opener)
        advanceUntilIdle()

        manager.downloadZone(zone)
        advanceUntilIdle()

        val state = manager.zonesState.value[zone] as ZoneDownloadState.Failed
        assertTrue(state.message.contains("SHA-256", ignoreCase = true))
        assertFalse(zone in manager.downloadedZones.value)
        assertFalse(File(tempFolder.root, "offline_maps/${zone.id}.zip.tmp").exists())
        assertFalse(File(tempFolder.root, "offline_maps/${zone.id}.zip.tmp.meta").exists())
    }

    @Test
    fun manager_resumesPartialDownloadAndDiscardsStaleTempOnManifestChange() = runTest(mainRule.dispatcher) {
        val zone = IndiaZone.EASTERN
        val zipFile = tempFolder.newFile("eastern.zip")
        OfflineMapTestFixtures.writeZoneZip(dest = zipFile, zone = zone)
        val zipBytes = zipFile.readBytes()
        val sha256 = OfflineMapTestFixtures.sha256Hex(zipBytes)
        val manifestBytes = manifestJson(zone, zipBytes.size.toLong(), sha256)
            .toByteArray(Charsets.UTF_8)

        val offlineRoot = File(tempFolder.root, "offline_maps").apply { mkdirs() }
        val splitPoint = zipBytes.size / 2
        File(offlineRoot, "${zone.id}.zip.tmp").writeBytes(zipBytes.copyOfRange(0, splitPoint))
        File(offlineRoot, "${zone.id}.zip.tmp.meta").writeText("india-2026-12|$sha256|${zipBytes.size}")

        val seenRanges = mutableListOf<Long>()
        val resumeOpener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, rangeFrom ->
            when (url.toString()) {
                IndiaZone.manifestUrl -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = manifestBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/json",
                    bodyStream = ByteArrayInputStream(manifestBytes),
                )
                zone.bundleDownloadUrl -> {
                    seenRanges += rangeFrom
                    val tail = zipBytes.copyOfRange(rangeFrom.toInt(), zipBytes.size)
                    AndroidOfflineZoneManager.HttpResponse(
                        statusCode = 206,
                        contentLength = tail.size.toLong(),
                        contentRange = "bytes $rangeFrom-${zipBytes.size - 1}/${zipBytes.size}",
                        locationHeader = null,
                        contentType = "application/zip",
                        bodyStream = ByteArrayInputStream(tail),
                    )
                }
                else -> error("Unexpected URL: $url")
            }
        }

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope, httpOpener = resumeOpener)
        advanceUntilIdle()

        manager.downloadZone(zone)
        advanceUntilIdle()

        assertEquals(listOf(splitPoint.toLong()), seenRanges)
        assertTrue(manager.zonesState.value[zone] is ZoneDownloadState.Downloaded)

        // Now verify stale .zip.tmp from an older manifest version is discarded before downloading.
        manager.deleteZone(zone)
        advanceUntilIdle()
        File(offlineRoot, "${zone.id}.zip.tmp").writeBytes(ByteArray(32) { 0x7F })
        File(offlineRoot, "${zone.id}.zip.tmp.meta").writeText("india-2026-01|${"1".repeat(64)}|999")

        val staleSeenRanges = mutableListOf<Long>()
        val freshOpener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, rangeFrom ->
            when (url.toString()) {
                IndiaZone.manifestUrl -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = manifestBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/json",
                    bodyStream = ByteArrayInputStream(manifestBytes),
                )
                zone.bundleDownloadUrl -> {
                    staleSeenRanges += rangeFrom
                    AndroidOfflineZoneManager.HttpResponse(
                        statusCode = 200,
                        contentLength = zipBytes.size.toLong(),
                        contentRange = null,
                        locationHeader = null,
                        contentType = "application/zip",
                        bodyStream = ByteArrayInputStream(zipBytes),
                    )
                }
                else -> error("Unexpected URL: $url")
            }
        }

        val manager2 = createManager(scope, httpOpener = freshOpener)
        advanceUntilIdle()
        manager2.downloadZone(zone)
        advanceUntilIdle()

        assertEquals(listOf(0L), staleSeenRanges)
        assertTrue(manager2.zonesState.value[zone] is ZoneDownloadState.Downloaded)
    }

    @Test
    fun manager_importZoneFileValidatesHeadersAndSupportsZipBundles() = runTest(mainRule.dispatcher) {
        val zone = IndiaZone.SOUTHERN
        val validMap = OfflineMapTestFixtures.buildValidMapBytes()
        val validPoi = OfflineMapTestFixtures.buildSqlitePoiBytes()
        val validRd5 = OfflineMapTestFixtures.buildValidRd5Bytes()
        val validZipFile = tempFolder.newFile("import-southern.zip").apply {
            OfflineMapTestFixtures.writeZoneZip(
                dest = this,
                zone = zone,
                segmentNames = listOf(zone.rd5Segments.first()),
                mapBytes = validMap,
                poiBytes = validPoi,
                rd5Bytes = validRd5,
            )
        }
        val wrongZoneZipFile = tempFolder.newFile("import-northern.zip").apply {
            OfflineMapTestFixtures.writeZoneZip(dest = this, zone = IndiaZone.NORTHERN)
        }

        val uriPayloads = mutableMapOf<String, ByteArray>(
            "content://picker/good.pmtiles" to validMap,
            "content://picker/good.poi" to validPoi,
            "content://picker/good.rd5" to validRd5,
            "content://picker/good.zip" to validZipFile.readBytes(),
            "content://picker/wrong-zone.zip" to wrongZoneZipFile.readBytes(),
            "content://picker/fake.pmtiles" to "fake text claiming to be a map".toByteArray(),
            "content://picker/fake.poi" to ByteArray(256) { 0x10 },
            "content://picker/fake.rd5" to ByteArray(256) { 0x00 },
        )

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(
            scope = scope,
            uriStreamOpener = { _, uri -> uriPayloads[uri]?.let(::ByteArrayInputStream) },
        )
        advanceUntilIdle()

        // 1. Valid individual .map, .poi, .rd5 imports succeed and bring zone online.
        assertTrue(manager.importZoneFile(zone, "content://picker/good.pmtiles", "${zone.id}.pmtiles").isSuccess)
        assertTrue(manager.importZoneFile(zone, "content://picker/good.poi", "${zone.id}.poi").isSuccess)
        assertTrue(
            manager.importZoneFile(zone, "content://picker/good.rd5", zone.rd5Segments.first()).isSuccess,
        )
        assertEquals(setOf(zone), manager.downloadedZones.value)

        // 2. Spoofed headers must fail AND leave existing valid files untouched.
        assertTrue(manager.importZoneFile(zone, "content://picker/fake.pmtiles", "fake.pmtiles").isFailure)
        assertTrue(manager.importZoneFile(zone, "content://picker/fake.poi", "fake.poi").isFailure)
        assertTrue(
            manager.importZoneFile(zone, "content://picker/fake.rd5", zone.rd5Segments[1]).isFailure,
        )
        assertArrayEquals(validMap, manager.mapFileFor(zone)!!.readBytes())
        assertArrayEquals(validPoi, manager.poiFileFor(zone)!!.readBytes())
        assertFalse(File(manager.segmentsDirFor(zone)!!, zone.rd5Segments[1]).exists())

        // 3. Segment belonging to another zone must be rejected.
        assertTrue(manager.importZoneFile(zone, "content://picker/good.rd5", "E65_N25.rd5").isFailure)

        // 4. Wrong-zone .zip bundle must be rejected without wiping existing zone.
        assertTrue(
            manager.importZoneFile(zone, "content://picker/wrong-zone.zip", "northern-zone.zip").isFailure,
        )
        assertEquals(setOf(zone), manager.downloadedZones.value)

        // 5. Valid .zip bundle import replaces/populates zone cleanly.
        val zipResult = manager.importZoneFile(zone, "content://picker/good.zip", zone.bundleFileName)
        assertTrue(zipResult.isSuccess)
        assertTrue(manager.zonesState.value[zone] is ZoneDownloadState.Downloaded)
    }
}
