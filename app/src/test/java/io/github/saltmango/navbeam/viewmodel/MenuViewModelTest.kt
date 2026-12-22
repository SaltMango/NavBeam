package io.github.saltmango.navbeam.viewmodel

import io.github.saltmango.navbeam.core.map.DashStylePreference
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import android.content.Intent
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.diagnostics.DiagLogStore
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.nav.voice.VoiceMode
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.update.GitHubRelease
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

@OptIn(ExperimentalCoroutinesApi::class)
class MenuViewModelTest {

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

    private class FakeSettingsPort : MenuSettingsPort {
        var autoConnectState = true
        var screenOffState = true
        var keepAwakeState = true
        var joystickCallAnswerState = false
        var dashPhoneStatusState = true
        var showFuelRangeOnDashState = false
        var showGpsSpeedOnDashState = false
        var dashCallerState = false
        var dashCallCardState = false
        var dashActionEchoState = true
        var unitsState = "Kilometres"
        var bikeNameState = "Himalayan"
        var modeState = MapProviderMode.DIRECTIONS
        var selectedKey: String? = null
        val keys = mutableMapOf<MapProviderMode, String>()
        var setApiKeyResult = true
        var applyCount = 0
        var verifyCalls = 0
        var verifyResult: (MapProviderMode, String) -> RouteOutcome = { _, _ ->
            RouteOutcome.Success(
                Route(
                    geometry = listOf(
                        io.github.saltmango.navbeam.core.GeoPoint(12.9716, 77.5946),
                        io.github.saltmango.navbeam.core.GeoPoint(12.9726, 77.5956),
                    ),
                    maneuvers = emptyList(),
                    totalMeters = 150.0,
                    totalSeconds = 20.0,
                    cumulative = doubleArrayOf(0.0, 150.0),
                )
            )
        }
        var routeColorState = "Laser Purple"
        var customColorState = "#FF00FF"
        var routeWidthState = 8f
        override val voiceMode = MutableStateFlow(VoiceMode.TONE)
        var mediaGranted = false

        override fun getAutoConnect(): Boolean = autoConnectState
        override fun setAutoConnect(value: Boolean) { autoConnectState = value }
        override fun getScreenOff(): Boolean = screenOffState
        override fun setScreenOff(value: Boolean) { screenOffState = value }
        override fun getKeepAwake(): Boolean = keepAwakeState
        override fun setKeepAwake(value: Boolean) { keepAwakeState = value }
        override fun getJoystickCallAnswerEnabled(): Boolean = joystickCallAnswerState
        override fun setJoystickCallAnswerEnabled(value: Boolean) { joystickCallAnswerState = value }
        override fun getDashPhoneStatusEnabled(): Boolean = dashPhoneStatusState
        override fun setDashPhoneStatusEnabled(value: Boolean) { dashPhoneStatusState = value }
        override fun getShowFuelRangeOnDash(): Boolean = showFuelRangeOnDashState
        override fun setShowFuelRangeOnDash(value: Boolean) { showFuelRangeOnDashState = value }
        override fun getShowGpsSpeedOnDash(): Boolean = showGpsSpeedOnDashState
        override fun setShowGpsSpeedOnDash(value: Boolean) { showGpsSpeedOnDashState = value }
        override fun getDashCallerEnabled(): Boolean = dashCallerState
        override fun setDashCallerEnabled(value: Boolean) { dashCallerState = value }
        override fun getDashCallCardEnabled(): Boolean = dashCallCardState
        override fun setDashCallCardEnabled(value: Boolean) { dashCallCardState = value }
        override fun getDashActionEchoEnabled(): Boolean = dashActionEchoState
        override fun setDashActionEchoEnabled(value: Boolean) { dashActionEchoState = value }
        override fun getUnits(): String = unitsState
        override fun setUnits(value: String) { unitsState = value }
        override fun getBikeName(): String = bikeNameState
        override fun setBikeName(value: String) { bikeNameState = value }
        override fun getMapProviderMode(): MapProviderMode = modeState
        override fun setMapProviderMode(mode: MapProviderMode) {
            selectedKey = keys[mode]
            modeState = mode
        }
        override fun getApiKey(mode: MapProviderMode): String = keys[mode].orEmpty()
        override fun setApiKey(mode: MapProviderMode, value: String): Boolean {
            if (!setApiKeyResult) return false
            keys[mode] = value
            return true
        }
        override fun applyMapsKey() { applyCount++ }
        override fun hasRequiredMapsKey(): Boolean = !modeState.requiresGoogleKey || !keys[modeState].isNullOrBlank()
        override fun requiresApiKey(mode: MapProviderMode) = mode.requiresGoogleKey

