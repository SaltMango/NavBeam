package io.github.saltmango.navbeam.aa

/**
 * Detects an open Android Auto session that has produced zero video access units for [silentAfterMs],
 * distinguishing a stuck Android Auto encoder from intentional video focus suppression ([restart]
 * resets the timer while video focus is held away).
 */
class VideoSilence(private val silentAfterMs: Long = SILENT_AFTER_MS) {
    private var startMs = -1L

    var isSilent = false
        private set

    fun check(nowMs: Long, units: Long): Boolean? {
        if (startMs < 0) startMs = nowMs
        val silent = units == 0L && nowMs - startMs >= silentAfterMs
        if (silent == isSilent) return null
        isSilent = silent
        return silent
    }

    fun restart(nowMs: Long): Boolean {
        val was = isSilent
        isSilent = false
        startMs = nowMs
        return was
    }

    companion object {
        const val SILENT_AFTER_MS = 10_000L
    }
}
