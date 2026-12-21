package io.github.saltmango.navbeam.util

import java.util.concurrent.ConcurrentHashMap

/**
 * Caches selected MediaCodec names per role/format key for the lifetime of the process so repeated decoder
 * restarts do not re-enumerate `MediaCodecList`.
 */
object CodecNames {
    private val chosen = ConcurrentHashMap<String, Choice>()

    private class Choice(val name: String?)

    fun pick(key: String, search: () -> String?): String? = chosen.getOrPut(key) { Choice(search()) }.name

    internal fun testOnlyForget() = chosen.clear()
}
