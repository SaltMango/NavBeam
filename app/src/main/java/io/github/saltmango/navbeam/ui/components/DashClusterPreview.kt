package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ConnStage
import io.github.saltmango.navbeam.viewmodel.GpsStatus
import io.github.saltmango.navbeam.viewmodel.ThemeMode
import kotlin.math.sqrt

// Physical cluster palette sampled from the round TFT housing & instrument overlay.
private val BezelGlossTop = Color(0xFF2B2F34)
private val BezelBlack = Color(0xFF040506)
private val BezelChromeRim = Color(0x55FFFFFF)
private val MaskBlack = Color(0xFF000000)

private val BannerGoldLight = Color(0xFF74642C)
private val BannerGoldMid = Color(0xFF645625)
private val BannerGoldDark = Color(0xFF52461E)
private val StatusGoldStart = Color(0xFF635526)
private val StatusGoldEnd = Color(0xFF1D190C)
private val PillGoldStroke = Color(0xFFC5AE5C)
private val PillGoldInner = Color(0x55C5AE5C)

private val ClusterWhite = Color(0xFFF5F7FA)
private val ClusterMuted = Color(0xFFB8C0C8)
private val ClusterPlaceholder = Color(0xFF7D858E)
private val ClusterGearGreen = Color(0xFF22D35B)
private val ClusterWarnDim = Color(0x66E0463A)
private val ClusterAbsDim = Color(0x77F0B429)
private val TurnCircleFill = Color(0xB8E6EBF0)
private val TurnCircleBorder = Color(0xCC23272D)
private val TurnArrowRed = Color(0xFFB91C1C)
private val TurnPinMuted = Color(0xFF4B5563)
private val TurnDistText = Color(0xFF14191F)

/**
 * Renders the dash preview inside a hardware-accurate round TFT cluster housing with its
 * lower instrument mask, matching the physical K1G display split:
 * - Upper ~57% of the circle: full-bleed map/video viewport (exact profile aspect ratio, e.g. 526x300).
 * - Lower ~43% of the circle: native cluster mask (gold maneuver/distance banner, status strip,
 *   left ODO/telltale zone, right gold-outlined gear/speed pill, and bottom fuel gauge strip).
 *
 * Passing [showRawFrame] = true displays the uncropped encoder frame with no instrument mask.
 */
@Composable
fun DashClusterPreview(
    displayShape: DisplayShape?,
    displayWidth: Int,
    displayHeight: Int,
    stage: ConnStage,
    gpsStatus: GpsStatus,
    thermal: String,
    mapZoom: Int,
    maneuver: String?,
    remainingKm: Double?,
    clockText: String,
    showRawFrame: Boolean,
    modifier: Modifier = Modifier,
    nextTurnDistanceM: Double? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isCircle = displayShape == DisplayShape.CIRCLE
    val safeW = if (displayWidth > 0) displayWidth else 526
    val safeH = if (displayHeight > 0) displayHeight else 300

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        if (isCircle && !showRawFrame) {
            val available = min(maxWidth, maxHeight)
            val outerSize = available.coerceIn(210.dp, 318.dp)
            K1gRoundClusterFrame(
                outerSize = outerSize,
                displayWidth = safeW,
                displayHeight = safeH,
                stage = stage,
                gpsStatus = gpsStatus,
                thermal = thermal,
                maneuver = maneuver,
                remainingKm = remainingKm,
                nextTurnDistanceM = nextTurnDistanceM,
                clockText = clockText,
                content = content,
            )
        } else {
            val ratio = (safeW.toFloat() / safeH.toFloat()).coerceIn(1.1f, 2.2f)
            val maxW = (maxWidth - 8.dp).coerceAtLeast(180.dp)
            val maxH = (maxHeight - 24.dp).coerceAtLeast(120.dp)
            val fittedW = if ((maxW / ratio) <= maxH) maxW else maxH * ratio
            RawOrRectClusterFrame(
                width = fittedW.coerceAtMost(360.dp),
                aspectRatio = ratio,
                displayWidth = safeW,
                displayHeight = safeH,
                mapZoom = mapZoom,
                stage = stage,
                isCircleProfile = isCircle,
                content = content,
            )
        }
    }
}

/** Compact toggle switching between the masked round TFT cluster view and raw encoder frame. */
@Composable
fun ClusterMaskToggle(
    showRawFrame: Boolean,
    onSelectRaw: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.surf1.copy(alpha = 0.92f))
            .border(1.dp, colors.line, CircleShape)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MaskToggleSegment(label = "Cluster Mask", selected = !showRawFrame) { onSelectRaw(false) }
        MaskToggleSegment(label = "Raw Frame", selected = showRawFrame) { onSelectRaw(true) }
    }
}

@Composable
private fun MaskToggleSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) colors.primaryTint2 else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (selected) colors.primary.copy(alpha = 0.55f) else Color.Transparent,
                shape = CircleShape,
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 11.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = if (selected) colors.textHi else colors.textLo,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontFamily = GeistMonoFamily,
        )
    }
}

/** Compact pill toggles for dash map overlays (Speed & Fuel persist to settings; Call previews locally). */
@Composable
fun DashOverlayTogglesRow(
    showSpeed: Boolean,
    onToggleSpeed: () -> Unit,
    showFuel: Boolean,
    onToggleFuel: () -> Unit,
    modifier: Modifier = Modifier,
    showCallPreview: Boolean? = null,
    onToggleCallPreview: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OverlayTogglePill(
            label = "Speed",
            checked = showSpeed,
            description = "GPS speed badge on dash map",
            onClick = onToggleSpeed,
        )
        OverlayTogglePill(
            label = "Fuel",
            checked = showFuel,
            description = "Fuel range badge on dash map",
            onClick = onToggleFuel,
        )
        if (showCallPreview != null && onToggleCallPreview != null) {
            OverlayTogglePill(
                label = "Call",
                checked = showCallPreview,
                description = "Preview incoming call banner",
                onClick = onToggleCallPreview,
            )
        }
    }
}

