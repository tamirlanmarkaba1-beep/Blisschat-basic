package com.bliss.blisschat.ui.event

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bliss.blisschat.AppContainer
import com.bliss.blisschat.R
import com.bliss.blisschat.Session
import com.bliss.blisschat.data.Chat
import com.bliss.blisschat.data.ChatType
import com.bliss.blisschat.data.event.EventItem
import com.bliss.blisschat.ui.components.BlissBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private data class Reveal(val item: EventItem, val duplicate: Boolean)

/** Settings → Ивент: the New Year case, what has dropped and what is worn. */
@Composable
fun EventScreen(container: AppContainer, onBack: () -> Unit) {
    val session by container.session.collectAsState()
    val me = (session as? Session.Ready)?.user
    val settings by container.settings.settings.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf(0) }          // 0 idle, 1 opening (dark + glow), 2 result
    var reveal by remember { mutableStateOf<Reveal?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var channels by remember { mutableStateOf<List<Chat>>(emptyList()) }

    LaunchedEffect(me?.uid) {
        val uid = me?.uid ?: return@LaunchedEffect
        channels = runCatching { container.repo.observeMyChats(uid).first() }.getOrDefault(emptyList())
            .filter { it.type == ChatType.CHANNEL && it.ownerId == uid }
    }
    // a roll that was paid but not collected (the connection dropped) is finished here
    LaunchedEffect(me?.pendingRoll) {
        val m = me ?: return@LaunchedEffect
        if (m.pendingRoll && phase == 0) {
            runCatching { container.event.claim(m.uid) }.getOrNull()?.let { (item, dup) -> reveal = Reveal(item, dup); phase = 2 }
        }
    }

    fun open() {
        val m = me ?: return
        if (phase != 0 || (m.cases <= 0 && !m.pendingRoll)) return
        message = null; phase = 1
        scope.launch {
            val started = System.currentTimeMillis()
            val res = if (m.pendingRoll) runCatching { container.event.claim(m.uid)!! } else container.event.open(m.uid)
            val wait = 2300 - (System.currentTimeMillis() - started)
            if (wait > 0) delay(wait)
            res.onSuccess { (item, dup) -> reveal = Reveal(item, dup); phase = 2 }
                .onFailure { message = "Не удалось открыть кейс: " + (it.message ?: "ошибка") + ". Попробуйте ещё раз."; phase = 0 }
        }
    }

    Box(Modifier.fillMaxSize()) {
        BlissBackdrop(2)
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 130.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
                    Text("Ивент · Новый год", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                }
            }
            item {
                val cases = me?.cases ?: 0L
                Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (cases > 0 || me?.pendingRoll == true) {
                            Image(painterResource(R.drawable.ev_case), "Новогодний кейс", Modifier.fillMaxWidth(0.7f).clickable { open() }, contentScale = ContentScale.Fit)
                            Spacer(Modifier.height(8.dp))
                            Text("Новогодний кейс × $cases", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { open() }, enabled = phase == 0) { Text(if (me?.pendingRoll == true) "Забрать выпавшее" else "Открыть кейс") }
                        } else {
                            Image(painterResource(R.drawable.ev_case), null, Modifier.fillMaxWidth(0.55f).alpha(0.5f), contentScale = ContentScale.Fit)
                            Spacer(Modifier.height(8.dp))
                            Text("Кейсов нет", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("Кейс выдаёт администратор. Когда он появится, его можно будет открыть здесь.", style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
            }
            message?.let { m -> item { Text(m, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 8.dp)) } }
            item { Text("Что может выпасть", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp, top = 6.dp)) }
            EventItem.values().forEach { it0 ->
                item(key = it0.id) { ItemCard(it0, me, settings, channels, container, scope) { message = it } }
            }
            item {
                Text(
                    "Повторный предмет возвращается коинами: снегопад +100, гирлянда +250, рамка +500, тема +2500, пузырь +6000.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        }

        // opening: the screen darkens, the case shakes in a yellow glow, then the item appears
        if (phase != 0) OpeningOverlay(phase, reveal) { phase = 0; reveal = null }
    }
}

@Composable
private fun OpeningOverlay(phase: Int, reveal: Reveal?, onClose: () -> Unit) {
    val dim by animateFloatAsState(if (phase >= 1) 0.88f else 0f, tween(600), label = "dim")
    val inf = rememberInfiniteTransition(label = "glow")
    val pulse by inf.animateFloat(0.75f, 1.15f, infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")
    val shake by inf.animateFloat(-6f, 6f, infiniteRepeatable(tween(90, easing = LinearEasing), RepeatMode.Reverse), label = "shake")
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)).clickable(enabled = phase == 2) { onClose() }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            val r = size.minDimension * 0.62f * (if (phase == 1) pulse else 1.25f)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE066).copy(alpha = 0.95f), Color(0xFFFFB300).copy(alpha = 0.45f), Color.Transparent), c, r), r, c)
        }
        if (phase == 1) {
            Image(painterResource(R.drawable.ev_case), null, Modifier.fillMaxWidth(0.62f).rotate(shake), contentScale = ContentScale.Fit)
        }
        AnimatedVisibility(phase == 2 && reveal != null, enter = fadeIn(tween(400)) + scaleIn(tween(500), initialScale = 0.4f)) {
            reveal?.let { r ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(28.dp)) {
                    Text("Выпало", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    ItemArt(r.item, Modifier.size(150.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(r.item.title, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(
                        if (r.duplicate) "Уже было: возвращено ${r.item.refund} коинов" else "Шанс выпадения ${r.item.chance}%",
                        color = Color(0xFFFFE066), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(18.dp))
                    TextButton(onClick = onClose) { Text("Отлично", color = Color.White) }
                }
            }
        }
    }
}

/** A picture of an item: the real image where there is one, otherwise a simple emblem. */
@Composable
private fun ItemArt(item: EventItem, modifier: Modifier) {
    when (item) {
        EventItem.FRAME -> Image(painterResource(R.drawable.ev_frame), null, modifier, contentScale = ContentScale.Fit)
        EventItem.GARLAND -> Image(painterResource(R.drawable.ev_garland), null, modifier, contentScale = ContentScale.Fit)
        EventItem.BUBBLE -> Image(painterResource(R.drawable.ev_candy), null, modifier, contentScale = ContentScale.Fit)
        else -> Box(modifier, contentAlignment = Alignment.Center) {
            Text(if (item == EventItem.SNOW) "❄️" else "🧊", style = MaterialTheme.typography.displayLarge)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemCard(
    item: EventItem, me: com.bliss.blisschat.data.UserProfile?, settings: com.bliss.blisschat.data.AppSettings?, channels: List<Chat>,
    container: AppContainer, scope: kotlinx.coroutines.CoroutineScope, onMessage: (String) -> Unit
) {
    val owned = me?.ev(item.id) == true
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ItemArt(item, Modifier.size(54.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                    Text("Шанс ${item.chance}% · " + if (owned) "есть" else "нет", style = MaterialTheme.typography.labelMedium,
                        color = if (owned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(item.desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (owned && me != null) {
                                when (item) {
                    EventItem.SNOW -> ToggleRow("Включить снегопад", settings?.evSnow != false) { v -> scope.launch { container.settings.setEvSnow(v) } }
                    EventItem.THEME -> ToggleRow("Включить зимнюю тему", settings?.evWinter != false) { v -> scope.launch { container.settings.setEvWinter(v) } }
                    EventItem.FRAME -> ToggleRow("Надеть рамку", me.evFrame) { v -> scope.launch { container.event.setFrame(me.uid, v).let { r -> r.onFailure { onMessage(it.message ?: "Не удалось") } } } }
                    EventItem.BUBBLE -> ToggleRow("Надеть пузырь", me.evBubble) { v -> scope.launch { container.event.setBubble(me.uid, v).let { r -> r.onFailure { onMessage(it.message ?: "Не удалось") } } } }
                    EventItem.GARLAND -> {
                        Text("Где носить (видят все):", style = MaterialTheme.typography.labelLarge)
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = me.garlandTarget.isEmpty(), onClick = { scope.launch { container.event.setGarland(me.uid, "").onFailure { onMessage(it.message ?: "Не удалось") } } }, label = { Text("Не носить") })
                            FilterChip(selected = me.garlandTarget == "account", onClick = { scope.launch { container.event.setGarland(me.uid, "account").onFailure { onMessage(it.message ?: "Не удалось") } } }, label = { Text("Мой аккаунт") })
                            channels.forEach { ch ->
                                FilterChip(selected = me.garlandTarget == ch.id, onClick = { scope.launch { container.event.setGarland(me.uid, ch.id).onFailure { onMessage(it.message ?: "Не удалось") } } }, label = { Text("Канал «${ch.name}»") })
                            }
                        }
                        if (channels.isEmpty()) Text("Своих каналов пока нет.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked, onChange)
    }
}
