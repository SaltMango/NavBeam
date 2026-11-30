package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DashProfileSummary
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.ChipTone
import io.github.saltmango.navbeam.ui.components.NavBeamCard
import io.github.saltmango.navbeam.ui.components.NavBeamChip
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.components.NavBeamEyebrow
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme

@Composable
fun EmptyProfileHeroCard(
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors

    val glassShape = RoundedCornerShape(22.dp)
    val glassBg = if (colors.isDark) Color(0xA611202E) else Color(0xCCFFFFFF)
    val borderTop = if (colors.isDark) colors.primary.copy(alpha = 0.38f) else Color.White
    val borderBottom = if (colors.isDark) colors.primary.copy(alpha = 0.14f) else colors.primary.copy(alpha = 0.18f)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(glassShape)
            .background(glassBg)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(borderTop, borderBottom)),
                shape = glassShape,
            )
            .padding(16.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(colors.primaryTint)
                .border(1.dp, colors.primary.copy(alpha = 0.28f), RoundedCornerShape(13.dp)),
        ) {
            Icon(
                imageVector = NavBeamIcons.Motor,
                contentDescription = "Add Display Profile",
                tint = colors.primary,
                modifier = Modifier.size(22.dp),
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Add Your Display Profile",
                color = colors.textHi,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = GeistFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Import a config below to pair your motorcycle dash",
                color = colors.textMid,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                fontFamily = GeistFamily,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
fun ActiveProfileHeroCard(profile: DashProfile) {
    val colors = NavBeamTheme.colors
    val shapeLabel = when (profile.display.shape) {
        DisplayShape.CIRCLE -> "Circle"
        DisplayShape.RECTANGLE -> "Rectangle"
        null -> "Default"
    }
    val authLabel = when (profile.protocol.authType) {
        "RSA_AES_256" -> "RSA + AES-256"
        "NONE" -> "Open (None)"
        else -> profile.protocol.authType
    }

    NavBeamCard(glow = true, modifier = Modifier.fillMaxWidth(), padding = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.primaryTint),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.Dash,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name,
                        color = colors.textHi,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(profile.id)
                            if (profile.firmwareVersion.isNotBlank()) {
                                append(" · FW ${profile.firmwareVersion}")
                            }
                        },
                        color = colors.textLo,
                        fontSize = 11.5.sp,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                NavBeamChip(label = "ACTIVE", tone = ChipTone.Primary, dot = true)
            }

            if (profile.description.isNotBlank()) {
                Text(
                    text = profile.description,
                    color = colors.textMid,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SpecTile(
                    label = "DISPLAY",
                    value = "${profile.display.width}×${profile.display.height}",
                    sub = "$shapeLabel · ${profile.display.activeBitrateBps / 1000} kbps",
                    modifier = Modifier.weight(1f),
                )
                SpecTile(
                    label = "NETWORK",
                    value = profile.network.gatewayIp,
                    sub = "SSID ${profile.network.defaultSsidPrefix}*",
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SpecTile(
                    label = "PROTOCOL",
                    value = authLabel,
                    sub = "Magic ${profile.protocol.magic} · v${profile.version}",
                    modifier = Modifier.weight(1f),
                )
                SpecTile(
                    label = "FIRMWARE",
                    value = if (profile.firmwareVersion.isNotBlank()) "v${profile.firmwareVersion}" else "Unspecified",
                    sub = "Schema v${profile.version}",
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = "UDP TX :${profile.network.controlTxPort}  ·  RX :${profile.network.controlRxPort}  ·  RTP :${profile.network.videoRtpPort}",
                color = colors.textLo,
                fontSize = 11.sp,
                fontFamily = GeistMonoFamily,
            )
        }
    }
}

@Composable
fun SavedProfilesSection(
    availableProfiles: List<DashProfileSummary>,
    activeProfileId: String,
    onSelectProfile: (String) -> Unit,
    onDeleteProfile: (String) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        NavBeamEyebrow(
            text = "Saved Profiles (${availableProfiles.size})",
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )

        NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 6.dp) {
            Column {
                availableProfiles.forEachIndexed { index, summary ->
                    val isSelected = summary.id == activeProfileId
                    val shapeShort = when (summary.shape) {
                        DisplayShape.CIRCLE -> "Circle"
                        DisplayShape.RECTANGLE -> "Rect"
                        null -> ""
                    }
                    val specsLine = buildList {
                        if (summary.width > 0 && summary.height > 0) {
                            add(
                                if (shapeShort.isNotEmpty()) "${summary.width}×${summary.height} $shapeShort"
                                else "${summary.width}×${summary.height}"
                            )
                        }
                        if (summary.gatewayIp.isNotBlank()) add(summary.gatewayIp)
                        if (summary.authType.isNotBlank()) add(summary.authType)
                    }.joinToString(" · ")

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) colors.primaryTint else Color.Transparent)
                            .clickable { onSelectProfile(summary.id) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) colors.primary else Color.Transparent)
                                .border(
                                    width = 1.5.dp,
                                    color = if (isSelected) colors.primary else colors.line3,
                                    shape = CircleShape,
                                ),
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = NavBeamIcons.Check,
                                    contentDescription = "Active",
                                    tint = colors.onPrimary,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = summary.name,
                                    color = if (isSelected) colors.primary else colors.textHi,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (summary.firmwareVersion.isNotBlank()) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "v${summary.firmwareVersion}",
                                        color = colors.textMid,
                                        fontSize = 10.5.sp,
                                        fontFamily = GeistMonoFamily,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(colors.surf2)
                                            .border(1.dp, colors.line, RoundedCornerShape(5.dp))
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            if (specsLine.isNotBlank()) {
                                Text(
                                    text = specsLine,
                                    color = colors.textMid,
                                    fontSize = 11.5.sp,
                                    fontFamily = GeistMonoFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 3.dp),
                                )
                            }
                            if (summary.description.isNotBlank()) {
                                Text(
                                    text = summary.description,
                                    color = colors.textLo,
                                    fontSize = 11.5.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }

                        Spacer(Modifier.width(8.dp))

                        IconButton(
                            onClick = { onDeleteProfile(summary.id) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = NavBeamIcons.Trash,
                                contentDescription = "Delete profile",
                                tint = colors.alert,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }

                    if (index < availableProfiles.size - 1) {
                        NavBeamDivider(Modifier.padding(horizontal = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun SpecTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surf2)
            .border(1.dp, colors.line, RoundedCornerShape(12.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp),
    ) {
        Text(
            text = label,
            color = colors.textLo,
            fontSize = 10.sp,
            fontFamily = GeistMonoFamily,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
        )
        Text(
            text = value,
            color = colors.textHi,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistMonoFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
        Text(
            text = sub,
            color = colors.textMid,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}
