package io.github.saltmango.navbeam.core.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.sqrt

/** Renders the provider's map into the existing off-screen dash frame. */
interface DashMapRenderer {
    val prefetchProgress: StateFlow<PrefetchProgress>

    fun prefetch(lat: Double, lng: Double, fromLat: Double? = null, fromLng: Double? = null)
    fun prefetchZoom(lat: Double, lng: Double, zoom: Int)
    fun prefetchRoute(route: List<GeoPoint>)
    fun prefetchRoute(route: List<GeoPoint>, persistent: Boolean) {
        prefetchRoute(route)
    }
    /** Allows async renderers to settle before locking the hardware Surface canvas. */
    fun prepareFrame(frame: DashMapFrame) = Unit
    fun draw(canvas: Canvas, frame: DashMapFrame)
    /** Advances when asynchronous provider work makes another frame ready. */
    val revision: Long get() = 0
    fun onStreamStopped() = Unit
    fun activate() = Unit
    fun release()
}

data class PrefetchProgress(
    val isDownloading: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
) {
    val percentage: Int get() = if (total > 0) ((completed.toFloat() / total) * 100).coerceIn(0f, 100f).toInt() else 100
}

data class DashMapFrame(
    val centerLat: Double,
    val centerLng: Double,
    val zoom: Int,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val headingUp: Boolean = false,
    val heading: Float = 0f,
    val riderLat: Double? = null,
    val riderLng: Double? = null,
    val destLat: Double? = null,
    val destLng: Double? = null,
    val destName: String? = null,
    val route: List<GeoPoint> = emptyList(),
    val maneuverText: String? = null,
    val remainingText: String? = null,
    val tilt3d: Boolean = false,
    val etaPrimary: String? = null,
    val etaSecondary: String? = null,
    val gpsWeak: Boolean = false,
    val gpsLost: Boolean = false,
    val routeColor: Int? = null,
    val routeWidth: Float? = null,
    val routeAnimated: Boolean = false,
    val routeAnimPhase: Float = 0f,
    val incomingCallCaller: String? = null,
    val fuelRangeText: String? = null,
    val lowFuel: Boolean = false,
    val speedText: String? = null,
    val displayShape: DisplayShape? = null,
    val mapStyle: DashMapStyle = DashMapStyle.Day,
    val osmMapTheme: OsmMapTheme? = null,
)

enum class DashMapStyle { Day, Night }

enum class DashStylePreference {
    Day, Night, Auto;

    fun resolve(systemNight: Boolean): DashMapStyle =
        if (this == Night || this == Auto && systemNight) DashMapStyle.Night else DashMapStyle.Day
}

