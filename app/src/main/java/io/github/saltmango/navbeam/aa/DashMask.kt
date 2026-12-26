package io.github.saltmango.navbeam.aa

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How Android Auto's picture is fitted into the dash's dome.
 */
enum class AaFitMode(val label: String) {
    WHOLE_VISIBLE("Whole visible"),
    CROP("Crop"),
}

/**
 * Parameters for fitting Android Auto's 800×480 frame onto the dash's 526×300 dome.
 * [cropX] and [cropY] are the top-left pixel in the content rectangle; null centers the crop.
 */
data class AaFitParams(
    val fit: AaFitMode,
    val cropPercent: Int,
    val cropX: Int?,
    val cropY: Int?,
    val moveX: Int,
    val moveY: Int,
    val cover: DashFrameFit.Cover = DashFrameFit.Cover.NONE,
)

/**
 * Measured defaults and valid bounds for Android Auto framing and display density.
 */
object AaFitDefaults {
    // 160 DPI keeps 800×480 wide enough (800×400 dp with bottom rail) that Google Maps stays out
    // of Limited mode and exposes search, map buttons, and keyboard input. Higher DPIs shrink the
    // available dp area (e.g., 180 DPI gives 631×427 dp) and trigger compact/Limited Maps UI.
    const val DEFAULT_DENSITY = 160
    val DENSITIES = listOf(160, 180, 200, 220)

    val CROP_RANGE = 20..100
    val MOVE_RANGE = -150..150

    const val STEP_FINE = 1
    const val STEP_COARSE = 10

    /** Measured default fit for navigation apps (Waze, Google Maps). */
    val DEFAULT_NAV_FIT = AaFitParams(
        fit = AaFitMode.CROP,
        cropPercent = 74,
        cropX = 90,
        cropY = 62,
        moveX = 0,
        moveY = 0,
    )

    /** Measured default fit for the app menu and other apps. */
    val DEFAULT_APPS_FIT = AaFitParams(
        fit = AaFitMode.WHOLE_VISIBLE,
        cropPercent = 64,
        cropX = -34,
        cropY = 54,
        moveX = 0,
        moveY = 0,
    )

    /** [value] when it is one of [DENSITIES]; anything else falls back to [DEFAULT_DENSITY]. */
    fun allowedDensity(value: Int): Int = if (value in DENSITIES) value else DEFAULT_DENSITY

    /** Clamps all fields of [params] into valid bounds for [content]. */
    fun sanitize(params: AaFitParams, content: RectPx): AaFitParams {
        val percent = params.cropPercent.coerceIn(CROP_RANGE)
        val (rangeX, rangeY) = DashFrameFit.cropRange(content, percent)
        return params.copy(
            cropPercent = percent,
            cropX = params.cropX?.coerceIn(rangeX),
            cropY = params.cropY?.coerceIn(rangeY),
            moveX = params.moveX.coerceIn(MOVE_RANGE),
            moveY = params.moveY.coerceIn(MOVE_RANGE),
            cover = params.cover.clamped(),
        )
    }
}

/**
 * Physical K1G dash video frame (526×300) and round glass dome geometry.
 */
object DashGlass {
    const val FRAME_W = 526
    const val FRAME_H = 300
    const val CENTER_X = 263
    const val CENTER_Y = 263
    const val RADIUS = 263
    const val USABLE_BOTTOM = FRAME_H

    val DOME_BOX = RectPx(0, 0, FRAME_W, USABLE_BOTTOM)

    fun isVisible(x: Double, y: Double): Boolean {
        val dx = x - CENTER_X
        val dy = y - CENTER_Y
        return y >= 0.0 && y <= USABLE_BOTTOM && x >= 0.0 && x <= FRAME_W &&
            dx * dx + dy * dy <= RADIUS.toDouble() * RADIUS
    }

    fun visibleWidthAt(y: Int): Int {
        if (y < 0 || y >= USABLE_BOTTOM) return 0
        val dy = (y - CENTER_Y).toDouble()
        return (2 * sqrt(RADIUS.toDouble() * RADIUS - dy * dy)).roundToInt().coerceAtMost(FRAME_W)
    }

    fun visibleFraction(rect: RectPx): Double {
        if (rect.w <= 0 || rect.h <= 0) return 0.0
        var visible = 0L
        for (py in rect.y until rect.bottom) {
            for (px in rect.x until rect.right) {
                if (isVisible(px + 0.5, py + 0.5)) visible++
            }
        }
        return visible.toDouble() / (rect.w.toLong() * rect.h)
    }
}

/**
 * Frame fit math mapping Android Auto's content rectangle to the dash's 526×300 frame.
 */
