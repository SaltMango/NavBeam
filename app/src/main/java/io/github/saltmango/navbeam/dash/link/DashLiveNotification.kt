package io.github.saltmango.navbeam.dash.link

import io.github.saltmango.navbeam.dash.coordinator.LinkConnectionStage
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Snapshot of connection and navigation progress rendered into the foreground notification and
 * Android 16 Live Update status chip.
 */
data class DashLiveNotificationState(
    val stage: LinkConnectionStage = LinkConnectionStage.OFFLINE,
    val destinationName: String? = null,
    val hasDestination: Boolean = false,
    val hasRoute: Boolean = false,
    val maneuver: String? = null,
    val nextTurnDistanceM: Double? = null,
    val remainingMeters: Double? = null,
    val routeProgressFraction: Float? = null,
    val etaMinutes: Int? = null,
    val etaArrival: String? = null,
    val etaArrivalMs: Long = 0L,
    val offRoute: Boolean = false,
    val recalculating: Boolean = false,
    val arrived: Boolean = false,
)

/** Platform-agnostic notification payload produced by [DashNotificationFormatter]. */
data class DashNotificationContent(
    val title: String,
    val text: String,
    val subText: String?,
    val shortCriticalText: String?,
    val progressPermille: Int?,
    val indeterminate: Boolean,
    val requestPromotedOngoing: Boolean,
    val whenMs: Long?,
    val stage: LinkConnectionStage,
)

/**
 * Formats [DashLiveNotificationState] into concise notification fields and an Android 16
 * status-bar chip string (<= 7 chars) while throttling high-frequency GPS updates.
 */
object DashNotificationFormatter {
    const val PROGRESS_MAX = 1000
    const val MIN_UPDATE_INTERVAL_MS = 1_500L

    fun format(state: DashLiveNotificationState, nowMs: Long = System.currentTimeMillis()): DashNotificationContent {
        val navigating = state.hasDestination || state.hasRoute
        if (!navigating) {
            val (title, text) = when (state.stage) {
                LinkConnectionStage.STREAMING ->
                    "NavBeam — Live on dash" to "Map is live on the dash. Screen can stay off."
                LinkConnectionStage.CONNECTED ->
                    "NavBeam — Dash connected" to "Dash ready. Send a route or start projection."
                LinkConnectionStage.WIFI, LinkConnectionStage.AUTH ->
                    "NavBeam — Connecting to dash…" to "Establishing link with motorcycle display…"
                LinkConnectionStage.ERROR ->
                    "NavBeam — Dash link error" to "Check dash Wi-Fi connection or tap Stop."
                LinkConnectionStage.OFFLINE ->
                    "NavBeam — Dash active" to "Keeping dash link alive."
            }
            return DashNotificationContent(
                title = title,
                text = text,
                subText = null,
                shortCriticalText = null,
                progressPermille = null,
                indeterminate = false,
                requestPromotedOngoing = false,
                whenMs = null,
                stage = state.stage,
            )
        }

        val cleanDest = state.destinationName?.trim()?.takeIf { it.isNotEmpty() }
        val rerouting = state.recalculating || state.offRoute

        val title = when {
            state.arrived -> if (cleanDest != null) "Arrived at $cleanDest" else "Arrived at destination"
            rerouting -> "Rerouting…"
            !state.maneuver.isNullOrBlank() -> {
                val turnDist = state.nextTurnDistanceM?.let(::formatTurnDistance)
                if (turnDist != null) "$turnDist · ${state.maneuver}" else state.maneuver
            }
            cleanDest != null -> cleanDest
            else -> "Calculating route…"
        }

        val text = when {
            state.arrived -> cleanDest ?: "Destination reached"
            rerouting -> "Finding a new route…"
            else -> {
                val parts = buildList {
                    state.remainingMeters?.let { add("${formatRemainingDistance(it)} left") }
                    state.etaMinutes?.let { min ->
                        add(if (min <= 0) "<1 min" else "$min min")
                    }
                    state.etaArrival?.takeIf { it.isNotBlank() }?.let { add("ETA $it") }
                }
                if (parts.isNotEmpty()) parts.joinToString(" · ") else "Calculating route…"
            }
        }

        val shortChip = formatShortCriticalText(state, rerouting)

        val (progressPermille, indeterminate) = when {
            state.arrived -> PROGRESS_MAX to false
            rerouting || !state.hasRoute -> 0 to true
            state.routeProgressFraction != null ->
                (state.routeProgressFraction.coerceIn(0f, 1f) * PROGRESS_MAX).roundToInt() to false
            else -> 0 to true
        }

        val validWhenMs = if (!state.arrived && !rerouting && state.etaArrivalMs > nowMs + 60_000L) {
            state.etaArrivalMs
        } else {
            null
        }

        return DashNotificationContent(
            title = title,
            text = text,
            subText = cleanDest,
            shortCriticalText = shortChip,
            progressPermille = progressPermille,
            indeterminate = indeterminate,
            requestPromotedOngoing = true,
            whenMs = validWhenMs,
            stage = state.stage,
        )
    }

