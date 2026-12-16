package io.github.saltmango.navbeam.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.MapRouteOption
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.min
import kotlin.math.roundToInt

internal const val ROUTE_DEST_PIN_TIP_Y_FRACTION = 0.94f

internal data class RouteCalloutSpec(
    val routeIndex: Int,
    val lat: Double,
    val lng: Double,
    val durationText: String,
    val deltaText: String?,
    val selected: Boolean,
)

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

internal fun formatCalloutDuration(totalSeconds: Double): String {
    val totalMin = (totalSeconds / 60.0).roundToInt().coerceAtLeast(1)
    return if (totalMin >= 60) {
        val h = totalMin / 60
        val m = totalMin % 60
        if (m == 0) "${h}h" else "${h}h ${m}m"
    } else {
        "${totalMin} min"
    }
}

internal fun formatCalloutDelta(routeSeconds: Double, selectedSeconds: Double): String {
    val diffMin = ((routeSeconds - selectedSeconds) / 60.0).roundToInt()
    return when {
        diffMin > 0 -> "+$diffMin min"
        diffMin < 0 -> "$diffMin min"
        else -> "Same ETA"
    }
}

internal fun buildRouteCallouts(
    routeOptions: List<MapRouteOption>,
    selectedIndex: Int,
): List<RouteCalloutSpec> {
    if (routeOptions.size <= 1) return emptyList()
    val selectedOption = routeOptions.getOrNull(selectedIndex) ?: routeOptions.first()
    val geometries = routeOptions.map { it.geometry }
    val placed = ArrayList<GeoPoint>(routeOptions.size)
    // Pick anchor for the selected route first so its callout sits cleanly on its corridor.
    val order = buildList {
        if (selectedIndex in routeOptions.indices) add(selectedIndex)
        for (i in routeOptions.indices) {
            if (i != selectedIndex) add(i)
        }
    }
    val anchored = HashMap<Int, GeoPoint>(routeOptions.size)
    for (idx in order) {
        val geom = geometries[idx]
        if (geom.size < 2) continue
        val anchor = pickRouteCalloutAnchor(idx, geometries, placed)
        anchored[idx] = anchor
        placed.add(anchor)
    }
    return routeOptions.mapIndexedNotNull { idx, option ->
        val anchor = anchored[idx] ?: return@mapIndexedNotNull null
        val isSelected = idx == selectedIndex
        RouteCalloutSpec(
            routeIndex = idx,
            lat = anchor.lat,
            lng = anchor.lng,
            durationText = formatCalloutDuration(option.totalSeconds),
            deltaText = if (isSelected) null else formatCalloutDelta(option.totalSeconds, selectedOption.totalSeconds),
            selected = isSelected,
        )
    }
}

private fun pickRouteCalloutAnchor(
    routeIndex: Int,
    geometries: List<List<GeoPoint>>,
    placedPoints: List<GeoPoint>,
): GeoPoint {
    val geom = geometries[routeIndex]
    val fallbackFractions = listOf(0.50f, 0.34f, 0.66f)
    val candidateFractions = listOf(0.22f, 0.30f, 0.38f, 0.46f, 0.50f, 0.54f, 0.62f, 0.70f, 0.78f)
    var bestPt: GeoPoint? = null
    var bestScore = Double.NEGATIVE_INFINITY
    var bestRawSeparation = 0.0

    for (frac in candidateFractions) {
        val ptIdx = (geom.lastIndex * frac).roundToInt().coerceIn(0, geom.lastIndex)
        val pt = geom[ptIdx]
        var minOtherDist = Double.MAX_VALUE
        for (otherIdx in geometries.indices) {
            if (otherIdx == routeIndex) continue
            val other = geometries[otherIdx]
            if (other.isEmpty()) continue
            val step = maxOf(1, other.size / 60)
            var i = 0
            while (i < other.size) {
                val d = GeoPoint.distMeters(pt, other[i])
                if (d < minOtherDist) minOtherDist = d
                i += step
            }
            val lastD = GeoPoint.distMeters(pt, other.last())
            if (lastD < minOtherDist) minOtherDist = lastD
        }
        var minPlacedDist = Double.MAX_VALUE
        for (p in placedPoints) {
            val d = GeoPoint.distMeters(pt, p)
            if (d < minPlacedDist) minPlacedDist = d
        }
        val separation = min(minOtherDist, minPlacedDist)
        val score = separation - abs(frac - 0.5f) * 60.0
        if (score > bestScore) {
            bestScore = score
            bestRawSeparation = separation
            bestPt = pt
        }
    }

    if (bestRawSeparation < 25.0) {
        val staggeredFrac = fallbackFractions[routeIndex % fallbackFractions.size]
        val idx = (geom.lastIndex * staggeredFrac).roundToInt().coerceIn(0, geom.lastIndex)
        return geom[idx]
    }
    return bestPt ?: geom[geom.size / 2]
}

internal fun routeCalloutBitmap(
    durationText: String,
    deltaText: String?,
    selected: Boolean,
    accentColor: Int,
    density: Float = 2.5f,
): Bitmap {
    val scale = density.coerceIn(1.5f, 4f)
    val padH = 11f * scale
    val padV = 6f * scale
    val shadowPad = 4f * scale
    val lineGap = 1.5f * scale

    val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (selected) android.graphics.Color.WHITE else android.graphics.Color.rgb(15, 23, 42)
        textSize = 13f * scale
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val secondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(71, 85, 105)
        textSize = 10.5f * scale
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    val primaryW = primaryPaint.measureText(durationText)
    val secondaryW = if (deltaText != null) secondaryPaint.measureText(deltaText) else 0f
    val contentW = maxOf(primaryW, secondaryW)

    val primaryH = primaryPaint.descent() - primaryPaint.ascent()
    val secondaryH = if (deltaText != null) secondaryPaint.descent() - secondaryPaint.ascent() else 0f
    val contentH = primaryH + if (deltaText != null) lineGap + secondaryH else 0f

    val pillW = contentW + padH * 2f
    val pillH = contentH + padV * 2f
    val bmpW = (pillW + shadowPad * 2f).roundToInt().coerceAtLeast(1)
    val bmpH = (pillH + shadowPad * 2f).roundToInt().coerceAtLeast(1)

    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val rect = RectF(shadowPad, shadowPad, shadowPad + pillW, shadowPad + pillH)
    val radius = 10f * scale

    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(46, 15, 23, 42)
    }
    canvas.drawRoundRect(
        RectF(rect.left, rect.top + 1.5f * scale, rect.right, rect.bottom + 1.5f * scale),
        radius,
        radius,
        shadowPaint,
    )

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = if (selected) accentColor else android.graphics.Color.WHITE
    }
    canvas.drawRoundRect(rect, radius, radius, bgPaint)

    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (if (selected) 1.5f else 1f) * scale
        color = if (selected) android.graphics.Color.WHITE else android.graphics.Color.rgb(203, 213, 225)
    }
    canvas.drawRoundRect(rect, radius, radius, borderPaint)

    val centerX = rect.centerX()
    primaryPaint.textAlign = Paint.Align.CENTER
    val primaryBaseline = rect.top + padV - primaryPaint.ascent()
    canvas.drawText(durationText, centerX, primaryBaseline, primaryPaint)

    if (deltaText != null) {
        secondaryPaint.textAlign = Paint.Align.CENTER
        val secondaryBaseline = rect.top + padV + primaryH + lineGap - secondaryPaint.ascent()
        canvas.drawText(deltaText, centerX, secondaryBaseline, secondaryPaint)
    }

    return bmp
}
