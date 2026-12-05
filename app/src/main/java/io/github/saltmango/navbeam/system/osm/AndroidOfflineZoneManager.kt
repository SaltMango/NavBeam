package io.github.saltmango.navbeam.system.osm

import android.content.Context
import android.os.StatFs
import androidx.core.net.toUri
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.nav.offline.GeoBoundingBox
import io.github.saltmango.navbeam.nav.offline.InstalledZone
import io.github.saltmango.navbeam.nav.offline.OfflineCatalog
import io.github.saltmango.navbeam.nav.offline.OfflineCatalogConfig
import io.github.saltmango.navbeam.nav.offline.OfflineCatalogState
import io.github.saltmango.navbeam.nav.offline.OfflineZone
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
import io.github.saltmango.navbeam.nav.offline.ZoneKey
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * File-backed manager for dynamic GitHub-hosted offline map packs
 * (`filesDir/offline_maps/<countryId>/<zoneId>/`).
 *
 * Fetches and caches `catalog.json` from `SaltMango/navbeam-maps` GitHub Releases (following
 * 302 redirects to CDN), downloads zone `.zip` bundles with HTTP `Range` resumption, checks
 * available device storage, verifies SHA-256 digests, and safely extracts `.pmtiles`, `.poi`,
 * and `.rd5` routing segment files. Also retains manual file import as a fallback.
 */
