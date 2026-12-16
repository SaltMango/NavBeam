package io.github.saltmango.navbeam.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteFlowArrowsTest {

    @Test
    fun routeFlowFrameIndex_advancesMonotonicallyAcrossCycleAndWraps() {
        val frames = 16
        val cycleMs = 960L
        assertEquals(0, routeFlowFrameIndex(0L, frames, cycleMs))
        assertEquals(1, routeFlowFrameIndex(60L, frames, cycleMs))
        assertEquals(8, routeFlowFrameIndex(480L, frames, cycleMs))
        assertEquals(15, routeFlowFrameIndex(959L, frames, cycleMs))
        assertEquals(0, routeFlowFrameIndex(960L, frames, cycleMs))
        assertEquals(0, routeFlowFrameIndex(1_920L, frames, cycleMs))
    }

    @Test
    fun routeFlowFrameIndex_handlesNegativeElapsedAndDegenerateArgs() {
        assertEquals(15, routeFlowFrameIndex(-1L, frameCount = 16, cycleMs = 960L))
        assertEquals(0, routeFlowFrameIndex(500L, frameCount = 1, cycleMs = 960L))
        assertEquals(0, routeFlowFrameIndex(500L, frameCount = 16, cycleMs = 0L))
    }

    @Test
    fun routeFlowPhaseOffset_normalizesAndWraps() {
        assertEquals(0f, routeFlowPhaseOffset(0, 16), 1e-6f)
        assertEquals(0.25f, routeFlowPhaseOffset(4, 16), 1e-6f)
        assertEquals(0.5f, routeFlowPhaseOffset(8, 16), 1e-6f)
        assertEquals(0f, routeFlowPhaseOffset(16, 16), 1e-6f)
        assertEquals(0.75f, routeFlowPhaseOffset(-4, 16), 1e-6f)
    }

    @Test
    fun googleRouteChevronsPointDownwardAndAdvanceForwardAlongTile() {
        val frame0 = googleRouteChevronChevrons(frameIndex = 0, frameCount = 16)
        val frame4 = googleRouteChevronChevrons(frameIndex = 4, frameCount = 16)
        assertEquals(3, frame0.size)
        // Downward (+y) points start -> end in Google TextureStyle.
        assertTrue(frame0[1].tipY > frame0[1].startY)
        assertTrue(frame4[1].tipY > frame0[1].tipY)
        // Tile seam wraps across [0, height) continuously.
        assertEquals(frame0[1].tipY + GOOGLE_ROUTE_TILE_HEIGHT, frame0[2].tipY, 1e-4f)
    }

    @Test
    fun osmPatternChevronsPointRightwardAdvanceForwardAndUsePowerOfTwoTile() {
        assertEquals(0, Integer.bitCount(OSM_PATTERN_TILE_WIDTH) - 1)
        assertEquals(0, Integer.bitCount(OSM_PATTERN_TILE_HEIGHT) - 1)
        val frame0 = osmRoutePatternChevrons(frameIndex = 0, frameCount = 16)
        val frame4 = osmRoutePatternChevrons(frameIndex = 4, frameCount = 16)
        assertEquals(3, frame0.size)
        // Rightward (+x) points start -> end in MapLibre line-pattern.
        assertTrue(frame0[1].tipX > frame0[1].startX)
        assertTrue(frame4[1].tipX > frame0[1].tipX)
        assertEquals(frame0[1].tipX + OSM_PATTERN_TILE_WIDTH, frame0[2].tipX, 1e-4f)
        assertEquals("route-flow-0", osmFlowFrameId(0))
        assertEquals("route-flow-15", osmFlowFrameId(15))
    }
}
