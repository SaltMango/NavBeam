package io.github.saltmango.navbeam.dash.link

/**
 * Classifies whether a platform `onLost` callback applies to sockets and/or the currently held link.
 * A late loss for a superseded network still silences sockets opened on that old network without
 * tearing down the active connection.
 */
internal object NetworkLoss {
    data class Reaction(val tellSockets: Boolean, val linkLost: Boolean)

    private val NOTHING = Reaction(tellSockets = false, linkLost = false)

    fun isCurrent(lost: Any?, held: Any?): Boolean = lost != null && held != null && lost == held

    fun ofRequest(lost: Any?, held: Any?): Reaction =
        if (lost == null) NOTHING else Reaction(tellSockets = true, linkLost = isCurrent(lost, held))

    fun ofWatcher(lost: Any?, watched: Any?, held: Any?, inForce: Boolean): Reaction =
        if (lost == null || lost != watched) NOTHING
        else Reaction(tellSockets = true, linkLost = isCurrent(lost, held) && inForce)
}

internal enum class WifiSighting { GOOD, UNKNOWN, GONE }

internal data class ScanEntry(
    val ssid: String,
    val levelDbm: Int,
    /** Monotonic timestamp in milliseconds (derived from `ScanResult.timestamp / 1000L`). */
    val timestampMs: Long,
)

internal data class ScanLook(
    val sighting: WifiSighting,
    val newestSightingMs: Long?,
)

/** Evaluates cached Wi-Fi scan results against freshness and signal thresholds. */
internal object DashScanPolicy {
    const val GOOD_SIGNAL_DBM = -75
    const val FRESH_SIGHTING_MS = 15_000L
    const val SIGHTING_FRESH_MS = 60_000L

    fun look(
        entries: List<ScanEntry>?,
        wantedSsid: String,
        prefixMatch: Boolean,
        nowMs: Long,
    ): ScanLook {
        if (entries.isNullOrEmpty()) return ScanLook(WifiSighting.UNKNOWN, null)
        val matching = entries.filter { DashWifiManager.matchesSsid(it.ssid, wantedSsid, prefixMatch) }
        val freshest = matching.filter { it.timestampMs in 1..nowMs }.maxByOrNull { it.timestampMs }
        val ageMs = freshest?.let { nowMs - it.timestampMs }
        val seenRecently = matching.any {
            it.timestampMs <= 0L || it.timestampMs > nowMs || (nowMs - it.timestampMs) <= SIGHTING_FRESH_MS
        }
        val sighting = when {
            matching.isEmpty() || !seenRecently -> WifiSighting.GONE
            ageMs != null && ageMs <= FRESH_SIGHTING_MS && matching.maxOf { it.levelDbm } >= GOOD_SIGNAL_DBM ->
                WifiSighting.GOOD
            else -> WifiSighting.UNKNOWN
        }
        return ScanLook(sighting, freshest?.timestampMs)
    }

    /** Returns true if a scan clearly sees the dash, false if absent/stale, or null if unreadable/empty. */
    fun seenInScan(
        entries: List<ScanEntry>?,
        wantedSsid: String,
        prefixMatch: Boolean,
        nowMs: Long,
    ): Boolean? = when (look(entries, wantedSsid, prefixMatch, nowMs).sighting) {
        WifiSighting.GOOD -> true
        WifiSighting.GONE -> false
        WifiSighting.UNKNOWN -> if (entries.isNullOrEmpty()) {
            null
        } else {
            val matching = entries.filter { DashWifiManager.matchesSsid(it.ssid, wantedSsid, prefixMatch) }
            matching.any { it.timestampMs <= 0L || it.timestampMs > nowMs || (nowMs - it.timestampMs) <= SIGHTING_FRESH_MS }
        }
    }
}

/**
 * Exponential backoff for repeated refused joins while the dash stays visible in scans.
 * Keeps [BASE_DELAY_MS] for the first [FREE_REFUSALS] refusals (giving a booting dash room),
 * then doubles (8 s -> 16 s -> 30 s cap). Resets when the dash is absent for at least
 * [ABSENCE_RESET_MS] (consistent with an ignition cycle) or on explicit [reset].
 */
internal class RefusalBackoff {
    private var refusals = 0
    private var lastSeenMs: Long? = null

    @Synchronized
    fun refused(look: ScanLook, nowMs: Long) {
        when (look.sighting) {
            WifiSighting.GOOD -> {
                val seenAt = look.newestSightingMs ?: nowMs
                val previousSeen = lastSeenMs
                if (previousSeen != null && seenAt - previousSeen >= ABSENCE_RESET_MS) {
                    refusals = 0
                }
                refusals++
                lastSeenMs = seenAt
            }
            WifiSighting.GONE -> {
                resetIfAbsentLongEnough(nowMs)
            }
            WifiSighting.UNKNOWN -> Unit
        }
    }

