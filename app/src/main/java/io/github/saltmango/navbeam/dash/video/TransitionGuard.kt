package io.github.saltmango.navbeam.dash.video

import java.util.EnumMap
import java.util.Locale

/**
 * Stream events that trigger an abrupt visual change and can make the encoder emit oversized IDRs.
 * Only [inStream] transitions may use gradual intra-refresh; starts and reconnects require a full
 * IDR with SPS/PPS so the dash decoder can lock on from scratch.
 */
enum class TransitionKind(val inStream: Boolean, val label: String) {
    OPENING(false, "opening"),
    RECONNECTION(false, "reconnection"),
    ANALOG_RETURN(false, "analog return"),
    BLACK_SCREEN_RETURN(true, "black screen return"),
}

/** Mechanism used to bound keyframe size during a [TransitionKind] window. */
enum class Containment(val label: String) {
    GRADUAL("gradual refresh"),
    HARD_CAP("hard cap"),
    NONE("none"),
}

/** Codec feature availability for transition containment. */
data class CodecAccepts(val intraRefresh: Boolean, val qpBounds: Boolean) {
    fun text(): String = "qp-bounds=${yesNo(qpBounds)} intra-refresh=${yesNo(intraRefresh)}"

    companion object {
        val NONE = CodecAccepts(intraRefresh = false, qpBounds = false)
        private fun yesNo(on: Boolean): String = if (on) "yes" else "no"
    }
}

/** Live codec parameter action produced by [TransitionGuard]. */
enum class TransitionAct { QP_FLOOR_ON, QP_FLOOR_OFF, REFRESH_ON, REFRESH_OFF, SYNC_FRAME }

/** Pure policy rules mapping [TransitionKind] and codec capabilities to containment parameters. */
object TransitionPolicy {
    const val QP_I_MIN_FLOOR = 30
    const val QP_I_MIN_RELAXED = 10
    const val RAMP_QUIET_MS = 10_000L
    const val WINDOW_MS = 2_500L
    const val SAFETY_KEYFRAME_MS = 1_000L

    /** Literal matches `MediaFormat.KEY_VIDEO_QP_I_MIN` (API 31) without raising `minSdk = 29`. */
    const val KEY_QP_I_MIN = "video-qp-i-min"

    /** Literal matches `MediaFormat.KEY_INTRA_REFRESH_PERIOD` so JVM unit tests need no stubs. */
    const val KEY_INTRA_REFRESH_PERIOD = "intra-refresh-period"

    fun acceptsFrom(sdkInt: Int, qpBounds: Boolean?, intraRefresh: Boolean?): CodecAccepts =
        CodecAccepts(
            intraRefresh = intraRefresh == true,
            qpBounds = sdkInt >= 31 && qpBounds == true,
        )

    fun containment(
        kind: TransitionKind,
        accepts: CodecAccepts,
        streamOpen: Boolean = true,
    ): Containment = when {
        kind.inStream && streamOpen && accepts.intraRefresh -> Containment.GRADUAL
        accepts.qpBounds -> Containment.HARD_CAP
        else -> Containment.NONE
    }

    fun relaxedQp(codecDefault: Int?): Int =
        codecDefault?.takeIf { it in 0 until QP_I_MIN_FLOOR } ?: QP_I_MIN_RELAXED

    fun floorFormatKeys(): Map<String, Int> = mapOf(KEY_QP_I_MIN to QP_I_MIN_FLOOR)

    fun parameters(
        acts: List<TransitionAct>,
        refreshPeriodFrames: Int,
        relaxedQp: Int = QP_I_MIN_RELAXED,
    ): Pair<Map<String, Int>, Boolean> {
        val map = LinkedHashMap<String, Int>()
        for (act in acts) {
            when (act) {
                TransitionAct.QP_FLOOR_ON -> map[KEY_QP_I_MIN] = QP_I_MIN_FLOOR
                TransitionAct.QP_FLOOR_OFF -> map[KEY_QP_I_MIN] = relaxedQp
                TransitionAct.REFRESH_ON -> map[KEY_INTRA_REFRESH_PERIOD] = refreshPeriodFrames.coerceAtLeast(1)
                TransitionAct.REFRESH_OFF -> map[KEY_INTRA_REFRESH_PERIOD] = 0
                TransitionAct.SYNC_FRAME -> Unit
            }
        }
        return map to (TransitionAct.SYNC_FRAME in acts)
    }

