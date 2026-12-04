package io.github.saltmango.navbeam.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.*
import com.google.maps.android.compose.*
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapsKeyManager
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.MapRoute
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import kotlinx.coroutines.launch

private const val FOLLOW_ZOOM = 15.5f
private const val NAV_ZOOM = 17.5f
private const val NAV_TILT = 45.0f

@Composable
fun NavBeamMap(
    riderLat: Double?,
    riderLng: Double?,
    dest: Pair<Double, Double>?,
    stops: List<SharedLocation> = emptyList(),
    routePoints: List<GeoPoint>,
    hasLocationPermission: Boolean,
    modifier: Modifier = Modifier,
    fitRoute: Boolean = false,
    navMode: Boolean = false,
    riderBearing: Float = 0f,
    routeColor: androidx.compose.ui.graphics.Color = MapRoute,
    routeWidth: Float = 8f,
    onRequestCurrentLocation: ((onLocated: (Double, Double) -> Unit) -> Unit)? = null,
    onMapClick: ((LatLng) -> Unit)? = null,
    bottomOverlayOffsetPx: (() -> Int)? = null,
    viewportPadding: PaddingValues = PaddingValues(0.dp),
) {
    val context = LocalContext.current
    val mapsContext = remember(context) { MapsKeyManager.wrapContext(context) }
    val cameraPositionState = rememberCameraPositionState()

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

    var riderIcon by remember { mutableStateOf<BitmapDescriptor?>(null) }
    var destIcon by remember { mutableStateOf<BitmapDescriptor?>(null) }

    LaunchedEffect(mapsContext) {
        MapsInitializer.initialize(mapsContext)
        riderIcon = BitmapDescriptorFactory.fromBitmap(chevronBitmap())
        destIcon = BitmapDescriptorFactory.fromBitmap(destPinBitmap())
    }

    val coroutineScope = rememberCoroutineScope()
    val colors = NavBeamTheme.colors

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

    Box(modifier = modifier) {
        CompositionLocalProvider(LocalContext provides mapsContext) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraPositionState,
                contentPadding = viewportPadding,
                uiSettings = uiSettings,
                properties = properties,
                onMapClick = { onMapClick?.invoke(it) },
            ) {
            if (routePoints.size >= 2) {
                Polyline(
                    points = routePoints.map { LatLng(it.lat, it.lng) },
                    color = routeColor.copy(alpha = 0.65f),
                    width = routeWidth,
                    jointType = JointType.ROUND,
                    startCap = RoundCap(),
                    endCap = RoundCap(),
                )
            }

            if (stops.isNotEmpty()) {
                stops.forEachIndexed { i, stopLoc ->
                    val letter = ('A' + i).toString()
                    val isFirst = i == 0
                    val icon = remember(letter, isFirst) {
                        BitmapDescriptorFactory.fromBitmap(letterPinBitmap(letter, isFirst))
                    }
                    val markerState = remember(stopLoc.lat, stopLoc.lng) {
                        MarkerState(position = LatLng(stopLoc.lat, stopLoc.lng))
                    }
                    Marker(
                        state = markerState,
                        icon = icon,
                        anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
                    )
                }
            } else {
                dest?.let { d ->
                    destIcon?.let { icon ->
                        val destState = remember(d.first, d.second) {
                            MarkerState(position = LatLng(d.first, d.second))
                        }
                        Marker(
                            state = destState,
                            icon = icon,
                            anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
                        )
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

        if (hasLocationPermission && onRequestCurrentLocation != null) {
            NavBeamIconButton(
                icon = NavBeamIcons.Recenter,
                onClick = ::recenterCameraToCurrentLocation,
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
                    )
                    .shadow(
                        elevation = 4.dp,
                        shape = NavBeamTheme.shapes.iconButton,
                        ambientColor = colors.shadow,
                        spotColor = colors.shadow,
                    ),
            )
        }
    }

    val density = LocalDensity.current.density
    LaunchedEffect(riderLat, riderLng, riderBearing, navMode, fitRoute, routePoints, dest, hasLocationPermission, viewportPadding) {
        when {
            fitRoute && routePoints.size >= 2 -> {
                val bounds = LatLngBounds.builder().apply {
                    routePoints.forEach { include(LatLng(it.lat, it.lng)) }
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
                    coroutineScope.launch {
                        cameraPositionState.animate(
                            CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), FOLLOW_ZOOM)
                        )
                    }
                }
            }
        }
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

private fun destPinBitmap(): Bitmap {
    val s = 72
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE
    c.drawCircle(s / 2f, s / 2f, s * 0.30f, p)
    p.color = android.graphics.Color.rgb(234, 67, 53)
    c.drawCircle(s / 2f, s / 2f, s * 0.24f, p)
    p.color = android.graphics.Color.WHITE
    c.drawCircle(s / 2f, s / 2f, s * 0.09f, p)
    return bmp
}

private fun letterPinBitmap(letter: String, isFirst: Boolean): Bitmap {
    val s = 72
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    paint.color = android.graphics.Color.WHITE
    canvas.drawCircle(s / 2f, s / 2f, s * 0.44f, paint)

    paint.color = if (isFirst) android.graphics.Color.rgb(66, 133, 244) else android.graphics.Color.rgb(234, 67, 53)
    canvas.drawCircle(s / 2f, s / 2f, s * 0.38f, paint)

    paint.color = android.graphics.Color.WHITE
    paint.textSize = s * 0.40f
    paint.textAlign = Paint.Align.CENTER
    paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    val xPos = s / 2f
    val yPos = (s / 2f - (paint.descent() + paint.ascent()) / 2f)
    canvas.drawText(letter, xPos, yPos, paint)

    return bmp
}
