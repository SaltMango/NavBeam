package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageResult
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ThemeMode

/**
 * Compact circular map icon button placed to the right of the Route search bar to open
 * the map/routing provider selection sheet.
 */
@Composable
fun RouteMapProviderChipButton(
    selectedMode: MapProviderMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(colors.bg1)
            .border(1.dp, colors.line3, CircleShape)
            .clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = NavBeamIcons.Map,
            contentDescription = "Select map engine (${selectedMode.displayName})",
            tint = colors.primary,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * Modal bottom sheet letting riders choose between Google Directions API, Google Routes API, and OSM.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteMapProviderBottomSheet(
    selectedMode: MapProviderMode,
    downloadedZoneCount: Int,
    onSelectMode: (MapProviderMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surf1,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.line2) },
    ) {
        RouteMapProviderSheetContent(
            selectedMode = selectedMode,
            downloadedZoneCount = downloadedZoneCount,
            onSelectMode = { mode ->
                onSelectMode(mode)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun RouteMapProviderSheetContent(
    selectedMode: MapProviderMode,
    downloadedZoneCount: Int,
    onSelectMode: (MapProviderMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val modes = MapProviderMode.entries
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 4.dp, bottom = 24.dp),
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
                    .clickable(role = Role.Button, onClick = onDismiss),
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
                val isSelected = mode == selectedMode
                val (title, subtitle, icon) = when (mode) {
                    MapProviderMode.DIRECTIONS -> Triple(
                        "Google Directions API",
                        "Online · Road & two-wheeler routing",
                        NavBeamIcons.Route,
                    )
                    MapProviderMode.ROUTES -> Triple(
                        "Google Routes API",
                        "Online · Traffic-aware v2 routing",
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
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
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
                        .clickable(role = Role.RadioButton) { onSelectMode(mode) }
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
    }
}

@Preview(showBackground = true)
@Composable
private fun RouteMapProviderSheetLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(modifier = Modifier.background(NavBeamTheme.colors.surf1)) {
            RouteMapProviderSheetContent(
                selectedMode = MapProviderMode.OSM,
                downloadedZoneCount = 2,
                onSelectMode = {},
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
                downloadedZoneCount = 1,
                onSelectMode = {},
                onDismiss = {},
            )
        }
    }
}

/**
 * Modular offline map canvas shown on the Route tab when [MapProviderMode.OSM] is active,
 * keeping Google's [NavBeamMap] completely untouched.
 */
@Composable
fun OsmOfflineMapPanel(
    downloadedZones: Set<IndiaZone>,
    zoneCoverageIssue: ZoneCoverageResult.Issue?,
    onOpenOfflineZones: (IndiaZone?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surf1),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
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
}

/**
 * Actionable banner displayed in destination selection / route sheet whenever an OSM destination
 * cannot be routed because no zone is downloaded or the destination crosses/falls outside zones.
 */
@Composable
fun OsmZoneCoverageBanner(
    issue: ZoneCoverageResult.Issue,
    onOpenOfflineZones: (IndiaZone?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.alertTint)
            .border(1.dp, colors.alert.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = NavBeamIcons.ErrorOutline,
                contentDescription = null,
                tint = colors.alert,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = issue.message,
                color = colors.textHi,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                fontFamily = GeistFamily,
                modifier = Modifier.weight(1f),
            )
        }
        val targetZone = issue.requiredZone
        NavBeamButton(
            label = if (targetZone != null) "Download ${targetZone.displayName}" else "Manage Offline Zones",
            icon = NavBeamIcons.Download,
            onClick = { onOpenOfflineZones(targetZone) },
            variant = BtnVariant.Secondary,
            size = BtnSize.Sm,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
