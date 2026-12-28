package io.github.saltmango.navbeam.dash.video

import java.util.concurrent.atomic.AtomicLong

/**
 * Detects a blocked video send while frames are still being produced and the dash is alive.
 *
 * Producer and output threads only update volatile timestamps without taking locks so the watch
 * coroutine can trigger a link teardown even when the output thread is stuck inside a send.
 * Triggers are rate-limited across reconnects via [throttle] so a persistent stall cannot spin
 * the connection loop.
 */
class OutputStallWatchdog(
    private val clockMs: () -> Long,
    private val stallMs: Long = STALL_MS,
    private val cooldownMs: Long = COOLDOWN_MS,
    private val frameActiveMs: Long = FRAME_ACTIVE_MS,
    private val dashAliveMs: Long = DASH_ALIVE_MS,
    private val throttle: Throttle = Throttle.SHARED,
) {
    /** Rate-limits stall reconnect triggers across stream restarts. */
    class Throttle {
        private val lastMs = AtomicLong(NEVER)

        fun take(nowMs: Long, minGapMs: Long): Boolean {
            while (true) {
                val last = lastMs.get()
                if (last != NEVER && nowMs - last < minGapMs) return false
                if (lastMs.compareAndSet(last, nowMs)) return true
            }
        }

        companion object {
            private const val NEVER = Long.MIN_VALUE
            val SHARED = Throttle()
        }
    }

    @Volatile private var sendStartedMs = 0L
    @Volatile private var sendFinishedMs = 0L
    @Volatile private var lastFrameMs = 0L
    @Volatile private var firedForStartMs = 0L

    fun frameProduced() {
        lastFrameMs = clockMs()
    }

    fun sendStarted() {
        sendStartedMs = clockMs()
    }

    fun sendFinished() {
        sendFinishedMs = clockMs()
    }

    fun isSendInFlight(): Boolean = sendStartedMs > sendFinishedMs

    fun reset() {
        sendStartedMs = 0L
        sendFinishedMs = 0L
        lastFrameMs = 0L
        firedForStartMs = 0L
    }

    /**
     * Returns the blocked duration in milliseconds when a reconnect should be triggered, or null.
     * [dashHeardAgoMs] is the age of the last packet received from the dash, or null when offline
     * or silenced.
     */
    fun check(dashHeardAgoMs: Long?): Long? {
        val started = sendStartedMs
        if (started == 0L || started <= sendFinishedMs || started == firedForStartMs) return null
        val now = clockMs()
        val blockedMs = now - started
        if (blockedMs < stallMs) return null

        val frameAge = now - lastFrameMs
        if (lastFrameMs == 0L || frameAge > frameActiveMs) return null

        val alive = dashHeardAgoMs != null && dashHeardAgoMs <= dashAliveMs
        if (!alive) return null

        firedForStartMs = started
        if (!throttle.take(now, cooldownMs)) return null
        return blockedMs
    }

    companion object {
        const val STALL_MS = 5_000L
        const val COOLDOWN_MS = 60_000L
        const val FRAME_ACTIVE_MS = 2_000L
        const val DASH_ALIVE_MS = 3_000L
        const val TICK_MS = 500L
    }
}
