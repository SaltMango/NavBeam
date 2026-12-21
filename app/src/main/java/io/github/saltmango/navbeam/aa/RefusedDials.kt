package io.github.saltmango.navbeam.aa

/**
 * Tracks consecutive refused/unanswered connection attempts and rate-limits progress logs to once
 * every [SAY_EVERY_MS] so waiting for Android Auto's Head Unit Server neither floods diagnostics nor
 * stays silent during long waits.
 */
internal class RefusedDials(private val callIn: Boolean = false) {
    var count = 0
        private set
    private var sinceMs = 0L
    private var saidMs = 0L

    fun refused(nowMs: Long) {
        if (count == 0) {
            sinceMs = nowMs
            saidMs = nowMs
        }
        count++
    }

    fun progress(nowMs: Long): String? {
        if (count == 0 || nowMs - saidMs < SAY_EVERY_MS) return null
        saidMs = nowMs
        val what = if (callIn) "ask(s) for a call unanswered" else "dial(s) refused"
        val tookMs = nowMs - sinceMs
        return "still no connection: $count $what in ${tookMs / 1_000}.${tookMs % 1_000 / 100} s, going on"
    }

    fun connected(nowMs: Long): String? {
        if (count == 0) return null
        val tookMs = nowMs - sinceMs
        val what = if (callIn) "ask(s) for a call unanswered" else "dial(s) refused"
        return "connected at last after $count $what in ${tookMs / 1_000}.${tookMs % 1_000 / 100} s".also { count = 0 }
    }

    private companion object {
        const val SAY_EVERY_MS = 10_000L
    }
}
