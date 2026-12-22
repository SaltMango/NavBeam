package io.github.saltmango.navbeam.aa

/** Decision made at a tick of the compositor's output clock. */
enum class AaTickAction {
    /** A fresh AA frame arrived since the previous output frame: composite and submit it. */
    DRAW,

    /** No new frame arrived, and the idle interval has elapsed: repeat the last image (or black). */
    REPEAT,

    /** No new frame and idle interval has not elapsed yet. */
    WAIT,
}

/**
 * Pure JVM-testable geometry and pacing math for [AaGlCompositor].
 */
object AaCompositorMath {

    /**
     * Source texture window (`u = offsetU + s * scaleU`, `v = offsetV + t * scaleV`) with `s, t`
     * running `0..1` left-to-right, bottom-to-top.
     */
    data class TexWindow(
        val offsetU: Float,
        val offsetV: Float,
        val scaleU: Float,
        val scaleV: Float,
    )

    val WHOLE_PICTURE = TexWindow(0f, 0f, 1f, 1f)

    /**
     * Chooses whether to draw a fresh picture, repeat the last picture on the tick nearest [idleMs],
     * or wait until the next tick.
     */
    fun decide(newImage: Boolean, sinceLastFrameMs: Long, activeMs: Long, idleMs: Long): AaTickAction = when {
        newImage -> AaTickAction.DRAW
        2L * sinceLastFrameMs + activeMs >= 2L * idleMs -> AaTickAction.REPEAT
        else -> AaTickAction.WAIT
    }

    /** Clamps compositor tick intervals so active tick >= 1 ms and idle interval >= active tick. */
    fun normalizedPace(activeMs: Long, idleMs: Long): Pair<Long, Long> {
        val active = activeMs.coerceAtLeast(1L)
        val idle = idleMs.coerceAtLeast(active)
        return active to idle
    }

    /**
     * Computes the next absolute uptime tick, re-anchoring on [nowMs] if the schedule has not
     * started or has fallen at least one interval behind.
     */
    fun nextTickAt(nextTickAtMs: Long, tickSpanMs: Long, nowMs: Long): Long =
        if (nextTickAtMs == 0L || nextTickAtMs + tickSpanMs <= nowMs) {
            nowMs + tickSpanMs
        } else {
            nextTickAtMs + tickSpanMs
        }

    /**
     * Converts [cover] bands (top/bottom/left/right) into OpenGL pixel rectangles (bottom-left origin).
     */
    fun coverRects(
        cover: DashFrameFit.Cover,
        w: Int = DashGlass.FRAME_W,
        h: Int = DashGlass.FRAME_H,
    ): List<RectPx> = buildList {
        if (cover.top > 0) add(RectPx(0, h - cover.top, w, cover.top))
        if (cover.bottom > 0) add(RectPx(0, 0, w, cover.bottom))
        if (cover.left > 0) add(RectPx(0, 0, cover.left, h))
        if (cover.right > 0) add(RectPx(w - cover.right, 0, cover.right, h))
    }

    /** Maps top-down [source] pixel bounds in a [frameW]x[frameH] source buffer into bottom-up GL texture coords. */
    fun texWindow(source: RectPx, frameW: Int, frameH: Int): TexWindow {
        if (frameW <= 0 || frameH <= 0) return WHOLE_PICTURE
        return TexWindow(
            offsetU = source.x.toFloat() / frameW,
            offsetV = (frameH - source.bottom).toFloat() / frameH,
            scaleU = source.w.toFloat() / frameW,
            scaleV = source.h.toFloat() / frameH,
        )
    }

    /** Converts top-down [dest] bounds into bottom-left OpenGL `glViewport` coordinates. */
    fun viewport(dest: RectPx, frameH: Int = DashGlass.FRAME_H): RectPx =
        RectPx(dest.x, frameH - dest.bottom, dest.w, dest.h)

    /** Ensures monotonically increasing frame timestamps for MediaCodec/EGL presentation times. */
    fun stamp(previousStampMs: Long, ptsMs: Double): Long =
        maxOf(previousStampMs + 1L, ptsMs.toLong())

    /** Advances presentation clock by [sinceLastFrameMs] and returns `(nextPtsMs, integerStampMs)`. */
    fun advanceVideoPts(lastStampMs: Long, ptsMs: Double, sinceLastFrameMs: Long): Pair<Double, Long> {
        var pts = if (lastStampMs >= 0L) ptsMs + sinceLastFrameMs.coerceAtLeast(1L).toDouble() else ptsMs
        val stampMs = stamp(lastStampMs, pts)
        if (stampMs > pts) pts = stampMs.toDouble()
        return pts to stampMs
    }
}