@Composable
private fun OverlayTogglePill(
    label: String,
    checked: Boolean,
    description: String,
    onClick: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .clip(CircleShape)
            .background(if (checked) colors.primaryTint2 else colors.surf1.copy(alpha = 0.92f))
            .border(
                width = 1.dp,
                color = if (checked) colors.primary.copy(alpha = 0.6f) else colors.line,
                shape = CircleShape,
            )
            .clickable(role = Role.Switch, onClick = onClick)
            .semantics {
                this.selected = checked
                this.contentDescription = "$description, ${if (checked) "on" else "off"}"
            }
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (checked) colors.primary else colors.line2),
        )
        Text(
            text = label,
            color = if (checked) colors.textHi else colors.textLo,
            fontSize = 11.sp,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
            fontFamily = GeistMonoFamily,
            maxLines = 1,
        )
    }
}

/**
 * Mirrors the HUD pills drawn by `MapRenderer` (Google/Tile) and `MapLibreDashRenderer` (OSM)
 * on top of the offline map preview so overlay placement can be inspected without streaming.
 */
@Composable
fun DashHudPreviewOverlay(
    isOsm: Boolean,
    isCircle: Boolean,
    gpsStatus: GpsStatus,
    modifier: Modifier = Modifier,
    maneuver: String? = null,
    etaPrimary: String? = null,
    etaSecondary: String? = null,
    speedText: String? = null,
    fuelRangeText: String? = null,
    lowFuel: Boolean = false,
    incomingCallCaller: String? = null,
    isDarkMap: Boolean = false,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val s = (maxHeight.value / 170f).coerceIn(0.68f, 1.25f)
        val topPad = (if (isCircle) 12f else 6f) * s
        val bottomPad = (if (isCircle) 4f else 6f) * s
        val pillGap = 3.dp * s

        // Top HUD stack
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(pillGap),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topPad.dp, start = 16.dp, end = 16.dp),
        ) {
            if (isOsm) {
                etaPrimary?.let { primary ->
                    val label = etaSecondary?.let { "$primary · $it" } ?: primary
                    DashHudPill(text = label, scale = s, fontSizeSp = 10f, bgColor = Color(0xFF161D26))
                }
                val gpsLabel = when (gpsStatus) {
                    GpsStatus.LOST -> "GPS lost"
                    GpsStatus.WEAK -> "GPS weak"
                    GpsStatus.GOOD -> "GPS OK"
                }
                DashHudPill(text = gpsLabel, scale = s, fontSizeSp = 9f, bgColor = Color(0xFF161D26))
            } else {
                maneuver?.takeIf { it.isNotBlank() }?.let { turn ->
                    DashHudPill(
                        text = turn,
                        scale = s,
                        fontSizeSp = 10.5f,
                        bgColor = Color(0xE60C0E12),
                        borderColor = Color(0x55FFFFFF),
                    )
                }
                if (gpsStatus == GpsStatus.LOST || gpsStatus == GpsStatus.WEAK) {
                    val lost = gpsStatus == GpsStatus.LOST
                    DashHudPill(
                        text = if (lost) "GPS lost" else "GPS weak",
                        scale = s,
                        fontSizeSp = 9.5f,
                        textColor = if (lost) Color(0xFFEA4335) else Color(0xFFFBBC05),
                        bgColor = Color(0xE60C0E12),
                        borderColor = Color(0x44FFFFFF),
                    )
                }
            }
        }

        // Bottom HUD stack (Google ETA stays bottom-center matching MapRenderer)
        if (!isOsm && etaPrimary != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomPad.dp, start = 8.dp, end = 8.dp)
                    .clip(CircleShape)
                    .background(Color(0xE60C0E12))
                    .border(1.dp, Color(0x44FFFFFF), CircleShape)
                    .padding(horizontal = (10f * s).dp, vertical = (3.5f * s).dp),
            ) {
                Text(
                    text = etaPrimary,
                    color = Color.White,
                    fontSize = (10.5f * s).sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GeistMonoFamily,
                    maxLines = 1,
                )
                etaSecondary?.let { sec ->
                    Text(
                        text = sec,
                        color = Color(0xFFD0D7DE),
                        fontSize = (8.5f * s).sp,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Bottom-right cluster: fuel range pill immediately left of the circular speed badge
        if (fuelRangeText != null || lowFuel || speedText != null) {
            val fuelLabel = when {
                fuelRangeText != null && lowFuel -> "LOW · $fuelRangeText"
                fuelRangeText != null -> fuelRangeText
                lowFuel -> "LOW"
                else -> null
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp * s),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = ((if (isCircle) 10f else 8f) * s).dp,
                        bottom = ((if (isCircle) 6f else 8f) * s).dp,
                    ),
            ) {
                fuelLabel?.let { label ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp * s),
                        modifier = Modifier
                            .clip(RoundedCornerShape((6f * s).dp))
                            .background(if (lowFuel) Color(0xDDD32F2F) else Color(0xCC111827))
                            .padding(horizontal = (7f * s).dp, vertical = (2.5f * s).dp),
                    ) {
                        FuelPumpIcon(
                            tint = Color.White,
                            modifier = Modifier.size((9.5f * s).dp),
                        )
                        Text(
                            text = label,
                            color = Color.White,
                            fontSize = (8.5f * s).sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistMonoFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                speedText?.let { speed ->
                    DashSpeedCircleBadge(
                        speedText = speed,
                        scale = s,
                        isDark = isDarkMap,
                    )
                }
            }
        }

        // Center automotive incoming-call banner matching live dash renderers
        incomingCallCaller?.let { caller ->
            DashIncomingCallCard(
                caller = caller,
                scale = s,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(
                        start = (12f * s).dp,
                        end = (12f * s).dp,
                        bottom = ((if (isCircle) 28f else 0f) * s).dp,
                    ),
            )
        }
    }
}

