package io.github.saltmango.navbeam.update

import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class UpdateHttpResponse(
    val statusCode: Int,
    val contentLength: Long,
    val locationHeader: String?,
    val contentType: String?,
    val bodyStream: InputStream?,
    private val closeAction: () -> Unit = {},
) : AutoCloseable {
    override fun close() {
        runCatching { bodyStream?.close() }
        closeAction()
    }
}

fun interface UpdateHttpOpener {
    fun open(url: URL, accept: String?): UpdateHttpResponse
}

fun interface ApkPackageValidator {
    fun isValidApk(apkFile: File): Boolean
}

fun interface ApkInstallExecutor {
    fun install(apkFile: File): Result<Unit>
}

/**
 * Checks GitHub Releases (`SaltMango/NavBeam`), downloads the signed APK into app-private cache,
 * verifies its SHA-256 digest when `.sha256` is published, and installs via Android PackageInstaller.
 */
class GitHubAppUpdater(
    private val updatesDir: File,
    private val currentVersionProvider: () -> String,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val httpOpener: UpdateHttpOpener = defaultHttpOpener(currentVersionProvider()),
    private val apkPackageValidator: ApkPackageValidator = ApkPackageValidator { true },
    private val apkInstallExecutor: ApkInstallExecutor = ApkInstallExecutor {
        Result.failure(UnsupportedOperationException("APK installer is not configured."))
    },
    private val canInstallPackages: () -> Boolean = { true },
    private val installEvents: Flow<ApkInstallEvent> = emptyFlow(),
    private val latestReleaseApiUrl: String = GitHubReleaseParser.LATEST_RELEASE_API_URL,
) {
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private val jobLock = Any()
    private var activeJob: Job? = null

    init {
        scope.launch(dispatchers.main) {
            installEvents.collect(::handleInstallEvent)
        }
    }

    fun checkForUpdates() {
        synchronized(jobLock) {
            val current = _state.value
            if (current is AppUpdateState.Checking ||
                current is AppUpdateState.Downloading ||
                current is AppUpdateState.Installing
            ) {
                return
            }
            _state.value = AppUpdateState.Checking
            activeJob = scope.launch(dispatchers.networking) {
                try {
                    val currentVersion = currentVersionProvider()
                    val json = fetchText(
                        rawUrl = latestReleaseApiUrl,
                        accept = "application/vnd.github+json",
                        maxBytes = MAX_RELEASE_JSON_BYTES,
                    )
                    val release = GitHubReleaseParser.parseLatestRelease(json)
                    if (!AppVersionComparator.isNewer(release.versionName, currentVersion)) {
                        cleanUpdatesDir()
                        _state.value = AppUpdateState.UpToDate(
                            currentVersion = currentVersion,
                            checkedAtMs = timeSource.wallTimeMs(),
                        )
                        return@launch
                    }

                    val cachedReady = findVerifiedCachedApk(release)
                    if (cachedReady != null) {
                        _state.value = cachedReady
                    } else {
                        _state.value = AppUpdateState.Available(release)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w(TAG, "Update check failed", e)
                    _state.value = AppUpdateState.Error(
                        message = e.message?.takeIf { it.isNotBlank() } ?: "Unable to check for updates.",
                    )
                }
            }
        }
    }

    fun downloadUpdate(release: GitHubRelease, autoInstall: Boolean = false) {
        var installToLaunch: Pair<GitHubRelease, String>? = null
        synchronized(jobLock) {
            val current = _state.value
            if (current is AppUpdateState.Downloading || current is AppUpdateState.Installing) return

            val cachedReady = findVerifiedCachedApk(release)
            if (cachedReady != null) {
                if (autoInstall && canInstallPackages()) {
                    _state.value = AppUpdateState.Installing(
                        release = cachedReady.release,
                        apkPath = cachedReady.apkPath,
                        sha256Verified = cachedReady.sha256Verified,
                    )
                    installToLaunch = cachedReady.release to cachedReady.apkPath
                } else {
                    _state.value = cachedReady
                }
                return@synchronized
            }

            _state.value = AppUpdateState.Downloading(
                release = release,
                downloadedBytes = 0L,
                totalBytes = release.apkAsset.sizeBytes,
            )

            activeJob = scope.launch(dispatchers.networking) {
                val safeName = GitHubReleaseParser.sanitizeApkFileName(release.apkAsset.name)
                updatesDir.mkdirs()
                cleanUpdatesDir()

                val partFile = File(updatesDir, "$safeName.part")
                val finalFile = File(updatesDir, safeName)
                val markerFile = verifiedMarkerFile(finalFile)

                try {
                    val expectedSize = release.apkAsset.sizeBytes
                    downloadBinary(
                        rawUrl = release.apkAsset.downloadUrl,
                        targetFile = partFile,
                        expectedSize = expectedSize,
                    ) { written, total ->
                        _state.value = AppUpdateState.Downloading(
                            release = release,
                            downloadedBytes = written,
                            totalBytes = total,
                        )
                    }

                    val sha256Asset = release.sha256Asset
                    var sha256Verified = false
                    var actualDigest: String? = null
                    if (sha256Asset != null) {
                        val shaText = fetchText(
                            rawUrl = sha256Asset.downloadUrl,
                            accept = "text/plain",
                            maxBytes = MAX_SHA256_BYTES,
                        )
                        val expectedSha = GitHubReleaseParser.parseSha256Text(shaText, release.apkAsset.name)
                            ?: throw SecurityException("Invalid SHA-256 checksum file on GitHub release.")
                        val computedSha = sha256Hex(partFile)
                        if (!computedSha.equals(expectedSha, ignoreCase = true)) {
                            throw SecurityException("APK SHA-256 verification failed.")
                        }
                        actualDigest = computedSha
                        sha256Verified = true
                    }

                    if (finalFile.exists()) {
                        finalFile.delete()
                    }
                    if (!partFile.renameTo(finalFile)) {
                        throw IOException("Failed to finalize downloaded APK.")
                    }

                    if (!apkPackageValidator.isValidApk(finalFile)) {
                        finalFile.delete()
                        throw SecurityException("Downloaded file is not a valid NavBeam APK.")
                    }

                    markerFile.writeText(
                        "${release.tagName}|${finalFile.length()}|${actualDigest.orEmpty()}",
                        Charsets.UTF_8,
                    )

                    currentCoroutineContext().ensureActive()
                    val ready = AppUpdateState.ReadyToInstall(
                        release = release,
                        apkPath = finalFile.absolutePath,
                        sha256Verified = sha256Verified,
                    )
                    if (autoInstall && canInstallPackages()) {
                        synchronized(jobLock) {
                            _state.value = AppUpdateState.Installing(
                                release = ready.release,
                                apkPath = ready.apkPath,
                                sha256Verified = ready.sha256Verified,
                            )
                        }
                        launchInstallExecutor(ready.release, ready.apkPath)
                    } else {
                        _state.value = ready
                    }
                } catch (e: CancellationException) {
                    partFile.delete()
                    _state.value = AppUpdateState.Available(release)
                    throw e
                } catch (e: Exception) {
                    partFile.delete()
                    finalFile.delete()
                    markerFile.delete()
                    AppLog.w(TAG, "Update download failed", e)
                    _state.value = AppUpdateState.Error(
                        message = e.message?.takeIf { it.isNotBlank() } ?: "Update download failed.",
                        release = release,
                    )
                }
            }
        }
        installToLaunch?.let { (rel, path) ->
            launchInstallExecutor(rel, path)
        }
    }

    fun cancelDownload() {
        var cancelledRelease: GitHubRelease? = null
        val jobToCancel = synchronized(jobLock) {
            val current = _state.value
            if (current is AppUpdateState.Downloading) {
                cancelledRelease = current.release
                activeJob
            } else {
                null
            }
        }
        jobToCancel?.cancel()
        cancelledRelease?.let { release ->
            if (_state.value is AppUpdateState.Downloading) {
                _state.value = AppUpdateState.Available(release)
            }
        }
    }

    fun installUpdate(apkPath: String): Boolean {
        val (release, resolvedPath, _) = synchronized(jobLock) {
            val current = _state.value
            if (current is AppUpdateState.Installing) return true
            val resolved = when (current) {
                is AppUpdateState.ReadyToInstall -> current
                is AppUpdateState.Error -> current.release?.let(::findVerifiedCachedApk)
                else -> null
            } ?: return false
            val file = File(apkPath)
            if (resolved.apkPath != apkPath || !file.isFile) return false
            val installing = AppUpdateState.Installing(
                release = resolved.release,
                apkPath = resolved.apkPath,
                sha256Verified = resolved.sha256Verified,
            )
            _state.value = installing
            installing
        }

        launchInstallExecutor(release, resolvedPath)
        return true
    }

    private fun launchInstallExecutor(release: GitHubRelease, apkPath: String) {
        scope.launch(dispatchers.io) {
            val result = runCatching {
                apkInstallExecutor.install(File(apkPath)).getOrThrow()
            }
            result.onFailure { err ->
                if (err is CancellationException) throw err
                AppLog.w(TAG, "PackageInstaller commit failed", err)
                _state.value = AppUpdateState.Error(
                    message = err.message?.takeIf { it.isNotBlank() } ?: "Failed to install update.",
                    release = release,
                )
            }
        }
    }

    fun dismissError() {
        val current = _state.value
        if (current is AppUpdateState.Error) {
            val release = current.release
            _state.value = if (release != null) {
                findVerifiedCachedApk(release) ?: AppUpdateState.Available(release)
            } else {
                AppUpdateState.Idle
            }
        }
    }

    private fun handleInstallEvent(event: ApkInstallEvent) {
        val current = _state.value
        if (current !is AppUpdateState.Installing) return
        val eventPath = event.apkPath
        if (eventPath != null && eventPath != current.apkPath) return

        when (event) {
            is ApkInstallEvent.PendingUserAction,
            is ApkInstallEvent.Cancelled,
            -> {
                _state.value = AppUpdateState.ReadyToInstall(
                    release = current.release,
                    apkPath = current.apkPath,
                    sha256Verified = current.sha256Verified,
                )
            }
            is ApkInstallEvent.Succeeded -> {
                cleanUpdatesDir()
                _state.value = AppUpdateState.UpToDate(
                    currentVersion = currentVersionProvider(),
                    checkedAtMs = timeSource.wallTimeMs(),
                )
            }
            is ApkInstallEvent.Failed -> {
                _state.value = AppUpdateState.Error(
                    message = event.message,
                    release = current.release,
                )
            }
        }
    }

    private fun findVerifiedCachedApk(release: GitHubRelease): AppUpdateState.ReadyToInstall? {
        val safeName = GitHubReleaseParser.sanitizeApkFileName(release.apkAsset.name)
        val apkFile = File(updatesDir, safeName)
        val markerFile = verifiedMarkerFile(apkFile)
        if (!apkFile.isFile || !markerFile.isFile) return null
        val markerParts = runCatching { markerFile.readText(Charsets.UTF_8).trim().split('|') }.getOrNull()
            ?: return null
        if (markerParts.size < 3) return null
        val tag = markerParts[0]
        val size = markerParts[1].toLongOrNull() ?: return null
        val sha = markerParts[2]
        if (tag != release.tagName || apkFile.length() != size || size <= 0L) return null
        if (release.apkAsset.sizeBytes > 0L && size != release.apkAsset.sizeBytes) return null
        if (release.sha256Asset != null && sha.isBlank()) return null
        if (!apkPackageValidator.isValidApk(apkFile)) return null
        return AppUpdateState.ReadyToInstall(
            release = release,
            apkPath = apkFile.absolutePath,
            sha256Verified = sha.isNotBlank(),
        )
    }

    private fun verifiedMarkerFile(apkFile: File): File =
        File(apkFile.parentFile, "${apkFile.name}.verified")

    private fun cleanUpdatesDir() {
        updatesDir.listFiles()?.forEach { child ->
            runCatching { child.delete() }
        }
    }

    private suspend fun fetchText(
        rawUrl: String,
        accept: String,
        maxBytes: Int,
    ): String {
        openValidatedConnection(rawUrl, accept).use { resp ->
            if (resp.statusCode == 404) {
                throw IOException("No published GitHub release found yet.")
            }
            if (resp.statusCode == 403 || resp.statusCode == 429) {
                throw IOException("GitHub API rate limit reached. Try again later.")
            }
            if (resp.statusCode !in 200..299) {
                throw IOException("GitHub returned HTTP ${resp.statusCode}.")
            }
            val stream = resp.bodyStream ?: throw IOException("Empty response from GitHub.")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = stream.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    throw IOException("GitHub response exceeded $maxBytes bytes.")
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray().toString(Charsets.UTF_8)
        }
    }

    private suspend fun downloadBinary(
        rawUrl: String,
        targetFile: File,
        expectedSize: Long,
        onProgress: (written: Long, total: Long) -> Unit,
    ) {
        openValidatedConnection(rawUrl, accept = "application/octet-stream").use { resp ->
            if (resp.statusCode !in 200..299) {
                throw IOException("Failed to download APK (HTTP ${resp.statusCode}).")
            }
            if (resp.contentType?.contains("text/html", ignoreCase = true) == true) {
                throw IOException("Unexpected HTML response instead of APK binary.")
            }

            val totalBytes = when {
                expectedSize > 0L -> expectedSize
                resp.contentLength > 0L -> resp.contentLength
                else -> -1L
            }
            if (totalBytes > GitHubReleaseParser.MAX_APK_BYTES) {
                throw IOException("APK exceeds maximum supported size.")
            }

            val stream = resp.bodyStream ?: throw IOException("Empty APK download stream.")
            var written = 0L
            var lastReported = 0L
            onProgress(0L, totalBytes)
            FileOutputStream(targetFile, false).use { output ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = stream.read(buf)
                    if (n <= 0) break
                    written += n
                    if (written > GitHubReleaseParser.MAX_APK_BYTES ||
                        (totalBytes > 0L && written > totalBytes)
                    ) {
                        throw IOException("APK download exceeded expected size.")
                    }
                    output.write(buf, 0, n)
                    if (written - lastReported >= PROGRESS_STEP_BYTES) {
                        lastReported = written
                        onProgress(written, totalBytes)
                    }
                }
                output.flush()
            }
            if (written == 0L || (totalBytes > 0L && written != totalBytes)) {
                throw IOException("Incomplete APK download ($written / $totalBytes bytes).")
            }
            onProgress(written, totalBytes)
        }
    }

    private fun openValidatedConnection(rawUrl: String, accept: String): UpdateHttpResponse {
        var currentUrl = rawUrl
        var redirects = 0
        while (redirects < MAX_REDIRECTS) {
            redirects++
            if (!GitHubReleaseParser.isAllowedGitHubUrl(currentUrl)) {
                throw SecurityException("Blocked non-GitHub update URL: $currentUrl")
            }
            val parsed = URL(currentUrl)
            val resp = httpOpener.open(parsed, accept)
            if (resp.statusCode in REDIRECT_CODES) {
                val loc = resp.locationHeader
                resp.close()
                if (loc.isNullOrBlank()) throw IOException("Empty redirect location from GitHub.")
                currentUrl = URL(parsed, loc).toString()
                continue
            }
            return resp
        }
        throw IOException("Too many redirects downloading update.")
    }

    companion object {
        private const val TAG = "GitHubAppUpdater"
        private const val MAX_REDIRECTS = 6
        private const val MAX_RELEASE_JSON_BYTES = 1024 * 1024
        private const val MAX_SHA256_BYTES = 64 * 1024
        private const val PROGRESS_STEP_BYTES = 128L * 1024L
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        internal fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { b -> String.format(Locale.US, "%02x", b) }
        }

        fun defaultHttpOpener(appVersion: String): UpdateHttpOpener = UpdateHttpOpener { url, accept ->
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "NavBeam/$appVersion (Android)")
                if (!accept.isNullOrBlank()) {
                    setRequestProperty("Accept", accept)
                }
                if (url.host.equals("api.github.com", ignoreCase = true)) {
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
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
            UpdateHttpResponse(
                statusCode = code,
                contentLength = conn.contentLengthLong,
                locationHeader = conn.getHeaderField("Location"),
                contentType = conn.contentType,
                bodyStream = stream,
                closeAction = { conn.disconnect() },
            )
        }
    }
}
