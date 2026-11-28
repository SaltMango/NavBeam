package io.github.saltmango.navbeam.dash.render

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.TimeSource
import java.io.File

/**
 * Two-tier (RAM LruCache + disk PNG) map tile cache separated from network tile fetching.
 *
 * The RAM budget scales to ~1/5 of app heap (clamped to 48-128 MB) so the current zoom plus
 * neighboring zoom levels remain resident for smooth ancestor/child tile fallbacks.
 */
class TileCache(
    context: Context,
    private val timeSource: TimeSource = AndroidTimeSource,
) {
    companion object {
        private const val CACHE_DIR_NAME = "tiles_gmaps_traffic_v1"
        const val TILE_MAX_AGE_MS = 5 * 60 * 1000L

        private fun memoryCacheBytes(ctx: Context): Int {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val heapBytes = am.memoryClass.toLong() * 1024L * 1024L
            return (heapBytes / 5L).coerceIn(48L * 1024 * 1024, 128L * 1024 * 1024).toInt()
        }
    }

    private val diskDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
    private val memory = object : LruCache<String, Bitmap>(memoryCacheBytes(context)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun getMemory(key: String): Bitmap? = memory.get(key)

    fun putMemory(key: String, bitmap: Bitmap) {
        memory.put(key, bitmap)
    }

    fun diskFile(key: String): File = File(diskDir, key.replace('/', '_') + ".png")

    fun isStale(key: String): Boolean {
        val file = diskFile(key)
        return file.exists() && (timeSource.wallTimeMs() - file.lastModified() > TILE_MAX_AGE_MS)
    }

    fun hasFreshDisk(key: String): Boolean {
        val file = diskFile(key)
        return file.exists() && (timeSource.wallTimeMs() - file.lastModified() <= TILE_MAX_AGE_MS)
    }

    fun existsOnDisk(key: String): Boolean = diskFile(key).exists()

    fun loadDisk(key: String): Bitmap? {
        val f = diskFile(key)
        if (!f.exists()) return null
        return BitmapFactory.decodeFile(f.absolutePath)
    }

    fun saveDiskAndMemory(key: String, bytes: ByteArray, bitmap: Bitmap) {
        diskFile(key).writeBytes(bytes)
        memory.put(key, bitmap)
    }
}
