package io.github.saltmango.navbeam.dash.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class PrefetchProgress(
    val isDownloading: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0
) {
    val percentage: Int get() = if (total > 0) ((completed.toFloat() / total) * 100).coerceIn(0f, 100f).toInt() else 100
}

/**
 * Asynchronous map tile provider backed by [TileCache] (memory + disk cache).
 *
 * While riding, the process is bound to the dash Wi-Fi (no internet), so tiles must
 * come from cache — [prefetch] and [prefetchRoute] populate it while internet is still
 * reachable. Cache misses fetch through whichever network has connectivity, rate-limited
 * asynchronously via coroutine [delay] under a [Mutex].
 */
class TileProvider(
    context: Context,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val cache: TileCache = TileCache(context, timeSource),
) {
    private val _prefetchProgress = MutableStateFlow(PrefetchProgress())
    val prefetchProgress: StateFlow<PrefetchProgress> = _prefetchProgress.asStateFlow()

    companion object {
        private const val TAG = "TileProvider"
        private const val MAX_TILE_BYTES = 2 * 1024 * 1024
        private const val URL_TEMPLATE =
            "https://mt1.google.com/vt/lyrs=m,traffic&hl=en&z=%d&x=%d&y=%d"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        private const val MAX_PREFETCH_TILES = 600
        private const val MIN_FETCH_GAP_MS = 60L
    }

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val inflight = ConcurrentHashMap.newKeySet<String>()
    private val rateLimitMutex = Mutex()
    private var lastFetchAt = 0L

    /** Non-blocking: returns the cached tile, else kicks off async load. */
    fun get(z: Int, x: Int, y: Int): Bitmap? {
        val max = 1 shl z
        if (y < 0 || y >= max) return null
        val xw = ((x % max) + max) % max
        val key = "$z/$xw/$y"

        val memBmp = cache.getMemory(key)
        val isStale = cache.isStale(key)

        if (memBmp != null && !isStale) return memBmp

        if (inflight.add(key)) {
            scope.launch(dispatchers.io) {
                try {
                    val hasNet = internetNetwork() != null
                    val raw = if (hasNet && (isStale || !cache.existsOnDisk(key))) {
                        fetchKey(z, xw, y, key)
                    } else {
                        cache.loadDisk(key)?.also { cache.putMemory(key, it) }
                            ?: if (hasNet) fetchKey(z, xw, y, key) else null
                    }
                    if (raw != null) cache.putMemory(key, raw)
                } finally {
                    inflight.remove(key)
                }
            }
        }
        return memBmp ?: cache.loadDisk(key)
    }

    /**
     * Memory-cache-only peek — render-thread safe and never triggers a load. Used by the
     * renderer to substitute a cached neighbouring-zoom tile while the exact one loads.
     */
    fun getCached(z: Int, x: Int, y: Int): Bitmap? {
        val max = 1 shl z
        if (y < 0 || y >= max) return null
        val xw = ((x % max) + max) % max
        return cache.getMemory("$z/$xw/$y")
    }

    /** Warm a single zoom level around a point right now (e.g. right after the rider zooms). */
    fun prefetchZoom(lat: Double, lng: Double, z: Int, radius: Int = 2) {
        if (z < 0) return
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
                if (count > MAX_PREFETCH_TILES) break
            }
            AppLog.i(TAG) { "Prefetch (point) done — ~$count tiles ensured" }
        }
    }

    /** Prefetch tiles along the actual route polyline so offline riding has coverage. */
    fun prefetchRoute(route: List<GeoPoint>) {
        if (route.size < 2) return
        scope.launch(dispatchers.io) {
            val hasNet = internetNetwork() != null
            if (!hasNet) {
                _prefetchProgress.value = PrefetchProgress(isDownloading = false, completed = 0, total = 0)
                return@launch
            }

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
                    if (requiredTiles.size >= MAX_PREFETCH_TILES) break
                }
                if (requiredTiles.size >= MAX_PREFETCH_TILES) break
            }

            val total = requiredTiles.size
            if (total == 0) {
                _prefetchProgress.value = PrefetchProgress(isDownloading = false, completed = 0, total = 0)
                return@launch
            }

            var completed = 0
            val toFetch = ArrayList<Triple<Int, Int, Int>>()
            for (tile in requiredTiles) {
                val (z, x, y) = tile
                val key = "$z/$x/$y"
                if (cache.hasFreshDisk(key)) {
                    completed++
                } else {
                    toFetch.add(tile)
                }
            }

            _prefetchProgress.value = PrefetchProgress(
                isDownloading = toFetch.isNotEmpty(),
                completed = completed,
                total = total
            )

            var fetchedCount = 0
            for (tile in toFetch) {
                val (z, x, y) = tile
                val key = "$z/$x/$y"
                fetchKey(z, x, y, key)
                completed++
                fetchedCount++
                _prefetchProgress.value = PrefetchProgress(
                    isDownloading = true,
                    completed = completed,
                    total = total
                )
            }

            _prefetchProgress.value = PrefetchProgress(
                isDownloading = false,
                completed = total,
                total = total
            )
            AppLog.i(TAG) { "Prefetch (route) done — $total tiles ensured ($fetchedCount newly fetched)" }
        }
    }

    private suspend fun prefetchAround(lat: Double, lng: Double, z: Int, radius: Int): Int {
        val cx = Mercator.lngToTileX(lng, z).toInt()
        val cy = Mercator.latToTileY(lat, z).toInt()
        var n = 0
        for (dx in -radius..radius) for (dy in -radius..radius) {
            val x = cx + dx
            val y = cy + dy
            if (y < 0 || y >= (1 shl z)) continue
            val key = "$z/$x/$y"
            if (!cache.existsOnDisk(key)) {
                fetchKey(z, x, y, key)
                n++
            }
        }
        return n
    }

    private suspend fun fetchKey(z: Int, x: Int, y: Int, key: String): Bitmap? {
        val max = 1 shl z
        if (y < 0 || y >= max) return null

        rateLimitMutex.withLock {
            val now = timeSource.wallTimeMs()
            val wait = MIN_FETCH_GAP_MS - (now - lastFetchAt)
            if (wait > 0) delay(wait)
            lastFetchAt = timeSource.wallTimeMs()
        }

        val net = internetNetwork()
        return try {
            val url = URL(URL_TEMPLATE.format(z, x, ((y % max) + max) % max))
            val conn = (net?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            if (conn.responseCode !in 200..299) {
                AppLog.w(TAG, "Tile $key HTTP ${conn.responseCode}")
                conn.disconnect()
                return null
            }
            if (conn.contentLengthLong > MAX_TILE_BYTES) {
                AppLog.w(TAG, "Tile $key oversized (${conn.contentLengthLong}B) — skipping")
                conn.disconnect()
                return null
            }
            val bytes = conn.inputStream.use { readBoundedTileBytes(it) }
            conn.disconnect()
            if (bytes == null) {
                AppLog.w(TAG, "Tile $key exceeded ${MAX_TILE_BYTES}B limit — skipping")
                return null
            }
            // Only cache a tile that actually decodes so truncated/error payloads never poison offline storage.
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bmp == null) {
                AppLog.w(TAG, "Tile $key decoded null (${bytes.size}B) — not caching")
                return null
            }
            cache.saveDiskAndMemory(key, bytes, bmp)
            bmp
        } catch (e: Exception) {
            AppLog.w(TAG, "Tile $key fetch failed: ${e.message}")
            null
        }
    }

    private fun readBoundedTileBytes(stream: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_TILE_BYTES) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    @Suppress("DEPRECATION")
    private fun internetNetwork(): Network? =
        cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } == true
        }
}
