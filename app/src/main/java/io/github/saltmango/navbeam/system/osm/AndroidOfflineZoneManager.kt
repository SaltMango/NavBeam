package io.github.saltmango.navbeam.system.osm

import android.content.Context
import android.os.StatFs
import androidx.core.net.toUri
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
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
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * File-backed manager for India's 6 offline map zones (`filesDir/offline_maps/<zone>/`).
 *
 * Fetches release metadata and `.zip` bundles from `SaltMango/navbeam-maps` GitHub Releases
 * with HTTP `Range` resumption, verifies SHA-256 checksums before unpacking, and validates
 * file headers on both downloaded bundles and manually imported `.zip`/`.pmtiles`/`.poi`/`.rd5` files.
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
    private val activeJobs = ConcurrentHashMap<IndiaZone, Job>()
    private val diskStateLock = Any()

    private val _zonesState = MutableStateFlow(
        IndiaZone.entries.associateWith<IndiaZone, ZoneDownloadState> { ZoneDownloadState.NotDownloaded }
    )
    override val zonesState: StateFlow<Map<IndiaZone, ZoneDownloadState>> = _zonesState.asStateFlow()

    private val _downloadedZones = MutableStateFlow<Set<IndiaZone>>(emptySet())
    override val downloadedZones: StateFlow<Set<IndiaZone>> = _downloadedZones.asStateFlow()

    private val _archives = MutableStateFlow<List<File>>(emptyList())
    val archives: StateFlow<List<File>> = _archives.asStateFlow()

    init {
        scope.launch(dispatchers.io) {
            refreshFromDisk()
        }
    }

    internal fun refreshFromDisk() {
        synchronized(diskStateLock) {
            val ready = LinkedHashSet<IndiaZone>()
            val diskStates = LinkedHashMap<IndiaZone, ZoneDownloadState>(IndiaZone.entries.size)
            val maps = mutableListOf<File>()
            for (zone in IndiaZone.entries) {
                val manifest = readManifest(zone)
                val mapFile = File(zoneDir(zone), zone.mapFileName)
                val poiFile = File(zoneDir(zone), zone.poiFileName)
                if (mapFile.isFile && mapFile.length() > 0L) {
                    try {
                        OfflineMapValidator.validateMapFile(mapFile)
                        val archive = resolveVersionedArchive(zone, mapFile)
                        maps.add(archive)
                        val legacyMap = File(zoneDir(zone), "${zone.id}.map")
                        if (legacyMap.isFile) runCatching { legacyMap.delete() }
                    } catch (error: Exception) {
                        AppLog.w(TAG, "Cannot open offline map for ${zone.id}", error)
                    }
                }
                val isReady = manifest != null &&
                    maps.lastOrNull()?.parentFile == mapFile.parentFile &&
                    poiFile.isFile &&
                    poiFile.length() > 0L
                if (isReady) {
                    diskStates[zone] = ZoneDownloadState.Downloaded(
                        totalBytes = computeZoneBytes(zone),
                        downloadedAtMs = manifest.optLong("downloadedAtMs", mapFile.lastModified()),
                    )
                    ready.add(zone)
                } else if (manifest != null && poiFile.isFile) {
                    ready.add(zone)
                    diskStates[zone] = ZoneDownloadState.Failed("Import ${zone.mapFileName} to update this map. Saved routing and POI data are available.")
                } else {
                    val partialBytes = computePartialBytes(zone)
                    diskStates[zone] = if (partialBytes > 0L) {
                        ZoneDownloadState.Partial(partialBytes)
                    } else {
                        ZoneDownloadState.NotDownloaded
                    }
                }
            }

            _zonesState.update { current ->
                val merged = LinkedHashMap<IndiaZone, ZoneDownloadState>(IndiaZone.entries.size)
                for (zone in IndiaZone.entries) {
                    merged[zone] = if (activeJobs[zone]?.isActive == true) {
                        current[zone] ?: ZoneDownloadState.Downloading(0L, 0L, "Preparing…")
                    } else {
                        diskStates[zone] ?: ZoneDownloadState.NotDownloaded
                    }
                }
                merged
            }
            _archives.value = maps
            _downloadedZones.value = ready
        }
    }

    override fun downloadZone(zone: IndiaZone) {
        if (activeJobs[zone]?.isActive == true) return
        lateinit var job: Job
        job = scope.launch(dispatchers.io) {
            val bundleTmp = bundleTempFile(zone)
            val bundleMeta = bundleMetaFile(zone)
            val stagingDir = stagingExtractDir(zone)
            try {
                rootDir.mkdirs()
                updateZoneState(zone, ZoneDownloadState.Downloading(0L, 0L, "Fetching release manifest…"))

                val manifestJson = fetchManifestUtf8(IndiaZone.manifestUrl)
                val assets = OfflineMapValidator.parseManifest(manifestJson)
                val asset = assets[zone.id]
                    ?: throw IOException("${zone.displayName} is missing from the release manifest.")
                if (asset.fileName != zone.bundleFileName) {
                    throw IOException("Unexpected bundle name in manifest: ${asset.fileName}")
                }

                // Discard partial resume data if a newer release tag/digest was published.
                val expectedMeta = "${asset.version}|${asset.sha256}|${asset.sizeBytes}"
                if (bundleTmp.exists()) {
                    val existingMeta = runCatching { bundleMeta.readText(Charsets.UTF_8) }.getOrNull()
                    if (existingMeta != expectedMeta || bundleTmp.length() > asset.sizeBytes) {
                        bundleTmp.delete()
                        bundleMeta.delete()
                    }
                }
                val remainingDownloadBytes = (asset.sizeBytes - bundleTmp.length()).coerceAtLeast(0L)
                // Need room for remaining download + extracted contents.
                ensureFreeSpace(remainingDownloadBytes + asset.sizeBytes)

                bundleMeta.writeText(expectedMeta, Charsets.UTF_8)
                downloadResumable(
                    rawUrl = zone.bundleDownloadUrl,
                    tmpFile = bundleTmp,
                    expectedBytes = asset.sizeBytes,
                ) { downloadedBytes, totalBytes ->
                    updateZoneState(
                        zone,
                        ZoneDownloadState.Downloading(
                            downloadedBytes = downloadedBytes,
                            totalBytes = totalBytes,
                            currentStep = "Downloading ${zone.displayName}…",
                        ),
                    )
                }

                currentCoroutineContext().ensureActive()
                updateZoneState(
                    zone,
                    ZoneDownloadState.Downloading(
                        downloadedBytes = asset.sizeBytes,
                        totalBytes = asset.sizeBytes,
                        currentStep = "Verifying SHA-256…",
                    ),
                )
                if (!OfflineMapValidator.verifySha256(bundleTmp, asset.sha256)) {
                    bundleTmp.delete()
                    bundleMeta.delete()
                    throw IOException("SHA-256 checksum mismatch for ${zone.bundleFileName}. Tap Retry to download again.")
                }

                currentCoroutineContext().ensureActive()
                ensureFreeSpace(asset.sizeBytes)
                updateZoneState(
                    zone,
                    ZoneDownloadState.Downloading(
                        downloadedBytes = asset.sizeBytes,
                        totalBytes = asset.sizeBytes,
                        currentStep = "Extracting ${zone.displayName}…",
                    ),
                )

                val coroutineContext = currentCoroutineContext()
                OfflineMapValidator.extractAndValidateZoneZip(
                    zipFile = bundleTmp,
                    zone = zone,
                    stagingDir = stagingDir,
                    sqliteTableInspector = poiTableInspector,
                    checkCancelled = { coroutineContext.ensureActive() },
                )

                synchronized(diskStateLock) {
                    replaceDirectoryFromStaging(stagingDir, zoneDir(zone))
                    writeManifest(
                        zone = zone,
                        totalBytes = computeZoneBytes(zone),
                        releaseVersion = asset.version,
                        bundleSha256 = asset.sha256,
                    )
                }
                bundleTmp.delete()
                bundleMeta.delete()

                activeJobs.remove(zone, job)
                refreshFromDisk()
                AppLog.i(TAG) { "Downloaded and verified offline zone ${zone.id} (${asset.version})" }
            } catch (_: CancellationException) {
                AppLog.i(TAG) { "Cancelled offline download for ${zone.id}" }
                stagingDir.deleteRecursively()
                activeJobs.remove(zone, job)
                refreshFromDisk()
            } catch (e: Exception) {
                AppLog.e(TAG, "Failed downloading offline zone ${zone.id}", e)
                stagingDir.deleteRecursively()
                activeJobs.remove(zone, job)
                updateZoneState(
                    zone,
                    ZoneDownloadState.Failed(e.message ?: "Download failed. Tap Retry to resume."),
                )
            } finally {
                activeJobs.remove(zone, job)
            }
        }
        activeJobs[zone] = job
    }

    override fun cancelDownload(zone: IndiaZone) {
        val job = activeJobs.remove(zone)
        job?.cancel()
        scope.launch(dispatchers.io) {
            job?.join()
            refreshFromDisk()
        }
    }

    override fun deleteZone(zone: IndiaZone) {
        val job = activeJobs.remove(zone)
        scope.launch(dispatchers.io) {
            job?.cancelAndJoin()
            synchronized(diskStateLock) {
                runCatching {
                    zoneDir(zone).deleteRecursively()
                    bundleTempFile(zone).delete()
                    bundleMetaFile(zone).delete()
                    stagingExtractDir(zone).deleteRecursively()
                    backupDir(zone).deleteRecursively()
                }.onFailure { err ->
                    AppLog.w(TAG, "Failed deleting zone ${zone.id}: ${err.message}")
                }
            }
            refreshFromDisk()
        }
    }

    override suspend fun importZoneFile(
        zone: IndiaZone,
        uriString: String,
        displayName: String?,
    ): Result<String> = withContext(dispatchers.io) {
        runCatching {
            val parsedSegment = runCatching { uriString.toUri().lastPathSegment }.getOrNull()
            val rawName = (displayName ?: parsedSegment ?: uriString).substringAfterLast('/').trim()
            val lower = rawName.lowercase(Locale.US)
            rootDir.mkdirs()

            if (lower.endsWith(".zip")) {
                return@runCatching importZoneZipBundle(zone, uriString)
            }

            val dir = zoneDir(zone).apply { mkdirs() }
            val segDir = File(dir, "segments").apply { mkdirs() }

            val (targetFile, ext) = when {
                lower.endsWith(".pmtiles") -> File(dir, zone.mapFileName) to "pmtiles"
                lower.endsWith(".poi") -> File(dir, zone.poiFileName) to "poi"
                lower.endsWith(".rd5") -> {
                    val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    if (!zone.rd5Segments.contains(safeName)) {
                        throw IllegalArgumentException(
                            "Segment $safeName does not belong to ${zone.displayName}.",
                        )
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
                    val hasMap = File(dir, zone.mapFileName).let { it.isFile && it.length() > 0L }
                    val hasPoi = File(dir, zone.poiFileName).let { it.isFile && it.length() > 0L }
                    if (hasMap && hasPoi) {
                        writeManifest(zone, computeZoneBytes(zone))
                    }
                }
            } finally {
                tmpFile.delete()
            }

            refreshFromDisk()
            "Imported ${targetFile.name} into ${zone.displayName}."
        }
    }

    private suspend fun importZoneZipBundle(zone: IndiaZone, uriString: String): String {
        val importZipTmp = File.createTempFile(zone.id, ".zip.tmp", rootDir)
        val stagingDir = java.nio.file.Files.createTempDirectory(rootDir.toPath(), "${zone.id}.extract.").toFile()
        try {
            copyUriToFile(uriString, importZipTmp, OfflineMapValidator.MAX_BUNDLE_BYTES)
            ensureFreeSpace(importZipTmp.length())

            val coroutineContext = currentCoroutineContext()
            val rd5Count = OfflineMapValidator.extractAndValidateZoneZip(
                zipFile = importZipTmp,
                zone = zone,
                stagingDir = stagingDir,
                sqliteTableInspector = poiTableInspector,
                checkCancelled = { coroutineContext.ensureActive() },
            )
            val bundleSha = OfflineMapValidator.sha256Hex(importZipTmp)

            synchronized(diskStateLock) {
                replaceDirectoryFromStaging(stagingDir, zoneDir(zone))
                writeManifest(
                    zone = zone,
                    totalBytes = computeZoneBytes(zone),
                    bundleSha256 = bundleSha,
                )
            }
            refreshFromDisk()
            return "Imported ${zone.displayName} bundle ($rd5Count routing tiles)."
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

    override fun mapFileFor(zone: IndiaZone): File? {
        if (zone !in _downloadedZones.value) return null
        return File(zoneDir(zone), zone.mapFileName).takeIf { it.isFile && it.length() > 0L }
    }

    override fun poiFileFor(zone: IndiaZone): File? {
        if (zone !in _downloadedZones.value) return null
        return File(zoneDir(zone), zone.poiFileName).takeIf { it.isFile && it.length() > 0L }
    }

    override fun segmentsDirFor(zone: IndiaZone): File? {
        if (zone !in _downloadedZones.value) return null
        return File(zoneDir(zone), "segments").takeIf { it.isDirectory }
    }

    private fun updateZoneState(zone: IndiaZone, state: ZoneDownloadState) {
        _zonesState.update { current ->
            current + (zone to state)
        }
    }

    private fun zoneDir(zone: IndiaZone): File = File(rootDir, zone.id)

    private fun resolveVersionedArchive(zone: IndiaZone, mapFile: File): File {
        // PMTiles directories are cached by URL. A new inode needs a new URL.
        val versioned = runCatching {
            val attributes = java.nio.file.Files.readAttributes(mapFile.toPath(), "unix:ino,lastModifiedTime")
            val key = "${attributes.getValue("ino")}-${mapFile.lastModified()}"
            val version = File(mapFile.parentFile, "${zone.id}-$key.pmtiles")
            if (!version.exists()) java.nio.file.Files.createLink(version.toPath(), mapFile.toPath())
            mapFile.parentFile?.listFiles()?.filter {
                it != version && it.name.startsWith("${zone.id}-") && it.extension == "pmtiles"
            }?.forEach { it.delete() }
            version
        }
        return versioned.getOrElse { err ->
            AppLog.w(TAG, "Falling back to direct PMTiles path for ${zone.id}: ${err.message}")
            mapFile
        }
    }

    private fun bundleTempFile(zone: IndiaZone): File = File(rootDir, "${zone.id}.zip.tmp")

    private fun bundleMetaFile(zone: IndiaZone): File = File(rootDir, "${zone.id}.zip.tmp.meta")

    private fun stagingExtractDir(zone: IndiaZone): File = File(rootDir, "${zone.id}.extract.tmp")

    private fun backupDir(zone: IndiaZone): File = File(rootDir, "${zone.id}.previous")

    private fun manifestFile(zone: IndiaZone): File = File(zoneDir(zone), "manifest.json")

    private fun readManifest(zone: IndiaZone): JSONObject? {
        val file = manifestFile(zone)
        if (!file.isFile) return null
        return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun writeManifest(
        zone: IndiaZone,
        totalBytes: Long,
        releaseVersion: String? = null,
        bundleSha256: String? = null,
    ) {
        val payload = JSONObject().apply {
            put("zoneId", zone.id)
            put("totalBytes", totalBytes)
            put("downloadedAtMs", timeSource.wallTimeMs())
            if (!releaseVersion.isNullOrBlank()) put("releaseVersion", releaseVersion)
            if (!bundleSha256.isNullOrBlank()) put("bundleSha256", bundleSha256)
        }
        manifestFile(zone).writeText(payload.toString(), Charsets.UTF_8)
    }

    private fun replaceDirectoryFromStaging(stagingDir: File, targetDir: File) {
        OfflineMapValidator.ensureCanonicalWithin(rootDir, targetDir)
        val backup = File(rootDir, "${targetDir.name}.previous")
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
            throw IOException(if (restored) "Could not install ${targetDir.name}." else
                "Could not install ${targetDir.name}; its previous bundle is saved.")
        }
        if (backedUp && !backup.deleteRecursively()) {
            AppLog.w(TAG, "Previous offline bundle could not be removed for ${targetDir.name}")
        }
    }

    private fun computeZoneBytes(zone: IndiaZone): Long {
        val dir = zoneDir(zone)
        val mapBytes = File(dir, zone.mapFileName).takeIf { it.isFile }?.length() ?: 0L
        val poiBytes = File(dir, zone.poiFileName).takeIf { it.isFile }?.length() ?: 0L
        val segBytes = File(dir, "segments").listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
        return mapBytes + poiBytes + segBytes
    }

    private fun computePartialBytes(zone: IndiaZone): Long {
        val tmpBytes = bundleTempFile(zone).takeIf { it.isFile }?.length() ?: 0L
        val dirBytes = directoryFileBytes(zoneDir(zone))
        val stagingBytes = directoryFileBytes(stagingExtractDir(zone))
        val backupBytes = directoryFileBytes(backupDir(zone))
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
            throw IOException("Not enough storage space (need ~$needMb MB, $availMb MB available).")
        }
    }

    private fun fetchManifestUtf8(rawUrl: String): String {
        openValidatedConnection(rawUrl, rangeFrom = 0L).use { resp ->
            if (resp.statusCode !in 200..299) {
                throw IOException("HTTP ${resp.statusCode} fetching release manifest.")
            }
            val stream = resp.bodyStream ?: throw IOException("Empty response body.")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_MANIFEST_BYTES) {
                    throw IOException("Release manifest exceeded ${MAX_MANIFEST_BYTES / 1024} KB limit.")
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

    internal fun isAllowedDownloadUrl(rawUrl: String): Boolean {
        val parsed = runCatching { URL(rawUrl) }.getOrNull() ?: return false
        if (!parsed.protocol.equals("https", ignoreCase = true)) return false
        if (!parsed.userInfo.isNullOrEmpty()) return false
        if (parsed.port != -1 && parsed.port != 443) return false
        return parsed.host.lowercase(Locale.US) in ALLOWED_DOWNLOAD_HOSTS
    }

    private companion object {
        const val TAG = "OfflineZoneManager"
        const val MAX_REDIRECTS = 6
        const val MAX_MANIFEST_BYTES = 1 * 1024 * 1024
        const val PROGRESS_EMIT_STEP_BYTES = 256L * 1024L
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        val ALLOWED_DOWNLOAD_HOSTS = setOf(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "github-releases.githubusercontent.com",
        )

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