@Composable
private fun DashIncomingCallCard(
    caller: String,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val avatarSize = (30f * scale).dp
    val btnSize = (22f * scale).dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy((8f * scale).dp),
        modifier = modifier
            .shadow(elevation = 8.dp, shape = CircleShape)
            .clip(CircleShape)
            .background(Color(0xF00F172A))
            .border(1.dp, Color(0x4DFFFFFF), CircleShape)
            .padding(
                start = (7f * scale).dp,
                end = (8f * scale).dp,
                top = (6f * scale).dp,
                bottom = (6f * scale).dp,
            ),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(avatarSize + (4f * scale).dp)
                .clip(CircleShape)
                .background(Color(0x3322C55E)),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(avatarSize)
                    .clip(CircleShape)
                    .background(Color(0xFF16A34A)),
            ) {
                Icon(
                    imageVector = NavBeamIcons.Phone,
                    contentDescription = "Incoming call",
                    tint = Color.White,
                    modifier = Modifier.size((15f * scale).dp),
                )
            }
        }
        Column(
            modifier = Modifier.widthIn(min = (76f * scale).dp, max = (140f * scale).dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "INCOMING CALL",
                color = Color(0xFF94A3B8),
                fontSize = (7f * scale).sp,
                fontWeight = FontWeight.Bold,
                fontFamily = GeistMonoFamily,
                lineHeight = (8f * scale).sp,
                maxLines = 1,
            )
            Text(
                text = caller,
                color = Color.White,
                fontSize = (12.5f * scale).sp,
                fontWeight = FontWeight.Bold,
                fontFamily = GeistFamily,
                lineHeight = (14.5f * scale).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy((6f * scale).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(btnSize)
                        .clip(CircleShape)
                        .background(Color(0xFF16A34A)),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.ChevronUp,
                        contentDescription = "Press up to answer",
                        tint = Color.White,
                        modifier = Modifier.size((14f * scale).dp),
                    )
                }
                Text(
                    text = "UP",
                    color = Color(0xFF86EFAC),
                    fontSize = (6.5f * scale).sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GeistMonoFamily,
                    lineHeight = (7.5f * scale).sp,
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(btnSize)
                        .clip(CircleShape)
                        .background(Color(0xFFDC2626)),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.ChevronDown,
                        contentDescription = "Press down to decline",
                        tint = Color.White,
                        modifier = Modifier.size((14f * scale).dp),
                    )
                }
                Text(
                    text = "DN",
                    color = Color(0xFFFCA5A5),
                    fontSize = (6.5f * scale).sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GeistMonoFamily,
                    lineHeight = (7.5f * scale).sp,
                )
            }
        }
    }
}

