package com.bliss.blisschat.ui.feed

import com.bliss.blisschat.ui.event.GarlandTop
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import com.bliss.blisschat.AppContainer
import com.bliss.blisschat.Session
import com.bliss.blisschat.data.video.Banner
import com.bliss.blisschat.data.video.Short
import com.bliss.blisschat.ui.components.Avatar
import com.bliss.blisschat.ui.components.BannerView
import com.bliss.blisschat.ui.components.NameWithBadges
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/** Profile of a channel, TikTok style: banner (the owner's photo or 10-second video), avatar, subscribers, likes, and all its videos. */
@Composable
fun ChannelProfileScreen(container: AppContainer, chatId: String, onBack: () -> Unit, onOpenChat: (String) -> Unit, onOpenShop: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val session by container.session.collectAsState()
    val me = (session as? Session.Ready)?.user
    val chat by remember(chatId) { container.repo.observeChat(chatId).catch { emit(null) } }.collectAsState(null)
    var clips by remember { mutableStateOf<List<Short>>(emptyList()) }
    var banner by remember { mutableStateOf<Banner?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var following by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Short?>(null) }
    val gifLoader = remember {
        ImageLoader.Builder(ctx).components { if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory()) }.build()
    }

    LaunchedEffect(chatId) {
        runCatching { container.shorts.channelVideos(chatId) }.onSuccess { clips = it }.onFailure { error = "Не удалось загрузить видео: " + (it.message ?: "ошибка") }
        loading = false
    }
    LaunchedEffect(chat?.ownerId) {
        val owner = chat?.ownerId ?: return@LaunchedEffect
        banner = container.shorts.channelBanner(owner, chatId)
    }
    var garland by remember { mutableStateOf(false) }
    LaunchedEffect(chat?.ownerId, chatId) {
        val owner = chat?.ownerId ?: return@LaunchedEffect
        runCatching { container.repo.observeUser(owner).collect { u -> garland = u != null && u.garlandTarget == chatId && u.ev("ev_garland") } }
    }
    LaunchedEffect(me?.uid, chat?.id) {
        val uid = me?.uid ?: return@LaunchedEffect
        following = chatId in container.shorts.loadFollowing(uid) || uid in chat?.members.orEmpty()
    }

    val ch = chat
    val isOwner = me != null && ch != null && ch.ownerId == me.uid
    val subscribers = ((ch?.members?.size ?: 1) - 1).coerceAtLeast(0)
    val likes = clips.sumOf { it.likes }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        GarlandTop(garland)
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().height(210.dp)) {
                        val b = banner
                        if (b != null) BannerView(b.url, b.type, b.thumb, Modifier.fillMaxSize())
                        else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary))))
                        IconButton(onClick = onBack, Modifier.statusBarsPadding().padding(8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Color.White) }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).offset(y = (-36).dp), verticalAlignment = Alignment.Bottom) {
                        Avatar(ch?.avatarUrl.orEmpty(), ch?.name ?: "?", size = 96.dp)
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).offset(y = (-28).dp)) {
                        NameWithBadges(ch?.name ?: if (loading) "…" else "Канал недоступен", ch?.verified == true, false, style = MaterialTheme.typography.headlineSmall, badgeSize = 22.dp)
                        if (!ch?.username.isNullOrEmpty()) Text("@${ch?.username}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                            Stat(subscribers.toString(), "подписчиков"); Stat(clips.size.toString(), "видео"); Stat(likes.toString(), "лайков")
                        }
                        if (!ch?.description.isNullOrBlank()) { Spacer(Modifier.height(10.dp)); Text(ch?.description.orEmpty()) }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isOwner && me != null) {
                                if (following) FilledTonalButton(onClick = {
                                    scope.launch { container.shorts.setFollow(me.uid, chatId, false, isChannel = true).onSuccess { following = false } }
                                }) { Text("Вы подписаны") }
                                else Button(onClick = {
                                    scope.launch { container.shorts.setFollow(me.uid, chatId, true, isChannel = true).onSuccess { following = true } }
                                }) { Text("Подписаться") }
                            }
                            OutlinedButton(onClick = { onOpenChat(chatId) }) { Text("Открыть канал") }
                            if (isOwner) OutlinedButton(onClick = onOpenShop) { Text("Баннер") }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            if (loading) item(span = { GridItemSpan(maxLineSpan) }) { Text("Загрузка…", Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            else if (clips.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(error ?: "У канала пока нет видео", Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(clips, key = { it.id }) { s ->
                Box(Modifier.aspectRatio(0.75f).background(MaterialTheme.colorScheme.surfaceContainer).clickable { opened = s }) {
                    AsyncImage(model = s.thumb.ifBlank { s.url }, contentDescription = null, imageLoader = gifLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Row(Modifier.align(Alignment.BottomStart).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text("${s.likes}", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }

    opened?.let { s ->
        Dialog(onDismissRequest = { opened = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (s.isSlides) SlidesView(s, true, false, gifLoader, Modifier.fillMaxSize())
                else ClipPlayer(s.url, s.thumb, prepare = true, play = true, modifier = Modifier.fillMaxSize(), seekBar = true)
                IconButton(onClick = { opened = null }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) { Icon(Icons.Filled.Close, "Закрыть", tint = Color.White) }
                if (s.caption.isNotBlank()) Text(s.caption, color = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, bottom = 28.dp))
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column { Text(value, style = MaterialTheme.typography.titleLarge); Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}
