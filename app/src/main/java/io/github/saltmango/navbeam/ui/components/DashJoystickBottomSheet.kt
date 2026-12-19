package io.github.saltmango.navbeam.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Action
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Control
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Mode
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Slot
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ThemeMode

private const val TAB_MAP = "Map"
private const val TAB_MEDIA = "Media"
private const val TAB_CALL = "Call"

private val JoystickTabs = listOf(TAB_MAP, TAB_MEDIA, TAB_CALL)
private val ActionPairs = Action.entries.chunked(2)

fun countCustomJoystickBindings(bindings: JoystickBindings): Int =
    JoystickBindings.SLOTS.count { slot ->
        !JoystickBindings.isLocked(slot) && bindings[slot] != JoystickBindings.defaultOf(slot)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashJoystickBottomSheet(
    bindings: JoystickBindings,
    callAnswerEnabled: Boolean,
    callAnswerGranted: Boolean,
    onSetBinding: (Slot, Action) -> Unit,
    onReset: () -> Unit,
    onToggleCallAnswer: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surf1,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 40.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(colors.line2.copy(alpha = 0.7f)),
                )
            }
        },
    ) {
        DashJoystickSheetContent(
            bindings = bindings,
            callAnswerEnabled = callAnswerEnabled,
            callAnswerGranted = callAnswerGranted,
            onSetBinding = onSetBinding,
            onReset = onReset,
            onToggleCallAnswer = onToggleCallAnswer,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun DashJoystickSheetContent(
    bindings: JoystickBindings,
    callAnswerEnabled: Boolean,
    callAnswerGranted: Boolean,
    onSetBinding: (Slot, Action) -> Unit,
    onReset: () -> Unit,
    onToggleCallAnswer: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    initialTab: String = TAB_MAP,
    initialControl: Control = Control.LEFT,
) {
    val colors = NavBeamTheme.colors
    var tab by remember { mutableStateOf(initialTab) }
    var selectedControl by remember { mutableStateOf(initialControl) }
    val customCount = remember(bindings) { countCustomJoystickBindings(bindings) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 28.dp)
            .animateContentSize(animationSpec = tween(durationMillis = 200)),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Dash joystick",
                    color = colors.textHi,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.45).sp,
                    fontFamily = GeistFamily,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (customCount > 0) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.secondary),
                        )
                    }
                    Text(
                        text = if (customCount == 0) "Default handlebar layout"
                        else "$customCount custom ${if (customCount == 1) "binding" else "bindings"}",
                        color = if (customCount > 0) colors.textMid else colors.textLo,
                        fontSize = 12.5.sp,
                        fontFamily = GeistFamily,
                    )
                }
            }

            if (customCount > 0 && tab != TAB_CALL) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.surf2)
                        .clickable(role = Role.Button, onClick = onReset)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        tint = colors.textMid,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "Reset",
                        color = colors.textHi,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = GeistFamily,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(colors.surf2)
                    .clickable(role = Role.Button, onClick = onDismiss),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close dash joystick settings",
                    tint = colors.textMid,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Borderless tonal pill switcher
        ModePillBar(
            selected = tab,
            onSelect = { tab = it },
        )

        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                (fadeIn(tween(180)) + scaleIn(initialScale = 0.97f, animationSpec = tween(180)))
                    .togetherWith(fadeOut(tween(110)))
            },
            label = "joystick-tab-transition",
        ) { activeTab ->
            if (activeTab == TAB_CALL) {
                CallControlsTab(
                    callAnswerEnabled = callAnswerEnabled,
                    callAnswerGranted = callAnswerGranted,
                    onToggleCallAnswer = onToggleCallAnswer,
                )
            } else {
                val activeMode = if (activeTab == TAB_MEDIA) Mode.MEDIA else Mode.MAP
                val activeSlot = Slot(activeMode, selectedControl)
                val activeLocked = JoystickBindings.isLocked(activeSlot)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    HandlebarJoystickPuck(
                        bindings = bindings,
                        mode = activeMode,
                        selectedControl = selectedControl,
                        onSelect = { selectedControl = it },
                    )

                    ActionPickerSection(
                        slot = activeSlot,
                        currentAction = bindings[activeSlot],
                        locked = activeLocked,
                        onSelectAction = { action -> onSetBinding(activeSlot, action) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ModePillBar(
    selected: String,
    onSelect: (String) -> Unit,
) {
    val colors = NavBeamTheme.colors
    val containerColor = if (colors.isDark) colors.bg1 else colors.surf2.copy(alpha = 0.8f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(containerColor)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        JoystickTabs.forEach { opt ->
            val isActive = opt == selected
            val bg by animateColorAsState(
                targetValue = when {
                    isActive && colors.isDark -> colors.surf3
                    isActive -> colors.surf1
                    else -> Color.Transparent
                },
                animationSpec = tween(160),
                label = "pill-bg",
            )
            val fg by animateColorAsState(
                targetValue = if (isActive) colors.textHi else colors.textLo,
                animationSpec = tween(160),
                label = "pill-fg",
            )
            val shape = RoundedCornerShape(10.dp)

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .then(
                        if (isActive && !colors.isDark) {
                            Modifier.shadow(elevation = 2.dp, shape = shape, ambientColor = colors.shadow, spotColor = colors.shadow)
                        } else {
                            Modifier
                        },
                    )
                    .clip(shape)
                    .background(bg)
                    .semantics { this.selected = isActive }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(opt) },
                    ),
            ) {
                Text(
                    text = opt,
                    color = fg,
                    fontSize = 13.5.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun HandlebarJoystickPuck(
    bindings: JoystickBindings,
    mode: Mode,
    selectedControl: Control,
    onSelect: (Control) -> Unit,
) {
    val colors = NavBeamTheme.colors
    val puckSize = 264.dp
    val ringColor = if (colors.isDark) colors.line2.copy(alpha = 0.45f) else colors.line.copy(alpha = 0.8f)
    val guideColor = if (colors.isDark) colors.line.copy(alpha = 0.55f) else colors.line2.copy(alpha = 0.45f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(puckSize)
            .then(
                if (!colors.isDark) {
                    Modifier.shadow(
                        elevation = 10.dp,
                        shape = CircleShape,
                        ambientColor = colors.shadow,
                        spotColor = colors.shadow,
                    )
                } else {
                    Modifier
                },
            )
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = if (colors.isDark) {
                        listOf(colors.surf2.copy(alpha = 0.95f), colors.bg1)
                    } else {
                        listOf(colors.surf1, colors.surf2.copy(alpha = 0.92f))
                    },
                ),
            )
            .border(1.dp, ringColor, CircleShape),
    ) {
        // Subtle machined concentric tracks & crosshairs
        Canvas(modifier = Modifier.size(puckSize)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                color = guideColor,
                radius = 86.dp.toPx(),
                center = c,
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                color = guideColor.copy(alpha = guideColor.alpha * 0.55f),
                radius = 46.dp.toPx(),
                center = c,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // Direction nodes
        Box(modifier = Modifier.size(puckSize)) {
            PuckDirectionPad(
                bindings = bindings,
                mode = mode,
                control = Control.UP,
                isSelected = selectedControl == Control.UP,
                onClick = { onSelect(Control.UP) },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp),
            )
            PuckDirectionPad(
                bindings = bindings,
                mode = mode,
                control = Control.DOWN,
                isSelected = selectedControl == Control.DOWN,
                onClick = { onSelect(Control.DOWN) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp),
            )
            PuckDirectionPad(
                bindings = bindings,
                mode = mode,
                control = Control.LEFT,
                isSelected = selectedControl == Control.LEFT,
                onClick = { onSelect(Control.LEFT) },
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 14.dp),
            )
            PuckDirectionPad(
                bindings = bindings,
                mode = mode,
                control = Control.RIGHT,
                isSelected = selectedControl == Control.RIGHT,
                onClick = { onSelect(Control.RIGHT) },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 14.dp),
            )

            // Raised center thumb knob
            PuckCenterKnob(
                bindings = bindings,
                mode = mode,
                isSelected = selectedControl == Control.CENTER,
                onClick = { onSelect(Control.CENTER) },
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Outer rim micro chevrons for instant orientation
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowUp,
            contentDescription = null,
            tint = if (selectedControl == Control.UP) colors.primary else colors.textLo.copy(alpha = 0.6f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 1.dp)
                .size(14.dp),
        )
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = if (selectedControl == Control.DOWN) colors.primary else colors.textLo.copy(alpha = 0.6f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 1.dp)
                .size(14.dp),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
            contentDescription = null,
            tint = if (selectedControl == Control.LEFT) colors.primary else colors.textLo.copy(alpha = 0.6f),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 1.dp)
                .size(14.dp),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = if (selectedControl == Control.RIGHT) colors.primary else colors.textLo.copy(alpha = 0.6f),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 1.dp)
                .size(14.dp),
        )
    }
}

