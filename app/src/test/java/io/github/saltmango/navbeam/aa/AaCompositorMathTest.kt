package io.github.saltmango.navbeam.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AaCompositorMathTest {

    @Test
    fun `decide draws new frames immediately and repeats on tick nearest idle interval`() {
        assertEquals(AaTickAction.DRAW, AaCompositorMath.decide(newImage = true, sinceLastFrameMs = 0L, activeMs = 167L, idleMs = 250L))
        assertEquals(AaTickAction.WAIT, AaCompositorMath.decide(newImage = false, sinceLastFrameMs = 166L, activeMs = 167L, idleMs = 250L))
        // 2 * 167 + 167 = 501 >= 2 * 250 = 500 -> repeat at nearest tick
        assertEquals(AaTickAction.REPEAT, AaCompositorMath.decide(newImage = false, sinceLastFrameMs = 167L, activeMs = 167L, idleMs = 250L))
    }

    @Test
    fun `normalizedPace enforces minimum 1ms active and idle at least active`() {
        assertEquals(1L to 1L, AaCompositorMath.normalizedPace(0L, 0L))
        assertEquals(200L to 200L, AaCompositorMath.normalizedPace(200L, 100L))
        assertEquals(167L to 333L, AaCompositorMath.normalizedPace(167L, 333L))
    }

    @Test
    fun `texWindow and viewport map top-down pixels to bottom-left GL coordinates`() {
        val window = AaCompositorMath.texWindow(RectPx(x = 80, y = 48, w = 400, h = 240), frameW = 800, frameH = 480)
        assertEquals(0.1f, window.offsetU, 1e-4f)
        // source.bottom = 48 + 240 = 288 -> (480 - 288) / 480 = 192 / 480 = 0.4
        assertEquals(0.4f, window.offsetV, 1e-4f)
        assertEquals(0.5f, window.scaleU, 1e-4f)
        assertEquals(0.5f, window.scaleV, 1e-4f)

        val vp = AaCompositorMath.viewport(RectPx(x = 10, y = 20, w = 300, h = 180), frameH = 300)
        assertEquals(RectPx(x = 10, y = 100, w = 300, h = 180), vp)
    }

    @Test
    fun `coverRects omits empty bands and positions bands from bottom-left`() {
        val rects = AaCompositorMath.coverRects(
            cover = DashFrameFit.Cover(top = 12, bottom = 0, left = 24, right = 8),
            w = 526,
            h = 300,
        )
        assertEquals(
            listOf(
                RectPx(0, 288, 526, 12),
                RectPx(0, 0, 24, 300),
                RectPx(518, 0, 8, 300),
            ),
            rects,
        )
    }

    @Test
    fun `advanceVideoPts always increases integer stamp strictly`() {
        val (pts0, stamp0) = AaCompositorMath.advanceVideoPts(lastStampMs = -1L, ptsMs = 0.0, sinceLastFrameMs = 250L)
        assertEquals(0L, stamp0)
        assertEquals(0.0, pts0, 1e-6)

        val (pts1, stamp1) = AaCompositorMath.advanceVideoPts(lastStampMs = stamp0, ptsMs = pts0, sinceLastFrameMs = 167L)
        assertTrue(stamp1 > stamp0)
        assertEquals(167L, stamp1)
        assertEquals(167.0, pts1, 1e-6)

        val (_, stamp2) = AaCompositorMath.advanceVideoPts(lastStampMs = stamp1, ptsMs = 167.0, sinceLastFrameMs = 0L)
        assertEquals(168L, stamp2)
    }
}
