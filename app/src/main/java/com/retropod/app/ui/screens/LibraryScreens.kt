package com.retropod.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.retropod.app.ui.components.formatDuration
import com.retropod.app.ui.theme.IpodSkeuoColors
import com.retropod.app.ui.theme.brushedMetalOverlay
import com.retropod.app.ui.theme.ios6PinstripeBackground
import uniffi.music_core.Playlist
import uniffi.music_core.Track
import java.io.File

@Composable
fun SilverLibraryHeader(
    title: String,
    leadingAction: @Composable (() -> Unit)? = null,
    trailingAction: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(IpodSkeuoColors.SilverNavBarBrush)
            .brushedMetalOverlay(0.05f)
            .statusBarsPadding()
            .height(48.dp)
            .drawBehind {
                drawLine(Color(0xCCFFFFFF), Offset(0f, 0f), Offset(size.width, 0f), 1.5f)
                drawLine(Color(0xFF7B818C), Offset(0f, size.height), Offset(size.width, size.height), 2f)
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            leadingAction?.invoke()
            Text(
                text = title,
                style = IpodSkeuoColors.engravedOnSilver(size = 19.sp, weight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            trailingAction?.invoke()
        }
    }
}

@Composable
fun TrackListScreen(
    title: String,
    tracks: List<Track>,
    emptyMessage: String,
    onPlayAt: (Int) -> Unit,
    onDownload: ((Track) -> Unit)? = null,
    onDelete: ((Track) -> Unit)? = null,
    onAddToPlaylist: ((Track) -> Unit)? = null,
    onOpenCoverFlow: (() -> Unit)? = null,
    extraHeaderAction: (@Composable () -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .ios6PinstripeBackground()
    ) {
        SilverLibraryHeader(
            title = title,
            leadingAction = onBack?.let { cb ->
                {
                    IconButton(onClick = cb) {
                        Icon(Icons.Default.ArrowBackIosNew, contentDescription = "Back", tint = Color(0xFF2B3038))
                    }
                }
            },
            trailingAction = {
                extraHeaderAction?.invoke()
                onOpenCoverFlow?.let { cb ->
                    IconButton(onClick = cb) {
                        Icon(Icons.Default.ViewCarousel, contentDescription = "Cover Flow", tint = Color(0xFF2B3038))
                    }
                }
            }
        )
        if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(emptyMessage, color = IpodSkeuoColors.TextSecondaryLight, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(IpodSkeuoColors.ListBackground)
            ) {
                itemsIndexed(tracks, key = { _, t -> t.id }) { idx, track ->
                    ClassicTrackRow(
                        track = track,
                        onClick = { onPlayAt(idx) },
                        onDownload = onDownload?.let { fn -> { fn(track) } },
                        onDelete = onDelete?.let { fn -> { fn(track) } },
                        onAddToPlaylist = onAddToPlaylist?.let { fn -> { fn(track) } }
                    )
                    HorizontalDivider(color = IpodSkeuoColors.ListDivider, thickness = 0.7.dp)
                }
            }
        }
    }
}

@Composable
fun SearchScreen(
    results: List<Track>,
    isSearching: Boolean,
    onSearch: (String) -> Unit,
    onPlayAt: (Int) -> Unit,
    onDownload: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
) {
    var query by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .ios6PinstripeBackground()
    ) {
        SilverLibraryHeader(title = "Search")

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0xFFD5DAE2), Color(0xFFB5BCC7))))
                .drawBehind {
                    drawLine(Color(0xAAFFFFFF), Offset(0f, 0f), Offset(size.width, 0f), 1f)
                    drawLine(Color(0xFF838995), Offset(0f, size.height), Offset(size.width, size.height), 1.5f)
                }
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0xFFDDE1E7),
                            0.18f to Color(0xFFFFFFFF),
                            1.0f to Color(0xFFFFFFFF)
                        )
                    )
                    .border(1.dp, Color(0xFF8C929E), RoundedCornerShape(17.dp))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Search, contentDescription = "Search", tint = Color(0xFF7B828E), modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("Search YouTube Music", color = Color(0xFF8E94A0), fontSize = 13.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color(0xFF1A1C1F), fontSize = 13.sp),
                        cursorBrush = SolidColor(Color(0xFF1D74D6)),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF9EA4B0))
                            .clickable { query = "" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Clear", tint = Color.White, modifier = Modifier.size(12.dp))
                    }
                }
            }
        }

        if (isSearching) {
            LinearProgressIndicator(
                color = Color(0xFF1D74D6),
                trackColor = Color(0xFFD2D6DE),
                modifier = Modifier.fillMaxWidth()
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(IpodSkeuoColors.ListBackground)
        ) {
            itemsIndexed(results, key = { _, t -> t.id }) { idx, track ->
                ClassicTrackRow(
                    track = track,
                    onClick = { onPlayAt(idx) },
                    onDownload = if (!track.isDownloaded) ({ onDownload(track) }) else null,
                    onDelete = null,
                    onAddToPlaylist = { onAddToPlaylist(track) }
                )
                HorizontalDivider(color = IpodSkeuoColors.ListDivider, thickness = 0.7.dp)
            }
        }
    }
}

