package com.bliss.blisschat.ui.event

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bliss.blisschat.AppContainer
import com.bliss.blisschat.Session
import com.bliss.blisschat.data.event.PaintCodec
import com.bliss.blisschat.data.event.PaintDrawing
import com.bliss.blisschat.data.event.PaintState
import com.bliss.blisschat.data.event.PaintStroke
import com.bliss.blisschat.data.event.PaintTool
import com.bliss.blisschat.ui.components.Avatar
import com.bliss.blisschat.ui.components.BlissBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val QUICK = listOf(
    0xFF000000, 0xFFFFFFFF, 0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047,
    0xFF00ACC1, 0xFF1E88E5, 0xFF5E35B1, 0xFFD81B60, 0xFF6D4C41, 0xFF9E9E9E
).map { it.toInt() }

private val EMOJIS = listOf("😍", "🔥", "😂", "👏", "😮", "🥲", "💩", "❤️")

private class Floating(val id: String, val emoji: String, val x: Float)

/** Paint: the admin picks a topic, everybody draws it in 5 minutes, then the admin rates the pictures one by one. */
@Composable
fun PaintScreen(container: AppContainer, onBack: () -> Unit) {
    val session by container.session.collectAsState()
    val me = (session as? Session.Ready)?.user
    val isAdmin = me?.isAdmin == true
    val scope = rememberCoroutineScope()
    val state by remember { container.paint.observeState().catch { emit(PaintState()) } }.collectAsState(PaintState())

    var error by remember { mutableStateOf<String?>(null) }
    fun <T> launchOp(block: suspend () -> Result<T>) { scope.launch { block().onFailure { error = friendlyError(it.message) } } }

    Box(Modifier.fillMaxSize()) {
        BlissBackdrop(2)
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, onClick = onBack, modifier = Modifier.size(56.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
                }
                Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.weight(1f).height(56.dp)) {
                    Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.Center) {
                        Text("paint", style = MaterialTheme.typography.titleLarge)
                        val sub = when (state.phase) {
                            "draw" -> "тема: ${state.topic}"
                            "review" -> "админ оценивает рисунки"
                            "done" -> "раунд завершён"
                            else -> "ждём админа"
                        }
                        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f), maxLines = 1)
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            Spacer(Modifier.height(8.dp))
            when (state.phase) {
                "draw" -> DrawPhase(container, state, me, isAdmin, onBeginReview = { launchOp { container.paint.beginReview(state.roundId) } })
                "review" -> ReviewPhase(container, state, isAdmin, me?.uid.orEmpty(), onError = { error = it })
                "done" -> DonePhase(container, state, isAdmin, onReset = { launchOp { container.paint.reset() } })
                else -> LobbyPhase(isAdmin, onStart = { topic -> launchOp { container.paint.startRound(topic) } })
            }
        }
    }
}

