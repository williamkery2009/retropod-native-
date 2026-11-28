package com.retropod.app.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retropod.app.ui.theme.IpodSkeuoColors

@Composable
fun TactileScrubber(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
) {
    val view = LocalView.current
    val safeDuration = durationMs.coerceAtLeast(1L)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    var lastTickStep by remember { mutableIntStateOf(-1) }

    val progress = dragFraction ?: (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val displayPos = (progress * safeDuration).toLong()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF14161A))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatDuration(displayPos),
            style = IpodSkeuoColors.engravedOnDark(size = 11.sp, weight = FontWeight.Bold)
        )
        Spacer(Modifier.width(10.dp))

        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(28.dp)
                .pointerInput(safeDuration) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            dragFraction?.let { onSeek((it * safeDuration).toLong()) }
                            dragFraction = null
                            lastTickStep = -1
                        },
                        onDragCancel = {
                            dragFraction = null
                            lastTickStep = -1
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val f = (change.position.x / size.width).coerceIn(0f, 1f)
                            dragFraction = f
                            val step = (f * 50).toInt()
                            if (step != lastTickStep) {
                                lastTickStep = step
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    )
                }
        ) {
            val trackH = 8.dp.toPx()
            val topY = (size.height - trackH) / 2f

            // Bottom bevel highlight beneath carved trough
            drawRoundRect(
                color = Color(0x33FFFFFF),
                topLeft = Offset(0f, topY + 1.dp.toPx()),
                size = Size(size.width, trackH),
                cornerRadius = CornerRadius(trackH / 2f)
            )
            // Recessed metallic trough
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(Color(0xFF060709), Color(0xFF282C33), Color(0xFF393E47))),
                topLeft = Offset(0f, topY),
                size = Size(size.width, trackH),
                cornerRadius = CornerRadius(trackH / 2f)
            )

            // Glossy iOS 6 aqua progress fill
            val fillW = size.width * progress
            if (fillW > 1f) {
                drawRoundRect(
                    brush = IpodSkeuoColors.AquaProgressBrush,
                    topLeft = Offset(0f, topY),
                    size = Size(fillW, trackH),
                    cornerRadius = CornerRadius(trackH / 2f)
                )
            }

            // Multi-layered 3D specular chrome knob
            val knobR = 10.dp.toPx()
            val cx = fillW.coerceIn(knobR, size.width - knobR)
            drawIos6ChromeKnob(center = Offset(cx, size.height / 2f), radius = knobR)
        }

        Spacer(Modifier.width(10.dp))
        Text(
            text = "-${formatDuration(safeDuration - displayPos)}",
            style = IpodSkeuoColors.engravedOnDark(size = 11.sp, weight = FontWeight.Bold)
        )
    }
}

/**
 * Shared multi-layered iOS 6 3D spun-chrome knob renderer with drop shadow,
 * dark rim, metallic dome, and top-left specular glint.
 */
fun DrawScope.drawIos6ChromeKnob(center: Offset, radius: Float) {
    // Soft ambient drop shadow
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xAA000000), Color.Transparent),
            center = Offset(center.x, center.y + radius * 0.28f),
            radius = radius * 1.35f
        ),
        radius = radius * 1.35f,
        center = Offset(center.x, center.y + radius * 0.25f)
    )
    // Metallic dome body
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFFFFFFFF), Color(0xFFD6DBE2), Color(0xFF8B919B), Color(0xFF636872)),
            center = Offset(center.x - radius * 0.25f, center.y - radius * 0.30f),
            radius = radius * 1.45f
        ),
        radius = radius,
        center = center
    )
    // Crisp dark outer rim
    drawCircle(
        color = Color(0xCC101216),
        radius = radius,
        center = center,
        style = Stroke(width = 1.2f)
    )
    // Inner machined bevel ring
    drawCircle(
        color = Color(0x88FFFFFF),
        radius = radius * 0.72f,
        center = center,
        style = Stroke(width = 1f)
    )
    // Subtle top-left specular dot
    drawCircle(
        color = Color(0xAAFFFFFF),
        radius = radius * 0.24f,
        center = Offset(center.x - radius * 0.26f, center.y - radius * 0.26f)
    )
}

fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}
