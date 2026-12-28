package io.github.saltmango.navbeam.dash.link

import java.util.Locale

/**
 * Adaptive pacing for the four initial route cards sent during [DashSession] nav-mode entry.
 *
 * Uses [Pace.QUICK] (`4 x 100 ms`) by default to cut ~1.2 s from every connect/reconnect. Because
 * the dash gives no explicit ack confirming the map appeared, a session that fails within
 * [TRIAL_MS] after a quick entry schedules a one-shot fallback to [Pace.OLD] (`100/500/500/500 ms`)
 * on the next connection, then returns to [Pace.QUICK] so a transient drop never permanently slows
 * subsequent connects.
 */
internal class NavEntryPace(private val clockMs: () -> Long) {
    enum class Pace { QUICK, OLD }

    private val lock = Any()
    private var oldNext = false
    private var quickStartedAtMs = NONE
    private var streamStartedAtMs = NONE

    /** Clears any in-flight trial for a new session while preserving a pending fallback decision. */
    fun sessionStarts() = synchronized(lock) {
        quickStartedAtMs = NONE
        streamStartedAtMs = NONE
    }

    /** Anchors the trial window to stream start once the session enters STREAMING. */
    fun streamStarts() = synchronized(lock) {
        streamStartedAtMs = clockMs()
    }

    /** Returns the pace for the upcoming nav-mode entry and consumes any pending fallback. */
    fun entryStarts(): Pace = synchronized(lock) {
        if (oldNext) {
            oldNext = false
            quickStartedAtMs = NONE
            Pace.OLD
        } else {
            quickStartedAtMs = clockMs()
            Pace.QUICK
        }
    }

    /**
     * Records a session failure. Returns a diagnostic line and arms a one-shot [Pace.OLD] retry
     * when a quick-entry session failed within [TRIAL_MS]; otherwise returns null.
     */
    fun fell(reason: String): String? = synchronized(lock) {
        val started = quickStartedAtMs
        quickStartedAtMs = NONE
        if (started == NONE) return null
        val now = clockMs()
        val streaming = streamStartedAtMs != NONE
        val sinceEntryMs = now - started
        val trialElapsedMs = if (streaming) now - streamStartedAtMs else sinceEntryMs
        if (trialElapsedMs !in 0..TRIAL_MS) return null
        oldNext = true
        val where = if (streaming) "in STREAMING" else "before STREAMING"
        "nav entry: quick entry session fell ${seconds(sinceEntryMs)} s after entry, $where ($reason); " +
            "next connection uses normal pace (100/500/500/500 ms)"
    }

    val oldIsNext: Boolean get() = synchronized(lock) { oldNext }

    companion object {
        const val TRIAL_MS = 20_000L

        private const val CARDS = 4
        private const val NONE = Long.MIN_VALUE
        private const val MS_PER_S = 1_000.0

        fun pausesMs(pace: Pace): List<Long> = when (pace) {
            Pace.QUICK -> List(CARDS) { 100L }
            Pace.OLD -> listOf(100L, 500L, 500L, 500L)
        }

        private fun seconds(ms: Long): String = String.format(Locale.US, "%.1f", ms / MS_PER_S)
    }
}
