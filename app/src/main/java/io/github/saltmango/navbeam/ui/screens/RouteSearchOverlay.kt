package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.nav.data.PlacePrediction
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.NavBeamCard
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.MapRoute
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.RouteStop
import io.github.saltmango.navbeam.viewmodel.ThemeMode

@Composable
fun RouteSearchOverlay(
    stops: List<RouteStop>,
    activeStopIndex: Int?,
    searchQuery: String,
    predictions: List<PlacePrediction>,
    searchError: String?,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onSelectPrediction: (PlacePrediction) -> Unit,
    onSelectStop: (Int?) -> Unit,
    onAddStop: () -> Unit,
    onRemoveStop: (Int) -> Unit,
    onMoveStop: (Int, Int) -> Unit,
    onFinalizeStopOrder: () -> Unit,
    modifier: Modifier = Modifier,
    onClearRoute: () -> Unit = { onRemoveStop(0) },
) {
    val colors = NavBeamTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp),
    ) {
        if (stops.isEmpty()) {
            val focusRequester = remember { FocusRequester() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .shadow(
                        elevation = 6.dp,
                        shape = CircleShape,
                        ambientColor = colors.shadow,
                        spotColor = colors.shadow,
                    )
                    .clip(CircleShape)
                    .background(colors.surf1)
                    .border(1.dp, colors.line, CircleShape)
                    // Consume taps across the whole pill (padding/icon edges) so they focus search
                    // rather than falling through to the map underneath.
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        runCatching { focusRequester.requestFocus() }
                        keyboardController?.show()
                    }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = colors.textMid,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(12.dp))

                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search for a place...",
                                color = colors.textLo,
                                fontSize = 16.sp,
                                fontFamily = GeistFamily,
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            textStyle = TextStyle(
                                color = colors.textHi,
                                fontSize = 16.sp,
                                fontFamily = GeistFamily,
                            ),
                            cursorBrush = SolidColor(colors.primary),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                        )
                    }

                    if (searchQuery.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = NavBeamIcons.X,
                            contentDescription = "Clear search",
                            tint = colors.textLo,
                            modifier = Modifier
                                .size(20.dp)
                                .clickable {
                                    onClearSearch()
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                },
                        )
                    }
                }
            }
        } else {
            var draggedIndex by remember { mutableStateOf<Int?>(null) }
            var dragOffset by remember { mutableStateOf(0f) }
            val originColor = if (colors.isDark) colors.primary else MapRoute
            val cardShape = RoundedCornerShape(20.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(
                        elevation = 6.dp,
                        shape = cardShape,
                        ambientColor = colors.shadow,
                        spotColor = colors.shadow,
                    )
                    .clip(cardShape)
                    .background(colors.surf1)
                    .border(1.dp, colors.line, cardShape)
                    .consumeOverlayPointers()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                ) {
                    Box(
                        modifier = Modifier.width(28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(originColor.copy(alpha = 0.20f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(originColor),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Your location",
                        color = originColor,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = GeistFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onClearRoute()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = NavBeamIcons.X,
                            contentDescription = "Clear destination",
                            tint = colors.textLo,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                stops.forEachIndexed { index, stop ->
                    val isDragging = draggedIndex == index
                    val itemOffset = if (isDragging) dragOffset else 0f

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.5.dp),
                            modifier = Modifier.width(28.dp),
                        ) {
                            repeat(3) {
                                Box(
                                    modifier = Modifier
                                        .size(2.5.dp)
                                        .clip(CircleShape)
                                        .background(colors.textLo.copy(alpha = 0.55f)),
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        NavBeamDivider(modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(44.dp))
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .offset(y = with(LocalDensity.current) { itemOffset.toDp() })
                            .background(if (isDragging) colors.surf2 else Color.Transparent),
                    ) {
                        Box(
                            modifier = Modifier.width(28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (index == stops.lastIndex) {
                                Icon(
                                    imageVector = NavBeamIcons.LocationPin,
                                    contentDescription = null,
                                    tint = colors.alert,
                                    modifier = Modifier.size(22.dp),
                                )
                            } else {
                                val stopLabel = if (index < 26) ('A' + index).toString() else (index + 1).toString()
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(colors.surf1)
                                        .border(1.5.dp, colors.textHi, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stopLabel,
                                        color = colors.textHi,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = GeistFamily,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(12.dp))

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable {
                                    onSelectStop(index)
                                    onSearchQueryChange(stop.location?.name ?: "")
                                },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (activeStopIndex == index) {
                                val focusRequester = remember { FocusRequester() }
                                LaunchedEffect(activeStopIndex) {
                                    if (activeStopIndex == index) {
                                        runCatching { focusRequester.requestFocus() }
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        if (searchQuery.isEmpty()) {
                                            Text(
                                                text = if (index == stops.lastIndex) "Choose destination..." else "Choose stop...",
                                                color = colors.textLo,
                                                fontSize = 15.sp,
                                                fontFamily = GeistFamily,
                                            )
                                        }
                                        BasicTextField(
                                            value = searchQuery,
                                            onValueChange = onSearchQueryChange,
                                            textStyle = TextStyle(
                                                color = colors.textHi,
                                                fontSize = 15.sp,
                                                fontFamily = GeistFamily,
                                            ),
                                            cursorBrush = SolidColor(colors.primary),
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                            keyboardActions = KeyboardActions(
                                                onSearch = {
                                                    focusManager.clearFocus()
                                                    keyboardController?.hide()
                                                    onSelectStop(null)
                                                }
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .focusRequester(focusRequester),
                                        )
                                    }
                                    if (searchQuery.isNotEmpty()) {
                                        Spacer(Modifier.width(4.dp))
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .clickable(onClick = onClearSearch),
                                        ) {
                                            Icon(
                                                imageVector = NavBeamIcons.X,
                                                contentDescription = "Clear search",
                                                tint = colors.textLo,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = stop.location?.name
                                        ?: if (index == stops.lastIndex) "Choose destination..." else "Choose stop...",
                                    color = if (stop.location != null) colors.textHi else colors.textLo,
                                    fontSize = 15.sp,
                                    fontFamily = GeistFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        Spacer(Modifier.width(8.dp))

                        if (stops.size == 1) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onAddStop),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = NavBeamIcons.Plus,
                                    contentDescription = "Add stop",
                                    tint = colors.textMid,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .clickable { onRemoveStop(index) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = NavBeamIcons.X,
                                        contentDescription = "Delete stop ${index + 1}",
                                        tint = colors.textLo,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }

                                val currentIndex = rememberUpdatedState(index)
                                val currentStopsCount by rememberUpdatedState(stops.size)
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .pointerInput(stop.id) {
                                            detectDragGestures(
                                                onDragStart = {
                                                    draggedIndex = currentIndex.value
                                                    dragOffset = 0f
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragOffset += dragAmount.y

                                                    val idx = currentIndex.value
                                                    val threshold = 56.dp.toPx()
                                                    val targetIndex = when {
                                                        dragOffset > threshold -> idx + 1
                                                        dragOffset < -threshold -> idx - 1
                                                        else -> null
                                                    }
                                                    if (targetIndex != null && targetIndex in 0 until currentStopsCount) {
                                                        onMoveStop(idx, targetIndex)
                                                        draggedIndex = targetIndex
                                                        dragOffset = 0f
                                                    }
                                                },
                                                onDragEnd = {
                                                    draggedIndex = null
                                                    dragOffset = 0f
                                                    onFinalizeStopOrder()
                                                },
                                                onDragCancel = {
                                                    draggedIndex = null
                                                    dragOffset = 0f
                                                    onFinalizeStopOrder()
                                                },
                                            )
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Menu,
                                        contentDescription = "Drag to reorder",
                                        tint = colors.textLo,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }

                                if (index == stops.lastIndex && stops.size < 5) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .clickable(onClick = onAddStop),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = NavBeamIcons.Plus,
                                            contentDescription = "Add stop",
                                            tint = colors.textMid,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (predictions.isNotEmpty() || searchError != null) {
            Spacer(Modifier.height(8.dp))
            NavBeamCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .consumeOverlayPointers(),
                padding = 4.dp,
            ) {
                if (searchError != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp, horizontal = 12.dp),
                    ) {
                        Text(
                            text = searchError,
                            color = colors.alert,
                            fontSize = 13.5.sp,
                            fontFamily = GeistFamily,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        predictions.forEachIndexed { index, prediction ->
                            if (index > 0) {
                                NavBeamDivider(Modifier.padding(horizontal = 8.dp))
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onSelectPrediction(prediction)
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = prediction.primaryText,
                                    color = colors.textHi,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistFamily,
                                )
                                val secondary = prediction.secondaryText
                                if (secondary.isNotEmpty()) {
                                    Text(
                                        text = secondary,
                                        color = colors.textLo,
                                        fontSize = 12.sp,
                                        fontFamily = GeistFamily,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.consumeOverlayPointers(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            if (event.type == PointerEventType.Release) {
                event.changes.forEach { change ->
                    if (!change.isConsumed) {
                        change.consume()
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RouteSearchOverlayLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(modifier = Modifier.background(NavBeamTheme.colors.surf2)) {
            RouteSearchOverlay(
                stops = listOf(
                    RouteStop(
                        location = SharedLocation(
                            name = "Club 46 Pitstop",
                            lat = 11.98,
                            lng = 75.38,
                        )
                    )
                ),
                activeStopIndex = null,
                searchQuery = "",
                predictions = emptyList(),
                searchError = null,
                onSearchQueryChange = {},
                onClearSearch = {},
                onSelectPrediction = {},
                onSelectStop = {},
                onAddStop = {},
                onRemoveStop = {},
                onMoveStop = { _, _ -> },
                onFinalizeStopOrder = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RouteSearchBarEmptyLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(modifier = Modifier.background(NavBeamTheme.colors.surf2)) {
            RouteSearchOverlay(
                stops = emptyList(),
                activeStopIndex = null,
                searchQuery = "",
                predictions = emptyList(),
                searchError = null,
                onSearchQueryChange = {},
                onClearSearch = {},
                onSelectPrediction = {},
                onSelectStop = {},
                onAddStop = {},
                onRemoveStop = {},
                onMoveStop = { _, _ -> },
                onFinalizeStopOrder = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RouteSearchOverlayMultiStopLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(modifier = Modifier.background(NavBeamTheme.colors.surf2)) {
            RouteSearchOverlay(
                stops = listOf(
                    RouteStop(
                        location = SharedLocation(
                            name = "Thalassery Bypass",
                            lat = 11.75,
                            lng = 75.49,
                        )
                    ),
                    RouteStop(
                        location = SharedLocation(
                            name = "Club 46 Pitstop",
                            lat = 11.98,
                            lng = 75.38,
                        )
                    ),
                ),
                activeStopIndex = null,
                searchQuery = "",
                predictions = emptyList(),
                searchError = null,
                onSearchQueryChange = {},
                onClearSearch = {},
                onSelectPrediction = {},
                onSelectStop = {},
                onAddStop = {},
                onRemoveStop = {},
                onMoveStop = { _, _ -> },
                onFinalizeStopOrder = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RouteSearchOverlayDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(modifier = Modifier.background(NavBeamTheme.colors.bg0)) {
            RouteSearchOverlay(
                stops = listOf(
                    RouteStop(
                        location = SharedLocation(
                            name = "Club 46 Pitstop",
                            lat = 11.98,
                            lng = 75.38,
                        )
                    )
                ),
                activeStopIndex = null,
                searchQuery = "",
                predictions = emptyList(),
                searchError = null,
                onSearchQueryChange = {},
                onClearSearch = {},
                onSelectPrediction = {},
                onSelectStop = {},
                onAddStop = {},
                onRemoveStop = {},
                onMoveStop = { _, _ -> },
                onFinalizeStopOrder = {},
            )
        }
    }
}