@Composable
fun PlaylistsScreen(
    playlists: List<Playlist>,
    onOpenPlaylist: (Playlist) -> Unit,
    onCreatePlaylist: (String) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .ios6PinstripeBackground()
    ) {
        SilverLibraryHeader(
            title = "Playlists",
            trailingAction = {
                IconButton(onClick = { showDialog = true }) {
                    Icon(Icons.Default.Add, contentDescription = "New Playlist", tint = Color(0xFF1F2329))
                }
            }
        )
        if (playlists.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Tap + to create an offline playlist", color = IpodSkeuoColors.TextSecondaryLight, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(IpodSkeuoColors.ListBackground)
            ) {
                items(playlists, key = { it.id }) { pl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenPlaylist(pl) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.QueueMusic, null, tint = Color(0xFF3E4450))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pl.name, color = IpodSkeuoColors.TextPrimaryLight, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("${pl.trackCount} songs", color = IpodSkeuoColors.TextSecondaryLight, fontSize = 12.sp)
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = Color(0xFF9EA4AE))
                    }
                    HorizontalDivider(color = IpodSkeuoColors.ListDivider, thickness = 0.7.dp)
                }
            }
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("New Playlist") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    placeholder = { Text("Playlist name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onCreatePlaylist(newName)
                    newName = ""
                    showDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun AddToPlaylistDialog(
    track: Track,
    playlists: List<Playlist>,
    onSelectPlaylist: (Playlist) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add \"${track.title}\" to Playlist", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            if (playlists.isEmpty()) {
                Text("No playlists yet. Create one from the Playlists tab first.")
            } else {
                LazyColumn(Modifier.heightIn(max = 260.dp)) {
                    items(playlists, key = { it.id }) { pl ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectPlaylist(pl) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.PlaylistAdd, null, tint = Color(0xFF1D74D6))
                            Spacer(Modifier.width(10.dp))
                            Text(pl.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text("${pl.trackCount}", color = Color.Gray, fontSize = 12.sp)
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun ArtistsScreen(
    tracks: List<Track>,
    onPlayArtistTracks: (List<Track>) -> Unit,
) {
    val grouped = remember(tracks) { tracks.groupBy { it.artist }.toList() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .ios6PinstripeBackground()
    ) {
        SilverLibraryHeader(title = "Artists")
        if (grouped.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Download or import FLAC songs to browse by artist", color = IpodSkeuoColors.TextSecondaryLight, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(IpodSkeuoColors.ListBackground)
            ) {
                items(grouped, key = { it.first }) { (artist, artistTracks) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPlayArtistTracks(artistTracks) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(artist, color = IpodSkeuoColors.TextPrimaryLight, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("${artistTracks.size} songs", color = IpodSkeuoColors.TextSecondaryLight, fontSize = 12.sp)
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = Color(0xFF9EA4AE))
                    }
                    HorizontalDivider(color = IpodSkeuoColors.ListDivider, thickness = 0.7.dp)
                }
            }
        }
    }
}

@Composable
private fun ClassicTrackRow(
    track: Track,
    onClick: () -> Unit,
    onDownload: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onAddToPlaylist: (() -> Unit)?,
) {
    val artModel: Any = track.localArtworkPath?.let { File(it) }?.takeIf { it.exists() }
        ?: track.thumbnailUrl

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = artModel,
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(44.dp)
                .background(Color(0xFFD8DCE2))
                .border(0.7.dp, Color(0x55000000))
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.title,
                    color = IpodSkeuoColors.TextPrimaryLight,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (track.isDownloaded) {
                    Spacer(Modifier.width(5.dp))
                    Icon(
                        Icons.Default.OfflinePin,
                        contentDescription = "Offline",
                        tint = IpodSkeuoColors.OfflineGreen,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            Text(
                text = "${track.artist}  •  ${formatDuration(track.durationMs.toLong())}",
                color = IpodSkeuoColors.TextSecondaryLight,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        onAddToPlaylist?.let { fn ->
            IconButton(onClick = fn) {
                Icon(Icons.Default.PlaylistAdd, contentDescription = "Add to Playlist", tint = Color(0xFF3E4450))
            }
        }
        onDownload?.let { fn ->
            IconButton(onClick = fn) {
                Icon(Icons.Default.Download, contentDescription = "Download Offline", tint = Color(0xFF3E4450))
            }
        }
        onDelete?.let { fn ->
            IconButton(onClick = fn) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "Remove", tint = Color(0xFFB33A3A))
            }
        }
    }
}
