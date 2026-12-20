package io.github.saltmango.navbeam.aa

import io.github.saltmango.navbeam.aa.proto.Common

/**
 * Android Auto asks to open a channel ([io.github.saltmango.navbeam.aa.proto.Control.ChannelOpenRequest]); NavBeam accepts only the channels its own service discovery response announced in this
 * session ([ServiceDiscoveryResponse.announcedChannels]). With the sound sinks left out of the announcement ([AaConfig.audio] off, the default), a request for the music (6), the
 * guidance (4) or the voice (14) channel is not one NavBeam may say yes to: Android Auto could then send the phone's music to NavBeam and cut it off the rider's headset. Pure: the
 * answer is a function of the channel and of what was announced.
 */
internal object ChannelOpen {
    /** The status of the answer to a request to open [channel], given the channels [announced] to Android Auto: success for one of them, [Common.MessageStatus.STATUS_INVALID_CHANNEL] otherwise. */
    fun status(channel: Int, announced: Set<Int>): Common.MessageStatus =
        if (channel in announced) Common.MessageStatus.STATUS_SUCCESS else Common.MessageStatus.STATUS_INVALID_CHANNEL

    /** The line of the ride log (`[aa]`) for a request that is refused. */
    fun refusedLine(channel: Int): String = "channel open refused: chan $channel ${Channel.name(channel)} (not announced)"
}
