package io.github.saltmango.navbeam.system.osm

import android.annotation.SuppressLint
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.InAppMapRenderer
import io.github.saltmango.navbeam.core.map.MapPreview
import io.github.saltmango.navbeam.dash.render.Mercator
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageResult
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.BtnSize
import io.github.saltmango.navbeam.ui.components.BtnVariant
import io.github.saltmango.navbeam.ui.components.NavBeamButton
import io.github.saltmango.navbeam.ui.components.NavBeamIconButton
import io.github.saltmango.navbeam.ui.components.ROUTE_DEST_PIN_TIP_Y_FRACTION
import io.github.saltmango.navbeam.ui.components.RouteMarkerKind
import io.github.saltmango.navbeam.ui.components.buildRouteMapMarkers
import io.github.saltmango.navbeam.ui.components.routeDestPinBitmap
import io.github.saltmango.navbeam.ui.components.routeStartDotBitmap
import io.github.saltmango.navbeam.ui.components.routeStopBadgeBitmap
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.MapRoute
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import java.io.File
import kotlin.math.roundToInt
import org.mapsforge.core.graphics.Cap
import org.mapsforge.core.graphics.Join
import org.mapsforge.core.graphics.Style
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.Dimension
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.MapPosition
import org.mapsforge.core.util.LatLongUtils
import org.mapsforge.map.android.graphics.AndroidBitmap
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.android.util.AndroidUtil
import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.datastore.MultiMapDataStore
import org.mapsforge.map.layer.Layer
import org.mapsforge.map.layer.overlay.Marker
import org.mapsforge.map.layer.overlay.Polyline
import org.mapsforge.map.layer.renderer.TileRendererLayer
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import org.mapsforge.map.util.MapViewProjection

/** Keeps the Mapsforge view and its offline map files behind the preview contract. */
internal class OsmInAppMapRenderer(private val zoneStore: OfflineZoneStore) : InAppMapRenderer {
    @Composable
    override fun Render(preview: MapPreview, modifier: Modifier) {
        val zonePreview = preview.offlineZones
        val downloadedZones = zonePreview?.downloadedZones ?: zoneStore.downloadedZones.collectAsState().value
        val zoneMapFiles = remember(downloadedZones) {
            downloadedZones.mapNotNull(zoneStore::mapFileFor)
        }
        OsmOfflineMapPanel(
            downloadedZones = downloadedZones,
            zoneMapFiles = zoneMapFiles,
            dest = preview.dest,
            stops = preview.stops,
            routePoints = preview.routePoints,
            hasLocationPermission = preview.hasLocationPermission,
            routeColor = preview.routeColor,
            routeWidth = preview.routeWidth,
            zoneCoverageIssue = zonePreview?.coverageIssue,
            onRequestCurrentLocation = preview.onRequestCurrentLocation,
            onMapClick = preview.onMapClick,
            onOpenOfflineZones = zonePreview?.onOpenOfflineZones,
            bottomOverlayOffsetPx = preview.bottomOverlayOffsetPx ?: { 0 },
            topOverlayOverlapPx = zonePreview?.topOverlayOverlapPx ?: 0,
            settledBottomOverlapPx = zonePreview?.settledBottomOverlapPx ?: 0,
            modifier = modifier,
        )
    }
}

