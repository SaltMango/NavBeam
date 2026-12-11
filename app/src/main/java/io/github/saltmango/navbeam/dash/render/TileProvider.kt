package io.github.saltmango.navbeam.dash.render

import android.graphics.Bitmap
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.PrefetchProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** Loads or refreshes tiles using the cache policy of one backend. */
internal interface TileSource : AutoCloseable {
    val keyPrefix: String
    fun isStale(cache: TileCache, key: String): Boolean
    fun isRouteTileReady(cache: TileCache, key: String, persistent: Boolean = false): Boolean
    fun canPrefetchRoute(): Boolean
    suspend fun load(
        cache: TileCache,
        z: Int,
        x: Int,
        y: Int,
        key: String,
        persistent: Boolean = false,
    ): Bitmap?
    suspend fun loadVisible(cache: TileCache, z: Int, x: Int, y: Int, key: String): Bitmap?
    override fun close() = Unit
}

/** Asynchronously fills the tile cache for one activation of a map renderer. */
internal class TileProvider(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val cache: TileCache,
    private val source: TileSource,
    private val onTileLoaded: () -> Unit = {},
    private val publishProgress: (PrefetchProgress) -> Unit,
) {
    companion object {
        private const val TAG = "TileProvider"
        private const val MAX_POINT_PREFETCH_TILES = 600
        internal const val MAX_ROUTE_PREFETCH_TILES = 2400

        internal fun buildTileKey(prefix: String, z: Int, x: Int, y: Int): String {
            val max = 1 shl z
            val xw = ((x % max) + max) % max
            return "$prefix$z/$xw/$y"
        }
    }

    private val inflight = ConcurrentHashMap.newKeySet<String>()
    private val visibleInflight = MutableStateFlow(0)

    private suspend fun awaitVisibleTiles() {
        if (visibleInflight.value > 0) {
            visibleInflight.first { it == 0 }
        }
    }

    /** Called from the render dispatcher so disk fallback stays off the UI thread. */
    fun get(z: Int, x: Int, y: Int): Bitmap? {
        if (!scope.isActive || z !in 0..22) return null
        val max = 1 shl z
        if (y !in 0 until max) return null
        val xw = ((x % max) + max) % max
        val key = buildTileKey(source.keyPrefix, z, xw, y)
        val memBmp = cache.getMemory(key)
        if (memBmp != null && !source.isStale(cache, key)) return memBmp

        if (inflight.add(key)) {
            visibleInflight.update { it + 1 }
            scope.launch(dispatchers.io) {
                source.loadVisible(cache, z, xw, y, key)?.let {
                    cache.putMemory(key, it)
                    onTileLoaded()
                }
            }.invokeOnCompletion {
                inflight.remove(key)
                visibleInflight.update { (it - 1).coerceAtLeast(0) }
            }
        }
        return memBmp ?: cache.loadDisk(key)
    }

    /** Cached neighbouring zooms can fill gaps while the exact tile loads. */
    fun getCached(z: Int, x: Int, y: Int): Bitmap? {
        if (z !in 0..22 || y !in 0 until (1 shl z)) return null
        return cache.getMemory(buildTileKey(source.keyPrefix, z, x, y))
    }

    /** Warm a single zoom level around a point right now (e.g. right after the rider zooms). */
    fun prefetchZoom(lat: Double, lng: Double, z: Int, radius: Int = 2) {
        if (z !in 0..22) return
        scope.launch(dispatchers.io) { prefetchAround(lat, lng, z, radius) }
    }

    /** Prefetch tiles around a point (and optionally a straight corridor) into disk. */
    fun prefetch(lat: Double, lng: Double, fromLat: Double? = null, fromLng: Double? = null) {
        scope.launch(dispatchers.io) {
            var count = 0
            for (z in 11..20) {
                val radius = if (z in 15..16) 2 else 1
                count += prefetchAround(lat, lng, z, radius)
                if (fromLat != null && fromLng != null) {
                    count += prefetchAround(fromLat, fromLng, z, radius)
                    if (z in 12..13) for (i in 1..8) {
                        val f = i / 9.0
                        count += prefetchAround(fromLat + (lat - fromLat) * f, fromLng + (lng - fromLng) * f, z, 1)
                    }
                }
                if (count > MAX_POINT_PREFETCH_TILES) break
            }
            cache.prune()
            AppLog.i(TAG) { "Prefetch (point) done — ~$count tiles ensured" }
        }
    }

    /** Prefetch tiles along the actual route polyline so offline riding has coverage. */
    fun prefetchRoute(route: List<GeoPoint>, persistent: Boolean = false) {
        if (route.size < 2) return
        scope.launch(dispatchers.io) {
            val requiredTiles = collectRouteTiles(route)
            val total = requiredTiles.size
            if (total == 0) {
                publishProgress(PrefetchProgress())
                return@launch
            }

            if (!source.canPrefetchRoute()) {
                if (persistent) {
                    for ((z, x, y) in requiredTiles) {
                        ensureActive()
                        source.isRouteTileReady(cache, buildTileKey(source.keyPrefix, z, x, y), persistent = true)
                    }
                    cache.prune()
                }
                publishProgress(PrefetchProgress())
                return@launch
            }

            try {
                var completed = 0
                val toFetch = ArrayList<Triple<Int, Int, Int>>()
                for (tile in requiredTiles) {
                    val (z, x, y) = tile
                    val key = buildTileKey(source.keyPrefix, z, x, y)
                    val readyOnDisk = source.isRouteTileReady(cache, key, persistent)
                    if (readyOnDisk) {
                        completed++
                    } else {
                        toFetch.add(tile)
                    }
                }

                publishProgress(PrefetchProgress(
                    isDownloading = toFetch.isNotEmpty(),
                    completed = completed,
                    total = total,
                ))

                var fetchedCount = 0
                for (tile in toFetch) {
                    val (z, x, y) = tile
                    val key = buildTileKey(source.keyPrefix, z, x, y)
                    awaitVisibleTiles()
                    ensureActive()
                    source.load(cache, z, x, y, key, persistent = persistent)
                    ensureActive()
                    completed++
                    fetchedCount++
                    publishProgress(PrefetchProgress(
                        isDownloading = true,
                        completed = completed,
                        total = total,
                    ))
                }

                publishProgress(PrefetchProgress(
                    isDownloading = false,
                    completed = total,
                    total = total,
                ))
                AppLog.i(TAG) { "Prefetch (route, persistent=$persistent) done — $total tiles ensured ($fetchedCount fetched)" }
            } finally {
                cache.prune()
            }
        }
    }

    private fun collectRouteTiles(route: List<GeoPoint>): LinkedHashSet<Triple<Int, Int, Int>> {
        val requiredTiles = LinkedHashSet<Triple<Int, Int, Int>>()
        for (z in 12..16) {
            val step = if (z >= 15) 1 else 3
            var i = 0
            while (i < route.size) {
                val p = route[i]
                val cx = Mercator.lngToTileX(p.lng, z).toInt()
                val cy = Mercator.latToTileY(p.lat, z).toInt()
                val r = if (z >= 15) 1 else 0
                for (dx in -r..r) for (dy in -r..r) {
                    val x = cx + dx
                    val y = cy + dy
                    val max = 1 shl z
                    if (y in 0 until max) {
                        val xw = ((x % max) + max) % max
                        requiredTiles.add(Triple(z, xw, y))
                    }
                }
                i += step
                if (requiredTiles.size >= MAX_ROUTE_PREFETCH_TILES) break
            }
            if (requiredTiles.size >= MAX_ROUTE_PREFETCH_TILES) break
        }
        return requiredTiles
    }

    private suspend fun prefetchAround(lat: Double, lng: Double, z: Int, radius: Int): Int {
        val cx = Mercator.lngToTileX(lng, z).toInt()
        val cy = Mercator.latToTileY(lat, z).toInt()
        var n = 0
        for (dx in -radius..radius) for (dy in -radius..radius) {
            val x = cx + dx
            val y = cy + dy
            if (y < 0 || y >= (1 shl z)) continue
            val key = buildTileKey(source.keyPrefix, z, x, y)
            if (!cache.existsOnDisk(key)) {
                val xw = ((x % (1 shl z)) + (1 shl z)) % (1 shl z)
                awaitVisibleTiles()
                currentCoroutineContext().ensureActive()
                source.load(cache, z, xw, y, key)
                n++
            }
        }
        return n
    }
}
