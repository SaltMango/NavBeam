package io.github.saltmango.navbeam.aa

/**
 * Exponential backoff for reconnect dials when Android Auto's head unit server accepts a TCP socket
 * but fails to answer the AAP version/TLS handshake.
 *
 * Without backoff, each unanswered dial holds a socket open for the entire handshake timeout and leaks
 * half-closed server slots in Android Auto. From the first unanswered handshake onward the pause between
 * dials grows `5 s -> 10 s -> 20 s -> 30 s` (`capMs`) with no socket open in between, resetting via
 * [hurry] (user returned from Android Auto settings) or [answered].
 */
internal class DialPace(private val baseMs: Long = BASE_MS, private val capMs: Long = CAP_MS) {
    private var streak = 0

    val mutes: Int get() = streak

    fun afterMute(): Long {
        streak++
        return waitFor(streak)
    }

    fun waitFor(mute: Int): Long = (baseMs shl (mute - 1).coerceIn(0, MAX_DOUBLINGS)).coerceAtMost(capMs)

    fun hurry() {
        streak = 0
    }

    fun answered() {
        streak = 0
    }

    companion object {
        const val BASE_MS = 5_000L
        const val CAP_MS = 30_000L
        private const val MAX_DOUBLINGS = 10
    }
}
