package io.github.saltmango.navbeam.system.google_shared

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.render.TileCache
import io.github.saltmango.navbeam.dash.render.TileSource
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class GoogleTileSource(context: Context, private val timeSource: TimeSource) : TileSource {
    companion object {
        internal const val KEY_PREFIX = ""
        const val TAG = "GoogleTileSource"
        const val MAX_TILE_BYTES = 2 * 1024 * 1024
        const val URL_TEMPLATE = "https://mt1.google.com/vt/lyrs=m,traffic&hl=en&z=%d&x=%d&y=%d"
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        const val MIN_FETCH_GAP_MS = 60L
    }

    override val keyPrefix = KEY_PREFIX
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val rateLimitMutex = Mutex()
    private var lastFetchAt = 0L

    override fun isStale(cache: TileCache, key: String) = cache.isStale(key)
    override fun isRouteTileReady(cache: TileCache, key: String, persistent: Boolean) =
        if (persistent) cache.pinTile(key) else cache.hasFreshDisk(key)
    override fun canPrefetchRoute() = internetNetwork() != null

    override suspend fun loadVisible(cache: TileCache, z: Int, x: Int, y: Int, key: String): Bitmap? {
        val hasNet = internetNetwork() != null
        return if (hasNet && (cache.isStale(key) || !cache.existsOnDisk(key))) {
            load(cache, z, x, y, key)
        } else {
            cache.loadDisk(key) ?: if (hasNet) load(cache, z, x, y, key) else null
        }
    }

    override suspend fun load(
        cache: TileCache,
        z: Int,
        x: Int,
        y: Int,
        key: String,
        persistent: Boolean,
    ): Bitmap? {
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
            try {
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                if (conn.responseCode !in 200..299) {
                    AppLog.w(TAG, "Tile $key HTTP ${conn.responseCode}")
                    return null
                }
                if (conn.contentLengthLong > MAX_TILE_BYTES) {
                    AppLog.w(TAG, "Tile $key oversized (${conn.contentLengthLong}B) — skipping")
                    return null
                }
                val bytes = conn.inputStream.use { readBoundedTileBytes(it) }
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
                cache.saveDiskAndMemory(key, bytes, bmp, persistent = persistent)
                bmp
            } finally {
                conn.disconnect()
            }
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
        cm?.allNetworks?.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } == true
        }
}
