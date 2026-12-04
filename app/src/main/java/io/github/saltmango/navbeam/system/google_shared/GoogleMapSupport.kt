package io.github.saltmango.navbeam.system.google_shared

import android.content.Context
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.core.map.DashMapRenderer
import io.github.saltmango.navbeam.core.map.InAppMapRenderer
import io.github.saltmango.navbeam.core.map.MapKeyStore
import io.github.saltmango.navbeam.core.map.MapSystem
import io.github.saltmango.navbeam.core.map.MapSystemCapabilities
import io.github.saltmango.navbeam.core.map.validatedRouteProvider
import io.github.saltmango.navbeam.dash.render.TileDashMapRenderer
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext

internal class GoogleMapFeatures(
    val search: PlacesSearchService,
    val dashRenderer: DashMapRenderer,
    val inAppMap: InAppMapRenderer,
    val activateSearch: () -> Unit = {},
    val releaseSearch: () -> Unit = {},
    val applyConfig: () -> Unit = {},
) {
    constructor(
        context: Context,
        mode: MapProviderMode,
        keys: MapKeyStore,
        scope: CoroutineScope,
        dispatchers: AppDispatchers,
        timeSource: TimeSource,
    ) : this(
        context,
        keys,
        GooglePlacesSearchService(context, mode, keys, dispatchers),
        TileDashMapRenderer(context, scope, dispatchers, timeSource) { GoogleTileSource(context, timeSource) },
        GoogleInAppMapRenderer(keys),
    )

    private constructor(
        context: Context,
        keys: MapKeyStore,
        search: GooglePlacesSearchService,
        dashRenderer: DashMapRenderer,
        inAppMap: InAppMapRenderer,
    ) : this(
        search, dashRenderer, inAppMap, search::activate, search::release,
        { MapsKeyManager.applyKey(context, keys.getKey()) },
    )
}

/** Shares Google rendering and Places while retaining independent keys and route endpoints. */
internal class GoogleMapSupport(
    override val mode: MapProviderMode,
    keys: MapKeyStore,
    dispatchers: AppDispatchers,
    private val features: GoogleMapFeatures,
    fetch: (String, GeoPoint, List<GeoPoint>) -> RouteOutcome,
) : MapSystem {
    override val search = features.search
    override val dashRenderer = features.dashRenderer
    override val inAppMap = features.inAppMap

    override val router = validatedRouteProvider(dispatchers.networking) { from, stops ->
        val key = keys.getKey()
        if (key.isBlank()) {
            AppLog.w("RouteRouter", "${mode.displayName} key is missing")
            RouteOutcome.Failure(
                RouteError.MISSING_API_KEY,
                "${mode.displayName} key is missing. Add it in Menu settings.",
            )
        } else {
            fetch(key, from, stops)
        }
    }

    override val capabilities = MapSystemCapabilities(
        requiresApiKey = true,
        supportsLiveTraffic = true,
        requiresOfflineZones = false,
    ) { key ->
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            RouteOutcome.Failure(RouteError.MISSING_API_KEY, "Please enter a ${mode.displayName} key.")
        } else {
            withContext(dispatchers.networking) { fetch(trimmed, PROBE_FROM, listOf(PROBE_TO)) }
        }
    }

    override fun activate() {
        features.activateSearch()
        dashRenderer.activate()
    }

    override fun applyConfig() = features.applyConfig()

    override fun release() {
        features.releaseSearch()
        dashRenderer.release()
    }

    companion object {
        internal val PROBE_FROM = GeoPoint(12.9716, 77.5946)
        internal val PROBE_TO = GeoPoint(12.9726, 77.5956)
    }
}
