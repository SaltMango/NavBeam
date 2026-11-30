package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.BtnSize
import io.github.saltmango.navbeam.ui.components.BtnVariant
import io.github.saltmango.navbeam.ui.components.ChipTone
import io.github.saltmango.navbeam.ui.components.NavBeamButton
import io.github.saltmango.navbeam.ui.components.NavBeamChip
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme

private const val HOME_COMMUNITY_GITHUB_URL = "https://github.com/SaltMango/NavBeam"
private const val HOME_TEMPLATE_SCHEMA_URL = "https://github.com/SaltMango/NavBeam/blob/main/DashProfile.json"

@Composable
fun NoProfileHomeContent(
    mapMode: MapProviderMode,
    hasMapsKey: Boolean,
    hasDownloadedOsmZone: Boolean = false,
    onSetupProfile: () -> Unit,
    onOpenApiKeyDialog: () -> Unit,
    onOpenOfflineZones: () -> Unit = {},
    onOpenExternalUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors

    BoxWithConstraints(modifier = modifier) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(top = 12.dp, bottom = 28.dp),
        ) {
            val isOsmMissingZones = mapMode == MapProviderMode.OSM && !hasDownloadedOsmZone
            val isGoogleMissingKey = mapMode.requiresGoogleKey && !hasMapsKey
            if (isOsmMissingZones || isGoogleMissingKey) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.alertTint)
                        .border(1.dp, colors.alert.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                        .clickable {
                            if (isOsmMissingZones) onOpenOfflineZones() else onOpenApiKeyDialog()
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Icon(
                        imageVector = if (isOsmMissingZones) NavBeamIcons.Download else NavBeamIcons.LocationPin,
                        contentDescription = "Map Setup Warning",
                        tint = colors.alert,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (isOsmMissingZones) {
                            "Offline India zone required · Tap to download"
                        } else {
                            "${mapMode.displayName} key missing · Tap to add"
                        },
                        color = colors.textHi,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = GeistFamily,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = NavBeamIcons.ChevronRight,
                        contentDescription = null,
                        tint = colors.textLo,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(104.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(104.dp)
                        .clip(CircleShape)
                        .background(colors.alertTint)
                        .border(1.dp, colors.alert.copy(alpha = 0.25f), CircleShape),
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(colors.surf1)
                        .border(1.5.dp, colors.alert.copy(alpha = 0.45f), CircleShape),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.MissingFile,
                        contentDescription = "Missing Display Profile",
                        tint = colors.alert,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            NavBeamChip(label = "NO PROFILE LOADED", tone = ChipTone.Alert, dot = true)

            Spacer(Modifier.height(16.dp))

            Text(
                text = "Load a Display Profile",
                color = colors.textHi,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = GeistFamily,
                letterSpacing = (-0.5).sp,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(10.dp))

            Text(
                text = "Import your motorcycle display's .json profile to enable Wi-Fi linking, off-screen video encoding, and turn-by-turn dash navigation.",
                color = colors.textMid,
                fontSize = 14.sp,
                lineHeight = 21.sp,
                fontFamily = GeistFamily,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 8.dp),
            )

            Spacer(Modifier.weight(1.15f))

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp),
            ) {
                NavBeamButton(
                    label = "Load Display Profile",
                    onClick = onSetupProfile,
                    icon = NavBeamIcons.UploadFile,
                    variant = BtnVariant.Primary,
                    size = BtnSize.Lg,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    NavBeamButton(
                        label = "GitHub Repo",
                        onClick = { onOpenExternalUrl(HOME_COMMUNITY_GITHUB_URL) },
                        icon = NavBeamIcons.OpenInNew,
                        variant = BtnVariant.Ghost,
                        size = BtnSize.Sm,
                        modifier = Modifier.weight(1f),
                    )
                    NavBeamButton(
                        label = "JSON Template",
                        onClick = { onOpenExternalUrl(HOME_TEMPLATE_SCHEMA_URL) },
                        icon = NavBeamIcons.Code,
                        variant = BtnVariant.Ghost,
                        size = BtnSize.Sm,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
