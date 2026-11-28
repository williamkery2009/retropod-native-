package com.retropod.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBackIosNew
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retropod.app.ui.theme.IpodSkeuoColors
import com.retropod.app.ui.theme.ios6PinstripeBackground

@Composable
fun SettingsScreen(
    cacheSizeMb: Float,
    downloadedCount: Int,
    onScanDeviceMusic: () -> Unit,
    onClearCache: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .ios6PinstripeBackground()
    ) {
        SilverLibraryHeader(
            title = "Settings",
            leadingAction = {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBackIosNew, contentDescription = "Back", tint = Color(0xFF2B3038))
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsGroupCard(header = "LOCAL & LOSSLESS LIBRARY") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Scan Device Music Folder", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = IpodSkeuoColors.TextPrimaryLight)
                        Text("Indexes FLAC, MP3, M4A, WAV & embedded ELRC tags", fontSize = 12.sp, color = IpodSkeuoColors.TextSecondaryLight)
                    }
                    Button(
                        onClick = onScanDeviceMusic,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D74D6))
                    ) {
                        Icon(Icons.Default.LibraryMusic, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Scan")
                    }
                }
            }

            SettingsGroupCard(header = "OFFLINE CACHE & STORAGE") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Cached Tracks & Artwork", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = IpodSkeuoColors.TextPrimaryLight)
                        Text(
                            "$downloadedCount offline tracks  •  %.1f MB used".format(cacheSizeMb),
                            fontSize = 12.sp,
                            color = IpodSkeuoColors.TextSecondaryLight
                        )
                    }
                    OutlinedButton(onClick = onClearCache) {
                        Icon(Icons.Default.DeleteSweep, null, tint = Color(0xFFB33A3A), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear", color = Color(0xFFB33A3A))
                    }
                }
            }

            SettingsGroupCard(header = "AUDIO ENGINE") {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Rust Core (Symphonia + Rubato + AAudio)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = IpodSkeuoColors.TextPrimaryLight)
                    Text("Codecs: FLAC, ALAC, WAV, AAC/M4A, MP3, Vorbis, WebM", fontSize = 12.sp, color = IpodSkeuoColors.TextSecondaryLight)
                    Text("Lyrics: Embedded ELRC (v1/v2/bg), SRV3 XML, TTML, LRCLIB", fontSize = 12.sp, color = IpodSkeuoColors.TextSecondaryLight)
                }
            }
        }
    }
}

@Composable
private fun SettingsGroupCard(
    header: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column {
        Text(
            text = header,
            color = Color(0xFF4C5666),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            modifier = Modifier.padding(start = 8.dp, bottom = 6.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White)
                .border(1.dp, Color(0xFFBDC3CE), RoundedCornerShape(10.dp)),
            content = content
        )
    }
}
