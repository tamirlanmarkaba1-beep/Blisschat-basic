package com.bliss.blisschat.ui.feed

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import java.io.File

/** A disk cache for the feed: a video that has been seen (or pre-loaded) plays at once the next time. */
@androidx.annotation.OptIn(UnstableApi::class)
object ShortsCache {
    @Volatile private var cache: SimpleCache? = null

    fun factory(context: Context): DataSource.Factory {
        val app = context.applicationContext
        val c = cache ?: synchronized(this) {
            cache ?: SimpleCache(File(app.cacheDir, "shorts"), LeastRecentlyUsedCacheEvictor(300L * 1024 * 1024), StandaloneDatabaseProvider(app)).also { cache = it }
        }
        return CacheDataSource.Factory().setCache(c)
            .setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory().setConnectTimeoutMs(8_000).setReadTimeoutMs(12_000))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }
}

/**
 * One video with its own player. [prepare] starts loading (used for the page you are on and its neighbours, so that a swipe
 * shows the next video at once); [play] actually plays it. The thumbnail covers the video until the first frame is drawn.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun ClipPlayer(url: String, thumb: String, prepare: Boolean, play: Boolean, modifier: Modifier = Modifier.fillMaxSize(), crop: Boolean = false, muted: Boolean = false, active: Boolean = true, seekBar: Boolean = false, seekBottomInset: androidx.compose.ui.unit.Dp = 0.dp) {
    val ctx = LocalContext.current
    var ready by remember(url) { mutableStateOf(false) }
    val player = remember(url) {
        ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(ShortsCache.factory(ctx))).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            volume = if (muted) 0f else 1f
            setMediaItem(MediaItem.fromUri(url))
            addListener(object : Player.Listener { override fun onRenderedFirstFrame() { ready = true } })
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(prepare, player) { if (prepare) player.prepare() }
    LaunchedEffect(play, prepare, player) { player.playWhenReady = play && prepare }
    // a video you swiped away from starts from the beginning when you come back
    LaunchedEffect(active, player) { if (!active) player.seekTo(0) }
    var pos by remember(url) { mutableStateOf(0f) }
    var dragging by remember(url) { mutableStateOf(false) }
    if (seekBar) LaunchedEffect(player, active) {
        while (active) {
            val d = player.duration
            if (!dragging && d > 0) pos = (player.currentPosition.toFloat() / d).coerceIn(0f, 1f)
            kotlinx.coroutines.delay(150)
        }
    }
    Box(modifier) {
        if (prepare) AndroidView(
            factory = { c -> PlayerView(c).apply { useController = false; resizeMode = if (crop) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT; setShutterBackgroundColor(android.graphics.Color.TRANSPARENT); this.player = player } },
            update = { it.player = player }, modifier = Modifier.fillMaxSize()
        )
        if (seekBar && prepare) androidx.compose.material3.Slider(
            value = pos, onValueChange = { dragging = true; pos = it },
            onValueChangeFinished = { val d = player.duration; if (d > 0) player.seekTo((pos * d).toLong()); dragging = false },
            modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = seekBottomInset).fillMaxWidth().height(14.dp),
            colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = androidx.compose.ui.graphics.Color.White, activeTrackColor = androidx.compose.ui.graphics.Color.White, inactiveTrackColor = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.3f))
        )
        if (!ready && thumb.isNotBlank()) AsyncImage(thumb, null, Modifier.fillMaxSize(), contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
    }
}
