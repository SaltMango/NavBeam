package io.github.saltmango.navbeam.core.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashCircleGeometryTest {

    @Test
    fun `k1g 526x300 circle geometry spans full width top dome instead of inner 300x300 circle`() {
        val geom = dashCircleGeometry(526, 300)
        assertTrue(geom.isTopDome)
        assertEquals(263f, geom.centerX, 0.01f)
        assertEquals(263f, geom.centerY, 0.01f)
        assertEquals(263f, geom.radius, 0.01f)

        // Near bottom deck (y=260..294), almost the entire 526px width is usable (minus 8px margin -> ~255px half-width).
        val bottomHalf = hudHalfWidth(526, 300, top = 270f, bottom = 294f, circle = true)
        assertTrue("Expected wide dome chord at bottom deck, got $bottomHalf", bottomHalf > 250f)

        // At top arch (y=24..52), chord clears bezel cleanly while still fitting full ETA pill.
        val topHalf = hudHalfWidth(526, 300, top = 24f, bottom = 52f, circle = true)
        assertTrue("Expected top dome chord >= 85px half-width, got $topHalf", topHalf >= 85f && topHalf < 100f)
    }

    @Test
    fun `square circle profile keeps full centered circle and rectangle uses full half-width`() {
        val square = dashCircleGeometry(400, 400)
        assertFalse(square.isTopDome)
        assertEquals(200f, square.centerX, 0.01f)
        assertEquals(200f, square.centerY, 0.01f)
        assertEquals(200f, square.radius, 0.01f)
        assertEquals(44f, square.topInset, 0.01f)
        assertEquals(44f, square.bottomInset, 0.01f)

        assertEquals(255f, hudHalfWidth(526, 300, top = 10f, bottom = 40f, circle = false), 0.01f)
    }
}
