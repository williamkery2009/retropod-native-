package com.retropod.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.retropod.app.core.MusicCoreHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import uniffi.music_core.PlayerStatus
import java.io.File

private data class SessionKey(
    val status: PlayerStatus,
    val trackId: String?,
    val queueIndex: UInt,
    val queueSize: Int,
)

class MusicPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var audioManager: AudioManager
    private lateinit var focusRequest: AudioFocusRequest
    private var pausedForTransientFocusLoss = false
    private var hasAudioFocus = false
    private var preDuckVolume = 0.85f

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        val core = runCatching { MusicCoreHolder.requireCore() }.getOrNull() ?: return@OnAudioFocusChangeListener
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedForTransientFocusLoss = false
                hasAudioFocus = false
                core.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (MusicCoreHolder.playbackState.value.status == PlayerStatus.PLAYING) {
                    pausedForTransientFocusLoss = true
                    core.pause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                preDuckVolume = MusicCoreHolder.playbackState.value.volume
                core.setVolume((preDuckVolume * 0.25f).coerceAtLeast(0.05f))
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                core.setVolume(preDuckVolume)
                if (pausedForTransientFocusLoss) {
                    pausedForTransientFocusLoss = false
                    core.play()
                }
            }
        }
    }

    private fun requestFocus(): Boolean {
        if (hasAudioFocus) return true
        hasAudioFocus =
            audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasAudioFocus
    }

    private fun abandonFocus() {
        if (!hasAudioFocus) return
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
        hasAudioFocus = false
    }

    /**
     * Playback can start from the UI (not only from the media session), so focus is driven by the
     * engine state: take focus when audio starts, give it back when the queue ends.
     */
    private fun syncAudioFocus(status: PlayerStatus) {
        when (status) {
            PlayerStatus.PLAYING, PlayerStatus.BUFFERING -> {
                if (!requestFocus()) runCatching { MusicCoreHolder.requireCore().pause() }
            }
            PlayerStatus.ENDED, PlayerStatus.IDLE -> abandonFocus()
            PlayerStatus.PAUSED -> Unit
        }
    }

    /** Automatically pauses playback when headphones unplug or Bluetooth audio disconnects. */
    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                runCatching { MusicCoreHolder.requireCore().pause() }
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()

        ContextCompat.registerReceiver(
            this,
            becomingNoisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val rustPlayer = RustMedia3Player(
            looper = Looper.getMainLooper(),
            scope = serviceScope,
            requestAudioFocus = { requestFocus() }
        )
        mediaSession = MediaSession.Builder(this, rustPlayer).build()

        serviceScope.launch {
            MusicCoreHolder.initialize(applicationContext)
            // Position ticks arrive at ~60 Hz; only structural changes need a session refresh
            // (the live position comes from the content-position supplier).
            MusicCoreHolder.playbackState
                .map { SessionKey(it.status, it.currentTrack?.id, it.queueIndex, it.queue.size) }
                .distinctUntilChanged()
                .collect { key ->
                    syncAudioFocus(key.status)
                    rustPlayer.notifyStateChanged()
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        runCatching { unregisterReceiver(becomingNoisyReceiver) }
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
        serviceScope.cancel()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}

@OptIn(UnstableApi::class)
private class RustMedia3Player(
    looper: Looper,
    private val scope: CoroutineScope,
    private val requestAudioFocus: () -> Boolean,
) : SimpleBasePlayer(looper) {

    fun notifyStateChanged() = invalidateState()

    override fun getState(): State {
        val rs = MusicCoreHolder.playbackState.value
        val playbackState = when (rs.status) {
            PlayerStatus.IDLE -> STATE_IDLE
            PlayerStatus.BUFFERING -> STATE_BUFFERING
            PlayerStatus.PLAYING, PlayerStatus.PAUSED -> STATE_READY
            PlayerStatus.ENDED -> STATE_ENDED
        }

        val items = rs.queue.map { t ->
            val artwork = t.localArtworkPath?.takeIf { File(it).exists() }?.let { Uri.fromFile(File(it)) }
                ?: t.thumbnailUrl.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
            val metadata = MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist)
                .setAlbumTitle(t.album)
                .setArtworkUri(artwork)
                .build()
            MediaItemData.Builder(t.id)
                .setMediaItem(MediaItem.Builder().setMediaId(t.id).setMediaMetadata(metadata).build())
                .setDurationUs(t.durationMs.toLong() * 1000L)
                .build()
        }

        return State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder()
                    .addAll(
                        COMMAND_PLAY_PAUSE,
                        COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        COMMAND_SEEK_TO_NEXT,
                        COMMAND_SEEK_TO_PREVIOUS,
                        COMMAND_GET_CURRENT_MEDIA_ITEM,
                        COMMAND_GET_METADATA
                    )
                    .build()
            )
            .setPlaybackState(playbackState)
            .setPlayWhenReady(
                rs.status == PlayerStatus.PLAYING,
                PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
            )
            .setPlaylist(items)
            .setCurrentMediaItemIndex(rs.queueIndex.toInt().coerceIn(0, (items.size - 1).coerceAtLeast(0)))
            .setContentPositionMs { MusicCoreHolder.playbackState.value.positionMs.toLong() }
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        val core = MusicCoreHolder.requireCore()
        if (playWhenReady) {
            if (requestAudioFocus()) core.play()
        } else {
            core.pause()
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        val core = MusicCoreHolder.requireCore()
        when (seekCommand) {
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                scope.launch(Dispatchers.IO) { runCatching { core.nextTrack() } }
            }
            COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                scope.launch(Dispatchers.IO) { runCatching { core.prevTrack() } }
            }
            else -> core.seekTo(positionMs.coerceAtLeast(0L).toULong())
        }
        return Futures.immediateVoidFuture()
    }
}
