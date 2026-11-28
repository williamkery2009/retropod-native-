package com.retropod.app.ui

import android.app.Application
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.retropod.app.core.MusicCoreHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import uniffi.music_core.DownloadObserver
import uniffi.music_core.DownloadProgress
import uniffi.music_core.PlaybackState
import uniffi.music_core.PlayerStatus
import uniffi.music_core.Playlist
import uniffi.music_core.RepeatMode
import uniffi.music_core.SyncedLyrics
import uniffi.music_core.Track
import java.io.File
import java.util.UUID

class RetroPodViewModel(application: Application) : AndroidViewModel(application) {
    val playbackState: StateFlow<PlaybackState> = MusicCoreHolder.playbackState
    val activeDownload: StateFlow<DownloadProgress?> = MusicCoreHolder.activeDownload

    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

    private val _downloads = MutableStateFlow<List<Track>>(emptyList())
    val downloads: StateFlow<List<Track>> = _downloads.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _selectedPlaylist = MutableStateFlow<Playlist?>(null)
    val selectedPlaylist: StateFlow<Playlist?> = _selectedPlaylist.asStateFlow()

    private val _playlistTracks = MutableStateFlow<List<Track>>(emptyList())
    val playlistTracks: StateFlow<List<Track>> = _playlistTracks.asStateFlow()

