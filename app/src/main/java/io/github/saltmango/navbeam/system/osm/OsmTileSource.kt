package io.github.saltmango.navbeam.system.osm

import android.graphics.Bitmap
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.dash.render.TileCache
import io.github.saltmango.navbeam.dash.render.TileSource
import java.io.ByteArrayOutputStream

internal class OsmTileSource(private val renderer: OsmTileRenderer) : TileSource {
    companion object {
        internal const val KEY_PREFIX = "osm/"
        const val TAG = "OsmTileSource"
    }

    override val keyPrefix = KEY_PREFIX
    override fun isStale(cache: TileCache, key: String) = false
    override fun isRouteTileReady(cache: TileCache, key: String) = cache.existsOnDisk(key)
    override fun canPrefetchRoute() = true
    override fun close() = renderer.close()

    override suspend fun loadVisible(cache: TileCache, z: Int, x: Int, y: Int, key: String): Bitmap? =
        cache.loadDisk(key) ?: load(cache, z, x, y, key)

    override suspend fun load(cache: TileCache, z: Int, x: Int, y: Int, key: String): Bitmap? {
        val bmp = try {
            renderer.renderTile(z, x, y)
        } catch (e: Exception) {
            AppLog.w(TAG, "OSM tile $key render failed: ${e.message}")
            null
        } ?: return null

        val bytes = ByteArrayOutputStream().use { out ->
            if (bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) out.toByteArray() else null
        }
        if (bytes != null && bytes.isNotEmpty()) {
            cache.saveDiskAndMemory(key, bytes, bmp)
        } else {
            cache.putMemory(key, bmp)
        }
        return bmp
    }
}