@Composable
private fun OsmOfflineMapPanel(
    downloadedZones: Set<IndiaZone>,
    zoneMapFiles: List<File> = emptyList(),
    dest: Pair<Double, Double>? = null,
    stops: List<SharedLocation> = emptyList(),
    routePoints: List<GeoPoint> = emptyList(),
    hasLocationPermission: Boolean = false,
    routeColor: Color = MapRoute,
    routeWidth: Float = 8f,
    zoneCoverageIssue: ZoneCoverageResult.Issue? = null,
    onRequestCurrentLocation: ((onLocated: (Double, Double) -> Unit) -> Unit)? = null,
    onMapClick: ((Double, Double) -> Unit)? = null,
    onOpenOfflineZones: ((IndiaZone?) -> Unit)? = null,
    bottomOverlayOffsetPx: () -> Int = { 0 },
    topOverlayOverlapPx: Int = 0,
    settledBottomOverlapPx: Int = 0,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val readableMapFiles = remember(zoneMapFiles) {
        zoneMapFiles.filter { it.isFile && it.length() > 0L }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surf1),
    ) {
        if (readableMapFiles.isNotEmpty()) {
            val latestOnMapClick = rememberUpdatedState(onMapClick)
            val mapView = remember(context) {
                MapView(context).apply {
                    isClickable = true
                    mapScaleBar.isVisible = false
                    setBuiltInZoomControls(false)
                    setZoomLevelMin(4.toByte())
                    setZoomLevelMax(20.toByte())
                }
            }

            @SuppressLint("ClickableViewAccessibility")
            DisposableEffect(mapView) {
                val detector = GestureDetector(
                    context,
                    object : GestureDetector.SimpleOnGestureListener() {
                        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                            val tapCallback = latestOnMapClick.value ?: return false
                            val latLong = MapViewProjection(mapView).fromPixels(e.x.toDouble(), e.y.toDouble())
                                ?: return false
                            tapCallback(latLong.latitude, latLong.longitude)
                            return true
                        }
                    },
                )
                mapView.setOnTouchListener { view, event ->
                    if (detector.onTouchEvent(event)) {
                        view.performClick()
                    }
                    false
                }
                onDispose {
                    mapView.setOnTouchListener(null)
                    mapView.destroyAll()
                }
            }

            val filesSignature = remember(readableMapFiles) {
                readableMapFiles.map { it.absolutePath to it.lastModified() }
            }
            var loadedBounds by remember { mutableStateOf<BoundingBox?>(null) }

            DisposableEffect(mapView, filesSignature) {
                val store = MultiMapDataStore(MultiMapDataStore.DataPolicy.DEDUPLICATE)
                var validCount = 0
                for (file in readableMapFiles) {
                    runCatching {
                        store.addMapDataStore(MapFile(file), validCount == 0, validCount == 0)
                        validCount++
                    }
                }
                val tileSize = mapView.model.displayModel.tileSize
                val cache = AndroidUtil.createTileCache(
                    context,
                    context.cacheDir,
                    "mapsforge_preview",
                    tileSize,
                    1f,
                    1.5,
                    false,
                )
                val tileLayer = TileRendererLayer(
                    cache,
                    store,
                    mapView.model.mapViewPosition,
                    AndroidGraphicFactory.INSTANCE,
                ).apply {
                    setXmlRenderTheme(MapsforgeThemes.MOTORIDER)
                }
                if (validCount > 0) {
                    mapView.layerManager.layers.add(0, tileLayer)
                    loadedBounds = store.boundingBox()
                }
                onDispose {
                    mapView.layerManager.layers.remove(tileLayer)
                    runCatching { tileLayer.onDestroy() }
                    runCatching { cache.destroy() }
                    runCatching { store.close() }
                }
            }

            val routeColorArgb = routeColor.copy(alpha = 0.78f).toArgb()
            DisposableEffect(mapView, routePoints, stops, dest, routeColorArgb, routeWidth, density) {
                val gf = AndroidGraphicFactory.INSTANCE
                val added = ArrayList<Layer>()
                if (gf != null) {
                    if (routePoints.size >= 2) {
                        val paint = gf.createPaint().apply {
                            color = routeColorArgb
                            strokeWidth = routeWidth * density
                            setStyle(Style.STROKE)
                            setStrokeCap(Cap.ROUND)
                            setStrokeJoin(Join.ROUND)
                        }
                        val polyline = Polyline(paint, gf)
                        routePoints.forEach { polyline.addPoint(LatLong(it.lat, it.lng)) }
                        mapView.layerManager.layers.add(polyline)
                        added.add(polyline)
                    }

                    buildRouteMapMarkers(
                        routePoints = routePoints,
                        stops = stops,
                        dest = dest,
                        showStartMarker = true,
                    ).forEach { spec ->
                        val (bmp, verticalOffset) = when (spec.kind) {
                            RouteMarkerKind.Start -> routeStartDotBitmap() to 0
                            is RouteMarkerKind.Stop -> routeStopBadgeBitmap(spec.kind.label) to 0
                            RouteMarkerKind.End -> {
                                val pinBmp = routeDestPinBitmap()
                                pinBmp to routeDestPinMapsforgeVerticalOffset(pinBmp.height)
                            }
                        }
                        val marker = Marker(
                            LatLong(spec.lat, spec.lng),
                            AndroidBitmap(bmp),
                            0,
                            verticalOffset,
                        )
                        mapView.layerManager.layers.add(marker)
                        added.add(marker)
                    }
                }
                onDispose {
                    added.forEach { layer ->
                        mapView.layerManager.layers.remove(layer)
                        runCatching { layer.onDestroy() }
                    }
                }
            }

            fun applyViewportPosition() {
                if (mapView.width <= 0 || mapView.height <= 0) return
                val tileSize = mapView.model.displayModel.tileSize
                val marginPx = (24 * density).toInt()
                val safeTop = topOverlayOverlapPx.coerceIn(0, mapView.height)
                val safeBottom = settledBottomOverlapPx.coerceIn(0, (mapView.height - safeTop).coerceAtLeast(0))
                val visibleWidth = (mapView.width - marginPx * 2).coerceAtLeast(160)
                val visibleHeight = (mapView.height - safeTop - safeBottom - marginPx * 2).coerceAtLeast(120)

                when {
                    routePoints.size >= 2 -> {
                        val minLat = routePoints.minOf { it.lat }
                        val maxLat = routePoints.maxOf { it.lat }
                        val minLon = routePoints.minOf { it.lng }
                        val maxLon = routePoints.maxOf { it.lng }
                        val box = BoundingBox(
                            minLat - 1e-4,
                            minLon - 1e-4,
                            maxLat + 1e-4,
                            maxLon + 1e-4,
                        )
                        val dim = Dimension(visibleWidth, visibleHeight)
                        val zoom = LatLongUtils.zoomForBounds(
                            dim,
                            box,
                            tileSize,
                        ).toInt().coerceIn(5, 17).toByte()
                        val center = shiftedCenterForViewport(
                            lat = box.centerPoint.latitude,
                            lng = box.centerPoint.longitude,
                            zoom = zoom,
                            viewHeightPx = mapView.height,
                            tileSizePx = tileSize,
                            topOverlapPx = safeTop,
                            bottomOverlapPx = safeBottom,
                        )
                        mapView.model.mapViewPosition.setMapPosition(MapPosition(center, zoom))
                    }
                    dest != null -> {
                        val zoom = 13.toByte()
                        val center = shiftedCenterForViewport(
                            lat = dest.first,
                            lng = dest.second,
                            zoom = zoom,
                            viewHeightPx = mapView.height,
                            tileSizePx = tileSize,
                            topOverlapPx = safeTop,
                            bottomOverlapPx = safeBottom,
                        )
                        mapView.model.mapViewPosition.setMapPosition(MapPosition(center, zoom))
                    }
                    hasLocationPermission && onRequestCurrentLocation != null -> {
                        onRequestCurrentLocation { lat, lng ->
                            mapView.post {
                                if (mapView.width <= 0 || mapView.height <= 0) return@post
                                val zoom = 14.toByte()
                                val center = shiftedCenterForViewport(
                                    lat = lat,
                                    lng = lng,
                                    zoom = zoom,
                                    viewHeightPx = mapView.height,
                                    tileSizePx = mapView.model.displayModel.tileSize,
                                    topOverlapPx = topOverlayOverlapPx,
                                    bottomOverlapPx = settledBottomOverlapPx,
                                )
                                mapView.model.mapViewPosition.setMapPosition(MapPosition(center, zoom))
                            }
                        }
                    }
                    else -> {
                        val center = loadedBounds?.centerPoint ?: LatLong(20.5937, 78.9629)
                        val zoom = if (loadedBounds != null) 7.toByte() else 5.toByte()
                        mapView.model.mapViewPosition.setMapPosition(MapPosition(center, zoom))
                    }
                }
            }

            DisposableEffect(
                mapView,
                routePoints,
                dest,
                hasLocationPermission,
                loadedBounds,
                topOverlayOverlapPx,
                settledBottomOverlapPx,
            ) {
                var layoutListener: android.view.View.OnLayoutChangeListener? = null
                if (mapView.width > 0 && mapView.height > 0) {
                    mapView.post { applyViewportPosition() }
                } else {
                    val listener = android.view.View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                        if (v.width > 0 && v.height > 0) {
                            layoutListener?.let { mapView.removeOnLayoutChangeListener(it) }
                            layoutListener = null
                            mapView.post { applyViewportPosition() }
                        }
                    }
                    layoutListener = listener
                    mapView.addOnLayoutChangeListener(listener)
                }
                onDispose {
                    layoutListener?.let { mapView.removeOnLayoutChangeListener(it) }
                }
            }

            AndroidView(
                factory = { mapView },
                modifier = Modifier.fillMaxSize(),
            )

            if (zoneCoverageIssue != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 84.dp, start = 16.dp, end = 16.dp)
                        .fillMaxWidth()
                        .clip(NavBeamTheme.shapes.card)
                        .background(colors.bg1.copy(alpha = 0.68f))
                        .border(1.dp, colors.alert.copy(alpha = 0.38f), NavBeamTheme.shapes.card)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.ErrorOutline,
                        contentDescription = null,
                        tint = colors.alert,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = zoneCoverageIssue.message,
                        color = colors.textHi,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFamily = GeistFamily,
                        modifier = Modifier.weight(1f),
                    )
                    if (onOpenOfflineZones != null) {
                        NavBeamButton(
                            label = zoneCoverageIssue.requiredZone?.let { "Get" } ?: "Zones",
                            onClick = { onOpenOfflineZones(zoneCoverageIssue.requiredZone) },
                            variant = BtnVariant.Primary,
                            size = BtnSize.Sm,
                        )
                    }
                }
            }

            if (hasLocationPermission && onRequestCurrentLocation != null) {
                NavBeamIconButton(
                    icon = NavBeamIcons.Recenter,
                    onClick = {
                        onRequestCurrentLocation { lat, lng ->
                            mapView.post {
                                if (mapView.width <= 0 || mapView.height <= 0) return@post
                                val zoom = 15.toByte()
                                val center = shiftedCenterForViewport(
                                    lat = lat,
                                    lng = lng,
                                    zoom = zoom,
                                    viewHeightPx = mapView.height,
                                    tileSizePx = mapView.model.displayModel.tileSize,
                                    topOverlapPx = topOverlayOverlapPx,
                                    bottomOverlapPx = settledBottomOverlapPx,
                                )
                                mapView.model.mapViewPosition.setMapPosition(MapPosition(center, zoom))
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset { IntOffset(0, -bottomOverlayOffsetPx()) }
                        .padding(bottom = 12.dp, end = 16.dp)
                        .shadow(
                            elevation = 4.dp,
                            shape = NavBeamTheme.shapes.iconButton,
                            ambientColor = colors.shadow,
                            spotColor = colors.shadow,
                        ),
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 84.dp, bottom = 128.dp, start = 24.dp, end = 24.dp),
            ) {
                Icon(
                    imageVector = if (downloadedZones.isEmpty()) NavBeamIcons.Download else NavBeamIcons.Route,
                    contentDescription = null,
                    tint = if (zoneCoverageIssue != null || downloadedZones.isEmpty()) colors.alert else colors.primary,
                    modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = when {
                        downloadedZones.isEmpty() -> "Download an Offline India Zone"
                        zoneCoverageIssue != null -> "Zone Coverage Required"
                        else -> "Offline OSM Active"
                    },
                    color = colors.textHi,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        downloadedZones.isEmpty() ->
                            "Select one of the 6 India Zones to enable offline destination search and routing."
                        zoneCoverageIssue != null -> zoneCoverageIssue.message
                        else ->
                            "Downloaded: ${downloadedZones.joinToString(", ") { it.displayName }}. Routing is active within downloaded zones."
                    },
                    color = colors.textLo,
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center,
                    fontFamily = GeistFamily,
                )
                if (onOpenOfflineZones != null) {
                    Spacer(Modifier.height(14.dp))
                    NavBeamButton(
                        label = when {
                            zoneCoverageIssue?.requiredZone != null -> "Download ${zoneCoverageIssue.requiredZone?.displayName}"
                            downloadedZones.isEmpty() -> "Download India Zones"
                            else -> "Manage Offline Zones"
                        },
                        icon = NavBeamIcons.Download,
                        onClick = { onOpenOfflineZones(zoneCoverageIssue?.requiredZone) },
                        variant = if (downloadedZones.isEmpty() || zoneCoverageIssue != null) BtnVariant.Primary else BtnVariant.Secondary,
                        size = BtnSize.Sm,
                    )
                }
            }
        }

        val glassBg = Brush.verticalGradient(
            colors = if (colors.isDark) {
                listOf(
                    Color.White.copy(alpha = 0.14f),
                    colors.bg1.copy(alpha = 0.34f),
                )
            } else {
                listOf(
                    Color.White.copy(alpha = 0.42f),
                    colors.bg1.copy(alpha = 0.24f),
                )
            },
        )
        val glassBorder = if (colors.isDark) {
            Color.White.copy(alpha = 0.20f)
        } else {
            Color.White.copy(alpha = 0.65f)
        }

        Text(
            text = OsmAttribution.DASH_BADGE,
            color = colors.textHi.copy(alpha = 0.78f),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = GeistFamily,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 112.dp)
                .clip(CircleShape)
                .background(glassBg)
                .border(0.75.dp, glassBorder, CircleShape)
                .clickable { uriHandler.openUri(OsmAttribution.COPYRIGHT_URL) }
                .padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

internal fun shiftedCenterForViewport(
    lat: Double,
    lng: Double,
    zoom: Byte,
    viewHeightPx: Int,
    tileSizePx: Int,
    topOverlapPx: Int,
    bottomOverlapPx: Int,
): LatLong {
    if (viewHeightPx <= 0 || tileSizePx <= 0) return LatLong(lat, lng)
    val clampedTop = topOverlapPx.coerceIn(0, viewHeightPx)
    val clampedBottom = bottomOverlapPx.coerceIn(0, (viewHeightPx - clampedTop).coerceAtLeast(0))
    val visibleCenterY = clampedTop + (viewHeightPx - clampedTop - clampedBottom) / 2.0
    val screenCenterY = viewHeightPx / 2.0
    val deltaYPx = screenCenterY - visibleCenterY
    val z = zoom.toInt().coerceIn(0, 22)
    val maxTiles = (1 shl z).toDouble()
    val targetTileY = (Mercator.latToTileY(lat, z) + deltaYPx / tileSizePx.toDouble())
        .coerceIn(0.0, maxTiles)
    return LatLong(Mercator.tileYToLat(targetTileY, z), lng)
}

internal fun routeDestPinMapsforgeVerticalOffset(bitmapHeightPx: Int): Int {
    val tipY = bitmapHeightPx * ROUTE_DEST_PIN_TIP_Y_FRACTION
    return (bitmapHeightPx / 2f - tipY).roundToInt()
}
