package io.github.saltmango.navbeam.dash.coordinator

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.location.Location
import android.net.Network
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.MotionProfile
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.link.DashState
import io.github.saltmango.navbeam.dash.link.DashTransport
import io.github.saltmango.navbeam.dash.link.DashWifiConfig
import io.github.saltmango.navbeam.dash.link.DashWifiPort
import io.github.saltmango.navbeam.dash.link.WifiConnStatus
import io.github.saltmango.navbeam.dash.link.WifiState
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import io.github.saltmango.navbeam.dash.protocol.DashTestProfiles
import io.github.saltmango.navbeam.nav.location.LocationProvider
import io.github.saltmango.navbeam.nav.location.LocationTracker
import io.github.saltmango.navbeam.nav.voice.VoiceManager
import io.github.saltmango.navbeam.rides.Ride
import io.github.saltmango.navbeam.rides.RideRepository
import io.github.saltmango.navbeam.rides.RideStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class DashModeMutualExclusionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        DashProfileRepository.resetForTest()
    }

    private class FakeTimeSource : TimeSource {
        var nowMs = 10_000L
        override fun wallTimeMs(): Long = nowMs
        override fun monotonicNanos(): Long = nowMs * 1_000_000L
    }

    private class FakeDashWifiPort : DashWifiPort {
        var wifiEnabled = true
        val wifiEnabledFlow = MutableStateFlow(true)
        override val isWifiEnabledFlow: Flow<Boolean> = wifiEnabledFlow
        val _state = MutableStateFlow(WifiState())
        override val state: StateFlow<WifiState> = _state.asStateFlow()
        override var network: Network? = null
        override var onSsidResolved: ((String) -> Unit)? = null
        override var onNetworkLost: ((Network) -> Unit)? = null
        override var onNetworkAvailable: (() -> Unit)? = null
        var connectCalls = 0
        var disconnectCalls = 0

        override fun isWifiEnabled(): Boolean = wifiEnabled

        override fun connect(ssid: String, password: String, prefixMatch: Boolean) {
            connectCalls++
            _state.value = WifiState(status = WifiConnStatus.CONNECTED, ssid = ssid.ifBlank { "TEST_BIKE" })
            onNetworkAvailable?.invoke()
        }

        override fun findDashSsid(prefix: String): String? = null

        override fun disconnect() {
            disconnectCalls++
            _state.value = WifiState()
        }
    }

    private class FakeDashTransport : DashTransport {
        val incoming = Channel<ByteArray?>(Channel.UNLIMITED)
        var silenced = false
        override fun send(data: ByteArray) = Unit
        override fun sendRtp(data: ByteArray, length: Int) = Unit
        override fun getAndResetMetrics(): Triple<Int, Int, Int> = Triple(0, 0, 0)
        override fun setReceiveTimeout(ms: Int) = Unit
        override suspend fun receive(): ByteArray? = incoming.receive()
        override fun boundTo(lost: Any?): Boolean = false
        override fun networkLost() {
            silenced = true
        }
        override fun isSilenced(): Boolean = silenced
        override fun close() {
            incoming.close()
        }
    }

    private class FakeRideStore : RideStore {
        private val items = mutableListOf<Ride>()
        override fun rides(): List<Ride> = items.toList()
        override fun upsertRide(r: Ride) {
            items += r
        }
        override fun deleteRideBySid(sid: String): Int = 0
    }

    private class FakeContext : ContextWrapper(null) {
        private val prefsByName = mutableMapOf<String, SharedPreferences>()

        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            prefsByName.getOrPut(name ?: "default") { InMemoryPrefs() }

        override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? = null

        override fun unregisterReceiver(receiver: BroadcastReceiver?) = Unit

        private class InMemoryPrefs : SharedPreferences {
            private val map = LinkedHashMap<String, Any?>()
            override fun getAll(): MutableMap<String, *> = HashMap(map)
            override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
            override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
            override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
            override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
            override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
            override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
            override fun contains(key: String?): Boolean = map.containsKey(key)
            override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
            override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
            override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
                private val pending = LinkedHashMap<String, Any?>()
                private var clearAll = false
                override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
                override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {}
                override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
                override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
                override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
                override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
                override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
                override fun clear() = apply { clearAll = true }
                override fun commit(): Boolean {
                    apply()
                    return true
                }
                override fun apply() {
                    if (clearAll) map.clear()
                    for ((k, v) in pending) if (v == null) map.remove(k) else map[k] = v
                }
            }
        }
    }

    private fun testDispatchers(dispatcher: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = dispatcher
        override val io: CoroutineDispatcher = dispatcher
        override val default: CoroutineDispatcher = dispatcher
        override val location: CoroutineDispatcher = dispatcher
        override val rendering: CoroutineDispatcher = dispatcher
        override val encoder: CoroutineDispatcher = dispatcher
        override val networking: CoroutineDispatcher = dispatcher
    }

    private fun seedTestProfile() {
        val base = DashTestProfiles.testProfile()
        val authNone = base.copy(protocol = base.protocol.copy(authType = "NONE"))
        DashProfileRepository.configureForTest(
            profilesDir = tempFolder.newFolder("profiles"),
            bundledSeeded = true,
        )
        DashProfileRepository.saveAndActivate(authNone).getOrThrow()
    }

    private fun createCoordinator(
        scope: TestScope,
        dispatcher: CoroutineDispatcher,
        wifi: FakeDashWifiPort,
        aaActive: () -> Boolean,
        debugPreviewEnabled: Boolean = false,
        onSetPreviewMode: (Boolean) -> Unit = {},
        onActiveControllerStart: () -> Unit = {},
        onTeardown: () -> Unit = {},
        startKeepAlive: () -> Unit = {},
        stopKeepAlive: () -> Unit = {},
        onVoiceAlert: (String) -> Unit = {},
        socketFactory: () -> DashTransport = { FakeDashTransport() },
    ): Pair<DashConnectionCoordinator, DashSession> {
        val ctx = FakeContext()
        val dispatchers = testDispatchers(dispatcher)
        val timeSource = FakeTimeSource()
        val session = DashSession(
            scope = scope.backgroundScope,
            profileProvider = { DashProfileRepository.activeProfile.value },
            dispatchers = dispatchers,
            timeSource = timeSource,
            socketFactory = { _, _, _ -> socketFactory() },
        )
        val noOpLocationProvider = object : LocationProvider {
            override val locations: Flow<Location> = kotlinx.coroutines.flow.emptyFlow()
            override fun start() = Unit
            override fun stop() = Unit
            override fun setProfile(profile: MotionProfile) = Unit
        }
        lateinit var coordinator: DashConnectionCoordinator
        coordinator = DashConnectionCoordinator(
            context = ctx,
            wifiManager = wifi,
            session = session,
            dashConfig = DashWifiConfig(ctx) { DashProfileRepository.activeProfile.value },
            locationTracker = LocationTracker(ctx, scope.backgroundScope, noOpLocationProvider),
            voiceManager = VoiceManager(ctx),
            rideRepo = RideRepository(FakeRideStore(), { _, _ -> null }, scope.backgroundScope, dispatchers),
            scope = scope.backgroundScope,
            dispatchers = dispatchers,
            timeSource = timeSource,
            onStartProjection = { coordinator.startProjection() },
            onStartActiveModeController = onActiveControllerStart,
            onTeardownPipeline = onTeardown,
            destinationNameProvider = { null },
            stopNamesProvider = { emptyList() },
            navTelemetryProvider = { NavigationTelemetryStats(0.0, 0, 0L, 0, 0) },
            onResetNavTelemetry = {},
            streamerMetricsProvider = { null },
            navModeProvider = { "Map" },
            streamQualityProvider = { "Balanced" },
            thermalThrottledProvider = { false },
            startKeepAlive = { startKeepAlive() },
            stopKeepAlive = { stopKeepAlive() },
            aaActiveProvider = aaActive,
            debugPreviewEnabled = debugPreviewEnabled,
            onSetPreviewMode = onSetPreviewMode,
            onVoiceAlert = onVoiceAlert,
        )
        coordinator.bind()
        return coordinator to session
    }

    @Test
    fun aaActiveBlocksAutoStartProjectionConnect_allowsPlainDashConnect_andBlocksStartProjection() = runTest {
        seedTestProfile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wifi = FakeDashWifiPort()
        var aaActive = true
        var activeControllerStarts = 0
        var teardowns = 0

        val (coordinator, session) = createCoordinator(
            scope = this,
            dispatcher = dispatcher,
            wifi = wifi,
            aaActive = { aaActive },
            onActiveControllerStart = { activeControllerStarts++ },
            onTeardown = { teardowns++ },
        )

        // Starting Map Stream directly via connect(autoStartProj = true) is blocked while AA is active.
        coordinator.connect(autoStartProj = true)
        assertEquals(0, wifi.connectCalls)
        assertFalse(coordinator.isMapStreamActive())
        assertFalse(coordinator.state.value.mapStreamActive)
        assertEquals(DashConnectionCoordinator.AA_ACTIVE_ERROR, coordinator.state.value.errorMessage)

        // Plain Dash Wi-Fi connection (no projection) remains allowed so AA receives card/joystick link.
        coordinator.connect(autoStartProj = false)
        assertEquals(1, wifi.connectCalls)
        assertFalse(coordinator.isMapStreamActive())
        assertNull(coordinator.state.value.errorMessage)

        advanceTimeBy(1_500.milliseconds)
        runCurrent()
        assertEquals(DashState.CONNECTED, session.state.value)
        assertEquals(LinkConnectionStage.CONNECTED, coordinator.state.value.stage)
        assertFalse(coordinator.isMapStreamActive())
        assertEquals(0, activeControllerStarts)

        // Starting projection on the connected dash link is still blocked while AA is active.
        coordinator.startProjection()
        assertFalse(coordinator.userWantsProjection)
        assertFalse(coordinator.isMapStreamActive())
        assertEquals(0, activeControllerStarts)
        assertEquals(DashConnectionCoordinator.AA_ACTIVE_ERROR, coordinator.state.value.errorMessage)

        // Once AA stops, clearing conflict error lets projection start normally and stopProjection clears it.
        aaActive = false
        coordinator.clearModeConflictError()
        assertNull(coordinator.state.value.errorMessage)

        coordinator.startProjection()
        assertTrue(coordinator.userWantsProjection)
        assertTrue(coordinator.isMapStreamActive())
        assertTrue(coordinator.state.value.mapStreamActive)
        assertEquals(1, activeControllerStarts)

        coordinator.stopProjection()
        assertFalse(coordinator.userWantsProjection)
        assertFalse(coordinator.isMapStreamActive())
        assertFalse(coordinator.state.value.mapStreamActive)
        assertTrue(teardowns >= 1)

        coordinator.disconnect()
    }

    @Test
    fun connectAutoStartPendingWifiMarksMapStreamActiveUntilStopProjection() = runTest {
        seedTestProfile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wifi = FakeDashWifiPort().apply {
            wifiEnabled = false
            wifiEnabledFlow.value = false
        }
        val (coordinator, _) = createCoordinator(
            scope = this,
            dispatcher = dispatcher,
            wifi = wifi,
            aaActive = { false },
        )

        coordinator.connect(autoStartProj = true)
        assertTrue(coordinator.state.value.needsWifiOn)
        assertTrue(coordinator.isMapStreamActive())
        assertTrue(coordinator.state.value.mapStreamActive)

        coordinator.stopProjection()
        assertFalse(coordinator.isMapStreamActive())
        assertFalse(coordinator.state.value.mapStreamActive)
    }

    @Test
    fun aaDrivingDashSessionToStreamingDoesNotReportMapStreamActive() = runTest {
        seedTestProfile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wifi = FakeDashWifiPort()
        var aaActive = true
        var activeControllerStarts = 0

        val (coordinator, session) = createCoordinator(
            scope = this,
            dispatcher = dispatcher,
            wifi = wifi,
            aaActive = { aaActive },
            onActiveControllerStart = { activeControllerStarts++ },
        )

        coordinator.connect(autoStartProj = false)
        advanceTimeBy(1_500.milliseconds)
        runCurrent()
        assertEquals(DashState.CONNECTED, session.state.value)

        session.enterNavigation(projection = true)
        advanceTimeBy(2_500.milliseconds)
        runCurrent()
        assertEquals(DashState.PROJECTING, session.state.value)
        assertFalse(coordinator.isMapStreamActive())

        session.startStreaming()
        runCurrent()
        assertEquals(DashState.STREAMING, session.state.value)
        assertFalse(coordinator.isMapStreamActive())
        assertFalse(coordinator.state.value.mapStreamActive)
        assertEquals(0, activeControllerStarts)

        coordinator.disconnect()
    }

    @Test
    fun startLocalPreview_isNoOpWhenDisabled() = runTest {
        seedTestProfile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wifi = FakeDashWifiPort()
        var previewCalls = 0
        var activeStarts = 0
        val (coordinator, _) = createCoordinator(
            scope = this,
            dispatcher = dispatcher,
            wifi = wifi,
            aaActive = { false },
            debugPreviewEnabled = false,
            onSetPreviewMode = { previewCalls++ },
            onActiveControllerStart = { activeStarts++ },
        )

        coordinator.startLocalPreview()
        runCurrent()

        assertEquals(LinkConnectionStage.OFFLINE, coordinator.state.value.stage)
        assertFalse(coordinator.state.value.isPreviewMode)
        assertFalse(coordinator.isMapStreamActive())
        assertEquals(0, previewCalls)
        assertEquals(0, activeStarts)
        assertEquals(0, wifi.connectCalls)
    }

    @Test
    fun startLocalPreview_isBlockedWhileAaActive() = runTest {
        seedTestProfile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wifi = FakeDashWifiPort()
        val previewEvents = mutableListOf<Boolean>()
        var activeStarts = 0
        val (coordinator, _) = createCoordinator(
            scope = this,
            dispatcher = dispatcher,
            wifi = wifi,
            aaActive = { true },
            debugPreviewEnabled = true,
            onSetPreviewMode = { previewEvents += it },
            onActiveControllerStart = { activeStarts++ },
        )

        coordinator.startLocalPreview()
        runCurrent()

        assertEquals(LinkConnectionStage.OFFLINE, coordinator.state.value.stage)
        assertFalse(coordinator.state.value.isPreviewMode)
        assertFalse(coordinator.isMapStreamActive())
        assertEquals(DashConnectionCoordinator.AA_ACTIVE_ERROR, coordinator.state.value.errorMessage)
        assertTrue(previewEvents.isEmpty())
        assertEquals(0, activeStarts)
        assertEquals(0, wifi.connectCalls)
    }

    @Test
    fun startLocalPreview_runsWithoutWifiOrKeepAlive_andExitsCleanlyOnStopOrConnect() = runTest {
        seedTestProfile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wifi = FakeDashWifiPort()
        val previewEvents = mutableListOf<Boolean>()
        var activeStarts = 0
        var teardowns = 0
        var keepAliveStarts = 0
        var keepAliveStops = 0
        val (coordinator, session) = createCoordinator(
            scope = this,
            dispatcher = dispatcher,
            wifi = wifi,
            aaActive = { false },
            debugPreviewEnabled = true,
            onSetPreviewMode = { previewEvents += it },
            onActiveControllerStart = { activeStarts++ },
            onTeardown = { teardowns++ },
            startKeepAlive = { keepAliveStarts++ },
            stopKeepAlive = { keepAliveStops++ },
        )

        coordinator.startLocalPreview()
        runCurrent()

        assertEquals(LinkConnectionStage.STREAMING, coordinator.state.value.stage)
        assertTrue(coordinator.state.value.isPreviewMode)
        assertTrue(coordinator.state.value.mapStreamActive)
        assertTrue(coordinator.isMapStreamActive())
        assertEquals(DashState.IDLE, session.state.value)
        assertEquals(0, wifi.connectCalls)
        assertTrue(wifi.disconnectCalls >= 1)
        assertEquals(0, keepAliveStarts)
        assertTrue(keepAliveStops >= 1)
        assertEquals(listOf(true), previewEvents)
        assertEquals(1, activeStarts)

        // Real startProjection() is ignored while preview mode owns the pipeline.
        coordinator.startProjection()
        assertEquals(1, activeStarts)
        assertEquals(0, keepAliveStarts)

        // stopProjection() leaves preview mode cleanly back to OFFLINE.
        coordinator.stopProjection()
        runCurrent()

        assertEquals(LinkConnectionStage.OFFLINE, coordinator.state.value.stage)
        assertFalse(coordinator.state.value.isPreviewMode)
        assertFalse(coordinator.state.value.mapStreamActive)
        assertFalse(coordinator.isMapStreamActive())
        assertEquals(listOf(true, false), previewEvents)
        assertTrue(teardowns >= 1)

        // Calling connect() during active preview mode exits preview mode before connecting Wi-Fi.
        coordinator.startLocalPreview()
        runCurrent()
        assertTrue(coordinator.state.value.isPreviewMode)

        coordinator.connect(autoStartProj = true)
        runCurrent()

        assertFalse(coordinator.state.value.isPreviewMode)
        assertEquals(listOf(true, false, true, false), previewEvents)
        assertEquals(1, wifi.connectCalls)
        assertEquals(1, keepAliveStarts)

        coordinator.disconnect()
    }

    @Test
    fun wifiOffMidSession_delaysVoiceAlertFiveSecondsAndSuppressesTransientDrop() = runTest {
        seedTestProfile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wifi = FakeDashWifiPort()
        val alerts = mutableListOf<String>()

        val (coordinator, _) = createCoordinator(
            scope = this,
            dispatcher = dispatcher,
            wifi = wifi,
            aaActive = { false },
            onVoiceAlert = { alerts += it },
        )

        coordinator.connect(autoStartProj = false)
        advanceTimeBy(1_500.milliseconds)
        runCurrent()

        // Transient drop (< 5 s) must not trigger a Wi-Fi-off voice alert.
        wifi.wifiEnabled = false
        wifi.wifiEnabledFlow.value = false
        advanceTimeBy(4_900.milliseconds)
        runCurrent()
        assertTrue(alerts.isEmpty())

        wifi.wifiEnabled = true
        wifi.wifiEnabledFlow.value = true
        advanceTimeBy(2_000.milliseconds)
        runCurrent()
        assertTrue(alerts.isEmpty())

        // Sustained drop (>= 5 s) fires the voice alert.
        wifi.wifiEnabled = false
        wifi.wifiEnabledFlow.value = false
        advanceTimeBy(4_900.milliseconds)
        runCurrent()
        assertTrue(alerts.isEmpty())

        advanceTimeBy(200.milliseconds)
        runCurrent()
        assertEquals(listOf("Phone Wi-Fi is off. Turn on Wi-Fi to reconnect."), alerts)

        coordinator.disconnect()
    }

    @Test
    fun silencedSessionReconnectsImmediatelyWhenDashNetworkReturns() = runTest {
        seedTestProfile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wifi = FakeDashWifiPort()
        val transports = mutableListOf<FakeDashTransport>()

        val (coordinator, session) = createCoordinator(
            scope = this,
            dispatcher = dispatcher,
            wifi = wifi,
            aaActive = { false },
            socketFactory = { FakeDashTransport().also { transports += it } },
        )

        coordinator.connect(autoStartProj = false)
        advanceTimeBy(1_500.milliseconds)
        runCurrent()
        assertEquals(DashState.CONNECTED, session.state.value)
        assertEquals(1, transports.size)

        // Simulate the active socket having been silenced by a network loss.
        transports.last().networkLost()
        assertTrue(session.isSocketSilenced())

        // Handing the dash network back must immediately replace the silenced session without waiting 1.2 s.
        wifi._state.value = WifiState(status = WifiConnStatus.REQUESTING, ssid = "TEST_BIKE")
        runCurrent()
        wifi._state.value = WifiState(status = WifiConnStatus.CONNECTED, ssid = "TEST_BIKE")
        wifi.onNetworkAvailable?.invoke()
        advanceTimeBy(200.milliseconds)
        runCurrent()

        assertEquals(2, transports.size)
        assertFalse(session.isSocketSilenced())
        assertEquals(DashState.CONNECTED, session.state.value)

        coordinator.disconnect()
    }
}
