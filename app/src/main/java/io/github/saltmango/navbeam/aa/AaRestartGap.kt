package io.github.saltmango.navbeam.aa

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Enforces a minimum [GAP_MS] quiet period after stopping an Android Auto session before re-dialing,
 * preventing `Already connected` failures while Android Auto finishes closing its server socket, and
 * tracks timestamps across process restarts for [PreviousSessionClosing] and [AaWake].
 */
@Suppress("TooManyFunctions")
object AaRestartGap {
    const val GAP_MS = 1_000L

    private const val FILE = "aa_restart_gap"
    private const val KEY_WALL = "stopped_wall_ms"
    private const val KEY_ELAPSED = "stopped_elapsed_ms"
    private const val KEY_ENDED_WALL = "ended_wall_ms"
    private const val KEY_ENDED_ELAPSED = "ended_elapsed_ms"

    @Volatile var lastStoppedAtMs: Long? = null
    @Volatile var lastEndedAtMs: Long? = null
    @Volatile var maybeClosingSinceMs: Long? = null
    @Volatile private var restoredThisProcess = false

    fun delayMs(nowMs: Long, stoppedAtMs: Long?): Long =
        if (stoppedAtMs == null) 0L else (stoppedAtMs + GAP_MS - nowMs).coerceAtLeast(0L)

    fun stopped(context: Context, nowElapsedMs: Long, nowWallMs: Long) = stopped(prefs(context), nowElapsedMs, nowWallMs)

    internal fun stopped(saved: SharedPreferences, nowElapsedMs: Long, nowWallMs: Long) {
        lastStoppedAtMs = nowElapsedMs
        lastEndedAtMs = nowElapsedMs
        restoredThisProcess = true
        saved.edit {
            putLong(KEY_WALL, nowWallMs)
            putLong(KEY_ELAPSED, nowElapsedMs)
            putLong(KEY_ENDED_WALL, nowWallMs)
            putLong(KEY_ENDED_ELAPSED, nowElapsedMs)
        }
    }

    fun sessionEnded(context: Context, nowElapsedMs: Long, nowWallMs: Long) = sessionEnded(prefs(context), nowElapsedMs, nowWallMs)

    internal fun sessionEnded(saved: SharedPreferences, nowElapsedMs: Long, nowWallMs: Long) {
        lastEndedAtMs = nowElapsedMs
        restoredThisProcess = true
        saved.edit {
            putLong(KEY_ENDED_WALL, nowWallMs)
            putLong(KEY_ENDED_ELAPSED, nowElapsedMs)
        }
    }

    fun restore(context: Context, nowElapsedMs: Long, nowWallMs: Long): String? = restore(prefs(context), nowElapsedMs, nowWallMs)

    internal fun restore(saved: SharedPreferences, nowElapsedMs: Long, nowWallMs: Long): String? {
        val first = !restoredThisProcess
        restoredThisProcess = true
        val keptEnd = saved.contains(KEY_ENDED_WALL) && saved.contains(KEY_ENDED_ELAPSED)
        if (first && lastEndedAtMs == null && keptEnd) {
            lastEndedAtMs = PreviousSessionClosing.restoredStop(
                saved.getLong(KEY_ENDED_WALL, 0L),
                saved.getLong(KEY_ENDED_ELAPSED, 0L),
                nowWallMs,
                nowElapsedMs,
            )
        }
        val kept = saved.contains(KEY_WALL) && saved.contains(KEY_ELAPSED)
        if (!first || lastStoppedAtMs != null || !kept) return null
        val stop = PreviousSessionClosing.restoredStop(
            saved.getLong(KEY_WALL, 0L),
            saved.getLong(KEY_ELAPSED, 0L),
            nowWallMs,
            nowElapsedMs,
        )
        lastStoppedAtMs = stop
        return when {
            stop == null -> "the stop kept by the process before cannot be trusted (reboot or clock change); no window"
            PreviousSessionClosing.within(nowElapsedMs, stop) ->
                "the previous process stopped ${(nowElapsedMs - stop) / 1_000} s ago; counting closing window from it"
            else -> "the previous process stopped ${(nowElapsedMs - stop) / 1_000} s ago; past closing window"
        }
    }

    fun dialBegun(nowMs: Long) {
        if (maybeClosingSinceMs == null) maybeClosingSinceMs = nowMs
    }

    fun portRefused() {
        maybeClosingSinceMs = null
    }

    fun answered(context: Context) {
        maybeClosingSinceMs = null
        prefs(context).edit { clear() }
    }

    fun reset(context: Context) = reset(prefs(context))

    internal fun reset(saved: SharedPreferences) {
        maybeClosingSinceMs = null
        lastStoppedAtMs = null
        lastEndedAtMs = null
        restoredThisProcess = true
        saved.edit { clear() }
    }

    internal fun testOnlyNewProcess() {
        maybeClosingSinceMs = null
        lastStoppedAtMs = null
        lastEndedAtMs = null
        restoredThisProcess = false
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