/** OSM / MapLibre vector map themes applied identically to phone preview and dash stream. */
enum class OsmMapTheme(
    val displayName: String,
    val subtitle: String,
    val isDark: Boolean,
    val assetPath: String,
    val recolorBaseLayers: Boolean,
    val hasWater: Boolean,
    val landColorHex: String,
    val waterColorHex: String,
    val localCasingColorHex: String,
    val localRoadColorHex: String,
    val mainCasingColorHex: String,
    val mainRoadColorHex: String,
    val textColorHex: String,
    val textHaloColorHex: String,
    val landColorArgb: Int,
    val waterColorArgb: Int,
    val roadColorArgb: Int,
) {
    VOYAGER(
        displayName = "Voyager",
        subtitle = "Classic OSM",
        isDark = false,
        assetPath = "osm/dash_day.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#f3f0df",
        waterColorHex = "#82c9ed",
        localCasingColorHex = "#485261",
        localRoadColorHex = "#ffffff",
        mainCasingColorHex = "#485261",
        mainRoadColorHex = "#ffb72b",
        textColorHex = "#142236",
        textHaloColorHex = "#ffffff",
        landColorArgb = 0xfff3f0df.toInt(),
        waterColorArgb = 0xff82c9ed.toInt(),
        roadColorArgb = 0xffffb72b.toInt(),
    ),
    POSITRON(
        displayName = "Positron",
        subtitle = "Minimal light",
        isDark = false,
        assetPath = "osm/dash_day.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#f2f4f7",
        waterColorHex = "#c8dceb",
        localCasingColorHex = "#cbd5e1",
        localRoadColorHex = "#ffffff",
        mainCasingColorHex = "#94a3b8",
        mainRoadColorHex = "#ffffff",
        textColorHex = "#334155",
        textHaloColorHex = "#ffffff",
        landColorArgb = 0xfff2f4f7.toInt(),
        waterColorArgb = 0xffc8dceb.toInt(),
        roadColorArgb = 0xff94a3b8.toInt(),
    ),
    TONER(
        displayName = "Toner",
        subtitle = "High contrast",
        isDark = false,
        assetPath = "osm/dash_day.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#ffffff",
        waterColorHex = "#d6dbe0",
        localCasingColorHex = "#9ca3af",
        localRoadColorHex = "#4b5563",
        mainCasingColorHex = "#000000",
        mainRoadColorHex = "#111827",
        textColorHex = "#000000",
        textHaloColorHex = "#ffffff",
        landColorArgb = 0xffffffff.toInt(),
        waterColorArgb = 0xffd6dbe0.toInt(),
        roadColorArgb = 0xff111827.toInt(),
    ),
    DARK_MATTER(
        displayName = "Dark Matter",
        subtitle = "Sleek dark",
        isDark = true,
        assetPath = "osm/dash_night.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#070b10",
        waterColorHex = "#102d42",
        localCasingColorHex = "#10151b",
        localRoadColorHex = "#586778",
        mainCasingColorHex = "#10151b",
        mainRoadColorHex = "#b08b49",
        textColorHex = "#c7d3df",
        textHaloColorHex = "#080c11",
        landColorArgb = 0xff070b10.toInt(),
        waterColorArgb = 0xff102d42.toInt(),
        roadColorArgb = 0xffb08b49.toInt(),
    ),
    MIDNIGHT(
        displayName = "Midnight",
        subtitle = "Deep night",
        isDark = true,
        assetPath = "osm/dash_night.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#08111e",
        waterColorHex = "#0f2744",
        localCasingColorHex = "#0c1829",
        localRoadColorHex = "#304d73",
        mainCasingColorHex = "#0a1526",
        mainRoadColorHex = "#3b82f6",
        textColorHex = "#dce8f8",
        textHaloColorHex = "#060d18",
        landColorArgb = 0xff08111e.toInt(),
        waterColorArgb = 0xff0f2744.toInt(),
        roadColorArgb = 0xff3b82f6.toInt(),
    ),
    DASH_DAY(
        displayName = "Dash Day",
        subtitle = "Roads only",
        isDark = false,
        assetPath = "osm/dash_roads_day.json",
        recolorBaseLayers = false,
        hasWater = false,
        landColorHex = "#FFFFFF",
        waterColorHex = "#FFD400",
        localCasingColorHex = "#444444",
        localRoadColorHex = "#FFFFFF",
        mainCasingColorHex = "#000000",
        mainRoadColorHex = "#FF6B00",
        textColorHex = "#000000",
        textHaloColorHex = "#FFFFFF",
        landColorArgb = 0xffffffff.toInt(),
        waterColorArgb = 0xffffd400.toInt(),
        roadColorArgb = 0xffff6b00.toInt(),
    ),
    DASH_NIGHT(
        displayName = "Dash Night",
        subtitle = "Roads only",
        isDark = true,
        assetPath = "osm/dash_roads_night.json",
        recolorBaseLayers = false,
        hasWater = false,
        landColorHex = "#000000",
        waterColorHex = "#D4A017",
        localCasingColorHex = "#111111",
        localRoadColorHex = "#3A3F47",
        mainCasingColorHex = "#111111",
        mainRoadColorHex = "#E65C00",
        textColorHex = "#E6E6E6",
        textHaloColorHex = "#000000",
        landColorArgb = 0xff000000.toInt(),
        waterColorArgb = 0xffd4a017.toInt(),
        roadColorArgb = 0xffe65c00.toInt(),
    ),
    ;

    companion object {
        fun defaultFor(style: DashMapStyle): OsmMapTheme =
            if (style == DashMapStyle.Night) DARK_MATTER else VOYAGER

        fun fromPref(raw: String?): OsmMapTheme? =
            entries.find { it.name.equals(raw, ignoreCase = true) }

        fun resolve(selected: OsmMapTheme?, style: DashMapStyle): OsmMapTheme =
            selected ?: defaultFor(style)
    }
}

/**
 * Circle geometry for round or upper-dome dash displays (`DisplayShape.CIRCLE`).
 *
 * When `width > height` (e.g., K1G 526×300), the active frame forms the upper dome of a circle
 * of diameter `width` centered at `(width / 2, width / 2)`. When square (`width == height`),
 * it forms a centered full circle of diameter `minOf(width, height)`.
 */
