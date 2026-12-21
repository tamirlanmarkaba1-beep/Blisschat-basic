package com.bliss.blisschat.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bliss.blisschat.AppContainer
import kotlinx.coroutines.launch
import com.bliss.blisschat.data.Chat
import com.bliss.blisschat.ui.components.Avatar
import com.bliss.blisschat.ui.components.BlissBackdrop
import com.bliss.blisschat.ui.components.NameWithBadges
import com.bliss.blisschat.ui.components.PillTextField

@Composable
fun AdminScreen(container: AppContainer, onBack: () -> Unit) {
    val vm: AdminViewModel = viewModel(factory = container.factory())
    val groups by vm.groups.collectAsStateWithLifecycle()
    val found by vm.found.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var toDelete by remember { mutableStateOf<Chat?>(null) }

    Box(Modifier.fillMaxSize()) {
        BlissBackdrop(2)
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp, 16.dp, 130.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
                    Text("администратор", style = MaterialTheme.typography.headlineSmall)
                }
            }
            item {
                Card {
                    Text("Значки пользователя", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    PillTextField(query, { query = it.trim().removePrefix("@") }, "@username", leading = Icons.Filled.Search,
                        trailing = { TextButton(onClick = { vm.find(query) }, enabled = query.length >= 3) { Text("Найти") } })
                    found?.let { u ->
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(u.avatarUrl, u.title, 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Column { NameWithBadges(u.title, u.verified, u.support); Text("@${u.username}", style = MaterialTheme.typography.bodySmall) }
                        }
                        Spacer(Modifier.height(8.dp))
                        ToggleRow("Верифицирован", u.verified) { vm.setVerified(it) }
                        ToggleRow("blisschat Support", u.support) { vm.setSupport(it) }
                        ToggleRow("Модератор плагинов", u.moderator) { vm.setModerator(it) }
                        ToggleRow("Премиум «видодел»", u.videoMaker) { vm.setPremium(it) }
                        Spacer(Modifier.height(8.dp))
                        Text("🪙 Блисс коины: ${u.coins}", style = MaterialTheme.typography.titleMedium)
                        var amount by remember(u.uid) { mutableStateOf("") }
                        Spacer(Modifier.height(6.dp))
                        PillTextField(amount, { amount = it.filter { ch -> ch.isDigit() }.take(9) }, "Сколько коинов")
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.Button(enabled = amount.isNotEmpty(), onClick = { vm.grantCoins(amount.toLong()); amount = "" }) { Text("Выдать") }
                            androidx.compose.material3.FilledTonalButton(enabled = amount.isNotEmpty(), onClick = { vm.grantCoins(-amount.toLong()); amount = "" }) { Text("Забрать") }
                        }
                    }
                    status?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                }
            }
            item {
                Card {
                    Text("🎄 Новогодний кейс", style = MaterialTheme.typography.titleMedium)
                    var n by remember { mutableStateOf("1") }
                    var confirmAll by remember { mutableStateOf(false) }
                    Spacer(Modifier.height(6.dp))
                    PillTextField(n, { n = it.filter { ch -> ch.isDigit() }.take(4) }, "Сколько кейсов")
                    val count = n.toLongOrNull() ?: 0L
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Button(enabled = count > 0, onClick = { vm.giveCaseSelf(count) }) { Text("Себе") }
                        androidx.compose.material3.FilledTonalButton(enabled = count > 0 && found != null, onClick = { vm.giveCase(count) }) { Text(found?.let { "@" + it.username } ?: "Найденному") }
                    }
                    androidx.compose.material3.FilledTonalButton(enabled = count > 0, onClick = { confirmAll = true }, modifier = Modifier.padding(top = 6.dp)) { Text("Всем аккаунтам") }
                    if (confirmAll) AlertDialog(
                        onDismissRequest = { confirmAll = false }, shape = RoundedCornerShape(28.dp),
                        title = { Text("Выдать всем?") }, text = { Text("Каждый аккаунт получит кейсов: $count.") },
                        confirmButton = { TextButton(onClick = { vm.giveCaseAll(count); confirmAll = false }) { Text("Выдать") } },
                        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Отмена") } }
                    )
                    status?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                }
            }
            item {
                Card {
                    Text("🪙 Перенос на Supabase", style = MaterialTheme.typography.titleMedium)
                    Text("Один раз после выполнения supabase/economy.sql: копирует коины, покупки и кейсы всех аккаунтов из Firestore. Повторное нажатие ничего не ломает.", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    androidx.compose.material3.Button(onClick = { vm.importWallets() }, modifier = Modifier.padding(top = 8.dp)) { Text("Перенести балансы") }
                }
            }
            item {
                Card {
                    Text("🎛 Подкрутка шансов кейса", style = MaterialTheme.typography.titleMedium)
                    Text("Работает только когда кейс открываете вы. У остальных шансы равные: по 20 %.", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val saved by container.settings.settings.collectAsStateWithLifecycle(initialValue = null)
                    val names = listOf("Снегопад", "Гирлянда", "Рамка", "Зимняя тема", "Премиум пузырь")
                    val w = remember { androidx.compose.runtime.mutableStateListOf(20f, 20f, 20f, 20f, 20f) }
                    var loadedRig by remember { mutableStateOf(false) }
                    androidx.compose.runtime.LaunchedEffect(saved?.evRig) {
                        val parts = saved?.evRig.orEmpty().split(',').mapNotNull { it.trim().toFloatOrNull() }
                        if (!loadedRig && saved != null) {
                            if (parts.size == 5) parts.forEachIndexed { i, v -> w[i] = v.coerceIn(0f, 100f) }
                            loadedRig = true
                        }
                    }
                    val sum = w.sum()
                    names.forEachIndexed { i, name ->
                        val pct = if (sum > 0f) w[i] / sum * 100f else 0f
                        Text("$name: ${"%.0f".format(pct)}%", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge)
                        androidx.compose.material3.Slider(w[i], { w[i] = it.coerceIn(0f, 100f) }, valueRange = 0f..100f)
                    }
                    val scopeRig = androidx.compose.runtime.rememberCoroutineScope()
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Button(enabled = sum > 0f, onClick = {
                            scopeRig.launch { container.settings.setEvRig(w.joinToString(",") { it.toInt().toString() }) }
                            vm.say("Подкрутка сохранена")
                        }) { Text("Сохранить") }
                        androidx.compose.material3.FilledTonalButton(onClick = {
                            w[0] = 20f; w[1] = 20f; w[2] = 20f; w[3] = 20f; w[4] = 20f
                            scopeRig.launch { container.settings.setEvRig("") }
                            vm.say("Подкрутка выключена")
                        }) { Text("Честные шансы") }
                    }
                    androidx.compose.material3.FilledTonalButton(onClick = {
                        w[0] = 0f; w[1] = 0f; w[2] = 0f; w[3] = 0f; w[4] = 100f
                    }, modifier = Modifier.padding(top = 6.dp)) { Text("Всегда пузырь") }
                }
            }
            item { Text("Группы", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 8.dp)) }
            if (groups.isEmpty()) item { Text("Групп пока нет", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(groups, key = { it.id }) { g ->
                Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar("", g.name, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            NameWithBadges(g.name, g.verified, false)
                            Text("${g.members.size} участн.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(g.verified, { vm.setGroupVerified(g, it) })
                        IconButton(onClick = { toDelete = g }) { Icon(Icons.Filled.Delete, "Удалить", tint = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }

    toDelete?.let { g ->
        AlertDialog(
            onDismissRequest = { toDelete = null }, shape = RoundedCornerShape(28.dp),
            title = { Text("Удалить «${g.name}»?") }, text = { Text("Группа и все сообщения исчезнут у всех участников.") },
            confirmButton = { TextButton(onClick = { vm.deleteGroup(g); toDelete = null }) { Text("Удалить", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label); Switch(checked, onChange)
    }
}
