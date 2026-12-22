package io.github.saltmango.navbeam.viewmodel

import android.content.Intent
import android.net.Uri
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.ImportedProfilePayload
import io.github.saltmango.navbeam.dash.profile.UrlSafetyPolicy
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.update.GitHubRelease
import io.github.saltmango.navbeam.update.ReleaseAsset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.net.URL

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTest {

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

    private fun testDispatchers(d: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = d
        override val io: CoroutineDispatcher = d
        override val default: CoroutineDispatcher = d
        override val location: CoroutineDispatcher = d
        override val rendering: CoroutineDispatcher = d
        override val encoder: CoroutineDispatcher = d
        override val networking: CoroutineDispatcher = d
    }

    private class FakePrefs : AppPreferencesPort {
        var onboardedState = false
        var skippedState = false
        var themeState = "System"
        var nonLocationPermissionsPromptShownState = false
        override fun isOnboarded(): Boolean = onboardedState
        override fun setOnboarded(value: Boolean) { onboardedState = value }
        override fun isProfileSkipped(): Boolean = skippedState
        override fun setProfileSkipped(value: Boolean) { skippedState = value }
        override fun getTheme(): String = themeState
        override fun setTheme(value: String) { themeState = value }
        override fun isNonLocationPermissionsPromptShown(): Boolean = nonLocationPermissionsPromptShownState
        override fun setNonLocationPermissionsPromptShown(value: Boolean) {
            nonLocationPermissionsPromptShownState = value
        }
    }

    private class FakeImportPort : AppProfileImportPort {
        var nextResult: Result<ImportedProfilePayload> = Result.failure(IllegalStateException("unused"))
        override fun uriDisplayLabel(uri: Uri): String = "test.navbeam"
        override suspend fun importFromUri(uri: Uri): Result<ImportedProfilePayload> = nextResult
        override fun validateAndNormalizeUrl(rawUrl: String): Result<URL> =
            UrlSafetyPolicy.validateAndNormalizeUrl(rawUrl)
    }

    private class FakeCrashPort : AppCrashReportPort {
        var pending: CrashReportUiState? = null
        var promptedId: String? = null
        var openedGitHub = false
        var launchedShare = false
        override fun findPendingCrash(): CrashReportUiState? = pending
        override fun markCrashPrompted(crashId: String) { promptedId = crashId }
        override fun prepareGitHubIssueUrl(crashId: String): String = "https://github.com/SaltMango/NavBeam/issues/new"
        override fun prepareShareZipIntent(crashId: String): Intent = Intent()
        override fun openGitHubIssue(url: String): Boolean { openedGitHub = true; return true }
        override fun launchIntent(intent: Intent): Boolean { launchedShare = true; return true }
    }

    private class FakeSystemPort : AppSystemPort {
        var batteryIgnored = false
        var shouldPromptBattery = true
        var markedBatteryAsked = false
        var batteryModalNeverShow = false
        var wifiEnabled = true
        var locationEnabled = true
        val loggedScreens = mutableListOf<String>()
        override fun isIgnoringBatteryOptimizations(): Boolean = batteryIgnored
        override fun shouldPromptBatteryExemption(): Boolean = shouldPromptBattery
        override fun markBatteryExemptionAsked() { markedBatteryAsked = true }
        override fun isBatteryOptimizationModalNeverShow(): Boolean = batteryModalNeverShow
        override fun setBatteryOptimizationModalNeverShow(value: Boolean) { batteryModalNeverShow = value }
        override fun batteryExemptionIntent(): Intent = Intent()
        override fun appSettingsIntent(): Intent = Intent()
        override fun isWifiEnabled(): Boolean = wifiEnabled
        override fun wifiPanelIntent(): Intent = Intent()
        override fun areLocationProvidersEnabled(): Boolean = locationEnabled
        override fun requestCurrentLocation(onLocation: (Double, Double) -> Unit) {}
        override fun logScreen(route: String) { loggedScreens.add(route) }
        override fun openExternalUrl(url: String): Boolean = true
    }

    private class FakeUpdatePort : AppUpdatePort {
        override val state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
        var autoCheck = false
        var skippedTag = ""
        var checkCalls = 0
        var nextStateOnCheck: AppUpdateState = AppUpdateState.UpToDate("1.3.4", 0L)
        override fun currentVersionName(): String = "1.3.4"
        override fun getAutoCheckUpdates(): Boolean = autoCheck
        override fun setAutoCheckUpdates(enabled: Boolean) { autoCheck = enabled }
        override fun getSkippedUpdateTag(): String = skippedTag
        override fun setSkippedUpdateTag(tag: String) { skippedTag = tag }
        override fun checkForUpdates() {
            checkCalls++
            state.value = nextStateOnCheck
        }
        override fun downloadUpdate(release: GitHubRelease) {}
        override fun cancelDownload() {}
        override fun dismissError() {}
        override fun canInstallPackages(): Boolean = true
        override fun installPermissionSettingsIntent(forActivityResult: Boolean): Intent = Intent()
        override fun launchInstall(apkPath: String): Boolean = true
        override fun openReleaseUrl(url: String): Boolean = true
    }

    private fun createVm(
        prefs: FakePrefs = FakePrefs(),
        importPort: FakeImportPort = FakeImportPort(),
        crashPort: FakeCrashPort = FakeCrashPort(),
        systemPort: FakeSystemPort = FakeSystemPort(),
        activeProfile: MutableStateFlow<DashProfile> = MutableStateFlow(DashProfile()),
        updatePort: AppUpdatePort = NoOpAppUpdatePort,
    ) = AppViewModel(
        preferences = prefs,
        importPort = importPort,
        crashPort = crashPort,
        systemPort = systemPort,
        activeProfile = activeProfile,
        dispatchers = testDispatchers(mainRule.dispatcher),
        updatePort = updatePort,
    )

    @Test
    fun `resolveStartDestination routes through login, profile setup, and home`() {
        val prefs = FakePrefs()
        val profile = MutableStateFlow(DashProfile())
        val vm = createVm(prefs = prefs, activeProfile = profile)

        assertEquals("login", vm.resolveStartDestination("login", "profile_setup", "home"))

        vm.skipProfileSetup()
        assertTrue(prefs.onboardedState)
        assertTrue(prefs.skippedState)
        assertEquals("home", vm.resolveStartDestination("login", "profile_setup", "home"))

        prefs.skippedState = false
        assertEquals("profile_setup", vm.resolveStartDestination("login", "profile_setup", "home"))

        profile.value = DashProfile(id = "himalayan_450", name = "Himalayan 450")
        assertEquals("home", vm.resolveStartDestination("login", "profile_setup", "home"))
    }

    @Test
    fun `continueFromLogin skips profile setup when profile is already loaded`() {
        val prefs = FakePrefs()
        val profile = MutableStateFlow(DashProfile(id = "standard_k1g", name = "Standard K1G"))
        val vm = createVm(prefs = prefs, activeProfile = profile)

        val next = vm.continueFromLogin("profile_setup", "home")

        assertEquals("home", next)
        assertTrue(prefs.onboardedState)
        assertFalse(prefs.skippedState)
        assertEquals("home", vm.resolveStartDestination("login", "profile_setup", "home"))
    }

    @Test
    fun `continueFromLogin routes to profile setup when no profile is loaded`() {
        val prefs = FakePrefs()
        val profile = MutableStateFlow(DashProfile())
        val vm = createVm(prefs = prefs, activeProfile = profile)

        val next = vm.continueFromLogin("profile_setup", "home")

        assertEquals("profile_setup", next)
        assertFalse(prefs.onboardedState)
        assertFalse(prefs.skippedState)
    }

    @Test
    fun `prepareProfileUrlImport converts valid github blob url without network`() {
        val vm = createVm()
        vm.prepareProfileUrlImport("https://github.com/SaltMango/NavBeam/blob/main/DashProfile.json")
        val state = vm.incomingProfileImport.value as IncomingProfileImportState.UrlPrompt
        assertEquals("raw.githubusercontent.com", state.targetHost)
        assertTrue(state.normalizedUrl.startsWith("https://raw.githubusercontent.com/"))

        vm.clearIncomingProfileImport()
        assertEquals(IncomingProfileImportState.Idle, vm.incomingProfileImport.value)
    }

    @Test
    fun `crash report flow supports finding and reporting or dismissing`() = runTest {
        val crashPort = FakeCrashPort().apply {
            pending = CrashReportUiState(id = "crash-1.log", summary = "IllegalStateException")
        }
        val vm = createVm(crashPort = crashPort)

        vm.checkPendingCrashReport()
        advanceUntilIdle()
        assertEquals("crash-1.log", vm.pendingCrashReport.value?.id)

        vm.reportCrashOnGitHub()
        advanceUntilIdle()
        assertEquals("crash-1.log", crashPort.promptedId)
        assertTrue(crashPort.openedGitHub)
        assertNull(vm.pendingCrashReport.value)
    }

    @Test
    fun `consumeBatteryExemptionPromptIfNeeded only prompts once`() {
        val sys = FakeSystemPort()
        val vm = createVm(systemPort = sys)

        val intent = vm.consumeBatteryExemptionPromptIfNeeded()
        assertTrue(intent != null)
        assertTrue(sys.markedBatteryAsked)

        sys.shouldPromptBattery = false
        assertNull(vm.consumeBatteryExemptionPromptIfNeeded())
    }

    @Test
    fun `checkBatteryOptimizationModal shows modal when optimization active and not never-show`() {
        val sys = FakeSystemPort().apply {
            batteryIgnored = false
            batteryModalNeverShow = false
        }
        val vm = createVm(systemPort = sys)

        assertFalse(vm.showBatteryOptimizationModal.value)
        vm.checkBatteryOptimizationModal()
        assertTrue(vm.showBatteryOptimizationModal.value)

        vm.dismissBatteryOptimizationModal()
        assertFalse(vm.showBatteryOptimizationModal.value)
        assertFalse(sys.batteryModalNeverShow)

        // Calling again within same app session does not re-open once dismissed.
        vm.checkBatteryOptimizationModal()
        assertFalse(vm.showBatteryOptimizationModal.value)
    }

    @Test
    fun `neverShowBatteryOptimizationModal persists opt-out and suppresses future opens`() {
        val sys = FakeSystemPort().apply {
            batteryIgnored = false
            batteryModalNeverShow = false
        }
        val vm = createVm(systemPort = sys)

        vm.checkBatteryOptimizationModal()
        assertTrue(vm.showBatteryOptimizationModal.value)

        vm.neverShowBatteryOptimizationModal()
        assertFalse(vm.showBatteryOptimizationModal.value)
        assertTrue(sys.batteryModalNeverShow)

        // Simulating a subsequent app open with the same persisted flag.
        val nextSessionVm = createVm(systemPort = sys)
        nextSessionVm.checkBatteryOptimizationModal()
        assertFalse(nextSessionVm.showBatteryOptimizationModal.value)
    }

    @Test
    fun `checkBatteryOptimizationModal does not show when already ignoring battery optimizations`() {
        val sys = FakeSystemPort().apply {
            batteryIgnored = true
            batteryModalNeverShow = false
        }
        val vm = createVm(systemPort = sys)

        vm.checkBatteryOptimizationModal()
        assertFalse(vm.showBatteryOptimizationModal.value)
    }

    @Test
    fun `refreshSystemReadiness dismisses modal and emits toast once when enabled`() = runTest {
        val sys = FakeSystemPort().apply {
            batteryIgnored = false
            batteryModalNeverShow = false
        }
        val vm = createVm(systemPort = sys)
        val events = mutableListOf<AppEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events.add(it) }
        }

        vm.checkBatteryOptimizationModal()
        assertTrue(vm.showBatteryOptimizationModal.value)

        // Still disabled: no toast yet
        vm.refreshSystemReadiness()
        assertTrue(events.isEmpty())

        // Enabled now: dismisses modal and emits success toast once
        sys.batteryIgnored = true
        vm.refreshSystemReadiness()
        assertTrue(vm.batteryOptimizationIgnored.value)
        assertFalse(vm.showBatteryOptimizationModal.value)
        assertEquals(listOf(AppEvent.ShowToast("Background running enabled")), events)

        // Subsequent refreshes do not re-emit
        vm.refreshSystemReadiness()
        assertEquals(1, events.size)
        job.cancel()
    }

    @Test
    fun `checkUpdatesOnLaunchIfEnabled respects opt-in and skipped version`() = runTest {
        val sampleRelease = GitHubRelease(
            tagName = "v1.3.5",
            versionName = "1.3.5",
            name = "NavBeam v1.3.5",
            body = "Fixes",
            htmlUrl = "https://github.com/SaltMango/NavBeam/releases/tag/v1.3.5",
            publishedAt = "2026-12-20T10:00:00Z",
            apkAsset = ReleaseAsset("NavBeam-v1.3.5.apk", "https://github.com/SaltMango/NavBeam/releases/download/v1.3.5/NavBeam-v1.3.5.apk", 1024L),
        )

        val disabledPort = FakeUpdatePort().apply {
            autoCheck = false
            nextStateOnCheck = AppUpdateState.Available(sampleRelease)
        }
        val vmDisabled = createVm(updatePort = disabledPort)
        vmDisabled.checkUpdatesOnLaunchIfEnabled()
        advanceUntilIdle()
        assertEquals(0, disabledPort.checkCalls)
        assertFalse(vmDisabled.showStartupUpdatePrompt.value)

        val enabledPort = FakeUpdatePort().apply {
            autoCheck = true
            nextStateOnCheck = AppUpdateState.Available(sampleRelease)
        }
        val vmEnabled = createVm(updatePort = enabledPort)
        vmEnabled.checkUpdatesOnLaunchIfEnabled()
        advanceUntilIdle()
        assertEquals(1, enabledPort.checkCalls)
        assertTrue(vmEnabled.showStartupUpdatePrompt.value)

        vmEnabled.skipStartupUpdateVersion("v1.3.5")
        assertFalse(vmEnabled.showStartupUpdatePrompt.value)
        assertEquals("v1.3.5", enabledPort.skippedTag)

        // Next session ignores skipped release tag.
        val nextSessionPort = FakeUpdatePort().apply {
            autoCheck = true
            skippedTag = "v1.3.5"
            nextStateOnCheck = AppUpdateState.Available(sampleRelease)
        }
        val nextSessionVm = createVm(updatePort = nextSessionPort)
        nextSessionVm.checkUpdatesOnLaunchIfEnabled()
        advanceUntilIdle()
        assertFalse(nextSessionVm.showStartupUpdatePrompt.value)
    }

    @Test
    fun `checkFirstTimePermissionsModal opens only on first launch and persists dismissal`() {
        val prefs = FakePrefs()
        val vm = createVm(prefs = prefs)

        assertFalse(vm.showFirstTimePermissionsModal.value)
        assertTrue(vm.checkFirstTimePermissionsModal())
        assertTrue(vm.showFirstTimePermissionsModal.value)

        vm.dismissFirstTimePermissionsModal()
        assertFalse(vm.showFirstTimePermissionsModal.value)
        assertTrue(prefs.nonLocationPermissionsPromptShownState)

        // Subsequent session does not open the first-time modal again.
        val nextSessionVm = createVm(prefs = prefs)
        assertFalse(nextSessionVm.checkFirstTimePermissionsModal())
        assertFalse(nextSessionVm.showFirstTimePermissionsModal.value)
    }

    @Test
    fun `downloadStartupUpdate auto-triggers install or permission request once download completes`() = runTest {
        val sampleRelease = GitHubRelease(
            tagName = "v1.3.5",
            versionName = "1.3.5",
            name = "NavBeam v1.3.5",
            body = "Fixes",
            htmlUrl = "https://github.com/SaltMango/NavBeam/releases/tag/v1.3.5",
            publishedAt = "2026-12-20T10:00:00Z",
            apkAsset = ReleaseAsset(
                "NavBeam-v1.3.5.apk",
                "https://github.com/SaltMango/NavBeam/releases/download/v1.3.5/NavBeam-v1.3.5.apk",
                1024L,
            ),
        )
        val updatePort = object : AppUpdatePort {
            override val state = MutableStateFlow<AppUpdateState>(AppUpdateState.Available(sampleRelease))
            var canInstall = false
            var launchCalls = 0
            var launchedPath: String? = null
            override fun currentVersionName(): String = "1.3.4"
            override fun getAutoCheckUpdates(): Boolean = true
            override fun setAutoCheckUpdates(enabled: Boolean) {}
            override fun getSkippedUpdateTag(): String = ""
            override fun setSkippedUpdateTag(tag: String) {}
            override fun checkForUpdates() {}
            override fun downloadUpdate(release: GitHubRelease) {
                state.value = AppUpdateState.Downloading(release, 512L, 1024L)
            }
            override fun cancelDownload() {}
            override fun dismissError() {}
            override fun canInstallPackages(): Boolean = canInstall
            override fun installPermissionSettingsIntent(forActivityResult: Boolean): Intent = Intent("test.PERM")
            override fun launchInstall(apkPath: String): Boolean {
                launchCalls++
                launchedPath = apkPath
                return true
            }
            override fun openReleaseUrl(url: String): Boolean = true
        }
        val vm = createVm(updatePort = updatePort)
        val events = mutableListOf<AppEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events.add(it) }
        }

        vm.downloadStartupUpdate(sampleRelease)
        advanceUntilIdle()
        updatePort.state.value = AppUpdateState.ReadyToInstall(sampleRelease, "/cache/updates/NavBeam-v1.3.5.apk", true)
        advanceUntilIdle()

        assertEquals(1, events.count { it is AppEvent.RequestInstallPermission })
        assertEquals(0, updatePort.launchCalls)

        updatePort.canInstall = true
        vm.onStartupInstallPermissionResult()
        assertEquals(1, updatePort.launchCalls)
        assertEquals("/cache/updates/NavBeam-v1.3.5.apk", updatePort.launchedPath)

        job.cancel()
    }
}