internal data class DashCircleGeometry(
    val centerX: Float,
    val centerY: Float,
    val radius: Float,
    val isTopDome: Boolean,
) {
    val topInset: Float get() = if (isTopDome) 24f else radius * 0.22f
    val bottomInset: Float get() = if (isTopDome) 6f else radius * 0.22f
}

internal fun dashCircleGeometry(width: Int, height: Int): DashCircleGeometry {
    val isTopDome = width > height
    val radius = if (isTopDome) width / 2f else minOf(width, height) / 2f
    val centerY = if (isTopDome) width / 2f else height / 2f
    return DashCircleGeometry(
        centerX = width / 2f,
        centerY = centerY,
        radius = radius,
        isTopDome = isTopDome,
    )
}

/** Width available to a HUD rectangle at vertical span `[top, bottom]` after allowing for a circular bezel. */
internal fun hudHalfWidth(width: Int, height: Int, top: Float, bottom: Float, circle: Boolean): Float {
    if (!circle) return width / 2f - 8f
    val geom = dashCircleGeometry(width, height)
    val radius = (geom.radius - 8f).coerceAtLeast(0f)
    val edge = maxOf(abs(top - geom.centerY), abs(bottom - geom.centerY))
    return sqrt((radius * radius - edge * edge).coerceAtLeast(0f))
}

internal data class SpeedBadgePlacement(
    val cx: Float,
    val cy: Float,
    val radius: Float,
)

/** Computes the bottom-right Android Auto–style circular speed badge placement inside any dash shape. */
internal fun speedCircleBadgePlacement(
    width: Int,
    height: Int,
    circle: Boolean,
    bottomInset: Float,
): SpeedBadgePlacement {
    val radius = (minOf(width, height) * 0.105f).coerceIn(22f, 34f)
    val margin = 8f
    val cy = height - bottomInset - radius - if (circle) 2f else margin
    val maxHalf = hudHalfWidth(width, height, cy - radius, cy + radius, circle)
    val cx = if (circle) {
        (width / 2f + maxHalf - radius - 6f).coerceAtLeast(width / 2f)
    } else {
        width - margin - radius
    }
    return SpeedBadgePlacement(cx = cx, cy = cy, radius = radius)
}

/**
 * Draws an Android Auto–style circular speedometer badge in the bottom-right corner using
 * pre-allocated paints and `drawText` index slices to avoid per-frame string allocations.
 */
internal fun drawSpeedCircleBadge(
    canvas: Canvas,
    speedText: String,
    width: Int,
    height: Int,
    circle: Boolean,
    bottomInset: Float,
    isDark: Boolean,
    fillPaint: Paint,
    strokePaint: Paint,
    valuePaint: Paint,
    unitPaint: Paint,
) {
    val trimmedEnd = speedText.length.let { len ->
        var end = len
        while (end > 0 && speedText[end - 1].isWhitespace()) end--
        end
    }
    var trimmedStart = 0
    while (trimmedStart < trimmedEnd && speedText[trimmedStart].isWhitespace()) trimmedStart++
    if (trimmedStart >= trimmedEnd) return

    var splitIdx = -1
    for (i in trimmedStart until trimmedEnd) {
        if (speedText[i].isWhitespace()) {
            splitIdx = i
            break
        }
    }
    var unitStart = splitIdx
    if (splitIdx >= 0) {
        while (unitStart < trimmedEnd && speedText[unitStart].isWhitespace()) unitStart++
    }

    val placement = speedCircleBadgePlacement(width, height, circle, bottomInset)
    val cx = placement.cx
    val cy = placement.cy
    val radius = placement.radius

    fillPaint.color = if (isDark) 0xEE18202B.toInt() else 0xF5FFFFFF.toInt()
    canvas.drawCircle(cx, cy, radius, fillPaint)
    strokePaint.color = if (isDark) 0xCC94A3B8.toInt() else 0xCC1E293B.toInt()
    strokePaint.strokeWidth = 2.5f
    canvas.drawCircle(cx, cy, radius - 1.25f, strokePaint)

    val valueLen = if (splitIdx > trimmedStart) splitIdx - trimmedStart else trimmedEnd - trimmedStart
    valuePaint.color = if (isDark) Color.WHITE else 0xFF0F172A.toInt()
    valuePaint.textSize = radius * if (valueLen >= 3) 0.62f else 0.78f
    if (splitIdx > trimmedStart && unitStart < trimmedEnd) {
        unitPaint.color = if (isDark) 0xFFCBD5E1.toInt() else 0xFF475569.toInt()
        unitPaint.textSize = radius * 0.34f
        val valueFm = valuePaint.fontMetrics
        val unitFm = unitPaint.fontMetrics
        val gap = 1f
        val totalH = (valueFm.descent - valueFm.ascent) + gap + (unitFm.descent - unitFm.ascent)
        val topY = cy - totalH / 2f
        val valueBaseline = topY - valueFm.ascent
        val unitBaseline = valueBaseline + valueFm.descent + gap - unitFm.ascent
        canvas.drawText(speedText, trimmedStart, splitIdx, cx, valueBaseline, valuePaint)
        canvas.drawText(speedText, unitStart, trimmedEnd, cx, unitBaseline, unitPaint)
    } else {
        val fm = valuePaint.fontMetrics
        canvas.drawText(speedText, trimmedStart, trimmedEnd, cx, cy - (fm.ascent + fm.descent) / 2f, valuePaint)
    }
}

