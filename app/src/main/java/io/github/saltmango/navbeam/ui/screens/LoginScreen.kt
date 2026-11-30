package io.github.saltmango.navbeam.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.R
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.*
import io.github.saltmango.navbeam.viewmodel.ThemeMode

@Composable
fun LoginScreen(
    onContinue: () -> Unit,
    themeMode: ThemeMode = ThemeMode.System,
    onThemeModeChange: (ThemeMode) -> Unit = {},
) {
    val colors = NavBeamTheme.colors

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colorStops = arrayOf(0f to colors.heroTop, 0.65f to colors.heroBottom),
                    center = Offset(0.5f, 0f),
                    radius = Float.MAX_VALUE,
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.75f))

            // Brand & Hero
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_navbeam_brand),
                    contentDescription = "NavBeam Brand Icon",
                    modifier = Modifier.size(124.dp),
                )

                Spacer(Modifier.height(22.dp))

                Text(
                    text = "NavBeam",
                    color = colors.textHi,
                    style = NavBeamTheme.typography.brand,
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Keep your screen off and your phone in your pocket.",
                    color = colors.textMid,
                    fontSize = 13.5.sp,
                    fontFamily = GeistFamily,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.weight(0.85f))

            // Compact Theme Selector centered slightly above midpoint between top text and bottom button
            CompactThemeSelector(
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
            )

            Spacer(Modifier.weight(1.15f))

            // Rider Onboarding CTA
            RiderGetStartedButton(
                onClick = onContinue,
                modifier = Modifier.padding(bottom = 28.dp),
            )
        }
    }
}

@Composable
private fun CompactThemeSelector(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val options = listOf(
        ThemeMode.Light to "Light",
        ThemeMode.Dark to "Dark",
        ThemeMode.System to "System",
    )
    Row(
        modifier = modifier
            .width(210.dp)
            .clip(CircleShape)
            .background(colors.surf1)
            .border(1.dp, colors.line, CircleShape)
            .padding(2.5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (mode, label) ->
            val active = mode == themeMode
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(28.dp)
                    .clip(CircleShape)
                    .background(
                        if (active) {
                            if (colors.isDark) colors.primaryTint2 else colors.primaryTint
                        } else {
                            Color.Transparent
                        },
                    )
                    .then(
                        if (active) {
                            Modifier.border(
                                width = 1.dp,
                                color = colors.primary.copy(alpha = if (colors.isDark) 0.4f else 0.25f),
                                shape = CircleShape,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onThemeModeChange(mode) },
            ) {
                Text(
                    text = label,
                    color = if (active) {
                        if (colors.isDark) colors.textHi else colors.primary
                    } else {
                        colors.textLo
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Primary oval pill CTA for the welcome screen.
 */
@Composable
fun RiderGetStartedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.975f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "rider-button-scale",
    )

    val shape = CircleShape
    val surfaceGradient = if (colors.isDark) {
        listOf(colors.primary, colors.primaryDeep)
    } else {
        listOf(colors.primaryBright, colors.primary)
    }
    val rimHighlight = if (colors.isDark) {
        Color.White.copy(alpha = 0.40f)
    } else {
        Color.White.copy(alpha = 0.22f)
    }

    Box(
        modifier = modifier
            .widthIn(max = 300.dp)
            .fillMaxWidth()
            .height(54.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = if (isPressed) 4.dp else 10.dp,
                shape = shape,
                ambientColor = colors.primaryGlow,
                spotColor = colors.primaryGlow,
            )
            .clip(shape)
            .background(Brush.verticalGradient(surfaceGradient))
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(rimHighlight, Color.Transparent),
                ),
                shape = shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "Get Started",
                color = colors.onPrimary,
                fontFamily = GeistFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                letterSpacing = 0.2.sp,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = NavBeamIcons.ArrowForward,
                contentDescription = null,
                tint = colors.onPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun LoginScreenDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        LoginScreen(onContinue = {}, themeMode = ThemeMode.Dark)
    }
}

@Preview(showBackground = true)
@Composable
fun LoginScreenLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        LoginScreen(onContinue = {}, themeMode = ThemeMode.Light)
    }
}
