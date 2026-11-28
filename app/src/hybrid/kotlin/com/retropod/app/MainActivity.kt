package com.retropod.app

import android.os.Bundle
import android.net.Uri
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.delay

object NativeCore {
    init { System.loadLibrary("retro_native") }
    external fun progressPermille(position: Long, duration: Long): Int
}
class MainActivity : ComponentActivity() {
    private var controller by mutableStateOf<MediaController?>(null)
    private var future: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
        future = f
        f.addListener({ if (!isDestroyed) controller = runCatching { f.get() }.getOrNull() }, androidx.core.content.ContextCompat.getMainExecutor(this))
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Screen(controller) } }
    }
    override fun onDestroy() {
        future?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }
    @Composable private fun Screen(player: MediaController?) {
        var title by remember { mutableStateOf("Choose music") }
        var playing by remember { mutableStateOf(false) }
        var position by remember { mutableLongStateOf(0L) }
        var duration by remember { mutableLongStateOf(0L) }
        var url by remember { mutableStateOf("") }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                uris.forEach { runCatching { contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
                player?.apply { setMediaItems(uris.map { MediaItem.fromUri(it) }); prepare(); play() }
            }
        }
        LaunchedEffect(player) {
            while (true) {
                if (player != null) {
                    position = player.currentPosition.coerceAtLeast(0)
                    duration = player.duration.coerceAtLeast(0)
                    playing = player.isPlaying
                    title = player.mediaMetadata.title?.toString() ?: player.currentMediaItem?.localConfiguration?.uri?.lastPathSegment ?: "Choose music"
                }
                delay(250)
            }
        }
        Surface(Modifier.fillMaxSize(), color = Color(0xFF151515)) {
            Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                Text("RetroPod", style = MaterialTheme.typography.headlineMedium)
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2)
                Slider(value = if (duration > 0) NativeCore.progressPermille(position, duration) / 1000f else 0f, onValueChange = { player?.seekTo((it * duration).toLong()) }, enabled = duration > 0)
                Text("${position / 60000}:${(position / 1000 % 60).toString().padStart(2, '0')}")
                Column(Modifier.size(220.dp).background(Color(0xFF333333), CircleShape), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    TextButton(onClick = { picker.launch(arrayOf("audio/*")) }, enabled = player != null) { Text("MENU") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { player?.seekToPreviousMediaItem() }) { Text("PREV") }
                        Button(onClick = { player?.let { if (it.isPlaying) it.pause() else it.play() } }) { Text(if (playing) "Pause" else "Play") }
                        TextButton(onClick = { player?.seekToNextMediaItem() }) { Text("NEXT") }
                    }
                }
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("HTTPS audio URL") }, singleLine = true)
                Button(enabled = player != null && url.startsWith("https://"), onClick = { player?.apply { setMediaItem(MediaItem.fromUri(Uri.parse(url))); prepare(); play() } }) { Text("Play stream") }
            }
        }
    }
}