    private val _lyrics = MutableStateFlow<SyncedLyrics?>(null)
    val lyrics: StateFlow<SyncedLyrics?> = _lyrics.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _cacheSizeMb = MutableStateFlow(0f)
    val cacheSizeMb: StateFlow<Float> = _cacheSizeMb.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                MusicCoreHolder.initialize(getApplication())
                refreshOfflineLibrary()
            }.onFailure { postBanner(it.message ?: "Initialization failed") }
        }

        // Auto-load synced/embedded ELRC lyrics whenever active track changes
        viewModelScope.launch(Dispatchers.IO) {
            playbackState
                .distinctUntilChangedBy { it.currentTrack?.id }
                .collect { st ->
                    val track = st.currentTrack ?: return@collect
                    _lyrics.value = null
                    runCatching {
                        MusicCoreHolder.requireCore().getLyrics(track)
                    }.onSuccess { _lyrics.value = it }
                }
        }

        // Keep the next track preloaded (shuffle/repeat aware) whenever the current one changes,
        // including after a gapless transition.
        viewModelScope.launch(Dispatchers.IO) {
            playbackState
                .distinctUntilChangedBy { it.queueIndex to it.currentTrack?.id }
                .collect { st ->
                    if (st.queue.isNotEmpty() && st.currentTrack != null) {
                        runCatching { MusicCoreHolder.requireCore().preloadNext() }
                    }
                }
        }

        // Auto-advance queue / respect RepeatOne & RepeatAll when a track finishes
        viewModelScope.launch(Dispatchers.IO) {
            playbackState
                .distinctUntilChangedBy { it.status }
                .collect { st ->
                    if (st.status == PlayerStatus.ENDED && st.queue.isNotEmpty()) {
                        val core = runCatching { MusicCoreHolder.requireCore() }.getOrNull() ?: return@collect
                        when (st.repeatMode) {
                            // The pipeline is retired at end-of-stream, so repeat-one reloads the track.
                            RepeatMode.ONE -> st.currentTrack?.let { runCatching { core.playTrack(it) } }
                            RepeatMode.ALL -> runCatching { core.nextTrack() }
                            RepeatMode.OFF -> {
                                if (st.queueIndex.toInt() + 1 < st.queue.size) {
                                    runCatching { core.nextTrack() }
                                }
                            }
                        }
                    }
                }
        }
    }

    fun scanDeviceMusicFolder() {
        viewModelScope.launch(Dispatchers.IO) {
            postBanner("Scanning device Music folder for FLAC & audio files...")
            runCatching {
                val musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                val imported = MusicCoreHolder.requireCore().scanLocalFolder(musicDir.absolutePath)
                refreshOfflineLibrary()
                postBanner("Indexed ${imported.size} local tracks")
            }.onFailure {
                postBanner(it.message ?: "Could not scan Music folder")
            }
        }
    }

    fun importLocalAudioUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val displayName = resolveDisplayName(app, uri) ?: "imported_${System.currentTimeMillis()}.flac"
                val importDir = File(app.filesDir, "retropod_cache/imported").apply { mkdirs() }
                val dest = File(importDir, displayName)
                app.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Unable to open selected audio file")

                val track = MusicCoreHolder.requireCore().importLocalFile(dest.absolutePath)
                refreshOfflineLibrary()
                postBanner("Imported \"${track.title}\"")
            }.onFailure {
                postBanner(it.message ?: "Failed to import local audio file")
            }
        }
    }

    fun clearAllCache() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val core = MusicCoreHolder.requireCore()
                _downloads.value.forEach { core.deleteDownload(it.id) }
                refreshOfflineLibrary()
                postBanner("Offline cache cleared")
            }
        }
    }

    private fun resolveDisplayName(app: Application, uri: Uri): String? {
        return app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }

    fun search(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _isSearching.value = true
            runCatching {
                MusicCoreHolder.requireCore().search(query.trim())
            }.onSuccess {
                _searchResults.value = it
            }.onFailure {
                postBanner(it.message ?: "Search failed")
            }
            _isSearching.value = false
        }
    }

    fun playTracks(tracks: List<Track>, startIndex: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                MusicCoreHolder.requireCore().playQueue(tracks, startIndex.toUInt())
            }.onFailure { postBanner(it.message ?: "Playback failed") }
        }
    }

    fun togglePlayPause() {
        val core = MusicCoreHolder.requireCore()
        if (playbackState.value.status == PlayerStatus.PLAYING) core.pause() else core.play()
    }

    fun nextTrack() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { MusicCoreHolder.requireCore().nextTrack() }
        }
    }

    fun prevTrack() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { MusicCoreHolder.requireCore().prevTrack() }
        }
    }

    fun seekTo(ms: Long) {
        MusicCoreHolder.requireCore().seekTo(ms.coerceAtLeast(0L).toULong())
    }

    fun setVolume(vol: Float) {
        MusicCoreHolder.requireCore().setVolume(vol.coerceIn(0f, 1f))
    }

    fun toggleShuffle() = MusicCoreHolder.requireCore().toggleShuffle()
    fun cycleRepeat() = MusicCoreHolder.requireCore().cycleRepeat()

    fun downloadTrack(track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            val observer = object : DownloadObserver {
                override fun onProgress(progress: DownloadProgress) {
                    MusicCoreHolder.updateDownloadProgress(if (progress.completed) null else progress)
                }
            }
            runCatching {
                MusicCoreHolder.requireCore().downloadTrack(track, observer)
                refreshOfflineLibrary()
                _searchResults.value = _searchResults.value.map {
                    if (it.id == track.id) it.copy(isDownloaded = true) else it
                }
                postBanner("Saved \"${track.title}\" offline")
            }.onFailure {
                MusicCoreHolder.updateDownloadProgress(null)
                postBanner(it.message ?: "Download failed")
            }
        }
    }

    fun deleteDownload(trackId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                MusicCoreHolder.requireCore().deleteDownload(trackId)
                refreshOfflineLibrary()
            }
        }
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                MusicCoreHolder.requireCore().createPlaylist(UUID.randomUUID().toString(), name.trim())
                refreshOfflineLibrary()
            }
        }
    }

    fun openPlaylist(playlist: Playlist) {
        _selectedPlaylist.value = playlist
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                _playlistTracks.value = MusicCoreHolder.requireCore().getPlaylistTracks(playlist.id)
            }
        }
    }

    fun closePlaylist() {
        _selectedPlaylist.value = null
        _playlistTracks.value = emptyList()
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                MusicCoreHolder.requireCore().addTrackToPlaylist(playlistId, track)
                refreshOfflineLibrary()
                if (_selectedPlaylist.value?.id == playlistId) {
                    _playlistTracks.value = MusicCoreHolder.requireCore().getPlaylistTracks(playlistId)
                }
                postBanner("Added to playlist")
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                MusicCoreHolder.requireCore().removeTrackFromPlaylist(playlistId, trackId)
                refreshOfflineLibrary()
                _playlistTracks.value = MusicCoreHolder.requireCore().getPlaylistTracks(playlistId)
            }
        }
    }

    fun dismissBanner() {
        _statusBanner.value = null
    }

    private fun postBanner(message: String) {
        _statusBanner.value = message
        viewModelScope.launch {
            delay(3500)
            if (_statusBanner.value == message) _statusBanner.value = null
        }
    }

    private suspend fun refreshOfflineLibrary() {
        val core = MusicCoreHolder.requireCore()
        _downloads.value = core.getDownloadedTracks()
        _playlists.value = core.getPlaylists()
        val cacheDir = File(getApplication<Application>().filesDir, "retropod_cache")
        val bytes = cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        _cacheSizeMb.value = bytes / (1024f * 1024f)
    }
}
