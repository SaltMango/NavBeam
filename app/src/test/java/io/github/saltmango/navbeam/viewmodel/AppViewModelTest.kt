package io.github.saltmango.navbeam.viewmodel

import android.content.Intent
import android.net.Uri
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.ImportedProfilePayload
import io.github.saltmango.navbeam.dash.profile.UrlSafetyPolicy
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
import java.io.File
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
        override fun isOnboarded(): Boolean = onboardedState
        override fun setOnboarded(value: Boolean) { onboardedState = value }
        override fun isProfileSkipped(): Boolean = skippedState
        override fun setProfileSkipped(value: Boolean) { skippedState = value }
        override fun getTheme(): String = themeState
        override fun setTheme(value: String) { themeState = value }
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

    private class FakeUpdatePort : AppUpdatePort {
        var latest: UpdateCandidate? = null
        var offer = true
        var downloadResult: File? = File("update.apk")
        var installResult = true
        var releasesPageOpened = false
        override fun fetchLatest(): UpdateCandidate? = latest
        override fun shouldOffer(candidate: UpdateCandidate): Boolean = offer
        override fun download(candidate: UpdateCandidate, onProgress: (Float) -> Unit): File? {
            onProgress(0.5f)
            return downloadResult
        }
        override fun install(file: File): Boolean = installResult
        override fun openReleasesPage() { releasesPageOpened = true }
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

    private fun createVm(
        prefs: FakePrefs = FakePrefs(),
        importPort: FakeImportPort = FakeImportPort(),
        crashPort: FakeCrashPort = FakeCrashPort(),
        updatePort: FakeUpdatePort = FakeUpdatePort(),
        systemPort: FakeSystemPort = FakeSystemPort(),
        activeProfile: MutableStateFlow<DashProfile> = MutableStateFlow(DashProfile()),
    ) = AppViewModel(
        preferences = prefs,
        importPort = importPort,
        crashPort = crashPort,
        updatePort = updatePort,
        systemPort = systemPort,
        activeProfile = activeProfile,
        dispatchers = testDispatchers(mainRule.dispatcher),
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
    fun `update check offers newer build and opens releases page if download fails`() = runTest {
        val updatePort = FakeUpdatePort().apply {
            latest = UpdateCandidate(
                versionName = "1.4.0",
                title = "v1.4.0",
                notes = "Bug fixes",
                apkUrl = "https://github.com/SaltMango/NavBeam/releases/download/v1.4.0/app.apk",
                apkSize = 1024L,
                sha256 = "",
            )
            downloadResult = null
        }
        val vm = createVm(updatePort = updatePort)

        vm.checkForUpdates()
        advanceUntilIdle()
        val offered = vm.updatePromptState.value as UpdatePromptState.Available
        assertEquals("1.4.0", offered.candidate.versionName)

        vm.downloadAndInstallUpdate()
        advanceUntilIdle()
        val afterFail = vm.updatePromptState.value as UpdatePromptState.Available
        assertFalse(afterFail.downloading)
        assertTrue(afterFail.failed)
        assertTrue(updatePort.releasesPageOpened)

        vm.dismissUpdate()
        assertEquals(UpdatePromptState.Idle, vm.updatePromptState.value)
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
}
