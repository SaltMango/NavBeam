package io.github.saltmango.navbeam.aa

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class AaControllerAndAudioTest {

    @After
    fun tearDown() {
        AaRestartGap.testOnlyNewProcess()
    }

    @Test
    fun `AaAudioPlayer starts play lazily, pauses after idle silence, resumes on new chunk, and releases rapidly`() {
        val playLatch = CountDownLatch(1)
        val firstWriteLatch = CountDownLatch(1)
        val pauseLatch = CountDownLatch(1)
        val resumeLatch = CountDownLatch(2)
        val secondWriteLatch = CountDownLatch(2)
        val releasedLatch = CountDownLatch(1)
        val plays = AtomicInteger(0)
        val pauses = AtomicInteger(0)
        val writes = AtomicInteger(0)

        val player = AaAudioPlayer(
            log = {},
            speakerFor = {
                object : AaAudioPlayer.PhoneSpeaker {
                    override fun play() {
                        val c = plays.incrementAndGet()
                        if (c == 1) playLatch.countDown()
                        resumeLatch.countDown()
                    }

                    override fun write(data: ByteArray) {
                        val c = writes.incrementAndGet()
                        if (c == 1) firstWriteLatch.countDown()
                        secondWriteLatch.countDown()
                    }

                    override fun pause() {
                        pauses.incrementAndGet()
                        pauseLatch.countDown()
                    }

                    override fun flush() = Unit
                    override fun stop() = Unit
                    override fun release() {
                        releasedLatch.countDown()
                    }

                    override val routedDeviceType: Int = 8 // TYPE_BLUETOOTH_A2DP
                }
            },
        )

        player.play(AaAudioFeed.Pcm(AaAudioFeed.Stream.MEDIA, ByteArray(64)))
        assertTrue(playLatch.await(2, TimeUnit.SECONDS))
        assertTrue(firstWriteLatch.await(2, TimeUnit.SECONDS))
        assertEquals(1, writes.get())

        // Silence for ~1s (5 * 200ms) pauses the AudioTrack cleanly.
        assertTrue(pauseLatch.await(5, TimeUnit.SECONDS))
        assertTrue(pauses.get() >= 1)

        // New audio wakes the paused lane cleanly.
        player.play(AaAudioFeed.Pcm(AaAudioFeed.Stream.MEDIA, ByteArray(64)))
        assertTrue(resumeLatch.await(2, TimeUnit.SECONDS))
        assertTrue(secondWriteLatch.await(2, TimeUnit.SECONDS))
        assertEquals(2, plays.get())
        assertEquals(2, writes.get())

        // release() wakes the queue immediately without stalling for IDLE_WAIT_MS (2s).
        val startNs = System.nanoTime()
        player.release()
        assertTrue(releasedLatch.await(1500, TimeUnit.MILLISECONDS))
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertTrue("Expected fast release via queue.clear(), took ${elapsedMs}ms", elapsedMs < 1500L)
    }

    @Test
    fun `AaController reports ERROR when Gearhead is missing without dialing`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var dials = 0
        val controller = newController(
            scope = this,
            dispatcher = dispatcher,
            inspectPackage = { AaPackageStatus(installed = false, versionName = null) },
            dial = { _, _, _ ->
                dials++
                error("should not dial")
            },
        )

        controller.start()
        advanceUntilIdle()

        assertEquals(0, dials)
        assertEquals(AaConnectionState.ERROR, controller.state.value.connectionState)
        assertEquals("Android Auto is not installed", controller.state.value.statusDetail)
    }

    @Test
    fun `AaController stop sets IDLE immediately, dialSoon wakes backoff wait, and start after stop serializes cleanly`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var nowMs = 10_000L
        val timeSource = object : TimeSource {
            override fun wallTimeMs(): Long = 1_700_000_000_000L + nowMs
            override fun monotonicNanos(): Long = nowMs * 1_000_000L
        }
        val dials = AtomicInteger(0)
        val wakes = AtomicInteger(0)
        val controller = newController(
            scope = this,
            dispatcher = dispatcher,
            timeSource = timeSource,
            wakeAa = { wakes.incrementAndGet() },
            dial = { _, _, _ ->
                dials.incrementAndGet()
                throw java.io.IOException("connection refused")
            },
        )

        controller.start()
        runCurrent()
        assertEquals(1, dials.get())
        assertEquals(AaConnectionState.WAITING_FOR_SERVER, controller.state.value.connectionState)

        // Manual retry wakes the 1.5s REDIAL_DELAY_MS backoff immediately.
        controller.dialSoon()
        runCurrent()
        assertEquals(2, dials.get())

        // stop() updates UI state to IDLE synchronously before cleanup finishes.
        controller.stop()
        assertEquals(AaConnectionState.IDLE, controller.state.value.connectionState)
        assertEquals("Stopped", controller.state.value.statusDetail)

        // Restarting waits for AaRestartGap.GAP_MS (1s), then dials again.
        controller.start()
        runCurrent()
        nowMs += 1_100L
        advanceTimeBy(1_100.milliseconds)
        runCurrent()
        assertEquals(3, dials.get())

        controller.stop()
        advanceUntilIdle()
        assertEquals(AaConnectionState.IDLE, controller.state.value.connectionState)
    }

    @Test
    fun `AaController refreshStatus, restartIfActive, and preview detach handle state safely without active session`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var installed = true
        var version: String? = "18.2"
        var config = AaSessionConfig(density = 180)
        val controller = newController(
            scope = this,
            dispatcher = dispatcher,
            inspectPackage = { AaPackageStatus(installed = installed, versionName = version) },
            loadConfig = { config },
            dial = { _, _, _ -> throw java.io.IOException("connection refused") },
        )

        assertEquals("18.2", controller.state.value.gearheadVersion)

        installed = false
        version = null
        config = AaSessionConfig(density = 220)
        controller.refreshStatus()
        advanceUntilIdle()
        assertEquals(false, controller.state.value.gearheadInstalled)
        assertEquals(220, controller.state.value.config.density)

        // Detaching surface and calling restartIfActive while IDLE must remain safe no-ops.
        controller.setPreviewSurface(null, 0, 0)
        controller.restartIfActive()
        assertEquals(AaConnectionState.IDLE, controller.state.value.connectionState)

        // Re-enable Gearhead and start dialing, verify restartIfActive() & stop() while WAITING_FOR_SERVER.
        installed = true
        version = "18.3"
        controller.start()
        runCurrent()
        assertEquals(AaConnectionState.WAITING_FOR_SERVER, controller.state.value.connectionState)
        controller.restartIfActive()
        controller.stop()
        advanceUntilIdle()
        assertEquals(AaConnectionState.IDLE, controller.state.value.connectionState)
    }

    @Test
    fun `AaController blocks start while Map Stream is active and clears error once stopped`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var mapStreamActive = true
        val dials = AtomicInteger(0)
        val controller = newController(
            scope = this,
            dispatcher = dispatcher,
            isMapStreamActive = { mapStreamActive },
            dial = { _, _, _ ->
                dials.incrementAndGet()
                throw java.io.IOException("connection refused")
            },
        )

        controller.start()
        runCurrent()
        assertEquals(0, dials.get())
        assertEquals(AaConnectionState.IDLE, controller.state.value.connectionState)
        assertEquals(false, controller.isModeActive())
        assertEquals(AaController.MAP_STREAM_ACTIVE_ERROR, controller.state.value.errorMessage)

        mapStreamActive = false
        controller.clearModeConflictError()
        assertEquals(null, controller.state.value.errorMessage)

        controller.start()
        runCurrent()
        assertEquals(1, dials.get())
        assertEquals(AaConnectionState.WAITING_FOR_SERVER, controller.state.value.connectionState)
        assertEquals(true, controller.isModeActive())

        controller.stop()
        advanceUntilIdle()
    }

    @Test
    fun `AaController stop during blocking dial does not deadlock lifecycleMutex and start reconnects`() {
        val ioDispatcher = kotlinx.coroutines.Dispatchers.IO
        var nowMs = 10_000L
        val timeSource = object : TimeSource {
            override fun wallTimeMs(): Long = 1_700_000_000_000L + nowMs
            override fun monotonicNanos(): Long = nowMs * 1_000_000L
        }
        val firstDialEntered = CountDownLatch(1)
        val firstDialUnblocked = CountDownLatch(1)
        val secondDialCalled = CountDownLatch(1)
        val dials = AtomicInteger(0)

        val ioOnlyDispatchers = object : AppDispatchers {
            override val main: CoroutineDispatcher = ioDispatcher
            override val io: CoroutineDispatcher = ioDispatcher
            override val default: CoroutineDispatcher = ioDispatcher
            override val location: CoroutineDispatcher = ioDispatcher
            override val rendering: CoroutineDispatcher = ioDispatcher
            override val encoder: CoroutineDispatcher = ioDispatcher
            override val networking: CoroutineDispatcher = ioDispatcher
        }

        val ports = AaHostPorts(
            logger = object : AaLogger {
                override fun d(tag: String, message: String) = Unit
                override fun i(tag: String, message: String) = Unit
                override fun w(tag: String, message: String, error: Throwable?) = Unit
                override fun e(tag: String, message: String, error: Throwable?) = Unit
            },
            settings = object : AaSettingsPort {
                override fun loadConfig(): AaSessionConfig = AaSessionConfig()
            },
            navSink = object : AaNavSink {
                override fun onNavigationUpdate(update: AaNavUpdate) = Unit
                override fun onNavigationStopped() = Unit
            },
            mediaSink = object : AaMediaSink {
                override fun onNowPlaying(update: AaMediaUpdate) = Unit
            },
            callSink = object : AaCallSink {
                override fun onCallUpdate(update: AaCallUpdate) = Unit
            },
            videoSink = object : AaVideoOutputSink {
                override fun onVideoStarted(width: Int, height: Int) = Unit
                override fun onVideoStopped() = Unit
            },
        )

        val bgScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + ioDispatcher)
        val controller = AaController(
            context = FakeContext(),
            scope = bgScope,
            ports = ports,
            dispatchers = ioOnlyDispatchers,
            timeSource = timeSource,
            inspectPackage = { AaPackageStatus(installed = true, versionName = "18.2") },
            initConscrypt = {},
            wakeAa = {},
            dialConnection = { _, _, trackSocket ->
                if (dials.incrementAndGet() == 1) {
                    val sock = object : java.net.Socket() {
                        override fun close() {
                            firstDialUnblocked.countDown()
                            super.close()
                        }
                    }
                    trackSocket(sock)
                    firstDialEntered.countDown()
                    assertTrue(
                        "stop() should close tracked socket to unblock in-flight dial",
                        firstDialUnblocked.await(5, TimeUnit.SECONDS),
                    )
                    throw java.io.IOException("socket closed by stop()")
                } else {
                    secondDialCalled.countDown()
                    throw java.io.IOException("connection refused")
                }
            },
            firstOfProcess = { false },
        )

        try {
            controller.start()
            assertTrue("First dial should start inside lifecycleMutex", firstDialEntered.await(5, TimeUnit.SECONDS))

            // Calling stop() while runDialLoop holds lifecycleMutex must abort dial and complete teardown cleanly.
            controller.stop()
            assertEquals(AaConnectionState.IDLE, controller.state.value.connectionState)
            assertTrue("stop() must unblock tracked dial socket", firstDialUnblocked.await(5, TimeUnit.SECONDS))

            // Advance past AaRestartGap.GAP_MS and start again: dial 2 must run promptly without hanging on stopJob/lifecycleMutex.
            nowMs += 1_500L
            controller.start()
            assertTrue("Second start() must reach dial after stop()", secondDialCalled.await(5, TimeUnit.SECONDS))
        } finally {
            controller.stop()
            kotlinx.coroutines.runBlocking {
                bgScope.coroutineContext[kotlinx.coroutines.Job]?.children?.toList()?.forEach { it.join() }
            }
        }
    }

    @Test
    fun `AndroidAuto dialsIn, AaUpdatedServerOff, and AaProcessState report expected state`() {
        assertTrue(AndroidAuto.dialsIn("17.3.123456-release"))
        assertTrue(!AndroidAuto.dialsIn("17.4.000000-release"))
        assertTrue(!AndroidAuto.dialsIn("18.2.664664-release"))
        assertTrue(!AndroidAuto.dialsIn(null))

        assertTrue(AaUpdatedServerOff.decide(serverWaiting = true, seenOnAt = 1_000L, updatedAt = 2_000L))
        assertTrue(!AaUpdatedServerOff.decide(serverWaiting = true, seenOnAt = 2_000L, updatedAt = 2_000L))
        assertTrue(!AaUpdatedServerOff.decide(serverWaiting = false, seenOnAt = 1_000L, updatedAt = 2_000L))

        val line = AaProcessState.line(
            AaProcessState.Mute(inARow = 2, mutedMs = 3_500L, sinceGoodEndMs = 90_000L, port = 5277, ownPackage = "io.github.saltmango.navbeam"),
            AaProcessState.Reading(version = "18.2", installed = true, stopped = false, batteryExempt = true, backgroundMode = 0),
        )
        assertTrue(line.contains("handshake 2 in a row"))
        assertTrue(line.contains("port 5277"))
        assertTrue(line.contains("Android Auto 18.2"))
    }

    @Test
    fun `setDashOutputActive tracks streamingToDash in AaUiState`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = newController(
            scope = this,
            dispatcher = dispatcher,
            dial = { _, _, _ -> throw java.io.IOException("connection refused") },
        )
        assertEquals(false, controller.state.value.streamingToDash)

        controller.setDashOutputActive(true)
        assertTrue(controller.state.value.streamingToDash)

        controller.setDashOutputActive(false)
        assertEquals(false, controller.state.value.streamingToDash)
    }

    @Test
    fun `serverOff is true only when TCP dial fails and false for call-in or IDLE`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var nowMs = 10_000L
        val timeSource = object : TimeSource {
            override fun wallTimeMs(): Long = 1_700_000_000_000L + nowMs
            override fun monotonicNanos(): Long = nowMs * 1_000_000L
        }
        val dials = AtomicInteger(0)
        val controller = AaController(
            context = FakeContext(),
            scope = this,
            ports = testPorts(),
            dispatchers = testDispatchers(dispatcher),
            timeSource = timeSource,
            inspectPackage = { AaPackageStatus(installed = true, versionName = "18.2") },
            initConscrypt = {},
            createCompositor = { null },
            dialConnection = { _, _, _ ->
                dials.incrementAndGet()
                throw java.io.IOException("connection refused")
            },
        )

        assertEquals(false, controller.state.value.serverOff)

        controller.start()
        runCurrent()
        assertEquals(1, dials.get())
        assertEquals(AaConnectionState.WAITING_FOR_SERVER, controller.state.value.connectionState)
        assertEquals(true, controller.state.value.serverOff)

        controller.stop()
        advanceUntilIdle()
        assertEquals(AaConnectionState.IDLE, controller.state.value.connectionState)
        assertEquals(false, controller.state.value.serverOff)

        // When Gearhead uses call-in (e.g. AA 13.0) and acceptCallIn times out (returns null),
        // serverOff must stay false so AA Settings is not force-opened as "Head Unit Server off".
        val callInController = AaController(
            context = FakeContext(),
            scope = this,
            ports = testPorts(),
            dispatchers = testDispatchers(dispatcher),
            timeSource = timeSource,
            inspectPackage = { AaPackageStatus(installed = true, versionName = "13.0") },
            initConscrypt = {},
            createCompositor = { null },
            acceptCallInConnection = { _, _, _, _ -> null },
            pokeCallsIn = {},
        )
        callInController.start()
        nowMs += 1_100L
        advanceTimeBy(1_100.milliseconds)
        runCurrent()
        assertEquals(AaConnectionState.WAITING_FOR_SERVER, callInController.state.value.connectionState)
        assertEquals(false, callInController.state.value.serverOff)

        callInController.stop()
        advanceUntilIdle()
        assertEquals(AaConnectionState.IDLE, callInController.state.value.connectionState)
        assertEquals(false, callInController.state.value.serverOff)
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

    private fun testPorts(loadConfig: () -> AaSessionConfig = { AaSessionConfig() }): AaHostPorts = AaHostPorts(
        logger = object : AaLogger {
            override fun d(tag: String, message: String) = Unit
            override fun i(tag: String, message: String) = Unit
            override fun w(tag: String, message: String, error: Throwable?) = Unit
            override fun e(tag: String, message: String, error: Throwable?) = Unit
        },
        settings = object : AaSettingsPort {
            override fun loadConfig(): AaSessionConfig = loadConfig()
        },
        navSink = object : AaNavSink {
            override fun onNavigationUpdate(update: AaNavUpdate) = Unit
            override fun onNavigationStopped() = Unit
        },
        mediaSink = object : AaMediaSink {
            override fun onNowPlaying(update: AaMediaUpdate) = Unit
        },
        callSink = object : AaCallSink {
            override fun onCallUpdate(update: AaCallUpdate) = Unit
        },
        videoSink = object : AaVideoOutputSink {
            override fun onVideoStarted(width: Int, height: Int) = Unit
            override fun onVideoStopped() = Unit
        },
    )

    private fun newController(
        scope: TestScope,
        dispatcher: CoroutineDispatcher,
        timeSource: TimeSource = object : TimeSource {
            override fun wallTimeMs(): Long = 1_700_000_000_000L
            override fun monotonicNanos(): Long = 1_000_000_000L
        },
        inspectPackage: () -> AaPackageStatus = { AaPackageStatus(installed = true, versionName = "18.2") },
        loadConfig: () -> AaSessionConfig = { AaSessionConfig() },
        wakeAa: () -> Unit = {},
        isMapStreamActive: () -> Boolean = { false },
        dial: suspend (String, Int, (java.net.Socket) -> Unit) -> AccessoryConnection,
    ): AaController = AaController(
        context = FakeContext(),
        scope = scope,
        ports = testPorts(loadConfig),
        dispatchers = testDispatchers(dispatcher),
        timeSource = timeSource,
        inspectPackage = inspectPackage,
        initConscrypt = {},
        wakeAa = wakeAa,
        dialConnection = dial,
        isMapStreamActive = isMapStreamActive,
        createCompositor = { null },
    )

    private class FakeContext : ContextWrapper(null) {
        private val prefs = object : SharedPreferences {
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
                override fun commit(): Boolean { apply(); return true }
                override fun apply() {
                    if (clearAll) map.clear()
                    for ((k, v) in pending) if (v == null) map.remove(k) else map[k] = v
                }
            }
        }

        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }
}
