package io.github.saltmango.navbeam.aa

/**
 * Unfreezes Android Auto's projection process before dialing when Android's battery restriction has
 * frozen it after a previous session.
 *
 * Opening Android Auto's settings brings its process out of App Standby / freeze and waits [waitMs]
 * before dialing. Performed at most twice per connection loop: once before the first dial if the
 * previous session ended within `[SETTLE_MS, WINDOW_MS]`, and once after an unanswered negotiation.
 */
internal class AaWake(
    private val enabled: () -> Boolean,
    private val wake: () -> Unit,
    private val pause: suspend (Long) -> Unit,
    private val say: (String) -> Unit,
    private val waitMs: Long = WAIT_MS,
) {
    private var firstDial = true
    private var muteLeft = true
    private var muteSeen = false

    fun muteNegotiation() {
        if (muteLeft) muteSeen = true
    }

    suspend fun <T> dialing(nowMs: () -> Long, endedAtMs: () -> Long?, dial: suspend () -> T): T {
        beforeDial(nowMs(), endedAtMs())
        return dial()
    }

    private suspend fun beforeDial(nowMs: Long, endedAtMs: Long?) {
        val first = firstDial
        firstDial = false
        if (!enabled()) return
        val why = reasonToWake(first, nowMs, endedAtMs) ?: return
        wakeFor(why)
    }

    private fun reasonToWake(first: Boolean, nowMs: Long, endedAtMs: Long?): String? = when {
        first && due(nowMs, endedAtMs) ->
            "before the first dial: last session ended ${ago(nowMs, endedAtMs)} ago (Android may have frozen Android Auto)"
        muteSeen && muteLeft -> {
            muteLeft = false
            muteSeen = false
            "after an unanswered negotiation (Android Auto may be frozen); last session end: ${endedAgo(nowMs, endedAtMs)}"
        }
        else -> null
    }

    private suspend fun wakeFor(why: String) {
        say("waking Android Auto $why; opening settings and waiting $waitMs ms")
        runCatching { wake() }.onFailure { say("wake failed (${it.javaClass.simpleName}); dialing anyway") }
        pause(waitMs)
    }

    private fun ago(nowMs: Long, endedAtMs: Long?) = "${((nowMs - (endedAtMs ?: nowMs)) / MS_PER_SECOND)} s"

    private fun endedAgo(nowMs: Long, endedAtMs: Long?) = if (endedAtMs == null) "not known" else "${ago(nowMs, endedAtMs)} ago"

    companion object {
        const val SETTLE_MS = 8_000L
        const val WINDOW_MS = 45L * 60L * 1_000L
        const val WAIT_MS = 700L
        private const val MS_PER_SECOND = 1_000L

        fun due(nowMs: Long, endedAtMs: Long?): Boolean {
            if (endedAtMs == null) return false
            val since = nowMs - endedAtMs
            return since > SETTLE_MS && since < WINDOW_MS
        }
    }
}
