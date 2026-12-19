package com.bliss.blisschat.ui.event

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bliss.blisschat.AppContainer
import com.bliss.blisschat.data.event.Score
import com.bliss.blisschat.ui.components.Avatar
import com.bliss.blisschat.ui.components.BlissBackdrop
import com.bliss.blisschat.ui.theme.ScallopShape
import kotlinx.coroutines.flow.catch

/** The mini-games of the event: the list of games and the leaders. */
@Composable
fun GamesScreen(container: AppContainer, onBack: () -> Unit, onWordly: () -> Unit, onPaint: () -> Unit) {
    val leaders by remember(container) { container.scores.observeLeaders(30).catch { emit(emptyList()) } }.collectAsState(initial = emptyList())
    Box(Modifier.fillMaxSize()) {
        BlissBackdrop(2)
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 120.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, onClick = onBack, modifier = Modifier.size(72.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
                }
            }
            item { GameRow("wordly", Icons.Filled.GridView, onWordly) }
            item { GameRow("paint", Icons.Filled.Brush, onPaint) }
            item {
                Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("лидеры", style = MaterialTheme.typography.titleLarge)
                        if (leaders.isEmpty()) Text("Пока никого. Сыграйте первыми!", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f))
                    }
                }
            }
            itemsIndexed(leaders, key = { _, s -> s.uid }) { i, s -> LeaderRow(i + 1, s) }
        }
    }
}

@Composable
private fun GameRow(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onPlay: () -> Unit) {
    Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.secondaryContainer, onClick = onPlay, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 22.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(44.dp))
            Spacer(Modifier.width(24.dp))
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            Box(Modifier.size(68.dp).clip(ScallopShape(9, 0.06f)).background(Color(0xFF4CC094)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, "Играть", tint = Color(0xFFE4F4EC), modifier = Modifier.size(34.dp))
            }
        }
    }
}

@Composable
private fun LeaderRow(place: Int, s: Score) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) { if (place <= 3) Medal(place) else Text("$place", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.width(8.dp))
            Avatar(s.avatar, s.name.ifBlank { "?" }, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(s.name.ifBlank { s.username }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (s.username.isNotBlank()) Text("@" + s.username, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.6f), maxLines = 1)
            }
            Text("${s.points}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(8.dp))
        }
    }
}

/** A medal for places 1 to 3: a coloured scalloped coin on two ribbons. */
@Composable
private fun Medal(place: Int) {
    val coin = when (place) { 1 -> Color(0xFFFFE600); 2 -> Color(0xFFC9D1D9); else -> Color(0xFFD99058) }
    Box(Modifier.size(44.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            // ribbons first, the coin covers their upper ends
            listOf(-1f, 1f).forEach { side ->
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * (0.5f + side * 0.04f), w * 0.55f)
                    lineTo(w * (0.5f + side * 0.22f), w * 0.55f)
                    lineTo(w * (0.5f + side * 0.34f), w * 0.98f)
                    lineTo(w * (0.5f + side * 0.16f), w * 0.98f)
                    close()
                }
                drawPath(path, Color(0xFFD40000))
            }
        }
        Box(Modifier.align(Alignment.TopCenter).size(32.dp).clip(ScallopShape(8, 0.09f)).background(coin))
    }
}
