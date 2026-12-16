package io.github.saltmango.navbeam.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ThemeMode

enum class BtnVariant { Primary, Secondary, Ghost, Danger, Success }
enum class BtnSize { Lg, Md, Sm }

private data class ButtonStyle(
    val bgBrush: Brush,
    val borderBrush: Brush?,
    val fgColor: Color,
    val iconColor: Color,
    val hasShadow: Boolean,
)

@Composable
fun NavBeamButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    variant: BtnVariant = BtnVariant.Primary,
    size: BtnSize = BtnSize.Md,
    enabled: Boolean = true,
) {
    val colors = NavBeamTheme.colors
    val shape = NavBeamTheme.shapes.button
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.98f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "navbeam-button-scale",
    )

    val style = when (variant) {
        BtnVariant.Primary -> ButtonStyle(
            bgBrush = Brush.verticalGradient(
                if (colors.isDark) listOf(colors.primary, colors.primaryDeep)
                else listOf(colors.primaryBright, colors.primary),
            ),
            borderBrush = Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (colors.isDark) 0.35f else 0.22f),
                    Color.Transparent,
                ),
            ),
            fgColor = colors.onPrimary,
            iconColor = colors.onPrimary,
            hasShadow = true,
        )
        BtnVariant.Secondary -> ButtonStyle(
            bgBrush = Brush.verticalGradient(
                if (colors.isDark) {
                    listOf(
                        colors.primaryTint2,
                        colors.primaryTint,
                    )
                } else {
                    listOf(
                        Color(0xFFF6FAFE),
                        colors.primaryContainer.copy(alpha = 0.72f),
                    )
                },
            ),
            borderBrush = Brush.verticalGradient(
                if (colors.isDark) {
                    listOf(
                        colors.primary.copy(alpha = 0.45f),
                        colors.primary.copy(alpha = 0.16f),
                    )
                } else {
                    listOf(
                        Color.White,
                        colors.primary.copy(alpha = 0.26f),
                    )
                },
            ),
            fgColor = if (colors.isDark) colors.textHi else colors.primary,
            iconColor = if (colors.isDark) colors.primaryBright else colors.primary,
            hasShadow = false,
        )
        BtnVariant.Ghost -> ButtonStyle(
            bgBrush = Brush.verticalGradient(
                listOf(
                    colors.surf1.copy(alpha = if (colors.isDark) 0.38f else 0.55f),
                    colors.surf1.copy(alpha = if (colors.isDark) 0.22f else 0.35f),
                ),
            ),
            borderBrush = Brush.verticalGradient(
                listOf(
                    colors.line2.copy(alpha = 0.75f),
                    colors.line.copy(alpha = 0.75f),
                ),
            ),
            fgColor = colors.textMid,
            iconColor = colors.textMid,
            hasShadow = false,
        )
        BtnVariant.Danger -> ButtonStyle(
            bgBrush = Brush.verticalGradient(
                listOf(
                    colors.alertTint.copy(alpha = 0.75f),
                    colors.alertTint.copy(alpha = 0.40f),
                ),
            ),
            borderBrush = Brush.verticalGradient(
                listOf(
                    colors.alert.copy(alpha = 0.48f),
                    colors.alert.copy(alpha = 0.22f),
                ),
            ),
            fgColor = colors.alert,
            iconColor = colors.alert,
            hasShadow = false,
        )
        BtnVariant.Success -> ButtonStyle(
            bgBrush = Brush.verticalGradient(
                if (colors.isDark) listOf(Color(0xFF34D399), Color(0xFF10B981))
                else listOf(Color(0xFFDCFCE7), Color(0xFFBBF7D0)),
            ),
            borderBrush = Brush.verticalGradient(
                if (colors.isDark) {
                    listOf(Color.White.copy(alpha = 0.40f), Color.Transparent)
                } else {
                    listOf(Color(0xFF4ADE80).copy(alpha = 0.70f), Color(0xFF16A34A).copy(alpha = 0.35f))
                },
            ),
            fgColor = if (colors.isDark) Color(0xFF042216) else Color(0xFF0B4F28),
            iconColor = if (colors.isDark) Color(0xFF042216) else Color(0xFF0F6B35),
            hasShadow = colors.isDark,
        )
    }

    val height = when (size) {
        BtnSize.Lg -> 58.dp
        BtnSize.Md -> 50.dp
        BtnSize.Sm -> 40.dp
    }
    val fontSize = when (size) {
        BtnSize.Lg -> 16.sp
        BtnSize.Md -> 15.sp
        BtnSize.Sm -> 13.5.sp
    }
    val iconSize = if (size == BtnSize.Sm) 17.dp else 20.dp

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (enabled) 1f else 0.45f)
            .then(
                if (style.hasShadow && enabled) {
                    Modifier.shadow(
                        8.dp,
                        shape,
                        ambientColor = colors.primaryGlow,
                        spotColor = colors.primaryGlow,
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(style.bgBrush)
            .then(
                if (style.borderBrush != null) Modifier.border(1.dp, style.borderBrush, shape)
                else Modifier,
            )
            .then(
                if (enabled) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 20.dp),
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = style.iconColor,
                modifier = Modifier.size(iconSize),
            )
            Spacer(Modifier.width(9.dp))
        }
        Text(
            text = label,
            color = style.fgColor,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun NavBeamIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    tint: Color? = null,
    contentDescription: String? = null,
) {
    val colors = NavBeamTheme.colors
    val shape = NavBeamTheme.shapes.iconButton
    val bg = if (active) colors.primaryTint else colors.surf1
    val bd = if (active) colors.primaryTint2 else colors.line
    val iconTint = tint ?: if (active) colors.primary else colors.textMid

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bg)
            .border(1.dp, bd, shape)
            .clickable(onClick = onClick),
    ) {
        Icon(icon, contentDescription = contentDescription, tint = iconTint, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun MapTravelModeToggle(
    selected: RouteTravelMode,
    onSelect: (RouteTravelMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val shape = NavBeamTheme.shapes.iconButton
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .width(44.dp)
            .shadow(
                elevation = 4.dp,
                shape = shape,
                ambientColor = colors.shadow,
                spotColor = colors.shadow,
            )
            .clip(shape)
            .background(colors.surf1)
            .border(1.dp, colors.line, shape),
    ) {
        RouteTravelMode.entries.forEachIndexed { index, mode ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.line),
                )
            }
            val active = selected == mode
            val icon = when (mode) {
                RouteTravelMode.TWO_WHEELER -> NavBeamIcons.Motor
                RouteTravelMode.CAR -> NavBeamIcons.Car
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .background(if (active) colors.primaryTint else colors.surf1)
                    .semantics { this.selected = active }
                    .clickable(
                        role = Role.RadioButton,
                        onClickLabel = mode.label,
                    ) { onSelect(mode) },
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = mode.label,
                    tint = if (active) colors.primary else colors.textMid,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
fun NavBeamToggle(
    on: Boolean,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    val colors = NavBeamTheme.colors
    val track = if (on) colors.primary else colors.surf3
    val bd    = if (on) colors.primary else colors.line3
    val knob  = if (on) colors.onPrimary else colors.textMid
    val knobOffset = if (on) 22.dp else 2.5.dp

    Box(
        modifier = modifier
            .width(50.dp)
            .height(30.dp)
            .clip(CircleShape)
            .background(track)
            .border(1.dp, bd, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onChange(!on) },
    ) {
        Box(
            Modifier
                .padding(start = knobOffset, top = 2.5.dp)
                .size(23.dp)
                .clip(CircleShape)
                .background(knob),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun NavBeamButtonsLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.bg1)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NavBeamButton("Upload File", onClick = {}, icon = NavBeamIcons.UploadFile, variant = BtnVariant.Primary, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                NavBeamButton("Import URL", onClick = {}, icon = NavBeamIcons.Link, variant = BtnVariant.Secondary, modifier = Modifier.weight(1f))
                NavBeamButton("Paste JSON", onClick = {}, icon = NavBeamIcons.Paste, variant = BtnVariant.Secondary, modifier = Modifier.weight(1f))
            }
            NavBeamButton("GitHub Repo", onClick = {}, icon = NavBeamIcons.OpenInNew, variant = BtnVariant.Ghost, size = BtnSize.Sm, modifier = Modifier.fillMaxWidth())
            NavBeamButton("Delete Profile", onClick = {}, icon = NavBeamIcons.Trash, variant = BtnVariant.Danger, size = BtnSize.Sm, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun NavBeamButtonsDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.bg1)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NavBeamButton("Upload File", onClick = {}, icon = NavBeamIcons.UploadFile, variant = BtnVariant.Primary, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                NavBeamButton("Import URL", onClick = {}, icon = NavBeamIcons.Link, variant = BtnVariant.Secondary, modifier = Modifier.weight(1f))
                NavBeamButton("Paste JSON", onClick = {}, icon = NavBeamIcons.Paste, variant = BtnVariant.Secondary, modifier = Modifier.weight(1f))
            }
            NavBeamButton("GitHub Repo", onClick = {}, icon = NavBeamIcons.OpenInNew, variant = BtnVariant.Ghost, size = BtnSize.Sm, modifier = Modifier.fillMaxWidth())
            NavBeamButton("Delete Profile", onClick = {}, icon = NavBeamIcons.Trash, variant = BtnVariant.Danger, size = BtnSize.Sm, modifier = Modifier.fillMaxWidth())
        }
    }
}
