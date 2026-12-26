package io.github.saltmango.navbeam.system.osm

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.RectF
import android.location.Location
import android.os.SystemClock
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.saltmango.navbeam.R
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.SettingsStore
import io.github.saltmango.navbeam.core.map.InAppMapRenderer
import io.github.saltmango.navbeam.core.map.MapPreview
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.dash.render.Mercator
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
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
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
import kotlin.math.roundToInt

private const val OSM_FLOW_LAYER_ID = "route-flow-layer"
private const val OSM_FOLLOW_ZOOM = 15.5
private const val OSM_TAG = "OsmInAppMapRenderer"

internal fun shouldEnableOsmUserLocation(
    hasLocationPermission: Boolean,
    fineGranted: Boolean,
    coarseGranted: Boolean,
): Boolean = hasLocationPermission && (fineGranted || coarseGranted)

internal fun resolveOsmLocationRenderMode(navMode: Boolean): Int =
    if (navMode) RenderMode.GPS else RenderMode.COMPASS

internal fun resolveOsmLocationPriority(fineGranted: Boolean): Int =
    if (fineGranted) {
        LocationEngineRequest.PRIORITY_HIGH_ACCURACY
    } else {
        LocationEngineRequest.PRIORITY_BALANCED_POWER_ACCURACY
    }

