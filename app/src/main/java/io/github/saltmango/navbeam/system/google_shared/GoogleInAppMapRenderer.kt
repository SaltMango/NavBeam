package io.github.saltmango.navbeam.system.google_shared

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.*
import com.google.maps.android.compose.*
import io.github.saltmango.navbeam.core.SettingsStore
import io.github.saltmango.navbeam.core.map.DashStylePreference
import io.github.saltmango.navbeam.core.map.InAppMapRenderer
import io.github.saltmango.navbeam.core.map.MapKeyStore
import io.github.saltmango.navbeam.core.map.MapPreview
import io.github.saltmango.navbeam.core.map.RouteWidthScale
import io.github.saltmango.navbeam.dash.render.Mercator
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.MapTravelModeToggle
import io.github.saltmango.navbeam.ui.components.NavBeamIconButton
import io.github.saltmango.navbeam.ui.components.ROUTE_DEST_PIN_TIP_Y_FRACTION
import io.github.saltmango.navbeam.ui.components.RouteMarkerKind
import io.github.saltmango.navbeam.ui.components.buildRouteCallouts
import io.github.saltmango.navbeam.ui.components.buildRouteMapMarkers
import io.github.saltmango.navbeam.ui.components.createGoogleRouteTextureFrames
import io.github.saltmango.navbeam.ui.components.routeCalloutBitmap
import io.github.saltmango.navbeam.ui.components.routeDestPinBitmap
import io.github.saltmango.navbeam.ui.components.routeFlowFrameIndex
import io.github.saltmango.navbeam.ui.components.routeStartDotBitmap
import io.github.saltmango.navbeam.ui.components.routeStopBadgeBitmap
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.round

private const val FOLLOW_ZOOM = 15.5f
private const val NAV_ZOOM = 17.5f
private const val NAV_TILT = 45.0f

internal class GoogleInAppMapRenderer(private val keys: MapKeyStore) : InAppMapRenderer {
    @Composable
    override fun Render(preview: MapPreview, modifier: Modifier) {
        GooglePreview(preview, modifier, keys)
    }
}