internal data class FuelBadgePlacement(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** Computes the bottom-right fuel pill bounds, placed immediately left of the speed circle when visible. */
internal fun fuelRangeBadgePlacement(
    width: Int,
    height: Int,
    circle: Boolean,
    bottomInset: Float,
    pillWidth: Float,
    hasSpeed: Boolean,
): FuelBadgePlacement {
    val pillH = 24f
    val gap = 6f
    val top: Float
    val bottom: Float
    val right: Float
    if (hasSpeed) {
        val speed = speedCircleBadgePlacement(width, height, circle, bottomInset)
        top = speed.cy - pillH / 2f
        bottom = speed.cy + pillH / 2f
        right = speed.cx - speed.radius - gap
    } else {
        bottom = height - bottomInset - if (circle) 2f else 8f
        top = bottom - pillH
        right = if (circle) {
            width / 2f + hudHalfWidth(width, height, top, bottom, true) - 6f
        } else {
            width - 8f
        }
    }
    val minLeft = if (circle) {
        width / 2f - hudHalfWidth(width, height, top, bottom, true) + 6f
    } else {
        8f
    }
    val clampedRight = right.coerceAtLeast(minLeft + 44f)
    val left = (clampedRight - pillWidth).coerceAtLeast(minLeft)
    return FuelBadgePlacement(left = left, top = top, right = clampedRight, bottom = bottom)
}

/** Draws the fuel-range pill with a vector fuel pump icon immediately left of the speed circle. */
internal fun drawFuelRangeBadge(
    canvas: Canvas,
    label: String,
    lowFuel: Boolean,
    hasSpeed: Boolean,
    width: Int,
    height: Int,
    circle: Boolean,
    bottomInset: Float,
    bgPaint: Paint,
    textPaint: Paint,
) {
    val padH = 8f
    val iconSize = 11f
    val iconGap = 5f
    val desiredW = padH + iconSize + iconGap + textPaint.measureText(label) + padH
    val bounds = fuelRangeBadgePlacement(width, height, circle, bottomInset, desiredW, hasSpeed)
    val maxTextW = (bounds.right - bounds.left - padH * 2f - iconSize - iconGap).coerceAtLeast(0f)
    val count = textPaint.breakText(label, true, maxTextW, null)
    val text = if (count < label.length) label.take((count - 1).coerceAtLeast(0)) + "…" else label

    bgPaint.color = if (lowFuel) 0xDDD32F2F.toInt() else 0xCC111827.toInt()
    canvas.drawRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom, 10f, 10f, bgPaint)

    val cy = (bounds.top + bounds.bottom) / 2f
    val iconLeft = bounds.left + padH
    val iconTop = cy - iconSize / 2f
    drawFuelPumpGlyph(canvas, iconLeft, iconTop, iconSize, bgPaint, textPaint.color)

    val fm = textPaint.fontMetrics
    val baseline = cy - (fm.ascent + fm.descent) / 2f
    val textAreaLeft = iconLeft + iconSize + iconGap
    val textCenterX = (textAreaLeft + (bounds.right - padH)) / 2f
    canvas.drawText(text, textCenterX, baseline, textPaint)
}

