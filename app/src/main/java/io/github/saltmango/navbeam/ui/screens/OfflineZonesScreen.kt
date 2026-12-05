package io.github.saltmango.navbeam.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import io.github.saltmango.navbeam.system.osm.OsmAttribution
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.OfflineZoneItemUi
import io.github.saltmango.navbeam.viewmodel.OfflineZonesViewModel

@Composable
fun OfflineZonesScreen(
    viewModel: OfflineZonesViewModel,
    highlightedZoneId: String? = null,
    onBack: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsState()
    val colors = NavBeamTheme.colors
    val ctx = LocalContext.current

    var importingZone by remember { mutableStateOf<IndiaZone?>(null) }
    var confirmingDeleteZone by remember { mutableStateOf<IndiaZone?>(null) }

    LaunchedEffect(highlightedZoneId) {
        viewModel.setHighlightedZone(highlightedZoneId)
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val zone = importingZone
        importingZone = null
        if (uri != null && zone != null) {
            val displayName = runCatching {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
            }.getOrNull()
            viewModel.importZoneFile(zone, uri.toString(), displayName)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        NavBeamScreenHeader(
            eyebrow = "OpenStreetMap",
            title = "Offline India Zones",
            onBack = onBack,
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            NavBeamCard(padding = 14.dp, modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${uiState.downloadedCount} of ${IndiaZone.entries.size} zones ready",
                            color = colors.textHi,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistFamily,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = OsmAttribution.DOWNLOAD_DESCRIPTION,
                            color = colors.textLo,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontFamily = GeistFamily,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    NavBeamChip(
                        label = formatBytes(uiState.totalUsedBytes),
                        tone = when {
                            uiState.downloadedCount > 0 -> ChipTone.Success
                            uiState.totalUsedBytes > 0L -> ChipTone.Warn
                            else -> ChipTone.Off
                        },
                    )
                }
            }

            uiState.statusMessage?.let { msg ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surf2)
                        .border(1.dp, colors.line2, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = msg,
                        color = colors.textHi,
                        fontSize = 12.5.sp,
                        fontFamily = GeistFamily,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = viewModel::clearStatusMessage) {
                        Text("OK", color = colors.primary, fontFamily = GeistFamily)
                    }
                }
            }

            uiState.zones.forEach { item ->
                OfflineZoneCard(
                    item = item,
                    onDownload = { viewModel.downloadZone(item.zone) },
                    onCancel = { viewModel.cancelDownload(item.zone) },
                    onDelete = { confirmingDeleteZone = item.zone },
                    onImportFile = {
                        importingZone = item.zone
                        filePickerLauncher.launch(arrayOf("*/*"))
                    },
                )
            }

            val uriHandler = LocalUriHandler.current
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 12.dp),
            ) {
                Text(
                    text = OsmAttribution.FULL,
                    color = colors.textLo,
                    style = NavBeamTheme.typography.monoSmall,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OsmAttribution.compactLinks.forEach { (label, url) ->
                        Text(
                            text = label,
                            color = colors.primary,
                            fontSize = 11.5.sp,
                            fontFamily = GeistFamily,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier.clickable { runCatching { uriHandler.openUri(url) } },
                        )
                    }
                }
            }
        }
    }

    confirmingDeleteZone?.let { zone ->
        AlertDialog(
            onDismissRequest = { confirmingDeleteZone = null },
            containerColor = colors.surf1,
            title = {
                Text(
                    text = "Delete ${zone.displayName}?",
                    color = colors.textHi,
                    fontFamily = GeistFamily,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = "Removes saved or partial map, POI search, and routing data for ${zone.displayName}.",
                    color = colors.textMid,
                    fontFamily = GeistFamily,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteZone(zone)
                        confirmingDeleteZone = null
                    },
                ) {
                    Text("Delete", color = colors.alert, fontFamily = GeistFamily)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDeleteZone = null }) {
                    Text("Cancel", color = colors.textMid, fontFamily = GeistFamily)
                }
            },
        )
    }
}

