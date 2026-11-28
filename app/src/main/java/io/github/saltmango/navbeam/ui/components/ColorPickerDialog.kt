package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme

@Composable
fun ColorWheelPicker(
    selectedColorHex: String,
    onColorSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val wheelColors = listOf(
        Color(0xFFFF0000),
        Color(0xFFFFFF00),
        Color(0xFF00FF00),
        Color(0xFF00FFFF),
        Color(0xFF0000FF),
        Color(0xFFFF00FF),
        Color(0xFFFF0000),
    )

    val sweepShader = remember { Brush.sweepGradient(wheelColors) }
    var wheelSize by remember { mutableStateOf(IntSize.Zero) }

    val hsv = remember(selectedColorHex) {
        val parsed = try {
            android.graphics.Color.parseColor(selectedColorHex)
        } catch (_: Exception) {
            android.graphics.Color.BLUE
        }
        FloatArray(3).also { android.graphics.Color.colorToHSV(parsed, it) }
    }

    val hue = hsv[0]
    val saturation = hsv[1]
    val currentOnColorSelected by rememberUpdatedState(onColorSelected)

    fun updateColorAt(offset: Offset) {
        val centerX = wheelSize.width / 2f
        val centerY = wheelSize.height / 2f
        val dx = offset.x - centerX
        val dy = offset.y - centerY
        val radius = minOf(centerX, centerY)
        if (radius > 0) {
            val dist = kotlin.math.hypot(dx, dy)
            var angle = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
            if (angle < 0) angle += 360f
            val sat = (dist / radius).coerceIn(0f, 1f)
            val colorInt = android.graphics.Color.HSVToColor(floatArrayOf(angle, sat, 1f))
            currentOnColorSelected(String.format("#%06X", 0xFFFFFF and colorInt))
        }
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { updateColorAt(it) },
                    onDrag = { change, _ ->
                        change.consume()
                        updateColorAt(change.position)
                    },
                )
            }
            .pointerInput(Unit) {
                detectTapGestures { updateColorAt(it) }
            }
            .onGloballyPositioned { wheelSize = it.size },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            val centerOffset = Offset(size.width / 2f, size.height / 2f)

            drawCircle(brush = sweepShader, radius = radius, center = centerOffset)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White, Color.Transparent),
                    center = centerOffset,
                    radius = radius,
                ),
                radius = radius,
                center = centerOffset,
            )

            val angleRad = Math.toRadians(hue.toDouble())
            val handleRadius = radius * saturation
            val handleX = centerOffset.x + (handleRadius * kotlin.math.cos(angleRad)).toFloat()
            val handleY = centerOffset.y + (handleRadius * kotlin.math.sin(angleRad)).toFloat()

            drawCircle(
                color = Color.Black,
                radius = 12.dp.toPx(),
                center = Offset(handleX, handleY),
                style = Stroke(width = 2.dp.toPx()),
            )
            drawCircle(
                color = Color.White,
                radius = 10.dp.toPx(),
                center = Offset(handleX, handleY),
                style = Stroke(width = 2.dp.toPx()),
            )
            val selectedColor = try {
                Color(android.graphics.Color.parseColor(selectedColorHex))
            } catch (_: Exception) {
                Color.Blue
            }
            drawCircle(
                color = selectedColor,
                radius = 8.dp.toPx(),
                center = Offset(handleX, handleY),
            )
        }
    }
}

@Composable
fun ColorPickerDialog(
    initialColorHex: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var tempColor by remember { mutableStateOf(initialColorHex) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Custom Route Color",
                color = colors.textHi,
                style = NavBeamTheme.typography.cardTitle,
            )
        },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                ColorWheelPicker(
                    selectedColorHex = tempColor,
                    onColorSelected = { tempColor = it },
                    modifier = Modifier.size(160.dp),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    NavBeamEyebrow("HEX Code")
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, colors.line3, RoundedCornerShape(8.dp))
                            .background(colors.surf2)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        BasicTextField(
                            value = tempColor,
                            onValueChange = { tempColor = it },
                            textStyle = NavBeamTheme.typography.mono.copy(color = colors.textHi),
                            singleLine = true,
                            cursorBrush = SolidColor(colors.primary),
                        )
                    }

                    val previewColor = remember(tempColor) {
                        try {
                            Color(android.graphics.Color.parseColor(tempColor))
                        } catch (_: Exception) {
                            colors.offline
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(previewColor)
                            .border(1.5.dp, colors.line3, RoundedCornerShape(8.dp)),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(tempColor) }) {
                Text("OK", color = colors.primary, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
        containerColor = colors.surf1,
    )
}
