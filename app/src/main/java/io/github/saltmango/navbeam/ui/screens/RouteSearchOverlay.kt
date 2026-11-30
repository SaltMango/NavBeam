package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.nav.data.PlacePrediction
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.NavBeamCard
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.components.RouteActiveMapChip
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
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
    mapProviderMode: MapProviderMode?,
    onOpenMapProviderSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (stops.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(CircleShape)
                    .background(colors.bg1)
                    .border(1.dp, colors.line3, CircleShape)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.Search, null, tint = colors.textLo, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))

                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search for a place...",
                                color = colors.textLo,
                                fontSize = 14.sp,
                                fontFamily = GeistFamily,
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            textStyle = TextStyle(
                                color = colors.textHi,
                                fontSize = 14.sp,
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
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (searchQuery.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = NavBeamIcons.X,
                            contentDescription = "Clear search",
                            tint = colors.textLo,
                            modifier = Modifier
                                .size(18.dp)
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

            NavBeamCard(
                modifier = Modifier.fillMaxWidth(),
                padding = 8.dp,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    stops.forEachIndexed { index, stop ->
                        val isDragging = draggedIndex == index
                        val itemOffset = if (isDragging) dragOffset else 0f

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .offset(y = with(LocalDensity.current) { itemOffset.toDp() })
                                .background(if (isDragging) colors.surf2 else Color.Transparent),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(if (index == 0) colors.primary else colors.alert),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = ('A' + index).toString(),
                                    color = colors.onPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = GeistMonoFamily,
                                )
                            }
                            Spacer(Modifier.width(8.dp))

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(
                                        1.dp,
                                        if (activeStopIndex == index) colors.primary else colors.line3,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .background(colors.surf1)
                                    .clickable {
                                        onSelectStop(index)
                                        onSearchQueryChange(stop.location?.name ?: "")
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (activeStopIndex == index) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Box(modifier = Modifier.weight(1f)) {
                                            if (searchQuery.isEmpty()) {
                                                Text(
                                                    text = "Type location...",
                                                    color = colors.textLo,
                                                    fontSize = 13.5.sp,
                                                    fontFamily = GeistFamily,
                                                )
                                            }
                                            BasicTextField(
                                                value = searchQuery,
                                                onValueChange = onSearchQueryChange,
                                                textStyle = TextStyle(
                                                    color = colors.textHi,
                                                    fontSize = 13.5.sp,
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
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                        if (searchQuery.isNotEmpty()) {
                                            Icon(
                                                imageVector = NavBeamIcons.X,
                                                contentDescription = "Clear search",
                                                tint = colors.textLo,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clickable(onClick = onClearSearch),
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        text = stop.location?.name ?: "Choose stop...",
                                        color = if (stop.location != null) colors.textHi else colors.textLo,
                                        fontSize = 13.5.sp,
                                        fontFamily = GeistFamily,
                                        maxLines = 1,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }

                            Spacer(Modifier.width(8.dp))

                            Icon(
                                imageVector = NavBeamIcons.X,
                                contentDescription = "Delete stop",
                                tint = colors.textLo,
                                modifier = Modifier
                                    .size(20.dp)
                                    .clickable { onRemoveStop(index) },
                            )
                            Spacer(Modifier.width(8.dp))

                            if (stops.size > 1) {
                                val currentIndex = rememberUpdatedState(index)
                                Icon(
                                    imageVector = Icons.Outlined.Menu,
                                    contentDescription = "Drag to reorder",
                                    tint = colors.textLo,
                                    modifier = Modifier
                                        .size(22.dp)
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
                                                    val threshold = 58.dp.toPx()
                                                    val targetIndex = when {
                                                        dragOffset > threshold -> idx + 1
                                                        dragOffset < -threshold -> idx - 1
                                                        else -> null
                                                    }
                                                    if (targetIndex != null && targetIndex in stops.indices) {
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
                                )
                            }
                        }
                    }

                    if (stops.size < 5) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onAddStop)
                                .padding(vertical = 4.dp, horizontal = 4.dp),
                        ) {
                            Icon(
                                imageVector = NavBeamIcons.Plus,
                                contentDescription = "Add stop",
                                tint = colors.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Add stop",
                                color = colors.primary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = GeistFamily,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        RouteActiveMapChip(
            selectedMode = mapProviderMode,
            onClick = onOpenMapProviderSheet,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )

        if (predictions.isNotEmpty() || searchError != null) {
            Spacer(Modifier.height(8.dp))
            NavBeamCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp),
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

@Preview(showBackground = true)
@Composable
private fun RouteSearchOverlayLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(modifier = Modifier.background(NavBeamTheme.colors.surf1)) {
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
                mapProviderMode = MapProviderMode.DIRECTIONS,
                onOpenMapProviderSheet = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RouteSearchOverlayDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(modifier = Modifier.background(NavBeamTheme.colors.surf1)) {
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
                mapProviderMode = MapProviderMode.OSM,
                onOpenMapProviderSheet = {},
            )
        }
    }
}
