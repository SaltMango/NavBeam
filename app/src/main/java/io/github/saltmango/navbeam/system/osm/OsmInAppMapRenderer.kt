package io.github.saltmango.navbeam.system.osm

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.SettingsStore
import io.github.saltmango.navbeam.core.map.InAppMapRenderer
import io.github.saltmango.navbeam.core.map.MapPreview
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.annotations.IconFactory
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File

private const val OSM_FLOW_LAYER_ID = "route-flow-layer"

/** Presents the same local vector archives and styles on the phone. */
@Suppress("DEPRECATION") // The SDK's built-in markers own their native map lifecycle.
internal class OsmInAppMapRenderer(
    private val files: StateFlow<List<File>>,
    private val styles: OsmStyles,
    private val dispatchers: AppDispatchers,
) : InAppMapRenderer {
    @Composable
    override fun Render(preview: MapPreview, modifier: Modifier) {
        val archives by files.collectAsState()
        val context = LocalContext.current
        val colors = NavBeamTheme.colors
        val uriHandler = LocalUriHandler.current
        val zoneCoverageIssue = preview.offlineZones?.coverageIssue
        val onOpenOfflineZones = preview.offlineZones?.onOpenOfflineZones
        val onOpenMapProviderSettings = preview.offlineZones?.onOpenMapProviderSettings
        val hasGoogleApiKey = preview.offlineZones?.hasGoogleApiKey == true
        val style = SettingsStore.getDashStyle(context).resolve(isSystemInDarkTheme())
        Box(modifier.fillMaxSize().background(colors.surf1)) {
            if (archives.isNotEmpty()) {
                val map = mapViewContent(preview, MapContent(style, archives, preview.routePoints,
                    preview.routeColor.toArgb(), preview.routeWidth, includeAlternatives = true))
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
                                onClick = { onOpenOfflineZones(zoneCoverageIssue.requiredZone?.key) },
                                variant = BtnVariant.Primary,
                                size = BtnSize.Sm,
                            )
                        }
                    }
                }

                val travelMode = preview.travelMode
                val onTravelModeChange = preview.onTravelModeChange
                val onRequestCurrentLocation = preview.onRequestCurrentLocation
                val showTravelModeToggle =
                    !preview.navMode && travelMode != null && onTravelModeChange != null
                val showRecenterButton =
                    preview.hasLocationPermission && onRequestCurrentLocation != null
                if (showTravelModeToggle || showRecenterButton) {
                    val mapScope = rememberCoroutineScope()
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset { IntOffset(0, -(preview.bottomOverlayOffsetPx?.invoke() ?: 0)) }
                            .padding(bottom = 12.dp, end = 16.dp),
                    ) {
                        if (!preview.navMode && travelMode != null && onTravelModeChange != null) {
                            MapTravelModeToggle(
                                selected = travelMode,
                                onSelect = onTravelModeChange,
                            )
                        }
                        if (preview.hasLocationPermission && onRequestCurrentLocation != null) {
                            NavBeamIconButton(
                                icon = NavBeamIcons.Recenter,
                                onClick = {
                                    onRequestCurrentLocation { lat, lng ->
                                        mapScope.launch(dispatchers.main) {
                                            map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), 15.0))
                                        }
                                    }
                                },
                            )
                        }
                    }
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
                        imageVector = NavBeamIcons.Download,
                        contentDescription = null,
                        tint = colors.alert,
                        modifier = Modifier.size(36.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = when {
                            zoneCoverageIssue != null -> "Zone Coverage Required"
                            else -> "Offline map required"
                        },
                        color = colors.textHi,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistFamily,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = when {
                            zoneCoverageIssue != null -> zoneCoverageIssue.message
                            onOpenMapProviderSettings != null && hasGoogleApiKey ->
                                "Download an offline OSM map or switch to Google Maps."
                            onOpenMapProviderSettings != null ->
                                "Download an offline OSM map (no key needed) or add a Google API key."
                            else -> "Download a map zone or import a PMTiles map."
                        },
                        color = colors.textMid,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center,
                        fontFamily = GeistFamily,
                    )
                    if (onOpenOfflineZones != null || onOpenMapProviderSettings != null) {
                        Spacer(Modifier.height(24.dp))
                        Column(
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.widthIn(max = 300.dp),
                        ) {
                            if (onOpenOfflineZones != null) {
                                NavBeamButton(
                                    label = zoneCoverageIssue?.requiredZone?.let { "Download ${it.name}" }
                                        ?: "Download OSM",
                                    icon = NavBeamIcons.Download,
                                    onClick = { onOpenOfflineZones(zoneCoverageIssue?.requiredZone?.key) },
                                    variant = BtnVariant.Primary,
                                    size = BtnSize.Md,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (onOpenMapProviderSettings != null) {
                                NavBeamButton(
                                    label = if (hasGoogleApiKey) "Switch to Google Maps" else "Add Google API Key",
                                    icon = if (hasGoogleApiKey) NavBeamIcons.Route else NavBeamIcons.Lock,
                                    onClick = onOpenMapProviderSettings,
                                    variant = BtnVariant.Secondary,
                                    size = BtnSize.Md,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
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

    @Composable
    private fun mapViewContent(preview: MapPreview, content: MapContent): MapLibreMap? {
        val context = LocalContext.current
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val density = LocalDensity.current
        val tap = rememberUpdatedState(preview.onMapClick)
        val selectAlt = rememberUpdatedState(preview.onSelectRouteOption)
        var map by remember(context, lifecycle) { mutableStateOf<MapLibreMap?>(null) }
        val calloutMarkerRoutes = remember(context, lifecycle) { HashMap<Long, Int>() }
        val view = remember(context, lifecycle) {
            MapView(context, MapLibreMapOptions.createFromAttributes(context)
                .textureMode(true).logoEnabled(false).attributionEnabled(false)).apply { onCreate(null) }
        }
        DisposableEffect(view, lifecycle) {
            var destroyed = false
            var resumed = false
            var started = false
            fun pause() { if (resumed) { view.onPause(); resumed = false } }
            fun stop() { pause(); if (started) { view.onStop(); started = false } }
            fun destroy() {
                if (!destroyed) {
                    stop()
                    destroyed = true
                    map = null
                    view.onDestroy()
                }
            }
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                    Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                    Lifecycle.Event.ON_PAUSE -> pause()
                    Lifecycle.Event.ON_STOP -> stop()
                    Lifecycle.Event.ON_DESTROY -> destroy()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            view.getMapAsync { ready ->
                if (!destroyed) {
                    ready.setOnMarkerClickListener { marker ->
                        val routeIdx = calloutMarkerRoutes[marker.id]
                        if (routeIdx != null) {
                            selectAlt.value?.invoke(routeIdx)
                            true
                        } else {
                            false
                        }
                    }
                    ready.addOnMapClickListener { point ->
                        val altHandler = selectAlt.value
                        if (altHandler != null) {
                            val screenPt = ready.projection.toScreenLocation(point)
                            val slopPx = 24f * density.density
                            val tapRect = RectF(
                                screenPt.x - slopPx,
                                screenPt.y - slopPx,
                                screenPt.x + slopPx,
                                screenPt.y + slopPx,
                            )
                            val hitIdx = ready.queryRenderedFeatures(tapRect, "route-alt-line")
                                .firstOrNull()
                                ?.getNumberProperty("routeIndex")
                                ?.toInt()
                            if (hitIdx != null) {
                                altHandler(hitIdx)
                                return@addOnMapClickListener true
                            }
                        }
                        tap.value?.invoke(point.latitude, point.longitude)
                        tap.value != null
                    }
                    map = ready
                }
            }
            onDispose {
                lifecycle.removeObserver(observer)
                destroy()
            }
        }
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        val ready = map ?: return null
        var loadedStyle by remember(ready) { mutableStateOf<Style?>(null) }
        val baseStyleKey = content.style to content.archives
        LaunchedEffect(ready, baseStyleKey) {
            loadedStyle = null
            val json = withContext(dispatchers.io) { styles.build(content.copy(route = emptyList())) }
            ready.setStyle(Style.Builder().fromJson(json)) { styleObj ->
                if (map === ready) {
                    loadedStyle = styleObj
                }
            }
        }
        val activeStyle = loadedStyle?.takeIf { it.isFullyLoaded }
        var flowStyleReady by remember(ready, activeStyle) { mutableStateOf(false) }
        LaunchedEffect(ready, activeStyle) {
            val styleObj = activeStyle ?: return@LaunchedEffect
            flowStyleReady = false
            if (styleObj.getImage(osmFlowFrameId(0)) == null) {
                val frames = withContext(dispatchers.default) { createOsmRoutePatternFrames() }
                frames.forEachIndexed { idx, bmp ->
                    styleObj.addImage(osmFlowFrameId(idx), bmp)
                }
            }
            if (styleObj.getLayer(OSM_FLOW_LAYER_ID) == null) {
                val flowLayer = LineLayer(OSM_FLOW_LAYER_ID, "route").withProperties(
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.linePattern(osmFlowFrameId(0)),
                    PropertyFactory.visibility(Property.NONE),
                )
                if (styleObj.getLayer("route-line") != null) {
                    styleObj.addLayerAbove(flowLayer, "route-line")
                } else {
                    styleObj.addLayer(flowLayer)
                }
            }
            flowStyleReady = true
        }
        LaunchedEffect(ready, activeStyle, content.route, preview.routeOptions, preview.selectedRouteIndex) {
            val styleObj = activeStyle ?: return@LaunchedEffect
            val (routeGeoJson, altGeoJson) = withContext(dispatchers.io) {
                styles.routeGeoJson(content.route) to styles.alternativeRoutesGeoJson(
                    routeOptions = preview.routeOptions.map { it.geometry },
                    selectedIndex = preview.selectedRouteIndex,
                )
            }
            styleObj.getSourceAs<GeoJsonSource>("route-alt")?.setGeoJson(altGeoJson)
            styleObj.getSourceAs<GeoJsonSource>("route")?.setGeoJson(routeGeoJson)
        }
        LaunchedEffect(ready, activeStyle, flowStyleReady, content.color, content.width) {
            val styleObj = activeStyle ?: return@LaunchedEffect
            val color = styles.routeLineColor(content.color)
            val casingExpr = Expression.raw(styles.routeCasingWidthExpressionJson(content.width))
            val lineExpr = Expression.raw(styles.routeLineWidthExpressionJson(content.width))
            styleObj.getLayerAs<LineLayer>("route-alt-casing")?.setProperties(
                PropertyFactory.lineWidth(casingExpr),
            )
            styleObj.getLayerAs<LineLayer>("route-alt-line")?.setProperties(
                PropertyFactory.lineWidth(lineExpr),
            )
            styleObj.getLayerAs<LineLayer>("route-casing")?.setProperties(
                PropertyFactory.lineWidth(casingExpr),
            )
            styleObj.getLayerAs<LineLayer>("route-line")?.setProperties(
                PropertyFactory.lineColor(color),
                PropertyFactory.lineWidth(lineExpr),
            )
            if (flowStyleReady) {
                styleObj.getLayerAs<LineLayer>(OSM_FLOW_LAYER_ID)?.setProperties(
                    PropertyFactory.lineWidth(lineExpr),
                )
            }
        }
        LaunchedEffect(ready, activeStyle, flowStyleReady, preview.routeAnimated, preview.routePoints) {
            val styleObj = activeStyle ?: return@LaunchedEffect
            if (!flowStyleReady) return@LaunchedEffect
            val flowLayer = styleObj.getLayerAs<LineLayer>(OSM_FLOW_LAYER_ID) ?: return@LaunchedEffect
            if (!preview.routeAnimated || preview.routePoints.size < 2) {
                flowLayer.setProperties(PropertyFactory.visibility(Property.NONE))
                return@LaunchedEffect
            }
            flowLayer.setProperties(PropertyFactory.visibility(Property.VISIBLE))
            var lastFrame = -1
            while (isActive) {
                withFrameNanos { frameNanos ->
                    val nextFrame = routeFlowFrameIndex(frameNanos / 1_000_000L)
                    if (nextFrame != lastFrame) {
                        lastFrame = nextFrame
                        flowLayer.setProperties(PropertyFactory.linePattern(osmFlowFrameId(nextFrame)))
                    }
                }
            }
        }
        LaunchedEffect(
            ready,
            activeStyle,
            preview.routePoints,
            preview.stops,
            preview.dest,
            preview.routeOptions,
            preview.selectedRouteIndex,
            preview.routeColor,
        ) {
            if (activeStyle == null) return@LaunchedEffect
            calloutMarkerRoutes.clear()
            ready.annotations.toList().forEach { ready.removeAnnotation(it) }
            val icons = IconFactory.getInstance(context)
            for (marker in buildRouteMapMarkers(preview.routePoints, preview.stops, preview.dest)) {
                val bitmap: Bitmap = when (val kind = marker.kind) {
                    RouteMarkerKind.Start -> routeStartDotBitmap()
                    is RouteMarkerKind.Stop -> routeStopBadgeBitmap(kind.label)
                    RouteMarkerKind.End -> routeDestPinBitmap()
                }
                ready.addMarker(MarkerOptions().position(LatLng(marker.lat, marker.lng)).icon(icons.fromBitmap(bitmap)))
            }
            if (preview.routeOptions.size > 1 && !preview.navMode) {
                val accentArgb = preview.routeColor.toArgb()
                val callouts = buildRouteCallouts(preview.routeOptions, preview.selectedRouteIndex)
                for (callout in callouts) {
                    val bmp = routeCalloutBitmap(
                        durationText = callout.durationText,
                        deltaText = callout.deltaText,
                        selected = callout.selected,
                        accentColor = accentArgb,
                        density = density.density,
                    )
                    val added = ready.addMarker(
                        MarkerOptions()
                            .position(LatLng(callout.lat, callout.lng))
                            .icon(icons.fromBitmap(bmp))
                    )
                    calloutMarkerRoutes[added.id] = callout.routeIndex
                }
            }
        }
        val top = preview.offlineZones?.topOverlayOverlapPx
            ?: with(density) { preview.viewportPadding.calculateTopPadding().roundToPx() }
        val bottom = preview.offlineZones?.settledBottomOverlapPx
            ?: with(density) { preview.viewportPadding.calculateBottomPadding().roundToPx() }
        val fitPoints = remember(preview.routeOptions, preview.routePoints) {
            if (preview.routeOptions.size > 1) preview.routeOptions.flatMap { it.geometry } else preview.routePoints
        }
        LaunchedEffect(ready, fitPoints, preview.dest, preview.navMode, preview.riderLat, preview.riderLng, top, bottom) {
            val route = fitPoints
            val riderLat = preview.riderLat
            val riderLng = preview.riderLng
            val dest = preview.dest
            when {
                preview.navMode && riderLat != null && riderLng != null -> {
                    ready.cameraPosition = CameraPosition.Builder().target(LatLng(riderLat, riderLng))
                        .zoom(15.0).bearing(preview.riderBearing.toDouble()).build()
                }
                route.distinct().size >= 2 -> {
                    val bounds = LatLngBounds.Builder().includes(route.map { LatLng(it.lat, it.lng) }).build()
                    ready.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 32, top + 32, 32, bottom + 32))
                }
                dest != null -> ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(dest.first, dest.second), 13.0))
                else -> ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(20.5937, 78.9629), 4.0))
            }
        }
        return ready
    }
}