@Composable
private fun DashSpeedCircleBadge(
    speedText: String,
    scale: Float,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val parts = speedText.trim().split(Regex("\\s+"), limit = 2)
    val value = parts.firstOrNull().orEmpty()
    val unit = parts.getOrNull(1)
    val diameter = (38f * scale).dp
    val bgColor = if (isDark) Color(0xEE18202B) else Color(0xF5FFFFFF)
    val borderColor = if (isDark) Color(0xCC94A3B8) else Color(0xCC1E293B)
    val valueColor = if (isDark) Color.White else Color(0xFF0F172A)
    val unitColor = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(diameter)
            .shadow(elevation = 4.dp, shape = CircleShape)
            .clip(CircleShape)
            .background(bgColor)
            .border(width = (1.5f * scale).dp.coerceAtLeast(1.dp), color = borderColor, shape = CircleShape),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = value,
                color = valueColor,
                fontSize = ((if (value.length >= 3) 10.5f else 13f) * scale).sp,
                fontWeight = FontWeight.Bold,
                fontFamily = GeistMonoFamily,
                lineHeight = ((if (value.length >= 3) 11f else 13.5f) * scale).sp,
                maxLines = 1,
            )
            if (!unit.isNullOrBlank()) {
                Text(
                    text = unit,
                    color = unitColor,
                    fontSize = (6.8f * scale).sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = GeistFamily,
                    lineHeight = (7.2f * scale).sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DashHudPill(
    text: String,
    scale: Float,
    fontSizeSp: Float,
    bgColor: Color,
    textColor: Color = Color.White,
    borderColor: Color? = null,
    rounded: Boolean = true,
) {
    val shape = if (rounded) CircleShape else RoundedCornerShape((6f * scale).dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(shape)
            .background(bgColor)
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .padding(horizontal = (8f * scale).dp, vertical = (2.5f * scale).dp),
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = (fontSizeSp * scale).sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistMonoFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun K1gRoundClusterFrame(
    outerSize: Dp,
    displayWidth: Int,
    displayHeight: Int,
    stage: ConnStage,
    gpsStatus: GpsStatus,
    thermal: String,
    maneuver: String?,
    remainingKm: Double?,
    nextTurnDistanceM: Double?,
    clockText: String,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = NavBeamTheme.colors
    val streaming = stage == ConnStage.STREAMING
    // Slim smooth glossy-black circular bezel matching the physical round TFT pod.
    val screenSize = outerSize * 0.895f
    // Upper map window height matches the profile aspect ratio (526x300 -> 0.570 of circle width).
    val mapFraction = (displayHeight.toFloat() / displayWidth.toFloat()).coerceIn(0.50f, 0.63f)
    val mapHeight = screenSize * mapFraction

    // Scale typography proportionally to cluster diameter so proportions hold on small and large phones.
    val scale = outerSize.value / 300f
    val bannerFontSize = (11.5f * scale).sp
    val statusFontSize = (9.5f * scale).sp
    val odoLabelSize = (8.5f * scale).sp
    val odoValueSize = (11.5f * scale).sp
    val gearSize = (20f * scale).sp
    val speedSize = (24f * scale).sp
    val unitSize = (9f * scale).sp

    val distText = remainingKm?.let { km ->
        if (km >= 100) "%.0f km".format(km) else "%.1f km".format(km)
    } ?: "—"

    val tempOrThermal = when (thermal) {
        "OK" -> "OK"
        else -> thermal
    }

    val linkBars = when (stage) {
        ConnStage.STREAMING -> 4
        ConnStage.CONNECTED -> 3
        ConnStage.WIFI, ConnStage.AUTH -> 2
        ConnStage.OFFLINE, ConnStage.ERROR -> 0
    }

    // Horizontal padding along the lower chord so banner text clears the circle arc cleanly.
    val bannerYFraction = mapFraction + 0.036f
    val bannerEdgePad = (chordInsetFraction(bannerYFraction) * screenSize.value + 12f * scale).dp
    val statusEdgePad = (chordInsetFraction(mapFraction + 0.10f) * screenSize.value + 11f * scale).dp
    val deckLeftPad = (chordInsetFraction(mapFraction + 0.18f) * screenSize.value + 12f * scale).dp

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(outerSize)
            .shadow(
                elevation = if (colors.isDark) 20.dp else 14.dp,
                shape = CircleShape,
                ambientColor = Color.Black.copy(alpha = 0.7f),
                spotColor = Color.Black.copy(alpha = 0.75f),
            )
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(BezelGlossTop, BezelBlack, BezelBlack, Color(0xFF1A1D21)),
                    start = Offset(0f, 0f),
                    end = Offset(1f, 1f),
                ),
            )
            .semantics {
                contentDescription = "Round TFT dash cluster with instrument mask, $displayWidth by $displayHeight"
            },
    ) {
        // Outer subtle metallic bevel highlight on the plain black housing.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            drawCircle(
                color = BezelBlack,
                radius = r * 0.975f,
                center = center,
            )
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(BezelChromeRim, Color(0x14FFFFFF), Color(0x00000000), Color(0x28FFFFFF)),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height),
                ),
                radius = r - 1.5.dp.toPx(),
                center = center,
                style = Stroke(width = 1.6.dp.toPx()),
            )
            // Subtle inner glass seat edge.
            drawCircle(
                color = if (streaming) colors.primary.copy(alpha = 0.45f) else Color(0x33FFFFFF),
                radius = r * 0.898f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // Active circular TFT glass clipped strictly to CircleShape.
        val density = LocalDensity.current
        // Keep physical gauge legends proportional inside the fixed circular hardware bezel.
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.1f)),
        ) {
        Box(
            modifier = Modifier
                .size(screenSize)
                .clip(CircleShape)
                .background(MaskBlack),
        ) {
            // ── Upper full-bleed map window (no top mask, exact profile aspect ratio) ──
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(mapHeight)
                    .align(Alignment.TopCenter)
                    .background(Color(0xFF0E141B)),
            ) {
                content()

                // Translucent left-side turn circle matching the physical cluster overlay.
                TurnCircleOverlay(
                    maneuver = maneuver,
                    nextTurnDistanceM = nextTurnDistanceM,
                    size = screenSize * 0.27f,
                    scale = scale,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = screenSize * 0.058f,
                            bottom = screenSize * 0.022f,
                        ),
                )
            }

            // ── Lower K1G native hardware instrument mask ──
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(screenSize - mapHeight)
                    .align(Alignment.BottomCenter)
                    .background(MaskBlack),
            ) {
                // Band 1: Full-width olive-gold maneuver & remaining-distance banner.
                val bannerHeight = screenSize * 0.076f
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(bannerHeight)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(BannerGoldLight, BannerGoldMid, BannerGoldDark),
                            ),
                        )
                        .drawBehind {
                            drawLine(
                                color = Color(0xCC1E1A0C),
                                start = Offset(0f, 0.5.dp.toPx()),
                                end = Offset(size.width, 0.5.dp.toPx()),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                        .padding(horizontal = bannerEdgePad),
                ) {
                    Text(
                        text = maneuver?.takeIf { it.isNotBlank() } ?: "Follow route",
                        color = ClusterWhite,
                        fontSize = bannerFontSize,
                        fontWeight = FontWeight.Medium,
                        fontFamily = GeistFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        CheckeredFlagIcon(
                            modifier = Modifier.size((12f * scale).dp, (8f * scale).dp),
                        )
                        Text(
                            text = distText,
                            color = ClusterWhite,
                            fontSize = bannerFontSize,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistMonoFamily,
                            maxLines = 1,
                        )
                    }
                }

                // Band 2: Left warm status strip (signal bars + clock + GPS/thermal).
                val statusTop = bannerHeight
                val statusHeight = screenSize * 0.052f
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((5f * scale).dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(y = statusTop)
                        .fillMaxWidth(0.50f)
                        .height(statusHeight)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(StatusGoldStart, StatusGoldEnd),
                            ),
                        )
                        .padding(start = statusEdgePad, end = (6f * scale).dp),
                ) {
                    SignalBarsIcon(
                        activeBars = linkBars,
                        modifier = Modifier.size((11f * scale).dp, (9f * scale).dp),
                    )
                    Text(
                        text = "$clockText | $tempOrThermal",
                        color = ClusterWhite,
                        fontSize = statusFontSize,
                        fontWeight = FontWeight.Medium,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Band 3 (left): ODO placeholder & dimmed bike-only telltale silhouettes.
                val deckTop = statusTop + statusHeight + screenSize * 0.01f
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(y = deckTop)
                        .fillMaxWidth(0.46f)
                        .padding(start = deckLeftPad),
                    verticalArrangement = Arrangement.spacedBy((3f * scale).dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy((6f * scale).dp),
                    ) {
                        Text(
                            text = "ODO",
                            color = ClusterMuted,
                            fontSize = odoLabelSize,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistMonoFamily,
                        )
                        Text(
                            text = "— km",
                            color = ClusterPlaceholder,
                            fontSize = odoValueSize,
                            fontWeight = FontWeight.Medium,
                            fontFamily = GeistMonoFamily,
                            maxLines = 1,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((12f * scale).dp),
                        modifier = Modifier.padding(top = (2f * scale).dp),
                    ) {
                        WarningTriangleSilhouette(modifier = Modifier.size((11f * scale).dp))
                        AbsTelltaleSilhouette(modifier = Modifier.size((14f * scale).dp, (10f * scale).dp))
                    }
                }

                // Band 3 (right): Gold-outlined gear & speed capsule sweeping to the right circle edge.
                val pillTop = bannerHeight + screenSize * 0.018f
                val pillHeight = screenSize * 0.138f
                val pillShape = RoundedCornerShape(
                    topStart = pillHeight / 2f,
                    bottomStart = pillHeight / 2f,
                    topEnd = 0.dp,
                    bottomEnd = 0.dp,
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = pillTop)
                        .fillMaxWidth(0.54f)
                        .height(pillHeight)
                        .clip(pillShape)
                        .background(MaskBlack)
                        .border(width = 1.5.dp, color = PillGoldStroke, shape = pillShape),
                ) {
                    // Subtle inner horizontal hairline accent near bottom of the capsule.
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(start = pillHeight * 0.35f, bottom = (4f * scale).dp)
                            .height(1.dp)
                            .background(PillGoldInner),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = (14f * scale).dp, end = (30f * scale).dp),
                    ) {
                        Text(
                            text = "—",
                            color = if (gpsStatus == GpsStatus.GOOD) ClusterGearGreen else ClusterPlaceholder,
                            fontSize = gearSize,
                            fontWeight = FontWeight.Bold,
                            fontFamily = GeistFamily,
                        )
                        Spacer(Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "—",
                                color = ClusterWhite,
                                fontSize = speedSize,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = GeistMonoFamily,
                            )
                            Spacer(Modifier.width((3f * scale).dp))
                            Text(
                                text = "km/h",
                                color = ClusterMuted,
                                fontSize = unitSize,
                                fontWeight = FontWeight.Medium,
                                fontFamily = GeistFamily,
                                modifier = Modifier.padding(bottom = (4f * scale).dp),
                            )
                        }
                    }
                }

                // Band 4: Bottom fuel gauge icon & segmented bar mask.
                val fuelTop = pillTop + pillHeight + screenSize * 0.022f
                val fuelInset = (chordInsetFraction(mapFraction + 0.27f) * screenSize.value + 16f * scale).dp
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = fuelTop)
                        .fillMaxWidth()
                        .padding(horizontal = fuelInset),
                    verticalArrangement = Arrangement.spacedBy((2.5f * scale).dp),
                ) {
                    FuelPumpIcon(modifier = Modifier.size((11f * scale).dp))
                    FuelBarMask(
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height((5.5f * scale).dp),
                    )
                }
            }

            // Very subtle upper glass reflection curve across the top bezel edge only.
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                val sheenRect = Rect(
                    left = center.x - r * 0.96f,
                    top = center.y - r * 0.96f,
                    right = center.x + r * 0.96f,
                    bottom = center.y + r * 0.96f,
                )
                drawArc(
                    color = Color(0x16FFFFFF),
                    startAngle = 205f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = sheenRect.topLeft,
                    size = sheenRect.size,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        }
    }
}

