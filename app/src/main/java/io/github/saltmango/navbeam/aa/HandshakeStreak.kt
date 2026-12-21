package io.github.saltmango.navbeam.aa

/**
 * Counts consecutive TCP connections where Android Auto accepted the socket but failed to complete
 * the handshake. Once [threshold] consecutive failures occur (1 if the previous process ended mid-session,
 * 3 otherwise), reports Android Auto as unresponsive until a handshake succeeds.
 */
class HandshakeStreak(quick: Boolean = false) {
    var inARow = 0
        private set

    var everAnswered = false
        private set

    var threshold = if (quick) 1 else THRESHOLD
        private set

    fun after(handshook: Boolean): Boolean {
        if (handshook) {
            threshold = THRESHOLD
            everAnswered = true
        }
        inARow = if (handshook) 0 else inARow + 1
        return inARow >= threshold
    }

    private companion object {
        const val THRESHOLD = 3
    }
}
