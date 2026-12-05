package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ThemeMode

@Composable
fun NavBeamCard(
    modifier: Modifier = Modifier,
    glow: Boolean = false,
    padding: Dp = 18.dp,
    containerColor: Color = NavBeamTheme.colors.surf1,
    borderColor: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = NavBeamTheme.colors
    val shape = NavBeamTheme.shapes.card
    val resolvedBorderColor = when {
        borderColor != null -> borderColor
        glow -> colors.primaryTint2
        else -> colors.line
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .border(1.dp, resolvedBorderColor, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun NavBeamSection(
    title: String,
    modifier: Modifier = Modifier,
    contentPadding: Dp = 6.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = NavBeamTheme.colors
    NavBeamCard(modifier = modifier.fillMaxWidth(), padding = 0.dp) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surf2)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            NavBeamEyebrow(title)
        }
        NavBeamDivider()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content,
        )
    }
}

@Composable
fun NavBeamDivider(modifier: Modifier = Modifier) {
    val colors = NavBeamTheme.colors
    Box(modifier.fillMaxWidth().height(1.dp).background(colors.line))
}

@Composable
fun NavBeamEyebrow(text: String, modifier: Modifier = Modifier) {
    val colors = NavBeamTheme.colors
    Text(
        text = text,
        color = colors.textLo,
        style = NavBeamTheme.typography.eyebrow,
        modifier = modifier,
    )
}

@Preview(showBackground = true)
@Composable
private fun NavBeamComponentsLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Column(
            modifier = Modifier.background(NavBeamTheme.colors.bg1).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NavBeamSection("Preview Section") {
                NavBeamRow(
                    title = "Connected Dash",
                    sub = "240×240 Circular TFT",
                    icon = NavBeamIcons.Dash,
                    iconTone = IconTone.Primary,
                    trailingContent = { NavBeamToggle(on = true, onChange = {}) },
                )
            }
            NavBeamSegmentedControl(
                options = listOf("Light", "Dark", "System"),
                selected = "Light",
                onSelect = {},
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NavBeamChip("LIVE", tone = ChipTone.Primary, dot = true)
                NavBeamChip("Ready", tone = ChipTone.Success, dot = true)
            }
            NavBeamButton("Continue", onClick = {}, modifier = Modifier.fillMaxWidth())
        }
    }
}
