package com.retropod.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retropod.app.ui.components.*
import com.retropod.app.ui.theme.IpodSkeuoColors
import com.retropod.app.ui.theme.brushedMetalOverlay
import uniffi.music_core.PlaybackState
import uniffi.music_core.PlayerStatus
import uniffi.music_core.RepeatMode
import uniffi.music_core.SyncedLyrics
import uniffi.music_core.Track

@Composable
fun NowPlayingScreen(
    state: PlaybackState,
    lyrics: SyncedLyrics?,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onDownloadCurrent: (Track) -> Unit,
) {
    // 3D Album Art Flip reveals the iPod Tracklist; Lyrics toggle opens the full Apple Music Lyrics panel
    var flippedToTracklist by remember { mutableStateOf(false) }
    var showAppleMusicLyrics by remember { mutableStateOf(false) }
    val track = state.currentTrack
    val trackCounter = if (state.queue.isNotEmpty()) {
        "${state.queueIndex.toInt() + 1} of ${state.queue.size}"
    } else ""

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        IpodHeaderBar(
            title = track?.title ?: "Not Playing",
            artist = track?.artist ?: "RetroPod",
            trackCounter = trackCounter,
            isOffline = state.isOfflineSource,
            isFlipped = showAppleMusicLyrics,
            onBack = onBack,
            onToggleFlip = { showAppleMusicLyrics = !showAppleMusicLyrics }
        )

        // Center Stage: Full Apple Music Lyrics Panel OR Classic iPod 3D Flip Album Art / Tracklist
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (!showAppleMusicLyrics) {
                Column(Modifier.fillMaxSize()) {
                    // Subtle Shuffle / Repeat / Offline Action Strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF121418))
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onCycleRepeat, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = if (state.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                contentDescription = "Repeat",
                                tint = if (state.repeatMode != RepeatMode.OFF) IpodSkeuoColors.ActiveTabGlow else Color(0xFF8C929C),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        if (track != null && !state.isOfflineSource) {
                            Row(
                                modifier = Modifier.clickable { onDownloadCurrent(track) },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Download, null, tint = Color(0xFF8C929C), modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Save Offline", color = Color(0xFF8C929C), fontSize = 11.sp)
                            }
                        } else if (state.isOfflineSource) {
                            Text("Lossless / Local Cache", color = IpodSkeuoColors.OfflineGreen, fontSize = 11.sp)
                        }

                        IconButton(onClick = onToggleShuffle, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.Default.Shuffle,
                                contentDescription = "Shuffle",
                                tint = if (state.shuffleEnabled) IpodSkeuoColors.ActiveTabGlow else Color(0xFF8C929C),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // 3D Flip Album Art <-> Up-Next Tracklist
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        FlipAlbumArt(
                            artworkUrl = track?.thumbnailUrl.orEmpty(),
                            localArtworkPath = track?.localArtworkPath,
                            isFlipped = flippedToTracklist,
                            onFlipToggle = { flippedToTracklist = !flippedToTracklist },
                            backContent = {
                                Column(Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(Color(0xFF1A1D22))
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Up Next (${state.queue.size})",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Row(
                                            modifier = Modifier.clickable { showAppleMusicLyrics = true },
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Default.Lyrics, null, tint = IpodSkeuoColors.ActiveTabGlow, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Lyrics", color = IpodSkeuoColors.ActiveTabGlow, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    LazyColumn(Modifier.fillMaxSize()) {
                                        itemsIndexed(state.queue) { idx, item ->
                                            val isCurrent = idx == state.queueIndex.toInt()
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(if (isCurrent) Color(0x224FB3FF) else Color.Transparent)
                                                    .clickable { onSelectQueueIndex(idx) }
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "${idx + 1}.",
                                                    color = Color(0xFF8C929C),
                                                    fontSize = 12.sp,
                                                    modifier = Modifier.width(24.dp)
                                                )
                                                Text(
                                                    text = item.title,
                                                    color = if (isCurrent) IpodSkeuoColors.ActiveTabGlow else Color.White,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = formatDuration(item.durationMs.toLong()),
                                                    color = Color(0xFF8C929C),
                                                    fontSize = 11.sp
                                                )
                                            }
                                            HorizontalDivider(color = Color(0x22FFFFFF))
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }

            // Full-bleed Apple Music Lyrics Panel Overlay
            androidx.compose.animation.AnimatedVisibility(
                visible = showAppleMusicLyrics,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                WordLyricsView(
                    lyrics = lyrics,
                    positionMs = state.positionMs.toLong(),
                    artworkUrl = track?.thumbnailUrl.orEmpty(),
                    localArtworkPath = track?.localArtworkPath,
                    onSeekToLine = onSeek,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Tactile Haptic Scrubber
        TactileScrubber(
            positionMs = state.positionMs.toLong(),
            durationMs = state.durationMs.toLong(),
            onSeek = onSeek
        )

        // Classic Dark Metallic Transport & Volume Dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(IpodSkeuoColors.DarkDockBrush)
                .brushedMetalOverlay(0.03f)
                .drawBehind {
                    drawLine(Color(0x44FFFFFF), Offset(0f, 0f), Offset(size.width, 0f), 1.5f)
                }
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                EmbossedTransportButton(type = TransportIcon.PREV, onClick = onPrev)
                EmbossedTransportButton(
                    type = if (state.status == PlayerStatus.PLAYING) TransportIcon.PAUSE else TransportIcon.PLAY,
                    onClick = onPlayPause,
                    isPrimary = true
                )
                EmbossedTransportButton(type = TransportIcon.NEXT, onClick = onNext)
            }

            Spacer(Modifier.height(10.dp))
            MetallicVolumeSlider(volume = state.volume, onVolumeChange = onVolumeChange)
        }
    }
}

private enum class TransportIcon { PREV, PLAY, PAUSE, NEXT }

@Composable
private fun EmbossedTransportButton(
    type: TransportIcon,
    onClick: () -> Unit,
    isPrimary: Boolean = false,
) {
    val boxSize = if (isPrimary) 52.dp else 44.dp
    Box(
        modifier = Modifier
            .size(boxSize)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(if (isPrimary) 30.dp else 26.dp)) {
            val w = size.width
            val h = size.height
            val metallicFill = Brush.verticalGradient(
                0.0f to Color(0xFFFFFFFF),
                0.55f to Color(0xFFD5DAE2),
                1.0f to Color(0xFF9EA5B0)
            )
            val shadowColor = Color(0xCC000000)

            fun drawGlyph(dy: Float, brush: Brush? = null, solid: Color? = null) {
                when (type) {
                    TransportIcon.PLAY -> {
                        val p = Path().apply {
                            moveTo(w * 0.16f, h * 0.08f + dy)
                            lineTo(w * 0.90f, h * 0.50f + dy)
                            lineTo(w * 0.16f, h * 0.92f + dy)
                            close()
                        }
                        if (brush != null) drawPath(p, brush) else drawPath(p, solid!!)
                    }
                    TransportIcon.PAUSE -> {
                        val barW = w * 0.28f
                        val r = CornerRadius(2.dp.toPx())
                        if (brush != null) {
                            drawRoundRect(brush, Offset(w * 0.14f, h * 0.10f + dy), Size(barW, h * 0.80f), r)
                            drawRoundRect(brush, Offset(w * 0.58f, h * 0.10f + dy), Size(barW, h * 0.80f), r)
                        } else {
                            drawRoundRect(solid!!, Offset(w * 0.14f, h * 0.10f + dy), Size(barW, h * 0.80f), r)
                            drawRoundRect(solid, Offset(w * 0.58f, h * 0.10f + dy), Size(barW, h * 0.80f), r)
                        }
                    }
                    TransportIcon.PREV -> {
                        val p1 = Path().apply {
                            moveTo(w * 0.50f, h * 0.14f + dy)
                            lineTo(w * 0.04f, h * 0.50f + dy)
                            lineTo(w * 0.50f, h * 0.86f + dy)
                            close()
                        }
                        val p2 = Path().apply {
                            moveTo(w * 0.94f, h * 0.14f + dy)
                            lineTo(w * 0.48f, h * 0.50f + dy)
                            lineTo(w * 0.94f, h * 0.86f + dy)
                            close()
                        }
                        if (brush != null) { drawPath(p1, brush); drawPath(p2, brush) }
                        else { drawPath(p1, solid!!); drawPath(p2, solid) }
                    }
                    TransportIcon.NEXT -> {
                        val p1 = Path().apply {
                            moveTo(w * 0.06f, h * 0.14f + dy)
                            lineTo(w * 0.52f, h * 0.50f + dy)
                            lineTo(w * 0.06f, h * 0.86f + dy)
                            close()
                        }
                        val p2 = Path().apply {
                            moveTo(w * 0.50f, h * 0.14f + dy)
                            lineTo(w * 0.96f, h * 0.50f + dy)
                            lineTo(w * 0.50f, h * 0.86f + dy)
                            close()
                        }
                        if (brush != null) { drawPath(p1, brush); drawPath(p2, brush) }
                        else { drawPath(p1, solid!!); drawPath(p2, solid) }
                    }
                }
            }

            drawGlyph(dy = -1.5f, solid = shadowColor)
            drawGlyph(dy = 0f, brush = metallicFill)
        }
    }
}
