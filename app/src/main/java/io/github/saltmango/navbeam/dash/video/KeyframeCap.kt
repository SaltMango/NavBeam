package io.github.saltmango.navbeam.dash.video

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Regulates requested H.264 bitrate so IDR keyframes stay within [capBytes].
 *
 * Motorcycle dashboards decode H.264 in software on constrained hardware; an already-encoded IDR
 * cannot be truncated without breaking decoding, so overshoots lower the requested bitrate factor
 * for subsequent keyframes and calm keyframes gradually restore it.
 */
class KeyframeCap(
    val enabled: Boolean = true,
    private val capBytes: Int = CAP_BYTES,
    private val minChange: Double = MIN_CHANGE,
) {
    /** A bitrate-factor update to apply to the codec. */
    class Change(
        val factor: Double,
        val keyframeBytes: Int,
        val overCap: Boolean,
        val capBytes: Int,
        val ramp: Boolean = false,
    )

    private var wanted = 1.0
    private var calm = 0
    private var ramping = false
    private var rampGoal = 1.0

    /** Last bitrate multiplier applied to the codec (1.0 when unconstrained). */
    @Volatile
    var factor: Double = 1.0
        private set

    /**
     * Evaluates an emitted keyframe of [bytes] (including SPS/PPS per [sentBytes]) and returns
     * the new factor to apply when it changes beyond hysteresis, or null otherwise.
     */
    @Synchronized
    fun onKeyframe(bytes: Int): Change? {
        if (!enabled || bytes <= 0) return null
        val over = bytes > capBytes
        val climbing = ramping && !over
        when {
            over -> {
                wanted = max(FLOOR, wanted * OVERSHOOT_AIM * capBytes / bytes)
                calm = 0
                ramping = false
            }
            climbing -> {
                wanted = min(rampGoal, wanted + RAMP_STEP)
                calm = 0
                if (wanted >= rampGoal) ramping = false
            }
            bytes < capBytes * CALM_RATIO -> {
                if (++calm >= CALM_KEYFRAMES) {
                    wanted = min(1.0, wanted + RECOVER_STEP)
                }
            }
            else -> calm = 0
        }
        val atEdge = (wanted == 1.0 || wanted == FLOOR) && factor != wanted
        if (!atEdge && abs(wanted - factor) < minChange) return null
        factor = wanted
        return Change(factor, bytes, over, capBytes, ramp = climbing)
    }

    /**
     * Drops the requested bitrate factor to [RAMP_START] on stream start, reconnect, or transition
     * and ramps back up by [RAMP_STEP] per under-cap keyframe to the prior factor.
     */
    @Synchronized
    fun startRamp(): Change? {
        if (!enabled) return null
        // A second restart mid-ramp keeps the pre-ramp goal rather than locking in the lowered value.
        if (!ramping) rampGoal = max(wanted, RAMP_START)
        wanted = min(wanted, RAMP_START)
        calm = 0
        ramping = wanted < rampGoal
        if (wanted == factor) return null
        factor = wanted
        return Change(factor, 0, overCap = false, capBytes = capBytes, ramp = true)
    }

    /** Returns [baseBps] scaled by [factor], or [baseBps] unchanged when at 1.0. */
    fun effective(baseBps: Int): Int = if (factor == 1.0) baseBps else max(1, (baseBps * factor).roundToInt())

    fun text(): String = String.format(Locale.US, "idrcap=%.2f", factor)

    companion object {
        const val CAP_BYTES = 50_000
        const val FLOOR = 0.4
        const val OVERSHOOT_AIM = 0.9
        const val CALM_RATIO = 0.75
        const val CALM_KEYFRAMES = 3
        const val RECOVER_STEP = 0.05
        const val RAMP_START = 0.4
        const val RAMP_STEP = 0.2
        const val MIN_CHANGE = 0.03

        private const val NAL_SPS = 7
        private const val NAL_PPS = 8

        /** Formats a diagnostic log line describing [change] applied at [bps]. */
        fun changeLine(change: Change, bps: Int): String {
            val cause = when {
                change.overCap -> "IDR of ${change.keyframeBytes} B over ${change.capBytes} B cap"
                change.ramp && change.keyframeBytes > 0 -> "IDR of ${change.keyframeBytes} B, ramp climbing"
                change.ramp -> "stream transition, ramping from small keyframes"
                else -> "IDR of ${change.keyframeBytes} B, calm recovery"
            }
            return String.format(Locale.US, "keyframe cap: %s -> %d kbps (idrcap=%.2f)", cause, bps / 1000, change.factor)
        }

        /**
         * Byte size sent to the dash for encoder output [idr]. Adds [parameterSetBytes] only when
         * the encoder did not already prepend SPS/PPS NAL units inside [idr].
         */
        fun sentBytes(idr: ByteArray, parameterSetBytes: Int): Int =
            if (firstNalType(idr).let { it == NAL_SPS || it == NAL_PPS }) {
                idr.size
            } else {
                idr.size + parameterSetBytes.coerceAtLeast(0)
            }

        private fun firstNalType(annexB: ByteArray): Int {
            var i = 0
            while (i < annexB.size && annexB[i].toInt() == 0) i++
            val startCode = i >= 2 && i + 1 < annexB.size && annexB[i].toInt() == 1
            return if (startCode) annexB[i + 1].toInt() and 0x1F else -1
        }
    }
}
