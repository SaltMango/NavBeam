package io.github.saltmango.navbeam.ui.screens

import android.app.Activity
import android.content.ContextWrapper
import android.content.res.Configuration
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.ErrorOutline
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.saltmango.navbeam.aa.AaConnectionState
import io.github.saltmango.navbeam.aa.AaFitDefaults
import io.github.saltmango.navbeam.aa.AaFitMode
import io.github.saltmango.navbeam.aa.AaFitParams
import io.github.saltmango.navbeam.aa.AaInfoRingConfig
import io.github.saltmango.navbeam.aa.AaRingData
import io.github.saltmango.navbeam.aa.AaVideo
import io.github.saltmango.navbeam.aa.DashFrameFit
import io.github.saltmango.navbeam.aa.DashMask
import io.github.saltmango.navbeam.aa.PhoneTouch
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.BtnSize
import io.github.saltmango.navbeam.ui.components.BtnVariant
import io.github.saltmango.navbeam.ui.components.NavBeamButton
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

private const val PICTURE_ASPECT = AaVideo.WIDTH.toFloat() / AaVideo.HEIGHT.toFloat()
private const val MASK_OUTSIDE_SHADE = 0.82f
private const val MASK_OFF_GLASS_SHADE = 0.72f
private const val MASK_GLASS_EDGE_ALPHA = 0.7f
private val STEPPER_TOUCH_SIZE = 48.dp
private val STEPPER_BIG_WIDTH = 56.dp

