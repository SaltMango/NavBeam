package io.github.saltmango.navbeam.system.osm

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.core.graphics.withRotation
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.DashMapFrame
import io.github.saltmango.navbeam.core.map.DashMapRenderer
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.core.map.PrefetchProgress
import io.github.saltmango.navbeam.core.map.dashCircleGeometry
import io.github.saltmango.navbeam.core.map.drawFuelRangeBadge
import io.github.saltmango.navbeam.core.map.drawIncomingCallCard
import io.github.saltmango.navbeam.core.map.drawSpeedCircleBadge
import io.github.saltmango.navbeam.core.map.hudHalfWidth
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** Owns a lazily created, view-free renderer for the active stream. */
internal class MapLibreDashRenderer(
    private val archives: () -> List<File>,
    private val createSession: (Int, Int, () -> Unit) -> VectorSession,
) : DashMapRenderer {
    override val prefetchProgress = MutableStateFlow(PrefetchProgress())
    private val completed = AtomicLong()
    private val generation = AtomicLong()
    private var observedArchives: List<File>? = null
    override val revision: Long
        @Synchronized get() {
            val latest = archives()
            if (latest != observedArchives) {
                observedArchives = latest
                completed.incrementAndGet()
            }
            return completed.get()
        }
    private var active = false
    private var session: VectorSession? = null
    private var width = 0
    private var height = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val speedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val speedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val speedValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val speedUnitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()
    private val mask = Path()
    private var maskSize = 0L

    override fun prefetch(lat: Double, lng: Double, fromLat: Double?, fromLng: Double?) = Unit
    override fun prefetchZoom(lat: Double, lng: Double, zoom: Int) = Unit
    override fun prefetchRoute(route: List<GeoPoint>) = Unit

    @Synchronized override fun activate() { active = true }

    @Synchronized override fun onStreamStopped() {
        generation.incrementAndGet()
        session?.close()
        session = null
    }

    @Synchronized override fun release() {
        active = false
        onStreamStopped()
    }

    @Synchronized
    internal fun sessionFor(w: Int, h: Int): VectorSession? {
        if (!active || w <= 0 || h <= 0) return null
        if (session == null || width != w || height != h) {
            onStreamStopped()
            width = w
            height = h
            val openGeneration = generation.get()
            session = createSession(w, h) {
                if (generation.get() == openGeneration) completed.incrementAndGet()
            }
        }
        return session
    }

    companion object {
        private const val RENDER_WAIT_MS = 180L
    }

    override fun prepareFrame(frame: DashMapFrame) {
        val (renderer, files) = synchronized(this) {
            if (!active || width <= 0 || height <= 0) return
            val s = sessionFor(width, height) ?: return
            s to archives()
        }
        val theme = frame.osmMapTheme ?: OsmMapTheme.defaultFor(frame.mapStyle)
        val content = MapContent(frame.mapStyle, files, frame.route, frame.routeColor, frame.routeWidth, theme = theme)
        renderer.requestAndWait(VectorFrame(frame, content), RENDER_WAIT_MS)
    }

    @Synchronized
    override fun draw(canvas: Canvas, frame: DashMapFrame) {
        val w = canvas.width
        val h = canvas.height
        val renderer = sessionFor(w, h) ?: return
        val files = archives()
        val theme = frame.osmMapTheme ?: OsmMapTheme.defaultFor(frame.mapStyle)
        val content = MapContent(frame.mapStyle, files, frame.route, frame.routeColor, frame.routeWidth, theme = theme)
        renderer.requestAndWait(VectorFrame(frame, content), RENDER_WAIT_MS)
        canvas.drawColor(theme.landColorArgb)
        val positions = renderer.present(canvas)
        positions?.destination?.let { (x, y) ->
            path.reset()
            path.moveTo(x - 9, y - 14)
            path.lineTo(x + 9, y - 14)
            path.lineTo(x, y)
            path.close()
            paint.color = Color.WHITE
            canvas.drawPath(path, paint)
            canvas.drawCircle(x, y - 15, 11f, paint)
            paint.color = 0xffea4335.toInt()
            canvas.drawCircle(x, y - 15, 8f, paint)
        }
        positions?.rider?.let { (x, y) ->
            canvas.withRotation(frame.heading - positions.bearing, x, y) {
                path.reset()
                path.moveTo(x, y - 16)
                path.lineTo(x + 10, y + 12)
                path.lineTo(x, y + 6)
                path.lineTo(x - 10, y + 12)
                path.close()
                paint.color = Color.WHITE
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 4f
                drawPath(path, paint)
                paint.style = Paint.Style.FILL
                paint.color = when {
                    frame.gpsLost -> 0xffe34c42.toInt()
                    frame.gpsWeak -> 0xfff6a53a.toInt()
                    else -> 0xff2188ff.toInt()
                }
                drawPath(path, paint)
            }
        }

        val circle = frame.displayShape == DisplayShape.CIRCLE
        val circleGeom = if (circle) dashCircleGeometry(w, h) else null
        var topCursor = circleGeom?.topInset ?: 8f
        val bottomInset = circleGeom?.bottomInset ?: 6f
        frame.etaPrimary?.let {
            val eta = frame.etaSecondary?.let { arrival -> "$it · $arrival" } ?: it
            topCursor += pillBelow(canvas, eta, topCursor, circle, 19f)
        }
        val gps = when {
            frame.gpsLost -> "GPS lost"
            frame.gpsWeak -> "GPS weak"
            else -> "GPS OK"
        }
        pillBelow(canvas, gps, topCursor, circle, 15f)
        val fuelLabel = when {
            frame.fuelRangeText != null && frame.lowFuel -> "LOW · ${frame.fuelRangeText}"
            frame.fuelRangeText != null -> frame.fuelRangeText
            frame.lowFuel -> "LOW"
            else -> null
        }
        fuelLabel?.let { label ->
            paint.textSize = 11f
            paint.color = Color.WHITE
            drawFuelRangeBadge(
                canvas = canvas,
                label = label,
                lowFuel = frame.lowFuel,
                hasSpeed = frame.speedText != null,
                width = w,
                height = h,
                circle = circle,
                bottomInset = bottomInset,
                bgPaint = speedFillPaint,
                textPaint = paint,
            )
        }
        frame.speedText?.let { speed ->
            drawSpeedCircleBadge(
                canvas = canvas,
                speedText = speed,
                width = w,
                height = h,
                circle = circle,
                bottomInset = circleGeom?.bottomInset ?: 6f,
                isDark = theme.isDark,
                fillPaint = speedFillPaint,
                strokePaint = speedStrokePaint,
                valuePaint = speedValuePaint,
                unitPaint = speedUnitPaint,
            )
        }
        if (files.isEmpty()) pill(canvas, "Offline map required", h * .40f, circle, 20f)
        frame.incomingCallCaller?.let { caller ->
            drawIncomingCallCard(
                canvas = canvas,
                caller = caller,
                width = w,
                height = h,
                circle = circle,
                fillPaint = speedFillPaint,
                strokePaint = speedStrokePaint,
                titlePaint = speedValuePaint,
                subPaint = speedUnitPaint,
            )
        }
        if (circleGeom != null) {
            val size = (w.toLong() shl 32) or (h.toLong() and 0xffffffffL)
            if (maskSize != size) {
                maskSize = size
                mask.reset()
                mask.fillType = Path.FillType.INVERSE_WINDING
                mask.addCircle(circleGeom.centerX, circleGeom.centerY, circleGeom.radius, Path.Direction.CW)
            }
            paint.color = Color.BLACK
            paint.isAntiAlias = false
            canvas.drawPath(mask, paint)
            paint.isAntiAlias = true
        }
    }

    private fun pillBelow(canvas: Canvas, label: String, top: Float, circle: Boolean, size: Float): Float {
        val height = size + 9f
        pill(canvas, label, top, circle, size)
        return height + 4f
    }

    private fun pill(canvas: Canvas, label: String, top: Float, circle: Boolean, size: Float) {
        val bottom = top + size + 9f
        val x = canvas.width / 2f
        val maxHalf = hudHalfWidth(canvas.width, canvas.height, top, bottom, circle)
        if (maxHalf <= 12f) return
        paint.textSize = size
        val count = paint.breakText(label, true, (maxHalf - 12f) * 2, null)
        val text = if (count < label.length) label.take((count - 2).coerceAtLeast(0)) + "…" else label
        val half = (paint.measureText(text) / 2f + 10f).coerceAtMost(maxHalf)
        paint.color = 0xff161d26.toInt()
        canvas.drawRoundRect(x - half, top, x + half, bottom, 12f, 12f, paint)
        paint.color = Color.WHITE
        canvas.drawText(text, x, (top + bottom - paint.ascent() - paint.descent()) / 2f, paint)
    }
}
