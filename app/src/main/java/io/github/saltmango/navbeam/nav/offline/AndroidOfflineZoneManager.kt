package io.github.saltmango.navbeam.nav.offline

import android.content.Context
import android.os.StatFs
import androidx.core.net.toUri
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.TimeSource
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
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * File-backed manager for India's 6 offline map zones (`filesDir/offline_maps/<zone>/`).
 *
 * Downloads Mapsforge `.map`, Mapsforge `.poi`, and BRouter `.rd5` segments sequentially using
 * HTTP `Range` resumption with `.tmp` staging files and atomic renames.
 */
class AndroidOfflineZoneManager(
    context: Context,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val appVersion: String = "1.0",
    private val freeSpaceProvider: (File) -> Long = { dir -> StatFs(dir.absolutePath).availableBytes },
) : OfflineZoneStore {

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

    init {
        scope.launch(dispatchers.io) {
            refreshFromDisk()
        }
    }

    internal fun refreshFromDisk() {
        synchronized(diskStateLock) {
            val ready = LinkedHashSet<IndiaZone>()
            val diskStates = LinkedHashMap<IndiaZone, ZoneDownloadState>(IndiaZone.entries.size)
            for (zone in IndiaZone.entries) {
                val manifest = readManifest(zone)
                val mapFile = File(zoneDir(zone), zone.mapFileName)
                val poiFile = File(zoneDir(zone), zone.poiFileName)
                val isReady = manifest != null &&
                    mapFile.isFile &&
                    mapFile.length() > 0L &&
                    poiFile.isFile &&
                    poiFile.length() > 0L
                if (isReady) {
                    diskStates[zone] = ZoneDownloadState.Downloaded(
                        totalBytes = computeZoneBytes(zone),
                        downloadedAtMs = manifest.optLong("downloadedAtMs", mapFile.lastModified()),
                    )
                    ready.add(zone)
                } else {
                    diskStates[zone] = ZoneDownloadState.NotDownloaded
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
            _downloadedZones.value = ready
        }
    }

    override fun downloadZone(zone: IndiaZone) {
        if (activeJobs[zone]?.isActive == true) return
        lateinit var job: Job
        job = scope.launch(dispatchers.io) {
            try {
                updateZoneState(zone, ZoneDownloadState.Downloading(0L, 0L, "Checking ${zone.displayName}…"))
                val dir = zoneDir(zone).apply { mkdirs() }
                val segDir = File(dir, "segments").apply { mkdirs() }

                val steps = buildList {
                    add(DownloadItem("Vector map", zone.mapDownloadUrls, File(dir, zone.mapFileName)))
                    add(DownloadItem("Offline POI search", zone.poiDownloadUrls, File(dir, zone.poiFileName)))
                    for (seg in zone.rd5Segments) {
                        add(DownloadItem("Routing tile $seg", listOf(zone.rd5DownloadUrl(seg)), File(segDir, seg)))
                    }
                }

                // Estimate total bytes from Content-Length headers for completed + remaining files.
                val sizes = LongArray(steps.size)
                var totalKnownBytes = 0L
                for (i in steps.indices) {
                    currentCoroutineContext().ensureActive()
                    val target = steps[i].dest
                    sizes[i] = if (target.isFile && target.length() > 0L) {
                        target.length()
                    } else {
                        probeContentLength(steps[i].urls)
                    }
                    if (sizes[i] > 0L) totalKnownBytes += sizes[i]
                }

                val remainingNeeded = steps.indices.sumOf { idx ->
                    val target = steps[idx].dest
                    val tmp = File(target.parentFile, "${target.name}.tmp")
                    when {
                        target.isFile && target.length() > 0L -> 0L
                        sizes[idx] > 0L -> (sizes[idx] - tmp.length()).coerceAtLeast(0L)
                        else -> 0L
                    }
                }
                ensureFreeSpace(remainingNeeded)

                var completedPrefixBytes = 0L
                for (i in steps.indices) {
                    currentCoroutineContext().ensureActive()
                    val (label, urls, target) = steps[i]
                    if (target.isFile && target.length() > 0L) {
                        completedPrefixBytes += target.length()
                        continue
                    }

                    val expectedSize = sizes[i]
                    downloadWithMirrors(urls, target) { fileBytes, fileTotal ->
                        val effectiveTotal = when {
                            totalKnownBytes > 0L -> totalKnownBytes
                            fileTotal > 0L -> completedPrefixBytes + fileTotal
                            else -> -1L
                        }
                        updateZoneState(
                            zone,
                            ZoneDownloadState.Downloading(
                                downloadedBytes = completedPrefixBytes + fileBytes,
                                totalBytes = effectiveTotal,
                                currentStep = "$label (${i + 1}/${steps.size})",
                            ),
                        )
                    }
                    completedPrefixBytes += if (target.isFile) target.length() else expectedSize.coerceAtLeast(0L)
                }

                writeManifest(zone, computeZoneBytes(zone))
                activeJobs.remove(zone, job)
                refreshFromDisk()
                AppLog.i(TAG) { "Downloaded offline zone ${zone.id}" }
            } catch (_: CancellationException) {
                AppLog.i(TAG) { "Cancelled offline download for ${zone.id}" }
                activeJobs.remove(zone, job)
                refreshFromDisk()
            } catch (e: Exception) {
                AppLog.e(TAG, "Failed downloading offline zone ${zone.id}", e)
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
            val uri = uriString.toUri()
            val rawName = (displayName ?: uri.lastPathSegment ?: "").substringAfterLast('/').trim()
            val lower = rawName.lowercase()
            val dir = zoneDir(zone).apply { mkdirs() }
            val segDir = File(dir, "segments").apply { mkdirs() }

            val targetFile: File = when {
                lower.endsWith(".map") -> File(dir, zone.mapFileName)
                lower.endsWith(".poi") -> File(dir, zone.poiFileName)
                lower.endsWith(".rd5") -> {
                    val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    if (!zone.rd5Segments.contains(safeName)) {
                        throw IllegalArgumentException(
                            "Segment $safeName does not belong to ${zone.displayName}.",
                        )
                    }
                    File(segDir, safeName)
                }
                else -> throw IllegalArgumentException("Unsupported file. Choose a .map, .poi, or .rd5 file.")
            }

            ensureCanonicalWithin(dir, targetFile)

            val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile, false).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var copied = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        copied += n
                    }
                    if (copied == 0L) throw IOException("Selected file is empty.")
                    output.flush()
                }
            } ?: throw IOException("Could not open selected file.")

            if (targetFile.exists() && !targetFile.delete()) {
                throw IOException("Could not replace existing ${targetFile.name}.")
            }
            if (!tmpFile.renameTo(targetFile)) {
                throw IOException("Could not finalize ${targetFile.name}.")
            }

            val hasMap = File(dir, zone.mapFileName).let { it.isFile && it.length() > 0L }
            val hasPoi = File(dir, zone.poiFileName).let { it.isFile && it.length() > 0L }
            if (hasMap && hasPoi) {
                writeManifest(zone, computeZoneBytes(zone))
            }
            refreshFromDisk()
            "Imported ${targetFile.name} into ${zone.displayName}."
        }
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

    private fun manifestFile(zone: IndiaZone): File = File(zoneDir(zone), "manifest.json")

    private fun readManifest(zone: IndiaZone): JSONObject? {
        val file = manifestFile(zone)
        if (!file.isFile) return null
        return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun writeManifest(zone: IndiaZone, totalBytes: Long) {
        val payload = JSONObject().apply {
            put("zoneId", zone.id)
            put("totalBytes", totalBytes)
            put("downloadedAtMs", timeSource.wallTimeMs())
        }
        manifestFile(zone).writeText(payload.toString(), Charsets.UTF_8)
    }

    private fun computeZoneBytes(zone: IndiaZone): Long {
        val dir = zoneDir(zone)
        val mapBytes = File(dir, zone.mapFileName).takeIf { it.isFile }?.length() ?: 0L
        val poiBytes = File(dir, zone.poiFileName).takeIf { it.isFile }?.length() ?: 0L
        val segBytes = File(dir, "segments").listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
        return mapBytes + poiBytes + segBytes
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

    private fun probeContentLength(urls: List<String>): Long {
        for (rawUrl in urls) {
            if (!isAllowedDownloadUrl(rawUrl)) continue
            var conn: HttpURLConnection? = null
            try {
                conn = openValidatedConnection(rawUrl, method = "HEAD")
                val code = conn.responseCode
                if (code in 200..299 && conn.contentLengthLong > 0L) {
                    return conn.contentLengthLong
                }
            } catch (e: Exception) {
                AppLog.w(TAG, "HEAD probe failed for $rawUrl: ${e.message}")
            } finally {
                conn?.disconnect()
            }
        }
        return -1L
    }

    private suspend fun downloadWithMirrors(
        urls: List<String>,
        destination: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) {
        var lastError: Exception? = null
        for (rawUrl in urls) {
            currentCoroutineContext().ensureActive()
            if (!isAllowedDownloadUrl(rawUrl)) {
                lastError = SecurityException("Blocked non-HTTPS or untrusted offline mirror URL.")
                continue
            }
            try {
                downloadResumable(rawUrl, destination, onProgress)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Download attempt failed for $rawUrl: ${e.message}")
                lastError = e
            }
        }
        throw lastError ?: IOException("All download mirrors failed for ${destination.name}.")
    }

    private suspend fun downloadResumable(
        rawUrl: String,
        destination: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) {
        val parent = destination.parentFile ?: throw IOException("Missing destination directory")
        parent.mkdirs()
        ensureCanonicalWithin(rootDir, destination)

        val tmp = File(parent, "${destination.name}.tmp")
        var existing = if (tmp.isFile) tmp.length() else 0L

        var conn = openValidatedConnection(rawUrl, method = "GET", rangeFrom = existing)
        try {
            var code = conn.responseCode
            if (code == 416 && existing > 0L) {
                conn.disconnect()
                tmp.delete()
                existing = 0L
                conn = openValidatedConnection(rawUrl, method = "GET", rangeFrom = 0L)
                code = conn.responseCode
            }

            if (code !in 200..299) {
                throw IOException("HTTP $code downloading ${destination.name}")
            }

            val contentRange = conn.getHeaderField("Content-Range")
            val validPartial = code == HttpURLConnection.HTTP_PARTIAL &&
                existing > 0L &&
                (contentRange == null || contentRange.startsWith("bytes $existing-"))
            if (!validPartial && tmp.exists()) {
                tmp.delete()
                existing = 0L
            }

            val contentLength = conn.contentLengthLong
            if (contentLength > 0L) {
                ensureFreeSpace(contentLength)
            }
            val totalBytes = when {
                validPartial && contentLength > 0L -> existing + contentLength
                contentLength > 0L -> contentLength
                else -> -1L
            }

            var written = existing
            var lastReported = written
            conn.inputStream.use { input ->
                FileOutputStream(tmp, validPartial).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        written += n
                        if (written - lastReported >= PROGRESS_EMIT_STEP_BYTES) {
                            lastReported = written
                            onProgress(written, totalBytes)
                        }
                    }
                    output.flush()
                }
            }
            if (written == 0L || (totalBytes > 0L && written < totalBytes)) {
                throw IOException("Incomplete download for ${destination.name} ($written / $totalBytes bytes).")
            }
            onProgress(written, totalBytes)

            if (destination.exists() && !destination.delete()) {
                throw IOException("Could not replace ${destination.name}")
            }
            if (!tmp.renameTo(destination)) {
                throw IOException("Could not finalize ${destination.name}")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun openValidatedConnection(
        rawUrl: String,
        method: String,
        rangeFrom: Long = 0L,
    ): HttpURLConnection {
        var currentUrl = rawUrl
        var redirects = 0
        while (redirects < MAX_REDIRECTS) {
            redirects++
            if (!isAllowedDownloadUrl(currentUrl)) {
                throw SecurityException("Redirected to untrusted URL host.")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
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
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IOException("Empty redirect location")
                currentUrl = URL(URL(currentUrl), loc).toString()
                continue
            }
            return conn
        }
        throw IOException("Too many redirects for $rawUrl")
    }

    internal fun isAllowedDownloadUrl(rawUrl: String): Boolean {
        val parsed = runCatching { URL(rawUrl) }.getOrNull() ?: return false
        return parsed.protocol.equals("https", ignoreCase = true) &&
            parsed.host.lowercase() in ALLOWED_MIRROR_HOSTS
    }

    private fun ensureCanonicalWithin(base: File, target: File) {
        val basePath = base.canonicalPath
        val targetPath = target.canonicalPath
        if (targetPath != basePath && !targetPath.startsWith("$basePath${File.separator}")) {
            throw SecurityException("Invalid offline map storage path.")
        }
    }

    private data class DownloadItem(
        val label: String,
        val urls: List<String>,
        val dest: File,
    )

    private companion object {
        const val TAG = "OfflineZoneManager"
        const val MAX_REDIRECTS = 4
        const val PROGRESS_EMIT_STEP_BYTES = 256L * 1024L
        val ALLOWED_MIRROR_HOSTS = setOf(
            "ftp-stud.hs-esslingen.de",
            "download.mapsforge.org",
            "brouter.de",
        )
    }
}
