package io.github.saltmango.navbeam.aa

/**
 * Guards [AaAudioPlayer] against audio feedback loops caused by Android Auto's Remote Submix capture
 * when audio sinks are announced. Tracks play with `USAGE_UNKNOWN` so AA's policy mix does not
 * recapture them, and lanes shut down if the routed device resolves to `TYPE_REMOTE_SUBMIX`.
 */
object AaAudioRoute {
    private const val TYPE_REMOTE_SUBMIX = 25
    const val CHECK_AFTER = 8
    private val CHECK_AGAIN = setOf(16, 32, 64)
    private const val USAGE_UNKNOWN = 0

    fun isTheLoop(routedDeviceType: Int?): Boolean = routedDeviceType == TYPE_REMOTE_SUBMIX

    fun checkNow(written: Int): Boolean = written == CHECK_AFTER || written in CHECK_AGAIN

    @Suppress("UNUSED_PARAMETER")
    fun usageOf(stream: AaAudioFeed.Stream): Int = USAGE_UNKNOWN
}
