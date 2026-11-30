package io.github.saltmango.navbeam.ui.components

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ThemeMode

/**
 * Stateless modal prompting the rider to disable battery optimization for reliable
 * screen-off dash streaming, with a persistent "Never show" opt-out.
 */
@Composable
fun BatteryOptimizationDialog(
    onTurnOff: () -> Unit,
    onLater: () -> Unit,
    onNeverShow: () -> Unit,
) {
    Dialog(
        onDismissRequest = onLater,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ApplyBatteryDialogWindowBlur()
        BatteryOptimizationDialogCard(
            onTurnOff = onTurnOff,
            onLater = onLater,
            onNeverShow = onNeverShow,
        )
    }
}

@Composable
private fun ApplyBatteryDialogWindowBlur(
    blurRadius: Dp = 22.dp,
    dimAmount: Float = 0.45f,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val radiusPx = with(density) { blurRadius.roundToPx() }
    DisposableEffect(view, radiusPx, dimAmount) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null) {
            window.setDimAmount(dimAmount)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = radiusPx
                }
            }
        }
        onDispose {}
    }
}

@Composable
private fun BatteryOptimizationDialogCard(
    onTurnOff: () -> Unit,
    onLater: () -> Unit,
    onNeverShow: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val dialogShape = RoundedCornerShape(26.dp)
    val cardBg = if (colors.isDark) Color(0xEB11202E) else Color(0xF5FFFFFF)
    val borderBrush = Brush.verticalGradient(
        if (colors.isDark) {
            listOf(colors.success.copy(alpha = 0.34f), colors.line.copy(alpha = 0.85f))
        } else {
            listOf(Color.White, colors.line2)
        },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 24.dp)
            .widthIn(max = 420.dp)
            .shadow(
                elevation = 24.dp,
                shape = dialogShape,
                ambientColor = colors.shadow,
                spotColor = colors.shadow,
            )
            .clip(dialogShape)
            .background(cardBg)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        colors.success.copy(alpha = if (colors.isDark) 0.12f else 0.06f),
                        Color.Transparent,
                    ),
                    radius = 520f,
                ),
            )
            .border(1.dp, borderBrush, dialogShape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 16.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(colors.successTint)
                    .border(1.dp, colors.success.copy(alpha = 0.28f), RoundedCornerShape(13.dp)),
            ) {
                Icon(
                    imageVector = NavBeamIcons.Zap,
                    contentDescription = null,
                    tint = colors.success,
                    modifier = Modifier.size(21.dp),
                )
            }

            Spacer(Modifier.width(12.dp))

            Text(
                text = "Allow background running",
                color = colors.textHi,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = GeistFamily,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            Spacer(Modifier.width(8.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.surf2)
                    .border(1.dp, colors.line, CircleShape)
                    .clickable(onClick = onLater),
            ) {
                Icon(
                    imageVector = NavBeamIcons.X,
                    contentDescription = "Close",
                    tint = colors.textMid,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        NavBeamDivider()

        Text(
            text = "Disable battery optimization so NavBeam can run in the background without getting closed automatically.",
            color = colors.textMid,
            fontSize = 14.sp,
            lineHeight = 21.sp,
            fontFamily = GeistFamily,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 20.dp),
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
        ) {
            NavBeamButton(
                label = "Disable Battery Optimization",
                icon = NavBeamIcons.Zap,
                variant = BtnVariant.Success,
                size = BtnSize.Md,
                onClick = onTurnOff,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(6.dp))

            NavBeamButton(
                label = "Not now",
                variant = BtnVariant.Ghost,
                size = BtnSize.Sm,
                onClick = onLater,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        onClick = onNeverShow,
                    ),
            ) {
                Icon(
                    imageVector = Icons.Outlined.VisibilityOff,
                    contentDescription = null,
                    tint = colors.textLo,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Never show again",
                    color = colors.textLo,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = GeistFamily,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BatteryOptimizationDialogDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(8.dp),
        ) {
            BatteryOptimizationDialogCard(
                onTurnOff = {},
                onLater = {},
                onNeverShow = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BatteryOptimizationDialogLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(8.dp),
        ) {
            BatteryOptimizationDialogCard(
                onTurnOff = {},
                onLater = {},
                onNeverShow = {},
            )
        }
    }
}
