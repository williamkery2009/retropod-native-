package com.retropod.app.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.music_core.DownloadProgress
import uniffi.music_core.MusicCore
import uniffi.music_core.PlaybackObserver
import uniffi.music_core.PlaybackState
import uniffi.music_core.PlayerStatus
import uniffi.music_core.RepeatMode

object MusicCoreHolder {
    @Volatile
    private var core: MusicCore? = null
    private val initLock = Mutex()

    private val _playbackState = MutableStateFlow(
        PlaybackState(
            currentTrack = null,
            queue = emptyList(),
            queueIndex = 0u,
            status = PlayerStatus.IDLE,
            positionMs = 0uL,
            durationMs = 0uL,
            volume = 0.85f,
            shuffleEnabled = false,
            repeatMode = RepeatMode.OFF,
            isOfflineSource = false
        )
    )
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _activeDownload = MutableStateFlow<DownloadProgress?>(null)
    val activeDownload: StateFlow<DownloadProgress?> = _activeDownload.asStateFlow()

    /** Safe to call from both the Activity's ViewModel and the playback Service concurrently. */
    suspend fun initialize(context: Context): MusicCore {
        core?.let { return it }
        return initLock.withLock {
            core?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                NativeBridge.init(context)
                val storageDir = context.applicationContext.filesDir
                    .resolve("retropod_cache")
                    .apply { mkdirs() }
                    .absolutePath

                val observer = object : PlaybackObserver {
                    override fun onStateChanged(state: PlaybackState) {
                        _playbackState.value = state
                    }
                }

                val instance = MusicCore(
                    storageDir = storageDir,
                    pipedInstances = listOf(
                        "https://pipedapi.kavin.rocks",
                        "https://pipedapi.adminforge.de",
                        "https://api.piped.private.coffee"
                    ),
                    invidiousInstances = listOf(
                        "https://inv.nadeko.net",
                        "https://invidious.nerdvpn.de"
                    ),
                    observer = observer
                )
                core = instance
                instance
            }
        }
    }

    fun updateDownloadProgress(progress: DownloadProgress?) {
        _activeDownload.value = progress
    }

    fun requireCore(): MusicCore = checkNotNull(core) {
        "MusicCore has not been initialized yet."
    }
}
