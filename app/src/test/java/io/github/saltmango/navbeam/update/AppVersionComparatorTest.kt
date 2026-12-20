package io.github.saltmango.navbeam.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionComparatorTest {

    @Test
    fun `normalizeVersion strips leading v prefix only when followed by digit`() {
        assertEquals("1.3.4", AppVersionComparator.normalizeVersion("v1.3.4"))
        assertEquals("2.0.0", AppVersionComparator.normalizeVersion(" V2.0.0 "))
        assertEquals("1.3.4", AppVersionComparator.normalizeVersion("1.3.4"))
        assertEquals("version-1", AppVersionComparator.normalizeVersion("version-1"))
    }

    @Test
    fun `isNewer compares semantic components numerically`() {
        assertTrue(AppVersionComparator.isNewer("v1.3.5", "1.3.4"))
        assertTrue(AppVersionComparator.isNewer("v1.10.0", "1.9.0"))
        assertTrue(AppVersionComparator.isNewer("2.0", "1.9.9"))
        assertTrue(AppVersionComparator.isNewer("1.3.4.1", "1.3.4"))
        assertFalse(AppVersionComparator.isNewer("v1.3.4", "1.3.4"))
        assertFalse(AppVersionComparator.isNewer("v1.3.0", "1.3"))
        assertFalse(AppVersionComparator.isNewer("1.3.3", "1.3.4"))
    }

    @Test
    fun `prerelease ordering treats stable release as newer than prerelease`() {
        assertTrue(AppVersionComparator.isNewer("1.4.0", "1.4.0-rc.1"))
        assertFalse(AppVersionComparator.isNewer("1.4.0-rc.1", "1.4.0"))
        assertTrue(AppVersionComparator.isNewer("1.4.0-beta.2", "1.4.0-beta.1"))
        assertTrue(AppVersionComparator.isNewer("1.4.0-rc.1", "1.4.0-beta.9"))
        assertFalse(AppVersionComparator.isNewer("1.3.4+build123", "1.3.4"))
    }
}
