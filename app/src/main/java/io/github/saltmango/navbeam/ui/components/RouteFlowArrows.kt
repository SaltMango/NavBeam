package io.github.saltmango.navbeam.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

internal const val ROUTE_FLOW_FRAME_COUNT = 16
internal const val ROUTE_FLOW_CYCLE_MS = 960L
internal const val GOOGLE_ROUTE_TILE_WIDTH = 64
internal const val GOOGLE_ROUTE_TILE_HEIGHT = 80
internal const val OSM_PATTERN_TILE_WIDTH = 64
internal const val OSM_PATTERN_TILE_HEIGHT = 32

internal data class RouteTileChevron(
    val startX: Float,
    val startY: Float,
    val tipX: Float,
    val tipY: Float,
    val endX: Float,
    val endY: Float,
)

internal fun osmFlowFrameId(frameIndex: Int): String = "route-flow-$frameIndex"

/**
 * Maps monotonic elapsed milliseconds into `[0, frameCount)` so all route renderers share the
 * same forward flow speed and wrap seamlessly at cycle boundaries.
 */
internal fun routeFlowFrameIndex(
    elapsedMs: Long,
    frameCount: Int = ROUTE_FLOW_FRAME_COUNT,
    cycleMs: Long = ROUTE_FLOW_CYCLE_MS,
): Int {
    if (frameCount <= 1 || cycleMs <= 0L) return 0
    val modMs = ((elapsedMs % cycleMs) + cycleMs) % cycleMs
    return ((modMs * frameCount) / cycleMs).toInt().coerceIn(0, frameCount - 1)
}

internal fun routeFlowPhaseOffset(
    frameIndex: Int,
    frameCount: Int = ROUTE_FLOW_FRAME_COUNT,
): Float {
    if (frameCount <= 1) return 0f
    val normalized = ((frameIndex % frameCount) + frameCount) % frameCount
    return normalized.toFloat() / frameCount.toFloat()
}

internal fun googleRouteChevronChevrons(
    frameIndex: Int,
    frameCount: Int = ROUTE_FLOW_FRAME_COUNT,
    width: Int = GOOGLE_ROUTE_TILE_WIDTH,
    height: Int = GOOGLE_ROUTE_TILE_HEIGHT,
): List<RouteTileChevron> {
    val cx = width * 0.5f
    val wingHalf = width * 0.23f
    val chevronDepth = height * 0.19f
    val yOffset = routeFlowPhaseOffset(frameIndex, frameCount) * height
    return (-1..1).map { tileOffset ->
        val baseY = yOffset + tileOffset * height
        val tipY = baseY + chevronDepth * 0.5f
        val wingY = baseY - chevronDepth * 0.5f
        RouteTileChevron(
            startX = cx - wingHalf,
            startY = wingY,
            tipX = cx,
            tipY = tipY,
            endX = cx + wingHalf,
            endY = wingY,
        )
    }
}

internal fun osmRoutePatternChevrons(
    frameIndex: Int,
    frameCount: Int = ROUTE_FLOW_FRAME_COUNT,
    width: Int = OSM_PATTERN_TILE_WIDTH,
    height: Int = OSM_PATTERN_TILE_HEIGHT,
): List<RouteTileChevron> {
    val cy = height * 0.5f
    val wingHalf = height * 0.25f
    val tipAdvance = width * 0.18f
    val xOffset = routeFlowPhaseOffset(frameIndex, frameCount) * width
    return (-1..1).map { tileOffset ->
        val baseX = xOffset + tileOffset * width
        val tipX = baseX + tipAdvance * 0.5f
        val wingX = baseX - tipAdvance * 0.5f
        RouteTileChevron(
            startX = wingX,
            startY = cy - wingHalf,
            tipX = tipX,
            tipY = cy,
            endX = wingX,
            endY = cy + wingHalf,
        )
    }
}

/**
 * Pre-renders tileable `TextureStyle` chevron frames for Google Maps `Polyline`.
 *
 * Google Maps maps the bitmap's top edge toward the polyline start and bottom edge toward the
 * end, so forward-pointing chevrons point downward (`+y`) and scroll `+y` across frames.
 */
internal fun createGoogleRouteTextureFrames(
    frameCount: Int = ROUTE_FLOW_FRAME_COUNT,
): List<Bitmap> {
    val w = GOOGLE_ROUTE_TILE_WIDTH
    val h = GOOGLE_ROUTE_TILE_HEIGHT

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(65, 15, 23, 42)
        strokeWidth = w * 0.18f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(235, 255, 255, 255)
        strokeWidth = w * 0.115f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val path = Path()

    return List(frameCount) { idx ->
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        for (c in googleRouteChevronChevrons(idx, frameCount, w, h)) {
            path.reset()
            path.moveTo(c.startX, c.startY)
            path.lineTo(c.tipX, c.tipY)
            path.lineTo(c.endX, c.endY)
            canvas.drawPath(path, haloPaint)
            canvas.drawPath(path, chevronPaint)
        }
        bmp
    }
}

/**
 * Pre-renders power-of-two `line-pattern` frames for MapLibre `LineLayer`.
 *
 * MapLibre orients `line-pattern` with `+x` running start-to-end along the line and leaves
 * transparent 2px top/bottom padding to avoid texture wrap bleed at stroke edges.
 */
internal fun createOsmRoutePatternFrames(
    frameCount: Int = ROUTE_FLOW_FRAME_COUNT,
): List<Bitmap> {
    val w = OSM_PATTERN_TILE_WIDTH
    val h = OSM_PATTERN_TILE_HEIGHT

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(65, 15, 23, 42)
        strokeWidth = h * 0.22f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(235, 255, 255, 255)
        strokeWidth = h * 0.14f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val path = Path()

    return List(frameCount) { idx ->
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        for (c in osmRoutePatternChevrons(idx, frameCount, w, h)) {
            path.reset()
            path.moveTo(c.startX, c.startY)
            path.lineTo(c.tipX, c.tipY)
            path.lineTo(c.endX, c.endY)
            canvas.drawPath(path, haloPaint)
            canvas.drawPath(path, chevronPaint)
        }
        bmp
    }
}
