package io.github.saltmango.navbeam.aa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AaAudioAndMicTest {

    @Test
    fun `AaAudioFeed extracts whole PCM frames for media, guidance, and speech`() {
        val samples = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val msg = mediaDataMessage(Channel.ID_AUD, flags = 11, type = 0, payload = samples)
        val pcm = AaAudioFeed.pcm(msg)
        assertNotNull(pcm)
        assertEquals(AaAudioFeed.Stream.MEDIA, pcm!!.stream)
        assertArrayEquals(samples, pcm.data)

        assertNull(AaAudioFeed.pcm(mediaDataMessage(Channel.ID_VID, flags = 11, type = 0, payload = samples)))
        assertNull(AaAudioFeed.pcm(mediaDataMessage(Channel.ID_AUD, flags = 9, type = 0, payload = samples)))
        assertNull(AaAudioFeed.pcm(mediaDataMessage(Channel.ID_AUD, flags = 11, type = 1, payload = samples)))
    }

    @Test
    fun `AaAudioQueue drops oldest chunks beyond cap while keeping at least one`() {
        val q = AaAudioQueue(maxBytes = 10)
        q.offer(ByteArray(6) { 1 })
        q.offer(ByteArray(6) { 2 })
        assertEquals(1, q.dropped)
        assertArrayEquals(ByteArray(6) { 2 }, q.take(10))

        q.offer(ByteArray(20) { 3 })
        assertEquals(1, q.dropped)
        assertArrayEquals(ByteArray(20) { 3 }, q.take(10))
    }

    @Test
    fun `AaAudioRoute flags REMOTE_SUBMIX and checks on expected write counts`() {
        assertEquals(0, AaAudioRoute.usageOf(AaAudioFeed.Stream.MEDIA))
        assertTrue(AaAudioRoute.isTheLoop(25))
        assertFalse(AaAudioRoute.isTheLoop(7))
        assertFalse(AaAudioRoute.isTheLoop(null))
        assertTrue(AaAudioRoute.checkNow(AaAudioRoute.CHECK_AFTER))
        assertTrue(AaAudioRoute.checkNow(16))
        assertFalse(AaAudioRoute.checkNow(7))
    }

    @Test
    fun `AaAudioPlayer stops lane if system routes track to loopback`() {
        val writes = AtomicInteger(0)
        val loopDetected = CountDownLatch(1)
        val released = CountDownLatch(1)
        val player = AaAudioPlayer(
            log = {},
            speakerFor = {
                object : AaAudioPlayer.PhoneSpeaker {
                    override fun play() = Unit
                    override fun write(data: ByteArray) {
                        if (writes.incrementAndGet() == AaAudioRoute.CHECK_AFTER) {
                            loopDetected.countDown()
                        }
                    }
                    override fun pause() = Unit
                    override fun flush() = Unit
                    override fun stop() = Unit
                    override fun release() {
                        released.countDown()
                    }
                    override val routedDeviceType: Int? = 25
                }
            },
        )
        repeat(AaAudioRoute.CHECK_AFTER) {
            player.play(AaAudioFeed.Pcm(AaAudioFeed.Stream.GUIDANCE, ByteArray(32)))
        }
        assertTrue(loopDetected.await(2, TimeUnit.SECONDS))
        assertTrue(released.await(2, TimeUnit.SECONDS))
        player.release()
    }

    @Test
    fun `AaMicrophone refuses when source fails and encodes 16 kHz mono PCM when open`() {
        val failMic = AaMicrophone(
            source = object : VoiceSource {
                override fun open() = false
                override fun read(into: ShortArray) = -1
                override fun close() = Unit
            },
            send = {},
            clockUs = { 1234L },
        )
        assertFalse(failMic.request(open = true))
        assertTrue(failMic.request(open = false))

        val sentLatch = CountDownLatch(1)
        val closedLatch = CountDownLatch(1)
        val sentMessages = mutableListOf<AapMessage>()
        val source = object : VoiceSource {
            private var emitted = false
            override fun open() = true
            override fun read(into: ShortArray): Int {
                if (emitted) return -1
                emitted = true
                into[0] = 1234
                into[1] = -567
                return 2
            }
            override fun close() {
                closedLatch.countDown()
            }
        }
        val mic = AaMicrophone(
            source = source,
            send = {
                sentMessages += it
                sentLatch.countDown()
            },
            clockUs = { 99_000L },
        )
        assertTrue(mic.request(open = true))
        assertTrue(sentLatch.await(2, TimeUnit.SECONDS))
        assertTrue(closedLatch.await(2, TimeUnit.SECONDS))

        val msg = sentMessages.single()
        assertEquals(Channel.ID_MIC, msg.channel)
        assertEquals(0, msg.type)
        val buf = ByteBuffer.wrap(msg.data, AapMessage.HEADER_SIZE + MsgType.SIZE, 12)
        assertEquals(99_000L, buf.order(ByteOrder.BIG_ENDIAN).long)
        buf.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1234.toShort(), buf.short)
        assertEquals((-567).toShort(), buf.short)
    }

    private fun mediaDataMessage(channel: Int, flags: Byte, type: Int, payload: ByteArray): AapMessage {
        val total = 10 + payload.size
        val data = ByteArray(total)
        data[0] = channel.toByte()
        data[1] = flags
        System.arraycopy(payload, 0, data, 10, payload.size)
        return AapMessage(channel, flags, type, AapMessage.HEADER_SIZE + MsgType.SIZE, total, data)
    }
}