private enum class TurnGlyph {
    LEFT, RIGHT, STRAIGHT, U_TURN, ROUNDABOUT, IDLE
}

private fun parseTurnGlyph(maneuver: String?): TurnGlyph {
    val m = maneuver?.lowercase()?.trim().orEmpty()
    return when {
        m.isBlank() -> TurnGlyph.IDLE
        "u-turn" in m || "uturn" in m -> TurnGlyph.U_TURN
        "roundabout" in m -> TurnGlyph.ROUNDABOUT
        "left" in m -> TurnGlyph.LEFT
        "right" in m -> TurnGlyph.RIGHT
        else -> TurnGlyph.STRAIGHT
    }
}

@Composable
private fun TurnCircleOverlay(
    maneuver: String?,
    nextTurnDistanceM: Double?,
    size: Dp,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val glyph = parseTurnGlyph(maneuver)
    val active = glyph != TurnGlyph.IDLE
    val distLabel = nextTurnDistanceM?.let { m ->
        if (m < 1000) "${m.toInt()} m" else "%.1f km".format(m / 1000.0)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(TurnCircleFill)
            .border(width = 1.35.dp, color = TurnCircleBorder, shape = CircleShape)
            .semantics {
                contentDescription = if (active) "Next turn indicator: ${maneuver.orEmpty()}" else "Turn indicator idle"
            },
    ) {
        // Subtle inner highlight rim to echo frosted glass depth.
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color(0x66FFFFFF),
                radius = this.size.minDimension / 2f - 2.dp.toPx(),
                style = Stroke(width = 0.8.dp.toPx()),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize().padding(horizontal = (6f * scale).dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((5f * scale).dp),
            ) {
                DestinationPinOutline(
                    color = if (active) TurnArrowRed else TurnPinMuted,
                    modifier = Modifier.size((20f * scale).dp, (28f * scale).dp),
                )
                TurnArrowGlyph(
                    glyph = glyph,
                    color = if (active) TurnArrowRed else TurnPinMuted.copy(alpha = 0.55f),
                    modifier = Modifier.size((22f * scale).dp, (26f * scale).dp),
                )
            }
            if (distLabel != null) {
                Spacer(Modifier.height((1.5f * scale).dp))
                Text(
                    text = distLabel,
                    color = TurnDistText,
                    fontSize = (8.5f * scale).sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GeistMonoFamily,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DestinationPinOutline(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 1.3.dp.toPx()
        // Outer teardrop pin outline.
        val pinPath = Path().apply {
            moveTo(w * 0.5f, h * 0.72f)
            cubicTo(w * 0.14f, h * 0.44f, w * 0.10f, h * 0.08f, w * 0.5f, h * 0.08f)
            cubicTo(w * 0.90f, h * 0.08f, w * 0.86f, h * 0.44f, w * 0.5f, h * 0.72f)
            close()
        }
        drawPath(pinPath, color = color, style = Stroke(width = stroke, join = StrokeJoin.Round))
        drawCircle(
            color = color,
            radius = w * 0.16f,
            center = Offset(w * 0.5f, h * 0.30f),
            style = Stroke(width = stroke),
        )
        // Small base target ring beneath the pin tip.
        drawOval(
            color = TurnCircleBorder,
            topLeft = Offset(w * 0.24f, h * 0.75f),
            size = Size(w * 0.52f, h * 0.10f),
            style = Stroke(width = stroke * 0.9f),
        )
        drawOval(
            color = color,
            topLeft = Offset(w * 0.24f, h * 0.84f),
            size = Size(w * 0.52f, h * 0.10f),
            style = Stroke(width = stroke * 0.9f),
        )
    }
}

@Composable
private fun TurnArrowGlyph(
    glyph: TurnGlyph,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val shaftStroke = (w * 0.20f).coerceAtLeast(3.dp.toPx())
        val outlineStroke = shaftStroke + 1.4.dp.toPx()
        val shaftPath = Path()
        val headPath = Path()

        when (glyph) {
            TurnGlyph.LEFT -> {
                shaftPath.moveTo(w * 0.74f, h * 0.86f)
                shaftPath.lineTo(w * 0.74f, h * 0.42f)
                shaftPath.quadraticTo(w * 0.74f, h * 0.26f, w * 0.52f, h * 0.26f)
                shaftPath.lineTo(w * 0.30f, h * 0.26f)
                headPath.moveTo(w * 0.10f, h * 0.26f)
                headPath.lineTo(w * 0.40f, h * 0.08f)
                headPath.lineTo(w * 0.40f, h * 0.44f)
                headPath.close()
            }
            TurnGlyph.RIGHT -> {
                shaftPath.moveTo(w * 0.26f, h * 0.86f)
                shaftPath.lineTo(w * 0.26f, h * 0.42f)
                shaftPath.quadraticTo(w * 0.26f, h * 0.26f, w * 0.48f, h * 0.26f)
                shaftPath.lineTo(w * 0.70f, h * 0.26f)
                headPath.moveTo(w * 0.90f, h * 0.26f)
                headPath.lineTo(w * 0.60f, h * 0.08f)
                headPath.lineTo(w * 0.60f, h * 0.44f)
                headPath.close()
            }
            TurnGlyph.U_TURN -> {
                shaftPath.moveTo(w * 0.72f, h * 0.86f)
                shaftPath.lineTo(w * 0.72f, h * 0.36f)
                shaftPath.cubicTo(w * 0.72f, h * 0.10f, w * 0.28f, h * 0.10f, w * 0.28f, h * 0.36f)
                shaftPath.lineTo(w * 0.28f, h * 0.58f)
                headPath.moveTo(w * 0.28f, h * 0.80f)
                headPath.lineTo(w * 0.10f, h * 0.52f)
                headPath.lineTo(w * 0.46f, h * 0.52f)
                headPath.close()
            }
            TurnGlyph.ROUNDABOUT -> {
                val r = w * 0.24f
                val cx = w * 0.50f
                val cy = h * 0.44f
                shaftPath.moveTo(cx, h * 0.88f)
                shaftPath.lineTo(cx, cy + r)
                shaftPath.addOval(Rect(cx - r, cy - r, cx + r, cy + r))
                shaftPath.moveTo(cx + r, cy)
                shaftPath.lineTo(w * 0.82f, cy - h * 0.14f)
                headPath.moveTo(w * 0.92f, cy - h * 0.24f)
                headPath.lineTo(w * 0.66f, cy - h * 0.22f)
                headPath.lineTo(w * 0.84f, cy - h * 0.02f)
                headPath.close()
            }
            TurnGlyph.STRAIGHT, TurnGlyph.IDLE -> {
                shaftPath.moveTo(w * 0.50f, h * 0.86f)
                shaftPath.lineTo(w * 0.50f, h * 0.30f)
                headPath.moveTo(w * 0.50f, h * 0.08f)
                headPath.lineTo(w * 0.24f, h * 0.38f)
                headPath.lineTo(w * 0.76f, h * 0.38f)
                headPath.close()
            }
        }

        drawPath(
            shaftPath,
            color = TurnCircleBorder,
            style = Stroke(width = outlineStroke, cap = StrokeCap.Butt, join = StrokeJoin.Round),
        )
        drawPath(
            headPath,
            color = TurnCircleBorder,
            style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round),
        )
        drawPath(
            shaftPath,
            color = color,
            style = Stroke(width = shaftStroke, cap = StrokeCap.Butt, join = StrokeJoin.Round),
        )
        drawPath(headPath, color = color)
    }
}

/** Computes horizontal inset fraction from square edge to the circle arc at vertical fraction [yFrac]. */
private fun chordInsetFraction(yFrac: Float): Float {
    val dy = (yFrac.coerceIn(0f, 1f) - 0.5f)
    val dx = sqrt((0.25f - dy * dy).coerceAtLeast(0f))
    return (0.5f - dx).coerceAtLeast(0f)
}

@Composable
private fun CheckeredFlagIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val cols = 4
        val rows = 2
        val cw = size.width / cols
        val ch = size.height / rows
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                drawRect(
                    color = if ((r + c) % 2 == 0) ClusterWhite else Color(0xFF2B2410),
                    topLeft = Offset(c * cw, r * ch),
                    size = Size(cw, ch),
                )
            }
        }
    }
}

