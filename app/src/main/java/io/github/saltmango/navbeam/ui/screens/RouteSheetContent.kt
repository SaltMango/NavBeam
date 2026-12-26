package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.core.map.PrefetchProgress
import io.github.saltmango.navbeam.nav.data.SavedLocation
import io.github.saltmango.navbeam.nav.data.SavedRoute
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import io.github.saltmango.navbeam.nav.voice.VoiceMode
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ConnStage
import io.github.saltmango.navbeam.viewmodel.DashUiState
import io.github.saltmango.navbeam.viewmodel.RouteState

@Composable
fun ColumnScope.RouteSheetContent(
    routeState: RouteState,
    savedList: List<SavedLocation>,
    recents: List<SharedLocation>,
    savedRoutes: List<SavedRoute>,
    prefetchProgress: PrefetchProgress,
    voiceMode: VoiceMode,
    requiresOfflineZones: Boolean,
    sending: Boolean,
    connStage: ConnStage = ConnStage.OFFLINE,
    aaActive: Boolean = false,
    onStopAa: () -> Unit = {},
    travelMode: RouteTravelMode = RouteTravelMode.TWO_WHEELER,
    onTravelModeChange: (RouteTravelMode) -> Unit = {},
    onSelectRouteOption: (Int) -> Unit = {},
    onOpenQuickSettings: () -> Unit,
    onClearDestination: () -> Unit,
    onSelectRecent: (SharedLocation) -> Unit,
    onLoadSavedRoute: (SavedRoute, Boolean) -> Unit,
    onDeleteSavedRoute: (SavedRoute) -> Unit,
    onSelectSaved: (SavedLocation) -> Unit,
    onEditSaved: (SavedLocation) -> Unit,
    onSaveRouteOffline: () -> Unit,
    onVoiceModeChange: (VoiceMode) -> Unit,
    onStartNavigation: () -> Unit,
    onToggleSaveDestination: (SavedLocation?) -> Unit,
) {
    val colors = NavBeamTheme.colors
    val dest = routeState.destination
    val destName = dest?.name ?: "Set Destination"
    val destSub = dest?.let { "%.5f, %.5f".format(it.lat, it.lng) } ?: ""

    if (dest != null) {
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(40.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.primary),
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = destName,
                    color = colors.textHi,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    letterSpacing = (-0.3).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (destSub.isNotBlank()) {
                    Text(
                        text = destSub,
                        color = colors.textLo,
                        fontSize = 12.5.sp,
                        fontFamily = GeistMonoFamily,
                        modifier = Modifier.padding(top = 1.dp),
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            NavBeamIconButton(
                icon = NavBeamIcons.Gear,
                onClick = onOpenQuickSettings,
                size = 48.dp,
                tint = colors.textHi,
                contentDescription = "Quick ride settings",
            )
            Spacer(Modifier.width(8.dp))
            NavBeamIconButton(
                icon = NavBeamIcons.X,
                onClick = onClearDestination,
                size = 48.dp,
                tint = colors.alert,
                contentDescription = "Clear destination",
            )
        }
        Spacer(Modifier.height(12.dp))
        NavBeamDivider()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(bottom = 8.dp),
    ) {
        if (dest == null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Where to?",
                color = colors.textHi,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = GeistFamily,
                letterSpacing = (-0.4).sp,
                modifier = Modifier.fillMaxWidth(),
            )

            if (recents.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                NavBeamEyebrow("Recent Searches", Modifier.padding(bottom = 8.dp, start = 4.dp))
                NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 6.dp) {
                    recents.forEachIndexed { i, loc ->
                        if (i > 0) NavBeamDivider(Modifier.padding(horizontal = 4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectRecent(loc) }
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(NavBeamTheme.shapes.iconBadge)
                                    .background(colors.surf2),
                            ) {
                                Icon(
                                    imageVector = NavBeamIcons.History,
                                    contentDescription = null,
                                    tint = colors.textMid,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = loc.name,
                                    color = colors.textHi,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistFamily,
                                    maxLines = 1,
                                )
                                Text(
                                    text = "%.5f, %.5f".format(loc.lat, loc.lng),
                                    color = colors.textLo,
                                    fontSize = 12.sp,
                                    fontFamily = GeistMonoFamily,
                                    modifier = Modifier.padding(top = 2.dp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            if (savedRoutes.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                NavBeamEyebrow("Saved Offline Routes", Modifier.padding(bottom = 8.dp, start = 4.dp))
                NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 6.dp) {
                    savedRoutes.forEachIndexed { i, item ->
                        if (i > 0) NavBeamDivider(Modifier.padding(horizontal = 4.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .padding(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(NavBeamTheme.shapes.iconBadge)
                                        .background(colors.successTint),
                                ) {
                                    Icon(
                                        imageVector = NavBeamIcons.Route,
                                        contentDescription = null,
                                        tint = colors.success,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        color = colors.textHi,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = GeistFamily,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = "%.0f km • 100%% Offline Ready".format(item.distanceMeters / 1000.0),
                                        color = colors.textLo,
                                        fontSize = 12.sp,
                                        fontFamily = GeistMonoFamily,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable { onDeleteSavedRoute(item) },
                                ) {
                                    Icon(
                                        imageVector = NavBeamIcons.Trash,
                                        contentDescription = "Delete saved route",
                                        tint = colors.alert,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                NavBeamButton(
                                    label = "${item.fromName} → ${item.toName}",
                                    onClick = { onLoadSavedRoute(item, false) },
                                    variant = BtnVariant.Primary,
                                    size = BtnSize.Sm,
                                    modifier = Modifier.weight(1f),
                                )
                                if (item.returnRouteJson.isNotBlank()) {
                                    NavBeamButton(
                                        label = "Return (${item.toName} → ${item.fromName})",
                                        onClick = { onLoadSavedRoute(item, true) },
                                        variant = BtnVariant.Secondary,
                                        size = BtnSize.Sm,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (savedList.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                NavBeamEyebrow("Saved Destinations", Modifier.padding(bottom = 8.dp, start = 4.dp))
                NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 6.dp) {
                    savedList.forEachIndexed { i, loc ->
                        if (i > 0) NavBeamDivider(Modifier.padding(horizontal = 4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectSaved(loc) }
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(NavBeamTheme.shapes.iconBadge)
                                    .background(colors.primaryTint),
                            ) {
                                Icon(
                                    imageVector = NavBeamIcons.LocationPin,
                                    contentDescription = null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = loc.name,
                                    color = colors.textHi,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistFamily,
                                    maxLines = 1,
                                )
                                Text(
                                    text = if (loc.note.isNotBlank()) loc.note else "%.4f, %.4f".format(loc.lat, loc.lng),
                                    color = colors.textLo,
                                    fontSize = 12.sp,
                                    fontFamily = GeistMonoFamily,
                                    modifier = Modifier.padding(top = 2.dp),
                                    maxLines = 1,
                                )
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { onEditSaved(loc) },
                            ) {
                                Icon(
                                    imageVector = NavBeamIcons.Edit,
                                    contentDescription = "Edit saved destination",
                                    tint = colors.textLo,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(18.dp))
                NavBeamEmptyState(
                    icon = NavBeamIcons.Pin,
                    title = "No saved destinations yet",
                    subtitle = "Bookmarked locations will appear here.",
                    padding = 16.dp,
                )
            }
        } else {
            Spacer(Modifier.height(12.dp))
            val routing = routeState.routing
            val durationColor = when {
                routing -> colors.textHi
                routeState.trafficDelaySeconds > 600 -> colors.alert
                routeState.trafficDelaySeconds > 180 -> colors.warn
                else -> colors.success
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
            ) {
                NavBeamMetricCard(
                    value = if (routing) "\u2026" else (routeState.distanceText ?: "\u2014"),
                    label = "Distance",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                NavBeamMetricCard(
                    value = if (routing) "\u2026" else (routeState.durationText ?: "\u2014"),
                    label = "Duration",
                    valueColor = durationColor,
                    emphasize = true,
                    modifier = Modifier.weight(1.2f).fillMaxHeight(),
                )
                NavBeamMetricCard(
                    value = if (routing) "\u2026" else (routeState.etaText ?: "\u2014"),
                    label = "Arrive",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }

            if (!routing && routeState.routeOptions.size > 1) {
                Spacer(Modifier.height(14.dp))
                RouteOptionsSelector(
                    options = routeState.routeOptions,
                    selectedIndex = routeState.selectedRouteIndex,
                    onSelect = onSelectRouteOption,
                )
            }

            if (!routing && !routeState.routeError.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.alertTint)
                        .border(1.dp, colors.alert.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.ErrorOutline,
                        contentDescription = null,
                        tint = colors.alert,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = routeState.routeError,
                        color = colors.textHi,
                        fontSize = 12.5.sp,
                        fontFamily = GeistFamily,
                    )
                }
            }

            if (prefetchProgress.total > 0) {
                Spacer(Modifier.height(14.dp))
                val progressColor = if (prefetchProgress.isDownloading) colors.primary else colors.success
                NavBeamCard(
                    modifier = Modifier.fillMaxWidth(),
                    padding = 12.dp,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = if (prefetchProgress.isDownloading) NavBeamIcons.Download else NavBeamIcons.Check,
                                    contentDescription = null,
                                    tint = progressColor,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = if (prefetchProgress.isDownloading) "Downloading offline map" else "Offline map ready for ride",
                                    color = colors.textHi,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistFamily,
                                )
                            }
                            Text(
                                text = "${prefetchProgress.percentage}%",
                                color = progressColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = GeistMonoFamily,
                            )
                        }

                        Spacer(Modifier.height(8.dp))

                        NavBeamProgressBar(
                            progress = prefetchProgress.percentage / 100f,
                            color = progressColor,
                            height = 5.dp,
                        )

                        Spacer(Modifier.height(4.dp))

                        Text(
                            text = "${prefetchProgress.completed} of ${prefetchProgress.total} map tiles cached",
                            color = colors.textLo,
                            fontSize = 11.5.sp,
                            fontFamily = GeistMonoFamily,
                        )
                    }
                }
            }

            if (!requiresOfflineZones) {
                Spacer(Modifier.height(10.dp))
                NavBeamButton(
                    label = "Save Route Offline (Both Directions)",
                    onClick = onSaveRouteOffline,
                    icon = NavBeamIcons.Save,
                    variant = BtnVariant.Secondary,
                    size = BtnSize.Lg,
                    enabled = routeState.route != null && !routeState.routing,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (requiresOfflineZones) {
                Spacer(Modifier.height(18.dp))
                OsmTravelModeSelector(
                    travelMode = travelMode,
                    onTravelModeChange = onTravelModeChange,
                )
            }

            Spacer(Modifier.height(22.dp))

            val voice = when (voiceMode) {
                VoiceMode.OFF -> "Off"
                VoiceMode.TONE -> "Tone only"
                VoiceMode.FULL -> "Voice"
            }

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            ) {
                NavBeamEyebrow("Voice guidance")
                Icon(
                    imageVector = if (voice == "Off") NavBeamIcons.SpeakerOff else NavBeamIcons.Speaker,
                    contentDescription = null,
                    tint = if (voice == "Off") colors.textLo else colors.primary,
                    modifier = Modifier.size(18.dp),
                )
            }

            NavBeamSegmentedControl(
                options = listOf("Off", "Tone only", "Voice"),
                selected = voice,
                onSelect = {
                    onVoiceModeChange(
                        when (it) {
                            "Off" -> VoiceMode.OFF
                            "Voice" -> VoiceMode.FULL
                            else -> VoiceMode.TONE
                        }
                    )
                },
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            )
        }
    }

    if (dest != null) {
        val savedItem = savedList.find { it.lat == dest.lat && it.lng == dest.lng }
        val isSaved = savedItem != null
        val isZoneBlocked = requiresOfflineZones && routeState.zoneCoverageIssue != null
        if (aaActive) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 18.dp, top = 10.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.warnTint)
                    .border(1.dp, colors.warn.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = NavBeamIcons.ErrorOutline,
                    contentDescription = null,
                    tint = colors.warn,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Android Auto is active. Stop it before starting Map Stream.",
                    color = colors.textHi,
                    fontSize = 12.sp,
                    fontFamily = GeistFamily,
                    modifier = Modifier.weight(1f),
                )
                NavBeamButton(
                    label = "Stop AA",
                    onClick = onStopAa,
                    variant = BtnVariant.Danger,
                    size = BtnSize.Sm,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavBeamButton(
                label = routeStartButtonLabel(
                    sending = sending,
                    isZoneBlocked = isZoneBlocked,
                    routing = routeState.routing,
                    connStage = connStage,
                    aaActive = aaActive,
                ),
                onClick = onStartNavigation,
                icon = if (sending) NavBeamIcons.Check else NavBeamIcons.Navi,
                variant = if (sending) BtnVariant.Secondary else BtnVariant.Primary,
                size = BtnSize.Lg,
                enabled = !sending && !isZoneBlocked && !aaActive,
                modifier = Modifier.weight(1f),
            )
            NavBeamIconButton(
                icon = if (isSaved) NavBeamIcons.Trash else NavBeamIcons.Save,
                onClick = { onToggleSaveDestination(savedItem) },
                size = 58.dp,
                tint = if (isSaved) colors.alert else null,
                contentDescription = if (isSaved) "Remove saved destination" else "Save destination",
            )
        }
    } else {
        Spacer(Modifier.height(16.dp))
    }
}

internal fun routeStartButtonLabel(
    sending: Boolean,
    isZoneBlocked: Boolean,
    routing: Boolean,
    connStage: ConnStage,
    aaActive: Boolean = false,
): String = when {
    sending -> "Starting..."
    aaActive -> "Stop AA First"
    isZoneBlocked -> "Zone Required"
    routing -> "Routing..."
    connStage == ConnStage.CONNECTED || connStage == ConnStage.STREAMING -> "Start Navigation"
    else -> "Connect & Start"
}

@Composable
private fun RouteOptionsSelector(
    options: List<Route>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        NavBeamEyebrow(
            text = "Route options (${options.size})",
            modifier = Modifier.padding(bottom = 8.dp, start = 2.dp),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
        ) {
            options.forEachIndexed { idx, option ->
                val selected = idx == selectedIndex
                val totalMin = (option.totalSeconds / 60.0).toInt()
                val durationLabel = if (totalMin >= 60) "${totalMin / 60}h ${totalMin % 60}m" else "${totalMin}m"
                val km = option.totalMeters / 1000.0
                val distLabel = if (km < 10.0) "%.1f km".format(km) else "%.0f km".format(km)
                val tag = if (idx == 0) "Fastest" else "Alt $idx"

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(NavBeamTheme.shapes.tile)
                        .background(if (selected) colors.primaryTint else colors.surf1)
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) colors.primary else colors.line,
                            shape = NavBeamTheme.shapes.tile,
                        )
                        .clickable { onSelect(idx) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = tag.uppercase(),
                        color = if (selected) colors.primary else colors.textLo,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistFamily,
                        letterSpacing = 0.6.sp,
                        maxLines = 1,
                    )
                    Text(
                        text = durationLabel,
                        color = colors.textHi,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        text = distLabel,
                        color = colors.textMid,
                        fontSize = 11.5.sp,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                    if (option.summary.isNotBlank()) {
                        Text(
                            text = option.summary,
                            color = colors.textLo,
                            fontSize = 10.5.sp,
                            fontFamily = GeistFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

internal enum class ConnectStepStatus { PENDING, ACTIVE, DONE, ERROR }

internal data class ConnectStepState(
    val label: String,
    val status: ConnectStepStatus,
)

internal fun buildConnectSteps(
    stage: ConnStage,
    needsWifiOn: Boolean,
    reachedAuth: Boolean = false,
    freeMap: Boolean = false,
    trackJourney: Boolean = false,
): List<ConnectStepState> {
    val castStepLabel = when {
        freeMap && trackJourney -> "Cast & Track Journey"
        freeMap -> "Cast Free Map"
        else -> "Cast Navigation"
    }
    if (needsWifiOn) {
        return listOf(
            ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.ERROR),
            ConnectStepState("Authenticate Link", ConnectStepStatus.PENDING),
            ConnectStepState(castStepLabel, ConnectStepStatus.PENDING),
        )
    }
    return when (stage) {
        ConnStage.OFFLINE, ConnStage.WIFI -> listOf(
            ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.ACTIVE),
            ConnectStepState("Authenticate Link", ConnectStepStatus.PENDING),
            ConnectStepState(castStepLabel, ConnectStepStatus.PENDING),
        )
        ConnStage.AUTH -> listOf(
            ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.DONE),
            ConnectStepState("Authenticate Link", ConnectStepStatus.ACTIVE),
            ConnectStepState(castStepLabel, ConnectStepStatus.PENDING),
        )
        ConnStage.CONNECTED -> listOf(
            ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.DONE),
            ConnectStepState("Authenticate Link", ConnectStepStatus.DONE),
            ConnectStepState(castStepLabel, ConnectStepStatus.ACTIVE),
        )
        ConnStage.STREAMING -> listOf(
            ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.DONE),
            ConnectStepState("Authenticate Link", ConnectStepStatus.DONE),
            ConnectStepState(castStepLabel, ConnectStepStatus.DONE),
        )
        ConnStage.ERROR -> if (reachedAuth) {
            listOf(
                ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.DONE),
                ConnectStepState("Authenticate Link", ConnectStepStatus.ERROR),
                ConnectStepState(castStepLabel, ConnectStepStatus.PENDING),
            )
        } else {
            listOf(
                ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.ERROR),
                ConnectStepState("Authenticate Link", ConnectStepStatus.PENDING),
                ConnectStepState(castStepLabel, ConnectStepStatus.PENDING),
            )
        }
    }
}

@Composable
fun RouteConnectingOverlay(
    dashUi: DashUiState,
    hasConfiguredProfile: Boolean,
    freeMap: Boolean = false,
    trackJourney: Boolean = false,
    onCancel: () -> Unit,
    onLoadProfile: () -> Unit,
    onReconnect: () -> Unit,
    onPreview: (() -> Unit)? = null,
) {
    val colors = NavBeamTheme.colors
    var reachedAuth by remember { mutableStateOf(dashUi.stage == ConnStage.AUTH || dashUi.stage == ConnStage.CONNECTED) }
    LaunchedEffect(dashUi.stage) {
        when (dashUi.stage) {
            ConnStage.OFFLINE, ConnStage.WIFI -> reachedAuth = false
            ConnStage.AUTH, ConnStage.CONNECTED, ConnStage.STREAMING -> reachedAuth = true
            ConnStage.ERROR -> Unit
        }
    }

    val isActionRequired = dashUi.stage == ConnStage.ERROR || dashUi.needsWifiOn
    val steps = remember(dashUi.stage, dashUi.needsWifiOn, reachedAuth, freeMap, trackJourney) {
        buildConnectSteps(
            stage = dashUi.stage,
            needsWifiOn = dashUi.needsWifiOn,
            reachedAuth = reachedAuth,
            freeMap = freeMap,
            trackJourney = trackJourney,
        )
    }

    val headerIcon = when {
        dashUi.needsWifiOn -> NavBeamIcons.Wifi
        dashUi.stage == ConnStage.ERROR -> NavBeamIcons.ErrorOutline
        dashUi.stage == ConnStage.CONNECTED -> NavBeamIcons.Navi
        else -> NavBeamIcons.Wifi
    }
    val headerTint = when {
        dashUi.stage == ConnStage.ERROR -> colors.alert
        dashUi.needsWifiOn -> colors.warn
        else -> colors.primary
    }
    val headerBg = when {
        dashUi.stage == ConnStage.ERROR -> colors.alertTint
        dashUi.needsWifiOn -> colors.warnTint
        else -> colors.primaryTint
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.scrim)
            .clickable(enabled = false) {},
        contentAlignment = Alignment.Center,
    ) {
        NavBeamCard(
            glow = !isActionRequired,
            padding = 20.dp,
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .widthIn(max = 380.dp)
                .wrapContentHeight(),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(headerBg),
                ) {
                    Icon(
                        imageVector = headerIcon,
                        contentDescription = null,
                        tint = headerTint,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = when {
                        dashUi.needsWifiOn -> "Turn On Wi-Fi"
                        dashUi.stage == ConnStage.WIFI -> "Connecting to Display"
                        dashUi.stage == ConnStage.AUTH -> "Securing Display Link"
                        dashUi.stage == ConnStage.CONNECTED -> when {
                            freeMap && trackJourney -> "Starting Map & Tracker"
                            freeMap -> "Starting Free Map"
                            else -> "Starting Navigation"
                        }
                        dashUi.stage == ConnStage.ERROR -> "Connection Failed"
                        else -> "Preparing Connection"
                    },
                    color = colors.textHi,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GeistFamily,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    text = when {
                        dashUi.needsWifiOn ->
                            "Enable Wi-Fi so NavBeam can join your motorcycle display and start casting."
                        dashUi.stage == ConnStage.WIFI ->
                            if (dashUi.ssid.isNotBlank()) "Joining ${dashUi.ssid}…" else "Searching for display Wi-Fi…"
                        dashUi.stage == ConnStage.AUTH ->
                            if (dashUi.retryAttempt > 0) {
                                "Authenticating session (attempt ${dashUi.retryAttempt})…"
                            } else {
                                "Authenticating projection session…"
                            }
                        dashUi.stage == ConnStage.CONNECTED -> "Display connected. Launching map stream…"
                        dashUi.stage == ConnStage.ERROR ->
                            dashUi.errorMessage ?: "Check display power, Wi-Fi, and proximity."
                        else -> "Getting ready to connect to your display…"
                    },
                    color = if (dashUi.stage == ConnStage.ERROR) colors.alert else colors.textMid,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                    fontFamily = GeistFamily,
                )

                Spacer(Modifier.height(16.dp))

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surf2)
                        .border(1.dp, colors.line, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    steps.forEach { step ->
                        ConnectStepRow(step = step)
                    }
                }

                if (!isActionRequired) {
                    Spacer(Modifier.height(16.dp))
                    NavBeamProgressBar(color = colors.primary, height = 4.dp)
                }

                Spacer(Modifier.height(20.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isActionRequired) {
                        NavBeamButton(
                            label = "Cancel",
                            onClick = onCancel,
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                        NavBeamButton(
                            label = when {
                                dashUi.needsWifiOn -> "Open Wi-Fi"
                                !hasConfiguredProfile -> "Load Profile"
                                else -> "Retry"
                            },
                            onClick = {
                                if (!hasConfiguredProfile && !dashUi.needsWifiOn) onLoadProfile() else onReconnect()
                            },
                            variant = BtnVariant.Primary,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        NavBeamButton(
                            label = "Cancel",
                            onClick = onCancel,
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (onPreview != null) {
                    Spacer(Modifier.height(10.dp))
                    NavBeamButton(
                        label = if (freeMap) "Preview Map (No Dash)" else "Preview Route (No Dash)",
                        onClick = onPreview,
                        variant = BtnVariant.Secondary,
                        size = BtnSize.Sm,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectStepRow(step: ConnectStepState) {
    val colors = NavBeamTheme.colors
    val dotColor = when (step.status) {
        ConnectStepStatus.DONE -> colors.success
        ConnectStepStatus.ACTIVE -> colors.primary
        ConnectStepStatus.ERROR -> colors.alert
        ConnectStepStatus.PENDING -> colors.line3
    }
    val textColor = when (step.status) {
        ConnectStepStatus.DONE -> colors.textHi
        ConnectStepStatus.ACTIVE -> colors.textHi
        ConnectStepStatus.ERROR -> colors.alert
        ConnectStepStatus.PENDING -> colors.textMid
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(18.dp)
                .clearAndSetSemantics {}
                .clip(CircleShape)
                .background(
                    when (step.status) {
                        ConnectStepStatus.DONE -> colors.successTint
                        ConnectStepStatus.ACTIVE -> colors.primaryTint
                        ConnectStepStatus.ERROR -> colors.alertTint
                        ConnectStepStatus.PENDING -> colors.surf1
                    },
                )
                .border(1.dp, dotColor.copy(alpha = 0.65f), CircleShape),
        ) {
            when (step.status) {
                ConnectStepStatus.DONE -> Icon(
                    imageVector = NavBeamIcons.Check,
                    contentDescription = null,
                    tint = colors.success,
                    modifier = Modifier.size(11.dp),
                )
                ConnectStepStatus.ERROR -> Icon(
                    imageVector = NavBeamIcons.X,
                    contentDescription = null,
                    tint = colors.alert,
                    modifier = Modifier.size(11.dp),
                )
                ConnectStepStatus.ACTIVE -> Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(colors.primary),
                )
                ConnectStepStatus.PENDING -> Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(colors.line3),
                )
            }
        }
        Text(
            text = step.label,
            color = textColor,
            fontSize = 12.5.sp,
            fontWeight = if (step.status == ConnectStepStatus.ACTIVE || step.status == ConnectStepStatus.ERROR) {
                FontWeight.SemiBold
            } else {
                FontWeight.Medium
            },
            fontFamily = GeistFamily,
        )
    }
}

@Composable
fun SaveLocationDialog(
    defaultName: String,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var name by remember { mutableStateOf(defaultName) }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onSave(name.trim(), note.trim()) },
            ) {
                Text("Save", color = if (name.isNotBlank()) colors.primary else colors.textLo)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
        title = { Text("Save destination", color = colors.textHi) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        containerColor = colors.surf1,
    )
}

@Composable
fun EditLocationDialog(
    loc: SavedLocation,
    onSave: (String, String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var name by remember { mutableStateOf(loc.name) }
    var note by remember { mutableStateOf(loc.note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onSave(name.trim(), note.trim()) },
            ) {
                Text("Save", color = if (name.isNotBlank()) colors.primary else colors.textLo)
            }
        },
        dismissButton = {
            TextButton(onClick = onDelete) {
                Text("Delete", color = colors.alert)
            }
        },
        title = { Text("Edit destination", color = colors.textHi) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it }, label = { Text("Note") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        containerColor = colors.surf1,
    )
}

@Composable
private fun OsmTravelModeSelector(
    travelMode: RouteTravelMode,
    onTravelModeChange: (RouteTravelMode) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        NavBeamEyebrow("OSM routing mode")
        Text(
            text = if (travelMode == RouteTravelMode.TWO_WHEELER) "Motorcycle" else "Car",
            color = if (travelMode == RouteTravelMode.TWO_WHEELER) colors.primary else colors.textLo,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistFamily,
        )
    }

    NavBeamSegmentedControl(
        options = RouteTravelMode.entries.map { it.label },
        selected = travelMode.label,
        onSelect = { label -> onTravelModeChange(RouteTravelMode.fromLabel(label)) },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Preview(showBackground = true)
@Composable
private fun RouteSheetHeaderLongTitlePreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Light) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.surf1),
        ) {
            RouteSheetContent(
                routeState = RouteState(
                    stops = listOf(
                        io.github.saltmango.navbeam.viewmodel.RouteStop(
                            location = SharedLocation(
                                name = "Palliparamba - Chekkikulam Road",
                                lat = 11.96257,
                                lng = 75.42483,
                            ),
                        ),
                    ),
                    distanceText = "12 km",
                    durationText = "24m",
                    etaText = "11:40",
                ),
                savedList = emptyList(),
                recents = emptyList(),
                savedRoutes = emptyList(),
                prefetchProgress = PrefetchProgress(),
                voiceMode = VoiceMode.TONE,
                requiresOfflineZones = true,
                sending = false,
                onOpenQuickSettings = {},
                onClearDestination = {},
                onSelectRecent = {},
                onLoadSavedRoute = { _, _ -> },
                onDeleteSavedRoute = {},
                onSelectSaved = {},
                onEditSaved = {},
                onSaveRouteOffline = {},
                onVoiceModeChange = {},
                onStartNavigation = {},
                onToggleSaveDestination = {},
            )
        }
    }
}

@Preview(name = "Connect Modal - Authenticating (Dark)")
@Composable
private fun RouteConnectingOverlayAuthPreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Dark) {
        Box(modifier = Modifier.size(width = 412.dp, height = 460.dp)) {
            RouteConnectingOverlay(
                dashUi = DashUiState(stage = ConnStage.AUTH, ssid = "RE-Dash-42A1"),
                hasConfiguredProfile = true,
                onCancel = {},
                onLoadProfile = {},
                onReconnect = {},
            )
        }
    }
}

@Preview(name = "Connect Modal - Wi-Fi Off (Light)")
@Composable
private fun RouteConnectingOverlayWifiOffPreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Light) {
        Box(modifier = Modifier.size(width = 412.dp, height = 460.dp)) {
            RouteConnectingOverlay(
                dashUi = DashUiState(stage = ConnStage.OFFLINE, needsWifiOn = true),
                hasConfiguredProfile = true,
                onCancel = {},
                onLoadProfile = {},
                onReconnect = {},
            )
        }
    }
}

@Preview(name = "Connect Modal - Error (Light)")
@Composable
private fun RouteConnectingOverlayErrorPreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Light) {
        Box(modifier = Modifier.size(width = 412.dp, height = 460.dp)) {
            RouteConnectingOverlay(
                dashUi = DashUiState(
                    stage = ConnStage.ERROR,
                    errorMessage = "Display handshake timed out.",
                ),
                hasConfiguredProfile = true,
                onCancel = {},
                onLoadProfile = {},
                onReconnect = {},
            )
        }
    }
}
