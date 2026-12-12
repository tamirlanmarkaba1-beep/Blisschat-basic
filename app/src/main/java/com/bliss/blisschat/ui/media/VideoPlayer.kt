package com.bliss.blisschat.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.bliss.blisschat.data.Content

private fun fmt(sec: Int) = "%d:%02d".format(sec / 60, sec % 60)

/** Preview of a video message: the poster frame with a play button; a tap opens the full-screen player. */
@Composable
fun VideoThumb(c: Content, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    val ratio = if (c.w > 0 && c.h > 0) (c.w.toFloat() / c.h).coerceIn(0.56f, 1.8f) else 1.6f
    Box(
        modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(20.dp)).background(Color.Black)
            .clickable { if (onOpen != null) onOpen() else open = true },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(c.text, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.size(54.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, "Смотреть", tint = Color.White, modifier = Modifier.size(34.dp))
        }
        if (c.dur > 0) Text(
            fmt(c.dur), color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
    if (open) VideoPlayerDialog(c.path) { open = false }
}

@Composable
fun rememberPlayer(): ExoPlayer {
    val ctx = LocalContext.current
    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { player.release() } }
    return player
}

@Composable
fun VideoPlayerDialog(url: String, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val player = rememberPlayer()
            DisposableEffect(url) {
                player.setMediaItem(MediaItem.fromUri(url)); player.prepare(); player.playWhenReady = true
                onDispose { player.pause() }
            }
            AndroidView(factory = { ctx -> PlayerView(ctx).apply { this.player = player; useController = true } }, modifier = Modifier.fillMaxSize().navigationBarsPadding())
            IconButton(onClick = onClose, modifier = Modifier.statusBarsPadding().padding(8.dp).align(Alignment.TopStart)) {
                Icon(Icons.Filled.Close, "Закрыть", tint = Color.White)
            }
        }
    }
}
