package io.github.saltmango.navbeam.ui.screens

import android.content.res.Configuration
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.saltmango.navbeam.aa.AaConnectionState
import io.github.saltmango.navbeam.aa.AaIconBarPosition
import io.github.saltmango.navbeam.aa.AaVideo
import io.github.saltmango.navbeam.aa.DashFrameFit
import io.github.saltmango.navbeam.aa.DashGlass
import io.github.saltmango.navbeam.aa.DashMask
import io.github.saltmango.navbeam.aa.PhonePreview
import io.github.saltmango.navbeam.aa.PhoneTouch
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.components.NavBeamRow
import io.github.saltmango.navbeam.ui.components.NavBeamScreenHeader
import io.github.saltmango.navbeam.ui.components.NavBeamSection
import io.github.saltmango.navbeam.ui.components.NavBeamSegmentedControl
import io.github.saltmango.navbeam.ui.components.NavBeamToggle
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.AndroidAutoViewModel

private enum class AaFitTab(val label: String) { NAV("Navigation"), APPS("Apps") }
private enum class AaFitMode(val label: String) { WHOLE_VISIBLE("Whole visible"), CROP("Crop") }

private val INFO_RING_ITEMS = listOf(
    "Rain", "Wind", "Storm", "UV", "Air", "Sun", "Sky", "Temps", "Battery", "Link", "GPS",
)

/**
 * Port of REau's `AndroidAutoScreen.kt` + `FitPanel.kt`:
 * - Top bar with Mask chip (eye icon + toggle)
 * - 800×480 PictureBox backed by a real SurfaceView + circular dash mask overlay
 * - TouchLine directly under the picture
 * - Reset to default (with confirmation dialog)
 * - Density (DPI) segmented control
 * - Navigation / Apps tabs
 * - Mode cards (Whole visible / Crop)
 * - Stepper counters (Crop %, Crop X/Y, Move X/Y)
 * - Technical source/dest rects box
 * - Info ring section with checkboxes, carousel switch & seconds stepper
 */
