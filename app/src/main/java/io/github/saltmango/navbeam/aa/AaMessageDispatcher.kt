package io.github.saltmango.navbeam.aa

/**
 * Dispatches incoming AAP channel messages to video decoding, audio forwarding (with ACK),
 * media/call cards, navigation guidance, and the control/microphone gateway.
 */
internal class AaMessageDispatcher(
    private val transport: AapTransport,
    config: AaConfig,
    private val processVideo: (AapMessage) -> Boolean,
    onNavigation: ((NavGuidance) -> Unit)?,
    private val onVideoFrame: () -> Unit,
    microphone: AaMicrophone? = null,
    private val cards: AapCards? = null,
    private val audio: ((AaAudioFeed.Pcm) -> Unit)? = null,
    signalTuning: () -> AaDevSignalTuning = { AaDevSignalTuning() },
) : AapMessageHandler {

    private val control: AapControl = AapControlGateway(transport, config, onNavigation, microphone, signalTuning)

    @Throws(AapMessageHandler.HandleException::class)
    override fun handle(message: AapMessage) {
        if (tookMediaData(message)) return
        if (cards?.take(message) == true) return
        val msgType = message.type
        if (msgType in 0..31 || msgType in 32768..32799 || msgType in 65504..65535) {
            try {
                control.execute(message)
            } catch (e: Exception) {
                AaLog.e(e)
                throw AapMessageHandler.HandleException(e)
            }
        } else {
            AaLog.e("Unknown msg_type: %d, flags: %d, channel: %d", msgType, message.flags, message.channel)
        }
    }

    private fun tookMediaData(message: AapMessage): Boolean {
        val data = isMediaData(message.type)
        return when {
            message.channel == Channel.ID_VID && processVideo(message) -> {
                onVideoFrame()
                if (data) transport.sendMediaAck(message.channel)
                true
            }
            message.isAudio && data -> {
                try {
                    if (audio != null && message.type == 0) {
                        AaAudioFeed.pcm(message)?.let(audio)
                    }
                } finally {
                    transport.sendMediaAck(message.channel)
                }
                true
            }
            else -> false
        }
    }

    private fun isMediaData(type: Int): Boolean = type == 0 || type == 1
}
