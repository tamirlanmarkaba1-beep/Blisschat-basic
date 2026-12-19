package com.bliss.blisschat.ui.event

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bliss.blisschat.AppContainer
import com.bliss.blisschat.Session
import com.bliss.blisschat.data.event.WordsRu
import com.bliss.blisschat.ui.components.BlissBackdrop
import kotlinx.coroutines.launch

private val Green = Color(0xFF3FA66B)
private val Yellow = Color(0xFFD9A62E)
private val Gray = Color(0xFF4B5557)

private val KEY_ROWS = listOf("йцукенгшщзхъ", "фывапролджэ", "ячсмитьбю")

/** 0 = the letter is not in the word (grey), 1 = it is, but elsewhere (yellow), 2 = on the right place (green). */
private fun evaluate(guess: String, answer: String): IntArray {
    val res = IntArray(5)
    val left = HashMap<Char, Int>()
    for (i in 0 until 5) if (guess[i] == answer[i]) res[i] = 2 else left[answer[i]] = (left[answer[i]] ?: 0) + 1
    for (i in 0 until 5) if (res[i] != 2) {
        val n = left[guess[i]] ?: 0
        if (n > 0) { res[i] = 1; left[guess[i]] = n - 1 }
    }
    return res
}

private fun today(): Long = System.currentTimeMillis() / 86_400_000L

/** Wordly: guess a Russian word of five letters in six tries. One word a day (the same for the whole day) gives points. */
@Composable
fun WordlyScreen(container: AppContainer, onBack: () -> Unit) {
    val session by container.session.collectAsState()
    val me = (session as? Session.Ready)?.user
    val scope = rememberCoroutineScope()

    var loaded by remember { mutableStateOf(false) }
    var scored by remember { mutableStateOf(true) }          // this game gives points
    var answer by remember { mutableStateOf("") }
    val guesses = remember { mutableStateListOf<String>() }
    var current by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(0) }              // 0 playing, 1 won, 2 lost
    var gained by remember { mutableStateOf(0) }
    var hint by remember { mutableStateOf<String?>(null) }
    val keys = remember { mutableStateMapOf<Char, Int>() }

    fun newGame(isScored: Boolean) {
        guesses.clear(); keys.clear(); current = ""; status = 0; gained = 0; hint = null
        scored = isScored
        val words = WordsRu.answers
        answer = if (isScored) words[Math.floorMod(((me?.uid.orEmpty()) + today()).hashCode(), words.size)] else words.random()
    }

    LaunchedEffect(me?.uid) {
        val uid = me?.uid ?: return@LaunchedEffect
        val played = container.scores.my(uid)?.wordlyDay == today()
        newGame(!played)
        if (played) hint = "Слово дня уже сыграно. Это игра для тренировки, очки не начисляются."
        loaded = true
    }

    fun submit() {
        if (status != 0 || !loaded) return
        if (current.length < 5) { hint = "Нужно 5 букв"; return }
        val g = WordsRu.normalize(current)
        val res = evaluate(g, answer)
        g.forEachIndexed { i, ch -> if ((keys[ch] ?: -1) < res[i]) keys[ch] = res[i] }
        guesses.add(g); current = ""; hint = null
        val won = g == answer
        if (won || guesses.size >= 6) {
            status = if (won) 1 else 2
            val pts = if (won) 7 - guesses.size else 0
            gained = if (scored) pts else 0
            val m = me
            if (scored && m != null) scope.launch { container.scores.addOwn(m, pts.toLong(), today()) }
        }
    }

    fun press(ch: Char) { if (status == 0 && current.length < 5) { current += ch; hint = null } }
    fun erase() { if (status == 0 && current.isNotEmpty()) current = current.dropLast(1) }

    Box(Modifier.fillMaxSize()) {
        BlissBackdrop(2)
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, onClick = onBack, modifier = Modifier.size(56.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
                }
                Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.weight(1f).height(56.dp)) {
                    Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.Center) {
                        Text("wordly", style = MaterialTheme.typography.titleLarge)
                        Text(if (scored) "слово дня · очки: 6 за первую попытку … 1 за шестую" else "тренировка · без очков", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f), maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            // the board: six rows of five cells
            Column(Modifier.widthIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in 0 until 6) {
                    val word = when { r < guesses.size -> guesses[r]; r == guesses.size && status == 0 -> current; else -> "" }
                    val res = if (r < guesses.size) evaluate(guesses[r], answer) else null
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (c in 0 until 5) {
                            val ch = word.getOrNull(c)
                            val bg = when (res?.get(c)) { 2 -> Green; 1 -> Yellow; 0 -> Gray; else -> Color.Transparent }
                            Box(
                                Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(bg)
                                    .then(if (res == null) Modifier.border(2.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (ch != null) 0.9f else 0.35f), RoundedCornerShape(12.dp)) else Modifier),
                                contentAlignment = Alignment.Center
                            ) { if (ch != null) Text(ch.uppercase(), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = if (res != null) Color.White else MaterialTheme.colorScheme.onSurface) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                when {
                    status == 1 -> Text(if (scored) "Верно! +$gained очк." else "Верно!", style = MaterialTheme.typography.titleLarge, color = Green)
                    status == 2 -> Text("Слово: ${answer.uppercase()}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.error)
                    hint != null -> Text(hint!!, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }
            }
            if (status != 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { newGame(false) }) { Text("Ещё слово (без очков)") }
                    TextButton(onClick = onBack) { Text("К играм") }
                }
            }
            Spacer(Modifier.weight(1f))

            // the keyboard of the game: the colour of a key tells what is known about the letter
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                KEY_ROWS.forEachIndexed { idx, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (idx == 2) SpecialKey(Modifier.weight(1.5f), Icons.AutoMirrored.Filled.KeyboardReturn, "Ввод") { submit() }
                        row.forEach { ch -> LetterKey(Modifier.weight(1f), ch, keys[ch]) { press(ch) } }
                        if (idx == 2) SpecialKey(Modifier.weight(1.5f), Icons.AutoMirrored.Filled.Backspace, "Стереть") { erase() }
                    }
                }
            }
        }
    }
}

@Composable
private fun LetterKey(modifier: Modifier, ch: Char, state: Int?, onClick: () -> Unit) {
    val bg = when (state) { 2 -> Green; 1 -> Yellow; 0 -> Gray.copy(alpha = 0.55f); else -> MaterialTheme.colorScheme.secondaryContainer }
    val fg = if (state == null) MaterialTheme.colorScheme.onSecondaryContainer else Color.White
    Box(modifier.height(52.dp).clip(RoundedCornerShape(10.dp)).background(bg).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(ch.uppercase(), color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SpecialKey(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Box(modifier.height(52.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = MaterialTheme.colorScheme.onPrimary)
    }
}
