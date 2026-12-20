package io.github.saltmango.navbeam.aa

import com.google.protobuf.ByteString
import com.google.protobuf.CodedOutputStream
import io.github.saltmango.navbeam.aa.proto.Control
import io.github.saltmango.navbeam.aa.proto.MediaPlayback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class AapCardsTest {

    @Test
    fun `whole control message on media or phone channel is left to control layer`() {
        var nowPlayingCalls = 0
        var callerCalls = 0
        val cards = AapCards(
            onNowPlaying = { nowPlayingCalls++ },
            onCaller = { callerCalls++ },
        )
        val openMedia = AapMessage(
            Channel.ID_MPB,
            Control.ControlMsgType.MESSAGE_CHANNEL_OPEN_REQUEST_VALUE,
            Control.ChannelOpenRequest.newBuilder().setPriority(0).setServiceId(Channel.ID_MPB).build(),
        )
        val openPhone = AapMessage(
            Channel.ID_PHONE,
            Control.ControlMsgType.MESSAGE_CHANNEL_OPEN_REQUEST_VALUE,
            Control.ChannelOpenRequest.newBuilder().setPriority(0).setServiceId(Channel.ID_PHONE).build(),
        )

        assertFalse(cards.take(openMedia))
        assertFalse(cards.take(openPhone))
        assertEquals(0, nowPlayingCalls)
        assertEquals(0, callerCalls)
    }

    @Test
    fun `music metadata and playback status update and clear now playing`() {
        val updates = mutableListOf<AaNowPlaying?>()
        val cards = AapCards(
            onNowPlaying = { updates += it },
            onCaller = null,
        )

        val meta = MediaPlayback.MediaMetaData.newBuilder()
            .setSong("Midnight Rider")
            .setArtist("Allman Brothers")
            .setAlbum("Idlewild South")
            .setAlbumArt(ByteString.copyFrom(byteArrayOf(1, 2, 3)))
            .build()
        assertTrue(cards.take(AapMessage(Channel.ID_MPB, AapCards.MEDIA_PLAYBACK_METADATA, meta)))
        assertEquals(1, updates.size)
        assertEquals("Midnight Rider", updates[0]?.song)
        assertEquals("Allman Brothers", updates[0]?.artist)
        assertTrue(updates[0]?.playing == true)
        assertNotNull(updates[0]?.art)

        val paused = MediaPlayback.MediaPlaybackStatus.newBuilder()
            .setState(MediaPlayback.MediaPlaybackStatus.State.PAUSED)
            .setMediaSource("Spotify")
            .build()
        assertTrue(cards.take(AapMessage(Channel.ID_MPB, AapCards.MEDIA_PLAYBACK_STATUS, paused)))
        assertEquals(2, updates.size)
        assertFalse(updates[1]!!.playing)

        val blank = MediaPlayback.MediaMetaData.newBuilder().setSong("").build()
        assertTrue(cards.take(AapMessage(Channel.ID_MPB, AapCards.MEDIA_PLAYBACK_METADATA, blank)))
        assertNull(updates[2])
    }

    @Test
    fun `phone status parses incoming, number-only, answered, and inactive calls`() {
        val calls = mutableListOf<AaCaller?>()
        val cards = AapCards(onNowPlaying = null, onCaller = { calls += it })

        // Incoming with number only
        val ringingNum = phoneStatusPayload(state = AapCards.STATE_INCOMING, number = "+15551234", id = "")
        assertTrue(cards.take(rawServiceMessage(Channel.ID_PHONE, AapCards.PHONE_STATUS, ringingNum)))
        assertEquals(AaCaller(name = "+15551234", inCall = false, numberOnly = true), calls.last())

        // Answered with contact name
        val answered = phoneStatusPayload(state = 1, number = "+15551234", id = "Alex")
        assertTrue(cards.take(rawServiceMessage(Channel.ID_PHONE, AapCards.PHONE_STATUS, answered)))
        assertEquals(AaCaller(name = "Alex", inCall = true, numberOnly = false), calls.last())

        // Call ended (INACTIVE = 3)
        val ended = phoneStatusPayload(state = 3, number = "+15551234", id = "Alex")
        assertTrue(cards.take(rawServiceMessage(Channel.ID_PHONE, AapCards.PHONE_STATUS, ended)))
        assertNull(calls.last())
    }

    private fun rawServiceMessage(channel: Int, type: Int, payload: ByteArray): AapMessage {
        val total = AapMessage.HEADER_SIZE + MsgType.SIZE + payload.size
        val data = ByteArray(total)
        data[0] = channel.toByte()
        data[1] = 0x0b
        Utils.intToBytes(MsgType.SIZE + payload.size, 2, data)
        data[4] = (type shr 8).toByte()
        data[5] = (type and 0xFF).toByte()
        System.arraycopy(payload, 0, data, AapMessage.HEADER_SIZE + MsgType.SIZE, payload.size)
        return AapMessage(channel, 0x0b, type, AapMessage.HEADER_SIZE + MsgType.SIZE, total, data)
    }

    private fun phoneStatusPayload(state: Int, number: String, id: String): ByteArray {
        val callOut = ByteArrayOutputStream()
        val callCoded = CodedOutputStream.newInstance(callOut)
        callCoded.writeEnum(1, state)
        if (number.isNotEmpty()) callCoded.writeString(3, number)
        if (id.isNotEmpty()) callCoded.writeString(4, id)
        callCoded.flush()
        val callBytes = callOut.toByteArray()

        val statusOut = ByteArrayOutputStream()
        val statusCoded = CodedOutputStream.newInstance(statusOut)
        statusCoded.writeByteArray(1, callBytes)
        statusCoded.flush()
        return statusOut.toByteArray()
    }
}