@Composable
private fun LobbyPhase(isAdmin: Boolean, onStart: (String) -> Unit) {
    var topic by remember { mutableStateOf("") }
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (isAdmin) {
                Text("Выберите тему раунда", style = MaterialTheme.typography.titleMedium)
                Text("Все получат 5 минут, чтобы нарисовать её. Потом вы оцените рисунки от 1 до 10 звёзд.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(topic, { topic = it.take(40) }, singleLine = true, label = { Text("Тема, например: снеговик") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { if (topic.isNotBlank()) onStart(topic.trim()) }, enabled = topic.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Начать раунд (5 минут)") }
            } else {
                Text("Ждём админа", style = MaterialTheme.typography.titleMedium)
                Text("Как только админ выберет тему, начнётся раунд: у вас будет 5 минут, чтобы нарисовать её. Оставайтесь на этом экране.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun DrawPhase(container: AppContainer, state: PaintState, me: com.bliss.blisschat.data.UserProfile?, isAdmin: Boolean, onBeginReview: () -> Unit) {
    val scope = rememberCoroutineScope()
    val strokes = remember(state.roundId) { mutableStateListOf<PaintStroke>() }
    var tool by remember { mutableIntStateOf(0) }            // 0 brush, 1 eraser, 2 line, 3 rect, 4 oval, 5 fill
    var r by remember { mutableFloatStateOf(0f) }
    var g by remember { mutableFloatStateOf(0f) }
    var b by remember { mutableFloatStateOf(0f) }
    var size by remember { mutableFloatStateOf(0.012f) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var sent by remember(state.roundId) { mutableStateOf(0) }  // number of strokes already saved

    val start = if (state.startedAtMs > 0) state.startedAtMs else now
    val endAt = start + state.durationSec * 1000L
    val left = ((endAt - now) / 1000).coerceAtLeast(0)
    val over = now >= endAt

    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }

    fun save() {
        val m = me ?: return
        if (strokes.size == sent) return
        val snapshot = strokes.toList()
        sent = snapshot.size
        scope.launch { container.paint.submit(state.roundId, m, snapshot) }
    }
    LaunchedEffect(state.roundId) { while (true) { delay(10_000); save() } }
    LaunchedEffect(over) { if (over) save() }

    val color = Color(r, g, b)
    val activeColor = if (tool == 1) Color.White.toArgb() else color.toArgb()
    val activeTool = when (tool) { 0, 1 -> PaintTool.BRUSH; 2 -> PaintTool.LINE; 3 -> PaintTool.RECT; 4 -> PaintTool.OVAL; else -> PaintTool.FILL }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Нарисуйте: ${state.topic}", style = MaterialTheme.typography.titleMedium, maxLines = 2)
                }
                Text(
                    if (over) "время вышло" else "%d:%02d".format(left / 60, left % 60),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    color = if (!over && left < 30) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
        Surface(shape = RoundedCornerShape(20.dp), color = Color.White, modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f).border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))) {
            PaintBoard(strokes, activeTool, activeColor, size, enabled = !over, modifier = Modifier.fillMaxSize())
        }
        if (!over) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val names = listOf("Кисть", "Ластик", "Линия", "Квадрат", "Круг", "Заливка")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(names.size) { i ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (tool == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                                onClick = { tool = i }
                            ) {
                                Text(names[i], Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge,
                                    color = if (tool == i) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(QUICK) { c ->
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(Color(c)).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                    .clickable { val cc = Color(c); r = cc.red; g = cc.green; b = cc.blue; if (tool == 1) tool = 0 }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(color).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape))
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            ChannelSlider("R", r, Color(0xFFE53935)) { r = it; if (tool == 1) tool = 0 }
                            ChannelSlider("G", g, Color(0xFF43A047)) { g = it; if (tool == 1) tool = 0 }
                            ChannelSlider("B", b, Color(0xFF1E88E5)) { b = it; if (tool == 1) tool = 0 }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Толщина", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(70.dp))
                        Slider(size, { size = it }, valueRange = 0.004f..0.08f, modifier = Modifier.weight(1f))
                        Box(Modifier.size(((size * 600).coerceIn(4f, 40f)).dp).clip(CircleShape).background(color))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { strokes.removeLastOrNull() }) { Icon(Icons.AutoMirrored.Filled.Undo, null); Spacer(Modifier.width(4.dp)); Text("Отменить") }
                        TextButton(onClick = { strokes.clear() }) { Text("Очистить") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = { save() }) { Text("Сохранить") }
                    }
                }
            }
        }
        if (over && isAdmin) Button(onClick = { save(); onBeginReview() }, modifier = Modifier.fillMaxWidth()) { Text("Перейти к оценке рисунков") }
        if (over && !isAdmin) Text("Рисунок отправлен. Ждём, пока админ начнёт оценку.", textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(8.dp))
        if (!over && isAdmin) TextButton(onClick = { save(); onBeginReview() }, modifier = Modifier.fillMaxWidth()) { Text("Закончить раньше и перейти к оценке") }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ChannelSlider(label: String, value: Float, tint: Color, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(18.dp), style = MaterialTheme.typography.labelMedium, color = tint, fontWeight = FontWeight.Bold)
        Slider(value, onChange, modifier = Modifier.weight(1f).height(26.dp))
        Text((value * 255).roundToInt().toString(), Modifier.width(32.dp), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
    }
}