internal fun buildUserLocationFix(
    lat: Double,
    lng: Double,
    bearing: Float = 0f,
    accuracyMeters: Float = 15f,
    timeMs: Long = System.currentTimeMillis(),
    elapsedNanos: Long = SystemClock.elapsedRealtimeNanos(),
): Location = Location("navbeam").apply {
    latitude = lat
    longitude = lng
    this.bearing = bearing
    accuracy = accuracyMeters
    time = timeMs
    elapsedRealtimeNanos = elapsedNanos
}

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
        val activeTheme = preview.osmMapTheme ?: OsmMapTheme.resolve(
            SettingsStore.getOsmMapTheme(context),
            style,
        )
        Box(modifier.fillMaxSize().background(colors.surf1)) {
            if (archives.isNotEmpty()) {
                val map = mapViewContent(
                    preview,
                    MapContent(
                        style = style,
                        archives = archives,
                        route = preview.routePoints,
                        color = preview.routeColor.toArgb(),
                        width = preview.routeWidth,
                        includeAlternatives = true,
                        theme = activeTheme,
                    ),
                )
                if (zoneCoverageIssue != null) {
                    val topOverlapPx = preview.offlineZones.topOverlayOverlapPx
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .then(
                                if (topOverlapPx > 0) {
                                    Modifier
                                        .offset { IntOffset(0, topOverlapPx) }
                                        .padding(horizontal = 16.dp)
                                } else {
                                    Modifier
                                        .statusBarsPadding()
                                        .padding(top = 84.dp, start = 16.dp, end = 16.dp)
                                },
                            )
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
                val onOsmMapThemeChange = preview.onOsmMapThemeChange
                val onRequestCurrentLocation = preview.onRequestCurrentLocation
                val showThemePicker = !preview.navMode && onOsmMapThemeChange != null
                val showTravelModeToggle =
                    !preview.navMode && travelMode != null && onTravelModeChange != null
                val showRecenterButton =
                    preview.showRecenterButton &&
                        preview.hasLocationPermission &&
                        onRequestCurrentLocation != null
                if (showThemePicker || showTravelModeToggle || showRecenterButton) {
                    val mapScope = rememberCoroutineScope()
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset { IntOffset(0, -(preview.bottomOverlayOffsetPx?.invoke() ?: 0)) }
                            .padding(bottom = 12.dp, end = 16.dp),
                    ) {
                        if (showThemePicker) {
                            OsmMapThemeButtonAndMenu(
                                selectedTheme = activeTheme,
                                onSelectTheme = onOsmMapThemeChange,
                            )
                        }
                        if (showTravelModeToggle) {
                            MapTravelModeToggle(
                                selected = travelMode,
                                onSelect = onTravelModeChange,
                            )
                        }
                        if (showRecenterButton) {
                            NavBeamIconButton(
                                icon = NavBeamIcons.Recenter,
                                onClick = {
                                    onRequestCurrentLocation { lat, lng ->
                                        mapScope.launch(dispatchers.main) {
                                            val activeMap = map ?: return@launch
                                            pushLocationFixToMap(activeMap, lat, lng)
                                            activeMap.animateCamera(
                                                CameraUpdateFactory.newLatLngZoom(
                                                    LatLng(lat, lng),
                                                    OSM_FOLLOW_ZOOM,
                                                ),
                                                450,
                                            )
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

            if (preview.showAttribution) {
                val badgeIsDark = if (archives.isNotEmpty()) activeTheme.isDark else colors.isDark
                val glassBg = Brush.verticalGradient(
                    colors = if (badgeIsDark) {
                        listOf(
                            Color(0xFF0E1B26).copy(alpha = 0.74f),
                            Color(0xFF081018).copy(alpha = 0.86f),
                        )
                    } else {
                        listOf(
                            Color.White.copy(alpha = 0.86f),
                            Color(0xFFF4F7FA).copy(alpha = 0.78f),
                        )
                    },
                )
                val glassBorder = if (badgeIsDark) {
                    Color.White.copy(alpha = 0.24f)
                } else {
                    Color(0xFF0E1B26).copy(alpha = 0.16f)
                }
                val badgeTextColor = if (badgeIsDark) {
                    Color(0xFFF1F5F9).copy(alpha = 0.90f)
                } else {
                    Color(0xFF0E1B26).copy(alpha = 0.88f)
                }

                Text(
                    text = OsmAttribution.DASH_BADGE,
                    color = badgeTextColor,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = GeistFamily,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .then(
                            if (preview.bottomOverlayOffsetPx != null) {
                                Modifier
                                    .offset { IntOffset(0, -preview.bottomOverlayOffsetPx.invoke()) }
                                    .padding(start = 12.dp, bottom = 12.dp)
                            } else {
                                Modifier.padding(start = 12.dp, bottom = 10.dp)
                            },
                        )
                        .clip(CircleShape)
                        .background(glassBg)
                        .border(0.75.dp, glassBorder, CircleShape)
                        .clickable { uriHandler.openUri(OsmAttribution.COPYRIGHT_URL) }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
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
        val baseStyleKey = content.theme to content.archives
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
            preview.navMode,
        ) {
            if (activeStyle == null) return@LaunchedEffect
            calloutMarkerRoutes.clear()
            ready.annotations.toList().forEach { ready.removeAnnotation(it) }
            val icons = IconFactory.getInstance(context)
            for (marker in buildRouteMapMarkers(
                routePoints = preview.routePoints,
                stops = preview.stops,
                dest = preview.dest,
                showStartMarker = !preview.navMode,
            )) {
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

        val fineGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val locationEnabled = shouldEnableOsmUserLocation(
            hasLocationPermission = preview.hasLocationPermission,
            fineGranted = fineGranted,
            coarseGranted = coarseGranted,
        )
        val locationScope = rememberCoroutineScope()
        val locationOptions = remember(context) {
            LocationComponentOptions.builder(context)
                .foregroundDrawable(R.drawable.navbeam_user_location_dot)
                .foregroundDrawableStale(R.drawable.navbeam_user_location_dot)
                .backgroundDrawable(R.drawable.navbeam_user_location_bg)
                .backgroundDrawableStale(R.drawable.navbeam_user_location_bg)
                .bearingDrawable(R.drawable.navbeam_user_location_bearing)
                .accuracyColor(android.graphics.Color.rgb(66, 133, 244))
                .accuracyAlpha(0.15f)
                .enableStaleState(false)
                .build()
        }

        LaunchedEffect(ready, activeStyle, locationEnabled, fineGranted, preview.navMode) {
            val styleObj = activeStyle ?: return@LaunchedEffect
            if (!styleObj.isFullyLoaded) return@LaunchedEffect
            val lc = ready.locationComponent
            if (!locationEnabled) {
                if (lc.isLocationComponentActivated) {
                    runCatching { lc.isLocationComponentEnabled = false }
                }
                return@LaunchedEffect
            }
            val priority = resolveOsmLocationPriority(fineGranted)
            runCatching {
                if (!lc.isLocationComponentActivated) {
                    lc.activateLocationComponent(
                        LocationComponentActivationOptions.builder(context, styleObj)
                            .locationComponentOptions(locationOptions)
                            .useDefaultLocationEngine(true)
                            .locationEngineRequest(
                                LocationEngineRequest.Builder(1000L)
                                    .setFastestInterval(0L)
                                    .setPriority(priority)
                                    .build()
                            )
                            .build()
                    )
                } else {
                    lc.applyStyle(locationOptions)
                }
                enableOsmLocationComponent(lc)
                lc.cameraMode = CameraMode.NONE
                lc.renderMode = resolveOsmLocationRenderMode(preview.navMode)
                if (preview.riderLat == null && preview.riderLng == null && lc.lastKnownLocation == null) {
                    preview.onRequestCurrentLocation?.invoke { lat, lng ->
                        locationScope.launch(dispatchers.main) {
                            if (map === ready) {
                                pushLocationFixToMap(ready, lat, lng)
                            }
                        }
                    }
                }
            }.onFailure { err ->
                AppLog.w(OSM_TAG, "Failed to activate OSM location component: ${err.message}")
            }
        }

        LaunchedEffect(
            ready,
            activeStyle,
            locationEnabled,
            preview.riderLat,
            preview.riderLng,
            preview.riderBearing,
        ) {
            if (!locationEnabled || activeStyle == null) return@LaunchedEffect
            val lat = preview.riderLat ?: return@LaunchedEffect
            val lng = preview.riderLng ?: return@LaunchedEffect
            pushLocationFixToMap(ready, lat, lng, preview.riderBearing)
        }

        val top = preview.offlineZones?.topOverlayOverlapPx
            ?: with(density) { preview.viewportPadding.calculateTopPadding().roundToPx() }
        val bottom = preview.offlineZones?.settledBottomOverlapPx
            ?: with(density) { preview.viewportPadding.calculateBottomPadding().roundToPx() }
        val fitPoints = remember(preview.routeOptions, preview.routePoints) {
            if (preview.routeOptions.size > 1) preview.routeOptions.flatMap { it.geometry } else preview.routePoints
        }
        val hasRouteToFit = fitPoints.distinct().size >= 2

        var locatedPreviewCenter by remember(ready) { mutableStateOf<Pair<Double, Double>?>(null) }
        val zoomOverride = preview.zoomOverride
        val hasCameraOverride = zoomOverride != null || preview.panOffsetXPx != 0f || preview.panOffsetYPx != 0f

        LaunchedEffect(
            ready, preview.navMode, preview.riderLat, preview.riderLng, preview.riderBearing,
            hasCameraOverride,
        ) {
            if (hasCameraOverride || !preview.navMode) return@LaunchedEffect
            val riderLat = preview.riderLat ?: return@LaunchedEffect
            val riderLng = preview.riderLng ?: return@LaunchedEffect
            ready.cameraPosition = CameraPosition.Builder().target(LatLng(riderLat, riderLng))
                .zoom(15.0).bearing(preview.riderBearing.toDouble()).build()
        }

        LaunchedEffect(ready, fitPoints, preview.navMode, hasRouteToFit, top, bottom, hasCameraOverride) {
            if (hasCameraOverride || preview.navMode || !hasRouteToFit) return@LaunchedEffect
            val edgePaddingPx = (28f * density.density).roundToInt()
            val bounds = LatLngBounds.Builder().includes(fitPoints.map { LatLng(it.lat, it.lng) }).build()
            ready.moveCamera(
                CameraUpdateFactory.newLatLngBounds(
                    bounds,
                    edgePaddingPx,
                    top + edgePaddingPx,
                    edgePaddingPx,
                    bottom + edgePaddingPx,
                )
            )
        }

        val allowAutoCenterOnUser by rememberUpdatedState(
            !preview.navMode &&
                !hasRouteToFit &&
                preview.dest == null &&
                preview.riderLat == null &&
                preview.riderLng == null
        )

        LaunchedEffect(ready, preview.dest, preview.navMode, hasRouteToFit, locationEnabled, hasCameraOverride) {
            if (preview.navMode || hasRouteToFit) return@LaunchedEffect
            val dest = preview.dest
            val riderLat = preview.riderLat
            val riderLng = preview.riderLng
            when {
                hasCameraOverride && riderLat == null && riderLng == null &&
                    locationEnabled && preview.onRequestCurrentLocation != null && locatedPreviewCenter == null -> {
                    preview.onRequestCurrentLocation.invoke { lat, lng ->
                        locationScope.launch(dispatchers.main) {
                            if (map === ready) {
                                pushLocationFixToMap(ready, lat, lng)
                                locatedPreviewCenter = lat to lng
                            }
                        }
                    }
                }
                hasCameraOverride -> Unit
                dest != null -> ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(dest.first, dest.second), 13.0))
                riderLat != null && riderLng != null -> {
                    ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(riderLat, riderLng), OSM_FOLLOW_ZOOM))
                }
                locationEnabled && preview.onRequestCurrentLocation != null -> {
                    if (ready.cameraPosition.zoom < 5.0) {
                        ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(20.5937, 78.9629), 4.0))
                    }
                    preview.onRequestCurrentLocation.invoke { lat, lng ->
                        locationScope.launch(dispatchers.main) {
                            if (map === ready) {
                                pushLocationFixToMap(ready, lat, lng)
                                locatedPreviewCenter = lat to lng
                                if (allowAutoCenterOnUser) {
                                    ready.animateCamera(
                                        CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), OSM_FOLLOW_ZOOM),
                                        450,
                                    )
                                }
                            }
                        }
                    }
                }
                else -> ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(20.5937, 78.9629), 4.0))
            }
        }

        LaunchedEffect(
            ready,
            hasCameraOverride,
            zoomOverride,
            preview.panOffsetXPx,
            preview.panOffsetYPx,
            preview.riderLat,
            preview.riderLng,
            preview.dest,
            locatedPreviewCenter,
            fitPoints,
        ) {
            if (!hasCameraOverride) return@LaunchedEffect
            val baseCenter = when {
                preview.riderLat != null && preview.riderLng != null -> preview.riderLat to preview.riderLng
                locatedPreviewCenter != null -> locatedPreviewCenter!!
                preview.dest != null -> preview.dest
                fitPoints.isNotEmpty() -> fitPoints.first().let { it.lat to it.lng }
                else -> null
            } ?: return@LaunchedEffect
            val dashZoom = zoomOverride ?: 16
            val (lat, lng) = Mercator.offsetLatLng(
                lat = baseCenter.first,
                lng = baseCenter.second,
                zoom = dashZoom,
                panX = preview.panOffsetXPx,
                panY = preview.panOffsetYPx,
            )
            val mapZoom = (dashZoom - 1).coerceAtLeast(0).toDouble()
            ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), mapZoom))
        }
        return ready
    }

    @SuppressLint("MissingPermission")
    private fun enableOsmLocationComponent(locationComponent: org.maplibre.android.location.LocationComponent) {
        locationComponent.isLocationComponentEnabled = true
    }

    private fun pushLocationFixToMap(
        map: MapLibreMap,
        lat: Double,
        lng: Double,
        bearing: Float = 0f,
    ) {
        val lc = map.locationComponent
        if (!lc.isLocationComponentActivated || !lc.isLocationComponentEnabled) return
        val fix = buildUserLocationFix(lat = lat, lng = lng, bearing = bearing)
        runCatching { lc.forceLocationUpdate(fix) }
            .onFailure { AppLog.w(OSM_TAG, "Failed to update OSM user location: ${it.message}") }
    }
}