@Composable
private fun SignalBarsIcon(activeBars: Int, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val bars = 4
        val gap = size.width * 0.10f
        val barW = (size.width - gap * (bars - 1)) / bars
        for (i in 0 until bars) {
            val hFrac = (i + 1) / bars.toFloat()
            val barH = size.height * hFrac
            val x = i * (barW + gap)
            drawRoundRect(
                color = if (i < activeBars) ClusterWhite else Color(0x55FFFFFF),
                topLeft = Offset(x, size.height - barH),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(1f, 1f),
            )
        }
    }
}

@Composable
private fun WarningTriangleSilhouette(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w / 2f, h * 0.08f)
            lineTo(w * 0.94f, h * 0.92f)
            lineTo(w * 0.06f, h * 0.92f)
            close()
        }
        drawPath(
            path = path,
            color = ClusterWarnDim,
            style = Stroke(width = 1.1.dp.toPx(), join = StrokeJoin.Round),
        )
        drawLine(
            color = ClusterWarnDim,
            start = Offset(w / 2f, h * 0.36f),
            end = Offset(w / 2f, h * 0.68f),
            strokeWidth = 1.1.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun AbsTelltaleSilhouette(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val r = size.minDimension * 0.36f
        drawCircle(
            color = ClusterAbsDim,
            radius = r,
            center = center,
            style = Stroke(width = 1.dp.toPx()),
        )
        drawArc(
            color = ClusterAbsDim,
            startAngle = 140f,
            sweepAngle = 80f,
            useCenter = false,
            topLeft = Offset(center.x - r * 1.4f, center.y - r * 1.4f),
            size = Size(r * 2.8f, r * 2.8f),
            style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round),
        )
        drawArc(
            color = ClusterAbsDim,
            startAngle = -40f,
            sweepAngle = 80f,
            useCenter = false,
            topLeft = Offset(center.x - r * 1.4f, center.y - r * 1.4f),
            size = Size(r * 2.8f, r * 2.8f),
            style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun FuelPumpIcon(
    modifier: Modifier = Modifier,
    tint: Color = ClusterMuted,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 1.dp.toPx()
        // Pump body outline.
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.14f, h * 0.14f),
            size = Size(w * 0.50f, h * 0.78f),
            cornerRadius = CornerRadius(1.5f, 1.5f),
            style = Stroke(width = stroke),
        )
        // Small window fill inside pump.
        drawRect(
            color = if (tint == ClusterMuted) ClusterWhite else tint,
            topLeft = Offset(w * 0.24f, h * 0.26f),
            size = Size(w * 0.30f, h * 0.22f),
        )
        // Hose curve on right.
        val hose = Path().apply {
            moveTo(w * 0.64f, h * 0.36f)
            lineTo(w * 0.80f, h * 0.36f)
            lineTo(w * 0.80f, h * 0.74f)
            quadraticTo(w * 0.80f, h * 0.84f, w * 0.70f, h * 0.84f)
        }
        drawPath(
            path = hose,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun FuelBarMask(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val segments = 8
        val gap = 2.dp.toPx()
        val segW = (size.width - gap * (segments - 1)) / segments
        val barH = size.height * 0.65f
        for (i in 0 until segments) {
            drawRect(
                color = if (i == 0) Color(0x44FFFFFF) else Color(0x18FFFFFF),
                topLeft = Offset(i * (segW + gap), 0f),
                size = Size(segW, barH),
            )
            drawRect(
                color = Color(0x66B8C0C8),
                topLeft = Offset(i * (segW + gap), 0f),
                size = Size(segW, barH),
                style = Stroke(width = 0.7.dp.toPx()),
            )
        }
        // Gold bottom baseline accent matching the physical cluster bar.
        drawLine(
            color = PillGoldStroke.copy(alpha = 0.7f),
            start = Offset(0f, size.height),
            end = Offset(size.width, size.height),
            strokeWidth = 1.dp.toPx(),
        )
    }
}

@Composable
private fun RawOrRectClusterFrame(
    width: Dp,
    aspectRatio: Float,
    displayWidth: Int,
    displayHeight: Int,
    mapZoom: Int,
    stage: ConnStage,
    isCircleProfile: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = NavBeamTheme.colors
    val streaming = stage == ConnStage.STREAMING
    val outerShape = RoundedCornerShape(18.dp)
    val innerShape = RoundedCornerShape(10.dp)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(width),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (colors.isDark) 14.dp else 8.dp,
                    shape = outerShape,
                    ambientColor = Color.Black.copy(alpha = 0.55f),
                    spotColor = Color.Black.copy(alpha = 0.6f),
                )
                .clip(outerShape)
                .background(BezelBlack)
                .border(
                    width = 1.25.dp,
                    color = if (streaming) colors.primary.copy(alpha = 0.65f) else Color(0x44FFFFFF),
                    shape = outerShape,
                )
                .padding(8.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio)
                    .clip(innerShape)
                    .background(MaskBlack),
            ) {
                content()
                if (isCircleProfile) {
                    // Subtle arc guide showing where the round TFT bezel clips the upper corners.
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val diameter = size.width / 0.99f
                        val r = diameter / 2f
                        val circleCenter = Offset(size.width / 2f, r)
                        val guidePath = Path().apply {
                            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                            addRect(Rect(0f, 0f, size.width, size.height))
                            addOval(
                                Rect(
                                    left = circleCenter.x - r,
                                    top = circleCenter.y - r,
                                    right = circleCenter.x + r,
                                    bottom = circleCenter.y + r,
                                ),
                            )
                        }
                        drawPath(guidePath, color = Color(0x66000000))
                        drawCircle(
                            color = colors.primary.copy(alpha = 0.75f),
                            radius = r,
                            center = circleCenter,
                            style = Stroke(
                                width = 1.25.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                            ),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (isCircleProfile) {
                "${displayWidth}×$displayHeight raw · Z$mapZoom · dashed arc = top bezel crop"
            } else {
                "${displayWidth}×$displayHeight TFT · Z$mapZoom"
            },
            color = colors.textLo,
            fontSize = 10.sp,
            fontFamily = GeistMonoFamily,
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF081018)
@Composable
private fun K1gClusterDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(24.dp),
        ) {
            DashClusterPreview(
                displayShape = DisplayShape.CIRCLE,
                displayWidth = 526,
                displayHeight = 300,
                stage = ConnStage.STREAMING,
                gpsStatus = GpsStatus.GOOD,
                thermal = "OK",
                mapZoom = 16,
                maneuver = "Turn left · Residency Rd",
                remainingKm = 22.2,
                nextTurnDistanceM = 240.0,
                clockText = "10:31",
                showRawFrame = false,
            ) {
                MockMapSurface()
            }
            ClusterMaskToggle(showRawFrame = false, onSelectRaw = {})
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFF4F7FA)
@Composable
private fun K1gClusterLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(24.dp),
        ) {
            DashClusterPreview(
                displayShape = DisplayShape.CIRCLE,
                displayWidth = 526,
                displayHeight = 300,
                stage = ConnStage.OFFLINE,
                gpsStatus = GpsStatus.WEAK,
                thermal = "Warm",
                mapZoom = 15,
                maneuver = "Turn right · MG Rd",
                remainingKm = 4.6,
                clockText = "16:20",
                showRawFrame = false,
            ) {
                MockMapSurface()
            }
            ClusterMaskToggle(showRawFrame = false, onSelectRaw = {})
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF081018)
@Composable
private fun K1gClusterRawPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(24.dp),
        ) {
            DashClusterPreview(
                displayShape = DisplayShape.CIRCLE,
                displayWidth = 526,
                displayHeight = 300,
                stage = ConnStage.STREAMING,
                gpsStatus = GpsStatus.GOOD,
                thermal = "OK",
                mapZoom = 16,
                maneuver = "Head north",
                remainingKm = 22.2,
                clockText = "10:31",
                showRawFrame = true,
            ) {
                MockMapSurface()
            }
            ClusterMaskToggle(showRawFrame = true, onSelectRaw = {})
        }
    }
}