        override suspend fun verifyApiKey(mode: MapProviderMode, key: String): RouteOutcome {
            verifyCalls++
            return verifyResult(mode, key)
        }
        override fun maskKey(key: String): String = if (key.isBlank()) "" else "AIza••"
        private var storedDashStyle = DashStylePreference.Auto
        override fun getDashStyle() = storedDashStyle
        override fun setDashStyle(value: DashStylePreference) { storedDashStyle = value }
        private var storedOsmMapTheme: OsmMapTheme? = null
        override fun getOsmMapTheme(): OsmMapTheme? = storedOsmMapTheme
        override fun setOsmMapTheme(value: OsmMapTheme?) { storedOsmMapTheme = value }
        override fun getRouteColor(): String = routeColorState
        override fun setRouteColor(value: String) { routeColorState = value }
        override fun getCustomRouteColorHex(): String = customColorState
        override fun setCustomRouteColorHex(value: String) { customColorState = value }
        private var routeAnimatedState = true
        override fun getRouteLineWidth(): Float = routeWidthState
        override fun setRouteLineWidth(value: Float) { routeWidthState = value }
        override fun isRouteLineAnimated(): Boolean = routeAnimatedState
        override fun setRouteLineAnimated(value: Boolean) { routeAnimatedState = value }
        private var storedRouteOptions = RouteOptions()
        override fun getRouteOptions(): RouteOptions = storedRouteOptions
        override fun setRouteOptions(options: RouteOptions) { storedRouteOptions = options }
        override fun setVoiceMode(mode: VoiceMode) { voiceMode.value = mode }
        override fun isMediaAccessGranted(): Boolean = mediaGranted
        override fun mediaAccessSettingsIntent(): Intent = Intent()
        override fun appVersionName(): String = "1.3.4"
    }

    private class FakeDiagPort : MenuDiagnosticsPort {
        var currentSummary = DiagLogStore.DiagSummary(fileCount = 3, crashCount = 1, rideCount = 2, totalBytes = 4096)
        var cleared = false
        override fun summary(): DiagLogStore.DiagSummary = currentSummary
        override fun prepareGitHubIssue(): Pair<String, String?> = "https://github.com/SaltMango/NavBeam/issues/new" to "Downloads/NavBeam/diag.zip"
        override fun openGitHubIssue(url: String): Boolean = true
        override fun shareZipIntent(): Intent = Intent()
        override fun clearLogs(): Int {
            cleared = true
            currentSummary = DiagLogStore.DiagSummary(0, 0, 0, 0L)
            return 3
        }
    }

    @Test
    fun offlineMapStylePersistsThroughMenuRefresh() {
        val settings = FakeSettingsPort()
        val vm = MenuViewModel(settings, FakeDiagPort(), MutableStateFlow(DashProfile()),
            testDispatchers(mainRule.dispatcher))
        assertEquals(DashStylePreference.Auto, vm.uiState.value.dashStyle)
        vm.setDashStyle(DashStylePreference.Night)
        vm.refreshState()
        assertEquals(DashStylePreference.Night, settings.getDashStyle())
        assertEquals(DashStylePreference.Night, vm.uiState.value.dashStyle)
    }

    @Test
    fun osmMapThemePersistsThroughRefreshAndResetsWhenDashStyleChanges() {
        val settings = FakeSettingsPort()
        val vm = MenuViewModel(settings, FakeDiagPort(), MutableStateFlow(DashProfile()),
            testDispatchers(mainRule.dispatcher))
        assertNull(vm.uiState.value.osmMapTheme)

        vm.setOsmMapTheme(OsmMapTheme.TONER)
        vm.refreshState()
        assertEquals(OsmMapTheme.TONER, settings.getOsmMapTheme())
        assertEquals(OsmMapTheme.TONER, vm.uiState.value.osmMapTheme)

        vm.setDashStyle(DashStylePreference.Day)
        assertNull(settings.getOsmMapTheme())
        assertNull(vm.uiState.value.osmMapTheme)
    }

