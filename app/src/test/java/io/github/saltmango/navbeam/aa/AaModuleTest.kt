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
    fun `AaSessionConfig defaults match measured configuration`() {
        val cfg = AaSessionConfig()
        assertEquals("127.0.0.1", cfg.host)
        assertEquals(5277, cfg.port)
        assertEquals(AaFitDefaults.DEFAULT_DENSITY, cfg.density)
        assertEquals(180, cfg.density)
        assertTrue(cfg.motorcycle)
        assertTrue(cfg.navChannel)
        assertTrue(cfg.mediaChannel)
        assertTrue(cfg.phoneChannel)
        assertEquals(AaFitDefaults.DEFAULT_NAV_FIT, cfg.navFit)
        assertEquals(AaFitDefaults.DEFAULT_APPS_FIT, cfg.appsFit)
        assertEquals(AaInfoRingConfig.DEFAULT_SECONDS, cfg.infoRing.seconds)

        val aaConfig = cfg.toAaConfig()
        assertEquals(180, aaConfig.density)
        assertTrue(aaConfig.motorcycle)
        assertTrue(aaConfig.navigation)
        assertTrue(aaConfig.media)
        assertTrue(aaConfig.phone)
        assertFalse(aaConfig.touch)
        assertFalse(aaConfig.audio)
    }

    @Test
    fun `AaFitDefaults allowedDensity restricts to supported DPIs`() {
        assertEquals(180, AaFitDefaults.allowedDensity(180))
        assertEquals(200, AaFitDefaults.allowedDensity(200))
        assertEquals(220, AaFitDefaults.allowedDensity(220))
        assertEquals(180, AaFitDefaults.allowedDensity(120))
        assertEquals(180, AaFitDefaults.allowedDensity(160))
        assertEquals(180, AaFitDefaults.allowedDensity(240))
    }

    @Test
    fun `AaInfoRingConfig sanitized clamps seconds and masks bits`() {
        val dirty = AaInfoRingConfig(
            enabled = true,
            dataMask = AaRingData.ALL or (1 shl 20),
            seconds = 2,
        )
        val clean = dirty.sanitized()
        assertEquals(AaRingData.ALL, clean.dataMask)
        assertEquals(AaInfoRingConfig.MIN_SECONDS, clean.seconds)

        assertEquals(30, dirty.copy(seconds = 99).sanitized().seconds)
    }

    @Test
    fun `ServiceDiscoveryResponse and AaLog use NavBeam identifiers`() {
        assertEquals("NavBeamAA", AaLog.TAG)
        assertEquals("navbeam", ServiceDiscoveryResponse.vehicleIdOf(AaConfig(motorcycle = false)))
        assertEquals("navbeam-moto-1", ServiceDiscoveryResponse.vehicleIdOf(AaConfig(motorcycle = true)))
    }
}
