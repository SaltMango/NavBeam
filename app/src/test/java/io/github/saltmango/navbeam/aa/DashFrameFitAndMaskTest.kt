package io.github.saltmango.navbeam.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashFrameFitAndMaskTest {

    private val fullContent = RectPx(0, 0, AaVideo.WIDTH, AaVideo.HEIGHT)

    @Test
    fun `factory defaults produce zero fit problems`() {
        val navMapping = DashFrameFit.mappingOf(AaFitDefaults.DEFAULT_NAV_FIT, fullContent)
        assertTrue(DashFrameFit.problems(navMapping, AaVideo.WIDTH, AaVideo.HEIGHT).isEmpty())

        val appsMapping = DashFrameFit.mappingOf(AaFitDefaults.DEFAULT_APPS_FIT, fullContent)
        assertTrue(DashFrameFit.problems(appsMapping, AaVideo.WIDTH, AaVideo.HEIGHT).isEmpty())
    }

    @Test
    fun `wholeVisible fits inside dash dome without distortion`() {
        val mapping = DashFrameFit.wholeVisible(fullContent)
        assertTrue(mapping.dest.x >= 0)
        assertTrue(mapping.dest.y >= 0)
        assertTrue(mapping.dest.right <= DashGlass.FRAME_W)
        assertTrue(mapping.dest.bottom <= DashGlass.FRAME_H)
        assertTrue(DashFrameFit.problems(mapping, AaVideo.WIDTH, AaVideo.HEIGHT).isEmpty())
        assertTrue(DashGlass.visibleFraction(mapping.dest) > 0.8)
    }

    @Test
    fun `cropAt detects pastEdge when shifted past content bounds and keeps valid mapping when touching`() {
        val negativeOrigin = DashFrameFit.cropAt(fullContent, 70, -40, 20)
        assertTrue(negativeOrigin.pastEdge)
        assertTrue(DashFrameFit.problems(negativeOrigin, AaVideo.WIDTH, AaVideo.HEIGHT).isEmpty())

        val offFrame = DashFrameFit.Mapping(
            source = RectPx(-500, -500, 100, 100),
            dest = RectPx(0, 0, DashGlass.FRAME_W, DashGlass.FRAME_H),
            pastEdge = true,
        )
        val issues = DashFrameFit.problems(offFrame, AaVideo.WIDTH, AaVideo.HEIGHT)
        assertTrue(DashFrameFit.Problem.SOURCE_OUTSIDE_FRAME in issues)
        assertTrue(DashFrameFit.Problem.DISTORTED in issues)
    }

    @Test
    fun `moved shifts dest within dash frame bounds`() {
        val base = DashFrameFit.wholeVisible(fullContent)
        val shifted = DashFrameFit.moved(base, dx = 150, dy = -150)
        assertTrue(shifted.dest.right <= DashGlass.FRAME_W)
        assertTrue(shifted.dest.y >= 0)
        assertFalse(shifted.dest == base.dest)
    }

    @Test
    fun `DashMask projects glass bubble and cover bands into canvas coordinates`() {
        val mapping = DashFrameFit.mappingOf(
            AaFitDefaults.DEFAULT_NAV_FIT.copy(cover = DashFrameFit.Cover(top = 20, bottom = 10)),
            fullContent,
        )
        val mask = DashMask.of(mapping, AaVideo.WIDTH, AaVideo.HEIGHT, canvasW = 1000, canvasH = 600)
        assertNotNull(mask)
        mask!!
        assertEquals(2, mask.covers.size)
        assertTrue(mask.visible(mask.glass.cx, mask.glass.cy))
        assertTrue(mask.underBubble(mask.bubble.cx, mask.bubble.cy))
        assertFalse(mask.visible(5f, 5f))
    }
}