@Composable
private fun PuckDirectionPad(
    bindings: JoystickBindings,
    mode: Mode,
    control: Control,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val slot = Slot(mode, control)
    val locked = JoystickBindings.isLocked(slot)
    val action = bindings[slot]
    val isCustom = !locked && action != JoystickBindings.defaultOf(slot)

    val label = when {
        locked -> "Back"
        else -> compactLabel(action)
    }
    val icon = if (locked) Icons.AutoMirrored.Rounded.ArrowBack else actionIcon(action)

    val scale by animateFloatAsState(
        targetValue = if (isSelected) 1.06f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow),
        label = "pad-scale",
    )
    val bg by animateColorAsState(
        targetValue = when {
            isSelected && locked -> colors.surf3
            isSelected -> colors.primary
            colors.isDark -> colors.surf2
            else -> colors.surf1
        },
        animationSpec = tween(160),
        label = "pad-bg",
    )
    val fg by animateColorAsState(
        targetValue = when {
            isSelected && locked -> colors.textHi
            isSelected -> colors.onPrimary
            locked -> colors.textMid
            action == Action.NOTHING -> colors.textMid
            else -> colors.textHi
        },
        animationSpec = tween(160),
        label = "pad-fg",
    )

    Box(
        modifier = modifier
            .size(68.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .matchParentSize()
                .then(
                    if (isSelected && !locked) {
                        Modifier.shadow(
                            elevation = 8.dp,
                            shape = CircleShape,
                            ambientColor = colors.primaryGlow,
                            spotColor = colors.primaryGlow,
                        )
                    } else if (!colors.isDark) {
                        Modifier.shadow(
                            elevation = 2.dp,
                            shape = CircleShape,
                            ambientColor = colors.shadow,
                            spotColor = colors.shadow,
                        )
                    } else {
                        Modifier
                    },
                )
                .clip(CircleShape)
                .background(bg)
                .then(
                    if (isSelected && locked) {
                        Modifier.border(1.5.dp, colors.line3, CircleShape)
                    } else {
                        Modifier
                    },
                )
                .semantics {
                    selected = isSelected
                    contentDescription = "${controlLabel(control)}: $label${if (locked) ", locked" else ""}"
                }
                .clickable(role = Role.Button, onClick = onClick),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(19.dp),
                )
                Text(
                    text = label,
                    color = fg,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                )
            }
        }

        if (locked) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(colors.surf1)
                    .border(1.dp, colors.line, CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = colors.textLo,
                    modifier = Modifier.size(10.dp),
                )
            }
        } else if (isCustom) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(colors.secondary)
                    .border(1.5.dp, colors.surf1, CircleShape),
            )
        }
    }
}

