package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme

enum class BtnVariant { Primary, Secondary, Ghost, Danger }
enum class BtnSize { Lg, Md, Sm }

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
    val (bgColor, fgColor, borderColor, hasShadow) = when (variant) {
        BtnVariant.Primary   -> listOf(colors.primary, colors.onPrimary, Color.Transparent, true)
        BtnVariant.Secondary -> listOf(colors.surf2, colors.textHi, colors.line2, false)
        BtnVariant.Ghost     -> listOf(Color.Transparent, colors.textMid, colors.line2, false)
        BtnVariant.Danger    -> listOf(Color.Transparent, colors.alert, colors.alert.copy(alpha = 0.4f), false)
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
            .clip(shape)
            .then(if (hasShadow == true && enabled) Modifier.shadow(8.dp, shape, ambientColor = colors.primaryGlow, spotColor = colors.primaryGlow) else Modifier)
            .background((bgColor as Color).let { if (enabled) it else it.copy(alpha = 0.4f) })
            .then(
                if (borderColor != Color.Transparent) Modifier.border(1.dp, borderColor as Color, shape)
                else Modifier
            )
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fgColor as Color, modifier = Modifier.size(iconSize))
            Spacer(Modifier.width(9.dp))
        }
        Text(
            text = label,
            color = (fgColor as Color).let { if (enabled) it else it.copy(alpha = 0.5f) },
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
    val bg = if (active) colors.primaryTint else colors.surf2
    val bd = if (active) colors.primaryTint2 else colors.line2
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
