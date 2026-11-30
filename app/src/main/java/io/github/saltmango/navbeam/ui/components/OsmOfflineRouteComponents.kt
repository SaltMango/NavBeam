package io.github.saltmango.navbeam.ui.components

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
import androidx.compose.material3.BottomSheetDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
 * Returns the compact display label shown in the Route search active-map pill.
 */
fun activeMapProviderLabel(mode: MapProviderMode?): String = when (mode) {
    MapProviderMode.DIRECTIONS -> "Google Directions"
    MapProviderMode.ROUTES -> "Google Routes"
    MapProviderMode.OSM -> "OSM"
    null -> "Select"
}

/**
 * Compact pill placed directly below the Route search bar displaying the active map engine
 * (or "Select" when unset) and opening the map engine selector sheet on tap.
 */
@Composable
fun RouteActiveMapChip(
    selectedMode: MapProviderMode?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(colors.bg1)
            .border(1.dp, colors.line3, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 8.dp),
    ) {
        Text(
            text = activeMapProviderLabel(selectedMode),
            color = colors.textHi,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = GeistFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = NavBeamIcons.ChevronDown,
            contentDescription = "Select map engine",
            tint = colors.textLo,
            modifier = Modifier.size(14.dp),
        )
    }
}

/**
 * Modal bottom sheet letting riders choose between Google Directions API, Google Routes API, and OSM.
 * Selecting a Google mode without a stored API key reveals an inline key input and verifies the key
 * against the selected Google endpoint before saving.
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
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.line2) },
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
    onClearVerifyError: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val modes = MapProviderMode.entries

    fun hasKeyFor(mode: MapProviderMode): Boolean = when (mode) {
        MapProviderMode.DIRECTIONS -> hasDirectionsKey
        MapProviderMode.ROUTES -> hasRoutesKey
        MapProviderMode.OSM -> true
    }

    var keyPromptMode by remember(selectedMode, hasDirectionsKey, hasRoutesKey) {
        mutableStateOf(selectedMode.takeIf { it.requiresGoogleKey && !hasKeyFor(it) })
    }
    var apiKeyInput by remember(keyPromptMode) { mutableStateOf("") }
    val highlightedMode = keyPromptMode ?: selectedMode
    val isVerifying = verifyingMode != null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .imePadding()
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
                val isSelected = mode == highlightedMode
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
                        .clickable(enabled = !isVerifying, role = Role.RadioButton) {
                            if (mode.requiresGoogleKey && !hasKeyFor(mode)) {
                                if (keyPromptMode != mode) {
                                    onClearVerifyError()
                                    keyPromptMode = mode
                                }
                            } else {
                                onClearVerifyError()
                                keyPromptMode = null
                                onSelectMode(mode)
                            }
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

        val promptMode = keyPromptMode
        if (promptMode != null) {
            Spacer(Modifier.height(14.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(NavBeamTheme.shapes.card)
                    .background(colors.surf2)
                    .border(1.dp, colors.line, NavBeamTheme.shapes.card)
                    .padding(14.dp),
            ) {
                Text(
                    text = "${promptMode.displayName} Key",
                    color = colors.textHi,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
                Text(
                    text = when (promptMode) {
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
                    placeholder = { Text("AIzaSy...") },
                    singleLine = true,
                    enabled = !isVerifying,
                    isError = verifyError != null,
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
                                    contentDescription = "Clear key",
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
                                onVerifyAndSaveKey(promptMode, apiKeyInput)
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
                        label = if (isVerifying) "Checking key..." else "Save & Verify",
                        icon = if (isVerifying) null else NavBeamIcons.Check,
                        onClick = { onVerifyAndSaveKey(promptMode, apiKeyInput) },
                        enabled = apiKeyInput.isNotBlank() && !isVerifying,
                        modifier = Modifier.weight(1f),
                    )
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
                onClearVerifyError = {},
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
