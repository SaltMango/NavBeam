package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.core.TimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TileCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeTimeSource(var nowMs: Long = 1_700_000_000_000L) : TimeSource {
        override fun wallTimeMs(): Long = nowMs
        override fun monotonicNanos(): Long = nowMs * 1_000_000L
    }

    @Test
    fun ephemeralTile_expiresAfterFiveMinutes_whilePinnedTile_bypassesTtl() {
        val time = FakeTimeSource()
        val cache = TileCache(timeSource = time, diskDir = tempFolder.newFolder("tiles"))
        val payload = byteArrayOf(1, 2, 3, 4)

        cache.saveDiskBytes("15/100/200", payload, persistent = false)
        cache.saveDiskBytes("15/100/201", payload, persistent = true)

        assertFalse(cache.isStale("15/100/200"))
        assertTrue(cache.hasFreshDisk("15/100/200"))
        assertTrue(cache.isPinned("15/100/201"))
        assertFalse(cache.isStale("15/100/201"))
        assertTrue(cache.hasFreshDisk("15/100/201"))

        // Advance well past the 5-minute traffic TTL (e.g. 24 hours).
        time.nowMs += 24L * 60L * 60L * 1000L

        assertTrue(cache.isStale("15/100/200"))
        assertFalse(cache.hasFreshDisk("15/100/200"))

        // Saved corridor tile ignores TTL indefinitely.
        assertFalse(cache.isStale("15/100/201"))
        assertTrue(cache.hasFreshDisk("15/100/201"))
        assertTrue(cache.existsOnDisk("15/100/201"))
    }

    @Test
    fun pinTile_promotesExistingEphemeralTileWithoutDuplicates() {
        val time = FakeTimeSource()
        val cache = TileCache(timeSource = time, diskDir = tempFolder.newFolder("tiles"))
        val payload = ByteArray(128) { it.toByte() }

        cache.saveDiskBytes("15/10/20", payload, persistent = false)
        assertTrue(cache.diskFile("15/10/20").exists())
        assertFalse(cache.isPinned("15/10/20"))

        time.nowMs += TileCache.TILE_MAX_AGE_MS + 60_000L
        assertTrue(cache.isStale("15/10/20"))

        assertTrue(cache.pinTile("15/10/20"))
        assertTrue(cache.isPinned("15/10/20"))
        assertFalse(cache.diskFile("15/10/20").exists())
        assertTrue(cache.pinnedFile("15/10/20").exists())
        assertFalse(cache.isStale("15/10/20"))
        assertTrue(cache.hasFreshDisk("15/10/20"))
        assertFalse(cache.pinTile("15/99/99"))
    }

    @Test
    fun prune_enforcesIndependentLruByteQuotasForEphemeralAndPinnedTiles() {
        val time = FakeTimeSource()
        val cache = TileCache(
            timeSource = time,
            diskDir = tempFolder.newFolder("tiles"),
            ephemeralMaxBytes = 250L,
            pinnedMaxBytes = 350L,
        )
        val tile100 = ByteArray(100) { 7 }

        // Write 4 ephemeral tiles (400B > 250B limit) at distinct timestamps.
        for (i in 1..4) {
            time.nowMs += 1_000L
            cache.saveDiskBytes("15/0/$i", tile100, persistent = false)
        }
        // Write 4 pinned corridor tiles (400B > 350B limit) at distinct timestamps.
        for (i in 1..4) {
            time.nowMs += 1_000L
            cache.saveDiskBytes("15/1/$i", tile100, persistent = true)
        }

        cache.prune()

        val stats = cache.cacheStats()
        assertEquals(200L, stats.ephemeralBytes)
        assertEquals(2, stats.ephemeralCount)
        assertFalse(cache.existsOnDisk("15/0/1"))
        assertFalse(cache.existsOnDisk("15/0/2"))
        assertTrue(cache.existsOnDisk("15/0/3"))
        assertTrue(cache.existsOnDisk("15/0/4"))

        assertEquals(300L, stats.pinnedBytes)
        assertEquals(3, stats.pinnedCount)
        assertFalse(cache.existsOnDisk("15/1/1"))
        assertTrue(cache.existsOnDisk("15/1/2"))
        assertTrue(cache.existsOnDisk("15/1/3"))
        assertTrue(cache.existsOnDisk("15/1/4"))
    }

    @Test
    fun isStale_servesFromInMemoryMetadataWithoutRestattingDisk() {
        val time = FakeTimeSource()
        val cache = TileCache(timeSource = time, diskDir = tempFolder.newFolder("tiles"))
        val key = "15/55/66"
        cache.saveDiskBytes(key, byteArrayOf(1, 2, 3), persistent = false)

        // Delete the underlying file directly to verify isStale/hasFreshDisk use in-memory metadata.
        assertTrue(cache.diskFile(key).delete())
        assertFalse(cache.isStale(key))
        assertTrue(cache.hasFreshDisk(key))

        time.nowMs += TileCache.TILE_MAX_AGE_MS + 1_000L
        assertTrue(cache.isStale(key))
        assertFalse(cache.hasFreshDisk(key))
    }
}
