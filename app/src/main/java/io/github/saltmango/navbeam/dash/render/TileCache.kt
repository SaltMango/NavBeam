package io.github.saltmango.navbeam.dash.render

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.TimeSource
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Two-tier (RAM LruCache + disk PNG) map tile cache separated from network tile fetching.
 *
 * Ephemeral riding tiles live directly in [diskDir] with a 5-minute traffic freshness TTL and an
 * LRU size quota. Explicitly saved corridor tiles live in a `saved/` subdirectory without TTL
 * expiry and under a larger persistent corridor quota.
 */
class TileCache internal constructor(
    private val timeSource: TimeSource = AndroidTimeSource,
    private val diskDir: File,
    maxMemoryBytes: Int = DEFAULT_MEMORY_CACHE_BYTES,
    private val ephemeralMaxBytes: Long = EPHEMERAL_MAX_BYTES,
    private val pinnedMaxBytes: Long = PINNED_MAX_BYTES,
) {
    constructor(
        context: Context,
        timeSource: TimeSource = AndroidTimeSource,
        diskDir: File = File(context.filesDir, CACHE_DIR_NAME),
        ephemeralMaxBytes: Long = EPHEMERAL_MAX_BYTES,
        pinnedMaxBytes: Long = PINNED_MAX_BYTES,
    ) : this(
        timeSource = timeSource,
        diskDir = diskDir,
        maxMemoryBytes = memoryCacheBytes(context),
        ephemeralMaxBytes = ephemeralMaxBytes,
        pinnedMaxBytes = pinnedMaxBytes,
    )

    data class CacheStats(
        val ephemeralBytes: Long,
        val ephemeralCount: Int,
        val pinnedBytes: Long,
        val pinnedCount: Int,
    )

    companion object {
        // Persist downloaded corridor tiles in filesDir so Android does not evict them mid-ride.
        private const val CACHE_DIR_NAME = "tiles_gmaps_traffic_v1"
        private const val PINNED_DIR_NAME = "saved"
        private const val DEFAULT_MEMORY_CACHE_BYTES = 48 * 1024 * 1024
        private const val PRUNE_EVERY_WRITES = 64
        const val TILE_MAX_AGE_MS = 5 * 60 * 1000L
        const val EPHEMERAL_MAX_BYTES = 128L * 1024L * 1024L
        const val PINNED_MAX_BYTES = 512L * 1024L * 1024L

        private fun memoryCacheBytes(ctx: Context): Int {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return DEFAULT_MEMORY_CACHE_BYTES
            val heapBytes = am.memoryClass.toLong() * 1024L * 1024L
            return (heapBytes / 5L).coerceIn(DEFAULT_MEMORY_CACHE_BYTES.toLong(), 128L * 1024 * 1024).toInt()
        }
    }

    private val pinnedDir = File(diskDir, PINNED_DIR_NAME)
    private val pruneLock = Any()
    private var writesSincePrune = 0

    private val memory = object : LruCache<String, Bitmap>(maxMemoryBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun getMemory(key: String): Bitmap? = memory.get(key)

    fun clearMemory() = memory.evictAll()

    fun putMemory(key: String, bitmap: Bitmap) {
        memory.put(key, bitmap)
    }

    private fun safeFileName(key: String): String = key.replace('/', '_') + ".png"

    fun diskFile(key: String): File = File(diskDir, safeFileName(key))

    fun pinnedFile(key: String): File = File(pinnedDir, safeFileName(key))

    fun isPinned(key: String): Boolean = pinnedFile(key).exists()

    fun isStale(key: String): Boolean {
        if (pinnedFile(key).exists()) return false
        val file = diskFile(key)
        return file.exists() && (timeSource.wallTimeMs() - file.lastModified() > TILE_MAX_AGE_MS)
    }

    fun hasFreshDisk(key: String): Boolean {
        if (pinnedFile(key).exists()) return true
        val file = diskFile(key)
        return file.exists() && (timeSource.wallTimeMs() - file.lastModified() <= TILE_MAX_AGE_MS)
    }

    fun existsOnDisk(key: String): Boolean = pinnedFile(key).exists() || diskFile(key).exists()

    fun loadDisk(key: String): Bitmap? {
        memory.get(key)?.let { return it }
        val f = pinnedFile(key).takeIf { it.exists() } ?: diskFile(key).takeIf { it.exists() } ?: return null
        return BitmapFactory.decodeFile(f.absolutePath)?.also { memory.put(key, it) }
    }

    fun saveDiskAndMemory(key: String, bytes: ByteArray, bitmap: Bitmap, persistent: Boolean = false) {
        saveDiskBytes(key, bytes, persistent)
        memory.put(key, bitmap)
    }

    internal fun saveDiskBytes(key: String, bytes: ByteArray, persistent: Boolean = false) {
        val pin = persistent || pinnedFile(key).exists()
        val target = if (pin) pinnedFile(key) else diskFile(key)
        val parent = target.parentFile ?: diskDir
        try {
            parent.mkdirs()
            val temp = File.createTempFile("tile-", ".tmp", parent)
            try {
                temp.writeBytes(bytes)
                temp.setLastModified(timeSource.wallTimeMs())
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } finally {
                temp.delete()
            }
            if (pin) {
                diskFile(key).delete()
            }
            val shouldPrune = synchronized(pruneLock) {
                writesSincePrune++
                if (writesSincePrune >= PRUNE_EVERY_WRITES) {
                    writesSincePrune = 0
                    true
                } else {
                    false
                }
            }
            if (shouldPrune) prune()
        } catch (e: IOException) {
            AppLog.w("TileCache", "Tile could not be saved for offline use: ${e.javaClass.simpleName}")
        }
    }

    /** Promotes an existing disk tile into persistent corridor storage without re-downloading. */
    fun pinTile(key: String): Boolean {
        val pinned = pinnedFile(key)
        val now = timeSource.wallTimeMs()
        if (pinned.exists()) {
            pinned.setLastModified(now)
            return true
        }
        val ephemeral = diskFile(key)
        if (!ephemeral.exists()) return false
        return try {
            pinnedDir.mkdirs()
            Files.move(
                ephemeral.toPath(),
                pinned.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            pinned.setLastModified(now)
            true
        } catch (e: IOException) {
            AppLog.w("TileCache", "Tile could not be pinned for offline use: ${e.javaClass.simpleName}")
            false
        }
    }

    fun cacheStats(): CacheStats = synchronized(pruneLock) {
        val ephemeral = listPngTiles(diskDir)
        val pinned = listPngTiles(pinnedDir)
        CacheStats(
            ephemeralBytes = ephemeral.sumOf { it.length() },
            ephemeralCount = ephemeral.size,
            pinnedBytes = pinned.sumOf { it.length() },
            pinnedCount = pinned.size,
        )
    }

    /** Enforces byte quotas in `filesDir` by evicting oldest-modified tiles first. */
    fun prune() {
        synchronized(pruneLock) {
            writesSincePrune = 0
            pruneDirectory(diskDir, ephemeralMaxBytes)
            pruneDirectory(pinnedDir, pinnedMaxBytes)
        }
    }

    private fun listPngTiles(dir: File): List<File> {
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { file -> file.isFile && file.name.endsWith(".png") }?.toList().orEmpty()
    }

    private fun pruneDirectory(dir: File, maxBytes: Long) {
        val files = listPngTiles(dir)
        if (files.isEmpty()) return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        val oldestFirst = files.sortedBy { it.lastModified() }
        for (file in oldestFirst) {
            if (total <= maxBytes) break
            val len = file.length()
            if (file.delete()) {
                total -= len
            }
        }
    }
}
