package io.github.saltmango.navbeam.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlin.math.asin
import kotlin.math.roundToInt

internal const val ROUTE_DEST_PIN_TIP_Y_FRACTION = 0.94f

internal sealed interface RouteMarkerKind {
    data object Start : RouteMarkerKind
    data class Stop(val label: String) : RouteMarkerKind
    data object End : RouteMarkerKind
}

internal data class RouteMapMarker(
    val lat: Double,
    val lng: Double,
    val kind: RouteMarkerKind,
)

/**
 * Resolves Google Maps-style start, intermediate stop (`A`, `B`, ...), and end markers.
 *
 * The route origin is represented as [RouteMarkerKind.Start] (blue dot), intermediate stops
 * (`stops[0 until lastIndex]`) are labeled `A`, `B`, ..., and the final destination is always
 * represented as [RouteMarkerKind.End] (red pin).
 */
internal fun buildRouteMapMarkers(
    routePoints: List<GeoPoint>,
    stops: List<SharedLocation>,
    dest: Pair<Double, Double>?,
    showStartMarker: Boolean = true,
): List<RouteMapMarker> = buildList {
    if (showStartMarker && routePoints.size >= 2) {
        val origin = routePoints.first()
        add(RouteMapMarker(lat = origin.lat, lng = origin.lng, kind = RouteMarkerKind.Start))
    }
    if (stops.isNotEmpty()) {
        for (idx in 0 until stops.lastIndex) {
            val stop = stops[idx]
            val label = if (idx < 26) ('A' + idx).toString() else (idx + 1).toString()
            add(RouteMapMarker(lat = stop.lat, lng = stop.lng, kind = RouteMarkerKind.Stop(label)))
        }
        val finalDest = stops.last()
        add(RouteMapMarker(lat = finalDest.lat, lng = finalDest.lng, kind = RouteMarkerKind.End))
    } else if (dest != null) {
        add(RouteMapMarker(lat = dest.first, lng = dest.second, kind = RouteMarkerKind.End))
    }
}

internal fun routeStartDotBitmap(sizePx: Int = 64): Bitmap {
    val s = sizePx.toFloat()
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val googleBlue = android.graphics.Color.rgb(66, 133, 244)

    p.color = android.graphics.Color.argb(56, 66, 133, 244)
    c.drawCircle(s / 2f, s / 2f, s * 0.44f, p)

    p.color = android.graphics.Color.WHITE
    c.drawCircle(s / 2f, s / 2f, s * 0.28f, p)

    p.color = googleBlue
    c.drawCircle(s / 2f, s / 2f, s * 0.20f, p)

    return bmp
}

internal fun routeStopBadgeBitmap(label: String, sizePx: Int = 60): Bitmap {
    val s = sizePx.toFloat()
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val slate = android.graphics.Color.rgb(30, 41, 59)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    fillPaint.color = android.graphics.Color.argb(40, 15, 23, 42)
    canvas.drawCircle(s / 2f, s / 2f, s * 0.44f, fillPaint)

    fillPaint.color = android.graphics.Color.WHITE
    canvas.drawCircle(s / 2f, s / 2f, s * 0.40f, fillPaint)

    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = slate
        strokeWidth = s * 0.08f
    }
    canvas.drawCircle(s / 2f, s / 2f, s * 0.36f, strokePaint)

    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = slate
        textSize = s * 0.38f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val xPos = s / 2f
    val yPos = s / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(label, xPos, yPos, textPaint)

    return bmp
}

internal fun routeDestPinBitmap(widthPx: Int = 72): Bitmap {
    val heightPx = (widthPx * 1.28f).roundToInt()
    val w = widthPx.toFloat()
    val h = heightPx.toFloat()
    val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)

    val cx = w / 2f
    val cy = w * 0.43f
    val tipYOuter = h * ROUTE_DEST_PIN_TIP_Y_FRACTION

    p.color = android.graphics.Color.argb(52, 0, 0, 0)
    c.drawOval(
        RectF(cx - w * 0.16f, tipYOuter - h * 0.03f, cx + w * 0.16f, tipYOuter + h * 0.04f),
        p,
    )

    val rOuter = w * 0.35f
    p.color = android.graphics.Color.WHITE
    c.drawPath(buildTeardropPath(cx, cy, rOuter, tipYOuter), p)

    val border = w * 0.055f
    val rInner = rOuter - border
    val tipYInner = tipYOuter - border * 1.45f
    p.color = android.graphics.Color.rgb(234, 67, 53)
    c.drawPath(buildTeardropPath(cx, cy, rInner, tipYInner), p)

    p.color = android.graphics.Color.rgb(179, 20, 18)
    c.drawCircle(cx, cy, rInner * 0.37f, p)

    return bmp
}

internal fun routeDestPinMapsforgeVerticalOffset(bitmapHeightPx: Int): Int {
    val tipY = bitmapHeightPx * ROUTE_DEST_PIN_TIP_Y_FRACTION
    return (bitmapHeightPx / 2f - tipY).roundToInt()
}

private fun buildTeardropPath(
    cx: Float,
    cy: Float,
    radius: Float,
    tipY: Float,
): Path {
    val dy = (tipY - cy).coerceAtLeast(radius + 1f)
    val alphaDeg = Math.toDegrees(asin((radius / dy).toDouble().coerceIn(-1.0, 1.0))).toFloat()
    val arcRect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
    return Path().apply {
        arcTo(arcRect, 180f - alphaDeg, 180f + 2f * alphaDeg, true)
        lineTo(cx, tipY)
        close()
    }
}
