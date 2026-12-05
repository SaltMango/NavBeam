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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
import io.github.saltmango.navbeam.nav.offline.ZoneKey
import io.github.saltmango.navbeam.system.osm.OsmAttribution
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.OfflineCountryGroupUi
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

    var importingZone by remember { mutableStateOf<OfflineZoneItemUi?>(null) }
    var confirmingDeleteZone by remember { mutableStateOf<OfflineZoneItemUi?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refreshCatalog(force = false)
    }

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
            viewModel.importZoneFile(zone.key, uri.toString(), displayName)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        NavBeamScreenHeader(
            eyebrow = "OpenStreetMap",
            title = "Offline Map Zones",
            onBack = onBack,
            trailing = {
                if (uiState.isCatalogLoading) {
                    CircularProgressIndicator(
                        color = colors.primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .size(20.dp),
                    )
                } else {
                    IconButton(onClick = { viewModel.refreshCatalog(force = true) }) {
                        Icon(
                            imageVector = NavBeamIcons.Sync,
                            contentDescription = "Refresh map catalog",
                            tint = colors.textMid,
                        )
                    }
                }
            },
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            if (uiState.downloadedCount > 0 || uiState.totalUsedBytes > 0L) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surf2)
                        .border(1.dp, colors.line, RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    val zoneWord = if (uiState.downloadedCount == 1) "zone" else "zones"
                    Text(
                        text = if (uiState.downloadedCount > 0) {
                            "${uiState.downloadedCount} $zoneWord installed"
                        } else {
                            "Partial download on device"
                        },
                        color = colors.textHi,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = GeistFamily,
                    )
                    NavBeamChip(
                        label = "${formatBytes(uiState.totalUsedBytes)} used",
                        tone = if (uiState.downloadedCount > 0) ChipTone.Success else ChipTone.Warn,
                    )
                }
            }

            if (uiState.countries.isNotEmpty() && (uiState.catalogError != null || uiState.isCatalogFromCache)) {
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
                        text = if (uiState.catalogError != null) {
                            "Offline mode · Showing saved zones."
                        } else {
                            "Showing cached catalog. Tap Refresh for latest zones."
                        },
                        color = colors.textMid,
                        fontSize = 12.sp,
                        fontFamily = GeistFamily,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = !uiState.isCatalogLoading,
                        onClick = { viewModel.refreshCatalog(force = true) },
                    ) {
                        Text("Refresh", color = colors.primary, fontFamily = GeistFamily)
                    }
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

            if (uiState.countries.isEmpty()) {
                NavBeamCard(padding = 20.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (uiState.isCatalogLoading) {
                            CircularProgressIndicator(
                                color = colors.primary,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = "Loading offline maps…",
                                color = colors.textMid,
                                fontSize = 13.sp,
                                fontFamily = GeistFamily,
                            )
                        } else {
                            Icon(
                                imageVector = NavBeamIcons.ErrorOutline,
                                contentDescription = null,
                                tint = colors.textMid,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = if (uiState.catalogError != null) {
                                    "Offline maps aren't available right now."
                                } else {
                                    "No offline map zones available yet."
                                },
                                color = colors.textHi,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = GeistFamily,
                            )
                            NavBeamButton(
                                label = "Retry",
                                icon = NavBeamIcons.Sync,
                                onClick = { viewModel.refreshCatalog(force = true) },
                                variant = BtnVariant.Primary,
                                size = BtnSize.Sm,
                            )
                        }
                    }
                }
            } else {
                uiState.countries.forEach { country ->
                    CountryZoneSection(
                        country = country,
                        onToggleExpand = { viewModel.toggleCountryExpanded(country.countryId) },
                        onDownload = { key -> viewModel.downloadZone(key) },
                        onCancel = { key -> viewModel.cancelDownload(key) },
                        onDelete = { item -> confirmingDeleteZone = item },
                        onImportFile = { item ->
                            importingZone = item
                            filePickerLauncher.launch(arrayOf("*/*"))
                        },
                    )
                }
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

    confirmingDeleteZone?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmingDeleteZone = null },
            containerColor = colors.surf1,
            title = {
                Text(
                    text = "Delete ${item.name}?",
                    color = colors.textHi,
                    fontFamily = GeistFamily,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = "Removes saved or partial map, POI search, and routing data for ${item.name}.",
                    color = colors.textMid,
                    fontFamily = GeistFamily,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteZone(item.key)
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
private fun CountryZoneSection(
    country: OfflineCountryGroupUi,
    onToggleExpand: () -> Unit,
    onDownload: (ZoneKey) -> Unit,
    onCancel: (ZoneKey) -> Unit,
    onDelete: (OfflineZoneItemUi) -> Unit,
    onImportFile: (OfflineZoneItemUi) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surf2)
                .border(1.dp, colors.line, RoundedCornerShape(10.dp))
                .clickable(onClick = onToggleExpand)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = country.countryName,
                    color = colors.textHi,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
                val zoneWord = if (country.zones.size == 1) "zone" else "zones"
                val sub = if (country.installedCount > 0) {
                    "${country.installedCount} installed · ${country.zones.size} $zoneWord"
                } else {
                    "${country.zones.size} $zoneWord"
                }
                Text(
                    text = sub,
                    color = colors.textLo,
                    fontSize = 11.5.sp,
                    fontFamily = GeistMonoFamily,
                )
            }
            Icon(
                imageVector = if (country.isExpanded) NavBeamIcons.ChevronUp else NavBeamIcons.ChevronDown,
                contentDescription = if (country.isExpanded) "Collapse ${country.countryName}" else "Expand ${country.countryName}",
                tint = colors.textMid,
                modifier = Modifier.size(20.dp),
            )
        }

        if (country.isExpanded) {
            country.zones.forEach { item ->
                OfflineZoneCard(
                    item = item,
                    onDownload = { onDownload(item.key) },
                    onCancel = { onCancel(item.key) },
                    onDelete = { onDelete(item) },
                    onImportFile = { onImportFile(item) },
                )
            }
        }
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
    val state = item.state
    val displaySizeBytes = when {
        item.sizeBytes > 0L -> item.sizeBytes
        state is ZoneDownloadState.Downloaded -> state.totalBytes
        else -> 0L
    }

    val isInstalled = state is ZoneDownloadState.Downloaded
    val cardContainerColor = if (isInstalled) {
        colors.success.copy(alpha = if (colors.isDark) 0.09f else 0.06f).compositeOver(colors.surf1)
    } else {
        colors.surf1
    }
    val cardBorderColor = when {
        item.isHighlighted -> colors.primaryTint2
        isInstalled -> colors.success.copy(alpha = if (colors.isDark) 0.42f else 0.35f)
        else -> null
    }

    NavBeamCard(
        glow = item.isHighlighted,
        padding = 14.dp,
        containerColor = cardContainerColor,
        borderColor = cardBorderColor,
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
                            text = item.name,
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
                    if (item.coverage.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = item.coverage,
                            color = colors.textLo,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontFamily = GeistFamily,
                        )
                    }
                    if (displaySizeBytes > 0L) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = formatBytes(displaySizeBytes),
                            color = colors.textMid,
                            fontSize = 11.5.sp,
                            fontFamily = GeistMonoFamily,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                when {
                    state is ZoneDownloadState.NotDownloaded ->
                        NavBeamChip(label = "Not installed", tone = ChipTone.Off)
                    state is ZoneDownloadState.Partial ->
                        NavBeamChip(
                            label = "${formatBytes(state.downloadedBytes)} partial",
                            tone = ChipTone.Warn,
                            dot = true,
                        )
                    state is ZoneDownloadState.Downloading ->
                        NavBeamChip(label = "${(state.progress * 100).toInt()}%", tone = ChipTone.Primary)
                    state is ZoneDownloadState.Downloaded && item.hasUpdate ->
                        NavBeamChip(label = "Update available", tone = ChipTone.Warn, dot = true)
                    state is ZoneDownloadState.Downloaded ->
                        NavBeamChip(label = "Installed", tone = ChipTone.Success, dot = true)
                    state is ZoneDownloadState.Failed ->
                        NavBeamChip(label = "Error", tone = ChipTone.Alert, dot = true)
                }
            }

            if (state is ZoneDownloadState.Downloading) {
                val targetBytes = state.totalBytes.takeIf { it > 0L } ?: displaySizeBytes
                val progress = if (targetBytes > 0L) {
                    (state.downloadedBytes.toFloat() / targetBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NavBeamProgressBar(
                        progress = progress,
                        color = colors.primary,
                        height = 5.dp,
                    )
                    Text(
                        text = buildString {
                            append(state.currentStep)
                            if (targetBytes > 0L) {
                                append(" · ")
                                append(formatBytes(state.downloadedBytes))
                                append(" / ")
                                append(formatBytes(targetBytes))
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
                            label = "Download",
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
                        label = "Cancel",
                        icon = NavBeamIcons.X,
                        onClick = onCancel,
                        variant = BtnVariant.Secondary,
                        size = BtnSize.Sm,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is ZoneDownloadState.Downloaded -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (item.hasUpdate) {
                            NavBeamButton(
                                label = "Update",
                                icon = NavBeamIcons.Download,
                                onClick = onDownload,
                                variant = BtnVariant.Primary,
                                size = BtnSize.Sm,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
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