class AndroidOfflineZoneManager private constructor(
    context: Context,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val timeSource: TimeSource,
    private val freeSpaceProvider: (File) -> Long,
    private val httpOpener: HttpOpener,
    private val poiTableInspector: (File) -> Set<String>?,
    private val uriStreamOpener: (Context, String) -> InputStream?,
    @Suppress("UNUSED_PARAMETER") internalMarker: Unit,
) : OfflineZoneStore {

    constructor(
        context: Context,
        scope: CoroutineScope,
        dispatchers: AppDispatchers = AppDispatchers,
        timeSource: TimeSource = AndroidTimeSource,
        appVersion: String = "1.0",
        freeSpaceProvider: (File) -> Long = { dir -> StatFs(dir.absolutePath).availableBytes },
    ) : this(
        context = context,
        scope = scope,
        dispatchers = dispatchers,
        timeSource = timeSource,
        freeSpaceProvider = freeSpaceProvider,
        httpOpener = defaultHttpOpener(appVersion),
        poiTableInspector = OfflineMapValidator::defaultAndroidSqliteTables,
        uriStreamOpener = { ctx, rawUri -> ctx.contentResolver.openInputStream(rawUri.toUri()) },
        internalMarker = Unit,
    )

    internal constructor(
        context: Context,
        scope: CoroutineScope,
        dispatchers: AppDispatchers = AppDispatchers,
        timeSource: TimeSource = AndroidTimeSource,
        freeSpaceProvider: (File) -> Long = { dir -> StatFs(dir.absolutePath).availableBytes },
        httpOpener: HttpOpener = defaultHttpOpener("1.0"),
        poiTableInspector: (File) -> Set<String>? = OfflineMapValidator::defaultAndroidSqliteTables,
        uriStreamOpener: (Context, String) -> InputStream? = { ctx, rawUri ->
            ctx.contentResolver.openInputStream(rawUri.toUri())
        },
    ) : this(
        context = context,
        scope = scope,
        dispatchers = dispatchers,
        timeSource = timeSource,
        freeSpaceProvider = freeSpaceProvider,
        httpOpener = httpOpener,
        poiTableInspector = poiTableInspector,
        uriStreamOpener = uriStreamOpener,
        internalMarker = Unit,
    )

    internal data class HttpResponse(
        val statusCode: Int,
        val contentLength: Long,
        val contentRange: String?,
        val locationHeader: String?,
        val contentType: String?,
        val bodyStream: InputStream?,
        val closeAction: () -> Unit = {},
    ) : AutoCloseable {
        override fun close() {
            runCatching { bodyStream?.close() }
            runCatching { closeAction() }
        }
    }

    internal fun interface HttpOpener {
        fun open(url: URL, method: String, rangeFrom: Long): HttpResponse
    }

    private val appContext = context.applicationContext ?: context
    private val rootDir = File(appContext.filesDir, "offline_maps")
    private val catalogCacheFile = File(rootDir, CATALOG_CACHE_FILE_NAME)
    private val activeJobs = ConcurrentHashMap<ZoneKey, Job>()
    private val catalogRefreshMutex = Mutex()
    private val diskStateLock = Any()

    private val _catalogState = MutableStateFlow(OfflineCatalogState())
    override val catalogState: StateFlow<OfflineCatalogState> = _catalogState.asStateFlow()

    private val _zonesState = MutableStateFlow<Map<ZoneKey, ZoneDownloadState>>(emptyMap())
    override val zonesState: StateFlow<Map<ZoneKey, ZoneDownloadState>> = _zonesState.asStateFlow()

    private val _downloadedZones = MutableStateFlow<Set<InstalledZone>>(emptySet())
    override val downloadedZones: StateFlow<Set<InstalledZone>> = _downloadedZones.asStateFlow()

    private val _archives = MutableStateFlow<List<File>>(emptyList())
    val archives: StateFlow<List<File>> = _archives.asStateFlow()

    init {
        scope.launch(dispatchers.io) {
            loadCachedCatalogFromDisk()
            refreshFromDisk()
        }
    }

    override fun refreshCatalog(force: Boolean) {
        scope.launch(dispatchers.io) {
            fetchAndCacheCatalog(force)
        }
    }

    private suspend fun fetchAndCacheCatalog(force: Boolean): OfflineCatalog? = catalogRefreshMutex.withLock {
        val existing = _catalogState.value
        if (!force && existing.catalog != null && !existing.isFromCache) {
            return existing.catalog
        }
        _catalogState.update { it.copy(isLoading = true, errorMessage = null) }
        return try {
            val rawJson = fetchUtf8Text(OfflineCatalogConfig.CATALOG_URL, MAX_CATALOG_BYTES)
            val parsed = OfflineMapValidator.parseCatalog(rawJson)
            writeCatalogCache(rawJson)
            _catalogState.value = OfflineCatalogState(
                catalog = parsed,
                isLoading = false,
                isFromCache = false,
                errorMessage = null,
            )
            refreshFromDisk()
            parsed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Failed fetching offline map catalog: ${e.message}")
            _catalogState.update { current ->
                current.copy(
                    isLoading = false,
                    errorMessage = "Unable to refresh offline map catalog.",
                )
            }
            _catalogState.value.catalog
        }
    }

    private fun loadCachedCatalogFromDisk() {
        if (!catalogCacheFile.isFile) return
        val cached = runCatching {
            OfflineMapValidator.parseCatalog(catalogCacheFile.readText(Charsets.UTF_8))
        }.onFailure { err ->
            AppLog.w(TAG, "Ignoring invalid cached catalog.json: ${err.message}")
            runCatching { catalogCacheFile.delete() }
        }.getOrNull() ?: return

        _catalogState.update { current ->
            if (current.catalog == null) {
                current.copy(catalog = cached, isFromCache = true)
            } else {
                current
            }
        }
    }

    private fun writeCatalogCache(rawJson: String) {
        rootDir.mkdirs()
        val tmp = File(rootDir, "$CATALOG_CACHE_FILE_NAME.tmp")
        tmp.writeText(rawJson, Charsets.UTF_8)
        if (!tmp.renameTo(catalogCacheFile)) {
            catalogCacheFile.writeText(rawJson, Charsets.UTF_8)
            tmp.delete()
        }
    }

    internal fun refreshFromDisk() {
        synchronized(diskStateLock) {
            val catalogByKey = _catalogState.value.catalog
                ?.allZones()
                ?.associateBy { it.key }
                .orEmpty()

            val discoveredKeys = LinkedHashSet<ZoneKey>()
            discoveredKeys.addAll(catalogByKey.keys)
            discoveredKeys.addAll(scanDiskZoneKeys())

            val ready = LinkedHashSet<InstalledZone>()
            val diskStates = LinkedHashMap<ZoneKey, ZoneDownloadState>(discoveredKeys.size)
            val maps = mutableListOf<File>()

            for (key in discoveredKeys) {
                val catalogZone = catalogByKey[key]
                val manifest = readManifest(key)
                val pmtilesFileName = manifest?.optString("pmtilesFile", "")?.takeIf { it.isNotBlank() }
                    ?: catalogZone?.pmtilesFile
                    ?: "${key.zoneId}.pmtiles"
                val poiFileName = manifest?.optString("poiFile", "")?.takeIf { it.isNotBlank() }
                    ?: catalogZone?.poiFile
                    ?: "${key.zoneId}.poi"

                val dir = zoneDir(key)
                val mapFile = File(dir, pmtilesFileName)
                val poiFile = File(dir, poiFileName)

                var mapValid = false
                if (mapFile.isFile && mapFile.length() > 0L) {
                    try {
                        OfflineMapValidator.validateMapFile(mapFile)
                        maps.add(resolveVersionedArchive(key, mapFile))
                        mapValid = true
                    } catch (error: Exception) {
                        AppLog.w(TAG, "Cannot open offline map for ${key.value}", error)
                    }
                }

                val hasPoi = poiFile.isFile && poiFile.length() > 0L
                if (manifest != null && mapValid && hasPoi) {
                    val installed = buildInstalledZone(
                        key = key,
                        manifest = manifest,
                        catalogZone = catalogZone,
                        pmtilesFile = pmtilesFileName,
                        poiFile = poiFileName,
                        totalBytes = computeZoneBytes(key, pmtilesFileName, poiFileName),
                        fallbackModifiedMs = mapFile.lastModified(),
                    )
                    diskStates[key] = ZoneDownloadState.Downloaded(installed)
                    ready.add(installed)
                } else if (manifest != null && hasPoi) {
                    val installed = buildInstalledZone(
                        key = key,
                        manifest = manifest,
                        catalogZone = catalogZone,
                        pmtilesFile = pmtilesFileName,
                        poiFile = poiFileName,
                        totalBytes = computeZoneBytes(key, pmtilesFileName, poiFileName),
                        fallbackModifiedMs = poiFile.lastModified(),
                    )
                    ready.add(installed)
                    diskStates[key] = ZoneDownloadState.Failed(
                        "Map data needs an update. Saved search and routing are still available.",
                    )
                } else {
                    val partialBytes = computePartialBytes(key)
                    if (partialBytes > 0L) {
                        diskStates[key] = ZoneDownloadState.Partial(partialBytes)
                    } else if (catalogZone != null) {
                        diskStates[key] = ZoneDownloadState.NotDownloaded
                    }
                }
            }

            _zonesState.update { current ->
                val merged = LinkedHashMap<ZoneKey, ZoneDownloadState>(discoveredKeys.size)
                for (key in discoveredKeys) {
                    val active = activeJobs[key]?.isActive == true
                    if (active) {
                        merged[key] = current[key] ?: ZoneDownloadState.Downloading(0L, 0L, "Preparing…")
                    } else {
                        diskStates[key]?.let { merged[key] = it }
                    }
                }
                merged
            }
            _archives.value = maps
            _downloadedZones.value = ready
        }
    }

    private fun scanDiskZoneKeys(): Set<ZoneKey> {
        if (!rootDir.isDirectory) return emptySet()
        val found = LinkedHashSet<ZoneKey>()
        val countryDirs = rootDir.listFiles { f ->
            f.isDirectory && !f.name.startsWith('.')
        } ?: return emptySet()

        for (countryDir in countryDirs) {
            val countryId = countryDir.name
            val children = countryDir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    val name = child.name
                    when {
                        name.endsWith(".extract.tmp") -> {
                            found.add(ZoneKey(countryId, name.removeSuffix(".extract.tmp")))
                        }
                        name.endsWith(".previous") -> {
                            found.add(ZoneKey(countryId, name.removeSuffix(".previous")))
                        }
                        !name.startsWith('.') -> {
                            found.add(ZoneKey(countryId, name))
                        }
                    }
                } else if (child.isFile && child.name.endsWith(".zip.tmp")) {
                    val zoneId = child.name.removeSuffix(".zip.tmp")
                    if (zoneId.isNotEmpty()) {
                        found.add(ZoneKey(countryId, zoneId))
                    }
                }
            }
        }
        return found
    }

    override fun downloadZone(key: ZoneKey) {
        if (activeJobs[key]?.isActive == true) return
        lateinit var job: Job
        job = scope.launch(dispatchers.io) {
            val bundleTmp = bundleTempFile(key)
            val bundleMeta = bundleMetaFile(key)
            val stagingDir = stagingExtractDir(key)
            try {
                rootDir.mkdirs()
                countryDir(key).mkdirs()
                updateZoneState(key, ZoneDownloadState.Downloading(0L, 0L, "Checking catalog…"))

                val catalogZone = findCatalogZone(key)
                    ?: fetchAndCacheCatalog(force = true)?.findZone(key)
                    ?: throw CatalogZoneMissingException(key)

                // Discard partial resume data if a newer release version/digest was published.
                val expectedMeta = "${catalogZone.countryVersion}|${catalogZone.sha256}|${catalogZone.sizeBytes}"
                if (bundleTmp.exists()) {
                    val existingMeta = runCatching { bundleMeta.readText(Charsets.UTF_8) }.getOrNull()
                    if (existingMeta != expectedMeta || bundleTmp.length() > catalogZone.sizeBytes) {
                        bundleTmp.delete()
                        bundleMeta.delete()
                    }
                }
                val remainingDownloadBytes = (catalogZone.sizeBytes - bundleTmp.length()).coerceAtLeast(0L)
                // Require room for remaining download plus extraction headroom.
                ensureFreeSpace(remainingDownloadBytes + catalogZone.sizeBytes)

                bundleMeta.writeText(expectedMeta, Charsets.UTF_8)
                downloadResumable(
                    rawUrl = catalogZone.downloadUrl,
                    tmpFile = bundleTmp,
                    expectedBytes = catalogZone.sizeBytes,
                ) { downloadedBytes, totalBytes ->
                    updateZoneState(
                        key,
                        ZoneDownloadState.Downloading(
                            downloadedBytes = downloadedBytes,
                            totalBytes = totalBytes,
                            currentStep = "Downloading ${catalogZone.name}…",
                        ),
                    )
                }

                currentCoroutineContext().ensureActive()
                updateZoneState(
                    key,
                    ZoneDownloadState.Downloading(
                        downloadedBytes = catalogZone.sizeBytes,
                        totalBytes = catalogZone.sizeBytes,
                        currentStep = "Verifying download…",
                    ),
                )
                if (!OfflineMapValidator.verifySha256(bundleTmp, catalogZone.sha256)) {
                    bundleTmp.delete()
                    bundleMeta.delete()
                    throw ChecksumMismatchException(catalogZone.fileName)
                }

                currentCoroutineContext().ensureActive()
                ensureFreeSpace(catalogZone.sizeBytes)
                updateZoneState(
                    key,
                    ZoneDownloadState.Downloading(
                        downloadedBytes = catalogZone.sizeBytes,
                        totalBytes = catalogZone.sizeBytes,
                        currentStep = "Extracting ${catalogZone.name}…",
                    ),
                )

                val coroutineContext = currentCoroutineContext()
                OfflineMapValidator.extractAndValidateZoneZip(
                    zipFile = bundleTmp,
                    pmtilesFileName = catalogZone.pmtilesFile,
                    poiFileName = catalogZone.poiFile,
                    expectedRd5Count = catalogZone.rd5Count,
                    stagingDir = stagingDir,
                    sqliteTableInspector = poiTableInspector,
                    checkCancelled = { coroutineContext.ensureActive() },
                )

                synchronized(diskStateLock) {
                    replaceDirectoryFromStaging(stagingDir, zoneDir(key))
                    val installedBytes = computeZoneBytes(
                        key = key,
                        pmtilesFile = catalogZone.pmtilesFile,
                        poiFile = catalogZone.poiFile,
                    )
                    writeManifest(
                        key = key,
                        countryName = catalogZone.countryName,
                        zoneName = catalogZone.name,
                        coverage = catalogZone.coverage,
                        version = catalogZone.countryVersion,
                        sha256 = catalogZone.sha256,
                        pmtilesFile = catalogZone.pmtilesFile,
                        poiFile = catalogZone.poiFile,
                        rd5Count = catalogZone.rd5Count,
                        bbox = catalogZone.bbox,
                        totalBytes = installedBytes,
                    )
                }
                bundleTmp.delete()
                bundleMeta.delete()

                activeJobs.remove(key, job)
                refreshFromDisk()
                AppLog.i(TAG) { "Downloaded and verified offline zone ${key.value} (${catalogZone.countryVersion})" }
            } catch (_: CancellationException) {
                AppLog.i(TAG) { "Cancelled offline download for ${key.value}" }
                stagingDir.deleteRecursively()
                activeJobs.remove(key, job)
                refreshFromDisk()
            } catch (e: Exception) {
                AppLog.e(TAG, "Failed downloading offline zone ${key.value}", e)
                stagingDir.deleteRecursively()
                activeJobs.remove(key, job)
                updateZoneState(
                    key,
                    ZoneDownloadState.Failed(toUserFacingDownloadError(e)),
                )
            } finally {
                activeJobs.remove(key, job)
            }
        }
        activeJobs[key] = job
    }

    override fun cancelDownload(key: ZoneKey) {
        val job = activeJobs.remove(key)
        job?.cancel()
        scope.launch(dispatchers.io) {
            job?.join()
            refreshFromDisk()
        }
    }

    override fun deleteZone(key: ZoneKey) {
        val job = activeJobs.remove(key)
        scope.launch(dispatchers.io) {
            job?.cancelAndJoin()
            synchronized(diskStateLock) {
                runCatching {
                    zoneDir(key).deleteRecursively()
                    bundleTempFile(key).delete()
                    bundleMetaFile(key).delete()
                    stagingExtractDir(key).deleteRecursively()
                    backupDir(key).deleteRecursively()
                    val cDir = countryDir(key)
                    if (cDir.isDirectory && cDir.listFiles().isNullOrEmpty()) {
                        cDir.delete()
                    }
                }.onFailure { err ->
                    AppLog.w(TAG, "Failed deleting zone ${key.value}: ${err.message}")
                }
            }
            refreshFromDisk()
        }
    }

    override suspend fun importZoneFile(
        key: ZoneKey,
        uriString: String,
        displayName: String?,
    ): Result<String> = withContext(dispatchers.io) {
        runCatching {
            val parsedSegment = runCatching { uriString.toUri().lastPathSegment }.getOrNull()
            val rawName = (displayName ?: parsedSegment ?: uriString).substringAfterLast('/').trim()
            val lower = rawName.lowercase(Locale.US)
            rootDir.mkdirs()
            countryDir(key).mkdirs()

            val catalogZone = findCatalogZone(key)
            val existingManifest = readManifest(key)
            val pmtilesFileName = catalogZone?.pmtilesFile
                ?: existingManifest?.optString("pmtilesFile", "")?.takeIf { it.isNotBlank() }
                ?: "${key.zoneId}.pmtiles"
            val poiFileName = catalogZone?.poiFile
                ?: existingManifest?.optString("poiFile", "")?.takeIf { it.isNotBlank() }
                ?: "${key.zoneId}.poi"
            val zoneDisplayName = catalogZone?.name
                ?: existingManifest?.optString("zoneName", "")?.takeIf { it.isNotBlank() }
                ?: key.zoneId

            if (lower.endsWith(".zip")) {
                return@runCatching importZoneZipBundle(
                    key = key,
                    uriString = uriString,
                    catalogZone = catalogZone,
                    pmtilesFileName = pmtilesFileName,
                    poiFileName = poiFileName,
                    zoneDisplayName = zoneDisplayName,
                )
            }

            val dir = zoneDir(key).apply { mkdirs() }
            val segDir = File(dir, "segments").apply { mkdirs() }

            val (targetFile, ext) = when {
                lower.endsWith(".pmtiles") -> File(dir, pmtilesFileName) to "pmtiles"
                lower.endsWith(".poi") -> File(dir, poiFileName) to "poi"
                lower.endsWith(".rd5") -> {
                    val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    if (!OfflineMapValidator.isValidSegmentFileName(safeName)) {
                        throw IllegalArgumentException("Invalid routing segment filename: $safeName")
                    }
                    File(segDir, safeName) to "rd5"
                }
                else -> throw IllegalArgumentException(
                    "Unsupported file. Choose a .zip bundle or a .pmtiles, .poi, or .rd5 file.",
                )
            }

            OfflineMapValidator.ensureCanonicalWithin(dir, targetFile)

            val tmpFile = File.createTempFile(targetFile.name, ".tmp", targetFile.parentFile)
            try {
                copyUriToFile(uriString, tmpFile, OfflineMapValidator.MAX_BUNDLE_BYTES)
                OfflineMapValidator.validateFileForExtension(tmpFile, ext, poiTableInspector)

                synchronized(diskStateLock) {
                    if (!tmpFile.renameTo(targetFile)) {
                        throw IOException("Could not finalize ${targetFile.name}.")
                    }
                    val hasMap = File(dir, pmtilesFileName).let { it.isFile && it.length() > 0L }
                    val hasPoi = File(dir, poiFileName).let { it.isFile && it.length() > 0L }
                    if (hasMap && hasPoi) {
                        val rd5Count = segDir.listFiles()?.count { it.isFile && it.name.endsWith(".rd5", true) } ?: 0
                        writeManifest(
                            key = key,
                            countryName = catalogZone?.countryName
                                ?: existingManifest?.optString("countryName", "")?.takeIf { it.isNotBlank() }
                                ?: key.countryId,
                            zoneName = zoneDisplayName,
                            coverage = catalogZone?.coverage
                                ?: existingManifest?.optString("coverage", "").orEmpty(),
                            version = existingManifest?.optString("version", "").orEmpty(),
                            sha256 = existingManifest?.optString("sha256", "").orEmpty(),
                            pmtilesFile = pmtilesFileName,
                            poiFile = poiFileName,
                            rd5Count = rd5Count,
                            bbox = catalogZone?.bbox ?: existingManifest?.let(::parseManifestBbox),
                            totalBytes = computeZoneBytes(key, pmtilesFileName, poiFileName),
                        )
                    }
                }
            } finally {
                tmpFile.delete()
            }

            refreshFromDisk()
            "Imported ${targetFile.name} into $zoneDisplayName."
        }.also { result ->
            result.exceptionOrNull()?.let { err ->
                if (err is CancellationException) throw err
                AppLog.w(TAG, "Offline file import failed for ${key.value}: ${err.message}")
            }
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { err -> Result.failure(IOException(toUserFacingImportError(err))) },
        )
    }

    private suspend fun importZoneZipBundle(
        key: ZoneKey,
        uriString: String,
        catalogZone: OfflineZone?,
        pmtilesFileName: String,
        poiFileName: String,
        zoneDisplayName: String,
    ): String {
        val cDir = countryDir(key).apply { mkdirs() }
        val importZipTmp = File.createTempFile(key.zoneId, ".zip.tmp", cDir)
        val stagingDir = java.nio.file.Files.createTempDirectory(cDir.toPath(), "${key.zoneId}.extract.").toFile()
        try {
            copyUriToFile(uriString, importZipTmp, OfflineMapValidator.MAX_BUNDLE_BYTES)
            ensureFreeSpace(importZipTmp.length())

            val coroutineContext = currentCoroutineContext()
            val rd5Count = OfflineMapValidator.extractAndValidateZoneZip(
                zipFile = importZipTmp,
                pmtilesFileName = pmtilesFileName,
                poiFileName = poiFileName,
                expectedRd5Count = catalogZone?.rd5Count,
                stagingDir = stagingDir,
                sqliteTableInspector = poiTableInspector,
                checkCancelled = { coroutineContext.ensureActive() },
            )
            val bundleSha = OfflineMapValidator.sha256Hex(importZipTmp)
            val resolvedVersion = if (catalogZone != null && bundleSha == catalogZone.sha256) {
                catalogZone.countryVersion
            } else {
                ""
            }

            synchronized(diskStateLock) {
                replaceDirectoryFromStaging(stagingDir, zoneDir(key))
                writeManifest(
                    key = key,
                    countryName = catalogZone?.countryName ?: key.countryId,
                    zoneName = zoneDisplayName,
                    coverage = catalogZone?.coverage.orEmpty(),
                    version = resolvedVersion,
                    sha256 = bundleSha,
                    pmtilesFile = pmtilesFileName,
                    poiFile = poiFileName,
                    rd5Count = rd5Count,
                    bbox = catalogZone?.bbox,
                    totalBytes = computeZoneBytes(key, pmtilesFileName, poiFileName),
                )
            }
            refreshFromDisk()
            return "Imported $zoneDisplayName offline map."
        } finally {
            importZipTmp.delete()
            stagingDir.deleteRecursively()
        }
    }

    private suspend fun copyUriToFile(uriString: String, dest: File, maxBytes: Long) {
        uriStreamOpener(appContext, uriString)?.use { input ->
            FileOutputStream(dest, false).use { output ->
                val buf = ByteArray(32 * 1024)
                var copied = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n <= 0) break
                    copied += n
                    if (copied > maxBytes) {
                        throw IOException("Selected file exceeds maximum allowed size.")
                    }
                    output.write(buf, 0, n)
                }
                if (copied == 0L) throw IOException("Selected file is empty.")
                output.flush()
            }
        } ?: throw IOException("Could not open selected file.")
    }

    override fun mapFileFor(key: ZoneKey): File? {
        val installed = _downloadedZones.value.firstOrNull { it.key == key } ?: return null
        return File(zoneDir(key), installed.pmtilesFile).takeIf { it.isFile && it.length() > 0L }
    }

    override fun poiFileFor(key: ZoneKey): File? {
        val installed = _downloadedZones.value.firstOrNull { it.key == key } ?: return null
        return File(zoneDir(key), installed.poiFile).takeIf { it.isFile && it.length() > 0L }
    }

    override fun segmentsDirFor(key: ZoneKey): File? {
        if (_downloadedZones.value.none { it.key == key }) return null
        return File(zoneDir(key), "segments").takeIf { it.isDirectory }
    }

    private fun findCatalogZone(key: ZoneKey): OfflineZone? =
        _catalogState.value.catalog?.findZone(key)

    private fun updateZoneState(key: ZoneKey, state: ZoneDownloadState) {
        _zonesState.update { current ->
            current + (key to state)
        }
    }

    private fun countryDir(key: ZoneKey): File = File(rootDir, key.countryId)

    private fun zoneDir(key: ZoneKey): File = File(countryDir(key), key.zoneId)

    private fun resolveVersionedArchive(key: ZoneKey, mapFile: File): File {
        // PMTiles directories are cached by URL. A new inode needs a new URL.
        val prefix = "${key.countryId}-${key.zoneId}-"
        val versioned = runCatching {
            val attributes = java.nio.file.Files.readAttributes(mapFile.toPath(), "unix:ino,lastModifiedTime")
            val inodeKey = "${attributes.getValue("ino")}-${mapFile.lastModified()}"
            val version = File(mapFile.parentFile, "$prefix$inodeKey.pmtiles")
            if (!version.exists()) java.nio.file.Files.createLink(version.toPath(), mapFile.toPath())
            mapFile.parentFile?.listFiles()?.filter {
                it != version && it.name.startsWith(prefix) && it.extension == "pmtiles"
            }?.forEach { it.delete() }
            version
        }
        return versioned.getOrElse { err ->
            AppLog.w(TAG, "Falling back to direct PMTiles path for ${key.value}: ${err.message}")
            mapFile
        }
    }

    private fun bundleTempFile(key: ZoneKey): File = File(countryDir(key), "${key.zoneId}.zip.tmp")

    private fun bundleMetaFile(key: ZoneKey): File = File(countryDir(key), "${key.zoneId}.zip.tmp.meta")

    private fun stagingExtractDir(key: ZoneKey): File = File(countryDir(key), "${key.zoneId}.extract.tmp")

    private fun backupDir(key: ZoneKey): File = File(countryDir(key), "${key.zoneId}.previous")

    private fun manifestFile(key: ZoneKey): File = File(zoneDir(key), "manifest.json")

    private fun readManifest(key: ZoneKey): JSONObject? {
        val file = manifestFile(key)
        if (!file.isFile) return null
        return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun buildInstalledZone(
        key: ZoneKey,
        manifest: JSONObject,
        catalogZone: OfflineZone?,
        pmtilesFile: String,
        poiFile: String,
        totalBytes: Long,
        fallbackModifiedMs: Long,
    ): InstalledZone = InstalledZone(
        key = key,
        countryName = manifest.optString("countryName", "").takeIf { it.isNotBlank() }
            ?: catalogZone?.countryName
            ?: key.countryId,
        name = manifest.optString("zoneName", "").takeIf { it.isNotBlank() }
            ?: catalogZone?.name
            ?: key.zoneId,
        coverage = manifest.optString("coverage", "").takeIf { it.isNotBlank() }
            ?: catalogZone?.coverage.orEmpty(),
        version = manifest.optString("version", ""),
        sha256 = manifest.optString("sha256", ""),
        pmtilesFile = pmtilesFile,
        poiFile = poiFile,
        rd5Count = manifest.optInt("rd5Count", catalogZone?.rd5Count ?: 0),
        bbox = parseManifestBbox(manifest) ?: catalogZone?.bbox,
        totalBytes = totalBytes,
        downloadedAtMs = manifest.optLong("downloadedAtMs", fallbackModifiedMs),
    )

    private fun parseManifestBbox(manifest: JSONObject): GeoBoundingBox? {
        val arr = manifest.optJSONArray("bbox") ?: return null
        if (arr.length() != 4) return null
        val minLon = arr.optDouble(0, Double.NaN)
        val minLat = arr.optDouble(1, Double.NaN)
        val maxLon = arr.optDouble(2, Double.NaN)
        val maxLat = arr.optDouble(3, Double.NaN)
        if (!minLon.isFinite() || !minLat.isFinite() || !maxLon.isFinite() || !maxLat.isFinite()) {
            return null
        }
        return GeoBoundingBox(minLon, minLat, maxLon, maxLat)
    }

    private fun writeManifest(
        key: ZoneKey,
        countryName: String,
        zoneName: String,
        coverage: String,
        version: String,
        sha256: String,
        pmtilesFile: String,
        poiFile: String,
        rd5Count: Int,
        bbox: GeoBoundingBox?,
        totalBytes: Long,
    ) {
        val payload = JSONObject().apply {
            put("key", key.value)
            put("countryId", key.countryId)
            put("countryName", countryName)
            put("zoneId", key.zoneId)
            put("zoneName", zoneName)
            put("coverage", coverage)
            put("version", version)
            put("sha256", sha256)
            put("pmtilesFile", pmtilesFile)
            put("poiFile", poiFile)
            put("rd5Count", rd5Count)
            if (bbox != null) {
                put(
                    "bbox",
                    JSONArray().apply {
                        put(bbox.minLon)
                        put(bbox.minLat)
                        put(bbox.maxLon)
                        put(bbox.maxLat)
                    },
                )
            }
            put("totalBytes", totalBytes)
            put("downloadedAtMs", timeSource.wallTimeMs())
        }
        manifestFile(key).writeText(payload.toString(), Charsets.UTF_8)
    }

    private fun replaceDirectoryFromStaging(stagingDir: File, targetDir: File) {
        OfflineMapValidator.ensureCanonicalWithin(rootDir, targetDir)
        val backup = File(targetDir.parentFile, "${targetDir.name}.previous")
        // Recover an interrupted replacement before accepting a newer bundle.
        if (!targetDir.exists() && backup.exists() && !backup.renameTo(targetDir)) {
            throw IOException("Could not restore ${targetDir.name}.")
        }
        if (backup.exists() && !backup.deleteRecursively()) {
            throw IOException("Could not clear the previous bundle for ${targetDir.name}.")
        }
        val backedUp = targetDir.exists()
        if (backedUp && !targetDir.renameTo(backup)) {
            throw IOException("Could not stage replacement for ${targetDir.name}.")
        }
        if (!stagingDir.renameTo(targetDir)) {
            val restored = !backedUp || backup.renameTo(targetDir)
            throw IOException(
                if (restored) {
                    "Could not install ${targetDir.name}."
                } else {
                    "Could not install ${targetDir.name}; its previous bundle is saved."
                },
            )
        }
        if (backedUp && !backup.deleteRecursively()) {
            AppLog.w(TAG, "Previous offline bundle could not be removed for ${targetDir.name}")
        }
    }

    private fun computeZoneBytes(key: ZoneKey, pmtilesFile: String, poiFile: String): Long {
        val dir = zoneDir(key)
        val mapBytes = File(dir, pmtilesFile).takeIf { it.isFile }?.length() ?: 0L
        val poiBytes = File(dir, poiFile).takeIf { it.isFile }?.length() ?: 0L
        val segBytes = File(dir, "segments").listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
        return mapBytes + poiBytes + segBytes
    }

    private fun computePartialBytes(key: ZoneKey): Long {
        val tmpBytes = bundleTempFile(key).takeIf { it.isFile }?.length() ?: 0L
        val dirBytes = directoryFileBytes(zoneDir(key))
        val stagingBytes = directoryFileBytes(stagingExtractDir(key))
        val backupBytes = directoryFileBytes(backupDir(key))
        return tmpBytes + dirBytes + stagingBytes + backupBytes
    }

    private fun directoryFileBytes(dir: File): Long {
        if (!dir.isDirectory) return 0L
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.add(dir)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    stack.add(child)
                } else if (child.isFile) {
                    total += child.length()
                }
            }
        }
        return total
    }

    private fun ensureFreeSpace(neededBytes: Long) {
        if (neededBytes <= 0L) return
        rootDir.mkdirs()
        val available = freeSpaceProvider(rootDir)
        val safetyBuffer = 64L * 1024L * 1024L
        if (available < neededBytes + safetyBuffer) {
            val needMb = (neededBytes / (1024L * 1024L)).coerceAtLeast(1L)
            val availMb = (available / (1024L * 1024L)).coerceAtLeast(0L)
            throw InsufficientStorageException(
                "Not enough storage space (need ~$needMb MB, $availMb MB available).",
            )
        }
    }

    private fun toUserFacingDownloadError(error: Throwable): String = when (error) {
        is InsufficientStorageException -> error.message ?: "Not enough storage space."
        is ChecksumMismatchException -> "Download verification failed. Tap Retry to download again."
        is CatalogZoneMissingException -> "This map zone isn't available right now. Refresh and try again."
        is SecurityException -> "Map package couldn't be verified. Tap Retry to download again."
        is IOException -> {
            val msg = error.message.orEmpty()
            when {
                msg.contains("routing tiles", ignoreCase = true) ||
                    msg.contains("Archive is missing", ignoreCase = true) ||
                    msg.contains("Invalid", ignoreCase = true) ->
                    "Map package appears incomplete or damaged. Tap Retry to download again."
                else -> "Download failed. Check your connection and tap Retry."
            }
        }
        else -> "Download failed. Tap Retry to try again."
    }

    private fun toUserFacingImportError(error: Throwable): String = when (error) {
        is InsufficientStorageException -> error.message ?: "Not enough storage space."
        is IllegalArgumentException -> error.message ?: "Unsupported offline map file."
        else -> {
            val msg = error.message.orEmpty()
            if (msg.contains("Could not open", ignoreCase = true) ||
                msg.contains("empty", ignoreCase = true)
            ) {
                "Could not read the selected file."
            } else {
                "Selected file isn't a valid offline map package for this zone."
            }
        }
    }

    private class InsufficientStorageException(message: String) : IOException(message)
    private class ChecksumMismatchException(fileName: String) : IOException("SHA-256 mismatch for $fileName")
    private class CatalogZoneMissingException(key: ZoneKey) : IOException("${key.value} missing from catalog")

    private fun fetchUtf8Text(rawUrl: String, maxBytes: Int): String {
        openValidatedConnection(rawUrl, rangeFrom = 0L).use { resp ->
            if (resp.statusCode !in 200..299) {
                throw IOException("HTTP ${resp.statusCode} fetching offline map catalog.")
            }
            val stream = resp.bodyStream ?: throw IOException("Empty response body.")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    throw IOException("Offline map catalog exceeded ${maxBytes / 1024} KB limit.")
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray().toString(Charsets.UTF_8)
        }
    }

    private suspend fun downloadResumable(
        rawUrl: String,
        tmpFile: File,
        expectedBytes: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) {
        OfflineMapValidator.ensureCanonicalWithin(rootDir, tmpFile)
        var existing = if (tmpFile.isFile) tmpFile.length() else 0L
        if (expectedBytes > 0L && existing == expectedBytes) {
            onProgress(existing, expectedBytes)
            return
        }

        var resp = openValidatedConnection(rawUrl, rangeFrom = existing)
        try {
            if (resp.statusCode == 416 && existing > 0L) {
                resp.close()
                tmpFile.delete()
                existing = 0L
                resp = openValidatedConnection(rawUrl, rangeFrom = 0L)
            }

            if (resp.statusCode !in 200..299) {
                throw IOException("HTTP ${resp.statusCode} downloading ${tmpFile.nameWithoutExtension}")
            }
            if (resp.contentType?.contains("text/html", ignoreCase = true) == true) {
                throw IOException("Unexpected HTML response instead of offline map bundle.")
            }

            val contentRange = resp.contentRange
            val validPartial = resp.statusCode == HttpURLConnection.HTTP_PARTIAL &&
                existing > 0L &&
                (contentRange == null || contentRange.startsWith("bytes $existing-"))
            if (!validPartial && tmpFile.exists()) {
                tmpFile.delete()
                existing = 0L
            }

            val totalBytes = when {
                expectedBytes > 0L -> expectedBytes
                validPartial && resp.contentLength > 0L -> existing + resp.contentLength
                resp.contentLength > 0L -> resp.contentLength
                else -> -1L
            }

            val stream = resp.bodyStream ?: throw IOException("Empty download stream.")
            var written = existing
            var lastReported = written
            onProgress(written, totalBytes)
            FileOutputStream(tmpFile, validPartial).use { output ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = stream.read(buf)
                    if (n <= 0) break
                    written += n
                    if (totalBytes > 0L && written > totalBytes) {
                        throw IOException("Download exceeded expected size ($written > $totalBytes bytes).")
                    }
                    output.write(buf, 0, n)
                    if (written - lastReported >= PROGRESS_EMIT_STEP_BYTES) {
                        lastReported = written
                        onProgress(written, totalBytes)
                    }
                }
                output.flush()
            }
            if (written == 0L || (totalBytes > 0L && written != totalBytes)) {
                throw IOException("Incomplete download for ${tmpFile.name} ($written / $totalBytes bytes).")
            }
            onProgress(written, totalBytes)
        } finally {
            resp.close()
        }
    }

    private fun openValidatedConnection(
        rawUrl: String,
        rangeFrom: Long = 0L,
    ): HttpResponse {
        var currentUrl = rawUrl
        var redirects = 0
        while (redirects < MAX_REDIRECTS) {
            redirects++
            if (!isAllowedDownloadUrl(currentUrl)) {
                throw SecurityException("Blocked untrusted download host: $currentUrl")
            }
            val parsed = URL(currentUrl)
            val resp = httpOpener.open(parsed, "GET", rangeFrom)
            if (resp.statusCode in REDIRECT_CODES) {
                val loc = resp.locationHeader
                resp.close()
                if (loc.isNullOrBlank()) throw IOException("Empty redirect location")
                currentUrl = URL(parsed, loc).toString()
                continue
            }
            return resp
        }
        throw IOException("Too many redirects for $rawUrl")
    }

    internal fun isAllowedDownloadUrl(rawUrl: String): Boolean =
        OfflineMapValidator.isAllowedDownloadUrl(rawUrl)

    private companion object {
        const val TAG = "OfflineZoneManager"
        const val CATALOG_CACHE_FILE_NAME = "catalog.json"
        const val MAX_REDIRECTS = 6
        const val MAX_CATALOG_BYTES = 2 * 1024 * 1024
        const val PROGRESS_EMIT_STEP_BYTES = 256L * 1024L
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        fun defaultHttpOpener(appVersion: String): HttpOpener = HttpOpener { url, method, rangeFrom ->
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "NavBeam/$appVersion (Android offline map client)")
                if (rangeFrom > 0L && method == "GET") {
                    setRequestProperty("Range", "bytes=$rangeFrom-")
                }
            }
            val code = try {
                conn.responseCode
            } catch (e: Exception) {
                conn.disconnect()
                throw e
            }
            val stream = if (code in 200..299) conn.inputStream else null
            if (stream == null) {
                runCatching { conn.errorStream?.close() }
            }
            HttpResponse(
                statusCode = code,
                contentLength = conn.contentLengthLong,
                contentRange = conn.getHeaderField("Content-Range"),
                locationHeader = conn.getHeaderField("Location"),
                contentType = conn.contentType,
                bodyStream = stream,
                closeAction = { conn.disconnect() },
            )
        }
    }
}