/** Draws a compact fuel pump silhouette using primitive canvas calls (zero per-frame allocations). */
private fun drawFuelPumpGlyph(
    canvas: Canvas,
    left: Float,
    top: Float,
    size: Float,
    paint: Paint,
    color: Int,
) {
    val origColor = paint.color
    val origStyle = paint.style
    val origStroke = paint.strokeWidth
    paint.color = color
    paint.style = Paint.Style.FILL
    // Pump body
    canvas.drawRoundRect(
        left + size * 0.12f,
        top + size * 0.10f,
        left + size * 0.64f,
        top + size * 0.92f,
        1.5f,
        1.5f,
        paint,
    )
    // Dark window cutout inside pump head
    paint.color = 0xDD111827.toInt()
    canvas.drawRect(
        left + size * 0.22f,
        top + size * 0.22f,
        left + size * 0.54f,
        top + size * 0.48f,
        paint,
    )
    // Right hose line
    paint.color = color
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 1.4f
    val hoseTop = top + size * 0.34f
    val hoseRight = left + size * 0.84f
    val hoseBottom = top + size * 0.82f
    canvas.drawLine(left + size * 0.64f, hoseTop, hoseRight, hoseTop, paint)
    canvas.drawLine(hoseRight, hoseTop, hoseRight, hoseBottom, paint)
    canvas.drawLine(hoseRight, hoseBottom, left + size * 0.70f, hoseBottom, paint)
    paint.color = origColor
    paint.style = origStyle
    paint.strokeWidth = origStroke
}

