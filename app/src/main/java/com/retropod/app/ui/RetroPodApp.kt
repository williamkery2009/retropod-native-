package com.retropod.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.retropod.app.ui.components.*
import com.retropod.app.ui.screens.*
import uniffi.music_core.Track

@Composable
fun RetroPodApp(viewModel: RetroPodViewModel) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val selectedPlaylist by viewModel.selectedPlaylist.collectAsStateWithLifecycle()
    val playlistTracks by viewModel.playlistTracks.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val activeDownload by viewModel.activeDownload.collectAsStateWithLifecycle()
    val cacheSizeMb by viewModel.cacheSizeMb.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableStateOf(IpodTab.SONGS) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var showCoverFlow by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var trackForPlaylistPicker by remember { mutableStateOf<Track?>(null) }

    val localAudioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importLocalAudioUri(it) }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.scanDeviceMusicFolder()
    }

    fun requestScanDeviceMusic() {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        audioPermissionLauncher.launch(perm)
    }

    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = showNowPlaying,
            transitionSpec = {
                if (targetState) {
                    (slideInHorizontally(tween(300)) { it } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(300)) { -it / 3 } + fadeOut(tween(220)))
                } else {
                    (slideInHorizontally(tween(300)) { -it / 3 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(300)) { it } + fadeOut(tween(220)))
                }
            },
            label = "ios6_now_playing_push"
        ) { inNowPlaying ->
            if (inNowPlaying) {
                NowPlayingScreen(
                    state = playbackState,
                    lyrics = lyrics,
                    onBack = { showNowPlaying = false },
                    onPlayPause = viewModel::togglePlayPause,
                    onPrev = viewModel::prevTrack,
                    onNext = viewModel::nextTrack,
                    onSeek = viewModel::seekTo,
                    onVolumeChange = viewModel::setVolume,
                    onToggleShuffle = viewModel::toggleShuffle,
                    onCycleRepeat = viewModel::cycleRepeat,
                    onSelectQueueIndex = { idx -> viewModel.playTracks(playbackState.queue, idx) },
                    onDownloadCurrent = viewModel::downloadTrack
                )
            } else if (showSettings) {
                SettingsScreen(
                    cacheSizeMb = cacheSizeMb,
                    downloadedCount = downloads.size,
                    onScanDeviceMusic = { requestScanDeviceMusic() },
                    onClearCache = viewModel::clearAllCache,
                    onBack = { showSettings = false }
                )
            } else {
                Column(Modifier.fillMaxSize()) {
                    if (activeDownload != null) {
                        val dl = activeDownload!!
                        val frac = if (dl.totalBytes > 0uL) {
                            (dl.bytesDownloaded.toFloat() / dl.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF14161A))
                                .statusBarsPadding()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text("Downloading offline track...", color = Color.White, fontSize = 11.sp)
                            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        }
                    }

                    Box(Modifier.weight(1f)) {
                        if (showCoverFlow) {
                            val flowTracks = downloads.ifEmpty { searchResults }
                            CoverFlowCarousel(
                                tracks = flowTracks,
                                onSelectTrack = { idx ->
                                    viewModel.playTracks(flowTracks, idx)
                                    showCoverFlow = false
                                    showNowPlaying = true
                                }
                            )
                        } else {
                            when (selectedTab) {
                                IpodTab.PLAYLISTS -> {
                                    val openPl = selectedPlaylist
                                    if (openPl != null) {
                                        TrackListScreen(
                                            title = openPl.name,
                                            tracks = playlistTracks,
                                            emptyMessage = "No tracks in this playlist yet",
                                            onPlayAt = { idx ->
                                                viewModel.playTracks(playlistTracks, idx)
                                                showNowPlaying = true
                                            },
                                            onDownload = viewModel::downloadTrack,
                                            onDelete = { t -> viewModel.removeTrackFromPlaylist(openPl.id, t.id) },
                                            onBack = viewModel::closePlaylist
                                        )
                                    } else {
                                        PlaylistsScreen(
                                            playlists = playlists,
                                            onOpenPlaylist = viewModel::openPlaylist,
                                            onCreatePlaylist = viewModel::createPlaylist
                                        )
                                    }
                                }
                                IpodTab.ARTISTS -> ArtistsScreen(
                                    tracks = downloads,
                                    onPlayArtistTracks = { list ->
                                        viewModel.playTracks(list, 0)
                                        showNowPlaying = true
                                    }
                                )
                                IpodTab.SONGS -> TrackListScreen(
                                    title = "Songs",
                                    tracks = downloads.ifEmpty { searchResults },
                                    emptyMessage = "Tap the folder icon to import FLAC files or gear to scan device Music",
                                    onPlayAt = { idx ->
                                        val list = downloads.ifEmpty { searchResults }
                                        viewModel.playTracks(list, idx)
                                        showNowPlaying = true
                                    },
                                    onDownload = viewModel::downloadTrack,
                                    onAddToPlaylist = { trackForPlaylistPicker = it },
                                    onOpenCoverFlow = { showCoverFlow = true },
                                    extraHeaderAction = {
                                        IconButton(onClick = { localAudioPicker.launch(arrayOf("audio/*")) }) {
                                            Icon(Icons.Default.FolderOpen, contentDescription = "Import Local FLAC", tint = Color(0xFF2B3038))
                                        }
                                        IconButton(onClick = { showSettings = true }) {
                                            Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color(0xFF2B3038))
                                        }
                                    }
                                )
                                IpodTab.DOWNLOADS -> TrackListScreen(
                                    title = "Downloads",
                                    tracks = downloads,
                                    emptyMessage = "No offline tracks yet — download from Search or import local FLACs",
                                    onPlayAt = { idx ->
                                        viewModel.playTracks(downloads, idx)
                                        showNowPlaying = true
                                    },
                                    onDelete = { viewModel.deleteDownload(it.id) },
                                    onAddToPlaylist = { trackForPlaylistPicker = it },
                                    onOpenCoverFlow = { showCoverFlow = true },
                                    extraHeaderAction = {
                                        IconButton(onClick = { localAudioPicker.launch(arrayOf("audio/*")) }) {
                                            Icon(Icons.Default.FolderOpen, contentDescription = "Import Local FLAC", tint = Color(0xFF2B3038))
                                        }
                                        IconButton(onClick = { showSettings = true }) {
                                            Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color(0xFF2B3038))
                                        }
                                    }
                                )
                                IpodTab.SEARCH -> SearchScreen(
                                    results = searchResults,
                                    isSearching = isSearching,
                                    onSearch = viewModel::search,
                                    onPlayAt = { idx ->
                                        viewModel.playTracks(searchResults, idx)
                                        showNowPlaying = true
                                    },
                                    onDownload = viewModel::downloadTrack,
                                    onAddToPlaylist = { trackForPlaylistPicker = it }
                                )
                            }
                        }
                    }

                    MiniPlayerBar(
                        state = playbackState,
                        onOpenNowPlaying = { showNowPlaying = true },
                        onTogglePlayPause = viewModel::togglePlayPause
                    )

                    IpodTabBar(
                        selectedTab = selectedTab,
                        onSelectTab = { tab ->
                            showCoverFlow = false
                            if (tab != IpodTab.PLAYLISTS) viewModel.closePlaylist()
                            selectedTab = tab
                        }
                    )
                }
            }
        }

        // Translucent iOS status toast banner for scan/download/error feedback
        AnimatedVisibility(
            visible = statusBanner != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 16.dp, end = 16.dp)
        ) {
            statusBanner?.let { msg ->
                Box(
                    modifier = Modifier
                        .background(Color(0xE614171D), shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                        .clickable { viewModel.dismissBanner() }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Text(msg, color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }

    trackForPlaylistPicker?.let { track ->
        AddToPlaylistDialog(
            track = track,
            playlists = playlists,
            onSelectPlaylist = { pl ->
                viewModel.addTrackToPlaylist(pl.id, track)
                trackForPlaylistPicker = null
            },
            onDismiss = { trackForPlaylistPicker = null }
        )
    }
}
