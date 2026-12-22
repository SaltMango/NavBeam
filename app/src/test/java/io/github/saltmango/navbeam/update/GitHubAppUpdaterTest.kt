package io.github.saltmango.navbeam.update

import android.content.pm.PackageInstaller
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class GitHubAppUpdaterTest {

    @get:Rule
    val tmp = TemporaryFolder()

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
        override fun monotonicNanos(): Long = 123_456L
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { b -> String.format(Locale.US, "%02x", b) }

    private fun releaseJson(
        tag: String,
        apkName: String = "NavBeam-$tag.apk",
        apkSize: Long = 16L,
        apkUrl: String = "https://github.com/SaltMango/NavBeam/releases/download/$tag/$apkName",
        shaUrl: String? = "https://github.com/SaltMango/NavBeam/releases/download/$tag/$apkName.sha256",
    ): String {
        val shaAssetJson = if (shaUrl != null) {
            """,
                {
                  "name": "$apkName.sha256",
                  "size": 90,
                  "browser_download_url": "$shaUrl"
                }"""
        } else {
            ""
        }
        return """
            {
              "tag_name": "$tag",
              "name": "NavBeam $tag",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-20T10:00:00Z",
              "html_url": "https://github.com/SaltMango/NavBeam/releases/tag/$tag",
              "body": "Release notes for $tag",
              "assets": [
                {
                  "name": "$apkName",
                  "size": $apkSize,
                  "browser_download_url": "$apkUrl"
                }$shaAssetJson
              ]
            }
        """.trimIndent()
    }

    @Test
    fun `checkForUpdates emits UpToDate when remote version matches current`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val json = releaseJson(tag = "v1.3.4")
        val updater = GitHubAppUpdater(
            updatesDir = tmp.newFolder("updates"),
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { _, _ ->
                val bytes = json.toByteArray(Charsets.UTF_8)
                UpdateHttpResponse(200, bytes.size.toLong(), null, "application/json", ByteArrayInputStream(bytes))
            },
        )

        updater.checkForUpdates()
        advanceUntilIdle()

        val state = updater.state.value
        assertTrue(state is AppUpdateState.UpToDate)
        assertEquals("1.3.4", (state as AppUpdateState.UpToDate).currentVersion)
        scope.cancel()
    }

    @Test
    fun `checkForUpdates emits Error on HTTP 403 rate limit`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updater = GitHubAppUpdater(
            updatesDir = tmp.newFolder("updates"),
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { _, _ ->
                UpdateHttpResponse(403, 0L, null, "application/json", null)
            },
        )

        updater.checkForUpdates()
        advanceUntilIdle()

        val state = updater.state.value
        assertTrue(state is AppUpdateState.Error)
        assertTrue((state as AppUpdateState.Error).message.contains("rate limit", ignoreCase = true))
        scope.cancel()
    }

    @Test
    fun `downloadUpdate follows GitHub redirect verifies sha256 and caches verified APK`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val apkBytes = "FAKE_APK_PAYLOAD_1234567890".toByteArray(Charsets.UTF_8)
        val apkSha = sha256(apkBytes)
        val json = releaseJson(tag = "v1.3.5", apkSize = apkBytes.size.toLong())

        val opener = UpdateHttpOpener { url, _ ->
            when (url.toString()) {
                GitHubReleaseParser.LATEST_RELEASE_API_URL -> {
                    val b = json.toByteArray(Charsets.UTF_8)
                    UpdateHttpResponse(200, b.size.toLong(), null, "application/json", ByteArrayInputStream(b))
                }
                "https://github.com/SaltMango/NavBeam/releases/download/v1.3.5/NavBeam-v1.3.5.apk" -> {
                    UpdateHttpResponse(
                        statusCode = 302,
                        contentLength = 0L,
                        locationHeader = "https://objects.githubusercontent.com/assets/NavBeam-v1.3.5.apk",
                        contentType = null,
                        bodyStream = null,
                    )
                }
                "https://objects.githubusercontent.com/assets/NavBeam-v1.3.5.apk" -> {
                    UpdateHttpResponse(200, apkBytes.size.toLong(), null, "application/vnd.android.package-archive", ByteArrayInputStream(apkBytes))
                }
                "https://github.com/SaltMango/NavBeam/releases/download/v1.3.5/NavBeam-v1.3.5.apk.sha256" -> {
                    val b = "$apkSha  NavBeam-v1.3.5.apk\n".toByteArray(Charsets.UTF_8)
                    UpdateHttpResponse(200, b.size.toLong(), null, "text/plain", ByteArrayInputStream(b))
                }
                else -> UpdateHttpResponse(404, 0L, null, null, null)
            }
        }

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = opener,
            apkPackageValidator = { true },
        )

        updater.checkForUpdates()
        advanceUntilIdle()
        val available = updater.state.value as AppUpdateState.Available

        updater.downloadUpdate(available.release)
        advanceUntilIdle()

        val ready = updater.state.value as AppUpdateState.ReadyToInstall
        assertTrue(ready.sha256Verified)
        assertTrue(File(ready.apkPath).isFile)
        assertEquals(apkBytes.size.toLong(), File(ready.apkPath).length())

        // Subsequent check reuses the already verified cached APK.
        val secondUpdater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = opener,
            apkPackageValidator = { true },
        )
        secondUpdater.checkForUpdates()
        advanceUntilIdle()
        assertTrue(secondUpdater.state.value is AppUpdateState.ReadyToInstall)
        scope.cancel()
    }

    @Test
    fun `downloadUpdate blocks non-GitHub redirect and deletes partial files`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val json = releaseJson(tag = "v1.3.5", apkSize = 10L, shaUrl = null)

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { url, _ ->
                if (url.toString() == GitHubReleaseParser.LATEST_RELEASE_API_URL) {
                    val b = json.toByteArray(Charsets.UTF_8)
                    UpdateHttpResponse(200, b.size.toLong(), null, "application/json", ByteArrayInputStream(b))
                } else {
                    UpdateHttpResponse(302, 0L, "https://evil.example.com/bad.apk", null, null)
                }
            },
        )

        updater.checkForUpdates()
        advanceUntilIdle()
        val available = updater.state.value as AppUpdateState.Available

        updater.downloadUpdate(available.release)
        advanceUntilIdle()

        val state = updater.state.value as AppUpdateState.Error
        assertTrue(state.message.contains("Blocked", ignoreCase = true))
        assertEquals(0, updatesDir.listFiles()?.size ?: 0)
        scope.cancel()
    }

    @Test
    fun `downloadUpdate rejects sha256 mismatch and cleans up file`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val apkBytes = "APK_DATA".toByteArray(Charsets.UTF_8)
        val wrongSha = "0".repeat(64)
        val json = releaseJson(tag = "v1.3.5", apkSize = apkBytes.size.toLong())

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { url, _ ->
                when {
                    url.toString() == GitHubReleaseParser.LATEST_RELEASE_API_URL -> {
                        val b = json.toByteArray(Charsets.UTF_8)
                        UpdateHttpResponse(200, b.size.toLong(), null, "application/json", ByteArrayInputStream(b))
                    }
                    url.toString().endsWith(".apk") -> {
                        UpdateHttpResponse(200, apkBytes.size.toLong(), null, "application/octet-stream", ByteArrayInputStream(apkBytes))
                    }
                    else -> {
                        val b = "$wrongSha  NavBeam-v1.3.5.apk\n".toByteArray(Charsets.UTF_8)
                        UpdateHttpResponse(200, b.size.toLong(), null, "text/plain", ByteArrayInputStream(b))
                    }
                }
            },
        )

        updater.checkForUpdates()
        advanceUntilIdle()
        val available = updater.state.value as AppUpdateState.Available

        updater.downloadUpdate(available.release)
        advanceUntilIdle()

        val state = updater.state.value as AppUpdateState.Error
        assertTrue(state.message.contains("SHA-256", ignoreCase = true))
        assertEquals(0, updatesDir.listFiles()?.size ?: 0)
        scope.cancel()
    }

    @Test
    fun `downloadUpdate rejects invalid APK package and cleans up file`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val apkBytes = "NOT_A_VALID_APK".toByteArray(Charsets.UTF_8)
        val json = releaseJson(tag = "v1.3.5", apkSize = apkBytes.size.toLong(), shaUrl = null)

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { url, _ ->
                if (url.toString() == GitHubReleaseParser.LATEST_RELEASE_API_URL) {
                    val b = json.toByteArray(Charsets.UTF_8)
                    UpdateHttpResponse(200, b.size.toLong(), null, "application/json", ByteArrayInputStream(b))
                } else {
                    UpdateHttpResponse(200, apkBytes.size.toLong(), null, "application/octet-stream", ByteArrayInputStream(apkBytes))
                }
            },
            apkPackageValidator = { false },
        )

        updater.checkForUpdates()
        advanceUntilIdle()
        val available = updater.state.value as AppUpdateState.Available

        updater.downloadUpdate(available.release)
        advanceUntilIdle()

        val state = updater.state.value as AppUpdateState.Error
        assertTrue(state.message.contains("valid NavBeam APK", ignoreCase = true))
        assertEquals(0, updatesDir.listFiles()?.size ?: 0)
        scope.cancel()
    }

    @Test
    fun `cancelDownload restores Available state and removes partial file`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val json = releaseJson(tag = "v1.3.5", apkSize = 100L, shaUrl = null)
        val release = GitHubReleaseParser.parseLatestRelease(json)

        val slowStream = object : InputStream() {
            var calls = 0
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                calls++
                if (calls == 1) {
                    b[off] = 0x50
                    return 1
                }
                // Let test cancel before next chunk completes
                return 1
            }
        }

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { _, _ ->
                UpdateHttpResponse(200, 100L, null, "application/octet-stream", slowStream)
            },
        )

        updater.downloadUpdate(release)
        updater.cancelDownload()
        advanceUntilIdle()

        assertEquals(AppUpdateState.Available(release), updater.state.value)
        assertFalse(File(updatesDir, "NavBeam-v1.3.5.apk.part").exists())
        scope.cancel()
    }

    @Test
    fun `installUpdate commits session and transitions to UpToDate on Succeeded event`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val apkBytes = "VALID_APK_BYTES".toByteArray(Charsets.UTF_8)
        val apkSha = sha256(apkBytes)
        val json = releaseJson(tag = "v1.3.5", apkSize = apkBytes.size.toLong())
        val installEvents = MutableSharedFlow<ApkInstallEvent>(extraBufferCapacity = 8)
        var installedFile: File? = null
        var currentVersion = "1.3.4"

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { currentVersion },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { url, _ ->
                when {
                    url.toString() == GitHubReleaseParser.LATEST_RELEASE_API_URL -> {
                        val b = json.toByteArray(Charsets.UTF_8)
                        UpdateHttpResponse(200, b.size.toLong(), null, "application/json", ByteArrayInputStream(b))
                    }
                    url.toString().endsWith(".apk") -> {
                        UpdateHttpResponse(200, apkBytes.size.toLong(), null, "application/octet-stream", ByteArrayInputStream(apkBytes))
                    }
                    else -> {
                        val b = "$apkSha  NavBeam-v1.3.5.apk\n".toByteArray(Charsets.UTF_8)
                        UpdateHttpResponse(200, b.size.toLong(), null, "text/plain", ByteArrayInputStream(b))
                    }
                }
            },
            apkPackageValidator = { true },
            apkInstallExecutor = { file ->
                installedFile = file
                Result.success(Unit)
            },
            installEvents = installEvents,
        )

        updater.checkForUpdates()
        advanceUntilIdle()
        val release = (updater.state.value as AppUpdateState.Available).release
        updater.downloadUpdate(release)
        advanceUntilIdle()

        val ready = updater.state.value as AppUpdateState.ReadyToInstall
        assertTrue(updater.installUpdate(ready.apkPath))
        assertTrue(updater.state.value is AppUpdateState.Installing)

        // Calling installUpdate for a non-matching path while not ReadyToInstall is ignored,
        // while duplicate calls while Installing stay Installing.
        assertTrue(updater.installUpdate(ready.apkPath))

        advanceUntilIdle()
        assertEquals(ready.apkPath, installedFile?.absolutePath)

        // Unrelated APK path events must be ignored.
        installEvents.emit(ApkInstallEvent.Cancelled("/tmp/other.apk"))
        advanceUntilIdle()
        assertTrue(updater.state.value is AppUpdateState.Installing)

        currentVersion = "1.3.5"
        installEvents.emit(ApkInstallEvent.Succeeded(ready.apkPath))
        advanceUntilIdle()

        val upToDate = updater.state.value as AppUpdateState.UpToDate
        assertEquals("1.3.5", upToDate.currentVersion)
        assertEquals(0, updatesDir.listFiles()?.size ?: 0)
        scope.cancel()
    }

    @Test
    fun `installUpdate restores ReadyToInstall on PendingUserAction or Cancelled events`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val apkBytes = "VALID_APK_BYTES".toByteArray(Charsets.UTF_8)
        val json = releaseJson(tag = "v1.3.5", apkSize = apkBytes.size.toLong(), shaUrl = null)
        val installEvents = MutableSharedFlow<ApkInstallEvent>(extraBufferCapacity = 8)

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { url, _ ->
                if (url.toString() == GitHubReleaseParser.LATEST_RELEASE_API_URL) {
                    val b = json.toByteArray(Charsets.UTF_8)
                    UpdateHttpResponse(200, b.size.toLong(), null, "application/json", ByteArrayInputStream(b))
                } else {
                    UpdateHttpResponse(200, apkBytes.size.toLong(), null, "application/octet-stream", ByteArrayInputStream(apkBytes))
                }
            },
            apkPackageValidator = { true },
            apkInstallExecutor = { Result.success(Unit) },
            installEvents = installEvents,
        )

        updater.checkForUpdates()
        advanceUntilIdle()
        updater.downloadUpdate((updater.state.value as AppUpdateState.Available).release)
        advanceUntilIdle()
        val ready = updater.state.value as AppUpdateState.ReadyToInstall

        assertTrue(updater.installUpdate(ready.apkPath))
        advanceUntilIdle()
        installEvents.emit(ApkInstallEvent.PendingUserAction(ready.apkPath))
        advanceUntilIdle()
        assertEquals(ready, updater.state.value)

        assertTrue(updater.installUpdate(ready.apkPath))
        advanceUntilIdle()
        installEvents.emit(ApkInstallEvent.Cancelled(ready.apkPath))
        advanceUntilIdle()
        assertEquals(ready, updater.state.value)
        scope.cancel()
    }

    @Test
    fun `installUpdate surfaces executor and receiver failures and dismissError restores cached APK`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val apkBytes = "VALID_APK_BYTES".toByteArray(Charsets.UTF_8)
        val json = releaseJson(tag = "v1.3.5", apkSize = apkBytes.size.toLong(), shaUrl = null)
        val installEvents = MutableSharedFlow<ApkInstallEvent>(extraBufferCapacity = 8)
        var shouldFailExecutor = true

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { url, _ ->
                if (url.toString() == GitHubReleaseParser.LATEST_RELEASE_API_URL) {
                    val b = json.toByteArray(Charsets.UTF_8)
                    UpdateHttpResponse(200, b.size.toLong(), null, "application/json", ByteArrayInputStream(b))
                } else {
                    UpdateHttpResponse(200, apkBytes.size.toLong(), null, "application/octet-stream", ByteArrayInputStream(apkBytes))
                }
            },
            apkPackageValidator = { true },
            apkInstallExecutor = {
                if (shouldFailExecutor) Result.failure(IOException("Session commit refused"))
                else Result.success(Unit)
            },
            installEvents = installEvents,
        )

        // Calling installUpdate before ReadyToInstall returns false.
        assertFalse(updater.installUpdate("/nonexistent.apk"))

        updater.checkForUpdates()
        advanceUntilIdle()
        updater.downloadUpdate((updater.state.value as AppUpdateState.Available).release)
        advanceUntilIdle()
        val ready = updater.state.value as AppUpdateState.ReadyToInstall

        assertTrue(updater.installUpdate(ready.apkPath))
        advanceUntilIdle()
        val execErr = updater.state.value as AppUpdateState.Error
        assertEquals("Session commit refused", execErr.message)

        updater.dismissError()
        assertEquals(ready, updater.state.value)

        shouldFailExecutor = false
        assertTrue(updater.installUpdate(ready.apkPath))
        advanceUntilIdle()
        installEvents.emit(ApkInstallEvent.Failed(ready.apkPath, "Signing key mismatch"))
        advanceUntilIdle()
        val eventErr = updater.state.value as AppUpdateState.Error
        assertEquals("Signing key mismatch", eventErr.message)

        updater.dismissError()
        assertEquals(ready, updater.state.value)
        scope.cancel()
    }

    @Test
    fun `checkForUpdates cleans stale cached APKs when already UpToDate`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        File(updatesDir, "NavBeam-v1.3.4.apk").writeText("old apk")
        File(updatesDir, "NavBeam-v1.3.4.apk.verified").writeText("marker")
        val json = releaseJson(tag = "v1.3.4")

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { _, _ ->
                val bytes = json.toByteArray(Charsets.UTF_8)
                UpdateHttpResponse(200, bytes.size.toLong(), null, "application/json", ByteArrayInputStream(bytes))
            },
        )

        updater.checkForUpdates()
        advanceUntilIdle()

        assertTrue(updater.state.value is AppUpdateState.UpToDate)
        assertEquals(0, updatesDir.listFiles()?.size ?: 0)
        scope.cancel()
    }

    @Test
    fun `formatFailureMessage describes PackageInstaller failure statuses clearly`() {
        assertTrue(
            AppUpdateInstallReceiver
                .formatFailureMessage(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE")
                .contains("signing key mismatch", ignoreCase = true)
        )
        assertTrue(
            AppUpdateInstallReceiver
                .formatFailureMessage(PackageInstaller.STATUS_FAILURE_STORAGE, null)
                .contains("storage", ignoreCase = true)
        )
        assertTrue(
            AppUpdateInstallReceiver
                .formatFailureMessage(PackageInstaller.STATUS_FAILURE_BLOCKED, null)
                .contains("blocked", ignoreCase = true)
        )
        assertTrue(
            AppUpdateInstallReceiver
                .formatFailureMessage(PackageInstaller.STATUS_FAILURE_INVALID, null)
                .contains("invalid", ignoreCase = true)
        )
        assertTrue(
            AppUpdateInstallReceiver
                .formatFailureMessage(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, null)
                .contains("incompatible", ignoreCase = true)
        )
        assertEquals(
            "Custom OEM message",
            AppUpdateInstallReceiver.formatFailureMessage(PackageInstaller.STATUS_FAILURE, "Custom OEM message"),
        )
        assertTrue(
            AppUpdateInstallReceiver
                .formatFailureMessage(PackageInstaller.STATUS_FAILURE, "   ")
                .contains("code ${PackageInstaller.STATUS_FAILURE}")
        )
    }

    @Test
    fun `downloadUpdate with autoInstall transitions directly to Installing when permission granted`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val apkBytes = "AUTO_INSTALL_APK".toByteArray(Charsets.UTF_8)
        val apkSha = sha256(apkBytes)
        val json = releaseJson(tag = "v1.3.5", apkSize = apkBytes.size.toLong())
        val installEvents = MutableSharedFlow<ApkInstallEvent>(extraBufferCapacity = 8)
        val seenStates = mutableListOf<AppUpdateState>()
        var installedFile: File? = null

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { url, _ ->
                when {
                    url.toString() == GitHubReleaseParser.LATEST_RELEASE_API_URL -> {
                        val b = json.toByteArray(Charsets.UTF_8)
                        UpdateHttpResponse(200, b.size.toLong(), null, "application/json", ByteArrayInputStream(b))
                    }
                    url.toString().endsWith(".apk") -> {
                        UpdateHttpResponse(200, apkBytes.size.toLong(), null, "application/octet-stream", ByteArrayInputStream(apkBytes))
                    }
                    else -> {
                        val b = "$apkSha  NavBeam-v1.3.5.apk\n".toByteArray(Charsets.UTF_8)
                        UpdateHttpResponse(200, b.size.toLong(), null, "text/plain", ByteArrayInputStream(b))
                    }
                }
            },
            apkPackageValidator = { true },
            apkInstallExecutor = { file ->
                installedFile = file
                Result.success(Unit)
            },
            canInstallPackages = { true },
            installEvents = installEvents,
        )

        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            updater.state.collect { seenStates.add(it) }
        }

        updater.checkForUpdates()
        advanceUntilIdle()
        val release = (updater.state.value as AppUpdateState.Available).release

        updater.downloadUpdate(release, autoInstall = true)
        advanceUntilIdle()

        assertTrue(updater.state.value is AppUpdateState.Installing)
        assertFalse(seenStates.any { it is AppUpdateState.ReadyToInstall })
        assertTrue(installedFile?.isFile == true)

        // Subsequent call with cached verified APK also goes straight to Installing.
        installEvents.emit(ApkInstallEvent.Cancelled(installedFile!!.absolutePath))
        advanceUntilIdle()
        assertTrue(updater.state.value is AppUpdateState.ReadyToInstall)

        installedFile = null
        updater.downloadUpdate(release, autoInstall = true)
        advanceUntilIdle()
        assertTrue(updater.state.value is AppUpdateState.Installing)
        assertTrue(installedFile?.isFile == true)

        collector.cancel()
        scope.cancel()
    }

    @Test
    fun `downloadUpdate with autoInstall falls back to ReadyToInstall when install permission missing`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val updatesDir = tmp.newFolder("updates")
        val apkBytes = "PERM_MISSING_APK".toByteArray(Charsets.UTF_8)
        val json = releaseJson(tag = "v1.3.5", apkSize = apkBytes.size.toLong(), shaUrl = null)
        var installCalls = 0

        val updater = GitHubAppUpdater(
            updatesDir = updatesDir,
            currentVersionProvider = { "1.3.4" },
            scope = scope,
            dispatchers = testDispatchers(dispatcher),
            timeSource = fixedTimeSource,
            httpOpener = { url, _ ->
                if (url.toString() == GitHubReleaseParser.LATEST_RELEASE_API_URL) {
                    val b = json.toByteArray(Charsets.UTF_8)
                    UpdateHttpResponse(200, b.size.toLong(), null, "application/json", ByteArrayInputStream(b))
                } else {
                    UpdateHttpResponse(200, apkBytes.size.toLong(), null, "application/octet-stream", ByteArrayInputStream(apkBytes))
                }
            },
            apkPackageValidator = { true },
            apkInstallExecutor = {
                installCalls++
                Result.success(Unit)
            },
            canInstallPackages = { false },
        )

        updater.checkForUpdates()
        advanceUntilIdle()
        val release = (updater.state.value as AppUpdateState.Available).release

        updater.downloadUpdate(release, autoInstall = true)
        advanceUntilIdle()

        assertTrue(updater.state.value is AppUpdateState.ReadyToInstall)
        assertEquals(0, installCalls)
        scope.cancel()
    }
}