internal data class CallCardPlacement(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** Computes the centered automotive incoming-call banner bounds inside any dash display shape. */
internal fun incomingCallCardPlacement(
    width: Int,
    height: Int,
    circle: Boolean,
): CallCardPlacement {
    val cardH = (minOf(width, height) * 0.21f).coerceIn(52f, 68f)
    val cy = if (circle) height * 0.44f else height * 0.50f
    val top = cy - cardH / 2f
    val bottom = cy + cardH / 2f
    val maxHalf = hudHalfWidth(width, height, top, bottom, circle)
    val desiredHalf = (width * 0.34f).coerceIn(120f, 185f)
    val half = minOf(desiredHalf, maxHalf - 8f).coerceAtLeast(cardH)
    return CallCardPlacement(
        left = width / 2f - half,
        top = top,
        right = width / 2f + half,
        bottom = bottom,
    )
}

/**
 * Draws an automotive-style incoming call card shared across tile and vector dash renderers,
 * with a ringing-phone badge, caller name, and UP/DOWN answer & decline joystick indicators.
 */
internal fun drawIncomingCallCard(
    canvas: Canvas,
    caller: String,
    width: Int,
    height: Int,
    circle: Boolean,
    fillPaint: Paint,
    strokePaint: Paint,
    titlePaint: Paint,
    subPaint: Paint,
) {
    val card = incomingCallCardPlacement(width, height, circle)
    val cardH = card.bottom - card.top
    val cy = (card.top + card.bottom) / 2f
    val corner = cardH / 2f

    // Dark frosted card shell with subtle hairline rim
    fillPaint.color = 0xF00F172A.toInt()
    canvas.drawRoundRect(card.left, card.top, card.right, card.bottom, corner, corner, fillPaint)
    strokePaint.color = 0x4DFFFFFF
    strokePaint.strokeWidth = 1.5f
    canvas.drawRoundRect(card.left + 0.75f, card.top + 0.75f, card.right - 0.75f, card.bottom - 0.75f, corner, corner, strokePaint)

    // Left emerald phone avatar with soft outer ring
    val pad = (cardH * 0.16f).coerceIn(7f, 11f)
    val avatarR = (cardH - pad * 2f) / 2f
    val avatarCx = card.left + pad + avatarR
    fillPaint.color = 0x3322C55E
    canvas.drawCircle(avatarCx, cy, avatarR + 3f, fillPaint)
    fillPaint.color = 0xFF16A34A.toInt()
    canvas.drawCircle(avatarCx, cy, avatarR, fillPaint)
    drawPhoneHandsetGlyph(canvas, avatarCx, cy, avatarR * 0.56f, strokePaint, Color.WHITE)

    // Right action buttons: green UP (answer) & red DOWN (decline)
    val btnR = (cardH * 0.21f).coerceIn(11f, 15f)
    val btnGap = 8f
    val labelH = 10f
    val btnCy = cy - 4f
    val declineCx = card.right - pad - btnR
    val answerCx = declineCx - btnR * 2f - btnGap

    // Save/restore paint alignments and sizes
    val origSubAlign = subPaint.textAlign
    val origSubSize = subPaint.textSize
    val origSubColor = subPaint.color
    val origTitleAlign = titlePaint.textAlign
    val origTitleSize = titlePaint.textSize
    val origTitleColor = titlePaint.color

    // Answer (UP) button
    fillPaint.color = 0xFF16A34A.toInt()
    canvas.drawCircle(answerCx, btnCy, btnR, fillPaint)
    drawChevronGlyph(canvas, answerCx, btnCy, btnR * 0.44f, up = true, strokePaint, Color.WHITE)

    // Decline (DOWN) button
    fillPaint.color = 0xFFDC2626.toInt()
    canvas.drawCircle(declineCx, btnCy, btnR, fillPaint)
    drawChevronGlyph(canvas, declineCx, btnCy, btnR * 0.44f, up = false, strokePaint, Color.WHITE)

    // Tiny key hints under the buttons
    subPaint.textAlign = Paint.Align.CENTER
    subPaint.textSize = (cardH * 0.145f).coerceIn(8f, 10f)
    subPaint.color = 0xFF86EFAC.toInt()
    canvas.drawText("UP", answerCx, btnCy + btnR + labelH - 1f, subPaint)
    subPaint.color = 0xFFFCA5A5.toInt()
    canvas.drawText("DN", declineCx, btnCy + btnR + labelH - 1f, subPaint)

    // Middle text column: eyebrow + caller name
    val textLeft = avatarCx + avatarR + 11f
    val textRight = answerCx - btnR - 10f
    val maxTextW = (textRight - textLeft).coerceAtLeast(24f)

    subPaint.textAlign = Paint.Align.LEFT
    subPaint.textSize = (cardH * 0.155f).coerceIn(8.5f, 11f)
    subPaint.color = 0xFF94A3B8.toInt()
    val eyeFm = subPaint.fontMetrics

    titlePaint.textAlign = Paint.Align.LEFT
    titlePaint.textSize = (cardH * 0.30f).coerceIn(14f, 20f)
    titlePaint.color = Color.WHITE
    val titleFm = titlePaint.fontMetrics

    val gap = 2f
    val totalTextH = (eyeFm.descent - eyeFm.ascent) + gap + (titleFm.descent - titleFm.ascent)
    val topTextY = cy - totalTextH / 2f
    val eyeBaseline = topTextY - eyeFm.ascent
    val titleBaseline = eyeBaseline + eyeFm.descent + gap - titleFm.ascent

    canvas.drawText("INCOMING CALL", textLeft, eyeBaseline, subPaint)
    val fitCount = titlePaint.breakText(caller, true, maxTextW, null)
    val displayName = if (fitCount < caller.length) caller.take((fitCount - 1).coerceAtLeast(0)) + "…" else caller
    canvas.drawText(displayName, textLeft, titleBaseline, titlePaint)

    subPaint.textAlign = origSubAlign
    subPaint.textSize = origSubSize
    subPaint.color = origSubColor
    titlePaint.textAlign = origTitleAlign
    titlePaint.textSize = origTitleSize
    titlePaint.color = origTitleColor
}

/** Draws a simple white phone handset arc using primitives (zero allocations). */
private fun drawPhoneHandsetGlyph(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    radius: Float,
    paint: Paint,
    color: Int,
) {
    val origColor = paint.color
    val origStyle = paint.style
    val origStroke = paint.strokeWidth
    val origCap = paint.strokeCap
    paint.color = color
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = (radius * 0.42f).coerceAtLeast(2.2f)
    paint.strokeCap = Paint.Cap.ROUND
    canvas.save()
    canvas.rotate(-135f, cx, cy)
    canvas.drawArc(
        cx - radius,
        cy - radius,
        cx + radius,
        cy + radius,
        28f,
        124f,
        false,
        paint,
    )
    canvas.restore()
    paint.color = origColor
    paint.style = origStyle
    paint.strokeWidth = origStroke
    paint.strokeCap = origCap
}

/** Draws an UP or DOWN chevron glyph for the joystick call action buttons. */
private fun drawChevronGlyph(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    size: Float,
    up: Boolean,
    paint: Paint,
    color: Int,
) {
    val origColor = paint.color
    val origStyle = paint.style
    val origStroke = paint.strokeWidth
    val origCap = paint.strokeCap
    paint.color = color
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 2.2f
    paint.strokeCap = Paint.Cap.ROUND
    val tipY = if (up) cy - size * 0.55f else cy + size * 0.55f
    val baseY = if (up) cy + size * 0.45f else cy - size * 0.45f
    canvas.drawLine(cx - size, baseY, cx, tipY, paint)
    canvas.drawLine(cx, tipY, cx + size, baseY, paint)
    paint.color = origColor
    paint.style = origStyle
    paint.strokeWidth = origStroke
    paint.strokeCap = origCap
}
