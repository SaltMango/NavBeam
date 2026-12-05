package io.github.saltmango.navbeam.core.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteWidthScaleTest {
    @Test
    fun scaledWidthMatchesExactStopsAndInterpolatesLinearly() {
        assertEquals(2.0f, RouteWidthScale.scaledWidth(8f, 4f), 0.001f)
        assertEquals(2.0f, RouteWidthScale.scaledWidth(8f, 6f), 0.001f)
        assertEquals(3.2f, RouteWidthScale.scaledWidth(8f, 8.5f), 0.001f)
        assertEquals(4.4f, RouteWidthScale.scaledWidth(8f, 11f), 0.001f)
        assertEquals(6.2f, RouteWidthScale.scaledWidth(8f, 13f), 0.001f)
        assertEquals(8.0f, RouteWidthScale.scaledWidth(8f, 15f), 0.001f)
        assertEquals(11.4f, RouteWidthScale.scaledWidth(8f, 17f), 0.001f)
        assertEquals(14.8f, RouteWidthScale.scaledWidth(8f, 19f), 0.001f)
        assertEquals(14.8f, RouteWidthScale.scaledWidth(8f, 22f), 0.001f)
    }

    @Test
    fun scaledWidthIncreasesMonotonicallyAcrossSliderAndEdgeInputs() {
        for (base in listOf(0f, 1f, 4f, 8f, 14f, 20f, 40f, 100f)) {
            val stops = RouteWidthScale.widthStops(base)
            assertEquals(listOf(6f, 11f, 15f, 19f), stops.map { it.first })
            for (i in 1 until stops.size) {
                assertTrue(
                    "Stop $i (${stops[i].second}) should be >= stop ${i - 1} (${stops[i - 1].second}) for base=$base",
                    stops[i].second >= stops[i - 1].second,
                )
            }
            var prev = RouteWidthScale.scaledWidth(base, 4f)
            for (z in 5..21) {
                val curr = RouteWidthScale.scaledWidth(base, z.toFloat())
                assertTrue("Width at z=$z ($curr) should be >= z=${z - 1} ($prev) for base=$base", curr >= prev)
                prev = curr
            }
        }
    }

    @Test
    fun scaledCasingWidthPreservesDeltaAtRefZoomAndStaysAboveLine() {
        assertEquals(11.0f, RouteWidthScale.scaledCasingWidth(8f, 15f, baseCasingDelta = 3f), 0.001f)
        assertEquals(14.0f, RouteWidthScale.scaledCasingWidth(8f, 15f, baseCasingDelta = 6f), 0.001f)
        assertEquals(3.5f, RouteWidthScale.scaledCasingWidth(8f, 6f, baseCasingDelta = 3f), 0.001f)
        assertEquals(5.0f, RouteWidthScale.scaledCasingWidth(8f, 6f, baseCasingDelta = 6f), 0.001f)
        for (z in 4..20) {
            val line = RouteWidthScale.scaledWidth(8f, z.toFloat())
            val casing = RouteWidthScale.scaledCasingWidth(8f, z.toFloat(), baseCasingDelta = 3f)
            assertTrue("Casing ($casing) must exceed line ($line) at z=$z", casing > line)
        }
    }

    @Test
    fun handlesNullAndNonFiniteInputsSafely() {
        assertEquals(8.0f, RouteWidthScale.scaledWidth(null, 15f), 0.001f)
        assertEquals(8.0f, RouteWidthScale.scaledWidth(Float.NaN, 15f), 0.001f)
        assertEquals(8.0f, RouteWidthScale.scaledWidth(Float.POSITIVE_INFINITY, 15f), 0.001f)
        assertEquals(8.0f, RouteWidthScale.scaledWidth(8f, Float.NaN), 0.001f)
        assertEquals(1.0f, RouteWidthScale.clampBaseWidth(-5f), 0.001f)
        assertEquals(40.0f, RouteWidthScale.clampBaseWidth(999f), 0.001f)
    }
}
