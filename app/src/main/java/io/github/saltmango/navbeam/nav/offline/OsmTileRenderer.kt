package io.github.saltmango.navbeam.nav.offline

import android.content.Context
import android.graphics.Bitmap
import io.github.saltmango.navbeam.core.AppLog
import org.mapsforge.core.model.Tile
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.datastore.MultiMapDataStore
import org.mapsforge.map.layer.renderer.DatabaseRenderer
import org.mapsforge.map.layer.renderer.RendererJob
import org.mapsforge.map.model.DisplayModel
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import org.mapsforge.map.rendertheme.rule.RenderThemeFuture
import java.io.Closeable

/**
 * Off-screen Mapsforge vector tile rasterizer used by [io.github.saltmango.navbeam.dash.render.TileProvider]
 * when [io.github.saltmango.navbeam.core.MapProviderMode.OSM] is active.
 *
 * Rebuilds its [MultiMapDataStore] and [DatabaseRenderer] automatically whenever the set of
 * downloaded [IndiaZone]s changes, and copies each pooled Mapsforge `TileBitmap` into an immutable
 * `ARGB_8888` [Bitmap] before releasing the Mapsforge buffer.
 */
class OsmTileRenderer(
    private val context: Context,
    private val zoneStore: OfflineZoneStore,
) : Closeable {

    private companion object {
        const val TAG = "OsmTileRenderer"
        const val TILE_SIZE = 256
    }

    private val lock = Any()
    private var loadedZones: Set<IndiaZone> = emptySet()
    private var loadedFilesSignature: List<Pair<String, Long>> = emptyList()
    private var dataStore: MultiMapDataStore? = null
    private var renderThemeFuture: RenderThemeFuture? = null
    private var renderer: DatabaseRenderer? = null
    private var displayModel: DisplayModel? = null

    fun renderTile(z: Int, x: Int, y: Int): Bitmap? {
        if (z !in 0..22) return null
        val max = 1 shl z
        if (y < 0 || y >= max) return null
        val xw = ((x % max) + max) % max

        synchronized(lock) {
            val activeRenderer = ensureRendererLocked() ?: return null
            val activeStore = dataStore ?: return null
            val activeTheme = renderThemeFuture ?: return null
            val activeDisplay = displayModel ?: return null

            val tile = Tile(xw, y, z.toByte(), TILE_SIZE)
            if (!activeStore.supportsTile(tile)) return null

            val job = RendererJob(
                tile,
                activeStore,
                activeTheme,
                activeDisplay,
                1.0f,
                false,
                false,
            )
            val tileBitmap = try {
                activeRenderer.executeJob(job)
            } catch (e: Exception) {
                AppLog.w(TAG, "Mapsforge tile render failed for $z/$xw/$y: ${e.message}")
                null
            } ?: return null

            return try {
                AndroidGraphicFactory.getBitmap(tileBitmap).copy(Bitmap.Config.ARGB_8888, false)
            } finally {
                tileBitmap.decrementRefCount()
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            teardownLocked()
        }
    }

    private fun ensureRendererLocked(): DatabaseRenderer? {
        val zones = zoneStore.downloadedZones.value
        val files = zones.mapNotNull { zone ->
            zoneStore.mapFileFor(zone)?.takeIf { it.isFile && it.length() > 0L }
        }
        val signature = files.map { it.absolutePath to it.lastModified() }

        if (renderer != null && zones == loadedZones && signature == loadedFilesSignature) {
            return renderer
        }

        teardownLocked()
        if (files.isEmpty()) {
            loadedZones = zones
            loadedFilesSignature = emptyList()
            return null
        }

        if (AndroidGraphicFactory.INSTANCE == null) {
            AndroidGraphicFactory.createInstance(context.applicationContext)
        }

        val store = MultiMapDataStore(MultiMapDataStore.DataPolicy.DEDUPLICATE)
        var addedCount = 0
        for (file in files) {
            try {
                store.addMapDataStore(MapFile(file), false, false)
                addedCount++
            } catch (e: Exception) {
                AppLog.w(TAG, "Skipping unreadable .map file ${file.name}: ${e.message}")
            }
        }
        if (addedCount == 0) {
            runCatching { store.close() }
            return null
        }

        val model = DisplayModel().apply {
            setFixedTileSize(TILE_SIZE)
        }
        val themeFuture = RenderThemeFuture(
            AndroidGraphicFactory.INSTANCE,
            MapsforgeThemes.MOTORIDER,
            model,
        ).apply {
            run()
        }
        val dbRenderer = DatabaseRenderer(
            store,
            AndroidGraphicFactory.INSTANCE,
            null,
            null,
            true,
            false,
            null,
        )

        dataStore = store
        displayModel = model
        renderThemeFuture = themeFuture
        renderer = dbRenderer
        loadedZones = zones
        loadedFilesSignature = signature
        return dbRenderer
    }

    private fun teardownLocked() {
        runCatching { renderThemeFuture?.decrementRefCount() }
        runCatching { dataStore?.close() }
        renderThemeFuture = null
        dataStore = null
        renderer = null
        displayModel = null
        loadedZones = emptySet()
        loadedFilesSignature = emptyList()
    }
}