@Composable
private fun PuckCenterKnob(
    bindings: JoystickBindings,
    mode: Mode,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val slot = Slot(mode, Control.CENTER)
    val locked = JoystickBindings.isLocked(slot)
    val action = bindings[slot]
    val isCustom = !locked && action != JoystickBindings.defaultOf(slot)

    val label = if (locked) "Media" else compactLabel(action)
    val icon = if (locked) Icons.Rounded.MusicNote else actionIcon(action)

    val scale by animateFloatAsState(
        targetValue = if (isSelected) 1.06f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow),
        label = "center-scale",
    )
    val bgBrush = when {
        isSelected && !locked -> Brush.radialGradient(listOf(colors.primaryBright, colors.primary))
        isSelected && locked -> Brush.radialGradient(listOf(colors.surf3, colors.surf2))
        colors.isDark -> Brush.radialGradient(listOf(colors.surf3, colors.surf2))
        else -> Brush.radialGradient(listOf(colors.surf1, colors.surf2))
    }
    val fg = when {
        isSelected && !locked -> colors.onPrimary
        isSelected && locked -> colors.textHi
        locked -> colors.textMid
        action == Action.NOTHING -> colors.textLo
        else -> colors.textHi
    }

    Box(
        modifier = modifier
            .size(76.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .matchParentSize()
                .shadow(
                    elevation = if (isSelected && !locked) 10.dp else 4.dp,
                    shape = CircleShape,
                    ambientColor = if (isSelected && !locked) colors.primaryGlow else colors.shadow,
                    spotColor = if (isSelected && !locked) colors.primaryGlow else colors.shadow,
                )
                .clip(CircleShape)
                .background(bgBrush)
                .border(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = when {
                        isSelected && locked -> colors.line3
                        isSelected -> colors.primaryBright.copy(alpha = 0.6f)
                        else -> colors.line.copy(alpha = 0.8f)
                    },
                    shape = CircleShape,
                )
                .semantics {
                    selected = isSelected
                    contentDescription = "Center: $label${if (locked) ", locked" else ""}"
                }
                .clickable(role = Role.Button, onClick = onClick),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(21.dp),
                )
                Text(
                    text = label,
                    color = fg,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                )
            }
        }

        if (locked) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(colors.surf1)
                    .border(1.dp, colors.line, CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = colors.textLo,
                    modifier = Modifier.size(10.dp),
                )
            }
        } else if (isCustom) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(colors.secondary)
                    .border(1.5.dp, colors.surf1, CircleShape),
            )
        }
    }
}