    @Test
    fun osmMapThemeRestoresAcrossFreshViewModelRestart() {
        val settings = FakeSettingsPort()
        val firstSessionVm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        firstSessionVm.setOsmMapTheme(OsmMapTheme.DASH_NIGHT)

        val restartedSessionVm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )
        assertEquals(OsmMapTheme.DASH_NIGHT, restartedSessionVm.uiState.value.osmMapTheme)
    }

    @Test
    fun `saving api key applies metadata and updates masked ui state`() {
        val settings = FakeSettingsPort()
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        assertFalse(vm.uiState.value.hasRequiredMapsKey)
        vm.saveApiKey(MapProviderMode.ROUTES, "  AIzaSy1234567890  ", alsoSelectMode = true)

        assertEquals(MapProviderMode.ROUTES, vm.uiState.value.mapProviderMode)
        assertEquals("AIzaSy1234567890", vm.uiState.value.routesApiKey)
        assertEquals("AIzaSy1234567890", settings.selectedKey)
        assertEquals("AIza••", vm.uiState.value.maskedApiKeys[MapProviderMode.ROUTES])
        assertTrue(vm.uiState.value.hasRequiredMapsKey)
        assertEquals(1, settings.applyCount)
    }

    @Test
    fun `clearDiagLogs clears store and refreshes summary`() = runTest {
        val diag = FakeDiagPort()
        val vm = MenuViewModel(
            settings = FakeSettingsPort(),
            diagnostics = diag,
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        vm.refreshDiagSummary()
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.diagSummary.fileCount)

        vm.clearDiagLogs()
        advanceUntilIdle()
        assertTrue(diag.cleared)
        assertEquals(0, vm.uiState.value.diagSummary.fileCount)
    }

    @Test
    fun `cycleVoiceMode steps off, tone, full`() {
        val settings = FakeSettingsPort()
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        assertEquals(VoiceMode.TONE, vm.uiState.value.voiceMode)
        vm.cycleVoiceMode()
        assertEquals(VoiceMode.FULL, vm.uiState.value.voiceMode)
        vm.cycleVoiceMode()
        assertEquals(VoiceMode.OFF, vm.uiState.value.voiceMode)
        vm.cycleVoiceMode()
        assertEquals(VoiceMode.TONE, vm.uiState.value.voiceMode)
    }

    @Test
    fun `downloadedZonesFlow updates menu ui state for osm zone readiness`() = runTest {
        val settings = FakeSettingsPort()
        val zonesFlow = MutableStateFlow(emptySet<io.github.saltmango.navbeam.nav.offline.InstalledZone>())
        val southern = io.github.saltmango.navbeam.nav.offline.InstalledZone(
            key = io.github.saltmango.navbeam.nav.offline.ZoneKey("india", "southern-zone"),
            countryName = "India",
            name = "Southern Zone",
            coverage = "Kerala, Tamil Nadu",
            version = "india-2026-12",
            sha256 = "a".repeat(64),
            pmtilesFile = "southern-zone.pmtiles",
            poiFile = "southern-zone.poi",
            rd5Count = 15,
            bbox = null,
            totalBytes = 512L,
            downloadedAtMs = 1_700_000_000_000L,
        )
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
            downloadedZonesFlow = zonesFlow,
        )

        advanceUntilIdle()
        assertTrue(vm.uiState.value.downloadedZones.isEmpty())

        zonesFlow.value = setOf(southern)
        advanceUntilIdle()
        assertEquals(
            setOf(southern),
            vm.uiState.value.downloadedZones,
        )
    }

    @Test
    fun `verifyAndSaveApiKey saves and selects mode only when verification succeeds`() = runTest {
        val settings = FakeSettingsPort()
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        var verifiedCallbackCalled = false
        vm.verifyAndSaveApiKey(MapProviderMode.ROUTES, "  AIzaSyWorkingKey1234  ") {
            verifiedCallbackCalled = true
        }
        advanceUntilIdle()

        assertTrue(verifiedCallbackCalled)
        assertEquals(1, settings.verifyCalls)
        assertEquals(MapProviderMode.ROUTES, vm.uiState.value.mapProviderMode)
        assertEquals("AIzaSyWorkingKey1234", vm.uiState.value.routesApiKey)
        assertTrue(vm.uiState.value.hasRequiredMapsKey)
        assertEquals(null, vm.uiState.value.apiKeyVerifyingMode)
        assertEquals(null, vm.uiState.value.apiKeyVerifyError)
    }

    @Test
    fun `verifyAndSaveApiKey surfaces error and does not save when verification fails`() = runTest {
        val settings = FakeSettingsPort().apply {
            modeState = MapProviderMode.OSM
            verifyResult = { _, _ ->
                RouteOutcome.Failure(RouteError.REQUEST_DENIED, "API key not valid.")
            }
        }
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        var verifiedCallbackCalled = false
        vm.verifyAndSaveApiKey(MapProviderMode.DIRECTIONS, "AIzaSyInvalidKey0000") {
            verifiedCallbackCalled = true
        }
        advanceUntilIdle()

        assertFalse(verifiedCallbackCalled)
        assertEquals(1, settings.verifyCalls)
        assertEquals(MapProviderMode.OSM, vm.uiState.value.mapProviderMode)
        assertEquals("", vm.uiState.value.directionsApiKey)
        assertEquals(null, vm.uiState.value.apiKeyVerifyingMode)
        assertEquals("API key not valid.", vm.uiState.value.apiKeyVerifyError)

        vm.clearApiKeyVerifyError()
        assertEquals(null, vm.uiState.value.apiKeyVerifyError)
    }

    @Test
    fun `verifyAndSaveApiKey rejects blank input without hitting network verifier`() {
        val settings = FakeSettingsPort()
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        vm.verifyAndSaveApiKey(MapProviderMode.DIRECTIONS, "   ")
        assertEquals(0, settings.verifyCalls)
        assertTrue(vm.uiState.value.apiKeyVerifyError?.contains("Directions") == true)
    }

    @Test
    fun `saveApiKey and verifyAndSaveApiKey do not report saved when persistence fails`() = runTest {
        val settings = FakeSettingsPort().apply { setApiKeyResult = false }
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        assertFalse(vm.saveApiKey(MapProviderMode.DIRECTIONS, "AIzaSyWillFailEncrypt"))
        assertEquals("", vm.uiState.value.directionsApiKey)
        assertFalse(vm.uiState.value.hasRequiredMapsKey)

        var verifiedCallbackCalled = false
        vm.verifyAndSaveApiKey(MapProviderMode.DIRECTIONS, "AIzaSyVerifiedButEncryptFails") {
            verifiedCallbackCalled = true
        }
        advanceUntilIdle()

        assertFalse(verifiedCallbackCalled)
        assertEquals("", vm.uiState.value.directionsApiKey)
        assertFalse(vm.uiState.value.hasRequiredMapsKey)
        assertTrue(vm.uiState.value.apiKeyVerifyError?.contains("failed to save", ignoreCase = true) == true)
    }

    @Test
    fun `clearing api key via saveApiKey resets key state and readiness`() {
        val settings = FakeSettingsPort().apply {
            modeState = MapProviderMode.DIRECTIONS
            keys[MapProviderMode.DIRECTIONS] = "AIzaSyExistingKey123"
        }
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        assertTrue(vm.uiState.value.hasRequiredMapsKey)
        assertTrue(vm.saveApiKey(MapProviderMode.DIRECTIONS, "", alsoSelectMode = false))
        assertEquals("", vm.uiState.value.directionsApiKey)
        assertEquals("", vm.uiState.value.maskedApiKeys[MapProviderMode.DIRECTIONS])
        assertFalse(vm.uiState.value.hasRequiredMapsKey)
    }

    @Test
    fun `notification access request shows disclosure before launching settings`() = runTest {
        val settings = FakeSettingsPort()
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )
        val events = mutableListOf<MenuEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events.add(it) }
        }

        assertFalse(vm.uiState.value.showNotificationAccessDisclosure)

        vm.requestNotificationAccessSettings()
        assertTrue(vm.uiState.value.showNotificationAccessDisclosure)
        assertTrue(events.isEmpty())

        vm.dismissNotificationAccessDisclosure()
        assertFalse(vm.uiState.value.showNotificationAccessDisclosure)
        assertTrue(events.isEmpty())

        vm.requestNotificationAccessSettings()
        assertTrue(vm.uiState.value.showNotificationAccessDisclosure)

        vm.confirmNotificationAccessSettings()
        assertFalse(vm.uiState.value.showNotificationAccessDisclosure)
        assertEquals(1, events.size)
        assertTrue(events.single() is MenuEvent.LaunchIntent)

        job.cancel()
    }

    @Test
    fun routeAvoidOptionsPersistThroughMenuRefresh() {
        val settings = FakeSettingsPort()
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        assertEquals(RouteOptions(), vm.uiState.value.routeOptions)

        vm.setAvoidTolls(true)
        vm.setAvoidHighways(true)
        vm.setAvoidFerries(true)
        vm.setTravelMode(RouteTravelMode.CAR)
        vm.refreshState()

        val expected = RouteOptions(
            avoidTolls = true,
            avoidHighways = true,
            avoidFerries = true,
            travelMode = RouteTravelMode.CAR,
        )
        assertEquals(expected, settings.getRouteOptions())
        assertEquals(expected, vm.uiState.value.routeOptions)
    }

    @Test
    fun routeLineAnimatedPersistsThroughMenuRefresh() {
        val settings = FakeSettingsPort()
        val vm = MenuViewModel(
            settings = settings,
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        assertTrue(vm.uiState.value.routeLineAnimated)

        vm.setRouteLineAnimated(false)
        assertFalse(vm.uiState.value.routeLineAnimated)
        assertFalse(settings.isRouteLineAnimated())

        vm.refreshState()
        assertFalse(vm.uiState.value.routeLineAnimated)

        vm.setRouteLineAnimated(true)
        assertTrue(vm.uiState.value.routeLineAnimated)
        assertTrue(settings.isRouteLineAnimated())
    }

    @Test
    fun appUpdateDialogTriggersCheckPersistsAutoCheckAndRoutesInstallPermission() = runTest {
        val fakeUpdatePort = object : AppUpdatePort {
            override val state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
            var autoCheck = false
            var canInstall = false
            var checkCalls = 0
            var launchedInstallPath: String? = null
            override fun currentVersionName(): String = "1.3.4"
            override fun getAutoCheckUpdates(): Boolean = autoCheck
            override fun setAutoCheckUpdates(enabled: Boolean) { autoCheck = enabled }
            override fun getSkippedUpdateTag(): String = ""
            override fun setSkippedUpdateTag(tag: String) {}
            override fun checkForUpdates() { checkCalls++ }
            override fun downloadUpdate(release: GitHubRelease) {}
            override fun cancelDownload() {}
            override fun dismissError() {}
            override fun canInstallPackages(): Boolean = canInstall
            override fun installPermissionSettingsIntent(forActivityResult: Boolean): Intent =
                Intent("test.INSTALL_PERM")
            override fun fallbackInstallPermissionSettingsIntent(forActivityResult: Boolean): Intent =
                Intent("test.INSTALL_PERM_FALLBACK")
            override fun launchInstall(apkPath: String): Boolean {
                launchedInstallPath = apkPath
                return true
            }
            override fun openReleaseUrl(url: String): Boolean = true
        }

        val vm = MenuViewModel(
            settings = FakeSettingsPort(),
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
            updatePort = fakeUpdatePort,
        )
        val events = mutableListOf<MenuEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events.add(it) }
        }

        assertFalse(vm.uiState.value.showUpdateDialog)
        vm.openUpdateDialog()
        assertTrue(vm.uiState.value.showUpdateDialog)
        assertEquals(1, fakeUpdatePort.checkCalls)

        // Enabling auto-check while install permission is missing shows disclosure dialog.
        vm.setAutoCheckUpdates(true)
        assertTrue(vm.uiState.value.autoCheckUpdates)
        assertTrue(fakeUpdatePort.autoCheck)
        assertTrue(vm.uiState.value.showInstallPermissionDisclosure)
        assertTrue(events.isEmpty())

        vm.confirmInstallPermissionSettings()
        assertFalse(vm.uiState.value.showInstallPermissionDisclosure)
        assertEquals(1, events.size)
        assertTrue(events.last() is MenuEvent.RequestInstallPermission)

        // Without package install permission, emits RequestInstallPermission and remembers APK path.
        vm.installUpdate("/cache/updates/NavBeam-v1.3.5.apk")
        assertEquals(2, events.size)
        assertTrue(events.last() is MenuEvent.RequestInstallPermission)
        assertEquals(null, fakeUpdatePort.launchedInstallPath)

        // Returning from settings with permission granted resumes pending install automatically.
        fakeUpdatePort.canInstall = true
        vm.onInstallPermissionResult()
        assertTrue(vm.uiState.value.canInstallUpdates)
        assertEquals("/cache/updates/NavBeam-v1.3.5.apk", fakeUpdatePort.launchedInstallPath)

        // Direct install when already granted launches APK installer immediately.
        fakeUpdatePort.launchedInstallPath = null
        vm.installUpdate("/cache/updates/NavBeam-v1.3.6.apk")
        assertEquals("/cache/updates/NavBeam-v1.3.6.apk", fakeUpdatePort.launchedInstallPath)

        vm.dismissUpdateDialog()
        assertFalse(vm.uiState.value.showUpdateDialog)
        job.cancel()
    }

    @Test
    fun `openPermissionsDialog and dismissPermissionsDialog update ui state`() {
        val vm = MenuViewModel(
            settings = FakeSettingsPort(),
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        assertFalse(vm.uiState.value.showPermissionsDialog)
        vm.openPermissionsDialog()
        assertTrue(vm.uiState.value.showPermissionsDialog)
        vm.dismissPermissionsDialog()
        assertFalse(vm.uiState.value.showPermissionsDialog)
    }

    @Test
    fun `downloadUpdate auto-triggers install or permission request once download settles`() = runTest {
        val release = GitHubRelease(
            tagName = "v1.3.5",
            versionName = "1.3.5",
            name = "NavBeam v1.3.5",
            body = "Notes",
            htmlUrl = "https://github.com/SaltMango/NavBeam/releases/tag/v1.3.5",
            publishedAt = "2026-12-20T10:00:00Z",
            apkAsset = io.github.saltmango.navbeam.update.ReleaseAsset(
                "NavBeam-v1.3.5.apk",
                "https://github.com/SaltMango/NavBeam/releases/download/v1.3.5/NavBeam-v1.3.5.apk",
                1024L,
            ),
        )
        val fakeUpdatePort = object : AppUpdatePort {
            override val state = MutableStateFlow<AppUpdateState>(AppUpdateState.Available(release))
            var canInstall = false
            var launchInstallCalls = 0
            var lastInstalledPath: String? = null
            override fun currentVersionName(): String = "1.3.4"
            override fun getAutoCheckUpdates(): Boolean = false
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
            override fun installPermissionSettingsIntent(forActivityResult: Boolean): Intent =
                Intent("test.INSTALL_PERM")
            override fun fallbackInstallPermissionSettingsIntent(forActivityResult: Boolean): Intent =
                Intent("test.INSTALL_PERM_FALLBACK")
            override fun launchInstall(apkPath: String): Boolean {
                launchInstallCalls++
                lastInstalledPath = apkPath
                return true
            }
            override fun openReleaseUrl(url: String): Boolean = true
        }

        val vm = MenuViewModel(
            settings = FakeSettingsPort(),
            diagnostics = FakeDiagPort(),
            activeProfile = MutableStateFlow(DashProfile()),
            dispatchers = testDispatchers(mainRule.dispatcher),
            updatePort = fakeUpdatePort,
        )
        val events = mutableListOf<MenuEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { events.add(it) }
        }

        // Single click on downloadUpdate while permission is missing prompts permission once ReadyToInstall arrives.
        vm.downloadUpdate(release)
        advanceUntilIdle()
        fakeUpdatePort.state.value = AppUpdateState.ReadyToInstall(release, "/cache/updates/NavBeam-v1.3.5.apk", true)
        advanceUntilIdle()

        assertEquals(1, events.count { it is MenuEvent.RequestInstallPermission })
        assertEquals(0, fakeUpdatePort.launchInstallCalls)

        // Granting permission resumes install automatically.
        fakeUpdatePort.canInstall = true
        vm.onInstallPermissionResult()
        assertEquals(1, fakeUpdatePort.launchInstallCalls)
        assertEquals("/cache/updates/NavBeam-v1.3.5.apk", fakeUpdatePort.lastInstalledPath)

        // A later ReadyToInstall (e.g. from user cancelling system dialog) does not loop installUpdate.
        fakeUpdatePort.state.value = AppUpdateState.Installing(release, "/cache/updates/NavBeam-v1.3.5.apk", true)
        advanceUntilIdle()
        fakeUpdatePort.state.value = AppUpdateState.ReadyToInstall(release, "/cache/updates/NavBeam-v1.3.5.apk", true)
        advanceUntilIdle()
        assertEquals(1, fakeUpdatePort.launchInstallCalls)

        job.cancel()
    }
}
