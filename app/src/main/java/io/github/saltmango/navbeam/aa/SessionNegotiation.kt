package io.github.saltmango.navbeam.aa

/**
 * Coalesces configuration-triggered session restarts while a session is still negotiating so rapid
 * setting changes (DPI, touch capability) do not send `ByeByeRequest` mid-handshake and leave
 * Android Auto's head unit server unresponsive.
 *
 * Defers [end] until [settled] (e.g., first picture or active channels settled) or [ceilingMs] elapses,
 * always running [end] via [later] rather than directly on the AAP read thread.
 */
internal class SessionNegotiation(
    private val ceilingMs: Long = CEILING_MS,
    private val now: () -> Long,
    private val later: (Long, () -> Unit) -> () -> Unit,
    private val say: (String) -> Unit,
    private val end: () -> Unit,
) {
    private var negotiating = false
    private var begunAt = 0L
    private var epoch = 0L
    private var waiting = false
    private var waitingSince = 0L
    private var cancelTimer: (() -> Unit)? = null

    @Synchronized
    fun begin() {
        dropWaiting()
        negotiating = true
        begunAt = now()
        epoch++
    }

    fun request() {
        synchronized(this) {
            if (negotiating && now() - begunAt < ceilingMs) {
                if (!waiting) {
                    waiting = true
                    waitingSince = now()
                    cancelTimer = later(ceilingMs - (now() - begunAt)) { ceilingReached() }
                }
                return
            }
        }
        end()
    }

    fun settled(why: String) {
        val (waited, mine) = synchronized(this) {
            if (!negotiating) return
            negotiating = false
            (takeWaited() ?: return) to epoch
        }
        say("session change waited for handshake ($waited ms, settled via $why)")
        later(0L) { if (synchronized(this) { epoch == mine }) end() }
    }

    fun over() {
        val dropped = synchronized(this) {
            negotiating = false
            epoch++
            takeWaited()
        } ?: return
        say("session change waited for handshake ($dropped ms): session ended first; next session picks up latest config")
    }

    private fun ceilingReached() {
        val waited = synchronized(this) {
            if (!waiting) return
            negotiating = false
            cancelTimer = null
            takeWaited()
        } ?: return
        say("session change waited for handshake ($waited ms, ceiling $ceilingMs ms reached): restarting now")
        end()
    }

    private fun takeWaited(): Long? {
        if (!waiting) return null
        val waited = now() - waitingSince
        dropWaiting()
        return waited
    }

    private fun dropWaiting() {
        waiting = false
        cancelTimer?.invoke()
        cancelTimer = null
    }

    companion object {
        const val CEILING_MS = 5_000L
    }
}
