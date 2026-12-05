package io.github.saltmango.navbeam.ui.components

import io.github.saltmango.navbeam.system.osm.hudHalfWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OsmViewportMathTest {
    @Test
    fun circleFitsBothPillCornersInBezelSafeArea() {
        val halfWidth = hudHalfWidth(800, 480, 50f, 77f, circle = true)
        assertEquals(232f * 232f, halfWidth * halfWidth + 190f * 190f, 0.03f)
        assertTrue(halfWidth < hudHalfWidth(800, 480, 50f, 77f, circle = false))
        assertEquals(0f, hudHalfWidth(480, 480, 0f, 20f, circle = true), 0f)
    }
}
