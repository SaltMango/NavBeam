package io.github.saltmango.navbeam.aa

/**
 * Classification of an accepted-but-unanswered Android Auto connection.
 */
enum class AaMuteKind {
    CONNECTING,
    CLOSING_PREVIOUS,
    UNRESPONSIVE,
}

/**
 * Distinguishes Android Auto gracefully tearing down a just-ended session (~70 s on Android Auto 17.8+)
 * from a wedged head unit server that requires user/OS intervention. Inside [WINDOW_MS] of our own
 * previous stop (or initial dial doubt window before any handshake succeeds), unanswered handshakes are
 * classified as [AaMuteKind.CLOSING_PREVIOUS] rather than [AaMuteKind.UNRESPONSIVE].
 */
object PreviousSessionClosing {
    const val WINDOW_MS = 120_000L
    const val CLOCK_SKEW_MS = 5_000L

    fun within(nowMs: Long, stoppedAtMs: Long?): Boolean = stoppedAtMs != null && nowMs - stoppedAtMs in 0..WINDOW_MS

    fun restoredStop(savedWallMs: Long, savedElapsedMs: Long, nowWallMs: Long, nowElapsedMs: Long): Long? {
        val byElapsed = nowElapsedMs - savedElapsedMs
        val byWall = nowWallMs - savedWallMs
        if (byElapsed < 0 || byWall < 0) return null
        return if (kotlin.math.abs(byElapsed - byWall) <= CLOCK_SKEW_MS) savedElapsedMs else null
    }

    fun maybeClosing(nowMs: Long, maybeSinceMs: Long?): Boolean = within(nowMs, maybeSinceMs)

    fun unansweredState(
        nowMs: Long,
        stoppedAtMs: Long?,
        answeredSinceStart: Boolean,
        maybeSinceMs: Long? = null,
    ): AaMuteKind =
        if (!answeredSinceStart && (within(nowMs, stoppedAtMs) || maybeClosing(nowMs, maybeSinceMs))) {
            AaMuteKind.CLOSING_PREVIOUS
        } else {
            AaMuteKind.UNRESPONSIVE
        }

    fun windowEnded(previous: AaMuteKind?, next: AaMuteKind): Boolean =
        previous == AaMuteKind.CLOSING_PREVIOUS && next == AaMuteKind.UNRESPONSIVE

    fun stateOnAccept(
        current: AaMuteKind,
        nowMs: Long,
        stoppedAtMs: Long?,
        answeredSinceStart: Boolean,
        maybeSinceMs: Long? = null,
    ): AaMuteKind = when {
        current == AaMuteKind.UNRESPONSIVE -> current
        current == AaMuteKind.CLOSING_PREVIOUS && !answeredSinceStart &&
            (within(nowMs, stoppedAtMs) || maybeClosing(nowMs, maybeSinceMs)) -> current
        else -> AaMuteKind.CONNECTING
    }
}