@Composable
private fun ActionPickerSection(
    slot: Slot,
    currentAction: Action,
    locked: Boolean,
    onSelectAction: (Action) -> Unit,
) {
    val colors = NavBeamTheme.colors
    val modeLabel = if (slot.mode == Mode.MAP) "Map" else "Media"
    val defaultAction = JoystickBindings.defaultOf(slot)
    val isModified = !locked && currentAction != defaultAction

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = controlLabel(slot.control),
                    color = colors.textHi,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
                Text(
                    text = "· $modeLabel",
                    color = colors.textLo,
                    fontSize = 13.sp,
                    fontFamily = GeistFamily,
                )
            }

            if (locked) {
                Text(
                    text = "Hardware locked",
                    color = colors.textLo,
                    fontSize = 12.sp,
                    fontFamily = GeistFamily,
                )
            } else if (isModified) {
                Text(
                    text = "Default: ${compactLabel(defaultAction)}",
                    color = colors.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = GeistFamily,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button) { onSelectAction(defaultAction) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        if (locked) {
            val (icon, title, note) = if (slot.control == Control.CENTER) {
                Triple(
                    Icons.Rounded.MusicNote,
                    "Switches dash to Media mode",
                    "Handled directly by your bike's dash and can't be remapped.",
                )
            } else {
                Triple(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    "Back / Exit navigation",
                    "Handled directly by your bike's dash and can't be remapped.",
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (colors.isDark) colors.bg1 else colors.surf2.copy(alpha = 0.65f))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(colors.surf2),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.textMid,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = colors.textHi,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = GeistFamily,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = note,
                        color = colors.textLo,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        fontFamily = GeistFamily,
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionPairs.forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { action ->
                            ModernActionTile(
                                action = action,
                                isSelected = action == currentAction,
                                onClick = { onSelectAction(action) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModernActionTile(
    action: Action,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val shape = RoundedCornerShape(14.dp)

    val bg by animateColorAsState(
        targetValue = when {
            isSelected -> colors.primary
            colors.isDark -> colors.surf2.copy(alpha = 0.72f)
            else -> colors.surf2.copy(alpha = 0.7f)
        },
        animationSpec = tween(150),
        label = "tile-bg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) colors.onPrimary else colors.textHi,
        animationSpec = tween(150),
        label = "tile-fg",
    )
    val iconBg by animateColorAsState(
        targetValue = when {
            isSelected -> colors.onPrimary.copy(alpha = 0.16f)
            colors.isDark -> colors.surf3.copy(alpha = 0.9f)
            else -> colors.surf1
        },
        animationSpec = tween(150),
        label = "tile-icon-bg",
    )

    Row(
        modifier = modifier
            .height(50.dp)
            .clip(shape)
            .background(bg)
            .semantics(mergeDescendants = true) { selected = isSelected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(iconBg),
        ) {
            Icon(
                imageVector = actionIcon(action),
                contentDescription = null,
                tint = if (isSelected) colors.onPrimary else if (action == Action.NOTHING) colors.textLo else colors.textMid,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = action.label,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            fontFamily = GeistFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = colors.onPrimary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun CallControlsTab(
    callAnswerEnabled: Boolean,
    callAnswerGranted: Boolean,
    onToggleCallAnswer: (Boolean) -> Unit,
) {
    val colors = NavBeamTheme.colors
    val groupBg = if (colors.isDark) colors.bg1 else colors.surf2.copy(alpha = 0.65f)
    val hairline = colors.line.copy(alpha = if (colors.isDark) 0.55f else 0.7f)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(groupBg),
        ) {
            CallActionRow(
                icon = Icons.Rounded.Call,
                iconTint = if (callAnswerEnabled) colors.success else colors.textLo,
                iconBg = if (callAnswerEnabled) colors.successTint else colors.surf2,
                title = "Answer call",
                subtitle = if (callAnswerEnabled) "Incoming call · enabled" else "Incoming call · turned off",
                keycapText = "↑ Up",
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(hairline),
            )
            CallActionRow(
                icon = Icons.Rounded.CallEnd,
                iconTint = colors.alert,
                iconBg = colors.alertTint,
                title = "Reject call",
                subtitle = "Incoming call · always ready",
                keycapText = "↓ Down",
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(hairline),
            )
            CallActionRow(
                icon = Icons.Rounded.CallEnd,
                iconTint = colors.alert,
                iconBg = colors.alertTint,
                title = "End call",
                subtitle = "Active call · always ready",
                keycapText = "↓ Down",
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(groupBg)
                .clickable { onToggleCallAnswer(!callAnswerEnabled) }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Answer calls from joystick",
                    color = colors.textHi,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = when {
                        callAnswerEnabled && callAnswerGranted -> "Up answers incoming calls directly"
                        callAnswerEnabled -> "Using dialer notification · tap to allow fallback"
                        else -> "Let handlebar Up answer incoming calls"
                    },
                    color = colors.textLo,
                    fontSize = 12.sp,
                    fontFamily = GeistFamily,
                )
            }
            NavBeamToggle(on = callAnswerEnabled, onChange = onToggleCallAnswer)
        }

        Text(
            text = "Call controls take priority over Map and Media bindings while ringing or in a call.",
            color = colors.textLo,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontFamily = GeistFamily,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun CallActionRow(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    subtitle: String,
    keycapText: String,
) {
    val colors = NavBeamTheme.colors

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(iconBg),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.textHi,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistFamily,
            )
            Text(
                text = subtitle,
                color = colors.textLo,
                fontSize = 12.sp,
                fontFamily = GeistFamily,
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(74.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (colors.isDark) colors.surf2 else colors.surf1)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(
                text = keycapText,
                color = colors.textHi,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistMonoFamily,
                maxLines = 1,
            )
        }
    }
}

private fun controlLabel(control: Control): String = when (control) {
    Control.LEFT -> "Left"
    Control.RIGHT -> "Right"
    Control.UP -> "Up"
    Control.DOWN -> "Down"
    Control.CENTER -> "Center"
}

private fun compactLabel(action: Action): String = when (action) {
    Action.NOTHING -> "None"
    Action.ZOOM_IN -> "Zoom +"
    Action.ZOOM_OUT -> "Zoom −"
    Action.NEXT_SONG -> "Next"
    Action.PREVIOUS_SONG -> "Prev"
    Action.PLAY_PAUSE -> "Play"
    Action.VOLUME_UP -> "Vol +"
    Action.VOLUME_DOWN -> "Vol −"
}

private fun actionIcon(action: Action): ImageVector = when (action) {
    Action.NOTHING -> Icons.Rounded.Block
    Action.ZOOM_IN -> Icons.Rounded.ZoomIn
    Action.ZOOM_OUT -> Icons.Rounded.ZoomOut
    Action.NEXT_SONG -> Icons.Rounded.SkipNext
    Action.PREVIOUS_SONG -> Icons.Rounded.SkipPrevious
    Action.PLAY_PAUSE -> Icons.Rounded.PlayArrow
    Action.VOLUME_UP -> Icons.AutoMirrored.Rounded.VolumeUp
    Action.VOLUME_DOWN -> Icons.AutoMirrored.Rounded.VolumeDown
}

@Preview(showBackground = true)
@Composable
private fun DashJoystickSheetDarkMapPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.surf1)
                .padding(top = 12.dp),
        ) {
            DashJoystickSheetContent(
                bindings = JoystickBindings.DEFAULT.with(
                    Slot(Mode.MAP, Control.DOWN),
                    Action.PLAY_PAUSE,
                ),
                callAnswerEnabled = true,
                callAnswerGranted = true,
                onSetBinding = { _, _ -> },
                onReset = {},
                onToggleCallAnswer = {},
                onDismiss = {},
                initialTab = TAB_MAP,
                initialControl = Control.LEFT,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DashJoystickSheetLightMediaPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.surf1)
                .padding(top = 12.dp),
        ) {
            DashJoystickSheetContent(
                bindings = JoystickBindings.DEFAULT,
                callAnswerEnabled = false,
                callAnswerGranted = false,
                onSetBinding = { _, _ -> },
                onReset = {},
                onToggleCallAnswer = {},
                onDismiss = {},
                initialTab = TAB_MEDIA,
                initialControl = Control.CENTER,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DashJoystickSheetDarkCallPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.surf1)
                .padding(top = 12.dp),
        ) {
            DashJoystickSheetContent(
                bindings = JoystickBindings.DEFAULT,
                callAnswerEnabled = true,
                callAnswerGranted = true,
                onSetBinding = { _, _ -> },
                onReset = {},
                onToggleCallAnswer = {},
                onDismiss = {},
                initialTab = TAB_CALL,
            )
        }
    }
}