/**
 * Android Auto dash preview, framing controls, and fullscreen projection view:
 * - Top bar with Mask chip in `NavBeamScreenHeader(trailing = ...)`
 * - 800×480 PictureBox backed by a real SurfaceView + dual-shade dash mask overlay
 * - Landscape immersive full-screen preserving 800×480 aspect ratio inside display cutouts
 * - Persisted independent Navigation / Apps fit tabs with fine/coarse stepper (-10/-1/+1/+10)
 * - Fit validation warnings (`DashFrameFit.problems`) and technical rectangles readout
 * - Persisted Info ring settings (`AaInfoRingConfig`)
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
    var dismissedFull by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(landscape) { dismissedFull = dismissedFull && landscape }
    val full = landscape && !dismissedFull
    BackHandler(enabled = full) { dismissedFull = true }
    BackHandler(enabled = !full, onBack = onBack)
    ImmersiveWhile(full)

    DisposableEffect(Unit) {
        onDispose {
            viewModel.setPreviewSurface(null, 0, 0)
        }
    }

    var tab by rememberSaveable { mutableStateOf(AaFitTab.NAV) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }
    var showDevSignalsDialog by rememberSaveable { mutableStateOf(false) }

    val activeFit = if (tab == AaFitTab.NAV) ui.config.navFit else ui.config.appsFit
    val updateFit: (AaFitParams) -> Unit = { updated ->
        if (tab == AaFitTab.NAV) viewModel.setNavFit(updated) else viewModel.setAppsFit(updated)
    }

    val contentRect = ui.config.toMargins().contentRect(AaVideo.WIDTH, AaVideo.HEIGHT)
    val currentMapping = DashFrameFit.mappingOf(activeFit, contentRect)
    val problems = DashFrameFit.problems(currentMapping, AaVideo.WIDTH, AaVideo.HEIGHT)
    val ring = ui.config.infoRing

    Column(modifier = Modifier.fillMaxSize().then(if (full) Modifier.background(Color.Black) else Modifier)) {
        // 1. Top bar with Mask chip in trailing action slot.
        if (!full) {
            NavBeamScreenHeader(
                title = "Android Auto screen",
                onBack = onBack,
                trailing = {
                    val maskOn = ui.config.dashMask
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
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
                },
            )
        }

        // 2. 800×480 PictureBox (never stretched in landscape fullscreen; centered on black).
        val boxModifier = if (full) {
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .windowInsetsPadding(WindowInsets.displayCutout)
        } else {
            Modifier
                .padding(start = 8.dp, end = 8.dp, top = 8.dp)
                .fillMaxWidth()
                .aspectRatio(PICTURE_ASPECT)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF14171C))
        }
        BoxWithConstraints(
            modifier = boxModifier,
            contentAlignment = Alignment.Center,
        ) {
            val surfaceModifier = if (full) {
                val wide = maxHeight.value > 0f && (maxWidth.value / maxHeight.value) > PICTURE_ASPECT
                if (wide) Modifier.fillMaxHeight().aspectRatio(PICTURE_ASPECT)
                else Modifier.fillMaxWidth().aspectRatio(PICTURE_ASPECT)
            } else {
                Modifier.fillMaxSize()
            }

            Box(modifier = surfaceModifier, contentAlignment = Alignment.Center) {
                val touchListener = remember(viewModel) {
                    android.view.View.OnTouchListener { v, event ->
                        val action = when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> PhoneTouch.Action.DOWN
                            MotionEvent.ACTION_MOVE -> PhoneTouch.Action.MOVE
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> PhoneTouch.Action.UP
                            else -> null
                        } ?: return@OnTouchListener true
                        viewModel.handlePhoneTouch(PhoneTouch(action, event.getX(0), event.getY(0)))
                        if (event.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                        true
                    }
                }
                AndroidView(
                    factory = { context ->
                        PictureSurface(context).apply {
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
                        view.setOnTouchListener(if (ui.config.touchEnabled) touchListener else null)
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
                    PanelMaskOverlay(
                        mapping = currentMapping,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        // 3. TouchLine directly under the picture.
        if (!full) {
            Row(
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
            NavBeamDivider()
        }

        // 4. Scrollable FitPanel.
        if (!full) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Reset to default button (resets active tab only)
                OutlinedButton(
                    onClick = { showResetDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = STEPPER_TOUCH_SIZE),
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

                // Density (DPI): supported densities (160 keeps Maps out of Limited mode on 800×480)
                NavBeamSection("Display density (DPI)", contentPadding = 14.dp) {
                    val options = AaFitDefaults.DENSITIES.map { it.toString() }
                    val selected = AaFitDefaults.allowedDensity(ui.config.density).toString()
                    NavBeamSegmentedControl(
                        options = options,
                        selected = selected,
                        onSelect = { viewModel.setDensity(it.toInt()) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // Fit tabs: Navigation / Apps (persisted independently)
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
                            selected = activeFit.fit == AaFitMode.WHOLE_VISIBLE,
                            modifier = Modifier.weight(1f),
                            onClick = { updateFit(activeFit.copy(fit = AaFitMode.WHOLE_VISIBLE)) },
                        )
                        FitModeCard(
                            label = AaFitMode.CROP.label,
                            icon = Icons.Outlined.Crop,
                            selected = activeFit.fit == AaFitMode.CROP,
                            modifier = Modifier.weight(1f),
                            onClick = { updateFit(activeFit.copy(fit = AaFitMode.CROP)) },
                        )
                    }
                }

                // Fit counters card using FineStepperRow & center-preserving resize
                NavBeamSection("Fit adjustments", contentPadding = 14.dp) {
                    val (w, h) = DashFrameFit.cropSize(contentRect, activeFit.cropPercent)
                    val x = activeFit.cropX ?: ((contentRect.w - w) / 2)
                    val y = activeFit.cropY ?: ((contentRect.h - h) / 2)
                    val (rangeX, rangeY) = DashFrameFit.cropRange(contentRect, activeFit.cropPercent)

                    fun sized(percent: Int): AaFitParams {
                        val (newW, newH) = DashFrameFit.cropSize(contentRect, percent)
                        return activeFit.copy(
                            cropPercent = percent,
                            cropX = activeFit.cropX?.let { it + (w - newW) / 2 },
                            cropY = activeFit.cropY?.let { it + (h - newH) / 2 },
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (activeFit.fit == AaFitMode.CROP) {
                            FineStepperRow(
                                label = "Crop size",
                                hint = "Portion of AA frame",
                                value = activeFit.cropPercent,
                                range = AaFitDefaults.CROP_RANGE,
                                format = { "$it%" },
                                onChange = { updateFit(sized(it)) },
                            )
                            NavBeamDivider()
                            FineStepperRow(
                                label = "Crop X",
                                hint = "Horizontal origin",
                                value = x,
                                range = rangeX,
                                format = { "$it px" },
                                onChange = { updateFit(activeFit.copy(cropX = it)) },
                            )
                            NavBeamDivider()
                            FineStepperRow(
                                label = "Crop Y",
                                hint = "Vertical origin",
                                value = y,
                                range = rangeY,
                                format = { "$it px" },
                                onChange = { updateFit(activeFit.copy(cropY = it)) },
                            )
                        } else {
                            FineStepperRow(
                                label = "Move X",
                                hint = "Horizontal shift",
                                value = activeFit.moveX,
                                range = AaFitDefaults.MOVE_RANGE,
                                format = { "$it px" },
                                onChange = { updateFit(activeFit.copy(moveX = it)) },
                            )
                            NavBeamDivider()
                            FineStepperRow(
                                label = "Move Y",
                                hint = "Vertical shift",
                                value = activeFit.moveY,
                                range = AaFitDefaults.MOVE_RANGE,
                                format = { "$it px" },
                                onChange = { updateFit(activeFit.copy(moveY = it)) },
                            )
                        }
                    }
                }

                // Fit problems warning card
                if (problems.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, colors.alert, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = colors.alert,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Fit problem: ${problems.joinToString("; ") { problemMessage(it) }}",
                            color = colors.textHi,
                            fontSize = 12.5.sp,
                        )
                    }
                }

                // Technical rectangles readout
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

                // Persisted Info ring section
                NavBeamSection("Info ring") {
                    NavBeamRow(
                        icon = NavBeamIcons.Gauge,
                        title = "Info ring on dash",
                        sub = "Show weather, battery, signal & GPS ring",
                        trailingContent = {
                            NavBeamToggle(ring.enabled) {
                                viewModel.setInfoRingConfig(ring.copy(enabled = it))
                            }
                        },
                    )
                    if (ring.enabled) {
                        NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                        NavBeamRow(
                            icon = NavBeamIcons.Dash,
                            title = "Show in dash title",
                            sub = "Put info pages in the route title instead of the ring",
                            trailingContent = {
                                NavBeamToggle(ring.showInTitle) {
                                    viewModel.setInfoRingConfig(ring.copy(showInTitle = it))
                                }
                            },
                        )
                        NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                        NavBeamRow(
                            icon = NavBeamIcons.Dash,
                            title = "In maneuver ring’s place",
                            sub = "Draw info ring on the left instead of turn arrow",
                            trailingContent = {
                                NavBeamToggle(ring.inManeuverPlace) {
                                    viewModel.setInfoRingConfig(ring.copy(inManeuverPlace = it))
                                }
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
                        AaRingData.entries.forEach { item ->
                            val checked = AaRingData.shown(ring.dataMask, item)
                            val toggleItem: (Boolean) -> Unit = { on ->
                                val nextMask = if (on) ring.dataMask or item.bit else ring.dataMask and item.bit.inv()
                                viewModel.setInfoRingConfig(ring.copy(dataMask = nextMask))
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { toggleItem(!checked) }
                                    .padding(horizontal = 12.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = toggleItem,
                                )
                                Text(item.label, color = colors.textHi, fontSize = 13.5.sp)
                            }
                        }
                        if ((ring.dataMask and AaRingData.ALL) == 0) {
                            Text(
                                text = "No items selected — info ring stays hidden.",
                                color = colors.textMid,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                        NavBeamRow(
                            icon = NavBeamIcons.Zap,
                            title = "Carousel",
                            sub = "Cycle through enabled info items automatically",
                            trailingContent = {
                                NavBeamToggle(ring.carousel) {
                                    viewModel.setInfoRingConfig(ring.copy(carousel = it))
                                }
                            },
                        )
                        if (ring.carousel) {
                            NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                CarouselIntervalRow(
                                    seconds = ring.seconds,
                                    onChange = { viewModel.setInfoRingConfig(ring.copy(seconds = it)) },
                                )
                            }
                        }
                    }
                }

                // Touch on preview toggle (restarts active session so AA capability updates)
                NavBeamSection("Preview options") {
                    NavBeamRow(
                        icon = NavBeamIcons.Wrench,
                        title = "Touch on preview",
                        sub = if (ui.config.touchEnabled) {
                            "Enabled · taps reach Android Auto"
                        } else {
                            "View only · taps do not reach Android Auto"
                        },
                        trailingContent = {
                            NavBeamToggle(ui.config.touchEnabled) { viewModel.setTouchEnabled(it) }
                        },
                    )
                }

                NavBeamButton(
                    label = "Dev · AA Driving & Signal Tuning",
                    onClick = { showDevSignalsDialog = true },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surf1),
            ) {
                NavBeamDivider()
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsBottomHeight(WindowInsets.navigationBars),
                )
            }
        }
    }

    if (showDevSignalsDialog) {
        AaDevSignalDialog(
            tuning = ui.devSignals,
            sessionActive = ui.connectionState == AaConnectionState.CONNECTED ||
                ui.connectionState == AaConnectionState.PROJECTING,
            onUpdate = viewModel::setDevSignalTuning,
            onSendNow = viewModel::sendDevSignalsNow,
            onSendNavFocus = viewModel::sendDevNavFocus,
            onSendKey = viewModel::sendDevKey,
            onFocusCycle = viewModel::triggerDevFocusCycle,
            onDismiss = { showDevSignalsDialog = false },
        )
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
                        if (tab == AaFitTab.NAV) viewModel.resetNavFit() else viewModel.resetAppsFit()
                        showResetDialog = false
                    },
                    border = BorderStroke(1.dp, colors.alert),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.alert),
                    modifier = Modifier.heightIn(min = STEPPER_TOUCH_SIZE),
                ) {
                    Text("Reset to default")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetDialog = false },
                    modifier = Modifier.heightIn(min = STEPPER_TOUCH_SIZE),
                ) {
                    Text("Cancel", color = colors.textMid)
                }
            },
        )
    }
}

@Composable
private fun ImmersiveWhile(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on, view) {
        val window = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()
            ?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (on && controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (on) controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun PanelMaskOverlay(
    mapping: DashFrameFit.Mapping,
    modifier: Modifier = Modifier,
) {
    val grafite = Color(0xFF14171C)
    val marfim = Color(0xFFF2EDE4)
    val ouroSuave = Color(0xFFC9A227)
    val cache = remember { MaskDrawCache() }
    Canvas(modifier) {
        val m = cache.resolve(mapping, size.width, size.height) ?: return@Canvas
        drawPath(cache.outsidePath, grafite.copy(alpha = MASK_OUTSIDE_SHADE))
        drawPath(cache.offGlassPath, grafite.copy(alpha = MASK_OFF_GLASS_SHADE))
        drawPath(cache.seenPath, marfim.copy(alpha = MASK_GLASS_EDGE_ALPHA), style = Stroke(1.5.dp.toPx()))
        for (b in m.covers) {
            drawRect(Color.Black, Offset(b.left, b.top), Size(b.right - b.left, b.bottom - b.top))
        }
        val ringWidth = DashMask.RING_WIDTH * m.bubble.r / DashMask.BUBBLE_R
        clipPath(cache.seenPath) {
            drawCircle(marfim, m.bubble.r, Offset(m.bubble.cx, m.bubble.cy))
            drawCircle(ouroSuave, m.bubble.r - ringWidth / 2f, Offset(m.bubble.cx, m.bubble.cy), style = Stroke(ringWidth))
        }
    }
}

private class MaskDrawCache {
    private var lastMapping: DashFrameFit.Mapping? = null
    private var lastW = -1
    private var lastH = -1
    private var lastMask: DashMask.Mask? = null

    private val allPath = Path()
    private val inFramePath = Path()
    private val glassPath = Path()
    val seenPath = Path()
    val outsidePath = Path()
    val offGlassPath = Path()

    fun resolve(mapping: DashFrameFit.Mapping, width: Float, height: Float): DashMask.Mask? {
        val w = width.toInt()
        val h = height.toInt()
        if (mapping == lastMapping && w == lastW && h == lastH) return lastMask
        lastMapping = mapping
        lastW = w
        lastH = h
        val m = DashMask.of(mapping, AaVideo.WIDTH, AaVideo.HEIGHT, w, h)
        lastMask = m
        if (m == null) return null

        allPath.reset()
        allPath.addRect(Rect(0f, 0f, width, height))
        inFramePath.reset()
        seenPath.reset()
        val box = m.shownBox
        if (box.right > box.left && box.bottom > box.top) {
            inFramePath.addRect(Rect(box.left, box.top, box.right, box.bottom))
            glassPath.reset()
            glassPath.addOval(Rect(Offset(m.glass.cx, m.glass.cy), m.glass.r))
            seenPath.op(glassPath, inFramePath, PathOperation.Intersect)
        }
        outsidePath.reset()
        outsidePath.op(allPath, inFramePath, PathOperation.Difference)
        offGlassPath.reset()
        offGlassPath.op(inFramePath, seenPath, PathOperation.Difference)
        return m
    }
}

private fun problemMessage(problem: DashFrameFit.Problem): String = when (problem) {
    DashFrameFit.Problem.SOURCE_OUTSIDE_FRAME -> "crop is outside Android Auto's picture"
    DashFrameFit.Problem.DEST_OUTSIDE_FRAME -> "destination is outside the dash frame"
    DashFrameFit.Problem.TOO_SMALL -> "area is too small"
    DashFrameFit.Problem.DISTORTED -> "aspect ratio is distorted"
    DashFrameFit.Problem.NOT_VISIBLE -> "nothing falls inside the round glass"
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
private fun FineStepperRow(
    label: String,
    hint: String,
    value: Int,
    range: IntRange,
    format: (Int) -> String,
    onChange: (Int) -> Unit,
) {
    val colors = NavBeamTheme.colors
    fun step(delta: Int) = onChange((value + delta).coerceIn(range))

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, color = colors.textHi, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(hint, color = colors.textLo, fontSize = 11.5.sp, fontFamily = GeistMonoFamily)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StepperButton(
                text = "−${AaFitDefaults.STEP_COARSE}",
                modifier = Modifier.width(STEPPER_BIG_WIDTH).height(STEPPER_TOUCH_SIZE),
                onClick = { step(-AaFitDefaults.STEP_COARSE) },
            )
            StepperButton(
                text = "−",
                modifier = Modifier.size(STEPPER_TOUCH_SIZE),
                onClick = { step(-AaFitDefaults.STEP_FINE) },
            )
            Text(
                text = format(value),
                color = colors.textHi,
                fontSize = 13.5.sp,
                fontFamily = GeistMonoFamily,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            StepperButton(
                text = "+",
                modifier = Modifier.size(STEPPER_TOUCH_SIZE),
                onClick = { step(AaFitDefaults.STEP_FINE) },
            )
            StepperButton(
                text = "+${AaFitDefaults.STEP_COARSE}",
                modifier = Modifier.width(STEPPER_BIG_WIDTH).height(STEPPER_TOUCH_SIZE),
                onClick = { step(AaFitDefaults.STEP_COARSE) },
            )
        }
    }
}

@Composable
private fun CarouselIntervalRow(
    seconds: Int,
    onChange: (Int) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Carousel interval", color = colors.textHi, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("Seconds per item", color = colors.textLo, fontSize = 11.5.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StepperButton(
                text = "−",
                modifier = Modifier.size(STEPPER_TOUCH_SIZE),
                onClick = { onChange((seconds - 1).coerceIn(AaInfoRingConfig.SECONDS_RANGE)) },
            )
            Text(
                text = "${seconds}s",
                color = colors.textHi,
                fontSize = 13.sp,
                fontFamily = GeistMonoFamily,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(44.dp),
            )
            StepperButton(
                text = "+",
                modifier = Modifier.size(STEPPER_TOUCH_SIZE),
                onClick = { onChange((seconds + 1).coerceIn(AaInfoRingConfig.SECONDS_RANGE)) },
            )
        }
    }
}

@Composable
private fun StepperButton(
    text: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(shape)
            .background(colors.surf2)
            .border(1.dp, colors.line, shape)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Text(
            text = text,
            color = colors.textHi,
            fontSize = 13.5.sp,
            fontFamily = GeistMonoFamily,
            fontWeight = FontWeight.Medium,
        )
    }
}

private class PictureSurface(context: android.content.Context) : SurfaceView(context) {
    override fun performClick(): Boolean = super.performClick()
}
