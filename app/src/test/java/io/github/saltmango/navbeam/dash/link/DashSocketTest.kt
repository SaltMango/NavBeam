package io.github.saltmango.navbeam.dash.link

import io.github.saltmango.navbeam.dash.protocol.DashPacket
import io.github.saltmango.navbeam.dash.protocol.DashTestProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DashSocketTest {

    @Test
    fun sendSequenced_concurrentSendersTransmitInExactSequenceOrder() {
        val protocol = DashTestProfiles.testProfile().protocol
        val payload = DashPacket.build(protocol, DashPacket.tlv(0x01, 0x02, 0x03))
        val seqIdx = 4 + DashPacket.fixedHeader(protocol).size
        val lock = Any()
        val seq = AtomicInteger(0)
        val observedSeqs = mutableListOf<Int>()

        val workers = 8
        val sendsPerWorker = 32
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(workers)
        val pool = Executors.newFixedThreadPool(workers)

        try {
            repeat(workers) {
                pool.execute {
                    try {
                        startGate.await()
                        repeat(sendsPerWorker) {
                            val sent = DashSocket.sendSequenced(
                                lock = lock,
                                seq = seq,
                                data = payload,
                                protocolConfig = protocol,
                                transmit = { pkt ->
                                    assertTrue("transmit must execute under lock", Thread.holdsLock(lock))
                                    observedSeqs += pkt[seqIdx].toInt() and 0xFF
                                },
                                onFailure = { error("unexpected failure: ${it.message}") },
                            )
                            assertNotNull(sent)
                        }
                    } finally {
                        doneGate.countDown()
                    }
                }
            }

            startGate.countDown()
            assertTrue("workers did not finish in time", doneGate.await(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }

        val expected = (0 until workers * sendsPerWorker).map { it and 0xFF }
        assertEquals(expected, observedSeqs)
    }

    @Test
    fun sendSequenced_failureRunsOutsideLockAndConsumesSequenceNumber() {
        val protocol = DashTestProfiles.testProfile().protocol
        val payload = DashPacket.build(protocol, DashPacket.tlv(0x01, 0x02, 0x03))
        val seqIdx = 4 + DashPacket.fixedHeader(protocol).size
        val lock = Any()
        val seq = AtomicInteger(0)
        val transmitted = mutableListOf<Int>()
        var capturedError: Exception? = null
        var heldLockInFailure = true

        val first = DashSocket.sendSequenced(
            lock = lock,
            seq = seq,
            data = payload,
            protocolConfig = protocol,
            transmit = { pkt ->
                transmitted += pkt[seqIdx].toInt() and 0xFF
                throw IOException("ENETUNREACH")
            },
            onFailure = { e ->
                heldLockInFailure = Thread.holdsLock(lock)
                capturedError = e
            },
        )
        val second = DashSocket.sendSequenced(
            lock = lock,
            seq = seq,
            data = payload,
            protocolConfig = protocol,
            transmit = { pkt ->
                transmitted += pkt[seqIdx].toInt() and 0xFF
            },
            onFailure = { error("unexpected failure: ${it.message}") },
        )

        assertNull(first)
        assertNotNull(second)
        assertNotNull(capturedError)
        assertFalse("onFailure must run outside lock", heldLockInFailure)
        assertEquals(listOf(0, 1), transmitted)
        assertEquals(1, second!![seqIdx].toInt() and 0xFF)
    }

    @Test
    fun sendSequenced_silencedBeforeLockSkipsTransmitAndSequence() {
        val protocol = DashTestProfiles.testProfile().protocol
        val payload = DashPacket.build(protocol, DashPacket.tlv(0x01, 0x02, 0x03))
        val lock = Any()
        val seq = AtomicInteger(7)
        var transmitCalls = 0
        var silencedCalls = 0

        val result = DashSocket.sendSequenced(
            lock = lock,
            seq = seq,
            data = payload,
            protocolConfig = protocol,
            isSilenced = { true },
            onSilenced = { silencedCalls++ },
            transmit = { transmitCalls++ },
            onFailure = { error("unexpected failure: ${it.message}") },
        )

        assertNull(result)
        assertEquals(0, transmitCalls)
        assertEquals(1, silencedCalls)
        assertEquals(7, seq.get())
    }

    @Test
    fun sendSequenced_silencedWhileWaitingOnLockSkipsTransmit() {
        val protocol = DashTestProfiles.testProfile().protocol
        val payload = DashPacket.build(protocol, DashPacket.tlv(0x01, 0x02, 0x03))
        val lock = Any()
        val seq = AtomicInteger(3)
        var silenced = false
        var transmitCalls = 0
        var silencedCalls = 0
        val workerStarted = CountDownLatch(1)
        val workerDone = CountDownLatch(1)
        var result: ByteArray? = payload

        val worker = Thread {
            workerStarted.countDown()
            result = DashSocket.sendSequenced(
                lock = lock,
                seq = seq,
                data = payload,
                protocolConfig = protocol,
                isSilenced = { silenced },
                onSilenced = { silencedCalls++ },
                transmit = { transmitCalls++ },
                onFailure = { error("unexpected failure: ${it.message}") },
            )
            workerDone.countDown()
        }

        synchronized(lock) {
            worker.start()
            assertTrue(workerStarted.await(5, TimeUnit.SECONDS))
            silenced = true
        }
        assertTrue(workerDone.await(5, TimeUnit.SECONDS))

        assertNull(result)
        assertEquals(0, transmitCalls)
        assertEquals(1, silencedCalls)
        assertEquals(3, seq.get())
    }
}
