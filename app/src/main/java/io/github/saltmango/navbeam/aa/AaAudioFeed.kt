package io.github.saltmango.navbeam.aa

/**
 * Extracts PCM audio from whole data messages sent by Android Auto on the media (`ID_AUD`),
 * guidance (`ID_AU1`), or speech (`ID_SPE`) channels when audio forwarding is enabled.
 */
object AaAudioFeed {
    enum class Stream(val sampleRate: Int, val channels: Int) {
        MEDIA(48_000, 2),
        GUIDANCE(16_000, 1),
        SPEECH(16_000, 1),
        ;

        val frameBytes: Int get() = 2 * channels
    }

    class Pcm(val stream: Stream, val data: ByteArray)

    private const val WHOLE = 11
    private const val PAYLOAD_AFTER_TIMESTAMP = 10

    /** Returns a copy of the whole-frame PCM inside [message], or null if not supported audio data. */
    internal fun pcm(message: AapMessage): Pcm? {
        val stream = streamOf(message.channel)
        val whole = message.type == 0 && message.flags.toInt() == WHOLE
        val frames = if (stream == null) 0 else (message.size - PAYLOAD_AFTER_TIMESTAMP) / stream.frameBytes
        return if (stream == null || !whole || frames <= 0) {
            null
        } else {
            Pcm(
                stream,
                message.data.copyOfRange(PAYLOAD_AFTER_TIMESTAMP, PAYLOAD_AFTER_TIMESTAMP + frames * stream.frameBytes),
            )
        }
    }

    private fun streamOf(channel: Int): Stream? = when (channel) {
        Channel.ID_AUD -> Stream.MEDIA
        Channel.ID_AU1 -> Stream.GUIDANCE
        Channel.ID_SPE -> Stream.SPEECH
        else -> null
    }
}