object DashFrameFit {
    data class Cover(val top: Int = 0, val bottom: Int = 0, val left: Int = 0, val right: Int = 0) {
        val none: Boolean get() = this == NONE

        fun clamped(): Cover = Cover(
            top = top.coerceIn(0, MAX_COVER_Y),
            bottom = bottom.coerceIn(0, MAX_COVER_Y),
            left = left.coerceIn(0, MAX_COVER_X),
            right = right.coerceIn(0, MAX_COVER_X),
        )

        companion object {
            val NONE = Cover()
        }
    }

    const val MAX_COVER_X = 200
    const val MAX_COVER_Y = 120
    const val MIN_SIDE = 16
    const val MAX_DISTORTION = 0.02

    data class Mapping(
        val source: RectPx,
        val dest: RectPx,
        val pastEdge: Boolean = false,
        val cover: Cover = Cover.NONE,
    ) {
        val scale: Double get() = if (source.w > 0) dest.w.toDouble() / source.w else 0.0
    }

    enum class Problem {
        SOURCE_OUTSIDE_FRAME,
        DEST_OUTSIDE_FRAME,
        TOO_SMALL,
        DISTORTED,
        NOT_VISIBLE,
    }

    fun wholeVisible(
        content: RectPx,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): Mapping {
        val aspect = content.w.toDouble() / content.h
        val r2 = DashGlass.RADIUS.toDouble() * DashGlass.RADIUS
        val below = (areaH - DashGlass.CENTER_Y).toDouble()
        var w = areaW
        while (w > 2) {
            val half = w / 2.0
            val above = w / aspect - below
            val fits = w / aspect <= areaH
            if (fits && half * half + below * below <= r2 && half * half + above * above <= r2) break
            w -= 2
        }
        val h = (w / aspect).roundToInt().coerceAtLeast(1)
        return Mapping(content, RectPx(DashGlass.CENTER_X - w / 2, areaH - h, w, h))
    }

    fun cropSize(
        content: RectPx,
        scalePercent: Int,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): Pair<Int, Int> {
        val scale = scalePercent.coerceIn(1, 100) / 100.0
        var w = (areaW / scale).roundToInt()
        var h = (areaH / scale).roundToInt()
        if (w > content.w || h > content.h) {
            val largest = min(content.w.toDouble() / areaW, content.h.toDouble() / areaH)
            w = (areaW * largest).roundToInt().coerceAtMost(content.w)
            h = (areaH * largest).roundToInt().coerceAtMost(content.h)
        }
        return w to h
    }

    fun cropRange(
        content: RectPx,
        scalePercent: Int,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): Pair<IntRange, IntRange> {
        val (w, h) = cropSize(content, scalePercent, areaW, areaH)
        return -(w - 1)..(content.w - 1) to -(h - 1)..(content.h - 1)
    }

    fun cropAt(
        content: RectPx,
        scalePercent: Int,
        x: Int?,
        y: Int?,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): Mapping {
        val (w, h) = cropSize(content, scalePercent, areaW, areaH)
        val (rangeX, rangeY) = cropRange(content, scalePercent, areaW, areaH)
        val left = content.x + (x ?: ((content.w - w) / 2)).coerceIn(rangeX)
        val top = content.y + (y ?: ((content.h - h) / 2)).coerceIn(rangeY)
        val pastEdge = left < content.x || top < content.y || left + w > content.right || top + h > content.bottom
        return Mapping(RectPx(left, top, w, h), RectPx(0, 0, areaW, areaH), pastEdge)
    }

    fun moved(
        mapping: Mapping,
        dx: Int,
        dy: Int,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): Mapping {
        val d = mapping.dest
        val x = (d.x + dx).coerceIn(0, (areaW - d.w).coerceAtLeast(0))
        val y = (d.y + dy).coerceIn(0, (areaH - d.h).coerceAtLeast(0))
        return mapping.copy(dest = d.copy(x = x, y = y))
    }

    fun mappingOf(
        params: AaFitParams,
        content: RectPx,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): Mapping {
        val fitted = when (params.fit) {
            AaFitMode.WHOLE_VISIBLE -> wholeVisible(content, areaW, areaH)
            AaFitMode.CROP -> cropAt(content, params.cropPercent, params.cropX, params.cropY, areaW, areaH)
        }
        return moved(fitted, params.moveX, params.moveY, areaW, areaH).copy(cover = params.cover)
    }

