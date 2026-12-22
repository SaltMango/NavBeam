package io.github.saltmango.navbeam.dash.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathDashPathEffect
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.DashMapFrame
import io.github.saltmango.navbeam.core.map.DashMapStyle
import io.github.saltmango.navbeam.core.map.RouteWidthScale
import io.github.saltmango.navbeam.core.map.dashCircleGeometry
import io.github.saltmango.navbeam.core.map.hudHalfWidth
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import kotlin.math.abs

/**
 * Draws the navigation frame for the dash display.
 *
 * Layers: map tiles -> road route polyline -> destination pin -> rider marker
 * -> turn/GPS pills -> ETA pill -> circular bezel mask. Supports Day/Night contrast,
 * optional 3D heading-up perspective, and round TFT bezel insets with reused Paint/Path objects.
 */
internal class MapRenderer(private val tiles: TileProvider, private val attribution: String?) {

    private val bgDayColor = Color.rgb(229, 227, 223)
    private val bgNightColor = 0xFF0E1117.toInt()
    private val routeBlue = Color.rgb(66, 133, 244)
    private val googleRed = Color.rgb(234, 67, 53)

    private val dayTilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.2f) })
    }
    // Invert luminance while preserving hue so light basemap ground becomes low-glare dark slate
    // without distorting green/amber/red live traffic colors.
    private val nightTilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        val s = 0.88f
        val off = 238f
        val rw = 0.299f * 2f * s
        val gw = 0.587f * 2f * s
        val bw = 0.114f * 2f * s
        colorFilter = ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    s - rw, -gw, -bw, 0f, off,
                    -rw, s - gw, -bw, 0f, off,
                    -rw, -gw, s - bw, 0f, off,
                    0f, 0f, 0f, 1f, 0f,
                ),
            ),
        )
    }

    private val routeCasing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        alpha = 150
        strokeWidth = 14f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = routeBlue
        style = Paint.Style.STROKE
        alpha = 185
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val routeArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(232, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private var cachedArrowStrokeWidth = -1f
    private var cachedArrowAdvance = 0f
    private val cachedArrowPath = Path()
    private var cachedArrowPhaseStep = -1
    private var cachedArrowEffect: PathDashPathEffect? = null
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val standbyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 20f
        isFakeBoldText = true
    }

    private val etaBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(232, 20, 22, 26) }
    private val etaBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(56, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val etaBigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(126, 217, 87)
        textSize = 19f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val etaSmallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(196, 201, 208)
        textSize = 12f
        textAlign = Paint.Align.CENTER
    }
    private val turnBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEB10151C.toInt() }
    private val turnBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x8038BDF8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.75f
    }
    private val turnTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val gpsPillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val callOverlayBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC0B0D0E.toInt() }
    private val callOverlayTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val callOverlaySub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFCFCFCF.toInt()
        textSize = 10f
        textAlign = Paint.Align.CENTER
    }
    private val callOverlayAccent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF2A93B.toInt()
        textSize = 10f
        textAlign = Paint.Align.CENTER
    }
    private val attributionStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 12, 14, 18)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        textSize = 10f
        textAlign = Paint.Align.CENTER
    }
    private val attributionTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 240, 242, 246)
        textSize = 10f
        textAlign = Paint.Align.CENTER
    }
    private val maskPaint = Paint().apply {
        color = Color.BLACK
        isAntiAlias = false
    }

    private val routePath = Path()
    private val riderPath = Path()
    private val maskPath = Path()
    private var maskSize = 0L
    private val tmpRect = RectF()
    private val pillRect = RectF()
    private val tileSrc = Rect()
    private val childDst = RectF()
    private val textBounds = Rect()
    private val tiltMatrix = Matrix()
    private val tiltSrc = FloatArray(8)
    private val tiltDst = FloatArray(8)

    // Pre-computed normalized [0..1] Web Mercator route coordinates eliminate per-frame trig.
    private var cachedRouteRef: List<GeoPoint>? = null
    private var cachedRouteSize = -1
    private var cachedNormX = DoubleArray(0)
    private var cachedNormY = DoubleArray(0)

    private fun ensureRouteNorm(route: List<GeoPoint>) {
        if (route === cachedRouteRef && route.size == cachedRouteSize) return
        val n = route.size
        val nx = if (cachedNormX.size >= n) cachedNormX else DoubleArray(n)
        val ny = if (cachedNormY.size >= n) cachedNormY else DoubleArray(n)
        for (i in 0 until n) {
            val pt = route[i]
            nx[i] = Mercator.lngToTileX(pt.lng, 0)
            ny[i] = Mercator.latToTileY(pt.lat, 0)
        }
        cachedNormX = nx
        cachedNormY = ny
        cachedRouteRef = route
        cachedRouteSize = n
    }

    fun draw(canvas: Canvas, f: DashMapFrame) {
        val w = canvas.width
        val h = canvas.height
        val isNight = f.mapStyle == DashMapStyle.Night
        val isCircle = f.displayShape == DisplayShape.CIRCLE
        val tilePaint = if (isNight) nightTilePaint else dayTilePaint

        canvas.drawColor(if (isNight) bgNightColor else bgDayColor)

        val rotate = f.headingUp
        val tilt = rotate && f.tilt3d
        val pivotY = if (rotate) (if (tilt) h * 0.68f else h * 0.60f) else h / 2f

        val ts = Mercator.TILE_SIZE
        val cx = Mercator.lngToTileX(f.centerLng, f.zoom) * ts + f.panX
        val cy = Mercator.latToTileY(f.centerLat, f.zoom) * ts + f.panY
        val left = cx - w / 2.0
        val top = cy - pivotY

        fun sx(lng: Double) = (Mercator.lngToTileX(lng, f.zoom) * ts - left).toFloat()
        fun sy(lat: Double) = (Mercator.latToTileY(lat, f.zoom) * ts - top).toFloat()

        if (rotate) {
            canvas.save()
            if (tilt) {
                val inset = w * 0.18f
                tiltSrc[0] = 0f; tiltSrc[1] = 0f
                tiltSrc[2] = w.toFloat(); tiltSrc[3] = 0f
                tiltSrc[4] = w.toFloat(); tiltSrc[5] = h.toFloat()
                tiltSrc[6] = 0f; tiltSrc[7] = h.toFloat()
                tiltDst[0] = inset; tiltDst[1] = 0f
                tiltDst[2] = w - inset; tiltDst[3] = 0f
                tiltDst[4] = w.toFloat(); tiltDst[5] = h.toFloat()
                tiltDst[6] = 0f; tiltDst[7] = h.toFloat()
                tiltMatrix.setPolyToPoly(tiltSrc, 0, tiltDst, 0, 4)
                canvas.concat(tiltMatrix)
            }
            canvas.rotate(-f.heading, w / 2f, pivotY)
        }

        val pad = if (rotate) (maxOf(w, h) * 0.45).toInt() else 0
        val txMin = Math.floorDiv((left - pad).toInt(), ts)
        val tyMin = Math.floorDiv((top - pad).toInt(), ts)
        val txMax = Math.floorDiv((left + w + pad).toInt(), ts)
        val tyMax = Math.floorDiv((top + h + pad).toInt(), ts)
        for (tx in txMin..txMax) for (ty in tyMin..tyMax) {
            val dstL = (tx * ts - left).toFloat()
            val dstT = (ty * ts - top).toFloat()
            tmpRect.set(dstL, dstT, dstL + ts, dstT + ts)
            drawTileBestEffort(canvas, f.zoom, tx, ty, tmpRect, tilePaint)
        }

        if (f.route.size >= 2) {
            ensureRouteNorm(f.route)
            val mapZoom = (f.zoom - 1).coerceAtLeast(0).toFloat()
            routeCasing.color = if (isNight) 0xFF0A0D12.toInt() else Color.WHITE
            routeCasing.alpha = if (isNight) 220 else 150
            routePaint.color = f.routeColor ?: routeBlue
            routePaint.alpha = if (isNight) 230 else 185
            routePaint.strokeWidth = RouteWidthScale.scaledWidth(f.routeWidth, mapZoom)
            routeCasing.strokeWidth = RouteWidthScale.scaledCasingWidth(
                f.routeWidth,
                mapZoom,
                baseCasingDelta = 6f,
            )

            val worldScale = (1 shl f.zoom).toDouble()
            val pxScale = worldScale * ts
            val visMinX = txMin.toDouble() / worldScale
            val visMaxX = (txMax + 1).toDouble() / worldScale
            val visMinY = tyMin.toDouble() / worldScale
            val visMaxY = (tyMax + 1).toDouble() / worldScale
            val cull = visMinX >= 0.0 && visMaxX <= 1.0

            val nx = cachedNormX
            val ny = cachedNormY
            val n = f.route.size
            routePath.reset()
            var hasSegment = false
            var needMove = true
            var lastX = Float.NaN
            var lastY = Float.NaN
            var prevX = nx[0]
            var prevY = ny[0]
            for (i in 1 until n) {
                val curX = nx[i]
                val curY = ny[i]
                val trivialReject = cull && (
                    (prevX < visMinX && curX < visMinX) ||
                    (prevX > visMaxX && curX > visMaxX) ||
                    (prevY < visMinY && curY < visMinY) ||
                    (prevY > visMaxY && curY > visMaxY)
                )
                if (trivialReject) {
                    needMove = true
                } else {
                    if (needMove) {
                        val px0 = (prevX * pxScale - left).toFloat()
                        val py0 = (prevY * pxScale - top).toFloat()
                        routePath.moveTo(px0, py0)
                        lastX = px0
                        lastY = py0
                        needMove = false
                    }
                    val px1 = (curX * pxScale - left).toFloat()
                    val py1 = (curY * pxScale - top).toFloat()
                    val isLast = i == n - 1
                    if (isLast || abs(px1 - lastX) >= 1.5f || abs(py1 - lastY) >= 1.5f) {
                        routePath.lineTo(px1, py1)
                        lastX = px1
                        lastY = py1
                        hasSegment = true
                    }
                }
                prevX = curX
                prevY = curY
            }
            if (hasSegment) {
                canvas.drawPath(routePath, routeCasing)
                canvas.drawPath(routePath, routePaint)
                if (f.routeAnimated) {
                    val arrowEffect = ensureRouteArrowEffect(routePaint.strokeWidth, f.routeAnimPhase)
                    routeArrowPaint.pathEffect = arrowEffect
                    canvas.drawPath(routePath, routeArrowPaint)
                }
            }
        }

        if (f.destLat != null && f.destLng != null) {
            val dx = sx(f.destLng)
            val dy = sy(f.destLat)
            dotPaint.color = Color.WHITE; canvas.drawCircle(dx, dy, 12f, dotPaint)
            dotPaint.color = googleRed; canvas.drawCircle(dx, dy, 9f, dotPaint)
            dotPaint.color = Color.WHITE; canvas.drawCircle(dx, dy, 3.5f, dotPaint)
        }

        if (f.riderLat != null && f.riderLng != null) {
            val rx = sx(f.riderLng)
            val ry = sy(f.riderLat)
            val markerColor = when {
                f.gpsLost -> Color.rgb(150, 154, 160)
                f.gpsWeak -> Color.rgb(251, 188, 5)
                else -> routeBlue
            }
            val haloColor = Color.argb(60, Color.red(markerColor), Color.green(markerColor), Color.blue(markerColor))
            dotPaint.color = haloColor; canvas.drawCircle(rx, ry, 17f, dotPaint)
            if (rotate) {
                riderPath.reset()
                riderPath.moveTo(rx, ry - 11f)
                riderPath.lineTo(rx - 7f, ry + 7f)
                riderPath.lineTo(rx + 7f, ry + 7f)
                riderPath.close()
                canvas.save(); canvas.rotate(f.heading, rx, ry)
                dotPaint.color = Color.WHITE; canvas.drawCircle(rx, ry, 9f, dotPaint)
                dotPaint.color = markerColor; canvas.drawPath(riderPath, dotPaint)
                canvas.restore()
            } else {
                dotPaint.color = Color.WHITE; canvas.drawCircle(rx, ry, 8f, dotPaint)
                dotPaint.color = markerColor; canvas.drawCircle(rx, ry, 5.5f, dotPaint)
            }
        }

        if (rotate) canvas.restore()

        val circleGeom = if (isCircle) dashCircleGeometry(w, h) else null
        var topCursor = circleGeom?.topInset ?: 10f
        var bottomCursor = h - (circleGeom?.bottomInset ?: 10f)

        f.maneuverText?.takeIf { it.isNotBlank() }?.let { rawTurn ->
            val padH = 14f
            val padV = 7f
            val fm = turnTextPaint.fontMetrics
            val textH = fm.descent - fm.ascent
            val pillTop = topCursor
            val pillBottom = pillTop + padV * 2 + textH
            val maxHalf = hudHalfWidth(w, h, pillTop, pillBottom, isCircle)
            if (maxHalf > 16f) {
                val maxTextW = (maxHalf - padH) * 2f
                val count = turnTextPaint.breakText(rawTurn, true, maxTextW, null)
                val label = if (count < rawTurn.length) {
                    rawTurn.take((count - 1).coerceAtLeast(0)) + "…"
                } else {
                    rawTurn
                }
                val half = (turnTextPaint.measureText(label) / 2f + padH).coerceAtMost(maxHalf)
                val cxp = w / 2f
                pillRect.set(cxp - half, pillTop, cxp + half, pillBottom)
                val r = (pillBottom - pillTop) / 2f
                canvas.drawRoundRect(pillRect, r, r, turnBgPaint)
                canvas.drawRoundRect(pillRect, r, r, turnBorderPaint)
                canvas.drawText(label, cxp, pillTop + padV - fm.ascent, turnTextPaint)
                topCursor = pillBottom + 6f
            }
        }

        if (f.gpsLost || f.gpsWeak) {
            val label = if (f.gpsLost) "GPS lost" else "GPS weak"
            gpsPillText.color = if (f.gpsLost) googleRed else Color.rgb(251, 188, 5)
            val padH = 14f
            val padV = 6f
            val fm = gpsPillText.fontMetrics
            val textH = fm.descent - fm.ascent
            val pillTop = topCursor
            val pillBottom = pillTop + padV * 2 + textH
            val maxHalf = hudHalfWidth(w, h, pillTop, pillBottom, isCircle)
            if (maxHalf > 14f) {
                val half = (gpsPillText.measureText(label) / 2f + padH).coerceAtMost(maxHalf)
                val cxp = w / 2f
                pillRect.set(cxp - half, pillTop, cxp + half, pillBottom)
                val r = (pillBottom - pillTop) / 2f
                canvas.drawRoundRect(pillRect, r, r, etaBgPaint)
                canvas.drawRoundRect(pillRect, r, r, etaBorderPaint)
                canvas.drawText(label, cxp, pillTop + padV - fm.ascent, gpsPillText)
            }
        }

        attribution?.let { badge ->
            val baseline = bottomCursor - 2f
            canvas.drawText(badge, w / 2f, baseline, attributionStrokePaint)
            canvas.drawText(badge, w / 2f, baseline, attributionTextPaint)
            bottomCursor -= 18f
        }

        f.etaPrimary?.let { rawPrimary ->
            val rawSecondary = f.etaSecondary
            val padH = 16f
            val padV = 7f
            val gap = 1f
            val bigFm = etaBigPaint.fontMetrics
            val smallFm = etaSmallPaint.fontMetrics
            val bigH = bigFm.descent - bigFm.ascent
            val smallH = if (rawSecondary != null) smallFm.descent - smallFm.ascent else 0f
            val pillH = padV * 2 + bigH + (if (rawSecondary != null) gap + smallH else 0f)
            val bottom = bottomCursor
            val pillTop = bottom - pillH
            val maxHalf = hudHalfWidth(w, h, pillTop, bottom, isCircle)
            if (maxHalf > 18f) {
                val maxTextW = (maxHalf - padH) * 2f
                val pCount = etaBigPaint.breakText(rawPrimary, true, maxTextW, null)
                val primary = if (pCount < rawPrimary.length) {
                    rawPrimary.take((pCount - 1).coerceAtLeast(0)) + "…"
                } else {
                    rawPrimary
                }
                val secondary = rawSecondary?.let { sec ->
                    val sCount = etaSmallPaint.breakText(sec, true, maxTextW, null)
                    if (sCount < sec.length) sec.take((sCount - 1).coerceAtLeast(0)) + "…" else sec
                }
                val contentW = maxOf(
                    etaBigPaint.measureText(primary),
                    secondary?.let { etaSmallPaint.measureText(it) } ?: 0f,
                )
                val half = (contentW / 2f + padH).coerceAtMost(maxHalf)
                val cxp = w / 2f
                pillRect.set(cxp - half, pillTop, cxp + half, bottom)
                val r = pillH / 2f
                canvas.drawRoundRect(pillRect, r, r, etaBgPaint)
                canvas.drawRoundRect(pillRect, r, r, etaBorderPaint)
                var baseline = pillTop + padV - bigFm.ascent
                canvas.drawText(primary, cxp, baseline, etaBigPaint)
                if (secondary != null) {
                    baseline += bigFm.descent + gap - smallFm.ascent
                    canvas.drawText(secondary, cxp, baseline, etaSmallPaint)
                }
                bottomCursor = pillTop - 6f
            }
        }

        if (f.riderLat == null && f.destLat == null) {
            val msg = "NAVBEAM · waiting for GPS"
            standbyPaint.color = if (isNight) 0xFFD0D7DE.toInt() else Color.rgb(60, 64, 67)
            standbyPaint.getTextBounds(msg, 0, msg.length, textBounds)
            canvas.drawText(msg, (w - textBounds.width()) / 2f, h / 2f, standbyPaint)
        }

        val fuelLabel = when {
            f.fuelRangeText != null && f.lowFuel -> "LOW · ${f.fuelRangeText}"
            f.fuelRangeText != null -> f.fuelRangeText
            f.lowFuel -> "LOW FUEL"
            else -> null
        }
        if (fuelLabel != null) {
            val pillTop = bottomCursor - 22f
            val pillBottom = bottomCursor
            val cy = (pillTop + pillBottom) / 2f
            val maxHalf = hudHalfWidth(w, h, pillTop, pillBottom, isCircle)
            val textW = callOverlaySub.measureText(fuelLabel)
            val half = minOf(textW / 2f + 10f, maxHalf).coerceAtLeast(24f)
            pillRect.set(w / 2f - half, pillTop, w / 2f + half, pillBottom)
            callOverlayBg.color = if (f.lowFuel) 0xDDD32F2F.toInt() else 0xCC111827.toInt()
            canvas.drawRoundRect(pillRect, 8f, 8f, callOverlayBg)
            callOverlayBg.color = Color.argb(230, 12, 14, 18)
            canvas.drawText(fuelLabel, w / 2f, cy + 4f, callOverlaySub)
            bottomCursor = pillTop - 4f
        }

        f.speedText?.let { speed ->
            val pillTop = bottomCursor - 22f
            val pillBottom = bottomCursor
            val cy = (pillTop + pillBottom) / 2f
            val cx = if (isCircle) w / 2f else 56f
            val maxHalf = hudHalfWidth(w, h, pillTop, pillBottom, isCircle)
            val textW = callOverlaySub.measureText(speed)
            val half = minOf(textW / 2f + 10f, maxHalf).coerceAtLeast(24f)
            pillRect.set(cx - half, pillTop, cx + half, pillBottom)
            callOverlayBg.color = 0xCC111827.toInt()
            canvas.drawRoundRect(pillRect, 8f, 8f, callOverlayBg)
            callOverlayBg.color = Color.argb(230, 12, 14, 18)
            canvas.drawText(speed, cx, cy + 4f, callOverlaySub)
        }

        f.incomingCallCaller?.let { caller ->
            val cxp = w / 2f
            val cyp = h / 2f
            val maxHalf = hudHalfWidth(w, h, cyp - 26f, cyp + 26f, isCircle)
            val half = minOf(h * 0.28f, maxHalf).coerceAtLeast(24f)
            pillRect.set(cxp - half, cyp - 26f, cxp + half, cyp + 26f)
            canvas.drawRoundRect(pillRect, 10f, 10f, callOverlayBg)
            canvas.drawText("Incoming call", cxp, cyp - 11f, callOverlaySub)
            val maxTitleW = (half - 8f) * 2f
            val count = callOverlayTitle.breakText(caller, true, maxTitleW, null)
            val label = if (count < caller.length) caller.take((count - 1).coerceAtLeast(0)) + "…" else caller
            canvas.drawText(label, cxp, cyp + 5f, callOverlayTitle)
            canvas.drawText("UP answer · DOWN reject", cxp, cyp + 19f, callOverlayAccent)
        }

        if (circleGeom != null) {
            val size = (w.toLong() shl 32) or (h.toLong() and 0xffffffffL)
            if (maskSize != size) {
                maskSize = size
                maskPath.reset()
                maskPath.fillType = Path.FillType.INVERSE_WINDING
                maskPath.addCircle(circleGeom.centerX, circleGeom.centerY, circleGeom.radius, Path.Direction.CW)
            }
            canvas.drawPath(maskPath, maskPaint)
        }
    }

    private fun drawTileBestEffort(
        canvas: Canvas,
        z: Int,
        tx: Int,
        ty: Int,
        dst: RectF,
        tilePaint: Paint,
    ) {
        tiles.get(z, tx, ty)?.let { canvas.drawBitmap(it, null, dst, tilePaint); return }

        var up = 1
        while (up <= 4 && z - up >= 0) {
            val anc = tiles.getCached(z - up, tx shr up, ty shr up)
            if (anc != null) {
                val cells = 1 shl up
                val sub = anc.width / cells
                val sxOff = (tx and (cells - 1)) * sub
                val syOff = (ty and (cells - 1)) * sub
                tileSrc.set(sxOff, syOff, sxOff + sub, syOff + sub)
                canvas.drawBitmap(anc, tileSrc, dst, tilePaint)
                return
            }
            up++
        }

        val halfW = (dst.right - dst.left) / 2f
        val halfH = (dst.bottom - dst.top) / 2f
        for (qx in 0..1) for (qy in 0..1) {
            val child = tiles.getCached(z + 1, tx * 2 + qx, ty * 2 + qy) ?: continue
            childDst.set(
                dst.left + qx * halfW, dst.top + qy * halfH,
                dst.left + qx * halfW + halfW, dst.top + qy * halfH + halfH,
            )
            canvas.drawBitmap(child, null, childDst, tilePaint)
        }
    }

    private fun ensureRouteArrowEffect(strokeWidth: Float, normPhase: Float): PathDashPathEffect {
        if (strokeWidth != cachedArrowStrokeWidth || cachedArrowAdvance <= 0f) {
            cachedArrowStrokeWidth = strokeWidth
            cachedArrowAdvance = (strokeWidth * 2.4f).coerceAtLeast(18f)
            cachedArrowPhaseStep = -1
            val wing = (strokeWidth * 0.42f).coerceIn(3.5f, 9f)
            val tip = wing * 0.65f
            val thick = (strokeWidth * 0.24f).coerceIn(2f, 4.8f)
            cachedArrowPath.reset()
            cachedArrowPath.moveTo(tip, 0f)
            cachedArrowPath.lineTo(-wing, wing)
            cachedArrowPath.lineTo(-wing - thick, wing)
            cachedArrowPath.lineTo(tip - thick, 0f)
            cachedArrowPath.lineTo(-wing - thick, -wing)
            cachedArrowPath.lineTo(-wing, -wing)
            cachedArrowPath.close()
        }
        val clampedPhase = normPhase.coerceIn(0f, 1f)
        val step = (clampedPhase * 16f).toInt().coerceIn(0, 15)
        if (step != cachedArrowPhaseStep || cachedArrowEffect == null) {
            cachedArrowPhaseStep = step
            val phasePx = ((step / 16f) * cachedArrowAdvance) % cachedArrowAdvance
            cachedArrowEffect = PathDashPathEffect(
                cachedArrowPath,
                cachedArrowAdvance,
                phasePx,
                PathDashPathEffect.Style.ROTATE,
            )
        }
        return cachedArrowEffect!!
    }
}
