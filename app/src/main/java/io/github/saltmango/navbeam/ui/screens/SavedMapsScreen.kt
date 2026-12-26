package io.github.saltmango.navbeam.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.MapPreview
import io.github.saltmango.navbeam.core.map.MapSystem
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.maps.JourneyMap
import io.github.saltmango.navbeam.maps.JourneyMapMath
import io.github.saltmango.navbeam.maps.JourneyMapStyle
import io.github.saltmango.navbeam.nav.routing.PolylineCodec
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.SavedMapsEvent
import io.github.saltmango.navbeam.viewmodel.SavedMapsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SavedMapsScreen(
    viewModel: SavedMapsViewModel,
    mapSystem: MapSystem,
    activeApiKey: String,
    osmMapTheme: OsmMapTheme?,
    isMapReady: Boolean,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val ctx = LocalContext.current

    var editingMap by remember { mutableStateOf<JourneyMap?>(null) }
    var deletingMap by remember { mutableStateOf<JourneyMap?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is SavedMapsEvent.ShowToast -> {
                    Toast.makeText(ctx, event.message, Toast.LENGTH_SHORT).show()
                }
                is SavedMapsEvent.LaunchIntent -> {
                    runCatching {
                        ctx.startActivity(event.intent)
                    }.onFailure {
                        Toast.makeText(ctx, event.fallbackToast, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val selected = state.selectedMap
    if (selected != null) {
        BackHandler { viewModel.selectMap(null) }
        SavedMapDetailView(
            map = selected,
            units = state.units,
            imageFile = viewModel.imageFileFor(selected),
            imageRevision = state.imageRevision,
            busy = state.busySid == selected.sid,
            mapSystem = mapSystem,
            activeApiKey = activeApiKey,
            osmMapTheme = osmMapTheme,
            isMapReady = isMapReady,
            onBack = { viewModel.selectMap(null) },
            onShareImage = { viewModel.shareMapImage(selected) },
            onSaveToGallery = { viewModel.saveToGallery(selected) },
            onShareGpx = { viewModel.shareGpx(selected) },
            onStyleChange = { style -> viewModel.setMapStyle(selected, style) },
            onEdit = { editingMap = selected },
            onDelete = { deletingMap = selected },
        )
    } else {
        SavedMapsListView(
            maps = state.maps,
            units = state.units,
            imageRevision = state.imageRevision,
            busySid = state.busySid,
            imageFileFor = viewModel::imageFileFor,
            onBack = onBack,
            onOpen = { viewModel.selectMap(it.sid) },
            onShare = { viewModel.shareMapImage(it) },
            onSaveToGallery = { viewModel.saveToGallery(it) },
            onDelete = { deletingMap = it },
        )
    }

    editingMap?.let { target ->
        EditJourneyMapDialog(
            map = target,
            onSave = { title, notes ->
                viewModel.updateMapDetails(target, title = title, notes = notes)
                editingMap = null
            },
            onDismiss = { editingMap = null },
        )
    }

    deletingMap?.let { target ->
        val colors = NavBeamTheme.colors
        AlertDialog(
            onDismissRequest = { deletingMap = null },
            containerColor = colors.surf1,
            title = {
                Text(
                    text = "Delete saved map?",
                    color = colors.textHi,
                    fontFamily = GeistFamily,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = "\"${target.title}\" and its generated map image will be permanently deleted from this device.",
                    color = colors.textMid,
                    fontSize = 13.5.sp,
                    fontFamily = GeistFamily,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteMap(target)
                        deletingMap = null
                    },
                ) {
                    Text("Delete", color = colors.alert, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingMap = null }) {
                    Text("Cancel", color = colors.textMid)
                }
            },
        )
    }
}

@Composable
private fun SavedMapsListView(
    maps: List<JourneyMap>,
    units: String,
    imageRevision: Long,
    busySid: String?,
    imageFileFor: (JourneyMap) -> File?,
    onBack: () -> Unit,
    onOpen: (JourneyMap) -> Unit,
    onShare: (JourneyMap) -> Unit,
    onSaveToGallery: (JourneyMap) -> Unit,
    onDelete: (JourneyMap) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Column(modifier = Modifier.fillMaxSize()) {
        NavBeamScreenHeader(
            eyebrow = "Tracker",
            title = "Saved Maps",
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Journey maps recorded with Cast Tracker Mode — view, restyle, export GPX, or share images.",
                color = colors.textLo,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                fontFamily = GeistFamily,
            )

            if (maps.isEmpty()) {
                NavBeamEmptyState(
                    icon = NavBeamIcons.Map,
                    title = "No saved maps yet",
                    subtitle = "Open Route, toggle Track ON beside Cast Map, and ride. When you stop casting, your journey map is generated and saved here.",
                    padding = 28.dp,
                )
            } else {
                SavedMapsTotalsCard(maps = maps, units = units)
                maps.forEach { map ->
                    SavedMapCard(
                        map = map,
                        units = units,
                        imageFile = imageFileFor(map),
                        imageRevision = imageRevision,
                        busy = busySid == map.sid,
                        onOpen = { onOpen(map) },
                        onShare = { onShare(map) },
                        onSaveToGallery = { onSaveToGallery(map) },
                        onDelete = { onDelete(map) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedMapsTotalsCard(
    maps: List<JourneyMap>,
    units: String,
) {
    val colors = NavBeamTheme.colors
    val totalM = maps.sumOf { it.distanceMeters }
    val totalSec = maps.sumOf { it.durationSec }
    val (distNum, distUnit) = JourneyMapMath.formatDistance(totalM, units)
    NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 18.dp) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            NavBeamStat("${maps.size}", if (maps.size == 1) "map" else "maps", valueColor = colors.primary)
            NavBeamStat(distNum, "$distUnit total", valueColor = colors.primary)
            NavBeamStat(JourneyMapMath.formatDuration(totalSec), "time", valueColor = colors.primary)
        }
    }
}

@Composable
private fun SavedMapCard(
    map: JourneyMap,
    units: String,
    imageFile: File?,
    imageRevision: Long,
    busy: Boolean,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onSaveToGallery: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val (distNum, distUnit) = JourneyMapMath.formatDistance(map.distanceMeters, units)
    val thumb by loadDecodedBitmapState(file = imageFile, revision = imageRevision, maxDimPx = 320)
    val track = remember(map.trackPolyline) {
        if (map.trackPolyline.isBlank()) emptyList() else PolylineCodec.decode(map.trackPolyline)
    }

    NavBeamCard(
        modifier = Modifier.fillMaxWidth(),
        padding = 14.dp,
        onClick = onOpen,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .width(78.dp)
                    .height(98.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surf2)
                    .border(1.dp, colors.line, RoundedCornerShape(12.dp)),
            ) {
                val bmp = thumb
                if (bmp != null) {
                    val img = remember(bmp) { bmp.asImageBitmap() }
                    Image(
                        bitmap = img,
                        contentDescription = "${map.title} preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (track.size >= 2) {
                    SavedTrackSketch(track, Modifier.fillMaxSize().padding(10.dp))
                } else {
                    Icon(
                        imageVector = NavBeamIcons.Map,
                        contentDescription = null,
                        tint = colors.textLo,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = map.title,
                    color = colors.textHi,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${fmtDate(map.startMs)} · ${fmtTime(map.startMs)}",
                    color = colors.textLo,
                    fontSize = 12.sp,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
                val placeSub = buildPlaceSubtitle(map)
                if (placeSub != null) {
                    Text(
                        text = placeSub,
                        color = colors.textMid,
                        fontSize = 11.5.sp,
                        fontFamily = GeistFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = distNum,
                            color = colors.primary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = GeistMonoFamily,
                        )
                        Text(
                            text = distUnit,
                            color = colors.textLo,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistMonoFamily,
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                    }
                    Text(
                        text = "${JourneyMapMath.formatDuration(map.durationSec)} · ${JourneyMapMath.formatSpeed(map.avgSpeedMps, units)}",
                        color = colors.textMid,
                        fontSize = 11.5.sp,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        NavBeamDivider()
        Spacer(Modifier.height(10.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            NavBeamButton(
                label = "Share",
                onClick = onShare,
                icon = NavBeamIcons.Share,
                variant = BtnVariant.Primary,
                size = BtnSize.Sm,
                enabled = !busy,
                modifier = Modifier.weight(1f),
            )
            NavBeamButton(
                label = "Save",
                onClick = onSaveToGallery,
                icon = NavBeamIcons.Download,
                variant = BtnVariant.Secondary,
                size = BtnSize.Sm,
                enabled = !busy,
                modifier = Modifier.weight(1f),
            )
            NavBeamIconButton(
                icon = NavBeamIcons.Trash,
                onClick = onDelete,
                size = 40.dp,
                tint = colors.alert,
                contentDescription = "Delete saved map",
            )
        }
    }
}

@Composable
private fun SavedMapDetailView(
    map: JourneyMap,
    units: String,
    imageFile: File?,
    imageRevision: Long,
    busy: Boolean,
    mapSystem: MapSystem,
    activeApiKey: String,
    osmMapTheme: OsmMapTheme?,
    isMapReady: Boolean,
    onBack: () -> Unit,
    onShareImage: () -> Unit,
    onSaveToGallery: () -> Unit,
    onShareGpx: () -> Unit,
    onStyleChange: (JourneyMapStyle) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var viewMode by remember { mutableStateOf("Poster") }
    val posterBitmap by loadDecodedBitmapState(file = imageFile, revision = imageRevision, maxDimPx = 1080)
    val track = remember(map.trackPolyline) {
        if (map.trackPolyline.isBlank()) emptyList() else PolylineCodec.decode(map.trackPolyline)
    }
    val (distNum, distUnit) = JourneyMapMath.formatDistance(map.distanceMeters, units)

    Column(modifier = Modifier.fillMaxSize()) {
        NavBeamScreenHeader(
            eyebrow = fmtDate(map.startMs),
            title = map.title,
            onBack = onBack,
            trailing = {
                IconButton(onClick = onShareImage, enabled = !busy) {
                    Icon(
                        imageVector = NavBeamIcons.Share,
                        contentDescription = "Share map image",
                        tint = colors.primary,
                    )
                }
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (isMapReady && track.size >= 2) {
                NavBeamSegmentedControl(
                    options = listOf("Poster", "Live Map"),
                    selected = viewMode,
                    onSelect = { viewMode = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 5f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.surf2)
                    .border(1.dp, colors.line, RoundedCornerShape(18.dp)),
            ) {
                if (viewMode == "Live Map" && isMapReady && track.size >= 2) {
                    NavBeamMap(
                        system = mapSystem,
                        configKey = activeApiKey,
                        preview = MapPreview(
                            routePoints = track,
                            hasLocationPermission = false,
                            routeColor = Color(map.routeColorArgb),
                            routeWidth = 8f,
                            fitRoute = true,
                            dest = track.last().let { it.lat to it.lng },
                            osmMapTheme = osmMapTheme,
                        ),
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val bmp = posterBitmap
                    if (bmp != null) {
                        val img = remember(bmp) { bmp.asImageBitmap() }
                        Image(
                            bitmap = img,
                            contentDescription = "${map.title} poster map",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (track.size >= 2) {
                        SavedTrackSketch(track, Modifier.fillMaxSize().padding(28.dp))
                    } else {
                        CircularProgressIndicator(color = colors.primary)
                    }
                }
                if (busy) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.scrim),
                    ) {
                        CircularProgressIndicator(color = colors.primary)
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                NavBeamButton(
                    label = "Share Map",
                    onClick = onShareImage,
                    icon = NavBeamIcons.Share,
                    variant = BtnVariant.Primary,
                    size = BtnSize.Md,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )
                NavBeamButton(
                    label = "Save Image",
                    onClick = onSaveToGallery,
                    icon = NavBeamIcons.Download,
                    variant = BtnVariant.Secondary,
                    size = BtnSize.Md,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )
            }

            NavBeamSection("Poster Style", contentPadding = 12.dp) {
                NavBeamSegmentedControl(
                    options = JourneyMapStyle.entries.map { it.label },
                    selected = map.style.label,
                    onSelect = { label ->
                        JourneyMapStyle.entries.firstOrNull { it.label == label }?.let(onStyleChange)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            NavBeamSection("Journey Stats", contentPadding = 16.dp) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    NavBeamStat("$distNum $distUnit", "distance", valueColor = colors.primary, horizontalAlignment = Alignment.Start)
                    NavBeamStat(JourneyMapMath.formatDuration(map.durationSec), "duration", horizontalAlignment = Alignment.Start)
                    NavBeamStat(JourneyMapMath.formatDuration(map.movingDurationSec), "moving", horizontalAlignment = Alignment.Start)
                }
                Spacer(Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    NavBeamStat(JourneyMapMath.formatSpeed(map.avgSpeedMps, units), "avg speed", horizontalAlignment = Alignment.Start)
                    NavBeamStat(JourneyMapMath.formatSpeed(map.maxSpeedMps, units), "max speed", horizontalAlignment = Alignment.Start)
                    if (map.elevationGainM != null && map.elevationGainM >= 1.0) {
                        NavBeamStat(JourneyMapMath.formatElevation(map.elevationGainM, units), "elev gain", horizontalAlignment = Alignment.Start)
                    } else {
                        NavBeamStat("${map.pointCount}", "gps pts", horizontalAlignment = Alignment.Start)
                    }
                }
                val placeSub = buildPlaceSubtitle(map)
                if (placeSub != null) {
                    Spacer(Modifier.height(14.dp))
                    NavBeamDivider()
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = placeSub,
                        color = colors.textHi,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = GeistFamily,
                    )
                }
                if (map.notes.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = map.notes,
                        color = colors.textMid,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        fontFamily = GeistFamily,
                    )
                }
            }

            NavBeamSection("Manage") {
                NavBeamRow(
                    icon = NavBeamIcons.Edit,
                    title = "Rename & Notes",
                    sub = "Update title and re-render map poster",
                    trailingIcon = true,
                    onClick = if (busy) null else onEdit,
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Route,
                    title = "Export GPX Track",
                    sub = "Share standard .gpx route file",
                    trailingIcon = true,
                    onClick = if (busy) null else onShareGpx,
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Trash,
                    iconTone = IconTone.Alert,
                    title = "Delete Map",
                    sub = "Remove record and local poster image",
                    onClick = if (busy) null else onDelete,
                )
            }
        }
    }
}

@Composable
private fun EditJourneyMapDialog(
    map: JourneyMap,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var title by remember(map.sid) { mutableStateOf(map.title) }
    var notes by remember(map.sid) { mutableStateOf(map.notes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surf1,
        title = {
            Text(
                text = "Edit Journey Map",
                color = colors.textHi,
                fontFamily = GeistFamily,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (optional)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = { onSave(title.trim(), notes.trim()) },
            ) {
                Text("Save", color = if (title.isNotBlank()) colors.primary else colors.textLo)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
    )
}

@Composable
private fun SavedTrackSketch(points: List<GeoPoint>, modifier: Modifier) {
    val colors = NavBeamTheme.colors
    Canvas(modifier) {
        val minLat = points.minOf { it.lat }
        val maxLat = points.maxOf { it.lat }
        val minLng = points.minOf { it.lng }
        val maxLng = points.maxOf { it.lng }
        val spanLat = (maxLat - minLat).coerceAtLeast(1e-6)
        val spanLng = (maxLng - minLng).coerceAtLeast(1e-6)
        val span = maxOf(spanLat, spanLng)
        val offX = ((1.0 - spanLng / span) * size.width * 0.5).toFloat()
        val offY = ((1.0 - spanLat / span) * size.height * 0.5).toFloat()
        val path = Path()
        points.forEachIndexed { i, p ->
            val x = offX + ((p.lng - minLng) / span * size.width).toFloat()
            val y = size.height - offY - ((p.lat - minLat) / span * size.height).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, colors.primary, style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val first = points.first()
        val last = points.last()
        drawCircle(
            Color(0xFF10B981),
            4f,
            Offset(
                offX + ((first.lng - minLng) / span * size.width).toFloat(),
                size.height - offY - ((first.lat - minLat) / span * size.height).toFloat(),
            ),
        )
        drawCircle(
            Color(0xFFEA580C),
            4.5f,
            Offset(
                offX + ((last.lng - minLng) / span * size.width).toFloat(),
                size.height - offY - ((last.lat - minLat) / span * size.height).toFloat(),
            ),
        )
    }
}

@Composable
private fun loadDecodedBitmapState(
    file: File?,
    revision: Long,
    maxDimPx: Int,
): State<Bitmap?> = produceState<Bitmap?>(initialValue = null, key1 = file?.absolutePath, key2 = revision) {
    value = if (file == null) {
        null
    } else {
        withContext(Dispatchers.IO) {
            decodeBoundedBitmap(file, maxDimPx)
        }
    }
}

private fun decodeBoundedBitmap(file: File, maxDimPx: Int): Bitmap? {
    if (!file.isFile || file.length() <= 0L) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimPx * 2) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
}

private fun buildPlaceSubtitle(map: JourneyMap): String? {
    val from = map.startLocationName?.takeIf { it.isNotBlank() && it != "Unknown Location" }
    val to = map.endLocationName?.takeIf { it.isNotBlank() && it != "Unknown Location" }
    return when {
        from != null && to != null && from != to -> "$from → $to"
        from != null -> from
        to != null -> to
        else -> null
    }
}

private fun fmtDate(ms: Long) = SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault()).format(Date(ms))
private fun fmtTime(ms: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
