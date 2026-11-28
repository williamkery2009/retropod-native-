package com.retropod.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.retropod.app.ui.theme.IpodSkeuoColors

@Composable
fun MetallicVolumeSlider(
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Default.VolumeDown,
            contentDescription = null,
            tint = Color(0xFFB4BAC4),
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(28.dp)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        onVolumeChange((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                }
        ) {
            val h = 7.dp.toPx()
            val y = (size.height - h) / 2f

            // Bottom highlight rim
            drawRoundRect(
                color = Color(0x33FFFFFF),
                topLeft = Offset(0f, y + 1.dp.toPx()),
                size = Size(size.width, h),
                cornerRadius = CornerRadius(h / 2f)
            )
            // Recessed trough
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(Color(0xFF060709), Color(0xFF282C33), Color(0xFF3A3F48))),
                topLeft = Offset(0f, y),
                size = Size(size.width, h),
                cornerRadius = CornerRadius(h / 2f)
            )
            val fillW = size.width * volume.coerceIn(0f, 1f)
            if (fillW > 1f) {
                drawRoundRect(
                    brush = IpodSkeuoColors.AquaProgressBrush,
                    topLeft = Offset(0f, y),
                    size = Size(fillW, h),
                    cornerRadius = CornerRadius(h / 2f)
                )
            }
            val r = 10.5.dp.toPx()
            val cx = fillW.coerceIn(r, size.width - r)
            drawIos6ChromeKnob(center = Offset(cx, size.height / 2f), radius = r)
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            Icons.Default.VolumeUp,
            contentDescription = null,
            tint = Color(0xFFB4BAC4),
            modifier = Modifier.size(18.dp)
        )
    }
}
