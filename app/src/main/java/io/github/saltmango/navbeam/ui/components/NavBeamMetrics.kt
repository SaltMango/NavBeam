package io.github.saltmango.navbeam.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme

enum class ChipTone { Primary, Success, Warn, Alert, Off, Neutral }

@Composable
fun NavBeamChip(
    label: String,
    tone: ChipTone = ChipTone.Neutral,
    dot: Boolean = false,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val shape = NavBeamTheme.shapes.chip
    val (bg, fg, bd) = when (tone) {
        ChipTone.Primary -> Triple(colors.primaryTint, colors.primary, colors.primaryTint2)
        ChipTone.Success -> Triple(colors.successTint, colors.success, colors.success.copy(alpha = 0.35f))
        ChipTone.Warn    -> Triple(colors.warnTint, colors.warn, colors.warn.copy(alpha = 0.3f))
        ChipTone.Alert   -> Triple(colors.alertTint, colors.alert, colors.alert.copy(alpha = 0.32f))
        ChipTone.Off     -> Triple(colors.surf1, colors.textLo, colors.line)
        ChipTone.Neutral -> Triple(colors.surf2, colors.textMid, colors.line2)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = modifier
            .height(30.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, bd, shape)
            .padding(horizontal = 12.dp),
    ) {
        if (dot) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(fg))
        }
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        }
        Text(
            text = label,
            color = fg,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistFamily,
            maxLines = 1,
        )
    }
}

@Composable
fun NavBeamBadge(
    label: String,
    tone: ChipTone = ChipTone.Primary,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val (bg, fg) = when (tone) {
        ChipTone.Primary -> colors.primaryTint to colors.primary
        ChipTone.Success -> colors.successTint to colors.success
        ChipTone.Warn    -> colors.warnTint to colors.warn
        ChipTone.Alert   -> colors.alertTint to colors.alert
        ChipTone.Off     -> colors.surf2 to colors.textLo
        ChipTone.Neutral -> colors.surf2 to colors.textMid
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            color = fg,
            style = NavBeamTheme.typography.badge,
            fontSize = 9.sp,
            letterSpacing = 0.5.sp,
        )
    }
}

@Composable
fun NavBeamProgressBar(
    progress: Float? = null,
    modifier: Modifier = Modifier,
    color: Color = NavBeamTheme.colors.primary,
    height: Dp = 4.dp,
) {
    val colors = NavBeamTheme.colors
    val corner = height / 2
    if (progress != null) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(height)
                .clip(RoundedCornerShape(corner))
                .background(colors.line),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction = progress.coerceIn(0f, 1f))
                    .clip(RoundedCornerShape(corner))
                    .background(color),
            )
        }
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "indeterminate-progress")
        val progressShift by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "progress-shift",
        )
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .height(height)
                .clip(RoundedCornerShape(corner))
                .background(colors.line),
        ) {
            val width = maxWidth
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(width * 0.38f)
                    .offset(x = width * 0.62f * progressShift)
                    .clip(RoundedCornerShape(corner))
                    .background(color),
            )
        }
    }
}

@Composable
fun NavBeamStat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    valueColor: Color = NavBeamTheme.colors.textHi,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    compact: Boolean = false,
) {
    val colors = NavBeamTheme.colors
    Column(
        horizontalAlignment = horizontalAlignment,
        modifier = modifier,
    ) {
        Text(
            text = value,
            color = valueColor,
            fontSize = if (compact) 14.sp else 20.sp,
            fontWeight = if (compact) FontWeight.SemiBold else FontWeight.Bold,
            fontFamily = GeistMonoFamily,
        )
        Text(
            text = label,
            color = colors.textLo,
            fontSize = if (compact) 11.sp else 11.5.sp,
            fontFamily = GeistFamily,
        )
    }
}

@Composable
fun NavBeamMetricCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    valueColor: Color = NavBeamTheme.colors.textHi,
    emphasize: Boolean = false,
) {
    val colors = NavBeamTheme.colors
    Column(
        modifier = modifier
            .clip(NavBeamTheme.shapes.tile)
            .background(colors.surf1)
            .border(1.dp, colors.line, NavBeamTheme.shapes.tile)
            .padding(13.dp),
    ) {
        Text(
            text = value,
            color = valueColor,
            fontSize = if (emphasize) 18.sp else 16.sp,
            fontWeight = if (emphasize) FontWeight.Bold else FontWeight.SemiBold,
            fontFamily = GeistMonoFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        NavBeamEyebrow(label, Modifier.padding(top = 4.dp))
    }
}

@Composable
fun NavBeamQuickTile(
    icon: ImageVector,
    label: String,
    value: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    NavBeamCard(
        modifier = modifier,
        padding = 14.dp,
        onClick = onClick,
    ) {
        Column {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) colors.primaryTint else colors.surf2),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (active) colors.primary else colors.textLo,
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = label,
                color = colors.textLo,
                fontSize = 11.sp,
                fontFamily = GeistFamily,
                letterSpacing = 0.2.sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                color = colors.textHi,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun NavBeamEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    padding: Dp = 24.dp,
) {
    val colors = NavBeamTheme.colors
    NavBeamCard(modifier = modifier.fillMaxWidth(), padding = padding) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(colors.surf2),
            ) {
                Icon(icon, contentDescription = null, tint = colors.textLo, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                color = colors.textHi,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistFamily,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = colors.textLo,
                style = NavBeamTheme.typography.bodySecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}
