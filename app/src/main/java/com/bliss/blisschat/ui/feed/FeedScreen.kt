package com.bliss.blisschat.ui.feed

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import com.bliss.blisschat.AppContainer
import com.bliss.blisschat.Session
import com.bliss.blisschat.data.Chat
import com.bliss.blisschat.data.ChatType
import com.bliss.blisschat.data.video.Short
import com.bliss.blisschat.data.video.ShortComment
import com.bliss.blisschat.ui.components.Avatar
import com.bliss.blisschat.ui.components.NameWithBadges
import com.bliss.blisschat.ui.components.formatListTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * TikTok-style feed: "Для вас" (recommendations), "Подписки" and "Новые", search, likes, comments, author / channel profile,
 * and a "+" to publish a video or a photo post with slides (pictures, animations, short videos), optionally on behalf of your channel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(container: AppContainer, onBack: () -> Unit, onOpenProfile: (String) -> Unit, onOpenChannel: (String) -> Unit = {}, onOpenShop: () -> Unit = {}, onCreateChannel: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val session by container.session.collectAsState()
    val me = (session as? Session.Ready)?.user

    var all by remember { mutableStateOf(container.shorts.cachedFeed()) }
    var loading by remember { mutableStateOf(all.isEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var following by remember { mutableStateOf(setOf<String>()) }
    var tab by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var channelsOnly by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val liked = remember { mutableStateMapOf<String, Boolean>() }
    val likeCount = remember { mutableStateMapOf<String, Int>() }
    val commentCount = remember { mutableStateMapOf<String, Int>() }
    var paused by remember { mutableStateOf(false) }
    var commentsFor by remember { mutableStateOf<Short?>(null) }
    var menu by remember { mutableStateOf(false) }
    var pickedVideo by remember { mutableStateOf<android.net.Uri?>(null) }
    var pickedSlides by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var stage by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }

    val gifLoader = remember {
        ImageLoader.Builder(ctx).components { if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory()) }.build()
    }

    LaunchedEffect(tick) {
        if (me != null) following = container.shorts.loadFollowing(me.uid)
        error = null
        runCatching { container.shorts.feed(force = tick > 0) }
            .onSuccess { list -> all = list }
            .onFailure { if (all.isEmpty()) error = "Не удалось загрузить: " + (it.message ?: "ошибка") }
        all.forEach { likeCount[it.id] = it.likes; commentCount[it.id] = it.comments }
        loading = false
    }

    // what is shown: recommendations / subscriptions / newest, narrowed by the search
    val seed = remember { System.nanoTime() }   // a new order on every visit, but stable while you watch
    val shown = remember(all, tab, query, channelsOnly, if (tab == 1) following else null) {
        val base = when (tab) { 1 -> container.shorts.subscribed(all); 2 -> all; else -> container.shorts.recommend(all, seed) }
        container.shorts.search(if (channelsOnly) base.filter { it.channelId.isNotBlank() } else base, query)
    }

    // authors of the shown videos: coloured nick, badges (the same as everywhere else in the app)
    val authorIds = remember(all) { all.map { it.authorId }.filter { it.isNotBlank() }.toSet() }
    val authors by remember(authorIds) { container.repo.observeUsers(authorIds).catch { emit(emptyMap()) } }.collectAsState(emptyMap())

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) pickedVideo = uri }
    val slidesPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris -> if (uris.isNotEmpty()) pickedSlides = uris }

    val pager = rememberPagerState { shown.size }
    LaunchedEffect(tab, query, channelsOnly) { if (shown.isNotEmpty()) pager.scrollToPage(0) }
    LaunchedEffect(pager.currentPage, shown) {
        paused = false
        val s = shown.getOrNull(pager.currentPage) ?: return@LaunchedEffect
        container.shorts.markSeen(s.id)
        container.shorts.learn(s, 0.3)
        if (me != null && s.id !in liked) liked[s.id] = container.shorts.isLiked(s.id, me.uid)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            loading && shown.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            shown.isEmpty() -> Column(Modifier.align(Alignment.Center).padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val title = when {
                    error != null -> error!!
                    query.isNotBlank() -> "Ничего не найдено"
                    tab == 1 -> "Здесь будут видео тех, на кого вы подписаны"
                    else -> "Пока нет видео"
                }
                Text(title, color = Color.White, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (tab == 1 && query.isBlank()) "Нажмите «Подписаться» рядом с именем автора или канала в ленте «Для вас»."
                    else "Нажмите «+» вверху справа и опубликуйте видео (до 1 минуты) или фото со слайдами.",
                    color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center
                )
                TextButton(onClick = { tick++ }) { Text("Обновить") }
            }
            else -> VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { shown.getOrNull(it)?.id ?: it }) { page ->
                val s = shown[page]
                val active = page == pager.currentPage
                val near = abs(page - pager.currentPage) <= 1
                Box(Modifier.fillMaxSize().clickable { paused = !paused }) {
                    if (s.isSlides) SlidesView(s, active, paused || commentsFor != null, gifLoader, Modifier.fillMaxSize())
                    else ClipPlayer(s.url, s.thumb, prepare = near, play = active && !paused && commentsFor == null, modifier = Modifier.fillMaxSize(), active = active, seekBar = true, seekBottomInset = 86.dp)
                    if (paused && active) Icon(Icons.Filled.PlayArrow, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.align(Alignment.Center).size(84.dp))

                    // author + caption
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(0.76f).navigationBarsPadding().padding(start = 16.dp, bottom = 112.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val au = authors[s.authorId]
                            NameWithBadges(
                                (if (s.channelId.isNotBlank()) "" else "@") + s.shownName, au?.verified == true, au?.support == true,
                                modifier = Modifier.weight(1f, fill = false)
                                    .clickable { if (s.channelId.isNotBlank()) onOpenChannel(s.channelId) else onOpenProfile(s.authorId) },
                                style = MaterialTheme.typography.titleMedium, color = Color.White,
                                nick = au?.nickColor.orEmpty(), maker = au?.videoMaker == true
                            )
                            if (me != null && s.ownerKey != me.uid) {
                                val on = s.ownerKey in following || s.authorId in following
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    if (on) "Вы подписаны" else "Подписаться", color = if (on) Color.White.copy(alpha = 0.8f) else Color.Black, fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.background(if (on) Color.White.copy(alpha = 0.22f) else Color.White, CircleShape).clickable {
                                        scope.launch {
                                            container.shorts.setFollow(me.uid, s.ownerKey, !on, isChannel = s.channelId.isNotBlank())
                                                .onSuccess { following = if (it) following + s.ownerKey else following - s.ownerKey - s.authorId }
                                                .onFailure { toast = "Не удалось: " + (it.message ?: "ошибка") }
                                        }
                                    }.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Text(
                            (if (s.channelId.isNotBlank()) "от @${s.authorName} · " else "") + formatListTime(s.ts),
                            color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall
                        )
                        if (s.caption.isNotBlank()) Text(s.caption, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                    // actions
                    Column(
                        Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 10.dp, bottom = 112.dp)
                            .background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(30.dp)).padding(horizontal = 6.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(Modifier.clickable { if (s.channelId.isNotBlank()) onOpenChannel(s.channelId) else onOpenProfile(s.authorId) }) {
                            Avatar(s.shownAvatar, s.shownName.ifBlank { "?" }, size = 48.dp)
                        }
                        val isLiked = liked[s.id] == true
                        Column(Modifier.clickable {
                            val m = me ?: return@clickable
                            val was = liked[s.id] == true
                            liked[s.id] = !was; likeCount[s.id] = (likeCount[s.id] ?: s.likes) + if (was) -1 else 1
                            container.shorts.learn(s, if (was) -5.0 else 5.0)
                            scope.launch {
                                container.shorts.toggleLike(s.id, m.uid, was, s.authorId).onFailure {
                                    liked[s.id] = was; likeCount[s.id] = (likeCount[s.id] ?: 1) + if (was) 1 else -1
                                    toast = "Не удалось: " + (it.message ?: "ошибка")
                                }
                            }
                        }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.Favorite, "Нравится", tint = if (isLiked) Color(0xFFFF3B5C) else Color.White, modifier = Modifier.size(38.dp))
                            Text("${likeCount[s.id] ?: s.likes}", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                        Column(Modifier.clickable { commentsFor = s }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.ChatBubble, "Комментарии", tint = Color.White, modifier = Modifier.size(36.dp))
                            Text("${commentCount[s.id] ?: s.comments}", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                        Column(Modifier.clickable {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_TEXT, (if (s.caption.isNotBlank()) s.caption + "\n" else "") + s.url)
                            }
                            runCatching { ctx.startActivity(android.content.Intent.createChooser(send, "Поделиться").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.Share, "Поделиться", tint = Color.White, modifier = Modifier.size(34.dp))
                            Text("поделиться", color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                        if (me != null && (s.authorId == me.uid || me.isAdmin)) {
                            Icon(Icons.Filled.Delete, "Удалить", tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(32.dp).clickable {
                                scope.launch { container.shorts.delete(s.id).onSuccess { all = all.filter { x -> x.id != s.id } }.onFailure { toast = "Не удалось удалить" } }
                            })
                        }
                    }
                }
            }
        }

        // top: pill "для вас / подписки / новое", search, "+", profile (like the mockup)
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (searching) {
                    OutlinedTextField(
                        query, { query = it.take(60) }, Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(24.dp),
                        placeholder = { Text("Поиск по подписям и авторам", color = Color.White.copy(alpha = 0.6f)) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Color.White,
                            focusedBorderColor = Color.White, unfocusedBorderColor = Color.White.copy(alpha = 0.5f)
                        )
                    )
                    IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.Filled.Close, "Закрыть поиск", tint = Color.White) }
                } else {
                    Row(
                        Modifier.weight(1f).background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        listOf("для вас", "подписки", "новое").forEachIndexed { i, t ->
                            Box(
                                Modifier.weight(1f).clip(CircleShape)
                                    .background(if (tab == i) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .clickable { tab = i }.padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    t, maxLines = 1, style = MaterialTheme.typography.labelLarge,
                                    color = if (tab == i) MaterialTheme.colorScheme.onPrimary else Color.White.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(44.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).clickable { searching = true },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Filled.Search, "Поиск", tint = Color.White) }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(44.dp).background(MaterialTheme.colorScheme.primary, CircleShape).clickable(enabled = stage == null) { menu = true },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Filled.Add, "Создать", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(26.dp)) }
                    if (me != null) {
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(44.dp).clip(CircleShape).clickable { onOpenProfile(me.uid) }, contentAlignment = Alignment.Center) {
                            Avatar(me.avatarUrl, me.title.ifBlank { "?" }, size = 44.dp)
                        }
                    }
                }
            }
        }
        Box(
            Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 12.dp, top = 64.dp).size(46.dp)
                .background(if (channelsOnly) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f), CircleShape)
                .clickable { channelsOnly = !channelsOnly },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Filled.VideoLibrary, "Лента каналов", tint = if (channelsOnly) MaterialTheme.colorScheme.onPrimary else Color.White) }
        stage?.let {
            Row(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 72.dp).background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp)); Text(it, color = Color.White)
            }
        }
        toast?.let { t ->
            LaunchedEffect(t) { delay(3500); toast = null }
            Text(t, color = Color.White, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 130.dp, start = 24.dp, end = 24.dp)
                .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(16.dp)).padding(12.dp))
        }
    }

    if (menu) {
        AlertDialog(
            onDismissRequest = { menu = false }, shape = RoundedCornerShape(28.dp), title = { Text("Создать") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { menu = false; videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }, modifier = Modifier.fillMaxWidth()) {
                        Text("🎬  Видео (до 1 минуты)")
                    }
                    TextButton(onClick = { menu = false; slidesPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }, modifier = Modifier.fillMaxWidth()) {
                        Text("🖼  Фото со слайдами (до 10: картинки, гифки, видео)")
                    }
                }
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = { menu = false }) { Text("Отмена") } }
        )
    }

    // caption + "publish as" before publishing
    if (pickedVideo != null || pickedSlides.isNotEmpty()) {
        var caption by remember { mutableStateOf("") }
        var channels by remember { mutableStateOf<List<Chat>>(emptyList()) }
        var asChannel by remember { mutableStateOf<Chat?>(null) }
        LaunchedEffect(Unit) {
            val uid = me?.uid ?: return@LaunchedEffect
            channels = runCatching { container.repo.observeMyChats(uid).first() }.getOrDefault(emptyList()).filter { it.type == ChatType.CHANNEL && it.ownerId == uid }
            if (channels.size == 1) asChannel = channels.first()
        }
        val close = { pickedVideo = null; pickedSlides = emptyList() }
        AlertDialog(
            onDismissRequest = close, shape = RoundedCornerShape(28.dp),
            title = { Text(if (pickedVideo != null) "Новое видео" else "Фото со слайдами (${pickedSlides.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(caption, { caption = it.take(300) }, label = { Text("Подпись (необязательно)") })
                    Text("Канал (обязательно):", style = MaterialTheme.typography.labelLarge)
                    channels.forEach { ch ->
                        FilterChip(selected = asChannel?.id == ch.id, onClick = { asChannel = ch }, label = { Text("«${ch.name}»", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                    if (channels.isEmpty()) {
                        Text("Видео публикуются только от канала: у канала свой профиль с видео, подписчиками и баннером. Сначала создайте канал.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { pickedVideo = null; pickedSlides = emptyList(); onCreateChannel() }) { Text("Создать канал") }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = asChannel != null, onClick = {
                    val m = me; val v = pickedVideo; val sl = pickedSlides; val ch = asChannel; close()
                    if (m != null && ch != null) scope.launch {
                        val r = if (v != null) container.shorts.publish(m, v, caption, ch) { stage = it }
                        else container.shorts.publishSlides(m, sl, caption, ch) { stage = it }
                        r.onSuccess { toast = "Опубликовано"; all = container.shorts.cachedFeed(); tab = 2 }
                            .onFailure { toast = "Не опубликовано: " + (it.message ?: "ошибка") }
                        stage = null
                    }
                }) { Text("Опубликовать") }
            },
            dismissButton = { TextButton(onClick = close) { Text("Отмена") } }
        )
    }

    commentsFor?.let { s ->
        val list = remember(s.id) { mutableStateListOf<ShortComment>() }
        var text by remember(s.id) { mutableStateOf("") }
        var busy by remember(s.id) { mutableStateOf(true) }
        var replying by remember(s.id) { mutableStateOf<ShortComment?>(null) }
        LaunchedEffect(s.id) { runCatching { container.shorts.comments(s.id) }.onSuccess { list.clear(); list.addAll(it) }; busy = false }
        // top-level comments newest first, each followed by the answers to it (oldest first)
        val commenters by remember(list.size) { container.repo.observeUsers(list.map { it.authorId }.toSet()).catch { emit(emptyMap()) } }.collectAsState(emptyMap())
        val ordered = list.filter { it.replyTo.isEmpty() }.flatMap { top -> listOf(top) + list.filter { it.replyTo == top.id }.sortedBy { it.ts } }
        ModalBottomSheet(onDismissRequest = { commentsFor = null }) {
            Text("Комментарии", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            if (busy) CircularProgressIndicator(Modifier.padding(24.dp).align(Alignment.CenterHorizontally))
            else if (list.isEmpty()) Text("Пока нет комментариев. Напишите первым!", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            LazyColumn(Modifier.fillMaxWidth().height(320.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(ordered, key = { it.id }) { c ->
                    Row(Modifier.animateItem().padding(start = if (c.replyTo.isNotEmpty()) 36.dp else 0.dp, top = 6.dp, bottom = 6.dp)) {
                        Box(Modifier.clickable { commentsFor = null; onOpenProfile(c.authorId) }) { Avatar(c.authorAvatar, c.authorName.ifBlank { "?" }, size = if (c.replyTo.isNotEmpty()) 28.dp else 36.dp) }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            val cu = commenters[c.authorId]
                            NameWithBadges(c.authorName, cu?.verified == true, cu?.support == true, style = MaterialTheme.typography.labelLarge, badgeSize = 14.dp,
                                nick = cu?.nickColor.orEmpty(), maker = cu?.videoMaker == true,
                                modifier = Modifier.clickable { commentsFor = null; onOpenProfile(c.authorId) })
                            Text((if (c.replyName.isNotEmpty()) "@${c.replyName} " else "") + c.text)
                            Text("Ответить", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { replying = c }.padding(top = 2.dp))
                        }
                    }
                }
            }
            replying?.let { r ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Ответ для @${r.authorName}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    IconButton(onClick = { replying = null }) { Icon(Icons.Filled.Close, "Отменить ответ") }
                }
            }
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it.take(500) }, Modifier.weight(1f), placeholder = { Text(if (replying != null) "Ваш ответ" else "Комментарий") }, shape = RoundedCornerShape(24.dp))
                IconButton(onClick = {
                    val m = me ?: return@IconButton
                    val t = text.trim(); if (t.isEmpty()) return@IconButton
                    val r = replying
                    // an answer to an answer stays in the same thread (under the top-level comment)
                    val root = r?.let { it.replyTo.ifEmpty { it.id } }.orEmpty()
                    val toName = r?.authorName.orEmpty()
                    text = ""; replying = null
                    scope.launch {
                        container.shorts.addComment(s.id, m, t, s.authorId, root, toName).onSuccess { newId ->
                            list.add(0, ShortComment(newId, m.uid, m.title, m.avatarUrl, t, System.currentTimeMillis(), root, toName))
                            commentCount[s.id] = (commentCount[s.id] ?: s.comments) + 1
                            container.shorts.learn(s, 3.0)
                        }.onFailure { toast = "Не отправлено: " + (it.message ?: "ошибка") }
                    }
                }) { Icon(Icons.AutoMirrored.Filled.Send, "Отправить") }
            }
        }
    }
}

/** A photo post: slides you swipe sideways (and that advance by themselves); a slide is a picture, an animation or a short video. */
@Composable
internal fun SlidesView(s: Short, active: Boolean, paused: Boolean, gifLoader: ImageLoader, modifier: Modifier) {
    val pager = rememberPagerState { s.slides.size }
    LaunchedEffect(active, paused, pager.currentPage) {
        if (!active || paused || s.slides.size < 2) return@LaunchedEffect
        val cur = s.slides[pager.currentPage]
        delay(if (cur.isVideo) cur.dur.coerceIn(2, 15) * 1000L else 4000L)
        pager.animateScrollToPage((pager.currentPage + 1) % s.slides.size)
    }
    Box(modifier) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { i ->
            val sl = s.slides[i]
            if (sl.isVideo) ClipPlayer(sl.url, sl.thumb, prepare = active && abs(pager.currentPage - i) <= 1, play = active && !paused && pager.currentPage == i, modifier = Modifier.fillMaxSize(), active = active && pager.currentPage == i)
            else AsyncImage(model = sl.url, contentDescription = null, imageLoader = gifLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        if (s.slides.size > 1) Row(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 84.dp, start = 16.dp, end = 16.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            s.slides.indices.forEach { i ->
                Box(Modifier.weight(1f).height(3.dp).background(if (i <= pager.currentPage) Color.White else Color.White.copy(alpha = 0.35f), RoundedCornerShape(2.dp)))
            }
        }
    }
}
