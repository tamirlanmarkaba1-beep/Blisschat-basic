package com.bliss.blisschat.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bliss.blisschat.AppContainer
import com.bliss.blisschat.ui.components.BouncyButton
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Runs a few real requests against Firebase and prints the exact answer of each, so a "Нет доступа" can be traced to its cause. */
@Composable
fun DiagnosticsPage(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf("Нажмите «Проверить».") }
    var busy by remember { mutableStateOf(false) }

    SettingsPage("диагностика", onBack) {
        Spacer(Modifier.height(4.dp))
        SCard {
            Text(
                "Проверка делает несколько настоящих запросов к Firebase и показывает ответ на каждый. " +
                    "Если что-то не работает, сделайте скриншот результата.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            BouncyButton(if (busy) "Проверяю…" else "Проверить", enabled = !busy, onClick = {
                busy = true; report = ""
                scope.launch {
                    fun add(s: String) { report += s + "\n" }
                    val fa = FirebaseAuth.getInstance().currentUser
                    add("Версия: ${com.bliss.blisschat.BuildConfig.VERSION_NAME}")
                    add("Вход: ${if (fa == null) "НЕТ (не авторизован в Firebase!)" else "${fa.uid.take(6)}… ${fa.email}"}")
                    val db = FirebaseFirestore.getInstance()
                    suspend fun step(name: String, block: suspend () -> String): Boolean {
                        val r = runCatching { block() }
                        add(r.fold({ "OK   $name: $it" }, { e ->
                            val code = (e as? FirebaseFirestoreException)?.code?.name ?: e::class.java.simpleName
                            "FAIL $name: $code ${e.message.orEmpty().take(90)}"
                        }))
                        return r.isSuccess
                    }
                    val srv = com.google.firebase.firestore.Source.SERVER
                    var rulesNew = true; var getOk = true; var memberOk: Boolean? = null; var msgsOk: Boolean? = null
                    val uid = fa?.uid
                    if (fa != null) {
                        val tk = runCatching { fa.getIdToken(true).await() }
                        add(tk.fold({ "OK   ключ входа обновлён (истекает ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date((it.expirationTimestamp) * 1000))})" },
                            { "FAIL ключ входа не обновляется: ${it.message.orEmpty().take(100)}" }))
                        add("Время телефона: ${java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date())} (оно должно быть точным)")
                    }
                    if (uid != null) {
                        step("мой профиль (с сервера)") { if (db.collection("users").document(uid).get(com.google.firebase.firestore.Source.SERVER).await().exists()) "есть" else "нет документа" }
                        rulesNew = step("правила: на сервере версия v6") { db.collection("ruleprobe").document("v6").get(srv).await(); "новые правила опубликованы" }
                        getOk = step("правила: get() работает") { db.collection("getprobe").document("x").get(srv).await(); "работает" }
                        var firstChat: String? = null
                        step("список моих чатов") {
                            val q = db.collection("chats").whereArrayContains("members", uid).limit(20).get(com.google.firebase.firestore.Source.SERVER).await()
                            firstChat = q.documents.firstOrNull()?.id
                            "${q.size()} шт."
                        }
                        step("каталог каналов") { "${db.collection("chatNames").limit(5).get().await().size()} шт." }
                        step("официальный канал") { val d = db.collection("chats").document("blisschat").get().await(); if (d.exists()) "есть, участников ${(d.get("members") as? List<*>)?.size}" else "нет" }
                        // Messages and call signals live in Supabase: the token comes from the Cloudflare Worker
                        var sbOk = false
                        step("Supabase: доступ (токен от Worker)") {
                            com.bliss.blisschat.data.supabase.SupabaseApi.refreshSoon()
                            com.bliss.blisschat.data.supabase.SupabaseApi.getArray("/rest/v1/group_calls?select=chat_id&limit=1")
                            sbOk = true
                            "токен выдан и принят"
                        }
                        if (sbOk) {
                            step("Supabase: кошелёк, магазин, кейсы (economy.sql)") {
                                val w = com.bliss.blisschat.data.economy.WalletStore.fetch(listOf(uid))[uid]
                                if (w == null) "таблица есть, но вашей записи нет: админ должен нажать «Перенести балансы»" else "коинов ${w.coins}, предметов ${w.owned.size}, кейсов ${w.cases}"
                            }
                        }
                        if (sbOk) firstChat?.let { id ->
                            step("Supabase: сообщения чата $id") { "${com.bliss.blisschat.data.supabase.SupabaseChat.latest(id, 5).size} шт. (последние)" }
                        }
                        firstChat?.let { id ->
                            step("чат $id: документ") { if (db.collection("chats").document(id).get().await().exists()) "читается" else "нет" }
                            memberOk = step("правила: членство в чате $id через get()") { db.collection("getprobe2").document(id).get(srv).await(); "ок" }
                            msgsOk = step("чат $id: сообщения (без get)") { "${db.collection("chats").document(id).collection("messages").whereArrayContains("members", uid).orderBy(com.google.firebase.firestore.FieldPath.documentId()).limit(1).get(com.google.firebase.firestore.Source.SERVER).await().size()} шт." }
                            step("чат $id: запись статистики") {
                                db.collection("chats").document(id).collection("stats").document(uid)
                                    .set(mapOf("minutes" to 0, "messages" to 0, "selfTag" to "", "ts" to System.currentTimeMillis())).await(); "записано"
                            }
                        }
                    }
                    add("\nВЫВОД: " + when {
                        uid == null -> "нет входа в аккаунт."
                        reportHasSupabaseFail(report) -> "сообщения и звонки идут через Supabase и сейчас не работают: см. строки «Supabase» выше. Частые причины: не выполнен supabase/chat.sql, в Cloudflare Worker не задан секрет SUPABASE_JWT_SECRET или Worker не обновлён."
                        !rulesNew -> "на сервере ДРУГИЕ (старые) правила. Откройте Firebase → Firestore → Rules, вставьте весь firestore.rules из проекта, нажмите «Опубликовать» и убедитесь, что нет красной ошибки."
                        !getOk && msgsOk == true -> "get() в правилах не работает (проблема проекта Firebase), но сообщения читаются в обход него — сообщения и фото должны работать. Не работает только то, что в правилах смотрит в чужие документы (статистика групп, часть остального)."
                        !getOk -> "правила новые, но get() внутри правил не работает, и сообщения без него тоже не читаются. Пришлите этот отчёт."
                        memberOk == false -> "get() работает, но проверка «вы участник чата» не проходит: данные чата не совпадают с правилами. Пришлите отчёт."
                        msgsOk == false -> "правила и get() в порядке, но сообщения всё равно закрыты. Пришлите этот отчёт."
                        else -> "связь и правила в порядке."
                    })
                    add("\nКвота: если везде «RESOURCE_EXHAUSTED» — исчерпан дневной лимит Firebase; «PERMISSION_DENIED» — правила; «UNAVAILABLE» — нет сети.")
                    busy = false
                }
            })
            Spacer(Modifier.height(12.dp))
            Text(report, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

private fun reportHasSupabaseFail(report: String) = report.lines().any { it.startsWith("FAIL Supabase") }
