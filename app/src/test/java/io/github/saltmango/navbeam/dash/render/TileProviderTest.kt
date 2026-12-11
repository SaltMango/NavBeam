package io.github.saltmango.navbeam.dash.render

import android.graphics.Bitmap
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.core.map.PrefetchProgress
import io.github.saltmango.navbeam.system.google_shared.GoogleTileSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class TileProviderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeTimeSource(var nowMs: Long = 1_700_000_000_000L) : TimeSource {
        override fun wallTimeMs(): Long = nowMs
        override fun monotonicNanos(): Long = nowMs * 1_000_000L
    }

    private fun testDispatchers(dispatcher: kotlinx.coroutines.CoroutineDispatcher) = object : AppDispatchers {
        override val main = dispatcher
        override val io = dispatcher
        override val default = dispatcher
        override val location = dispatcher
        override val rendering = dispatcher
        override val encoder = dispatcher
        override val networking = dispatcher
    }

    private class FakeTileSource(var online: Boolean = true) : TileSource {
        override val keyPrefix: String = GoogleTileSource.KEY_PREFIX
        var loadCalls = 0

        override fun isStale(cache: TileCache, key: String) = cache.isStale(key)
        override fun isRouteTileReady(cache: TileCache, key: String, persistent: Boolean) =
            if (persistent) cache.pinTile(key) else cache.hasFreshDisk(key)

        override fun canPrefetchRoute(): Boolean = online

        override suspend fun load(
            cache: TileCache,
            z: Int,
            x: Int,
            y: Int,
            key: String,
            persistent: Boolean,
        ): Bitmap? {
            loadCalls++
            cache.saveDiskBytes(key, ByteArray(16) { 1 }, persistent = persistent)
            return null
        }

        override suspend fun loadVisible(cache: TileCache, z: Int, x: Int, y: Int, key: String): Bitmap? = null
    }

    @Test
    fun buildTileKey_namespacesCustomPrefixesSeparatelyFromGoogleModes() {
        val gKey = TileProvider.buildTileKey(GoogleTileSource.KEY_PREFIX, 15, 23456, 15123)
        val rKey = TileProvider.buildTileKey(GoogleTileSource.KEY_PREFIX, 15, 23456, 15123)
        val otherKey = TileProvider.buildTileKey("other/", 15, 23456, 15123)

        assertEquals("15/23456/15123", gKey)
        assertEquals(gKey, rKey)
        assertEquals("other/15/23456/15123", otherKey)
        assertNotEquals(gKey, otherKey)
    }

    @Test
    fun buildTileKey_wrapsNegativeAndOverflowTileX() {
        assertEquals("other/2/3/1", TileProvider.buildTileKey("other/", 2, -1, 1))
        assertEquals("2/0/1", TileProvider.buildTileKey(GoogleTileSource.KEY_PREFIX, 2, 4, 1))
    }

    @Test
    fun maxRoutePrefetchTiles_supportsLongCorridors() {
        assertEquals(2400, TileProvider.MAX_ROUTE_PREFETCH_TILES)
    }

    @Test
    fun persistentPrefetchRoute_bypassesFiveMinuteTtl_whileEphemeralPrefetchRefreshesStaleTiles() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(dispatcher)
        val time = FakeTimeSource()
        val cache = TileCache(timeSource = time, diskDir = tempFolder.newFolder("tiles"))
        val source = FakeTileSource(online = true)
        var lastProgress = PrefetchProgress()
        val provider = TileProvider(this, dispatchers, cache, source) { lastProgress = it }
        val route = listOf(GeoPoint(12.9716, 77.5946), GeoPoint(12.9720, 77.5950))

        // First persistent prefetch downloads corridor tiles into saved/.
        provider.prefetchRoute(route, persistent = true)
        advanceUntilIdle()
        val initialLoads = source.loadCalls
        assertTrue(initialLoads > 0)
        assertEquals(initialLoads, lastProgress.total)
        assertEquals(initialLoads, lastProgress.completed)
        assertFalse(lastProgress.isDownloading)

        // Advance well past 5 minutes and re-run persistent prefetch: zero re-fetches.
        time.nowMs += TileCache.TILE_MAX_AGE_MS + 60_000L
        source.loadCalls = 0
        provider.prefetchRoute(route, persistent = true)
        advanceUntilIdle()
        assertEquals(0, source.loadCalls)
        assertEquals(initialLoads, lastProgress.completed)

        // An unpinned ephemeral route on another coordinate refreshes after TTL expiry.
        val otherRoute = listOf(GeoPoint(13.0827, 80.2707), GeoPoint(13.0830, 80.2710))
        source.loadCalls = 0
        provider.prefetchRoute(otherRoute, persistent = false)
        advanceUntilIdle()
        val ephemeralLoads = source.loadCalls
        assertTrue(ephemeralLoads > 0)

        time.nowMs += TileCache.TILE_MAX_AGE_MS + 60_000L
        source.loadCalls = 0
        provider.prefetchRoute(otherRoute, persistent = false)
        advanceUntilIdle()
        assertEquals(ephemeralLoads, source.loadCalls)
    }

    @Test
    fun persistentPrefetchRoute_whenOffline_promotesCachedEphemeralTilesToPinned() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(dispatcher)
        val time = FakeTimeSource()
        val cache = TileCache(timeSource = time, diskDir = tempFolder.newFolder("tiles"))
        val source = FakeTileSource(online = true)
        val provider = TileProvider(this, dispatchers, cache, source) {}
        val route = listOf(GeoPoint(12.9716, 77.5946), GeoPoint(12.9720, 77.5950))

        provider.prefetchRoute(route, persistent = false)
        advanceUntilIdle()
        assertEquals(0, cache.cacheStats().pinnedCount)
        assertTrue(cache.cacheStats().ephemeralCount > 0)

        // Go offline and explicitly save the route offline -> promotes existing tiles without network calls.
        source.online = false
        source.loadCalls = 0
        time.nowMs += TileCache.TILE_MAX_AGE_MS + 60_000L
        provider.prefetchRoute(route, persistent = true)
        advanceUntilIdle()

        assertEquals(0, source.loadCalls)
        assertEquals(0, cache.cacheStats().ephemeralCount)
        assertTrue(cache.cacheStats().pinnedCount > 0)
    }

    @Test
    fun get_invokesOnTileLoadedWhenVisibleTileLoads() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(dispatcher)
        val cache = TileCache(timeSource = FakeTimeSource(), diskDir = tempFolder.newFolder("tiles"))
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val dummyBitmap = unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, Bitmap::class.java) as Bitmap
        var visibleLoads = 0
        var nextResult: Bitmap? = dummyBitmap
        val source = object : TileSource {
            override val keyPrefix = GoogleTileSource.KEY_PREFIX
            override fun isStale(cache: TileCache, key: String) = false
            override fun isRouteTileReady(cache: TileCache, key: String, persistent: Boolean) = true
            override fun canPrefetchRoute() = true
            override suspend fun load(cache: TileCache, z: Int, x: Int, y: Int, key: String, persistent: Boolean) = null
            override suspend fun loadVisible(cache: TileCache, z: Int, x: Int, y: Int, key: String): Bitmap? {
                visibleLoads++
                return nextResult
            }
        }
        var tileLoadedCalls = 0
        val provider = TileProvider(
            scope = this,
            dispatchers = dispatchers,
            cache = cache,
            source = source,
            onTileLoaded = { tileLoadedCalls++ },
        ) {}

        // Concurrent calls while in-flight deduplicate to one loadVisible and one onTileLoaded.
        provider.get(15, 23456, 15123)
        provider.get(15, 23456, 15123)
        advanceUntilIdle()
        assertEquals(1, visibleLoads)
        assertEquals(1, tileLoadedCalls)

        // Null result (e.g. offline/404) does not fire onTileLoaded.
        nextResult = null
        provider.get(15, 23456, 15124)
        advanceUntilIdle()
        assertEquals(2, visibleLoads)
        assertEquals(1, tileLoadedCalls)
    }

    @Test
    fun prefetchRoute_yieldsUntilInflightVisibleTileFinishes() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(dispatcher)
        val cache = TileCache(timeSource = FakeTimeSource(), diskDir = tempFolder.newFolder("tiles"))
        val visibleGate = CompletableDeferred<Unit>()
        var prefetchLoads = 0
        val source = object : TileSource {
            override val keyPrefix = GoogleTileSource.KEY_PREFIX
            override fun isStale(cache: TileCache, key: String) = false
            override fun isRouteTileReady(cache: TileCache, key: String, persistent: Boolean) = false
            override fun canPrefetchRoute() = true
            override suspend fun load(
                cache: TileCache,
                z: Int,
                x: Int,
                y: Int,
                key: String,
                persistent: Boolean,
            ): Bitmap? {
                prefetchLoads++
                return null
            }

            override suspend fun loadVisible(cache: TileCache, z: Int, x: Int, y: Int, key: String): Bitmap? {
                visibleGate.await()
                return null
            }
        }
        val provider = TileProvider(this, dispatchers, cache, source) {}
        val route = listOf(GeoPoint(12.9716, 77.5946), GeoPoint(12.9720, 77.5950))

        provider.get(15, 23456, 15123)
        runCurrent()

        provider.prefetchRoute(route, persistent = false)
        runCurrent()
        assertEquals(0, prefetchLoads)

        visibleGate.complete(Unit)
        advanceUntilIdle()
        assertTrue(prefetchLoads > 0)
    }
}
