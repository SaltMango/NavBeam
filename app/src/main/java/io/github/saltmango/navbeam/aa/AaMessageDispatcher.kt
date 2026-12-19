package io.github.saltmango.navbeam.aa

/**
 * Clean NavBeam message dispatcher replacing REau's `AapMessageHandlerType` (video + control + nav,
 * without audio/mic globals).
 */
internal class AaMessageDispatcher(
    private val transport: AapTransport,
    config: AaConfig,
    private val video: AapVideo,
    private val onNavigation: ((NavGuidance) -> Unit)?,
    private val onVideoFrame: () -> Unit,
) : AapMessageHandler {

    private val control: AapControl = AapControlGateway(transport, config, onNavigation, microphone = null)

    override fun handle(message: AapMessage) {
        if (message.channel == Channel.ID_VID && video.process(message)) {
            onVideoFrame()
            if (isMediaData(message.type)) transport.sendMediaAck(message.channel)
            return
        }
        val msgType = message.type
        if (msgType in 0..31 || msgType in 32768..32799 || msgType in 65504..65535) {
            try {
                control.execute(message)
            } catch (e: Exception) {
                throw AapMessageHandler.HandleException(e)
            }
        }
    }

    private fun isMediaData(type: Int): Boolean = type == 0 || type == 1
}