@Composable
private fun GooglePreview(preview: MapPreview, modifier: Modifier, keys: MapKeyStore) {
    val riderLat = preview.riderLat
    val riderLng = preview.riderLng
    val dest = preview.dest
    val stops = preview.stops
    val routePoints = preview.routePoints
    val routeOptions = preview.routeOptions
    val selectedRouteIndex = preview.selectedRouteIndex
    val onSelectRouteOption = preview.onSelectRouteOption
    val hasLocationPermission = preview.hasLocationPermission
    val fitRoute = preview.fitRoute
    val navMode = preview.navMode
    val riderBearing = preview.riderBearing
    val routeColor = preview.routeColor
    val routeWidth = preview.routeWidth
    val routeAnimated = preview.routeAnimated
    val onRequestCurrentLocation = preview.onRequestCurrentLocation
    val onMapClick = preview.onMapClick
    val bottomOverlayOffsetPx = preview.bottomOverlayOffsetPx
    val viewportPadding = preview.viewportPadding
    val zoomOverride = preview.zoomOverride
    val panOffsetXPx = preview.panOffsetXPx
    val panOffsetYPx = preview.panOffsetYPx
    val hasCameraOverride = zoomOverride != null || panOffsetXPx != 0f || panOffsetYPx != 0f
    var locatedPreviewCenter by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val context = LocalContext.current
    val colors = NavBeamTheme.colors
    val playServicesStatus = remember(context) {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
    }
    if (playServicesStatus != ConnectionResult.SUCCESS) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = modifier.fillMaxSize().background(colors.surf1).padding(24.dp),
        ) {
            Icon(
                imageVector = NavBeamIcons.ErrorOutline,
                contentDescription = null,
                tint = colors.alert,
                modifier = Modifier.size(34.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Google Play Services unavailable",
                color = colors.textHi,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistFamily,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Update Google Play Services or switch to OpenStreetMap offline mode in Menu.",
                color = colors.textLo,
                fontSize = 12.5.sp,
                textAlign = TextAlign.Center,
                fontFamily = GeistFamily,
            )
        }
        return
    }

    val currentKey = keys.getKey()
    val mapsContext = remember(context, currentKey) { wrapContextWithMapsApiKey(context, keys::getKey) }
    val cameraPositionState = rememberCameraPositionState()
    val systemDark = isSystemInDarkTheme()
    val dashStylePref = SettingsStore.getDashStyle(context)
    val mapColorScheme = remember(dashStylePref, systemDark) {
        when (dashStylePref) {
            DashStylePreference.Day -> ComposeMapColorScheme.LIGHT
            DashStylePreference.Night -> ComposeMapColorScheme.DARK
            DashStylePreference.Auto -> ComposeMapColorScheme.FOLLOW_SYSTEM
        }
    }

    val uiSettings = remember {
        MapUiSettings(
            compassEnabled = false,
            myLocationButtonEnabled = false,
            rotationGesturesEnabled = false,
            tiltGesturesEnabled = false,
            zoomControlsEnabled = false,
            mapToolbarEnabled = false,
        )
    }

    val properties = remember(navMode, hasLocationPermission) {
        MapProperties(
            isMyLocationEnabled = hasLocationPermission && (
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.ACCESS_FINE_LOCATION
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
                    androidx.core.content.ContextCompat.checkSelfPermission(
                        context, android.Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                ),
            isTrafficEnabled = true,
        )
    }

    var mapsReady by remember(mapsContext) { mutableStateOf(false) }
    var latestRendererReady by remember(mapsContext) { mutableStateOf(false) }
    var isMapLoaded by remember(mapsContext) { mutableStateOf(false) }
    var riderIcon by remember { mutableStateOf<BitmapDescriptor?>(null) }
    var startIcon by remember { mutableStateOf<BitmapDescriptor?>(null) }
    var destIcon by remember { mutableStateOf<BitmapDescriptor?>(null) }

    LaunchedEffect(mapsContext) {
        MapsKeyManager.applyKey(mapsContext, currentKey)
        MapsInitializer.initialize(mapsContext, MapsInitializer.Renderer.LATEST) { renderer ->
            latestRendererReady = renderer == MapsInitializer.Renderer.LATEST
            mapsReady = true
        }
        mapsReady = true
        riderIcon = BitmapDescriptorFactory.fromBitmap(chevronBitmap())
        startIcon = BitmapDescriptorFactory.fromBitmap(routeStartDotBitmap())
        destIcon = BitmapDescriptorFactory.fromBitmap(routeDestPinBitmap())
    }

    val coroutineScope = rememberCoroutineScope()

    fun recenterCameraToCurrentLocation() {
        onRequestCurrentLocation?.invoke { lat, lng ->
            coroutineScope.launch {
                cameraPositionState.animate(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.builder()
                            .target(LatLng(lat, lng))
                            .zoom(FOLLOW_ZOOM)
                            .build()
                    )
                )
            }
        }
    }

    val density = LocalDensity.current.density
    val flowTextureDescriptors = remember(mapsReady, mapsContext) {
        if (!mapsReady) emptyList()
        else createGoogleRouteTextureFrames().map { bmp ->
            BitmapDescriptorFactory.fromBitmap(bmp)
        }
    }
    val flowSpanFrames = remember(flowTextureDescriptors, routePoints.size) {
        if (flowTextureDescriptors.isEmpty() || routePoints.size < 2) {
            emptyList()
        } else {
            val segments = routePoints.size.toDouble()
            flowTextureDescriptors.map { descriptor ->
                listOf(
                    StyleSpan(
                        StrokeStyle.transparentColorBuilder()
                            .stamp(TextureStyle.newBuilder(descriptor).build())
                            .build(),
                        segments,
                    ),
                )
            }
        }
    }
    var flowFrameIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(mapsReady, latestRendererReady, isMapLoaded, routeAnimated, flowSpanFrames) {
        if (!mapsReady || !latestRendererReady || !isMapLoaded || !routeAnimated || flowSpanFrames.isEmpty()) {
            flowFrameIndex = 0
            return@LaunchedEffect
        }
        while (isActive) {
            withFrameNanos { frameNanos ->
                val next = routeFlowFrameIndex(frameNanos / 1_000_000L)
                if (next != flowFrameIndex) {
                    flowFrameIndex = next
                }
            }
        }
    }

    Box(modifier = modifier.background(colors.surf1)) {
        if (mapsReady) {
            CompositionLocalProvider(LocalContext provides mapsContext) {
                GoogleMap(
                    modifier = Modifier.fillMaxSize(),
                    cameraPositionState = cameraPositionState,
                    contentPadding = viewportPadding,
                    uiSettings = uiSettings,
                    properties = properties,
                    mapColorScheme = mapColorScheme,
                    onMapLoaded = { isMapLoaded = true },
                    onMapClick = { onMapClick?.invoke(it.latitude, it.longitude) },
                ) {
            if (routePoints.size >= 2 || routeOptions.isNotEmpty()) {
                val dynamicRouteWidth by remember(routeWidth) {
                    derivedStateOf {
                        val quantizedZoom = round(cameraPositionState.position.zoom * 4f) / 4f
                        RouteWidthScale.scaledWidth(routeWidth, quantizedZoom)
                    }
                }
                if (routeOptions.size > 1) {
                    routeOptions.forEachIndexed { idx, option ->
                        if (idx != selectedRouteIndex && option.geometry.size >= 2) {
                            val altPts = remember(option.geometry) {
                                option.geometry.map { LatLng(it.lat, it.lng) }
                            }
                            Polyline(
                                points = altPts,
                                color = Color(0xFF475569).copy(alpha = 0.45f),
                                width = dynamicRouteWidth * 1.05f,
                                jointType = JointType.ROUND,
                                startCap = RoundCap(),
                                endCap = RoundCap(),
                                zIndex = 0f,
                            )
                            Polyline(
                                points = altPts,
                                color = Color(0xFF9FB4CC).copy(alpha = 0.90f),
                                width = dynamicRouteWidth * 0.80f,
                                jointType = JointType.ROUND,
                                startCap = RoundCap(),
                                endCap = RoundCap(),
                                zIndex = 0.2f,
                                clickable = onSelectRouteOption != null,
                                onClick = { onSelectRouteOption?.invoke(idx) },
                            )
                        }
                    }
                }
                if (routePoints.size >= 2) {
                    val primaryPts = remember(routePoints) {
                        routePoints.map { LatLng(it.lat, it.lng) }
                    }
                    Polyline(
                        points = primaryPts,
                        color = routeColor.copy(alpha = if (routeOptions.size > 1) 0.90f else 0.72f),
                        width = dynamicRouteWidth,
                        jointType = JointType.ROUND,
                        startCap = RoundCap(),
                        endCap = RoundCap(),
                        zIndex = 1f,
                    )
                    if (routeAnimated && latestRendererReady && flowSpanFrames.isNotEmpty()) {
                        Polyline(
                            points = primaryPts,
                            spans = flowSpanFrames[flowFrameIndex.coerceIn(0, flowSpanFrames.lastIndex)],
                            width = dynamicRouteWidth,
                            jointType = JointType.ROUND,
                            startCap = RoundCap(),
                            endCap = RoundCap(),
                            zIndex = 1.1f,
                        )
                    }
                }
            }

            if (routeOptions.size > 1 && !navMode) {
                val callouts = remember(routeOptions, selectedRouteIndex) {
                    buildRouteCallouts(routeOptions, selectedRouteIndex)
                }
                val accentArgb = routeColor.toArgb()
                callouts.forEach { callout ->
                    key(callout.routeIndex, callout.lat, callout.lng) {
                        val markerState = remember(callout.routeIndex, callout.lat, callout.lng) {
                            MarkerState(position = LatLng(callout.lat, callout.lng))
                        }
                        val calloutIcon = remember(
                            callout.durationText,
                            callout.deltaText,
                            callout.selected,
                            accentArgb,
                            density,
                            mapsContext,
                        ) {
                            BitmapDescriptorFactory.fromBitmap(
                                routeCalloutBitmap(
                                    durationText = callout.durationText,
                                    deltaText = callout.deltaText,
                                    selected = callout.selected,
                                    accentColor = accentArgb,
                                    density = density,
                                )
                            )
                        }
                        Marker(
                            state = markerState,
                            icon = calloutIcon,
                            anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
                            zIndex = if (callout.selected) 2.5f else 1.5f,
                            onClick = {
                                onSelectRouteOption?.invoke(callout.routeIndex)
                                true
                            },
                        )
                    }
                }
            }

            val markers = remember(routePoints, stops, dest, navMode) {
                buildRouteMapMarkers(
                    routePoints = routePoints,
                    stops = stops,
                    dest = dest,
                    showStartMarker = !navMode,
                )
            }
            markers.forEach { spec ->
                val markerState = remember(spec.lat, spec.lng, spec.kind) {
                    MarkerState(position = LatLng(spec.lat, spec.lng))
                }
                when (spec.kind) {
                    RouteMarkerKind.Start -> {
                        startIcon?.let { icon ->
                            Marker(
                                state = markerState,
                                icon = icon,
                                anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
                                zIndex = 0.5f,
                            )
                        }
                    }
                    is RouteMarkerKind.Stop -> {
                        val stopIcon = remember(spec.kind.label, mapsContext) {
                            BitmapDescriptorFactory.fromBitmap(routeStopBadgeBitmap(spec.kind.label))
                        }
                        Marker(
                            state = markerState,
                            icon = stopIcon,
                            anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
                            zIndex = 0.8f,
                        )
                    }
                    RouteMarkerKind.End -> {
                        destIcon?.let { icon ->
                            Marker(
                                state = markerState,
                                icon = icon,
                                anchor = androidx.compose.ui.geometry.Offset(0.5f, ROUTE_DEST_PIN_TIP_Y_FRACTION),
                                zIndex = 1.0f,
                            )
                        }
                    }
                }
            }

            if (navMode && riderLat != null && riderLng != null) {
                riderIcon?.let { icon ->
                    val riderState = remember(riderLat, riderLng) {
                        MarkerState(position = LatLng(riderLat, riderLng))
                    }
                    Marker(
                        state = riderState,
                        icon = icon,
                        rotation = riderBearing,
                        anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
                        flat = true,
                    )
                }
            }
                }
            }
        }

        val travelMode = preview.travelMode
        val onTravelModeChange = preview.onTravelModeChange
        val showTravelModeToggle = !navMode && travelMode != null && onTravelModeChange != null
        val showRecenterButton =
        preview.showRecenterButton && hasLocationPermission && onRequestCurrentLocation != null
        if (showTravelModeToggle || showRecenterButton) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .then(
                        if (bottomOverlayOffsetPx != null) {
                            Modifier
                                .offset { IntOffset(0, -bottomOverlayOffsetPx()) }
                                .padding(bottom = 12.dp, end = 16.dp)
                        } else {
                            Modifier.padding(bottom = 38.dp, end = 16.dp)
                        },
                    ),
            ) {
                if (!navMode && travelMode != null && onTravelModeChange != null) {
                    MapTravelModeToggle(
                        selected = travelMode,
                        onSelect = onTravelModeChange,
                    )
                }
                if (showRecenterButton) {
                    NavBeamIconButton(
                        icon = NavBeamIcons.Recenter,
                        onClick = ::recenterCameraToCurrentLocation,
                        modifier = Modifier.shadow(
                            elevation = 4.dp,
                            shape = NavBeamTheme.shapes.iconButton,
                            ambientColor = colors.shadow,
                            spotColor = colors.shadow,
                        ),
                    )
                }
            }
        }
    }

    val fitPoints = remember(routeOptions, routePoints) {
        if (routeOptions.size > 1) routeOptions.flatMap { it.geometry } else routePoints
    }
    LaunchedEffect(
        mapsReady, isMapLoaded, riderLat, riderLng, riderBearing, navMode, fitRoute, fitPoints,
        dest, hasLocationPermission, viewportPadding, hasCameraOverride,
    ) {
        if (!mapsReady) return@LaunchedEffect
        if (hasCameraOverride) {
            if (riderLat == null && riderLng == null && hasLocationPermission && locatedPreviewCenter == null) {
                onRequestCurrentLocation?.invoke { lat, lng ->
                    locatedPreviewCenter = lat to lng
                }
            }
            return@LaunchedEffect
        }
        when {
            fitRoute && fitPoints.size >= 2 -> {
                if (!isMapLoaded) return@LaunchedEffect
                val bounds = LatLngBounds.builder().apply {
                    fitPoints.forEach { include(LatLng(it.lat, it.lng)) }
                }.build()
                val boundsPaddingPx = if (viewportPadding == PaddingValues(0.dp)) {
                    220
                } else {
                    (28 * density).toInt()
                }
                cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(bounds, boundsPaddingPx))
            }
            riderLat != null && riderLng != null -> {
                val target = LatLng(riderLat, riderLng)
                val cameraPosition = if (navMode) {
                    CameraPosition.builder()
                        .target(target)
                        .zoom(NAV_ZOOM)
                        .tilt(NAV_TILT)
                        .bearing(riderBearing)
                        .build()
                } else {
                    CameraPosition.builder()
                        .target(target)
                        .zoom(FOLLOW_ZOOM)
                        .build()
                }
                cameraPositionState.animate(CameraUpdateFactory.newCameraPosition(cameraPosition))
            }
            dest != null -> {
                cameraPositionState.animate(
                    CameraUpdateFactory.newLatLngZoom(LatLng(dest.first, dest.second), 13.0f)
                )
            }
            hasLocationPermission -> {
                onRequestCurrentLocation?.invoke { lat, lng ->
                    locatedPreviewCenter = lat to lng
                    coroutineScope.launch {
                        cameraPositionState.animate(
                            CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), FOLLOW_ZOOM)
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(
        mapsReady,
        isMapLoaded,
        hasCameraOverride,
        zoomOverride,
        panOffsetXPx,
        panOffsetYPx,
        riderLat,
        riderLng,
        dest,
        locatedPreviewCenter,
        fitPoints,
    ) {
        if (!mapsReady || !hasCameraOverride) return@LaunchedEffect
        val baseCenter = when {
            riderLat != null && riderLng != null -> riderLat to riderLng
            locatedPreviewCenter != null -> locatedPreviewCenter!!
            dest != null -> dest
            fitPoints.isNotEmpty() -> fitPoints.first().let { it.lat to it.lng }
            else -> null
        } ?: return@LaunchedEffect
        val dashZoom = zoomOverride ?: 16
        val (lat, lng) = Mercator.offsetLatLng(
            lat = baseCenter.first,
            lng = baseCenter.second,
            zoom = dashZoom,
            panX = panOffsetXPx,
            panY = panOffsetYPx,
        )
        val mapZoom = (dashZoom - 1).coerceAtLeast(0).toFloat()
        cameraPositionState.move(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), mapZoom))
    }
}

private fun chevronBitmap(): Bitmap {
    val s = 84
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE
    c.drawCircle(s / 2f, s / 2f, s * 0.34f, p)
    p.color = android.graphics.Color.rgb(66, 133, 244)
    c.drawCircle(s / 2f, s / 2f, s * 0.30f, p)
    p.color = android.graphics.Color.WHITE
    val cx = s / 2f
    c.drawPath(
        Path().apply {
            moveTo(cx, s * 0.24f)
            lineTo(s * 0.72f, s * 0.70f)
            lineTo(cx, s * 0.58f)
            lineTo(s * 0.28f, s * 0.70f)
            close()
        },
        p,
    )
    return bmp
}
