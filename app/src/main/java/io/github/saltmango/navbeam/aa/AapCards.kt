package io.github.saltmango.navbeam.aa

import com.google.protobuf.CodedInputStream
import com.google.protobuf.WireFormat
import io.github.saltmango.navbeam.aa.proto.MediaPlayback

/**
 * What Android Auto says is playing, for the dash's own music card. [art] is the
 * album's picture as Android Auto hands it over, null when omitted.
 */
@Suppress("ArrayInDataClass") // never compared: the picture is only handed on
data class AaNowPlaying(
    val song: String,
    val artist: String,
    val album: String,
    val playing: Boolean = true,
    val art: ByteArray? = null,
)

/**
 * A call ringing or active, for the dash's own call card. [name] is empty when the call
 * has neither a name nor a number; [inCall] is true once answered; [numberOnly] is true when
 * Android Auto reported a number without a contact name yet.
 */
data class AaCaller(
    val name: String,
    val inCall: Boolean = false,
    val numberOnly: Boolean = false,
)

/**
 * Reads the music playback (`Channel.ID_MPB`) and phone status (`Channel.ID_PHONE`) channels
 * when announced in service discovery ([AaConfig.media], [AaConfig.phone]). Whole control messages
 * (e.g. channel open requests) are left to the control layer.
 *
 * Neither song titles nor caller names/numbers are ever logged.
 */
