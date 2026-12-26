package io.github.saltmango.navbeam.maps

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.nav.routing.PolylineCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Owns saved journey map persistence, reverse geocoding, poster PNG rendering/regeneration,
 * and safe FileProvider / MediaStore sharing and export flows.
 */
class JourneyMapRepository(
    private val store: JourneyMapStore,
    private val mapsDir: File,
    private val exportCacheDir: File,
    private val renderPoster: (JourneyMap, File, String) -> Boolean,
    private val resolveLocationName: suspend (lat: Double, lng: Double) -> String?,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val fileProviderAuthority: String,
    private val gallerySaver: (File, String) -> Result<String> = { _, _ ->
        Result.failure(UnsupportedOperationException("Gallery export unavailable."))
    },
    private val shareIntentBuilder: (file: File, mimeType: String, subject: String, text: String?, chooserTitle: String) -> Intent = { file, _, _, _, chooserTitle ->
        Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_SUBJECT, file.name) }
            .let { Intent.createChooser(it, chooserTitle) }
    },
) {
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun list(): List<JourneyMap> = store.list()

    fun getBySid(sid: String): JourneyMap? = store.getBySid(sid)

    /** Resolves the canonical on-disk PNG for [map], rejecting any unsafe path traversal name. */
    fun imageFile(map: JourneyMap): File? {
        if (!JourneyMapMath.isSafeImageFileName(map.imageFileName)) return null
        val dir = mapsDir.canonicalFile
        val candidate = File(dir, map.imageFileName).canonicalFile
        if (!candidate.path.startsWith("${dir.path}${File.separator}")) return null
        return candidate
    }

    /**
     * Persists [recorded] immediately on [scope] so it survives ViewModel teardown, resolves
     * start/end area labels asynchronously, renders the poster PNG, and notifies [onSaved].
     */
    fun saveFromRecording(
        recorded: JourneyMap,
        units: String,
        onSaved: (JourneyMap) -> Unit = {},
    ) {
        scope.launch(dispatchers.io) {
            store.upsert(recorded)
            _revision.update { it + 1 }

            val startName = runCatching { resolveLocationName(recorded.startLat, recorded.startLng) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
            val endName = runCatching { resolveLocationName(recorded.endLat, recorded.endLng) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }

            val enriched = recorded.copy(
                startLocationName = startName ?: recorded.startLocationName,
                endLocationName = endName ?: recorded.endLocationName,
            )
            store.upsert(enriched)

            val outFile = imageFile(enriched)
            if (outFile != null) {
                mapsDir.mkdirs()
                val ok = withContext(dispatchers.default) {
                    runCatching { renderPoster(enriched, outFile, units) }.getOrDefault(false)
                }
                if (!ok) {
                    AppLog.w(TAG, "Poster render failed for ${enriched.sid}")
                }
            }
            _revision.update { it + 1 }
            onSaved(enriched)
        }
    }

    /** Updates title/notes/style/color and re-renders the poster image so shares stay in sync. */
    suspend fun updateAndRerender(
        sid: String,
        title: String,
        notes: String,
        style: JourneyMapStyle,
        routeColorArgb: Int,
        units: String,
    ): JourneyMap? = withContext(dispatchers.io) {
        val current = store.getBySid(sid) ?: return@withContext null
        val cleanTitle = title.trim().ifBlank { current.title }
        val cleanNotes = notes.trim()
        store.updateMeta(
            sid = sid,
            title = cleanTitle,
            notes = cleanNotes,
            style = style,
            routeColorArgb = routeColorArgb,
        )
        val updated = current.copy(
            title = cleanTitle,
            notes = cleanNotes,
            style = style,
            routeColorArgb = routeColorArgb,
        )
        imageFile(updated)?.let { outFile ->
            mapsDir.mkdirs()
            withContext(dispatchers.default) {
                runCatching { renderPoster(updated, outFile, units) }
            }
        }
        _revision.update { it + 1 }
        updated
    }

    /** Ensures the poster PNG exists on disk (rendering lazily if needed) and returns it. */
    suspend fun ensurePosterFile(map: JourneyMap, units: String): File? = withContext(dispatchers.io) {
        val target = imageFile(map) ?: return@withContext null
        if (target.isFile && target.length() > 0L) return@withContext target
        mapsDir.mkdirs()
        val ok = withContext(dispatchers.default) {
            runCatching { renderPoster(map, target, units) }.getOrDefault(false)
        }
        if (ok && target.isFile && target.length() > 0L) {
            _revision.update { it + 1 }
            target
        } else {
            null
        }
    }

    suspend fun delete(map: JourneyMap) = withContext(dispatchers.io) {
        store.deleteBySid(map.sid)
        imageFile(map)?.let { file ->
            if (file.isFile) runCatching { file.delete() }
        }
        _revision.update { it + 1 }
    }

    suspend fun createShareImageIntent(map: JourneyMap, units: String): Result<Intent> = runCatching {
        val file = ensurePosterFile(map, units)
            ?: error("Unable to generate map image.")
        val (distNum, distUnit) = JourneyMapMath.formatDistance(map.distanceMeters, units)
        val caption = buildString {
            append(map.title)
            append(" · $distNum $distUnit")
            append(" · ${JourneyMapMath.formatDuration(map.durationSec)}")
            append(" · avg ${JourneyMapMath.formatSpeed(map.avgSpeedMps, units)}")
        }
        shareIntentBuilder(file, "image/png", map.title, caption, "Share ${map.title}")
    }

    suspend fun createShareGpxIntent(map: JourneyMap): Result<Intent> = withContext(dispatchers.io) {
        runCatching {
            val points = PolylineCodec.decode(map.trackPolyline)
            check(points.size >= 2) { "Not enough track points to export GPX." }
            val samples = JourneySamplesCodec.decode(map.samplesJson)
            val gpx = GpxExporter.toGpx(map, points, samples)
            exportCacheDir.mkdirs()
            exportCacheDir.listFiles()?.forEach { runCatching { it.delete() } }
            val fileName = "${JourneyMapMath.sanitizeFileStem(map.title)}-${map.sid.take(8)}.gpx"
            val outFile = File(exportCacheDir.canonicalFile, fileName).canonicalFile
            val canonicalDir = exportCacheDir.canonicalFile
            if (!outFile.path.startsWith("${canonicalDir.path}${File.separator}")) {
                throw SecurityException("Invalid GPX export path.")
            }
            outFile.writeText(gpx, Charsets.UTF_8)
            shareIntentBuilder(outFile, "application/gpx+xml", "${map.title}.gpx", null, "Export GPX")
        }
    }

    suspend fun saveToGallery(map: JourneyMap, units: String): Result<String> = withContext(dispatchers.io) {
        val file = ensurePosterFile(map, units)
            ?: return@withContext Result.failure(IllegalStateException("Unable to generate map image."))
        val displayName = "${JourneyMapMath.sanitizeFileStem(map.title)}-${map.sid.take(6)}.png"
        gallerySaver(file, displayName)
    }

    companion object {
        private const val TAG = "JourneyMapRepo"
        const val MAPS_DIR_NAME = "saved_maps"
        const val SHARE_CACHE_DIR_NAME = "shared_maps"

        fun createAndroid(
            context: Context,
            store: JourneyMapStore,
            renderPoster: (JourneyMap, File, String) -> Boolean,
            resolveLocationName: suspend (Double, Double) -> String?,
            scope: CoroutineScope,
            dispatchers: AppDispatchers,
        ): JourneyMapRepository {
            val app = context.applicationContext
            val authority = "${app.packageName}.fileprovider"
            return JourneyMapRepository(
                store = store,
                mapsDir = File(app.filesDir, MAPS_DIR_NAME),
                exportCacheDir = File(app.cacheDir, SHARE_CACHE_DIR_NAME),
                renderPoster = renderPoster,
                resolveLocationName = resolveLocationName,
                scope = scope,
                dispatchers = dispatchers,
                fileProviderAuthority = authority,
                gallerySaver = { sourceFile, displayName ->
                    savePngToPictures(app, sourceFile, displayName)
                },
                shareIntentBuilder = { file, mimeType, subject, text, chooserTitle ->
                    val uri = FileProvider.getUriForFile(app, authority, file)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, subject)
                        if (!text.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, text)
                        clipData = ClipData.newRawUri(file.name, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    Intent.createChooser(send, chooserTitle)
                },
            )
        }

        private fun savePngToPictures(context: Context, sourceFile: File, displayName: String): Result<String> =
            runCatching {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/NavBeam")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Failed creating MediaStore image entry.")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceFile.inputStream().use { it.copyTo(out) }
                    } ?: error("Failed opening MediaStore output stream.")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                "Pictures/NavBeam/$displayName"
            }
    }
}
