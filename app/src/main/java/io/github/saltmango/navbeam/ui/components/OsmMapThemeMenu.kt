package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ThemeMode

@Composable
fun OsmMapThemeButtonAndMenu(
    selectedTheme: OsmMapTheme,
    onSelectTheme: (OsmMapTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val density = LocalDensity.current
    var expanded by remember { mutableStateOf(false) }

    val gapPx = with(density) { 10.dp.roundToPx() }
    val marginPx = with(density) { 12.dp.roundToPx() }
    val positionProvider = remember(gapPx, marginPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
                val maxY = (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
                val x = (anchorBounds.left - gapPx - popupContentSize.width).coerceIn(marginPx, maxX)
                val y = (anchorBounds.bottom - popupContentSize.height).coerceIn(marginPx, maxY)
                return IntOffset(x, y)
            }
        }
    }

    Box(modifier = modifier) {
        NavBeamIconButton(
            icon = NavBeamIcons.Layers,
            onClick = { expanded = !expanded },
            active = expanded,
            contentDescription = "Map style",
            modifier = Modifier.shadow(
                elevation = 4.dp,
                shape = NavBeamTheme.shapes.iconButton,
                ambientColor = colors.shadow,
                spotColor = colors.shadow,
            ),
        )

        if (expanded) {
            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                OsmMapThemeDropdownCard(
                    selectedTheme = selectedTheme,
                    onSelectTheme = { theme ->
                        onSelectTheme(theme)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
internal fun OsmMapThemeDropdownCard(
    selectedTheme: OsmMapTheme,
    onSelectTheme: (OsmMapTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val cardShape = NavBeamTheme.shapes.card
    Column(
        modifier = modifier
            .width(244.dp)
            .shadow(
                elevation = 10.dp,
                shape = cardShape,
                ambientColor = colors.shadow,
                spotColor = colors.shadow,
            )
            .clip(cardShape)
            .background(colors.surf1)
            .border(1.dp, colors.line, cardShape)
            .padding(vertical = 6.dp),
    ) {
        Text(
            text = "MAP THEME",
            color = colors.textLo,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
            fontFamily = GeistFamily,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
        NavBeamDivider(Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 390.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            OsmMapTheme.entries.forEach { theme ->
                val isSelected = theme == selectedTheme
                val rowShape = RoundedCornerShape(10.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .clip(rowShape)
                        .background(if (isSelected) colors.primaryTint else Color.Transparent)
                        .then(
                            if (isSelected) {
                                Modifier.border(1.dp, colors.primaryTint2, rowShape)
                            } else {
                                Modifier
                            },
                        )
                        .semantics { this.selected = isSelected }
                        .clickable(role = Role.RadioButton) { onSelectTheme(theme) }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                ) {
                    OsmThemeSwatch(theme = theme)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = theme.displayName,
                            color = if (isSelected) colors.primary else colors.textHi,
                            fontSize = 13.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            fontFamily = GeistFamily,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = theme.subtitle,
                            color = if (isSelected) colors.textHi else colors.textMid,
                            fontSize = 11.sp,
                            fontFamily = GeistFamily,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isSelected) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = NavBeamIcons.Check,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OsmThemeSwatch(
    theme: OsmMapTheme,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val land = Color(theme.landColorArgb)
    val water = Color(theme.waterColorArgb)
    val road = Color(theme.roadColorArgb)
    Canvas(
        modifier = modifier
            .size(28.dp)
            .clip(shape)
            .border(1.dp, colors.line2, shape),
    ) {
        drawRect(color = land)
        if (theme.hasWater) {
            val waterPath = Path().apply {
                moveTo(size.width * 0.42f, size.height)
                lineTo(size.width, size.height * 0.38f)
                lineTo(size.width, size.height)
                close()
            }
            drawPath(path = waterPath, color = water)
        } else {
            drawLine(
                color = water,
                start = Offset(0f, size.height * 0.28f),
                end = Offset(size.width, size.height * 0.72f),
                strokeWidth = size.minDimension * 0.14f,
            )
        }
        drawLine(
            color = road,
            start = Offset(0f, size.height * 0.62f),
            end = Offset(size.width, size.height * 0.24f),
            strokeWidth = size.minDimension * 0.16f,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun OsmMapThemeDropdownLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(16.dp),
        ) {
            OsmMapThemeDropdownCard(
                selectedTheme = OsmMapTheme.VOYAGER,
                onSelectTheme = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OsmMapThemeDropdownDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(16.dp),
        ) {
            OsmMapThemeDropdownCard(
                selectedTheme = OsmMapTheme.MIDNIGHT,
                onSelectTheme = {},
            )
        }
    }
}
