package io.github.saltmango.navbeam.maps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.DashMapStyle
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.dash.render.Mercator
import io.github.saltmango.navbeam.dash.render.TileCache
import io.github.saltmango.navbeam.nav.routing.PolylineCodec
import io.github.saltmango.navbeam.system.osm.MapContent
import io.github.saltmango.navbeam.system.osm.NativeMapSession
import io.github.saltmango.navbeam.system.osm.OsmStyles
import io.github.saltmango.navbeam.system.osm.VectorFrame
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Renders a 1080×1350 (4:5) athletic/cycling-style journey map poster PNG strictly from local
 * resources: offline OSM `.pmtiles` (when active), cached raster tiles in `filesDir`, or a
 * clean topographic vector grid fallback when no tiles cover the route.
 */
class JourneyMapImageRenderer(
    private val context: Context,
    private val cachedTilesDir: File = File(context.applicationContext.filesDir, TileCache.CACHE_DIR_NAME),
    private val osmArchivesProvider: () -> List<File> = { emptyList() },
) {
    private val appContext = context.applicationContext

    fun renderToFile(
        map: JourneyMap,
        targetFile: File,
        units: String,
    ): Boolean {
        val points = PolylineCodec.decode(map.trackPolyline)
        if (points.size < 2) return false
        val samples = JourneySamplesCodec.decode(map.samplesJson)
        val bitmap = Bitmap.createBitmap(IMAGE_WIDTH, IMAGE_HEIGHT, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bitmap)
            drawPoster(canvas, map, points, samples, units)
            writeBitmapAtomically(bitmap, targetFile)
        } catch (e: Exception) {
            AppLog.w(TAG, "Failed rendering journey map image: ${e.message}")
            false
        } finally {
            bitmap.recycle()
        }
    }

    private fun drawPoster(
        canvas: Canvas,
        map: JourneyMap,
        points: List<GeoPoint>,
        samples: List<JourneyPointSample>,
        units: String,
    ) {
        val palette = if (map.style == JourneyMapStyle.DARK) DARK_PALETTE else LIGHT_PALETTE
        canvas.drawColor(palette.bg)

        val viewport = JourneyMapMath.fitViewport(
            points = points,
            widthPx = MAP_WIDTH.toFloat(),
            heightPx = MAP_HEIGHT.toFloat(),
            padLeftPx = 110f,
            padRightPx = 110f,
            padTopPx = 225f,
            padBottomPx = 140f,
            integerScale = false,
            maxZoom = 17,
            minZoom = 4,
        )

        val hasSpeedVariance = hasSpeedGradient(samples)
        val renderedOsm = tryDrawOsmBasemap(canvas, map, points, viewport)

        if (!renderedOsm) {
            val drewCachedTiles = tryDrawCachedTileBasemap(canvas, viewport, map.style)
            if (!drewCachedTiles) {
                drawVectorGridBasemap(canvas, viewport, palette)
            }
            drawRoutePolyline(canvas, viewport, points, samples, map, hasSpeedVariance, palette)
            val startPt = viewport.project(points.first().lat, points.first().lng)
            val endPt = viewport.project(points.last().lat, points.last().lng)
            drawStartEndMarkers(canvas, startPt, endPt, palette)
        }

        drawMapEdgeFades(canvas, palette)
        drawCompassBadge(canvas, MAP_WIDTH - 68f, 188f, palette)
        drawScaleAndLegend(canvas, viewport, units, hasSpeedVariance && !renderedOsm, map.style, palette)
        drawHeaderOverlay(canvas, map, palette)
        drawFooterTelemetryDeck(canvas, map, samples, units, palette)
    }

    /**
     * When offline `.pmtiles` archives are active, renders the route directly through MapLibre
     * so street geometry and start/end markers align to the exact rendered pixel coordinates.
     */
    private fun tryDrawOsmBasemap(
        canvas: Canvas,
        map: JourneyMap,
        points: List<GeoPoint>,
        viewport: JourneyMapMath.MapViewport,
    ): Boolean {
        val archives = runCatching { osmArchivesProvider() }.getOrDefault(emptyList())
        if (archives.isEmpty()) return false
        return runCatching {
            val osmViewport = JourneyMapMath.fitViewport(
                points = points,
                widthPx = MAP_WIDTH.toFloat(),
                heightPx = MAP_HEIGHT.toFloat(),
                padLeftPx = 110f,
                padRightPx = 110f,
                padTopPx = 225f,
                padBottomPx = 140f,
                integerScale = true,
                maxZoom = 17,
                minZoom = 4,
            )
            val styles = OsmStyles(appContext)
            val dashStyle = if (map.style == JourneyMapStyle.DARK) DashMapStyle.Night else DashMapStyle.Day
            val osmTheme = if (map.style == JourneyMapStyle.DARK) OsmMapTheme.DARK_MATTER else OsmMapTheme.POSITRON
            val content = MapContent(
                style = dashStyle,
                archives = archives,
                route = points,
                color = map.routeColorArgb,
                width = 10f,
                theme = osmTheme,
            )
            val frame = VectorFrame(
                content = content,
                lat = osmViewport.centerLat,
                lng = osmViewport.centerLng,
                zoom = osmViewport.zoom,
                bearing = 0f,
                pitch = 0f,
                panX = 0f,
                panY = 0f,
                riderLat = points.first().lat,
                riderLng = points.first().lng,
                destLat = points.last().lat,
                destLng = points.last().lng,
            )
            var rendered = false
            NativeMapSession(MAP_WIDTH, MAP_HEIGHT, styles) {}.use { session ->
                session.requestAndWait(frame, OSM_RENDER_TIMEOUT_MS)
                val mapBitmap = Bitmap.createBitmap(MAP_WIDTH, MAP_HEIGHT, Bitmap.Config.ARGB_8888)
                try {
                    val mapCanvas = Canvas(mapBitmap)
                    mapCanvas.drawColor(osmTheme.landColorArgb)
                    val markers = session.present(mapCanvas)
                    if (markers != null) {
                        canvas.save()
                        canvas.clipRect(0, 0, MAP_WIDTH, MAP_HEIGHT)
                        canvas.drawBitmap(mapBitmap, 0f, 0f, null)
                        val startPos = markers.rider?.let { it[0] to it[1] }
                        val endPos = markers.destination?.let { it[0] to it[1] }
                        val palette = if (map.style == JourneyMapStyle.DARK) DARK_PALETTE else LIGHT_PALETTE
                        if (startPos != null && endPos != null) {
                            drawStartEndMarkers(canvas, startPos, endPos, palette)
                        }
                        canvas.restore()
                        rendered = true
                    }
                } finally {
                    mapBitmap.recycle()
                }
            }
            rendered
        }.onFailure {
            AppLog.w(TAG, "Offline OSM poster render skipped: ${it.message}")
        }.getOrDefault(false)
    }

    /**
     * Composites already-cached local raster tiles (`filesDir/tiles_gmaps_traffic_v1/`) with
     * parent-zoom upscaling fallback so zoomed-out rides remain legible offline.
     */
    private fun tryDrawCachedTileBasemap(
        canvas: Canvas,
        viewport: JourneyMapMath.MapViewport,
        style: JourneyMapStyle,
    ): Boolean {
        if (!cachedTilesDir.isDirectory) return false
        val range = JourneyMapMath.visibleTileRange(viewport)
        val minX = range[0]
        val maxX = range[1]
        val minY = range[2]
        val maxY = range[3]
        val totalCells = ((maxX - minX + 1) * (maxY - minY + 1)).coerceAtLeast(1)

        val z = viewport.zoom
        val maxTile = 1 shl z
        val tileSizePx = (Mercator.TILE_SIZE * viewport.worldScaleFactor).toFloat()
        val centerTileX = Mercator.lngToTileX(viewport.centerLng, z)
        val centerTileY = Mercator.latToTileY(viewport.centerLat, z)
        val halfW = MAP_WIDTH / 2f
        val halfH = MAP_HEIGHT / 2f

        val loadedTiles = ArrayList<Pair<RectF, Bitmap>>()
        val srcRects = ArrayList<Rect>()
        val parentCache = HashMap<String, Bitmap?>()

        var hits = 0
        for (ty in minY..maxY) {
            for (tx in minX..maxX) {
                val xw = ((tx % maxTile) + maxTile) % maxTile
                val key = "$z/$xw/$ty"
                val exact = TileCache.loadDiskBitmap(cachedTilesDir, key)
                val left = ((tx - centerTileX) * tileSizePx + halfW).toFloat()
                val top = ((ty - centerTileY) * tileSizePx + halfH).toFloat()
                val dst = RectF(left, top, left + tileSizePx + 0.75f, top + tileSizePx + 0.75f)
                if (exact != null) {
                    loadedTiles.add(dst to exact)
                    srcRects.add(Rect(0, 0, exact.width, exact.height))
                    hits++
                    continue
                }
                var foundParent = false
                for (delta in 1..2) {
                    val pz = z - delta
                    if (pz < 0) break
                    val scale = 1 shl delta
                    val pMax = 1 shl pz
                    val px = ((xw / scale) % pMax + pMax) % pMax
                    val py = ty / scale
                    val pKey = "$pz/$px/$py"
                    val parent = parentCache.getOrPut(pKey) {
                        TileCache.loadDiskBitmap(cachedTilesDir, pKey)
                    } ?: continue
                    val subX = xw % scale
                    val subY = ty % scale
                    val cellW = parent.width / scale
                    val cellH = parent.height / scale
                    loadedTiles.add(dst to parent)
                    srcRects.add(Rect(subX * cellW, subY * cellH, (subX + 1) * cellW, (subY + 1) * cellH))
                    foundParent = true
                    hits++
                    break
                }
                if (!foundParent) {
                    // Leave cell uncovered; if coverage ratio is too low we fall back cleanly.
                }
            }
        }

        val sufficient = hits * 4 >= totalCells
        if (!sufficient) {
            val recycled = HashSet<Bitmap>()
            loadedTiles.forEach { (_, bmp) -> if (recycled.add(bmp)) bmp.recycle() }
            return false
        }

        val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = if (style == JourneyMapStyle.DARK) {
                ColorMatrixColorFilter(darkEditorialTileMatrix())
            } else {
                ColorMatrixColorFilter(lightEditorialTileMatrix())
            }
        }
        canvas.save()
        canvas.clipRect(0, 0, MAP_WIDTH, MAP_HEIGHT)
        canvas.drawColor(if (style == JourneyMapStyle.DARK) 0xFF0E1621.toInt() else 0xFFE9EFF5.toInt())
        loadedTiles.forEachIndexed { idx, (dst, bmp) ->
            canvas.drawBitmap(bmp, srcRects[idx], dst, tilePaint)
        }
        canvas.restore()

        val recycled = HashSet<Bitmap>()
        loadedTiles.forEach { (_, bmp) -> if (recycled.add(bmp)) bmp.recycle() }
        return true
    }

    private fun drawVectorGridBasemap(
        canvas: Canvas,
        viewport: JourneyMapMath.MapViewport,
        palette: PosterPalette,
    ) {
        canvas.save()
        canvas.clipRect(0, 0, MAP_WIDTH, MAP_HEIGHT)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                MAP_WIDTH * 0.5f,
                MAP_HEIGHT * 0.48f,
                MAP_WIDTH * 0.78f,
                intArrayOf(palette.mapCenter, palette.mapEdge),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, MAP_WIDTH.toFloat(), MAP_HEIGHT.toFloat(), bgPaint)

        // Subtle topographic contour rings anchored near the viewport center.
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
            color = palette.contourLine
        }
        val ringCenterX = MAP_WIDTH * 0.52f
        val ringCenterY = MAP_HEIGHT * 0.52f
        val radii = floatArrayOf(140f, 250f, 370f, 500f, 650f)
        for (r in radii) {
            val oval = RectF(
                ringCenterX - r * 1.15f,
                ringCenterY - r * 0.85f,
                ringCenterX + r * 1.15f,
                ringCenterY + r * 0.85f,
            )
            canvas.drawOval(oval, ringPaint)
        }

        // Crisp Mercator coordinate graticule.
        val gridSpacing = 90f
        val minorPaint = Paint().apply {
            color = palette.gridMinor
            strokeWidth = 1f
        }
        val majorPaint = Paint().apply {
            color = palette.gridMajor
            strokeWidth = 1.6f
        }
        var x = (MAP_WIDTH / 2f) % gridSpacing
        var col = 0
        while (x < MAP_WIDTH) {
            canvas.drawLine(x, 0f, x, MAP_HEIGHT.toFloat(), if (col % 3 == 0) majorPaint else minorPaint)
            x += gridSpacing
            col++
        }
        var y = (MAP_HEIGHT / 2f) % gridSpacing
        var row = 0
        while (y < MAP_HEIGHT) {
            canvas.drawLine(0f, y, MAP_WIDTH.toFloat(), y, if (row % 3 == 0) majorPaint else minorPaint)
            y += gridSpacing
            row++
        }

        // Corner subtle coordinate dot ticks at major intersections.
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.gridTick }
        val tickStep = gridSpacing * 3f
        var tx = (MAP_WIDTH / 2f) % tickStep
        while (tx < MAP_WIDTH) {
            var ty = (MAP_HEIGHT / 2f) % tickStep
            while (ty < MAP_HEIGHT) {
                canvas.drawCircle(tx, ty, 3f, dotPaint)
                ty += tickStep
            }
            tx += tickStep
        }

        canvas.restore()
    }

    private fun drawRoutePolyline(
        canvas: Canvas,
        viewport: JourneyMapMath.MapViewport,
        points: List<GeoPoint>,
        samples: List<JourneyPointSample>,
        map: JourneyMap,
        useSpeedGradient: Boolean,
        palette: PosterPalette,
    ) {
        val screenPts = points.map { viewport.project(it.lat, it.lng) }
        val fullPath = Path().apply {
            screenPts.forEachIndexed { idx, (x, y) ->
                if (idx == 0) moveTo(x, y) else lineTo(x, y)
            }
        }

        // Soft ambient glow beneath the route line.
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 28f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = if (useSpeedGradient) {
                if (map.style == JourneyMapStyle.DARK) 0x3338BDF8 else 0x262563EB
            } else {
                (map.routeColorArgb and 0x00FFFFFF) or 0x38000000
            }
        }
        canvas.drawPath(fullPath, glowPaint)

        val casingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 15f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = palette.routeCasing
        }
        canvas.drawPath(fullPath, casingPaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 9.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        if (!useSpeedGradient) {
            linePaint.color = map.routeColorArgb
            canvas.drawPath(fullPath, linePaint)
        } else {
            val validSpeeds = samples.map { it.speedMps }.filter { it.isFinite() && it >= 0f }
            val minSpeed = validSpeeds.minOrNull() ?: 0f
            val maxSpeed = (validSpeeds.maxOrNull() ?: 1f).coerceAtLeast(minSpeed + 0.1f)
            val span = maxSpeed - minSpeed
            for (i in 0 until screenPts.lastIndex) {
                val (x1, y1) = screenPts[i]
                val (x2, y2) = screenPts[i + 1]
                val s1 = samples.getOrNull(i)?.speedMps ?: minSpeed
                val s2 = samples.getOrNull(i + 1)?.speedMps ?: s1
                val avgNorm = ((((s1 + s2) * 0.5f) - minSpeed) / span).coerceIn(0f, 1f)
                linePaint.color = JourneyMapMath.speedGradientColor(avgNorm, map.style)
                canvas.drawLine(x1, y1, x2, y2, linePaint)
            }
        }

        // Sparse direction chevrons along longer routes so travel flow reads at a glance.
        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (map.style == JourneyMapStyle.DARK) 0xE6FFFFFF.toInt() else 0xEB0F172A.toInt()
            style = Paint.Style.FILL
        }
        var accum = 0f
        val spacing = 180f
        for (i in 0 until screenPts.lastIndex) {
            val (x1, y1) = screenPts[i]
            val (x2, y2) = screenPts[i + 1]
            val segLen = hypot(x2 - x1, y2 - y1)
            accum += segLen
            if (accum >= spacing && segLen >= 18f) {
                accum = 0f
                val mx = (x1 + x2) / 2f
                val my = (y1 + y2) / 2f
                val angleDeg = Math.toDegrees(atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())).toFloat()
                canvas.save()
                canvas.translate(mx, my)
                canvas.rotate(angleDeg)
                val arrow = Path().apply {
                    moveTo(9f, 0f)
                    lineTo(-6f, -6f)
                    lineTo(-3f, 0f)
                    lineTo(-6f, 6f)
                    close()
                }
                canvas.drawPath(arrow, arrowPaint)
                canvas.restore()
            }
        }
    }

    private fun drawStartEndMarkers(
        canvas: Canvas,
        start: Pair<Float, Float>,
        end: Pair<Float, Float>,
        palette: PosterPalette,
    ) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        // Start marker: emerald halo + white dot
        fill.color = 0x4010B981
        canvas.drawCircle(start.first, start.second, 24f, fill)
        fill.color = Color.WHITE
        canvas.drawCircle(start.first, start.second, 13f, fill)
        fill.color = 0xFF10B981.toInt()
        canvas.drawCircle(start.first, start.second, 8f, fill)

        // End marker: coral/orange halo + crisp white ring + dark bullseye
        fill.color = 0x44F97316
        canvas.drawCircle(end.first, end.second, 28f, fill)
        fill.color = Color.WHITE
        canvas.drawCircle(end.first, end.second, 16f, fill)
        fill.color = 0xFFEA580C.toInt()
        canvas.drawCircle(end.first, end.second, 11f, fill)
        fill.color = palette.markerCore
        canvas.drawCircle(end.first, end.second, 4f, fill)
    }

    private fun drawMapEdgeFades(canvas: Canvas, palette: PosterPalette) {
        val topFade = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, 240f,
                intArrayOf(palette.bgFadeStrong, palette.bgFadeMid, Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, MAP_WIDTH.toFloat(), 240f, topFade)

        val bottomFade = Paint().apply {
            shader = LinearGradient(
                0f, MAP_HEIGHT - 190f, 0f, MAP_HEIGHT.toFloat(),
                intArrayOf(Color.TRANSPARENT, palette.bgFadeMid, palette.bg),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, MAP_HEIGHT - 190f, MAP_WIDTH.toFloat(), MAP_HEIGHT.toFloat(), bottomFade)
    }

    private fun drawCompassBadge(canvas: Canvas, cx: Float, cy: Float, palette: PosterPalette) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.pillBg }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = palette.divider
        }
        canvas.drawCircle(cx, cy, 24f, bg)
        canvas.drawCircle(cx, cy, 24f, stroke)

        val north = Path().apply {
            moveTo(cx, cy - 13f)
            lineTo(cx + 5f, cy + 2f)
            lineTo(cx, cy - 1f)
            lineTo(cx - 5f, cy + 2f)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEA580C.toInt() }
        canvas.drawPath(north, paint)

        val nText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textHi
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("N", cx, cy + 16f, nText)
    }

    private fun drawScaleAndLegend(
        canvas: Canvas,
        viewport: JourneyMapMath.MapViewport,
        units: String,
        showLegend: Boolean,
        style: JourneyMapStyle,
        palette: PosterPalette,
    ) {
        val bar = JourneyMapMath.computeScaleBar(viewport.metersPerPixel(), targetWidthPx = 140f, units = units)
        if (bar != null) {
            val left = 54f
            val baseY = MAP_HEIGHT - 44f
            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.textMid
                strokeWidth = 3f
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(left, baseY, left + bar.widthPx, baseY, linePaint)
            canvas.drawLine(left, baseY - 8f, left, baseY + 2f, linePaint)
            canvas.drawLine(left + bar.widthPx, baseY - 8f, left + bar.widthPx, baseY + 2f, linePaint)

            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.textMid
                textSize = 22f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            canvas.drawText(bar.label, left, baseY - 14f, labelPaint)
        }

        if (showLegend) {
            val right = MAP_WIDTH - 54f
            val gradW = 148f
            val gradH = 10f
            val top = MAP_HEIGHT - 56f
            val left = right - gradW
            val pillRect = RectF(left - 78f, top - 16f, right + 20f, top + gradH + 16f)
            val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.pillBg }
            val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 1.5f
                color = palette.divider
            }
            canvas.drawRoundRect(pillRect, 22f, 22f, pillBg)
            canvas.drawRoundRect(pillRect, 22f, 22f, pillStroke)

            val barColors = IntArray(4) { i -> JourneyMapMath.speedGradientColor(i / 3f, style) }
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(left, top, right, top, barColors, null, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(RectF(left, top, right, top + gradH), 5f, 5f, barPaint)

            val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.textMid
                textSize = 18f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textAlign = Paint.Align.RIGHT
            }
            canvas.drawText("PACE", left - 12f, top + 11f, caption)
        }
    }

    private fun drawHeaderOverlay(canvas: Canvas, map: JourneyMap, palette: PosterPalette) {
        val left = 54f
        val eyebrow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 23f
            letterSpacing = 0.14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("NAVBEAM  ·  TRACKER", left, 76f, eyebrow)

        val dateFmt = SimpleDateFormat("EEE, d MMM yyyy  ·  HH:mm", Locale.getDefault())
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textMid
            textSize = 24f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText(dateFmt.format(Date(map.startMs)), MAP_WIDTH - 54f, 76f, datePaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textHi
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val titleText = ellipsize(map.title.ifBlank { "Journey" }, titlePaint, MAP_WIDTH - 108f)
        canvas.drawText(titleText, left, 138f, titlePaint)

        val routeSubtitle = buildRouteSubtitle(map)
        if (routeSubtitle != null) {
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.textMid
                textSize = 27f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            canvas.drawText(ellipsize(routeSubtitle, subPaint, MAP_WIDTH - 160f), left, 178f, subPaint)
        }
    }

    private fun drawFooterTelemetryDeck(
        canvas: Canvas,
        map: JourneyMap,
        samples: List<JourneyPointSample>,
        units: String,
        palette: PosterPalette,
    ) {
        val deckTop = MAP_HEIGHT.toFloat()
        canvas.drawRect(0f, deckTop, IMAGE_WIDTH.toFloat(), IMAGE_HEIGHT.toFloat(), Paint().apply { color = palette.deckBg })

        val dividerPaint = Paint().apply {
            color = palette.divider
            strokeWidth = 2f
        }
        canvas.drawLine(0f, deckTop, IMAGE_WIDTH.toFloat(), deckTop, dividerPaint)

        val padX = 56f
        val (distNum, distUnit) = JourneyMapMath.formatDistance(map.distanceMeters, units)

        val heroLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textLo
            textSize = 21f
            letterSpacing = 0.14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("DISTANCE", padX, deckTop + 56f, heroLabel)

        val heroNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textHi
            textSize = 104f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(distNum, padX, deckTop + 150f, heroNumPaint)
        val numWidth = heroNumPaint.measureText(distNum)

        val heroUnitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 40f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText(distUnit.uppercase(Locale.US), padX + numWidth + 16f, deckTop + 150f, heroUnitPaint)

        // Sparkline sits cleanly on the top-right half of the footer deck.
        drawSpeedSparkline(
            canvas = canvas,
            rect = RectF(560f, deckTop + 44f, IMAGE_WIDTH - padX, deckTop + 156f),
            samples = samples,
            palette = palette,
        )

        val midLineY = deckTop + 196f
        canvas.drawLine(padX, midLineY, IMAGE_WIDTH - padX, midLineY, dividerPaint)

        val stats = buildList {
            add("DURATION" to JourneyMapMath.formatDuration(map.durationSec))
            add("AVG SPEED" to JourneyMapMath.formatSpeed(map.avgSpeedMps, units))
            add("MAX SPEED" to JourneyMapMath.formatSpeed(map.maxSpeedMps, units))
            map.elevationGainM?.takeIf { it >= 1.0 }?.let { gain ->
                add("ELEV GAIN" to JourneyMapMath.formatElevation(gain, units))
            }
        }

        val colW = (IMAGE_WIDTH - padX * 2f) / stats.size.toFloat()
        val statValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textHi
            textSize = if (stats.size >= 4) 36f else 42f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val statLblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textLo
            textSize = 19f
            letterSpacing = 0.1f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        stats.forEachIndexed { i, (label, value) ->
            val x = padX + colW * i
            canvas.drawText(label, x, midLineY + 52f, statLblPaint)
            canvas.drawText(value, x, midLineY + 102f, statValPaint)
        }

        // Bottom metadata bar.
        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textLo
            textSize = 21f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText(
            "${timeFmt.format(Date(map.startMs))} – ${timeFmt.format(Date(map.endMs))}",
            padX,
            IMAGE_HEIGHT - 44f,
            footerPaint,
        )
        val rightFooter = "${map.pointCount} GPS pts  ·  NavBeam"
        footerPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(rightFooter, IMAGE_WIDTH - padX, IMAGE_HEIGHT - 44f, footerPaint)
    }

    private fun drawSpeedSparkline(
        canvas: Canvas,
        rect: RectF,
        samples: List<JourneyPointSample>,
        palette: PosterPalette,
    ) {
        if (samples.size < 4) return
        val speeds = samples.map { it.speedMps.coerceAtLeast(0f) }
        val maxS = speeds.maxOrNull()?.takeIf { it > 0.5f } ?: return
        val minS = speeds.minOrNull() ?: 0f
        val span = (maxS - minS).coerceAtLeast(0.5f)

        val line = Path()
        val fill = Path()
        val topPad = 24f
        val drawH = (rect.height() - topPad).coerceAtLeast(24f)
        val stepX = rect.width() / (speeds.size - 1).toFloat()

        speeds.forEachIndexed { i, sp ->
            val norm = ((sp - minS) / span).coerceIn(0f, 1f)
            val x = rect.left + i * stepX
            val y = rect.bottom - norm * drawH
            if (i == 0) {
                line.moveTo(x, y)
                fill.moveTo(x, rect.bottom)
                fill.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                fill.lineTo(x, y)
            }
        }
        fill.lineTo(rect.right, rect.bottom)
        fill.close()

        val lbl = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textLo
            textSize = 18f
            letterSpacing = 0.1f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("SPEED PROFILE", rect.right, rect.top + 10f, lbl)

        val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, rect.top + topPad, 0f, rect.bottom,
                intArrayOf((palette.accent and 0x00FFFFFF) or 0x55000000, Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(fill, areaPaint)

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = palette.accent
        }
        canvas.drawPath(line, strokePaint)
    }

    private fun buildRouteSubtitle(map: JourneyMap): String? {
        val from = map.startLocationName?.takeIf { it.isNotBlank() && it != "Unknown Location" }
        val to = map.endLocationName?.takeIf { it.isNotBlank() && it != "Unknown Location" }
        return when {
            from != null && to != null && from != to -> "$from  →  $to"
            from != null -> from
            to != null -> to
            else -> null
        }
    }

    private fun hasSpeedGradient(samples: List<JourneyPointSample>): Boolean {
        if (samples.size < 3) return false
        val valid = samples.map { it.speedMps }.filter { it.isFinite() && it >= 0f }
        if (valid.size < 3) return false
        return (valid.maxOrNull() ?: 0f) - (valid.minOrNull() ?: 0f) >= 1.5f
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val count = paint.breakText(text, true, (maxWidth - paint.measureText("…")).coerceAtLeast(0f), null)
        return text.take(count.coerceAtLeast(0)) + "…"
    }

    private fun darkEditorialTileMatrix(): ColorMatrix {
        // Luminance-inverted low-saturation slate basemap so glowing route pops like a fitness poster.
        val invert = ColorMatrix(
            floatArrayOf(
                -0.78f, 0f, 0f, 0f, 212f,
                0f, -0.78f, 0f, 0f, 218f,
                0f, 0f, -0.74f, 0f, 224f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        val desat = ColorMatrix().apply { setSaturation(0.22f) }
        desat.postConcat(invert)
        return desat
    }

    private fun lightEditorialTileMatrix(): ColorMatrix =
        ColorMatrix().apply { setSaturation(0.35f) }

    private fun writeBitmapAtomically(bitmap: Bitmap, targetFile: File): Boolean {
        val parent = targetFile.parentFile ?: return false
        parent.mkdirs()
        val temp = File.createTempFile("journey-", ".tmp", parent)
        return try {
            FileOutputStream(temp).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)) { "Bitmap PNG compress returned false" }
                out.fd.sync()
            }
            try {
                Files.move(
                    temp.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                Files.move(temp.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } finally {
            temp.delete()
        }
    }

    private data class PosterPalette(
        val bg: Int,
        val bgFadeStrong: Int,
        val bgFadeMid: Int,
        val deckBg: Int,
        val mapCenter: Int,
        val mapEdge: Int,
        val contourLine: Int,
        val gridMinor: Int,
        val gridMajor: Int,
        val gridTick: Int,
        val routeCasing: Int,
        val markerCore: Int,
        val pillBg: Int,
        val divider: Int,
        val textHi: Int,
        val textMid: Int,
        val textLo: Int,
        val accent: Int,
    )

    companion object {
        private const val TAG = "JourneyMapRenderer"
        const val IMAGE_WIDTH = 1080
        const val IMAGE_HEIGHT = 1350
        private const val MAP_WIDTH = IMAGE_WIDTH
        private const val MAP_HEIGHT = 930
        private const val OSM_RENDER_TIMEOUT_MS = 8_000L

        private val DARK_PALETTE = PosterPalette(
            bg = 0xFF081018.toInt(),
            bgFadeStrong = 0xE6081018.toInt(),
            bgFadeMid = 0x8C081018.toInt(),
            deckBg = 0xFF0C1722.toInt(),
            mapCenter = 0xFF132436.toInt(),
            mapEdge = 0xFF081018.toInt(),
            contourLine = 0x1A75B5E9,
            gridMinor = 0x1275B5E9,
            gridMajor = 0x2475B5E9,
            gridTick = 0x4075B5E9,
            routeCasing = 0xCC060C12.toInt(),
            markerCore = 0xFF081018.toInt(),
            pillBg = 0xD90E1B26.toInt(),
            divider = 0xFF233A4F.toInt(),
            textHi = 0xFFF1F5F9.toInt(),
            textMid = 0xFF94A3B8.toInt(),
            textLo = 0xFF7E95AC.toInt(),
            accent = 0xFF38BDF8.toInt(),
        )

        private val LIGHT_PALETTE = PosterPalette(
            bg = 0xFFF4F7FA.toInt(),
            bgFadeStrong = 0xEBF4F7FA.toInt(),
            bgFadeMid = 0x99F4F7FA.toInt(),
            deckBg = 0xFFFFFFFF.toInt(),
            mapCenter = 0xFFFFFFFF.toInt(),
            mapEdge = 0xFFE5EDF5.toInt(),
            contourLine = 0x221E3548,
            gridMinor = 0x121E3548,
            gridMajor = 0x241E3548,
            gridTick = 0x381E3548,
            routeCasing = 0xD9FFFFFF.toInt(),
            markerCore = 0xFFFFFFFF.toInt(),
            pillBg = 0xE6FFFFFF.toInt(),
            divider = 0xFFD5E0EC.toInt(),
            textHi = 0xFF0E1B26.toInt(),
            textMid = 0xFF33495E.toInt(),
            textLo = 0xFF52687D.toInt(),
            accent = 0xFF1E3548.toInt(),
        )
    }
}