    fun problems(
        mapping: Mapping,
        frameW: Int,
        frameH: Int,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): List<Problem> = buildList {
        val s = mapping.source
        val d = mapping.dest
        val sourceOk = if (mapping.pastEdge) s.touches(frameW, frameH) else s.isInside(frameW, frameH)
        if (!sourceOk) add(Problem.SOURCE_OUTSIDE_FRAME)
        if (!d.isInside(areaW, areaH)) add(Problem.DEST_OUTSIDE_FRAME)
        val tooSmall = minOf(s.w, s.h, d.w, d.h) < MIN_SIDE
        if (tooSmall) add(Problem.TOO_SMALL)
        if (!tooSmall && distortion(s, d) > MAX_DISTORTION) add(Problem.DISTORTED)
        if (DashGlass.visibleFraction(d) <= 0.0) add(Problem.NOT_VISIBLE)
    }

    private fun distortion(s: RectPx, d: RectPx): Double {
        val sourceAspect = s.w.toDouble() / s.h
        return abs(d.w.toDouble() / d.h - sourceAspect) / sourceAspect
    }

    private fun RectPx.touches(frameW: Int, frameH: Int): Boolean =
        w > 0 && h > 0 && x < frameW && y < frameH && right > 0 && bottom > 0

    private fun RectPx.isInside(frameW: Int, frameH: Int): Boolean =
        x >= 0 && y >= 0 && w > 0 && h > 0 && right <= frameW && bottom <= frameH
}

object DashMask {
    data class Ring(val cx: Float, val cy: Float, val r: Float) {
        fun contains(x: Float, y: Float): Boolean = (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r
    }

    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom

        fun meet(other: Box): Box =
            Box(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom))
    }

    const val BUBBLE_X = 79f
    const val BUBBLE_Y = 228f
    const val BUBBLE_R = 68f
    const val RING_WIDTH = 5f

    data class Mask(
        val picture: Box,
        val frame: Box,
        val content: Box,
        val glass: Ring,
        val bubble: Ring,
        val covers: List<Box> = emptyList(),
    ) {
        val shownBox: Box get() = picture.meet(frame).meet(content)

        fun visible(x: Float, y: Float): Boolean = shownBox.contains(x, y) && glass.contains(x, y)

        fun underBubble(x: Float, y: Float): Boolean = visible(x, y) && bubble.contains(x, y)
    }

    fun of(
        mapping: DashFrameFit.Mapping,
        sourceW: Int,
        sourceH: Int,
        canvasW: Int,
        canvasH: Int,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): Mask? {
        val view = previewViewport(sourceW, sourceH, canvasW, canvasH)
        if (view.w <= 0 || view.h <= 0 || mapping.dest.w <= 0 || mapping.dest.h <= 0) return null
        val kx = view.w.toFloat() / sourceW
        val ky = view.h.toFloat() / sourceH
        val sx = mapping.source.w.toFloat() / mapping.dest.w
        val sy = mapping.source.h.toFloat() / mapping.dest.h
        fun x(dashX: Float) = view.x + (mapping.source.x + (dashX - mapping.dest.x) * sx) * kx
        fun y(dashY: Float) = view.y + (mapping.source.y + (dashY - mapping.dest.y) * sy) * ky
        val perDashPixel = sx * kx
        val picture = Box(view.x.toFloat(), view.y.toFloat(), view.right.toFloat(), view.bottom.toFloat())
        val c = mapping.cover
        val frameW = areaW.toFloat()
        val frameH = areaH.toFloat()
        val covers = buildList {
            if (c.top > 0) add(Box(x(0f), y(0f), x(frameW), y(c.top.toFloat())))
            if (c.bottom > 0) add(Box(x(0f), y(frameH - c.bottom), x(frameW), y(frameH)))
            if (c.left > 0) add(Box(x(0f), y(0f), x(c.left.toFloat()), y(frameH)))
            if (c.right > 0) add(Box(x(frameW - c.right), y(0f), x(frameW), y(frameH)))
        }.map { it.meet(picture) }.filter { it.right > it.left && it.bottom > it.top }
        return Mask(
            picture = picture,
            frame = Box(x(0f), y(0f), x(frameW), y(frameH)),
            content = Box(
                x(mapping.dest.x.toFloat()),
                y(mapping.dest.y.toFloat()),
                x(mapping.dest.right.toFloat()),
                y(mapping.dest.bottom.toFloat()),
            ),
            glass = Ring(x(DashGlass.CENTER_X.toFloat()), y(DashGlass.CENTER_Y.toFloat()), DashGlass.RADIUS * perDashPixel),
            bubble = Ring(x(BUBBLE_X), y(BUBBLE_Y), BUBBLE_R * perDashPixel),
            covers = covers,
        )
    }
}
