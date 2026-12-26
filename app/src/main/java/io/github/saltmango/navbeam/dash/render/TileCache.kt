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
import java.util.concurrent.ConcurrentHashMap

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
        internal const val CACHE_DIR_NAME = "tiles_gmaps_traffic_v1"
        private const val PINNED_DIR_NAME = "saved"
        private const val DEFAULT_MEMORY_CACHE_BYTES = 48 * 1024 * 1024
        private const val PRUNE_EVERY_WRITES = 64
        private const val PINNED_SENTINEL = Long.MAX_VALUE
        private const val MISSING_SENTINEL = -1L
        const val TILE_MAX_AGE_MS = 5 * 60 * 1000L
        const val EPHEMERAL_MAX_BYTES = 128L * 1024L * 1024L
        const val PINNED_MAX_BYTES = 512L * 1024L * 1024L

        /**
         * Reads a single cached tile PNG directly from disk (preferring pinned `saved/` tiles)
         * without allocating an in-memory [LruCache]. Caller owns recycling the returned bitmap.
         */
        fun loadDiskBitmap(diskDir: File, key: String): Bitmap? {
            val fileName = key.replace('/', '_') + ".png"
            val pinned = File(File(diskDir, PINNED_DIR_NAME), fileName)
            val file = if (pinned.isFile) pinned else File(diskDir, fileName)
            if (!file.isFile) return null
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            return BitmapFactory.decodeFile(file.absolutePath, opts)
        }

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
    // Keyed by safeFileName(key): PINNED_SENTINEL = saved, MISSING_SENTINEL = absent, >=0 = lastModified ms.
    private val diskMeta = ConcurrentHashMap<String, Long>()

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

    private fun resolveDiskState(key: String, fileName: String = safeFileName(key)): Long {
        diskMeta[fileName]?.let { return it }
        val state = when {
            pinnedFile(key).exists() -> PINNED_SENTINEL
            else -> {
                val file = diskFile(key)
                if (file.exists()) file.lastModified() else MISSING_SENTINEL
            }
        }
        diskMeta[fileName] = state
        return state
    }

    fun isPinned(key: String): Boolean = resolveDiskState(key) == PINNED_SENTINEL

    fun isStale(key: String): Boolean {
        val state = resolveDiskState(key)
        if (state == PINNED_SENTINEL || state == MISSING_SENTINEL) return false
        return timeSource.wallTimeMs() - state > TILE_MAX_AGE_MS
    }

    fun hasFreshDisk(key: String): Boolean {
        val state = resolveDiskState(key)
        if (state == PINNED_SENTINEL) return true
        if (state == MISSING_SENTINEL) return false
        return timeSource.wallTimeMs() - state <= TILE_MAX_AGE_MS
    }

    fun existsOnDisk(key: String): Boolean = resolveDiskState(key) != MISSING_SENTINEL

    fun loadDisk(key: String): Bitmap? {
        memory.get(key)?.let { return it }
        val fileName = safeFileName(key)
        val f = when (resolveDiskState(key, fileName)) {
            PINNED_SENTINEL -> pinnedFile(key)
            MISSING_SENTINEL -> return null
            else -> diskFile(key)
        }
        if (!f.exists()) {
            diskMeta[fileName] = MISSING_SENTINEL
            return null
        }
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        return BitmapFactory.decodeFile(f.absolutePath, opts)?.also { memory.put(key, it) }
    }

    fun saveDiskAndMemory(key: String, bytes: ByteArray, bitmap: Bitmap, persistent: Boolean = false) {
        saveDiskBytes(key, bytes, persistent)
        memory.put(key, bitmap)
    }

    internal fun saveDiskBytes(key: String, bytes: ByteArray, persistent: Boolean = false) {
        val fileName = safeFileName(key)
        val pin = persistent || resolveDiskState(key, fileName) == PINNED_SENTINEL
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
                diskMeta[fileName] = PINNED_SENTINEL
            } else {
                diskMeta[fileName] = target.lastModified()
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
        val fileName = safeFileName(key)
        val now = timeSource.wallTimeMs()
        if (pinned.exists()) {
            pinned.setLastModified(now)
            diskMeta[fileName] = PINNED_SENTINEL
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
            diskMeta[fileName] = PINNED_SENTINEL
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
                if (dir == pinnedDir) {
                    diskMeta.remove(file.name, PINNED_SENTINEL)
                } else {
                    val existing = diskMeta[file.name]
                    if (existing != null && existing != PINNED_SENTINEL) {
                        diskMeta.remove(file.name, existing)
                    }
                }
            }
        }
    }
}