    fun sessionLine(
        codec: String,
        accepts: CodecAccepts,
        openingKind: TransitionKind,
        floorEchoed: Boolean?,
    ): String {
        val inStream = containment(TransitionKind.BLACK_SCREEN_RETURN, accepts)
        val restarts = containment(TransitionKind.OPENING, accepts)
        val echo = floorEchoed?.let { " (floor echoed: ${if (it) "yes" else "no"})" } ?: ""
        val withFloor = if (inStream == Containment.GRADUAL && accepts.qpBounds) " under QP floor" else ""
        return "transition containment: $codec accepts ${accepts.text()}; " +
            "${TransitionKind.BLACK_SCREEN_RETURN.label}: ${inStream.label}$withFloor; " +
            "restarts: ${restarts.label}$echo; opening: ${openingKind.label}"
    }
}

/**
 * Tracks active transition windows for a single encoder stream.
 *
 * During an in-stream [Containment.GRADUAL] window, no IDR is requested upfront so the encoder
 * refreshes macroblocks progressively without spiking traffic. If no keyframe is emitted within
 * [TransitionPolicy.SAFETY_KEYFRAME_MS], [tick] triggers a single fallback sync frame so a codec
 * that ignores intra-refresh cannot leave the display stale until [TransitionPolicy.WINDOW_MS].
 */
