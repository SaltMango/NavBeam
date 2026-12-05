package io.github.saltmango.navbeam.core.map

/**
 * Computes zoom-proportional route polyline and casing widths across all renderers.
 *
 * Stop zooms follow the Web Mercator / MapLibre zoom scale anchored at [REF_ZOOM] = 15, where the
 * line equals the user-configured base width (`4f..20f`, default `8f`). Callers using 256 px tile
 * zoom (e.g., `MapRenderer`) pass `(zoom - 1)` so dash and in-app maps match at equivalent scale.
 */
object RouteWidthScale {
    const val DEFAULT_WIDTH = 8f
    const val MIN_WIDTH = 1f
    const val MAX_WIDTH = 40f

    const val OVERVIEW_ZOOM = 6f
    const val REGIONAL_ZOOM = 11f
    const val REF_ZOOM = 15f
    const val DETAIL_ZOOM = 19f

    private const val MIN_OVERVIEW_WIDTH = 1.2f
    private const val OVERVIEW_FACTOR = 0.25f
    private const val REGIONAL_FACTOR = 0.55f
    private const val DETAIL_FACTOR = 1.85f
    private const val MAX_DETAIL_WIDTH = 48f

    private const val CASING_OVERVIEW_FACTOR = 0.50f
    private const val CASING_REGIONAL_FACTOR = 0.75f
    private const val CASING_DETAIL_FACTOR = 1.35f

    fun clampBaseWidth(width: Float?): Float {
        val raw = width ?: DEFAULT_WIDTH
        return if (raw.isFinite()) raw.coerceIn(MIN_WIDTH, MAX_WIDTH) else DEFAULT_WIDTH
    }

    fun scaledWidth(baseWidth: Float?, mapZoom: Float): Float {
        val w15 = clampBaseWidth(baseWidth)
        val w11 = (w15 * REGIONAL_FACTOR).coerceIn(1f, w15)
        val w6 = (w15 * OVERVIEW_FACTOR).coerceAtLeast(MIN_OVERVIEW_WIDTH).coerceAtMost(w11)
        val w19 = (w15 * DETAIL_FACTOR).coerceIn(w15, MAX_DETAIL_WIDTH)
        return interpolateStops(mapZoom, w6, w11, w15, w19)
    }

    fun scaledCasingWidth(
        baseWidth: Float?,
        mapZoom: Float,
        baseCasingDelta: Float = 3f,
    ): Float {
        val delta = if (baseCasingDelta.isFinite()) baseCasingDelta.coerceAtLeast(0f) else 0f
        val w15 = clampBaseWidth(baseWidth)
        val w11 = (w15 * REGIONAL_FACTOR).coerceIn(1f, w15)
        val w6 = (w15 * OVERVIEW_FACTOR).coerceAtLeast(MIN_OVERVIEW_WIDTH).coerceAtMost(w11)
        val w19 = (w15 * DETAIL_FACTOR).coerceIn(w15, MAX_DETAIL_WIDTH)
        return interpolateStops(
            mapZoom,
            w6 + delta * CASING_OVERVIEW_FACTOR,
            w11 + delta * CASING_REGIONAL_FACTOR,
            w15 + delta,
            w19 + delta * CASING_DETAIL_FACTOR,
        )
    }

    fun widthStops(baseWidth: Float?): List<Pair<Float, Float>> {
        val w15 = clampBaseWidth(baseWidth)
        val w11 = (w15 * REGIONAL_FACTOR).coerceIn(1f, w15)
        val w6 = (w15 * OVERVIEW_FACTOR).coerceAtLeast(MIN_OVERVIEW_WIDTH).coerceAtMost(w11)
        val w19 = (w15 * DETAIL_FACTOR).coerceIn(w15, MAX_DETAIL_WIDTH)
        return listOf(
            OVERVIEW_ZOOM to w6,
            REGIONAL_ZOOM to w11,
            REF_ZOOM to w15,
            DETAIL_ZOOM to w19,
        )
    }

    fun casingWidthStops(baseWidth: Float?, baseCasingDelta: Float = 3f): List<Pair<Float, Float>> {
        val delta = if (baseCasingDelta.isFinite()) baseCasingDelta.coerceAtLeast(0f) else 0f
        val line = widthStops(baseWidth)
        return listOf(
            line[0].first to line[0].second + delta * CASING_OVERVIEW_FACTOR,
            line[1].first to line[1].second + delta * CASING_REGIONAL_FACTOR,
            line[2].first to line[2].second + delta,
            line[3].first to line[3].second + delta * CASING_DETAIL_FACTOR,
        )
    }

    private fun interpolateStops(
        zoom: Float,
        v6: Float,
        v11: Float,
        v15: Float,
        v19: Float,
    ): Float {
        if (!zoom.isFinite()) return v15
        return when {
            zoom <= OVERVIEW_ZOOM -> v6
            zoom <= REGIONAL_ZOOM -> lerp(v6, v11, (zoom - OVERVIEW_ZOOM) / (REGIONAL_ZOOM - OVERVIEW_ZOOM))
            zoom <= REF_ZOOM -> lerp(v11, v15, (zoom - REGIONAL_ZOOM) / (REF_ZOOM - REGIONAL_ZOOM))
            zoom <= DETAIL_ZOOM -> lerp(v15, v19, (zoom - REF_ZOOM) / (DETAIL_ZOOM - REF_ZOOM))
            else -> v19
        }
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
