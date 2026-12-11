package io.github.saltmango.navbeam.dash.render

import android.content.Context
import android.graphics.Canvas
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.core.map.DashMapFrame
import io.github.saltmango.navbeam.core.map.DashMapRenderer
import io.github.saltmango.navbeam.core.map.PrefetchProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/** Keeps each activation's tile jobs, RAM cache, and local renderer in one lifetime. */
internal class TileDashMapRenderer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val timeSource: TimeSource,
    private val attribution: String? = null,
    private val createSource: () -> TileSource,
) : DashMapRenderer {
    private class Session(
        val job: Job,
        val source: TileSource,
        val cache: TileCache,
        val tiles: TileProvider,
        val renderer: MapRenderer,
    )

    private val progress = MutableStateFlow(PrefetchProgress())
    override val prefetchProgress = progress.asStateFlow()
    private val tileRevision = AtomicLong()
    override val revision: Long get() = tileRevision.get()
    private var active = false
    private var session: Session? = null

    @Synchronized
    override fun activate() {
        active = true
    }

    @Synchronized
    private fun currentSession(): Session? {
        if (!active) return null
        session?.let { return it }
        val source = createSource()
        val cache = TileCache(context, timeSource)
        val job = SupervisorJob(scope.coroutineContext[Job])
        val tiles = TileProvider(
            scope = CoroutineScope(scope.coroutineContext + job),
            dispatchers = dispatchers,
            cache = cache,
            source = source,
            onTileLoaded = { tileRevision.incrementAndGet() },
        ) {
            synchronized(this) {
                if (session?.job === job) progress.value = it
            }
        }
        return Session(job, source, cache, tiles, MapRenderer(tiles, attribution)).also { session = it }
    }

    override fun release() {
        val previous = synchronized(this) {
            active = false
            val previous = session
            session = null
            progress.value = PrefetchProgress()
            previous
        } ?: return

        previous.job.cancel()
        // Blocking tile requests must finish before their cache and files are released.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + dispatchers.io) {
                previous.job.join()
                try {
                    previous.source.close()
                } finally {
                    previous.cache.clearMemory()
                }
            }
        }
    }

    override fun prefetch(lat: Double, lng: Double, fromLat: Double?, fromLng: Double?) {
        currentSession()?.tiles?.prefetch(lat, lng, fromLat, fromLng)
    }

    override fun prefetchZoom(lat: Double, lng: Double, zoom: Int) {
        currentSession()?.tiles?.prefetchZoom(lat, lng, zoom)
    }

    override fun prefetchRoute(route: List<GeoPoint>) = prefetchRoute(route, persistent = false)

    override fun prefetchRoute(route: List<GeoPoint>, persistent: Boolean) {
        currentSession()?.tiles?.prefetchRoute(route, persistent)
    }

    override fun draw(canvas: Canvas, frame: DashMapFrame) {
        currentSession()?.renderer?.draw(canvas, frame)
    }
}
