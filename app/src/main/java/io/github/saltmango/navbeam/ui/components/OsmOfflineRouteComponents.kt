package io.github.saltmango.navbeam.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.dash.render.Mercator
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import io.github.saltmango.navbeam.nav.offline.OsmAttribution
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageResult
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.MapRoute
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ThemeMode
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
import java.io.File

/**
 * Modal bottom sheet letting riders choose between Google Directions API, Google Routes API, and OSM.
 * Tapping an available provider highlights it until confirmed via the bottom action button.
 * Selecting a Google mode without a stored API key reveals an inline masked key input and verifies
 * the key against the selected Google endpoint before saving. Once saved, keys cannot be viewed
 * or edited—only deleted so a new key can be added.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteMapProviderBottomSheet(
    selectedMode: MapProviderMode,
    hasDirectionsKey: Boolean,
    hasRoutesKey: Boolean,
    downloadedZoneCount: Int,
    verifyingMode: MapProviderMode?,
    verifyError: String?,
    onSelectMode: (MapProviderMode) -> Unit,
    onVerifyAndSaveKey: (MapProviderMode, String) -> Unit,
    onClearVerifyError: () -> Unit,
    onDismiss: () -> Unit,
    onClearKey: ((MapProviderMode) -> Unit)? = null,
    onOpenOfflineZones: (() -> Unit)? = null,
) {
    val colors = NavBeamTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = {
            if (verifyingMode == null) {
                onClearVerifyError()
                onDismiss()
            }
        },
        sheetState = sheetState,
        containerColor = colors.surf1,
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(colors.line2),
                )
            }
        },
    ) {
        RouteMapProviderSheetContent(
            selectedMode = selectedMode,
            hasDirectionsKey = hasDirectionsKey,
            hasRoutesKey = hasRoutesKey,
            downloadedZoneCount = downloadedZoneCount,
            verifyingMode = verifyingMode,
            verifyError = verifyError,
            onSelectMode = { mode ->
                onSelectMode(mode)
                onDismiss()
            },
            onVerifyAndSaveKey = onVerifyAndSaveKey,
            onClearKey = onClearKey,
            onOpenOfflineZones = onOpenOfflineZones,
            onClearVerifyError = onClearVerifyError,
            onDismiss = {
                if (verifyingMode == null) {
                    onClearVerifyError()
                    onDismiss()
                }
            },
        )
    }
}

@Composable
private fun RouteMapProviderSheetContent(
    selectedMode: MapProviderMode,
    hasDirectionsKey: Boolean,
    hasRoutesKey: Boolean,
    downloadedZoneCount: Int,
    verifyingMode: MapProviderMode?,
    verifyError: String?,
    onSelectMode: (MapProviderMode) -> Unit,
    onVerifyAndSaveKey: (MapProviderMode, String) -> Unit,
    onClearKey: ((MapProviderMode) -> Unit)?,
    onOpenOfflineZones: (() -> Unit)?,
    onClearVerifyError: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val uriHandler = LocalUriHandler.current
    val modes = MapProviderMode.entries

    fun hasKeyFor(mode: MapProviderMode): Boolean = when (mode) {
        MapProviderMode.DIRECTIONS -> hasDirectionsKey
        MapProviderMode.ROUTES -> hasRoutesKey
        MapProviderMode.OSM -> true
    }

    var pendingMode by remember(selectedMode) { mutableStateOf(selectedMode) }
    var apiKeyInput by remember(pendingMode, hasDirectionsKey, hasRoutesKey) { mutableStateOf("") }
    val needsKeyForPending = pendingMode.requiresGoogleKey && !hasKeyFor(pendingMode)
    val isVerifying = verifyingMode != null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
        ) {
            Text(
                text = "Map Engine",
                color = colors.textHi,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistFamily,
                modifier = Modifier.weight(1f),
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.surf2)
                    .clickable(enabled = !isVerifying, role = Role.Button, onClick = onDismiss),
            ) {
                Icon(
                    imageVector = NavBeamIcons.X,
                    contentDescription = "Close map selection",
                    tint = colors.textMid,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            modes.forEach { mode ->
                val isSelected = mode == pendingMode
                val isActive = mode == selectedMode
                val (title, subtitle, icon) = when (mode) {
                    MapProviderMode.DIRECTIONS -> Triple(
                        "Google Directions API",
                        if (hasDirectionsKey) "Online · Road & two-wheeler routing" else "Online · API key required",
                        NavBeamIcons.Route,
                    )
                    MapProviderMode.ROUTES -> Triple(
                        "Google Routes API",
                        if (hasRoutesKey) "Online · Traffic-aware v2 routing" else "Online · API key required",
                        NavBeamIcons.Navi,
                    )
                    MapProviderMode.OSM -> Triple(
                        "OSM",
                        if (downloadedZoneCount > 0) {
                            "Offline India · $downloadedZoneCount/${IndiaZone.entries.size} zones ready"
                        } else {
                            "Offline India · Zero API key"
                        },
                        NavBeamIcons.Map,
                    )
                }

                val cardShape = NavBeamTheme.shapes.card
                val cardBg = if (isSelected) colors.primaryContainer else colors.surf2
                val cardBorder = if (isSelected) colors.primary else colors.line
                val titleColor = if (isSelected) colors.onPrimaryContainer else colors.textHi
                val subtitleColor = if (isSelected) {
                    colors.onPrimaryContainer.copy(alpha = 0.84f)
                } else {
                    colors.textMid
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(cardBg)
                        .border(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = cardBorder,
                            shape = cardShape,
                        )
                        .semantics { selected = isSelected }
                        .clickable(enabled = !isVerifying, role = Role.RadioButton) {
                            onClearVerifyError()
                            pendingMode = mode
                        }
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(NavBeamTheme.shapes.iconBadge)
                            .background(if (isSelected) colors.primary else colors.surf1)
                            .then(
                                if (isSelected) {
                                    Modifier
                                } else {
                                    Modifier.border(1.dp, colors.line, NavBeamTheme.shapes.iconBadge)
                                },
                            ),
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (isSelected) colors.onPrimary else colors.textMid,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = titleColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = subtitle,
                            color = subtitleColor,
                            fontSize = 12.5.sp,
                            fontFamily = GeistFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (isActive) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .height(24.dp)
                                .clip(CircleShape)
                                .background(colors.primaryTint)
                                .border(1.dp, colors.primaryTint2, CircleShape)
                                .padding(horizontal = 8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.primary),
                            )
                            Text(
                                text = "Active",
                                color = colors.primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = GeistFamily,
                                maxLines = 1,
                            )
                        }
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .then(
                                if (isSelected) {
                                    Modifier.background(colors.primary)
                                } else {
                                    Modifier.border(1.5.dp, colors.line3, CircleShape)
                                },
                            ),
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = NavBeamIcons.Check,
                                contentDescription = "Selected",
                                tint = colors.onPrimary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = "Offline OSM data ${OsmAttribution.SHORT}",
            color = colors.textLo,
            fontSize = 11.sp,
            textDecoration = TextDecoration.Underline,
            fontFamily = GeistFamily,
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .clickable { uriHandler.openUri(OsmAttribution.COPYRIGHT_URL) },
        )

        AnimatedContent(
            targetState = needsKeyForPending,
            transitionSpec = {
                (fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(120)))
                    .using(null)
            },
            label = "map-provider-bottom-content",
        ) { showKeyEntry ->
            if (showKeyEntry) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                        .clip(NavBeamTheme.shapes.card)
                        .background(colors.surf2)
                        .border(1.dp, colors.line, NavBeamTheme.shapes.card)
                        .padding(14.dp),
                ) {
                    Text(
                        text = "${pendingMode.displayName} Key",
                        color = colors.textHi,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = GeistFamily,
                    )
                    Text(
                        text = when (pendingMode) {
                            MapProviderMode.DIRECTIONS ->
                                "Paste your Google Cloud key (Directions API, Maps SDK, Places API). We'll check that it works before saving."
                            MapProviderMode.ROUTES ->
                                "Paste your Google Cloud key (Routes API, Maps SDK, Places API). We'll check that it works before saving."
                            MapProviderMode.OSM -> ""
                        },
                        color = colors.textMid,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFamily = GeistFamily,
                    )
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = {
                            apiKeyInput = it
                            onClearVerifyError()
                        },
                        placeholder = { Text("Paste Google API key") },
                        singleLine = true,
                        enabled = !isVerifying,
                        isError = verifyError != null,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = NavBeamTheme.shapes.input,
                        trailingIcon = {
                            if (apiKeyInput.isNotEmpty() && !isVerifying) {
                                IconButton(
                                    onClick = {
                                        apiKeyInput = ""
                                        onClearVerifyError()
                                    },
                                ) {
                                    Icon(
                                        imageVector = NavBeamIcons.X,
                                        contentDescription = "Clear input",
                                        tint = colors.textLo,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (apiKeyInput.isNotBlank() && !isVerifying) {
                                    onVerifyAndSaveKey(pendingMode, apiKeyInput)
                                }
                            },
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.primary,
                            unfocusedBorderColor = colors.line2,
                            errorBorderColor = colors.alert,
                            focusedContainerColor = colors.surf1,
                            unfocusedContainerColor = colors.surf1,
                            errorContainerColor = colors.surf1,
                            focusedTextColor = colors.textHi,
                            unfocusedTextColor = colors.textHi,
                            cursorColor = colors.primary,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (verifyError != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.alertTint)
                                .border(1.dp, colors.alert.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = NavBeamIcons.ErrorOutline,
                                contentDescription = null,
                                tint = colors.alert,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = verifyError,
                                color = colors.alert,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontFamily = GeistFamily,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (isVerifying) {
                            CircularProgressIndicator(
                                color = colors.primary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        NavBeamButton(
                            label = "Close",
                            variant = BtnVariant.Ghost,
                            onClick = onDismiss,
                            enabled = !isVerifying,
                        )
                        NavBeamButton(
                            label = if (isVerifying) "Checking key..." else "Save & Verify",
                            icon = if (isVerifying) null else NavBeamIcons.Check,
                            onClick = { onVerifyAndSaveKey(pendingMode, apiKeyInput) },
                            enabled = apiKeyInput.isNotBlank() && !isVerifying,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                val hasSelectionChange = pendingMode != selectedMode

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                ) {
                    if (pendingMode.requiresGoogleKey && hasKeyFor(pendingMode) && onClearKey != null) {
                        NavBeamButton(
                            label = "Delete Key",
                            icon = NavBeamIcons.Trash,
                            variant = BtnVariant.Danger,
                            onClick = {
                                onClearVerifyError()
                                apiKeyInput = ""
                                onClearKey(pendingMode)
                            },
                            enabled = !isVerifying,
                            modifier = Modifier.weight(1f),
                        )
                    } else if (pendingMode == MapProviderMode.OSM && onOpenOfflineZones != null) {
                        NavBeamButton(
                            label = "Manage Map",
                            icon = NavBeamIcons.Download,
                            variant = BtnVariant.Secondary,
                            onClick = onOpenOfflineZones,
                            enabled = !isVerifying,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (hasSelectionChange) {
                        NavBeamButton(
                            label = "Confirm",
                            icon = NavBeamIcons.Check,
                            variant = BtnVariant.Primary,
                            onClick = {
                                onClearVerifyError()
                                onSelectMode(pendingMode)
                            },
                            enabled = !isVerifying,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        NavBeamButton(
                            label = "Close",
                            variant = BtnVariant.Secondary,
                            onClick = onDismiss,
                            enabled = !isVerifying,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RouteMapProviderSheetLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(modifier = Modifier.background(NavBeamTheme.colors.surf1)) {
            RouteMapProviderSheetContent(
                selectedMode = MapProviderMode.DIRECTIONS,
                hasDirectionsKey = false,
                hasRoutesKey = false,
                downloadedZoneCount = 2,
                verifyingMode = null,
                verifyError = "API key not valid. Please pass a valid API key.",
                onSelectMode = {},
                onVerifyAndSaveKey = { _, _ -> },
                onClearKey = {},
                onOpenOfflineZones = null,
                onClearVerifyError = {},
                onDismiss = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RouteMapProviderSheetDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(modifier = Modifier.background(NavBeamTheme.colors.surf1)) {
            RouteMapProviderSheetContent(
                selectedMode = MapProviderMode.ROUTES,
                hasDirectionsKey = true,
                hasRoutesKey = false,
                downloadedZoneCount = 1,
                verifyingMode = MapProviderMode.ROUTES,
                verifyError = null,
                onSelectMode = {},
                onVerifyAndSaveKey = { _, _ -> },
                onClearKey = {},
                onOpenOfflineZones = null,
                onClearVerifyError = {},
                onDismiss = {},
            )
        }
    }
}

/**
 * Interactive Mapsforge offline map panel shown on the Route tab when [MapProviderMode.OSM] is active,
 * keeping Google's [NavBeamMap] completely untouched.
 */
