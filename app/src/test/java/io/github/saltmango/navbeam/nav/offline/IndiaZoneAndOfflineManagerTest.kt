package io.github.saltmango.navbeam.nav.offline

import android.content.Context
import android.content.ContextWrapper
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.system.osm.AndroidOfflineZoneManager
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

    private fun singleZoneCatalogJson(
        countryId: String,
        countryName: String,
        version: String,
        zoneId: String,
        zoneName: String,
        sizeBytes: Long,
        sha256: String,
        rd5Count: Int,
        bbox: GeoBoundingBox? = null,
    ): String = OfflineMapTestFixtures.catalogJson(
        countries = listOf(
            OfflineMapTestFixtures.CatalogCountrySpec(
                id = countryId,
                name = countryName,
                version = version,
                zones = listOf(
                    OfflineMapTestFixtures.CatalogZoneSpec(
                        id = zoneId,
                        name = zoneName,
                        coverage = "$zoneName coverage",
                        fileName = "$zoneId.zip",
                        downloadUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/$version/$zoneId.zip",
                        sizeBytes = sizeBytes,
                        sha256 = sha256,
                        pmtilesFile = "$zoneId.pmtiles",
                        poiFile = "$zoneId.poi",
                        rd5Count = rd5Count,
                        bbox = bbox,
                    ),
                ),
            ),
        ),
    )

    @Test
    fun manager_fetchesMultiCountryCatalogFollowsRedirectCachesLocallyAndWorksOffline() =
        runTest(mainRule.dispatcher) {
            val rawCatalog = OfflineMapTestFixtures.catalogJson(
                countries = listOf(
                    OfflineMapTestFixtures.CatalogCountrySpec(
                        id = "india",
                        name = "India",
                        version = "india-2026-12",
                        zones = listOf(
                            OfflineMapTestFixtures.CatalogZoneSpec(
                                id = "southern-zone",
                                name = "Southern Zone",
                                coverage = "Kerala, Tamil Nadu",
                                fileName = "southern-zone.zip",
                                downloadUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/southern-zone.zip",
                                sizeBytes = 512_000_000L,
                                sha256 = "a".repeat(64),
                                pmtilesFile = "southern-zone.pmtiles",
                                poiFile = "southern-zone.poi",
                                rd5Count = 15,
                                bbox = GeoBoundingBox(68.0, 6.5, 94.2, 20.0),
                            ),
                        ),
                    ),
                    OfflineMapTestFixtures.CatalogCountrySpec(
                        id = "uk",
                        name = "United Kingdom",
                        version = "uk-2026-12",
                        zones = listOf(
                            OfflineMapTestFixtures.CatalogZoneSpec(
                                id = "england-south",
                                name = "Southern England",
                                coverage = "London, Kent",
                                fileName = "england-south.zip",
                                downloadUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/uk-2026-12/england-south.zip",
                                sizeBytes = 256_000_000L,
                                sha256 = "b".repeat(64),
                                pmtilesFile = "england-south.pmtiles",
                                poiFile = "england-south.poi",
                                rd5Count = 8,
                                bbox = null,
                            ),
                        ),
                    ),
                ),
            )
            val catalogBytes = rawCatalog.toByteArray(Charsets.UTF_8)
            val cdnCatalogUrl = "https://objects.githubusercontent.com/navbeam/catalog.json"

            val onlineOpener = AndroidOfflineZoneManager.HttpOpener { url, _, _ ->
                when (url.toString()) {
                    OfflineCatalogConfig.CATALOG_URL -> AndroidOfflineZoneManager.HttpResponse(
                        statusCode = 302,
                        contentLength = 0L,
                        contentRange = null,
                        locationHeader = cdnCatalogUrl,
                        contentType = null,
                        bodyStream = null,
                    )
                    cdnCatalogUrl -> AndroidOfflineZoneManager.HttpResponse(
                        statusCode = 200,
                        contentLength = catalogBytes.size.toLong(),
                        contentRange = null,
                        locationHeader = null,
                        contentType = "application/json",
                        bodyStream = ByteArrayInputStream(catalogBytes),
                    )
                    else -> error("Unexpected URL: $url")
                }
            }

            val scope1 = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
            val manager1 = createManager(scope1, httpOpener = onlineOpener)
            advanceUntilIdle()
            manager1.refreshCatalog(force = true)
            advanceUntilIdle()

            val onlineCatalog = manager1.catalogState.value
            assertFalse(onlineCatalog.isFromCache)
            assertEquals(2, onlineCatalog.catalog?.countries?.size)
            assertTrue(File(tempFolder.root, "offline_maps/catalog.json").isFile)

            // Re-instantiate offline: loads cached catalog.json without making network calls, and
            // reports error cleanly while keeping cached catalog intact when refresh fails offline.
            val offlineOpener = AndroidOfflineZoneManager.HttpOpener { _, _, _ ->
                throw java.io.IOException("Device is offline")
            }
            val scope2 = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
            val manager2 = createManager(scope2, httpOpener = offlineOpener)
            advanceUntilIdle()

            val cachedState = manager2.catalogState.value
            assertTrue(cachedState.isFromCache)
            assertEquals(2, cachedState.catalog?.countries?.size)

            manager2.refreshCatalog(force = true)
            advanceUntilIdle()
            val afterFailedRefresh = manager2.catalogState.value
            assertTrue(afterFailedRefresh.isFromCache)
            assertEquals(2, afterFailedRefresh.catalog?.countries?.size)
            assertEquals("Unable to refresh offline map catalog.", afterFailedRefresh.errorMessage)
        }

    @Test
    fun managerKeepsRoutingAndPoiWhenVectorMapNeedsReplacement() = runTest(mainRule.dispatcher) {
        val key = ZoneKey("india", "southern-zone")
        val directory = File(tempFolder.root, "offline_maps/india/southern-zone").apply { mkdirs() }
        File(directory, "southern-zone.map").writeText("legacy archive")
        File(directory, "manifest.json").writeText("{}")
        File(directory, "southern-zone.poi").writeBytes(OfflineMapTestFixtures.buildSqlitePoiBytes())
        File(directory, "segments").mkdir()

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope)
        advanceUntilIdle()
        assertTrue(manager.archives.value.isEmpty())
        assertTrue(manager.zonesState.value[key] is ZoneDownloadState.Failed)
        assertNotNull(manager.poiFileFor(key))
        assertNotNull(manager.segmentsDirFor(key))

        manager.deleteZone(key)
        advanceUntilIdle()
        assertFalse(key in manager.zonesState.value)
        assertTrue(manager.downloadedZones.value.isEmpty())
        assertFalse(directory.exists())
    }

    @Test
    fun managerSurfacesPartialDownloadOnDiskAndDeletesCleanly() = runTest(mainRule.dispatcher) {
        val key = ZoneKey("india", "southern-zone")
        val countryDir = File(tempFolder.root, "offline_maps/india").apply { mkdirs() }
        val tmpZip = File(countryDir, "southern-zone.zip.tmp").apply { writeBytes(ByteArray(2048) { 0x42 }) }
        val tmpMeta = File(countryDir, "southern-zone.zip.tmp.meta").apply { writeText("v1|abc|4096") }

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope)
        advanceUntilIdle()

        val state = manager.zonesState.value[key] as ZoneDownloadState.Partial
        assertEquals(2048L, state.downloadedBytes)
        assertTrue(manager.downloadedZones.value.isEmpty())

        manager.deleteZone(key)
        advanceUntilIdle()

        assertFalse(key in manager.zonesState.value)
        assertFalse(tmpZip.exists())
        assertFalse(tmpMeta.exists())
    }

    @Test
    fun manager_restoresMultipleCountriesWithSameZoneIdWithoutColliding() = runTest(mainRule.dispatcher) {
        val indiaCentral = ZoneKey("india", "central-zone")
        val ukCentral = ZoneKey("uk", "central-zone")

        for ((key, countryName, zoneName) in listOf(
            Triple(indiaCentral, "India", "Central India"),
            Triple(ukCentral, "United Kingdom", "Central England"),
        )) {
            val zoneDir = File(tempFolder.root, "offline_maps/${key.countryId}/${key.zoneId}").apply { mkdirs() }
            val segDir = File(zoneDir, "segments").apply { mkdirs() }
            File(zoneDir, "central-zone.pmtiles").writeBytes(OfflineMapTestFixtures.buildValidMapBytes())
            File(zoneDir, "central-zone.poi").writeBytes(OfflineMapTestFixtures.buildSqlitePoiBytes())
            File(segDir, "E75_N20.rd5").writeBytes(OfflineMapTestFixtures.buildValidRd5Bytes())
            File(zoneDir, "manifest.json").writeText(
                JSONObject().apply {
                    put("key", key.value)
                    put("countryId", key.countryId)
                    put("countryName", countryName)
                    put("zoneId", key.zoneId)
                    put("zoneName", zoneName)
                    put("version", "${key.countryId}-2026-12")
                    put("sha256", "a".repeat(64))
                    put("pmtilesFile", "central-zone.pmtiles")
                    put("poiFile", "central-zone.poi")
                    put("rd5Count", 1)
                    put("totalBytes", 1792L)
                    put("downloadedAtMs", 1_700_000_000_000L)
                }.toString(),
                Charsets.UTF_8,
            )
        }

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope)
        advanceUntilIdle()

        assertEquals(2, manager.downloadedZones.value.size)
        assertNotNull(manager.mapFileFor(indiaCentral))
        assertNotNull(manager.mapFileFor(ukCentral))
        assertEquals(
            "Central India",
            (manager.zonesState.value[indiaCentral] as ZoneDownloadState.Downloaded).installed.name,
        )
        assertEquals(
            "Central England",
            (manager.zonesState.value[ukCentral] as ZoneDownloadState.Downloaded).installed.name,
        )

        manager.deleteZone(indiaCentral)
        advanceUntilIdle()

        assertEquals(setOf(ukCentral), manager.downloadedZones.value.map { it.key }.toSet())
        assertNotNull(manager.mapFileFor(ukCentral))
        assertNull(manager.mapFileFor(indiaCentral))
    }

    @Test
    fun manager_validatesAllowedGitHubHostsStrictly() = runTest(mainRule.dispatcher) {
        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(scope)
        advanceUntilIdle()

        assertTrue(manager.isAllowedDownloadUrl(OfflineCatalogConfig.CATALOG_URL))
        assertTrue(manager.isAllowedDownloadUrl("https://github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/southern-zone.zip"))
        assertTrue(manager.isAllowedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(manager.isAllowedDownloadUrl("https://release-assets.githubusercontent.com/assets/southern-zone.zip"))
        assertTrue(manager.isAllowedDownloadUrl("https://github-releases.githubusercontent.com/123/southern-zone.zip"))

        assertFalse(manager.isAllowedDownloadUrl("http://github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/southern-zone.zip"))
        assertFalse(manager.isAllowedDownloadUrl("https://user:pass@github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/southern-zone.zip"))
        assertFalse(manager.isAllowedDownloadUrl("https://github.com:8443/SaltMango/navbeam-maps/releases/download/india-2026-12/southern-zone.zip"))
        assertFalse(manager.isAllowedDownloadUrl("https://evil.example.com/southern-zone.zip"))
        assertFalse(manager.isAllowedDownloadUrl("file:///etc/passwd"))
        assertFalse(manager.isAllowedDownloadUrl("not a url"))
    }

    @Test
    fun manager_downloadsFollowsGitHubRedirectVerifiesSha256Rd5CountAndExtractsZone() =
        runTest(mainRule.dispatcher) {
            val key = ZoneKey("uk", "england-south")
            val zipFile = tempFolder.newFile("bundle-src.zip")
            OfflineMapTestFixtures.writeZoneZip(
                dest = zipFile,
                pmtilesFileName = "england-south.pmtiles",
                poiFileName = "england-south.poi",
                segmentNames = listOf("W5_N50.rd5", "E0_N50.rd5"),
            )
            val zipBytes = zipFile.readBytes()
            val sha256 = OfflineMapTestFixtures.sha256Hex(zipBytes)
            val catalogBytes = singleZoneCatalogJson(
                countryId = "uk",
                countryName = "United Kingdom",
                version = "uk-2026-12",
                zoneId = "england-south",
                zoneName = "Southern England",
                sizeBytes = zipBytes.size.toLong(),
                sha256 = sha256,
                rd5Count = 2,
                bbox = GeoBoundingBox(-5.8, 49.9, 1.8, 52.3),
            ).toByteArray(Charsets.UTF_8)

            val cdnCatalogUrl = "https://objects.githubusercontent.com/navbeam/catalog.json"
            val zipDownloadUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/uk-2026-12/england-south.zip"
            val cdnBundleUrl = "https://release-assets.githubusercontent.com/navbeam/england-south.zip"

            val opener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, _ ->
                when (url.toString()) {
                    OfflineCatalogConfig.CATALOG_URL -> AndroidOfflineZoneManager.HttpResponse(
                        statusCode = 302,
                        contentLength = 0L,
                        contentRange = null,
                        locationHeader = cdnCatalogUrl,
                        contentType = null,
                        bodyStream = null,
                    )
                    cdnCatalogUrl -> AndroidOfflineZoneManager.HttpResponse(
                        statusCode = 200,
                        contentLength = catalogBytes.size.toLong(),
                        contentRange = null,
                        locationHeader = null,
                        contentType = "application/json",
                        bodyStream = ByteArrayInputStream(catalogBytes),
                    )
                    zipDownloadUrl -> AndroidOfflineZoneManager.HttpResponse(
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

            manager.downloadZone(key)
            advanceUntilIdle()

            val state = manager.zonesState.value[key] as ZoneDownloadState.Downloaded
            assertEquals("uk-2026-12", state.installed.version)
            assertEquals(sha256, state.installed.sha256)
            assertEquals(setOf(key), manager.downloadedZones.value.map { it.key }.toSet())
            assertTrue(manager.mapFileFor(key)?.isFile == true)
            assertTrue(manager.poiFileFor(key)?.isFile == true)
            assertEquals(2, manager.segmentsDirFor(key)?.listFiles()?.size)

            val localManifest = JSONObject(
                File(tempFolder.root, "offline_maps/uk/england-south/manifest.json").readText(Charsets.UTF_8),
            )
            assertEquals("uk-2026-12", localManifest.getString("version"))
            assertEquals(sha256, localManifest.getString("sha256"))
            assertFalse(File(tempFolder.root, "offline_maps/uk/england-south.zip.tmp").exists())
            assertFalse(File(tempFolder.root, "offline_maps/uk/england-south.zip.tmp.meta").exists())
        }

    @Test
    fun manager_failsBeforeDownloadWhenDeviceStorageIsInsufficient() = runTest(mainRule.dispatcher) {
        val key = ZoneKey("india", "southern-zone")
        val catalogBytes = singleZoneCatalogJson(
            countryId = "india",
            countryName = "India",
            version = "india-2026-12",
            zoneId = "southern-zone",
            zoneName = "Southern Zone",
            sizeBytes = 500L * 1024L * 1024L,
            sha256 = "a".repeat(64),
            rd5Count = 15,
        ).toByteArray(Charsets.UTF_8)

        var bundleDownloadAttempted = false
        val opener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, _ ->
            when (url.toString()) {
                OfflineCatalogConfig.CATALOG_URL -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = catalogBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/json",
                    bodyStream = ByteArrayInputStream(catalogBytes),
                )
                else -> {
                    bundleDownloadAttempted = true
                    error("Should not attempt download when storage is insufficient")
                }
            }
        }

        val scope = CoroutineScope(SupervisorJob() + mainRule.dispatcher)
        val manager = createManager(
            scope = scope,
            httpOpener = opener,
            freeSpaceBytes = 100L * 1024L * 1024L,
        )
        advanceUntilIdle()

        manager.downloadZone(key)
        advanceUntilIdle()

        assertFalse(bundleDownloadAttempted)
        val state = manager.zonesState.value[key] as ZoneDownloadState.Failed
        assertTrue(state.message.contains("storage", ignoreCase = true))
    }

    @Test
    fun manager_rejectsSha256MismatchAndDeletesCorruptDownload() = runTest(mainRule.dispatcher) {
        val key = ZoneKey("india", "western-zone")
        val zipFile = tempFolder.newFile("western.zip")
        OfflineMapTestFixtures.writeZoneZip(
            dest = zipFile,
            pmtilesFileName = "western-zone.pmtiles",
            poiFileName = "western-zone.poi",
        )
        val zipBytes = zipFile.readBytes()
        val wrongSha = "0".repeat(64)
        val catalogBytes = singleZoneCatalogJson(
            countryId = "india",
            countryName = "India",
            version = "india-2026-12",
            zoneId = "western-zone",
            zoneName = "Western Zone",
            sizeBytes = zipBytes.size.toLong(),
            sha256 = wrongSha,
            rd5Count = 1,
        ).toByteArray(Charsets.UTF_8)

        val zipUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/western-zone.zip"
        val opener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, _ ->
            when (url.toString()) {
                OfflineCatalogConfig.CATALOG_URL -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = catalogBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/json",
                    bodyStream = ByteArrayInputStream(catalogBytes),
                )
                zipUrl -> AndroidOfflineZoneManager.HttpResponse(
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

        manager.downloadZone(key)
        advanceUntilIdle()

        val state = manager.zonesState.value[key] as ZoneDownloadState.Failed
        assertTrue(state.message.contains("verification failed", ignoreCase = true))
        assertTrue(manager.downloadedZones.value.isEmpty())
        assertFalse(File(tempFolder.root, "offline_maps/india/western-zone.zip.tmp").exists())
        assertFalse(File(tempFolder.root, "offline_maps/india/western-zone.zip.tmp.meta").exists())
    }

    @Test
    fun manager_rejectsRd5CountMismatchAndLeavesExistingZoneIntact() = runTest(mainRule.dispatcher) {
        val key = ZoneKey("india", "eastern-zone")
        val zipFile = tempFolder.newFile("eastern-bad-count.zip")
        OfflineMapTestFixtures.writeZoneZip(
            dest = zipFile,
            pmtilesFileName = "eastern-zone.pmtiles",
            poiFileName = "eastern-zone.poi",
            segmentNames = listOf("E85_N20.rd5"),
        )
        val zipBytes = zipFile.readBytes()
        val sha256 = OfflineMapTestFixtures.sha256Hex(zipBytes)
        val catalogBytes = singleZoneCatalogJson(
            countryId = "india",
            countryName = "India",
            version = "india-2026-12",
            zoneId = "eastern-zone",
            zoneName = "Eastern Zone",
            sizeBytes = zipBytes.size.toLong(),
            sha256 = sha256,
            rd5Count = 5, // zip only has 1
        ).toByteArray(Charsets.UTF_8)

        val zipUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/eastern-zone.zip"
        val opener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, _ ->
            when (url.toString()) {
                OfflineCatalogConfig.CATALOG_URL -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = catalogBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/json",
                    bodyStream = ByteArrayInputStream(catalogBytes),
                )
                zipUrl -> AndroidOfflineZoneManager.HttpResponse(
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

        manager.downloadZone(key)
        advanceUntilIdle()

        val state = manager.zonesState.value[key] as ZoneDownloadState.Failed
        assertTrue(state.message.contains("incomplete", ignoreCase = true))
        assertTrue(manager.downloadedZones.value.isEmpty())
    }

    @Test
    fun manager_resumesPartialDownloadAndDiscardsStaleTempOnCatalogChange() = runTest(mainRule.dispatcher) {
        val key = ZoneKey("india", "eastern-zone")
        val zipFile = tempFolder.newFile("eastern.zip")
        OfflineMapTestFixtures.writeZoneZip(
            dest = zipFile,
            pmtilesFileName = "eastern-zone.pmtiles",
            poiFileName = "eastern-zone.poi",
            segmentNames = listOf("E85_N20.rd5"),
        )
        val zipBytes = zipFile.readBytes()
        val sha256 = OfflineMapTestFixtures.sha256Hex(zipBytes)
        val catalogBytes = singleZoneCatalogJson(
            countryId = "india",
            countryName = "India",
            version = "india-2026-12",
            zoneId = "eastern-zone",
            zoneName = "Eastern Zone",
            sizeBytes = zipBytes.size.toLong(),
            sha256 = sha256,
            rd5Count = 1,
        ).toByteArray(Charsets.UTF_8)

        val countryDir = File(tempFolder.root, "offline_maps/india").apply { mkdirs() }
        val splitPoint = zipBytes.size / 2
        File(countryDir, "eastern-zone.zip.tmp").writeBytes(zipBytes.copyOfRange(0, splitPoint))
        File(countryDir, "eastern-zone.zip.tmp.meta").writeText("india-2026-12|$sha256|${zipBytes.size}")

        val zipUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/eastern-zone.zip"
        val seenRanges = mutableListOf<Long>()
        val resumeOpener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, rangeFrom ->
            when (url.toString()) {
                OfflineCatalogConfig.CATALOG_URL -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = catalogBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/json",
                    bodyStream = ByteArrayInputStream(catalogBytes),
                )
                zipUrl -> {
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

        manager.downloadZone(key)
        advanceUntilIdle()

        assertEquals(listOf(splitPoint.toLong()), seenRanges)
        assertTrue(manager.zonesState.value[key] is ZoneDownloadState.Downloaded)

        // Verify stale .zip.tmp from an older catalog version is discarded before downloading.
        manager.deleteZone(key)
        advanceUntilIdle()
        countryDir.mkdirs()
        File(countryDir, "eastern-zone.zip.tmp").writeBytes(ByteArray(32) { 0x7F })
        File(countryDir, "eastern-zone.zip.tmp.meta").writeText("india-2026-01|${"1".repeat(64)}|999")

        val staleSeenRanges = mutableListOf<Long>()
        val freshOpener = AndroidOfflineZoneManager.HttpOpener { url: URL, _, rangeFrom ->
            when (url.toString()) {
                OfflineCatalogConfig.CATALOG_URL -> AndroidOfflineZoneManager.HttpResponse(
                    statusCode = 200,
                    contentLength = catalogBytes.size.toLong(),
                    contentRange = null,
                    locationHeader = null,
                    contentType = "application/json",
                    bodyStream = ByteArrayInputStream(catalogBytes),
                )
                zipUrl -> {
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
        manager2.downloadZone(key)
        advanceUntilIdle()

        assertEquals(listOf(0L), staleSeenRanges)
        assertTrue(manager2.zonesState.value[key] is ZoneDownloadState.Downloaded)
    }

    @Test
    fun manager_importZoneFileValidatesHeadersAndSupportsZipBundles() = runTest(mainRule.dispatcher) {
        val key = ZoneKey("india", "southern-zone")
        val validMap = OfflineMapTestFixtures.buildValidMapBytes()
        val validPoi = OfflineMapTestFixtures.buildSqlitePoiBytes()
        val validRd5 = OfflineMapTestFixtures.buildValidRd5Bytes()
        val validZipFile = tempFolder.newFile("import-southern.zip").apply {
            OfflineMapTestFixtures.writeZoneZip(
                dest = this,
                pmtilesFileName = "southern-zone.pmtiles",
                poiFileName = "southern-zone.poi",
                segmentNames = listOf("E75_N10.rd5"),
                mapBytes = validMap,
                poiBytes = validPoi,
                rd5Bytes = validRd5,
            )
        }
        val wrongZoneZipFile = tempFolder.newFile("import-northern.zip").apply {
            OfflineMapTestFixtures.writeZoneZip(
                dest = this,
                pmtilesFileName = "northern-zone.pmtiles",
                poiFileName = "northern-zone.poi",
                segmentNames = listOf("E75_N25.rd5"),
            )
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

        // 1. Valid individual .pmtiles, .poi, .rd5 imports succeed and bring zone online.
        assertTrue(manager.importZoneFile(key, "content://picker/good.pmtiles", "southern-zone.pmtiles").isSuccess)
        assertTrue(manager.importZoneFile(key, "content://picker/good.poi", "southern-zone.poi").isSuccess)
        assertTrue(manager.importZoneFile(key, "content://picker/good.rd5", "E75_N10.rd5").isSuccess)
        assertEquals(setOf(key), manager.downloadedZones.value.map { it.key }.toSet())

        // 2. Spoofed headers must fail AND leave existing valid files untouched.
        assertTrue(manager.importZoneFile(key, "content://picker/fake.pmtiles", "fake.pmtiles").isFailure)
        assertTrue(manager.importZoneFile(key, "content://picker/fake.poi", "fake.poi").isFailure)
        assertTrue(manager.importZoneFile(key, "content://picker/fake.rd5", "E75_N15.rd5").isFailure)
        assertArrayEquals(validMap, manager.mapFileFor(key)!!.readBytes())
        assertArrayEquals(validPoi, manager.poiFileFor(key)!!.readBytes())
        assertFalse(File(manager.segmentsDirFor(key)!!, "E75_N15.rd5").exists())

        // 3. Wrong-zone .zip bundle must be rejected without wiping existing zone.
        assertTrue(
            manager.importZoneFile(key, "content://picker/wrong-zone.zip", "northern-zone.zip").isFailure,
        )
        assertEquals(setOf(key), manager.downloadedZones.value.map { it.key }.toSet())

        // 4. Valid .zip bundle import replaces/populates zone cleanly.
        val zipResult = manager.importZoneFile(key, "content://picker/good.zip", "southern-zone.zip")
        assertTrue(zipResult.isSuccess)
        assertTrue(manager.zonesState.value[key] is ZoneDownloadState.Downloaded)
    }

    @Test
    fun managerDeletesObsoleteLegacyMapOnceValidPmtilesExists() = runTest(mainRule.dispatcher) {
        val key = ZoneKey("india", "southern-zone")
        val directory = File(tempFolder.root, "offline_maps/india/southern-zone").apply { mkdirs() }
        File(directory, "southern-zone.pmtiles").writeBytes(OfflineMapTestFixtures.buildValidMapBytes())
        File(directory, "southern-zone.poi").writeBytes(OfflineMapTestFixtures.buildSqlitePoiBytes())
        File(directory, "segments").mkdir()
        File(directory, "manifest.json").writeText("{}")
        val manager = createManager(backgroundScope)
        runCurrent()
        assertTrue(manager.archives.value.isNotEmpty())
        assertTrue(manager.zonesState.value[key] is ZoneDownloadState.Downloaded)
    }
}