class TransitionGuard(
    private val capBytes: Int = KeyframeCap.CAP_BYTES,
    private val safetyAsks: Boolean = true,
) {
    @Volatile
    var accepts: CodecAccepts = CodecAccepts.NONE
        private set

    @Volatile
    var relaxedQp: Int = TransitionPolicy.QP_I_MIN_RELAXED
        private set

    class Begin(
        val containment: Containment,
        val acts: List<TransitionAct>,
        val askSync: Boolean,
        val line: String,
    )

    class Tick(
        val acts: List<TransitionAct>,
        val line: String?,
        val safetyKeyframe: Boolean = false,
    )

    class Seen(val line: String?)

    private class Pending(val kind: TransitionKind, val containment: Containment)

    private var streamOpen = false
    private var active: Containment? = null
    private var activeKind: TransitionKind? = null
    private var lastKind = TransitionKind.OPENING
    private var refreshOn = false
    private var floorOn = false
    private var refreshRefused = false
    private var floorRefusedLive = false
    private var owner = 0
    private var windowStartMs: Long? = null
    private var pending: Pending? = null
    private var safetyDone = true
    private var keyframeInWindow = false
    private var lastRampMs: Long? = null
    private val counts = EnumMap<TransitionKind, Int>(TransitionKind::class.java)
    private var largestKeyframe = 0
    private var overCap = 0
    private var seenKeyframes = 0

    val gradualOn: Boolean
        @Synchronized get() = active == Containment.GRADUAL

    private fun usable(): CodecAccepts = CodecAccepts(
        intraRefresh = accepts.intraRefresh && !refreshRefused,
        qpBounds = accepts.qpBounds && !floorRefusedLive,
    )

    /** Records that a new encoder started and returns its ownership token for [keyframe] calls. */
    @Synchronized
    fun opened(
        kind: TransitionKind,
        containment: Containment,
        codecAccepts: CodecAccepts,
        relaxed: Int,
    ): Int {
        count(kind)
        accepts = codecAccepts
        relaxedQp = relaxed
        refreshRefused = false
        floorRefusedLive = false
        streamOpen = false
        refreshOn = false
        floorOn = containment == Containment.HARD_CAP
        active = containment.takeIf { it == Containment.HARD_CAP }
        activeKind = kind.takeIf { active != null }
        lastKind = kind
        windowStartMs = null
        safetyDone = true
        keyframeInWindow = false
        pending = Pending(kind, containment)
        owner++
        return owner
    }

    /** Returns true when no bitrate ramp began within [TransitionPolicy.RAMP_QUIET_MS]. */
    @Synchronized
    fun rampWanted(nowMs: Long): Boolean =
        lastRampMs?.let { nowMs - it >= TransitionPolicy.RAMP_QUIET_MS } ?: true

    @Synchronized
    fun sinceRampMs(nowMs: Long): Long? = lastRampMs?.let { nowMs - it }

    @Synchronized
    fun rampStarted(nowMs: Long) {
        lastRampMs = nowMs
    }

    @Synchronized
    fun begin(kind: TransitionKind, nowMs: Long): Begin {
        val wanted = TransitionPolicy.containment(kind, usable(), streamOpen)
        if (!kind.inStream) streamOpen = false
        val acts = moveTo(wanted)
        activeKind = kind.takeIf { active != null }
        lastKind = kind
        windowStartMs = nowMs
        safetyDone = wanted != Containment.GRADUAL
        keyframeInWindow = false
        pending = Pending(kind, wanted)
        count(kind)
        val askSync = kind.inStream && wanted != Containment.GRADUAL
        val note = if (wanted == Containment.GRADUAL) " (no IDR requested upfront)" else ""
        return Begin(wanted, acts, askSync, "transition: ${kind.label}, ${wanted.label}$note")
    }

    /** Steps down one containment level after the running codec rejected live parameters. */
    @Synchronized
    fun fallback(nowMs: Long): Begin {
        val from = active ?: Containment.NONE
        if (from == Containment.GRADUAL) refreshRefused = true else floorRefusedLive = true
        refreshOn = false
        floorOn = false
        val wanted = TransitionPolicy.containment(lastKind, usable(), streamOpen)
        val acts = moveTo(wanted)
        activeKind = lastKind.takeIf { active != null }
        windowStartMs = nowMs
        safetyDone = true
        pending = Pending(lastKind, wanted)
        return Begin(
            containment = wanted,
            acts = acts,
            askSync = lastKind.inStream && wanted != Containment.GRADUAL,
            line = "transition: ${lastKind.label}, ${from.label} refused by codec, using ${wanted.label}",
        )
    }

    @Synchronized
    fun keyframe(nowMs: Long, bytes: Int, from: Int = owner): Seen {
        if (from != owner) return Seen(null)
        streamOpen = true
        keyframeInWindow = true
        if (active != null && windowStartMs == null) windowStartMs = nowMs
        val p = pending ?: return Seen(null)
        pending = null
        seenKeyframes++
        largestKeyframe = maxOf(largestKeyframe, bytes)
        if (bytes > capBytes) overCap++
        val status = if (bytes > capBytes) ", OVER cap" else ""
        return Seen("transition keyframe: ${p.kind.label}, ${p.containment.label}: $bytes B (cap $capBytes B)$status")
    }

    @Synchronized
    fun tick(nowMs: Long): Tick {
        val mode = active ?: return Tick(emptyList(), null)
        val started = windowStartMs ?: return Tick(emptyList(), null)
        if (nowMs - started < TransitionPolicy.WINDOW_MS) return safetyTick(nowMs, started)
        val kind = activeKind
        val wasRefreshing = refreshOn
        val acts = ArrayList<TransitionAct>()
        if (refreshOn) acts += TransitionAct.REFRESH_OFF
        if (floorOn) acts += TransitionAct.QP_FLOOR_OFF
        if (wasRefreshing) acts += TransitionAct.SYNC_FRAME
        refreshOn = false
        floorOn = false
        active = null
        activeKind = null
        windowStartMs = null
        safetyDone = true
        return Tick(acts, "transition window ended: ${kind?.label ?: "?"}, ${mode.label} after ${nowMs - started} ms")
    }

    private fun safetyTick(nowMs: Long, started: Long): Tick {
        val due = !safetyDone && nowMs - started >= TransitionPolicy.SAFETY_KEYFRAME_MS
        if (due) safetyDone = true
        if (!due || keyframeInWindow) return Tick(emptyList(), null)
        val detail = if (safetyAsks) "requesting sync frame" else "sync frame suppressed"
        return Tick(
            acts = emptyList(),
            line = "transition: gradual refresh produced no keyframe in ${TransitionPolicy.SAFETY_KEYFRAME_MS} ms; $detail",
            safetyKeyframe = safetyAsks,
        )
    }

    @Synchronized
    fun summary(): String? {
        if (counts.isEmpty()) return null
        val kinds = TransitionKind.entries.joinToString(", ") { "${it.label} ${counts[it] ?: 0}" }
        return String.format(
            Locale.US,
            "transitions: %s; keyframes=%d largest=%dB overCap=%d",
            kinds, seenKeyframes, largestKeyframe, overCap,
        )
    }

    private fun count(kind: TransitionKind) {
        counts[kind] = (counts[kind] ?: 0) + 1
    }

    private fun moveTo(wanted: Containment): List<TransitionAct> {
        val refresh = wanted == Containment.GRADUAL
        val floor = wanted == Containment.HARD_CAP || (refresh && usable().qpBounds)
        val acts = ArrayList<TransitionAct>()
        if (refresh != refreshOn) acts += if (refresh) TransitionAct.REFRESH_ON else TransitionAct.REFRESH_OFF
        if (floor != floorOn) acts += if (floor) TransitionAct.QP_FLOOR_ON else TransitionAct.QP_FLOOR_OFF
        refreshOn = refresh
        floorOn = floor
        active = wanted.takeIf { it != Containment.NONE }
        return acts
    }
}