@Composable
private fun ReviewPhase(container: AppContainer, state: PaintState, isAdmin: Boolean, myUid: String, onError: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val uid = state.reviewUid
    val index = state.order.indexOf(uid)

    // the admin starts from the first picture
    LaunchedEffect(isAdmin, state.order, uid) {
        if (isAdmin && uid.isBlank() && state.order.isNotEmpty()) container.paint.showDrawing(state.order.first())
    }

    if (state.order.isEmpty()) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Никто ничего не нарисовал", style = MaterialTheme.typography.titleMedium)
                if (isAdmin) Button(onClick = { scope.launch { container.paint.finish() } }) { Text("Завершить раунд") }
            }
        }
        return
    }

    val drawing by remember(state.roundId, uid) { container.paint.observeDrawing(state.roundId, uid).catch { emit(null) } }.collectAsState(null)
    val reactions by remember(state.roundId, uid) { container.paint.observeReactions(state.roundId, uid).catch { emit(emptyList()) } }.collectAsState(emptyList())

    // new reactions fly up over the picture (the ones that were there on entering are skipped)
    val seen = remember(uid) { mutableSetOf<String>() }
    var firstBatch by remember(uid) { mutableStateOf(true) }
    val flying = remember(uid) { mutableStateListOf<Floating>() }
    LaunchedEffect(reactions) {
        if (firstBatch) { reactions.forEach { seen.add(it.id) }; firstBatch = false; return@LaunchedEffect }
        reactions.filter { seen.add(it.id) }.forEach { flying.add(Floating(it.id, it.emoji, (0.1f..0.9f).let { rg -> rg.start + (rg.endInclusive - rg.start) * kotlin.random.Random.nextFloat() })) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(drawing?.avatar.orEmpty(), drawing?.name?.ifBlank { "?" } ?: "?", 40.dp)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(drawing?.name.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text("тема: ${state.topic} · ${index + 1} из ${state.order.size}", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                val stars = drawing?.stars ?: 0
                Text(if (stars > 0) "★ $stars/10" else "ещё без оценки", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
            Surface(shape = RoundedCornerShape(20.dp), color = Color.White, modifier = Modifier.fillMaxSize().border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))) {
                PaintView(drawing?.let { PaintCodec.decode(it.strokes) }.orEmpty(), Modifier.fillMaxSize())
            }
            flying.forEach { f -> androidx.compose.runtime.key(f.id) { FloatingEmoji(f) { flying.remove(f) } } }
        }
        if (isAdmin) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Оценка", style = MaterialTheme.typography.labelLarge)
                    val current = drawing
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1..5, 6..10).forEach { range ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                range.forEach { n ->
                                    val sel = current?.stars == n
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                                        onClick = { current?.let { d -> scope.launch { container.paint.rate(state.roundId, d, n).onFailure { onError(it.message ?: "Ошибка") } } } },
                                        modifier = Modifier.weight(1f).height(44.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("$n", fontWeight = FontWeight.Bold, color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { if (index > 0) scope.launch { container.paint.showDrawing(state.order[index - 1]) } }, enabled = index > 0) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Spacer(Modifier.width(4.dp)); Text("Назад")
                        }
                        Spacer(Modifier.weight(1f))
                        if (index in 0 until state.order.size - 1) {
                            Button(onClick = { scope.launch { container.paint.showDrawing(state.order[index + 1]) } }) { Text("Дальше"); Spacer(Modifier.width(4.dp)); Icon(Icons.AutoMirrored.Filled.ArrowForward, null) }
                        } else {
                            Button(onClick = { scope.launch { container.paint.finish() } }) { Text("Завершить раунд") }
                        }
                    }
                }
            }
        } else {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (uid == myUid) "Это ваш рисунок" else "Бросайте реакции", style = MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(EMOJIS) { e ->
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), onClick = {
                                scope.launch { container.paint.react(state.roundId, myUid, uid, e).onFailure { onError(it.message ?: "Ошибка") } }
                            }, modifier = Modifier.size(52.dp)) { Box(contentAlignment = Alignment.Center) { Text(e, fontSize = 26.sp) } }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.FloatingEmoji(f: Floating, onDone: () -> Unit) {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, androidx.compose.animation.core.tween(1800)); onDone() }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.matchParentSize()) {
        val h = constraints.maxHeight
        val w = constraints.maxWidth
        Text(
            f.emoji, fontSize = 40.sp,
            modifier = Modifier.offset { IntOffset((w * f.x).roundToInt() - 40, (h * (0.9f - 0.8f * p.value)).roundToInt()) }.alpha(1f - p.value * 0.6f)
        )
    }
}

@Composable
private fun DonePhase(container: AppContainer, state: PaintState, isAdmin: Boolean, onReset: () -> Unit) {
    val all by remember(state.roundId) { container.paint.observeAll(state.roundId).catch { emit(emptyList()) } }.collectAsState(emptyList())
    val ranked = all.sortedByDescending { it.stars }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp)) {
                Text("Итоги раунда", style = MaterialTheme.typography.titleMedium)
                Text("тема: ${state.topic}. Звёзды добавлены в таблицу лидеров.", style = MaterialTheme.typography.bodySmall)
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ranked.size) { i ->
                val d = ranked[i]
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", Modifier.width(30.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Avatar(d.avatar, d.name.ifBlank { "?" }, 40.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(d.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            if (d.username.isNotBlank()) Text("@${d.username}", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                        Text(if (d.stars > 0) "★ ${d.stars}" else "—", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (isAdmin) Button(onClick = onReset, modifier = Modifier.fillMaxWidth()) { Text("Новая тема") }
    }
}

private fun friendlyError(m: String?): String =
    if (m != null && m.contains("PERMISSION_DENIED")) "Нет доступа. Опубликуйте актуальный firestore.rules: Firebase → Firestore → Правила → Опубликовать."
    else m ?: "Ошибка"
