package com.retropod.app.ui.components

import android.os.Build
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import uniffi.music_core.LyricLine
import uniffi.music_core.SyncedLyrics
import java.io.File

/**
 * Apple Music–grade real-time word/syllable-synced lyrics panel:
 * - Living blurred album-art backdrop with top & bottom edge-fade mask
 * - Left-aligned primary (`v1`), right-aligned duet (`v2`), and subtle italic background (`bg`) vocals
 * - Smooth 60Hz syllable illumination with soft glow and spring-lifted active line
 * - Depth blur on inactive lines (Android 12+)
 * - Pulsing 3-dot instrumental interlude indicator (`• • •`) during gaps >= 3.5s
 * - Tap any line to seek immediately
 */
@Composable
fun WordLyricsView(
    lyrics: SyncedLyrics?,
    positionMs: Long,
    artworkUrl: String = "",
    localArtworkPath: String? = null,
    onSeekToLine: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val artModel: Any = localArtworkPath?.let { File(it) }?.takeIf { it.exists() } ?: artworkUrl

    Box(modifier = modifier.fillMaxSize()) {
        // 1. Dynamic Apple Music blurred album-art color mesh backdrop
        if (artModel.toString().isNotEmpty()) {
            AsyncImage(
                model = artModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { scaleX = 1.35f; scaleY = 1.35f; alpha = 0.55f }
                    .then(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(64.dp) else Modifier)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0xBB0A0B0F),
                        0.5f to Color(0x880E1016),
                        1.0f to Color(0xCC07080B)
                    )
                )
        )

        if (lyrics == null || lyrics.lines.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "No synced lyrics available",
                    color = Color(0x99FFFFFF),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            return
        }

        val listState = rememberLazyListState()
        val activeIndex = remember(positionMs, lyrics) {
            lyrics.lines.indexOfLast { positionMs >= it.startMs.toLong() }.coerceAtLeast(-1)
        }

        // Auto-center active lyric line smoothly
        LaunchedEffect(activeIndex) {
            if (activeIndex >= 0) {
                listState.animateScrollToItem(
                    index = (activeIndex - 1).coerceAtLeast(0),
                    scrollOffset = -40
                )
            }
        }

        // 2. Scrollable Apple Music Lyrics List with seamless top/bottom alpha feathering
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 72.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            0.12f to Color.Black,
                            0.85f to Color.Black,
                            1.00f to Color.Transparent
                        ),
                        blendMode = BlendMode.DstIn
                    )
                }
        ) {
            // Intro instrumental dots if first vocal starts >= 3.5s in
            val firstStart = lyrics.lines.first().startMs.toLong()
            if (firstStart >= 3500L && positionMs < firstStart) {
                item(key = "intro_dots") {
                    InstrumentalPulseDots(
                        progress = (positionMs.toFloat() / firstStart.toFloat()).coerceIn(0f, 1f),
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
            }

            itemsIndexed(lyrics.lines, key = { idx, l -> "${idx}_${l.startMs}" }) { idx, line ->
                val isActive = idx == activeIndex && positionMs <= line.endMs.toLong() + 250L
                val isPast = idx < activeIndex || (idx == activeIndex && positionMs > line.endMs.toLong() + 250L)

                Column(modifier = Modifier.fillMaxWidth()) {
                    AppleMusicLyricRow(
                        line = line,
                        isActive = isActive,
                        isPast = isPast,
                        positionMs = positionMs,
                        onClick = { onSeekToLine(line.startMs.toLong()) }
                    )

                    // Show Apple Music pulsing 3-dot interlude between lines separated by >= 3.5s
                    val nextLine = lyrics.lines.getOrNull(idx + 1)
                    if (nextLine != null) {
                        val gapStart = line.endMs.toLong()
                        val gapEnd = nextLine.startMs.toLong()
                        val gapDur = gapEnd - gapStart
                        if (gapDur >= 3500L && positionMs in gapStart until gapEnd) {
                            Spacer(Modifier.height(18.dp))
                            InstrumentalPulseDots(
                                progress = ((positionMs - gapStart).toFloat() / gapDur.toFloat()).coerceIn(0f, 1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppleMusicLyricRow(
    line: LyricLine,
    isActive: Boolean,
    isPast: Boolean,
    positionMs: Long,
    onClick: () -> Unit,
) {
    val isRightDuet = line.vocalist == "v2"
    val isBackground = line.vocalist == "bg"

    val scale by animateFloatAsState(
        targetValue = if (isActive) 1.03f else 0.97f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "am_line_scale"
    )
    val liftY by animateFloatAsState(
        targetValue = if (isActive) -3f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "am_line_lift"
    )
    val blurRadius by animateDpAsState(
        targetValue = if (isActive) 0.dp else 1.4.dp,
        animationSpec = tween(durationMillis = 260),
        label = "am_depth_blur"
    )

    val styled = buildAnnotatedString {
        if (line.words.isEmpty()) {
            val baseColor = when {
                isActive -> Color.White
                isPast -> Color(0x55FFFFFF)
                else -> Color(0x45FFFFFF)
            }
            withStyle(
                SpanStyle(
                    color = baseColor,
                    fontWeight = FontWeight.Bold,
                    fontStyle = if (isBackground) FontStyle.Italic else FontStyle.Normal,
                    shadow = if (isActive) Shadow(Color(0x66FFFFFF), Offset.Zero, 10f) else null
                )
            ) {
                append(line.text)
            }
        } else {
            line.words.forEach { word ->
                val start = word.startMs.toLong()
                val end = word.endMs.toLong().coerceAtLeast(start + 1L)
                val progress = ((positionMs - start).toFloat() / (end - start).toFloat()).coerceIn(0f, 1f)

                val wordColor = when {
                    isPast -> Color(0x55FFFFFF)
                    !isActive -> Color(0x44FFFFFF)
                    progress <= 0f -> Color(0x52FFFFFF)
                    progress < 1f -> lerp(Color(0x70FFFFFF), Color.White, progress)
                    else -> Color.White
                }
                val wordGlow = if (isActive && progress > 0.02f) {
                    Shadow(
                        color = Color.White.copy(alpha = 0.45f * progress),
                        offset = Offset.Zero,
                        blurRadius = 12f * progress
                    )
                } else null

                withStyle(
                    SpanStyle(
                        color = wordColor,
                        fontWeight = if (isBackground) FontWeight.SemiBold else FontWeight.ExtraBold,
                        fontStyle = if (isBackground) FontStyle.Italic else FontStyle.Normal,
                        shadow = wordGlow
                    )
                ) {
                    append(word.text)
                }
            }
        }
    }

    Text(
        text = styled,
        fontSize = when {
            isBackground -> 18.sp
            isActive -> 28.sp
            else -> 25.sp
        },
        lineHeight = if (isBackground) 24.sp else 35.sp,
        letterSpacing = (-0.5).sp,
        textAlign = if (isRightDuet) TextAlign.End else TextAlign.Start,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = liftY
                transformOrigin = TransformOrigin(if (isRightDuet) 1f else 0f, 0.5f)
            }
            .then(
                if (!isActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Modifier.blur(blurRadius)
                } else Modifier
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    )
}

/**
 * Apple Music's signature 3 pulsing dots shown during intros and instrumental breaks.
 */
@Composable
private fun InstrumentalPulseDots(
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "am_dots_pulse")
    val pulse by infinite.animateFloat(
        initialValue = 0.78f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "am_dot_scale"
    )

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) { idx ->
            val threshold = (idx + 1) / 3f
            val dotAlpha = when {
                progress >= threshold -> 0.95f
                progress >= threshold - 0.33f -> 0.45f + ((progress - (threshold - 0.33f)) / 0.33f) * 0.5f
                else -> 0.30f
            }
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .graphicsLayer {
                        val s = if (progress >= threshold - 0.33f) pulse else 0.9f
                        scaleX = s
                        scaleY = s
                    }
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = dotAlpha))
            )
        }
    }
}
