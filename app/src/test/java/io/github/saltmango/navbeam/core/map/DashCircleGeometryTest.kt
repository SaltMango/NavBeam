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

    @Test
    fun `speed circle badge stays inside bottom-right bezel for dome, square, and rect displays`() {
        val dome = dashCircleGeometry(526, 300)
        val domeBadge = speedCircleBadgePlacement(526, 300, circle = true, bottomInset = dome.bottomInset)
        assertTrue("Expected dome badge on right half, got ${domeBadge.cx}", domeBadge.cx > 440f)
        val domeDist = kotlin.math.hypot(domeBadge.cx - dome.centerX, domeBadge.cy - dome.centerY) + domeBadge.radius
        assertTrue("Expected dome badge inside circle radius, got $domeDist", domeDist <= dome.radius - 4f)

        val square = dashCircleGeometry(400, 400)
        val sqBadge = speedCircleBadgePlacement(400, 400, circle = true, bottomInset = square.bottomInset)
        val sqDist = kotlin.math.hypot(sqBadge.cx - square.centerX, sqBadge.cy - square.centerY) + sqBadge.radius
        assertTrue("Expected square badge inside circle radius, got $sqDist", sqDist <= square.radius - 4f)

        val rectBadge = speedCircleBadgePlacement(526, 300, circle = false, bottomInset = 6f)
        assertEquals(526f - 8f - rectBadge.radius, rectBadge.cx, 0.01f)
        assertEquals(300f - 6f - 8f - rectBadge.radius, rectBadge.cy, 0.01f)
    }

    @Test
    fun `fuel range badge sits immediately left of speed circle without overlapping`() {
        val dome = dashCircleGeometry(526, 300)
        val speed = speedCircleBadgePlacement(526, 300, circle = true, bottomInset = dome.bottomInset)
        val fuelWithSpeed = fuelRangeBadgePlacement(
            width = 526,
            height = 300,
            circle = true,
            bottomInset = dome.bottomInset,
            pillWidth = 90f,
            hasSpeed = true,
        )
        assertTrue("Expected fuel right edge left of speed circle", fuelWithSpeed.right < speed.cx - speed.radius)
        assertEquals(speed.cy, (fuelWithSpeed.top + fuelWithSpeed.bottom) / 2f, 0.01f)

        val fuelSolo = fuelRangeBadgePlacement(
            width = 526,
            height = 300,
            circle = true,
            bottomInset = dome.bottomInset,
            pillWidth = 90f,
            hasSpeed = false,
        )
        assertTrue("Expected solo fuel badge tucked to the right side", fuelSolo.right > fuelWithSpeed.right)
    }

    @Test
    fun `incoming call card fits inside circular and rectangular displays`() {
        val dome = dashCircleGeometry(526, 300)
        val domeCard = incomingCallCardPlacement(526, 300, circle = true)
        assertTrue("Expected card wide enough for caller + buttons", (domeCard.right - domeCard.left) >= 240f)
        val topDist = kotlin.math.hypot(domeCard.right - dome.centerX, domeCard.top - dome.centerY)
        assertTrue("Expected card corner inside dome circle, got $topDist", topDist <= dome.radius - 4f)

        val square = dashCircleGeometry(400, 400)
        val sqCard = incomingCallCardPlacement(400, 400, circle = true)
        val sqDist = kotlin.math.hypot(sqCard.right - square.centerX, sqCard.top - square.centerY)
        assertTrue("Expected card corner inside square circle, got $sqDist", sqDist <= square.radius - 4f)

        val rectCard = incomingCallCardPlacement(526, 300, circle = false)
        assertEquals(263f, (rectCard.left + rectCard.right) / 2f, 0.01f)
    }
}