@Composable
private fun OfflineZoneCard(
    item: OfflineZoneItemUi,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onImportFile: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val zone = item.zone
    val state = item.state

    NavBeamCard(
        glow = item.isHighlighted,
        padding = 14.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = zone.displayName,
                            color = colors.textHi,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistFamily,
                        )
                        if (item.isHighlighted) {
                            Spacer(Modifier.width(8.dp))
                            NavBeamChip(label = "Needed", tone = ChipTone.Warn)
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = zone.statesSummary,
                        color = colors.textLo,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFamily = GeistFamily,
                    )
                }
                Spacer(Modifier.width(10.dp))
                when (state) {
                    is ZoneDownloadState.NotDownloaded ->
                        NavBeamChip(label = "Not saved", tone = ChipTone.Off)
                    is ZoneDownloadState.Partial ->
                        NavBeamChip(label = "${formatBytes(state.downloadedBytes)} partial", tone = ChipTone.Warn, dot = true)
                    is ZoneDownloadState.Downloading ->
                        NavBeamChip(label = "${(state.progress * 100).toInt()}%", tone = ChipTone.Primary)
                    is ZoneDownloadState.Downloaded ->
                        NavBeamChip(label = formatBytes(state.totalBytes), tone = ChipTone.Success, dot = true)
                    is ZoneDownloadState.Failed ->
                        NavBeamChip(label = "Error", tone = ChipTone.Alert, dot = true)
                }
            }

            if (state is ZoneDownloadState.Downloading) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NavBeamProgressBar(
                        progress = if (state.totalBytes > 0L) state.progress else null,
                        color = colors.primary,
                        height = 5.dp,
                    )
                    Text(
                        text = buildString {
                            append(state.currentStep)
                            if (state.totalBytes > 0L) {
                                append(" · ")
                                append(formatBytes(state.downloadedBytes))
                                append(" / ")
                                append(formatBytes(state.totalBytes))
                            } else if (state.downloadedBytes > 0L) {
                                append(" · ")
                                append(formatBytes(state.downloadedBytes))
                            }
                        },
                        color = colors.textLo,
                        fontSize = 11.5.sp,
                        fontFamily = GeistMonoFamily,
                    )
                }
            } else if (state is ZoneDownloadState.Failed) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.ErrorOutline,
                        contentDescription = null,
                        tint = colors.alert,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = state.message,
                        color = colors.alert,
                        fontSize = 12.sp,
                        fontFamily = GeistFamily,
                    )
                }
            }

            when (state) {
                is ZoneDownloadState.NotDownloaded -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NavBeamButton(
                            label = "Download Zone",
                            icon = NavBeamIcons.Download,
                            onClick = onDownload,
                            variant = BtnVariant.Primary,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                        NavBeamButton(
                            label = "Import",
                            icon = NavBeamIcons.UploadFile,
                            onClick = onImportFile,
                            variant = BtnVariant.Secondary,
                            size = BtnSize.Sm,
                        )
                    }
                }
                is ZoneDownloadState.Partial,
                is ZoneDownloadState.Failed -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NavBeamButton(
                            label = if (state is ZoneDownloadState.Failed) "Retry Download" else "Resume Download",
                            icon = NavBeamIcons.Download,
                            onClick = onDownload,
                            variant = BtnVariant.Primary,
                            size = BtnSize.Sm,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            NavBeamButton(
                                label = "Import",
                                icon = NavBeamIcons.UploadFile,
                                onClick = onImportFile,
                                variant = BtnVariant.Secondary,
                                size = BtnSize.Sm,
                                modifier = Modifier.weight(1f),
                            )
                            NavBeamButton(
                                label = "Delete",
                                icon = NavBeamIcons.Trash,
                                onClick = onDelete,
                                variant = BtnVariant.Danger,
                                size = BtnSize.Sm,
                            )
                        }
                    }
                }
                is ZoneDownloadState.Downloading -> {
                    NavBeamButton(
                        label = "Pause / Cancel",
                        icon = NavBeamIcons.X,
                        onClick = onCancel,
                        variant = BtnVariant.Secondary,
                        size = BtnSize.Sm,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is ZoneDownloadState.Downloaded -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NavBeamButton(
                            label = "Import Update",
                            icon = NavBeamIcons.UploadFile,
                            onClick = onImportFile,
                            variant = BtnVariant.Secondary,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                        NavBeamButton(
                            label = "Delete",
                            icon = NavBeamIcons.Trash,
                            onClick = onDelete,
                            variant = BtnVariant.Danger,
                            size = BtnSize.Sm,
                        )
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    if (bytes < 1024L * 1024L) {
        val kb = (bytes / 1024.0).coerceAtLeast(1.0)
        return "%.0f KB".format(kb)
    }
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) "%.2f GB".format(mb / 1024.0) else "%.0f MB".format(mb)
}