internal class AapCards(
    private val onNowPlaying: ((AaNowPlaying?) -> Unit)?,
    private val onCaller: ((AaCaller?) -> Unit)?,
    private val onMediaApp: ((String) -> Unit)? = null,
    private val onPlayback: ((source: String?, playing: Boolean?) -> Unit)? = null,
) {
    private val media = AapFragments()
    private val phone = AapFragments()
    private var lastCaller: AaCaller? = null
    private var lastSong: AaNowPlaying? = null
    private var playing = true
    private var lastSource: String? = null

    /** True when [message] belonged to the music or phone channel and was consumed here. */
    fun take(message: AapMessage): Boolean {
        val pieces = piecesFor(message) ?: return false
        pieces.take(message)?.let { complete -> read(message.channel, complete) }
        return true
    }

    private fun piecesFor(message: AapMessage): AapFragments? {
        val pieces = when (message.channel) {
            Channel.ID_MPB -> media
            Channel.ID_PHONE -> phone
            else -> null
        }
        val whole = message.flags.toInt() and (AapFragments.FIRST or AapFragments.LAST) ==
            AapFragments.FIRST or AapFragments.LAST
        return if (whole && message.type < FIRST_SERVICE_TYPE) null else pieces
    }

    private fun read(channel: Int, complete: AapFragments.Whole) {
        runCatching {
            if (channel == Channel.ID_MPB) music(complete) else call(complete)
        }.onFailure { AaLog.w("AapCards: %s message not read: %s", Channel.name(channel), it.javaClass.simpleName) }
    }

    private fun music(whole: AapFragments.Whole) {
        when (whole.type) {
            MEDIA_PLAYBACK_METADATA -> song(MediaPlayback.MediaMetaData.parseFrom(whole.payload))
            MEDIA_PLAYBACK_STATUS -> MediaPlayback.MediaPlaybackStatus.parseFrom(whole.payload).let {
                source(it)
                state(it)
                playback(it)
            }
        }
    }

    private fun song(meta: MediaPlayback.MediaMetaData) {
        val song = if (meta.song.isNullOrBlank()) null else AaNowPlaying(
            song = meta.song,
            artist = meta.artist.orEmpty(),
            album = meta.album.orEmpty(),
            playing = playing,
            art = if (meta.hasAlbumArt() && !meta.albumArt.isEmpty) meta.albumArt.toByteArray() else null,
        )
        lastSong = song
        AaLog.i("AapCards: music card %s", if (song == null) "none" else "updated")
        onNowPlaying?.invoke(song)
    }

    private fun state(status: MediaPlayback.MediaPlaybackStatus) {
        if (!status.hasState()) return
        val now = status.state == MediaPlayback.MediaPlaybackStatus.State.PLAYING
        if (now == playing) return
        playing = now
        val song = lastSong?.copy(playing = now) ?: return
        lastSong = song
        AaLog.i("AapCards: music card %s", if (now) "playing" else "paused")
        onNowPlaying?.invoke(song)
    }

    private fun source(status: MediaPlayback.MediaPlaybackStatus) {
        val source = status.mediaSource?.trim().orEmpty()
        if (!status.hasMediaSource() || source.isEmpty() || source == lastSource) return
        lastSource = source
        onMediaApp?.invoke(source)
    }

    private fun playback(status: MediaPlayback.MediaPlaybackStatus) {
        val source = if (status.hasMediaSource()) status.mediaSource?.trim().orEmpty().ifEmpty { null } else null
        val playing = if (status.hasState()) status.state == MediaPlayback.MediaPlaybackStatus.State.PLAYING else null
        if (source == null && playing == null) return
        onPlayback?.invoke(source, playing)
    }

    private fun call(whole: AapFragments.Whole) {
        if (whole.type != PHONE_STATUS) return
        val caller = showing(whole.payload)
        if (caller == lastCaller) return
        lastCaller = caller
        AaLog.i("AapCards: call card %s", if (caller == null) "cleared" else if (caller.inCall) "in a call" else "ringing")
        onCaller?.invoke(caller)
    }

    companion object {
        /** Below this, a whole message belongs to the control layer (e.g. channel open = 7). */
        private const val FIRST_SERVICE_TYPE = 0x8000

        /** MediaPlaybackStatusMessageId.MEDIA_PLAYBACK_METADATA. */
        const val MEDIA_PLAYBACK_METADATA = 32771

        /** MediaPlaybackStatusMessageId.MEDIA_PLAYBACK_STATUS (protobuf enum calls 32769 MSG_PLAYBACK_METADATA). */
        const val MEDIA_PLAYBACK_STATUS = 32769

        /** PhoneStatusMessageId.PHONE_STATUS. */
        const val PHONE_STATUS = 32769

        /** PhoneStatus.State.INCOMING. */
        const val STATE_INCOMING = 4

        /** PhoneStatus.State values for an answered call (IN_CALL 1, ON_HOLD 2, CONFERENCED 5, MUTED 6). */
        val STATES_IN_CALL = setOf(1, 2, 5, 6)

        /** The first ringing call of a PhoneStatus payload, or null when none rings. */
        fun ringing(payload: ByteArray): AaCaller? = calls(payload).firstOrNull { !it.inCall }

        /** The call the dash card shows: first ringing call, else first answered call, else null. */
        fun showing(payload: ByteArray): AaCaller? =
            calls(payload).let { all -> all.firstOrNull { !it.inCall } ?: all.firstOrNull() }

        private fun calls(payload: ByteArray): List<AaCaller> {
            val found = mutableListOf<AaCaller>()
            val input = CodedInputStream.newInstance(payload)
            while (!input.isAtEnd) {
                val tag = input.readTag()
                if (WireFormat.getTagFieldNumber(tag) == 1 &&
                    WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_LENGTH_DELIMITED
                ) {
                    call(input.readByteArray())?.let { found += it }
                } else {
                    input.skipField(tag)
                }
            }
            return found
        }

        private fun call(bytes: ByteArray): AaCaller? {
            val input = CodedInputStream.newInstance(bytes)
            var state = -1
            var number = ""
            var id = ""
            while (!input.isAtEnd) {
                val tag = input.readTag()
                when (WireFormat.getTagFieldNumber(tag)) {
                    1 -> state = input.readEnum()
                    3 -> number = input.readString()
                    4 -> id = input.readString()
                    else -> input.skipField(tag)
                }
            }
            val inCall = state in STATES_IN_CALL
            if (state != STATE_INCOMING && !inCall) return null
            return AaCaller(
                name = id.trim().ifEmpty { number.trim() },
                inCall = inCall,
                numberOnly = id.isBlank() && number.isNotBlank(),
            )
        }
    }
}
