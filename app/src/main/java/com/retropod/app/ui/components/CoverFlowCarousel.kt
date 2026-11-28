package com.retropod.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.retropod.app.ui.theme.IpodSkeuoColors
import uniffi.music_core.Track
import java.io.File
import kotlin.math.abs

@Composable
fun CoverFlowCarousel(
    tracks: List<Track>,
    onSelectTrack: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tracks.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Download or search songs to browse Cover Flow",
                color = IpodSkeuoColors.TextSecondaryDark,
                fontSize = 14.sp
            )
        }
        return
    }

    val pagerState = rememberPagerState(pageCount = { tracks.size })
    val density = LocalDensity.current.density
    val activeTrack = tracks[pagerState.currentPage]

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 88.dp),
            pageSpacing = (-28).dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(290.dp)
        ) { page ->
            val track = tracks[page]
            val offset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
            val clamped = offset.coerceIn(-1f, 1f)
            val model: Any = track.localArtworkPath?.let { File(it) }?.takeIf { it.exists() }
                ?: track.thumbnailUrl

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .graphicsLayer {
                        rotationY = clamped * 48f
                        scaleX = 1f - abs(clamped) * 0.22f
                        scaleY = 1f - abs(clamped) * 0.22f
                        cameraDistance = 12f * density
                    }
                    .clickable { onSelectTrack(page) }
            ) {
                AsyncImage(
                    model = model,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(210.dp)
                        .background(Color(0xFF1A1C20))
                        .border(1.dp, Color(0x66FFFFFF))
                )
                AsyncImage(
                    model = model,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(210.dp)
                        .height(54.dp)
                        .graphicsLayer {
                            scaleY = -1f
                            alpha = 0.4f
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black),
                                blendMode = BlendMode.DstIn
                            )
                        }
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(
            text = activeTrack.title,
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Text(
            text = activeTrack.artist,
            color = IpodSkeuoColors.TextSecondaryDark,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
