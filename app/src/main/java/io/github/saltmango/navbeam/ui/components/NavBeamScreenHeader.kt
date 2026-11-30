package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.R
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavBeamScreenHeader(
    modifier: Modifier = Modifier,
    title: String? = null,
    eyebrow: String? = null,
    wordmark: Boolean = false,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = NavBeamTheme.colors
    val hasTwoLines = !wordmark && (eyebrow != null && title != null)
    val barHeight = if (hasTwoLines) 76.dp else TopAppBarDefaults.TopAppBarExpandedHeight

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.bg1),
    ) {
        TopAppBar(
            expandedHeight = barHeight,
            windowInsets = TopAppBarDefaults.windowInsets,
            title = {
                if (wordmark) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_navbeam_brand),
                            contentDescription = "NavBeam Logo",
                            tint = Color.Unspecified,
                            modifier = Modifier.size(26.dp),
                        )
                        Text(
                            text = "NavBeam",
                            color = colors.textHi,
                            fontFamily = GeistMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            letterSpacing = 0.14.sp,
                            maxLines = 1,
                        )
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(vertical = if (hasTwoLines) 8.dp else 0.dp),
                    ) {
                        if (eyebrow != null) {
                            Text(
                                text = eyebrow.uppercase(),
                                color = if (colors.isDark) colors.primary else colors.textLo,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = GeistMonoFamily,
                                letterSpacing = 1.0.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (title != null) {
                            Text(
                                text = title,
                                color = colors.textHi,
                                fontFamily = GeistFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 22.sp,
                                lineHeight = 28.sp,
                                letterSpacing = (-0.25).sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            navigationIcon = {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textHi,
                        )
                    }
                }
            },
            actions = {
                if (trailing != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(end = 4.dp),
                        content = trailing,
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = colors.surf1,
                scrolledContainerColor = colors.surf1,
                titleContentColor = colors.textHi,
                navigationIconContentColor = colors.textHi,
                actionIconContentColor = colors.textMid,
            ),
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = colors.line.copy(alpha = 0.75f),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun NavBeamHeaderLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.bg1),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NavBeamScreenHeader(
                eyebrow = "Setup",
                title = "Hardware Profile",
                trailing = {
                    IconButton(onClick = {}) {
                        Icon(NavBeamIcons.Share, contentDescription = null, tint = NavBeamTheme.colors.textMid)
                    }
                },
            )
            NavBeamScreenHeader(
                eyebrow = "Telemetry",
                title = "Ride History",
                onBack = {},
            )
            NavBeamScreenHeader(wordmark = true)
            NavBeamScreenHeader(
                title = "Dash View",
                trailing = {
                    NavBeamChip("LIVE", ChipTone.Primary, dot = true)
                    IconButton(onClick = {}) {
                        Icon(NavBeamIcons.Gear, contentDescription = null, tint = NavBeamTheme.colors.textMid)
                    }
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun NavBeamHeaderDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.bg1),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NavBeamScreenHeader(
                eyebrow = "Setup",
                title = "Hardware Profile",
                trailing = {
                    IconButton(onClick = {}) {
                        Icon(NavBeamIcons.Share, contentDescription = null, tint = NavBeamTheme.colors.textMid)
                    }
                },
            )
            NavBeamScreenHeader(
                eyebrow = "Telemetry",
                title = "Ride History",
                onBack = {},
            )
            NavBeamScreenHeader(wordmark = true)
        }
    }
}