@Composable
fun AndroidAutoPreviewScreen(
    viewModel: AndroidAutoViewModel,
    onBack: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val ui by viewModel.uiState.collectAsState()
    val isLive = ui.connectionState == AaConnectionState.PROJECTING

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var dismissedFull by remember { mutableStateOf(false) }
    LaunchedEffect(landscape) { if (!landscape) dismissedFull = false }
    val full = landscape && !dismissedFull
    BackHandler(enabled = full) { dismissedFull = true }
    BackHandler(enabled = !full, onBack = onBack)

    val touchListener = remember {
        val target: (PhoneTouch, PhonePreview.Shown?) -> Unit = { touch, _ ->
            viewModel.handlePhoneTouch(touch)
        }
        PhonePreview.attachTouch(target)
        target
    }
    DisposableEffect(Unit) {
        onDispose {
            PhonePreview.detachTouch(touchListener)
            viewModel.setPreviewSurface(null, 0, 0)
        }
    }

    var tab by remember { mutableStateOf(AaFitTab.NAV) }
    var fitMode by remember { mutableStateOf(AaFitMode.CROP) }
    var cropPercent by remember { mutableStateOf(82) }
    var cropX by remember { mutableStateOf(70) }
    var cropY by remember { mutableStateOf(62) }
    var showResetDialog by remember { mutableStateOf(false) }

    val contentRect = ui.config.toMargins().contentRect(AaVideo.WIDTH, AaVideo.HEIGHT)
    val baseMapping = when (fitMode) {
        AaFitMode.WHOLE_VISIBLE -> DashFrameFit.wholeVisible(contentRect)
        AaFitMode.CROP -> DashFrameFit.cropAt(contentRect, cropPercent, cropX, cropY)
    }
    val currentMapping = DashFrameFit.moved(baseMapping, ui.config.fitOffsetX, ui.config.fitOffsetY)

    var infoRingOn by remember { mutableStateOf(false) }
    var infoTitleOn by remember { mutableStateOf(false) }
    var infoInPlace by remember { mutableStateOf(false) }
    var infoCarousel by remember { mutableStateOf(true) }
    var infoSeconds by remember { mutableStateOf(5) }
    val ringChecks = remember { mutableStateMapOf<String, Boolean>().apply { INFO_RING_ITEMS.forEach { put(it, true) } } }

    Column(modifier = Modifier.fillMaxSize().then(if (full) Modifier.background(Color.Black) else Modifier)) {
        // 1. Top bar with Mask chip aligned directly beside title (REau: REauTopBar + MaskChip).
        if (!full) Box(modifier = Modifier.fillMaxWidth()) {
            NavBeamScreenHeader(title = "Android Auto screen", onBack = onBack)
            val maskOn = ui.config.dashMask
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = 10.dp)
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (maskOn) colors.primaryTint else Color.Transparent)
                    .border(
                        width = 1.dp,
                        color = if (maskOn) colors.primary else colors.line,
                        shape = RoundedCornerShape(20.dp),
                    )
                    .clickable { viewModel.setDashMask(!maskOn) }
                    .padding(horizontal = 12.dp),
            ) {
                Icon(
                    imageVector = if (maskOn) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                    contentDescription = "Dash mask",
                    tint = if (maskOn) colors.primary else colors.textMid,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Mask",
                    color = if (maskOn) colors.primary else colors.textMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // 2. 800×480 PictureBox (REau: PictureBox + PanelMaskOverlay).
        Box(
            modifier = (if (full) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .padding(start = 8.dp, end = 8.dp, top = 8.dp)
                    .fillMaxWidth()
                    .aspectRatio(800f / 480f)
                    .clip(RoundedCornerShape(6.dp))
            }).background(Color(0xFF14171C)),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { context ->
                    object : SurfaceView(context) {
                        override fun performClick(): Boolean = super.performClick()
                    }.apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) = Unit
                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                viewModel.setPreviewSurface(holder.surface, width, height)
                            }
                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                viewModel.setPreviewSurface(null, 0, 0)
                            }
                        })
                    }
                },
                update = { view ->
                    view.setOnTouchListener(
                        if (ui.config.touchEnabled) {
                            android.view.View.OnTouchListener { v, event ->
                                val action = when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> PhoneTouch.Action.DOWN
                                    MotionEvent.ACTION_MOVE -> PhoneTouch.Action.MOVE
                                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> PhoneTouch.Action.UP
                                    else -> null
                                } ?: return@OnTouchListener true
                                PhonePreview.touch(PhoneTouch(action, event.getX(0), event.getY(0)))
                                if (event.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                                true
                            }
                        } else {
                            null
                        },
                    )
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (!isLive) {
                Text(
                    text = if (ui.connectionState == AaConnectionState.CONNECTED) {
                        "Connected · starting video stream"
                    } else {
                        "Waiting for Android Auto picture"
                    },
                    color = colors.textMid,
                    fontSize = 12.sp,
                    fontFamily = GeistMonoFamily,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
            if (!full && ui.config.dashMask) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    // Exact REau PanelMaskOverlay + DashMask.of(...) geometry (526×300 dash frame, 263,263 r=263 dome, 79,228 r=68 bubble).
                    val m = DashMask.of(
                        currentMapping,
                        AaVideo.WIDTH,
                        AaVideo.HEIGHT,
                        size.width.toInt(),
                        size.height.toInt(),
                    ) ?: return@Canvas
                    val grafite = Color(0xFF14171C)
                    val marfim = Color(0xFFF2EDE4)
                    val ouroSuave = Color(0xFFC9A227)

                    val all = Path().apply { addRect(Rect(0f, 0f, size.width, size.height)) }
                    val box = m.shownBox
                    val inFrame = Path()
                    val seen = Path()
                    if (box.right > box.left && box.bottom > box.top) {
                        inFrame.addRect(Rect(box.left, box.top, box.right, box.bottom))
                        val glass = Path().apply { addOval(Rect(Offset(m.glass.cx, m.glass.cy), m.glass.r)) }
                        seen.op(glass, inFrame, PathOperation.Intersect)
                    }

                    drawPath(Path().apply { op(all, seen, PathOperation.Difference) }, grafite.copy(alpha = 0.80f))
                    drawPath(seen, marfim.copy(alpha = 0.7f), style = Stroke(1.5.dp.toPx()))

                    val ringWidth = DashMask.RING_WIDTH * m.bubble.r / DashMask.BUBBLE_R
                    clipPath(seen) {
                        drawCircle(marfim, m.bubble.r, Offset(m.bubble.cx, m.bubble.cy))
                        drawCircle(ouroSuave, m.bubble.r - ringWidth / 2f, Offset(m.bubble.cx, m.bubble.cy), style = Stroke(ringWidth))
                    }
                }
            }
        }

        // 3. TouchLine (REau: TouchLine).
        if (!full) Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.TouchApp,
                contentDescription = null,
                tint = colors.textMid,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = if (ui.config.touchEnabled) {
                    "Tap and drag on the picture to use Android Auto."
                } else {
                    "View only: touch here doesn’t reach Android Auto."
                },
                color = colors.textMid,
                fontSize = 12.sp,
            )
        }
        if (!full) NavBeamDivider()

        // 4. Scrollable FitPanel (REau: FitPanel.kt).
        if (!full) Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Reset to default button
            OutlinedButton(
                onClick = { showResetDialog = true },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Outlined.RestartAlt,
                    contentDescription = null,
                    tint = colors.textHi,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("Reset to default", color = colors.textHi, fontSize = 13.5.sp)
            }

            // App icons position (Bottom / Left / Right)
            NavBeamSection("App icons position", contentPadding = 14.dp) {
                NavBeamSegmentedControl(
                    options = AaIconBarPosition.entries.map { it.label },
                    selected = ui.config.iconBarPosition.label,
                    onSelect = { lbl ->
                        AaIconBarPosition.entries.firstOrNull { it.label == lbl }?.let {
                            viewModel.setIconBarPosition(it)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Density (DPI)
            NavBeamSection("Display density (DPI)", contentPadding = 14.dp) {
                val options = listOf("120", "160", "180", "200", "240")
                val selected = options.minByOrNull { kotlin.math.abs(it.toInt() - ui.config.density) } ?: "160"
                NavBeamSegmentedControl(
                    options = options,
                    selected = selected,
                    onSelect = { viewModel.setDensity(it.toInt()) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Fit tabs: Navigation / Apps
            NavBeamSegmentedControl(
                options = AaFitTab.entries.map { it.label },
                selected = tab.label,
                onSelect = { lbl -> tab = AaFitTab.entries.first { it.label == lbl } },
                modifier = Modifier.fillMaxWidth(),
            )

            // Mode cards: Whole visible / Crop
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Fit mode (${tab.label})",
                    color = colors.textHi,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FitModeCard(
                        label = AaFitMode.WHOLE_VISIBLE.label,
                        icon = Icons.Outlined.FitScreen,
                        selected = fitMode == AaFitMode.WHOLE_VISIBLE,
                        modifier = Modifier.weight(1f),
                        onClick = { fitMode = AaFitMode.WHOLE_VISIBLE },
                    )
                    FitModeCard(
                        label = AaFitMode.CROP.label,
                        icon = Icons.Outlined.Crop,
                        selected = fitMode == AaFitMode.CROP,
                        modifier = Modifier.weight(1f),
                        onClick = { fitMode = AaFitMode.CROP },
                    )
                }
            }

            // Fit counters card
            NavBeamSection("Fit adjustments", contentPadding = 14.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (fitMode == AaFitMode.CROP) {
                        ReauStepperRow(
                            label = "Crop size",
                            hint = "Portion of the Android Auto frame",
                            valueText = "$cropPercent%",
                            onMinus = { cropPercent = (cropPercent - 5).coerceIn(50, 140) },
                            onPlus = { cropPercent = (cropPercent + 5).coerceIn(50, 140) },
                        )
                        NavBeamDivider()
                        ReauStepperRow(
                            label = "Crop X",
                            hint = "Horizontal crop origin",
                            valueText = "$cropX px",
                            onMinus = { cropX = (cropX - 4).coerceIn(-200, 200) },
                            onPlus = { cropX = (cropX + 4).coerceIn(-200, 200) },
                        )
                        NavBeamDivider()
                        ReauStepperRow(
                            label = "Crop Y",
                            hint = "Vertical crop origin",
                            valueText = "$cropY px",
                            onMinus = { cropY = (cropY - 4).coerceIn(-200, 200) },
                            onPlus = { cropY = (cropY + 4).coerceIn(-200, 200) },
                        )
                    } else {
                        val minMoveX = -baseMapping.dest.x
                        val maxMoveX = (DashGlass.FRAME_W - baseMapping.dest.right).coerceAtLeast(0)
                        val minMoveY = -baseMapping.dest.y
                        val maxMoveY = (DashGlass.FRAME_H - baseMapping.dest.bottom).coerceAtLeast(0)
                        val shownMoveX = ui.config.fitOffsetX.coerceIn(minMoveX, maxMoveX)
                        val shownMoveY = ui.config.fitOffsetY.coerceIn(minMoveY, maxMoveY)
                        ReauStepperRow(
                            label = "Move X",
                            hint = "Shift picture horizontally on dash ($minMoveX..$maxMoveX)",
                            valueText = "$shownMoveX px",
                            onMinus = { viewModel.setFitOffsetX((shownMoveX - 4).coerceIn(minMoveX, maxMoveX)) },
                            onPlus = { viewModel.setFitOffsetX((shownMoveX + 4).coerceIn(minMoveX, maxMoveX)) },
                        )
                        NavBeamDivider()
                        ReauStepperRow(
                            label = "Move Y",
                            hint = "Shift picture vertically on dash ($minMoveY..$maxMoveY)",
                            valueText = "$shownMoveY px",
                            onMinus = { viewModel.setFitOffsetY((shownMoveY - 4).coerceIn(minMoveY, maxMoveY)) },
                            onPlus = { viewModel.setFitOffsetY((shownMoveY + 4).coerceIn(minMoveY, maxMoveY)) },
                        )
                    }
                }
            }

            // Technical rectangles readout (REau: Technical)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, colors.line, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "TECHNICAL",
                    color = colors.textLo,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "src ${currentMapping.source.x},${currentMapping.source.y} ${currentMapping.source.w}×${currentMapping.source.h} → dst ${currentMapping.dest.x},${currentMapping.dest.y} ${currentMapping.dest.w}×${currentMapping.dest.h}",
                    color = colors.textHi,
                    fontSize = 11.5.sp,
                    fontFamily = GeistMonoFamily,
                )
            }

            // Info ring section (REau: InfoRingSection + InfoRingChoices)
            NavBeamSection("Info ring") {
                NavBeamRow(
                    icon = NavBeamIcons.Gauge,
                    title = "Info ring on dash",
                    sub = "Show weather, battery, signal & GPS ring",
                    trailingContent = {
                        NavBeamToggle(infoRingOn) { infoRingOn = it }
                    },
                )
                if (infoRingOn) {
                    NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                    NavBeamRow(
                        icon = NavBeamIcons.Dash,
                        title = "Show in dash title",
                        sub = "Put info pages in the route title instead of the ring",
                        trailingContent = {
                            NavBeamToggle(infoTitleOn) { infoTitleOn = it }
                        },
                    )
                    NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                    NavBeamRow(
                        icon = NavBeamIcons.Dash,
                        title = "In maneuver ring’s place",
                        sub = "Draw info ring on the left instead of turn arrow",
                        trailingContent = {
                            NavBeamToggle(infoInPlace) { infoInPlace = it }
                        },
                    )
                    NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                    Text(
                        text = "Info ring data",
                        color = colors.textMid,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    INFO_RING_ITEMS.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { ringChecks[item] = !(ringChecks[item] ?: true) }
                                .padding(horizontal = 12.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = ringChecks[item] ?: true,
                                onCheckedChange = { ringChecks[item] = it },
                            )
                            Text(item, color = colors.textHi, fontSize = 13.5.sp)
                        }
                    }
                    NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                    NavBeamRow(
                        icon = NavBeamIcons.Zap,
                        title = "Carousel",
                        sub = "Cycle through enabled info items automatically",
                        trailingContent = {
                            NavBeamToggle(infoCarousel) { infoCarousel = it }
                        },
                    )
                    if (infoCarousel) {
                        NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            ReauStepperRow(
                                label = "Carousel interval",
                                hint = "Seconds per item",
                                valueText = "${infoSeconds}s",
                                onMinus = { infoSeconds = (infoSeconds - 1).coerceIn(2, 15) },
                                onPlus = { infoSeconds = (infoSeconds + 1).coerceIn(2, 15) },
                            )
                        }
                    }
                }
            }

            // Touch on preview toggle
            NavBeamSection("Preview options") {
                NavBeamRow(
                    icon = NavBeamIcons.Wrench,
                    title = "Touch on preview",
                    sub = if (ui.config.touchEnabled) "Enabled · taps reach Android Auto"
                    else "View only · taps do not reach Android Auto",
                    trailingContent = {
                        NavBeamToggle(ui.config.touchEnabled) { viewModel.setTouchEnabled(it) }
                    },
                )
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            containerColor = colors.surf1,
            title = { Text("Reset to default?", color = colors.textHi) },
            text = {
                Text(
                    "Restore ${tab.label} fit mode, crop, and X/Y offsets to factory values.",
                    color = colors.textMid,
                )
            },
            confirmButton = {
                OutlinedButton(
                    onClick = {
                        cropPercent = 82
                        cropX = 70
                        cropY = 62
                        fitMode = AaFitMode.CROP
                        viewModel.resetFit()
                        showResetDialog = false
                    },
                    border = BorderStroke(1.dp, colors.alert),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.alert),
                ) {
                    Text("Reset to default")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel", color = colors.textMid)
                }
            },
        )
    }
}

@Composable
private fun FitModeCard(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(if (selected) colors.primaryTint else Color.Transparent)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) colors.primary else colors.line,
                shape = shape,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) colors.primary else colors.textHi,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            color = if (selected) colors.primary else colors.textHi,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ReauStepperRow(
    label: String,
    hint: String,
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = colors.textHi, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(hint, color = colors.textLo, fontSize = 11.5.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(valueText, color = colors.textHi, fontSize = 12.5.sp, fontFamily = GeistMonoFamily)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surf2)
                    .clickable(onClick = onMinus),
            ) {
                Text("−", color = colors.textHi, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surf2)
                    .clickable(onClick = onPlus),
            ) {
                Text("+", color = colors.textHi, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