@Composable
fun OsmOfflineMapPanel(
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
    onOpenOfflineZones: (IndiaZone?) -> Unit = {},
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
                if (AndroidGraphicFactory.INSTANCE == null) {
                    AndroidGraphicFactory.createInstance(context.applicationContext)
                }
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

                    if (stops.isNotEmpty()) {
                        stops.forEachIndexed { idx, stopLoc ->
                            val letter = ('A' + idx).toString()
                            val marker = Marker(
                                LatLong(stopLoc.lat, stopLoc.lng),
                                AndroidBitmap(osmLetterPinBitmap(letter, idx == 0)),
                                0,
                                0,
                            )
                            mapView.layerManager.layers.add(marker)
                            added.add(marker)
                        }
                    } else if (dest != null) {
                        val marker = Marker(
                            LatLong(dest.first, dest.second),
                            AndroidBitmap(osmDestPinBitmap()),
                            0,
                            0,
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
                    NavBeamButton(
                        label = zoneCoverageIssue.requiredZone?.let { "Get" } ?: "Zones",
                        onClick = { onOpenOfflineZones(zoneCoverageIssue.requiredZone) },
                        variant = BtnVariant.Primary,
                        size = BtnSize.Sm,
                    )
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

private fun osmDestPinBitmap(): Bitmap {
    val s = 64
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

private fun osmLetterPinBitmap(letter: String, isFirst: Boolean): Bitmap {
    val s = 64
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
