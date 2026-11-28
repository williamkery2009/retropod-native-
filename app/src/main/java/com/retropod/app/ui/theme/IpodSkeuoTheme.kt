package com.retropod.app.ui.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Authentic Apple iPod touch (iOS 6 skeuomorphic era) metallic gradients,
 * engraved typography shadows, brushed-metal grain, and pinstripe textures.
 */
object IpodSkeuoColors {
    val GlossyHeaderBrush = Brush.verticalGradient(
        0.00f to Color(0xFF6B707A),
        0.04f to Color(0xFF565B64),
        0.49f to Color(0xFF2D3138),
        0.50f to Color(0xFF17191D),
        0.96f to Color(0xFF101215),
        1.00f to Color(0xFF07080A)
    )

    val SilverNavBarBrush = Brush.verticalGradient(
        0.00f to Color(0xFFFAFBFC),
        0.05f to Color(0xFFECEFF3),
        0.49f to Color(0xFFD0D5DD),
        0.50f to Color(0xFFC2C7D0),
        0.96f to Color(0xFFA9B0BB),
        1.00f to Color(0xFF8C929D)
    )

    val DarkDockBrush = Brush.verticalGradient(
        0.00f to Color(0xFF494E58),
        0.03f to Color(0xFF393E46),
        0.48f to Color(0xFF1E2126),
        0.50f to Color(0xFF101215),
        1.00f to Color(0xFF060709)
    )

    val AquaProgressBrush = Brush.verticalGradient(
        0.00f to Color(0xFFA6DCFF),
        0.45f to Color(0xFF2A85EB),
        0.52f to Color(0xFF1A69C7),
        1.00f to Color(0xFF124B96)
    )

    val TabBarBrush = Brush.verticalGradient(
        0.00f to Color(0xFF464B54),
        0.03f to Color(0xFF343840),
        0.49f to Color(0xFF1B1D22),
        0.50f to Color(0xFF0D0E10),
        1.00f to Color(0xFF040506)
    )

    val GlossyButtonBrush = Brush.verticalGradient(
        0.00f to Color(0xFF646A75),
        0.48f to Color(0xFF3A3E46),
        0.50f to Color(0xFF24272D),
        1.00f to Color(0xFF1B1E23)
    )

    val ActiveTabGlow = Color(0xFF4FB3FF)
    val OfflineGreen = Color(0xFF4CD964)
    val ListBackground = Color(0xFFF3F4F7)
    val ListDivider = Color(0xFFD2D6DE)
    val BevelHighlight = Color(0x55FFFFFF)
    val TextPrimaryDark = Color(0xFFFFFFFF)
    val TextSecondaryDark = Color(0xFFB5BAC4)
    val TextPrimaryLight = Color(0xFF1B1E23)
    val TextSecondaryLight = Color(0xFF676D78)

    /** Classic iOS 6 dark-bar engraved text style (1px dark shadow above) */
    fun engravedOnDark(
        size: TextUnit = 14.sp,
        weight: FontWeight = FontWeight.Bold,
        color: Color = TextPrimaryDark,
    ) = TextStyle(
        color = color,
        fontSize = size,
        fontWeight = weight,
        letterSpacing = (-0.2).sp,
        shadow = Shadow(
            color = Color(0xCC000000),
            offset = Offset(0f, -1.5f),
            blurRadius = 1f
        )
    )

    /** Classic iOS 6 silver-bar stamped text style (1px white highlight below) */
    fun engravedOnSilver(
        size: TextUnit = 18.sp,
        weight: FontWeight = FontWeight.Bold,
        color: Color = Color(0xFF2B3038),
    ) = TextStyle(
        color = color,
        fontSize = size,
        fontWeight = weight,
        letterSpacing = (-0.3).sp,
        shadow = Shadow(
            color = Color(0xCCFFFFFF),
            offset = Offset(0f, 1.5f),
            blurRadius = 0.5f
        )
    )
}

/**
 * Draws subtle horizontal brushed-aluminum micro-lines over metallic surfaces.
 */
fun Modifier.brushedMetalOverlay(alpha: Float = 0.045f): Modifier = this.drawBehind {
    val stepPx = 2.dp.toPx()
    var y = 0f
    var toggle = false
    while (y < size.height) {
        drawLine(
            color = if (toggle) Color.White.copy(alpha = alpha) else Color.Black.copy(alpha = alpha * 0.8f),
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1f
        )
        y += stepPx
        toggle = !toggle
    }
}

/**
 * Draws classic iOS 6 vertical pinstripes behind grouped library screens.
 */
fun Modifier.ios6PinstripeBackground(): Modifier = this.drawBehind {
    drawRect(Color(0xFFE7EBF0))
    val stripeWidth = 4.dp.toPx()
    var x = 0f
    while (x < size.width) {
        drawLine(
            color = Color(0x0D2C3A4E),
            start = Offset(x, 0f),
            end = Offset(x, size.height),
            strokeWidth = 1.dp.toPx()
        )
        x += stripeWidth
    }
}