    /** Returns true when a confirmed absence crossed [ABSENCE_RESET_MS] and cleared backoff state. */
    @Synchronized
    fun noteScan(look: ScanLook, nowMs: Long): Boolean = when (look.sighting) {
        WifiSighting.GONE -> resetIfAbsentLongEnough(nowMs)
        WifiSighting.GOOD -> {
            val seenAt = look.newestSightingMs ?: nowMs
            val previousSeen = lastSeenMs
            val wasActive = refusals > FREE_REFUSALS
            if (previousSeen != null && seenAt - previousSeen >= ABSENCE_RESET_MS) {
                refusals = 0
                lastSeenMs = seenAt
                wasActive
            } else {
                false
            }
        }
        WifiSighting.UNKNOWN -> false
    }

    @Synchronized
    fun count(): Int = refusals

    @Synchronized
    fun isActive(): Boolean = refusals > FREE_REFUSALS

    @Synchronized
    fun pauseMs(): Long = pauseFor(refusals)

    @Synchronized
    fun reset() {
        refusals = 0
        lastSeenMs = null
    }

    private fun resetIfAbsentLongEnough(nowMs: Long): Boolean {
        val last = lastSeenMs ?: return false
        if (nowMs - last < ABSENCE_RESET_MS) return false
        val wasActive = refusals > FREE_REFUSALS
        refusals = 0
        lastSeenMs = null
        return wasActive
    }

    companion object {
        const val BASE_DELAY_MS = 4_000L
        const val FREE_REFUSALS = 3
        const val CAP_MS = 30_000L
        const val ABSENCE_RESET_MS = 20_000L
        private const val MAX_SHIFT = 4

        fun pauseFor(refusals: Int): Long {
            if (refusals <= FREE_REFUSALS) return BASE_DELAY_MS
            val shift = (refusals - FREE_REFUSALS).coerceAtMost(MAX_SHIFT)
            return minOf(CAP_MS, BASE_DELAY_MS shl shift)
        }
    }
}

/** Pure decision rules for network-request timeouts, first-approval Cancel handling, and refusal classification. */
internal object JoinRefusalPolicy {
    const val CONNECT_TIMEOUT_MS = 45_000
    const val FIRST_APPROVAL_TIMEOUT_MS = 120_000
    const val RECONNECT_TIMEOUT_MS = 10_000
    const val STUCK_AFTER = 3

    enum class InitialRefusal {
        NOT_FOUND,
        GONE_AFTER_JOIN,
        SEEN_NOT_JOINED,
        CANCELLED_APPROVAL,
        DASH_STUCK,
        UNKNOWN,
    }

    fun needsApproval(approvedSsids: Set<String>?, wantedSsid: String, prefixMatch: Boolean): Boolean {
        if (approvedSsids == null) return false
        return approvedSsids.none { DashWifiManager.matchesSsid(it, wantedSsid, prefixMatch) }
    }

    fun amongApproved(approvedSsids: Set<String>?, wantedSsid: String, prefixMatch: Boolean): Boolean =
        approvedSsids.orEmpty().any { DashWifiManager.matchesSsid(it, wantedSsid, prefixMatch) }

    fun timeoutForAttempt(everConnected: Boolean, firstApproval: Boolean): Int = when {
        everConnected -> RECONNECT_TIMEOUT_MS
        firstApproval -> maxOf(FIRST_APPROVAL_TIMEOUT_MS, CONNECT_TIMEOUT_MS)
        else -> CONNECT_TIMEOUT_MS
    }

    /**
     * Returns true when Android's first-time device-connection approval dialog may be visible.
     * An early `onUnavailable` in this state can be the user tapping Cancel and must not be
     * counted toward stuck-dash classification.
     */
    fun awaitingApproval(firstApproval: Boolean, joinedBefore: Boolean, approved: Boolean): Boolean =
        firstApproval && !joinedBefore && !approved

    fun isQuickRefusal(tookMs: Long, timeoutMs: Int): Boolean = tookMs < timeoutMs / 2

    fun earlyInARow(
        previous: Int,
        tookMs: Long,
        timeoutMs: Int,
        awaitingApproval: Boolean,
    ): Int = if (!awaitingApproval && isQuickRefusal(tookMs, timeoutMs)) previous + 1 else 0

    fun classifyInitialRefusal(
        seenInScan: Boolean?,
        tookMs: Long,
        timeoutMs: Int,
        joinedBefore: Boolean,
        earlyInARow: Int,
        awaitingApproval: Boolean,
    ): InitialRefusal = when {
        seenInScan == false -> if (joinedBefore) InitialRefusal.GONE_AFTER_JOIN else InitialRefusal.NOT_FOUND
        awaitingApproval && isQuickRefusal(tookMs, timeoutMs) -> InitialRefusal.CANCELLED_APPROVAL
        isQuickRefusal(tookMs, timeoutMs) && (joinedBefore || earlyInARow >= STUCK_AFTER) -> InitialRefusal.DASH_STUCK
        seenInScan == true -> InitialRefusal.SEEN_NOT_JOINED
        else -> InitialRefusal.UNKNOWN
    }
}
