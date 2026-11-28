package com.retropod.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retropod.app.ui.theme.IpodSkeuoColors
import com.retropod.app.ui.theme.brushedMetalOverlay

/**
 * Authentic iOS 6 pointed left-arrow back button silhouette.
 */
private val Ios6BackArrowShape = GenericShape { size, _ ->
    val tipW = size.height * 0.34f
    val r = size.height * 0.18f
    moveTo(0f, size.height / 2f)
    lineTo(tipW, 0f)
    lineTo(size.width - r, 0f)
    quadraticTo(size.width, 0f, size.width, r)
    lineTo(size.width, size.height - r)
    quadraticTo(size.width, size.height, size.width - r, size.height)
    lineTo(tipW, size.height)
    close()
}

@Composable
fun IpodHeaderBar(
    title: String,
    artist: String,
    trackCounter: String,
    isOffline: Boolean,
    isFlipped: Boolean,
    onBack: () -> Unit,
    onToggleFlip: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(IpodSkeuoColors.GlossyHeaderBrush)
            .brushedMetalOverlay(0.03f)
            .statusBarsPadding()
            .height(54.dp)
            .drawBehind {
                // Top specular glass seam & bottom dark divider
                drawLine(Color(0x55FFFFFF), Offset(0f, 0f), Offset(size.width, 0f), 1.5f)
                drawLine(Color(0xEE000000), Offset(0f, size.height), Offset(size.width, size.height), 2f)
            }
            .padding(horizontal = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Iconic iOS 6 pointed glossy back button
            Box(
                modifier = Modifier
                    .height(30.dp)
                    .clip(Ios6BackArrowShape)
                    .background(IpodSkeuoColors.GlossyButtonBrush)
                    .border(1.dp, Color(0x66FFFFFF), Ios6BackArrowShape)
                    .clickable(onClick = onBack)
                    .padding(start = 15.dp, end = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Music",
                    style = IpodSkeuoColors.engravedOnDark(size = 12.sp, weight = FontWeight.Bold)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = IpodSkeuoColors.engravedOnDark(size = 14.sp, weight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isOffline) {
                        Spacer(Modifier.width(5.dp))
                        Icon(
                            Icons.Default.OfflinePin,
                            contentDescription = "Offline Cached",
                            tint = IpodSkeuoColors.OfflineGreen,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Text(
                    text = if (trackCounter.isNotEmpty()) "$artist  •  $trackCounter" else artist,
                    style = IpodSkeuoColors.engravedOnDark(
                        size = 11.sp,
                        weight = FontWeight.Medium,
                        color = IpodSkeuoColors.TextSecondaryDark
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Glossy beveled info/flip button
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(IpodSkeuoColors.GlossyButtonBrush)
                    .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(6.dp))
                    .clickable(onClick = onToggleFlip),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isFlipped) Icons.Default.Album else Icons.Default.Lyrics,
                    contentDescription = "Toggle Flip View",
                    tint = if (isFlipped) IpodSkeuoColors.ActiveTabGlow else Color.White,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}