    fun shouldPublishUpdate(
        previous: DashNotificationContent?,
        next: DashNotificationContent,
        nowMs: Long,
        lastPublishedAtMs: Long,
    ): Boolean {
        if (previous == null) return true
        if (previous.stage != next.stage ||
            previous.requestPromotedOngoing != next.requestPromotedOngoing ||
            previous.indeterminate != next.indeterminate ||
            previous.subText != next.subText
        ) {
            return true
        }

        val visiblyChanged = previous.title != next.title ||
            previous.text != next.text ||
            previous.shortCriticalText != next.shortCriticalText ||
            abs((previous.progressPermille ?: -1) - (next.progressPermille ?: -1)) >= 10 ||
            ((previous.whenMs ?: 0L) != (next.whenMs ?: 0L) &&
                abs((previous.whenMs ?: 0L) - (next.whenMs ?: 0L)) >= 60_000L)

        if (!visiblyChanged) return false
        return nowMs - lastPublishedAtMs >= MIN_UPDATE_INTERVAL_MS
    }

    private fun formatShortCriticalText(state: DashLiveNotificationState, rerouting: Boolean): String {
        if (state.arrived) return "Arrived"
        if (rerouting) return "Reroute"
        state.etaMinutes?.let { min ->
            return when {
                min <= 0 -> "<1 min"
                min < 60 -> "$min min"
                else -> {
                    val h = min / 60
                    val m = min % 60
                    when {
                        h >= 10 || m == 0 -> "${h}h"
                        else -> "${h}h ${m}m"
                    }
                }
            }
        }
        val dist = state.nextTurnDistanceM ?: state.remainingMeters
        if (dist != null) return formatTurnDistance(dist)
        return "Route…"
    }

    internal fun formatTurnDistance(meters: Double): String {
        val clamped = meters.coerceAtLeast(0.0)
        return when {
            clamped < 10.0 -> "${clamped.roundToInt()} m"
            clamped < 1_000.0 -> {
                val rounded = ((clamped / 10.0).roundToInt() * 10).coerceAtLeast(10)
                if (rounded >= 1_000) "1.0 km" else "$rounded m"
            }
            clamped < 100_000.0 -> "%.1f km".format(Locale.US, clamped / 1_000.0)
            else -> "${(clamped / 1_000.0).roundToInt()} km"
        }
    }

    internal fun formatRemainingDistance(meters: Double): String {
        val clamped = meters.coerceAtLeast(0.0)
        return when {
            clamped < 1_000.0 -> {
                val rounded = ((clamped / 10.0).roundToInt() * 10)
                if (rounded >= 1_000) "1.0 km" else "$rounded m"
            }
            clamped < 10_000.0 -> "%.1f km".format(Locale.US, clamped / 1_000.0)
            else -> "${(clamped / 1_000.0).roundToInt()} km"
        }
    }
}
