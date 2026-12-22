package io.github.saltmango.navbeam.ui.components

import io.github.saltmango.navbeam.core.map.hudHalfWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OsmViewportMathTest {
    @Test
    fun circleFitsBothPillCornersInBezelSafeArea() {
        val squareHalfWidth = hudHalfWidth(480, 480, 50f, 77f, circle = true)
        assertEquals(232f * 232f, squareHalfWidth * squareHalfWidth + 190f * 190f, 0.03f)
        assertTrue(squareHalfWidth < hudHalfWidth(480, 480, 50f, 77f, circle = false))
        assertEquals(0f, hudHalfWidth(480, 480, 0f, 20f, circle = true), 0f)

        val domeHalfWidth = hudHalfWidth(526, 300, 24f, 52f, circle = true)
        assertEquals(255f * 255f, domeHalfWidth * domeHalfWidth + 239f * 239f, 0.05f)
        assertTrue(domeHalfWidth < hudHalfWidth(526, 300, 24f, 52f, circle = false))
    }
}