@Preview(name = "Dash Overlays & Toggles (Dark)", showBackground = true, backgroundColor = 0xFF081018)
@Composable
private fun DashOverlayPreviewDark() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(16.dp),
        ) {
            DashClusterPreview(
                displayShape = DisplayShape.CIRCLE,
                displayWidth = 526,
                displayHeight = 300,
                stage = ConnStage.OFFLINE,
                gpsStatus = GpsStatus.WEAK,
                thermal = "OK",
                mapZoom = 16,
                maneuver = "Turn left · Residency Rd",
                remainingKm = 8.4,
                nextTurnDistanceM = 240.0,
                clockText = "14:40",
                showRawFrame = false,
            ) {
                MockMapSurface()
                DashHudPreviewOverlay(
                    isOsm = false,
                    isCircle = true,
                    gpsStatus = GpsStatus.WEAK,
                    maneuver = "Turn left · Residency Rd",
                    etaPrimary = "14 min",
                    etaSecondary = "8.4 km · 14:54",
                    speedText = "48 km/h",
                    fuelRangeText = "240 km",
                )
            }
            ClusterMaskToggle(showRawFrame = false, onSelectRaw = {})
            DashOverlayTogglesRow(
                showSpeed = true,
                onToggleSpeed = {},
                showFuel = true,
                onToggleFuel = {},
                showCallPreview = false,
                onToggleCallPreview = {},
            )
        }
    }
}

