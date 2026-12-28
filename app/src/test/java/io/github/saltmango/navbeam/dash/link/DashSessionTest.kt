package io.github.saltmango.navbeam.dash.link

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.protocol.DashPacket
import io.github.saltmango.navbeam.dash.protocol.DashTestProfiles
import io.github.saltmango.navbeam.dash.protocol.Tlv
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class DashSessionTest {

    private class FakeTimeSource : TimeSource {
        var nowMs = 10_000L
        override fun wallTimeMs(): Long = nowMs
        override fun monotonicNanos(): Long = nowMs * 1_000_000L
    }

    private class FakeDashTransport(private val networkToken: Any? = null) : DashTransport {
        val sentPackets = mutableListOf<ByteArray>()
        val incoming = Channel<ByteArray?>(Channel.UNLIMITED)
        var closed = false
        var silenced = false

        override fun send(data: ByteArray) {
            if (silenced) return
            sentPackets += data
        }

        override fun sendRtp(data: ByteArray, length: Int) = Unit

        override fun getAndResetMetrics(): Triple<Int, Int, Int> = Triple(0, 0, 0)

        override fun setReceiveTimeout(ms: Int) = Unit

        override suspend fun receive(): ByteArray? = incoming.receive()

        override fun boundTo(lost: Any?): Boolean = lost != null && networkToken == lost

        override fun networkLost() {
            silenced = true
        }

        override fun isSilenced(): Boolean = silenced

        override fun close() {
            closed = true
            incoming.close()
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

    private fun buildIncomingPacket(headerOffset: Int, vararg tlvs: Tlv): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0); out.write(0)
        out.write((tlvs.size shr 8) and 0xFF)
        out.write(tlvs.size and 0xFF)
        repeat((headerOffset - 4).coerceAtLeast(0)) { out.write(0) }
        for (tlv in tlvs) {
            out.write(tlv.type and 0xFF)
            out.write(tlv.sub and 0xFF)
            out.write((tlv.value.size shr 8) and 0xFF)
            out.write(tlv.value.size and 0xFF)
            out.write(tlv.value)
        }
        val bytes = out.toByteArray()
        bytes[0] = ((bytes.size shr 8) and 0xFF).toByte()
        bytes[1] = (bytes.size and 0xFF).toByte()
        return bytes
    }

    @Test
    fun connect_withAuthNone_reachesConnectedAndDisconnectsCleanly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val timeSource = FakeTimeSource()
        val transport = FakeDashTransport()
        val baseProfile = DashTestProfiles.testProfile()
        val profile = baseProfile.copy(protocol = baseProfile.protocol.copy(authType = "NONE"))

        val session = DashSession(
            scope = backgroundScope,
            profileProvider = { profile },
            dispatchers = testDispatchers(dispatcher),
            timeSource = timeSource,
            socketFactory = { _, _, _ -> transport },
        )

        session.connect("TEST_BIKE", hostname = "Rider")
        advanceTimeBy(100.milliseconds)
        runCurrent()

        assertEquals(DashState.CONNECTED, session.state.value)
        assertTrue(transport.sentPackets.size >= profile.commands.initialBurst.size + 1)

        session.disconnect()
        assertEquals(DashState.IDLE, session.state.value)
        assertTrue(transport.closed)
    }

    @Test
    fun connect_withRsaAuth_completesHandshakeAndDispatchesButtonWithAck() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val timeSource = FakeTimeSource()
        val transport = FakeDashTransport()
        val profile = DashTestProfiles.testProfile()
        val buttons = mutableListOf<Byte>()

        val session = DashSession(
            scope = backgroundScope,
            profileProvider = { profile },
            dispatchers = testDispatchers(dispatcher),
            timeSource = timeSource,
            socketFactory = { _, _, _ -> transport },
        )
        session.onButton = { buttons += it }

        session.connect("TEST_BIKE", hostname = "Rider")
        advanceTimeBy(50.milliseconds)
        runCurrent()
        assertEquals(DashState.AUTHENTICATING, session.state.value)

        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
        val pub = kpg.generateKeyPair().public as RSAPublicKey

        val offset = profile.protocol.incomingHeaderOffset
        val cmd = profile.commands
        transport.incoming.send(
            buildIncomingPacket(
                offset,
                DashPacket.tlv(cmd.authModulusTag, pub.modulus.toByteArray()),
                DashPacket.tlv(cmd.authExponentTag, pub.publicExponent.toByteArray()),
            )
        )
        runCurrent()

        val txOffset = 4 + DashPacket.fixedHeader(profile.protocol).size + 1
        val sentSendKey = transport.sentPackets.any { pkt ->
            DashPacket.parseIncoming(pkt, txOffset).any {
                it.type == cmd.authSendKeyTag.type && it.sub == cmd.authSendKeyTag.sub
            }
        }
        assertTrue("Expected encrypted session key packet", sentSendKey)

        transport.incoming.send(
            buildIncomingPacket(
                offset,
                DashPacket.tlv(cmd.authStatusTag, cmd.authConfirmByte),
            )
        )
        advanceTimeBy(150.milliseconds)
        runCurrent()
        assertEquals(DashState.CONNECTED, session.state.value)

        transport.incoming.send(
            buildIncomingPacket(
                offset,
                DashPacket.tlv(cmd.buttonEventTag, 0x2A),
            )
        )
        runCurrent()

        assertEquals(listOf(0x2A.toByte()), buttons)
        val sentAck = transport.sentPackets.any { pkt ->
            DashPacket.parseIncoming(pkt, txOffset).any {
                it.type == cmd.buttonAckTag.type && it.sub == cmd.buttonAckTag.sub
            }
        }
        assertTrue("Expected button ack packet", sentAck)

        session.disconnect()
    }

    @Test
    fun rxWatchdog_transitionsToErrorAfterSilenceExceedsThreshold() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val timeSource = FakeTimeSource()
        val transport = FakeDashTransport()
        val baseProfile = DashTestProfiles.testProfile()
        val profile = baseProfile.copy(
            protocol = baseProfile.protocol.copy(authType = "NONE", rxWatchdogMs = 3_000L),
        )
        val errors = mutableListOf<String>()

        val session = DashSession(
            scope = backgroundScope,
            profileProvider = { profile },
            dispatchers = testDispatchers(dispatcher),
            timeSource = timeSource,
            socketFactory = { _, _, _ -> transport },
        )
        session.onError = { errors += it }

        session.connect("TEST_BIKE")
        advanceTimeBy(100.milliseconds)
        runCurrent()
        assertEquals(DashState.CONNECTED, session.state.value)

        // Record an RX timestamp so the watchdog starts tracking silence.
        transport.incoming.send(
            buildIncomingPacket(
                profile.protocol.incomingHeaderOffset,
                DashPacket.tlv(profile.commands.telemetryPlainType, 0x01, 0x02),
            )
        )
        runCurrent()

        timeSource.nowMs += 4_000L
        advanceTimeBy(1_100.milliseconds)
        runCurrent()

        assertEquals(DashState.ERROR, session.state.value)
        assertTrue(errors.isNotEmpty())
        assertTrue(transport.closed)
    }

    @Test
    fun enterNavigation_usesQuickPaceAndFallsBackOnceAfterEarlyFailure() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val timeSource = FakeTimeSource()
        val baseProfile = DashTestProfiles.testProfile()
        val profile = baseProfile.copy(
            protocol = baseProfile.protocol.copy(authType = "NONE", rxWatchdogMs = 3_000L),
            commands = baseProfile.commands.copy(
                navContext = emptyList(),
                emptyLists = emptyList(),
                navPlaceholder = emptyList(),
            ),
        )
        var transport = FakeDashTransport()

        val session = DashSession(
            scope = backgroundScope,
            profileProvider = { profile },
            dispatchers = testDispatchers(dispatcher),
            timeSource = timeSource,
            socketFactory = { _, _, _ -> transport },
        )

        // First connect uses quick pace (4 x 100 ms = 400 ms route cards + 60 ms proj + 40 ms navStart = 500 ms).
        session.connect("TEST_BIKE")
        advanceTimeBy(100.milliseconds)
        runCurrent()
        assertEquals(DashState.CONNECTED, session.state.value)

        session.enterNavigation(projection = true)
        advanceTimeBy(550.milliseconds)
        runCurrent()
        assertEquals(DashState.PROJECTING, session.state.value)
        session.startStreaming()
        assertEquals(DashState.STREAMING, session.state.value)

        // Trigger an early failure within the 20 s trial window.
        transport.incoming.send(
            buildIncomingPacket(
                profile.protocol.incomingHeaderOffset,
                DashPacket.tlv(profile.commands.telemetryPlainType, 0x01, 0x02),
            )
        )
        runCurrent()
        timeSource.nowMs += 4_000L
        advanceTimeBy(1_100.milliseconds)
        runCurrent()
        assertEquals(DashState.ERROR, session.state.value)

        // Second connect must fall back once to old pace (100/500/500/500 ms = 1600 ms route cards).
        transport = FakeDashTransport()
        session.connect("TEST_BIKE")
        advanceTimeBy(100.milliseconds)
        runCurrent()
        assertEquals(DashState.CONNECTED, session.state.value)

        session.enterNavigation(projection = true)
        advanceTimeBy(700.milliseconds)
        runCurrent()
        assertEquals("Fallback should still be in route-card pacing at 700 ms", DashState.CONNECTED, session.state.value)

        advanceTimeBy(1_100.milliseconds)
        runCurrent()
        assertEquals(DashState.PROJECTING, session.state.value)

        // Third connect returns to quick pace.
        session.disconnect()
        transport = FakeDashTransport()
        session.connect("TEST_BIKE")
        advanceTimeBy(100.milliseconds)
        runCurrent()
        session.enterNavigation(projection = true)
        advanceTimeBy(550.milliseconds)
        runCurrent()
        assertEquals(DashState.PROJECTING, session.state.value)

        session.disconnect()
    }

    @Test
    fun silenceIfBoundTo_onlyMutesMatchingNetwork() = runTest {
        val base = DashTestProfiles.testProfile()
        val profile = base.copy(protocol = base.protocol.copy(authType = "NONE"))

        val netA = Any()
        val netB = Any()
        val transport = FakeDashTransport(networkToken = netA)
        val session = DashSession(
            scope = backgroundScope,
            profileProvider = { profile },
            dispatchers = testDispatchers(StandardTestDispatcher(testScheduler)),
            timeSource = FakeTimeSource(),
            socketFactory = { _, _, _ -> transport },
        )

        session.connect("TEST_BIKE")
        advanceTimeBy(100.milliseconds)
        runCurrent()
        assertEquals(DashState.CONNECTED, session.state.value)

        session.silenceIfBoundTo(netB)
        assertFalse(session.isSocketSilenced())

        session.silenceIfBoundTo(netA)
        assertTrue(session.isSocketSilenced())

        session.disconnect()
    }
}
