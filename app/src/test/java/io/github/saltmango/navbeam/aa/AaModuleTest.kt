package io.github.saltmango.navbeam.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AaModuleTest {

    @Test
    fun `AaMargins forAspect trims only the longer axis`() {
        val margins = AaMargins.forAspect(codedW = 800, codedH = 480, targetW = 526, targetH = 300)
        assertTrue(margins.any)
        assertEquals(0, margins.marginW)
        assertTrue(margins.marginH > 0)
        val rect = margins.contentRect(800, 480)
        assertEquals(800, rect.w)
        assertEquals(0, rect.x)
        assertEquals(margins.marginH / 2, rect.y)
    }

    @Test
    fun `AaMargins handles zero target as NONE`() {
        assertFalse(AaMargins.forAspect(800, 480, 0, 300).any)
        assertFalse(AaMargins.forAspect(800, 480, 526, 0).any)
    }

    @Test
    fun `AaSessionConfig defaults are sane`() {
        val cfg = AaSessionConfig()
        assertEquals("127.0.0.1", cfg.host)
        assertEquals(5277, cfg.port)
        assertEquals(160, cfg.density)
        assertTrue(cfg.motorcycle)
        assertTrue(cfg.navChannel)
        assertTrue(cfg.mediaChannel)
        assertTrue(cfg.phoneChannel)
    }
}
