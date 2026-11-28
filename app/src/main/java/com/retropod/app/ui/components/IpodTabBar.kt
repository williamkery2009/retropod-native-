package com.retropod.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retropod.app.ui.theme.IpodSkeuoColors

enum class IpodTab(val label: String, val icon: ImageVector) {
    PLAYLISTS("Playlists", Icons.Default.QueueMusic),
    ARTISTS("Artists", Icons.Default.Person),
    SONGS("Songs", Icons.Default.MusicNote),
    DOWNLOADS("Downloads", Icons.Default.DownloadDone),
    SEARCH("Search", Icons.Default.Search),
}

@Composable
fun IpodTabBar(
    selectedTab: IpodTab,
    onSelectTab: (IpodTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(IpodSkeuoColors.TabBarBrush)
            .border(0.5.dp, Color(0x44FFFFFF))
            .navigationBarsPadding()
            .height(56.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IpodTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (selected) Color(0x28FFFFFF) else Color.Transparent)
                    .clickable { onSelectTab(tab) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tab.label,
                    tint = if (selected) IpodSkeuoColors.ActiveTabGlow else Color(0xFF9EA4AE),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = tab.label,
                    color = if (selected) Color.White else Color(0xFF9EA4AE),
                    fontSize = 10.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}
