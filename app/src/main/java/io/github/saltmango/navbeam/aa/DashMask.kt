package io.github.saltmango.navbeam.aa

import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Exact REau [DashGlass] (526×300 physical K1G dash video frame and glass dome) +
 * [DashFrameFit] + [DashMask] geometry so the phone preview mask matches the actual dash.
 */
object DashGlass {
    const val FRAME_W = 526
    const val FRAME_H = 300
    const val CENTER_X = 263
    const val CENTER_Y = 263
    const val RADIUS = 263
    const val USABLE_BOTTOM = FRAME_H

    fun visibleWidthAt(y: Int): Int {
        if (y < 0 || y >= USABLE_BOTTOM) return 0
        val dy = (y - CENTER_Y).toDouble()
        return (2 * sqrt(RADIUS.toDouble() * RADIUS - dy * dy)).roundToInt().coerceAtMost(FRAME_W)
    }
}

object DashFrameFit {
    data class Mapping(val source: RectPx, val dest: RectPx, val pastEdge: Boolean = false)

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

    fun cropAt(
        content: RectPx,
        scalePercent: Int,
        x: Int?,
        y: Int?,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): Mapping {
        val (w, h) = cropSize(content, scalePercent, areaW, areaH)
        val rangeX = -(w - 1)..content.w - 1
        val rangeY = -(h - 1)..content.h - 1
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
}

object DashMask {
    data class Ring(val cx: Float, val cy: Float, val r: Float)
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun meet(other: Box): Box = Box(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom))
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
    ) {
        val shownBox: Box get() = picture.meet(frame).meet(content)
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
        return Mask(
            picture = Box(view.x.toFloat(), view.y.toFloat(), view.right.toFloat(), view.bottom.toFloat()),
            frame = Box(x(0f), y(0f), x(areaW.toFloat()), y(areaH.toFloat())),
            content = Box(
                x(mapping.dest.x.toFloat()),
                y(mapping.dest.y.toFloat()),
                x(mapping.dest.right.toFloat()),
                y(mapping.dest.bottom.toFloat()),
            ),
            glass = Ring(x(DashGlass.CENTER_X.toFloat()), y(DashGlass.CENTER_Y.toFloat()), DashGlass.RADIUS * perDashPixel),
            bubble = Ring(x(BUBBLE_X), y(BUBBLE_Y), BUBBLE_R * perDashPixel),
        )
    }
}