@Preview(name = "Dash Incoming Call Card (Dark)", showBackground = true, backgroundColor = 0xFF081018)
@Composable
private fun DashIncomingCallPreviewDark() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(16.dp),
        ) {
            DashClusterPreview(
                displayShape = DisplayShape.CIRCLE,
                displayWidth = 526,
                displayHeight = 300,
                stage = ConnStage.STREAMING,
                gpsStatus = GpsStatus.GOOD,
                thermal = "OK",
                mapZoom = 16,
                maneuver = "Turn left · Residency Rd",
                remainingKm = 8.4,
                nextTurnDistanceM = 240.0,
                clockText = "15:45",
                showRawFrame = false,
            ) {
                MockMapSurface()
                DashHudPreviewOverlay(
                    isOsm = true,
                    isCircle = true,
                    gpsStatus = GpsStatus.GOOD,
                    etaPrimary = "14 min",
                    etaSecondary = "8.4 km · 15:59",
                    speedText = "48 km/h",
                    fuelRangeText = "240 km",
                    incomingCallCaller = "Alex Morgan",
                )
            }
        }
    }
}

@Composable
private fun MockMapSurface() {
    Canvas(modifier = Modifier.fillMaxSize().background(Color(0xFFDDE3EC))) {
        val w = size.width
        val h = size.height
        // Subtle road grid.
        val grid = Color(0xFFFFFFFF)
        drawLine(grid, Offset(w * 0.18f, 0f), Offset(w * 0.28f, h), strokeWidth = 5.dp.toPx())
        drawLine(grid, Offset(w * 0.45f, 0f), Offset(w * 0.72f, h), strokeWidth = 6.dp.toPx())
        drawLine(grid, Offset(0f, h * 0.55f), Offset(w, h * 0.42f), strokeWidth = 4.dp.toPx())
        // Route polyline.
        val route = Path().apply {
            moveTo(w * 0.52f, 0f)
            lineTo(w * 0.54f, h * 0.36f)
            lineTo(w * 0.50f, h * 0.72f)
            lineTo(w * 0.46f, h)
        }
        drawPath(route, Color(0xFF1F4ED8), style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Rider dot.
        drawCircle(Color.White, radius = 9.dp.toPx(), center = Offset(w * 0.50f, h * 0.68f))
        drawCircle(Color(0xFF1D6FE2), radius = 5.dp.toPx(), center = Offset(w * 0.50f, h * 0.68f))
    }
}
