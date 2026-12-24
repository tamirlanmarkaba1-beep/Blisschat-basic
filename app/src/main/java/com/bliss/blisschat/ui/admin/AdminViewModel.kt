package com.bliss.blisschat.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bliss.blisschat.AppContainer
import com.bliss.blisschat.Session
import com.bliss.blisschat.data.Chat
import com.bliss.blisschat.data.UserProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AdminViewModel(private val c: AppContainer) : ViewModel() {
    private val me: StateFlow<UserProfile?> = c.session.map { (it as? Session.Ready)?.user }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val groups: StateFlow<List<Chat>> = c.repo.observeAllGroups().catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _found = MutableStateFlow<UserProfile?>(null)
    val found: StateFlow<UserProfile?> = _found.asStateFlow()
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    /** Server texts are cryptic: explain what to do. */
    private fun friendly(m: String?): String = when {
        m == null -> "Ошибка"
        m.contains("Только для админа", true) || m.contains("401") || m.contains("JWT", true) ->
            "Supabase не считает вас админом. Обновите Worker: загрузите cloudflare-worker/worker.js (workflow «deploy worker»), убедитесь, что economy.sql выполнен, затем полностью перезапустите приложение."
        m.contains("PERMISSION_DENIED") -> "Нет доступа: опубликуйте актуальный firestore.rules."
        m.contains("Could not find the function", true) || m.contains("PGRST202") -> "В Supabase нет функций экономики: выполните supabase/economy.sql в SQL Editor."
        else -> m
    }

    fun clearStatus() { _status.value = null }
    fun say(text: String) { _status.value = text }

    fun find(username: String) {
        viewModelScope.launch {
            val u = runCatching { c.repo.findUserByUsername(username) }.getOrNull()
            _found.value = u
            _status.value = if (u == null) "Пользователь не найден" else null
        }
    }

    private fun refresh() { _found.value?.let { find(it.username) } }

    fun setVerified(v: Boolean) = act { u, a -> c.repo.setVerified(a, u.uid, v) }
    fun setSupport(v: Boolean) = act { u, a -> c.repo.setSupport(a, u.uid, v) }
    fun setModerator(v: Boolean) = act { u, a -> c.repo.setModerator(a, u.uid, v) }

    /** Gives (or, with a negative number, takes away) Bliss coins. */
    fun grantCoins(amount: Long) = act { u, _ -> c.economy.adminGrantCoins(u.uid, amount) }
    fun setPremium(v: Boolean) = act { u, _ -> c.economy.adminGrantItem(u.uid, com.bliss.blisschat.data.economy.Shop.PREMIUM, v) }

    /** New Year event: cases for the found user, for the admin himself, and for every account. */
    fun giveCase(count: Long) = act { u, _ -> c.event.adminGiveCase(u.uid, count) }
    fun giveCaseSelf(count: Long) {
        val actor = me.value ?: return
        viewModelScope.launch {
            c.event.adminGiveCase(actor.uid, count)
                .onSuccess { _status.value = "Вам выдано кейсов: $count" }.onFailure { _status.value = friendly(it.message) }
        }
    }
    fun giveCaseAll(count: Long) {
        _status.value = "Выдаём кейсы всем…"
        viewModelScope.launch {
            c.event.adminGiveCaseToAll(count)
                .onSuccess { _status.value = "Выдано всем аккаунтам: $it × $count" }.onFailure { _status.value = friendly(it.message) }
        }
    }

    /** One time: copies the old balances / items / cases from Firestore into the new Supabase wallets. */
    fun importWallets() {
        _status.value = "Переношу балансы…"
        viewModelScope.launch {
            c.economy.adminImportFromFirestore()
                .onSuccess { _status.value = "Перенесено кошельков: $it"; refresh() }.onFailure { _status.value = friendly(it.message) }
        }
    }

    private fun act(block: suspend (UserProfile, UserProfile) -> Result<Unit>) {
        val actor = me.value ?: return
        val target = _found.value ?: return
        viewModelScope.launch {
            block(target, actor).onSuccess { refresh() }.onFailure { _status.value = friendly(it.message) }
        }
    }

    fun setGroupVerified(chat: Chat, v: Boolean) {
        val actor = me.value ?: return
        viewModelScope.launch { c.repo.setGroupVerified(actor, chat.id, v).onFailure { _status.value = friendly(it.message) } }
    }

    fun deleteGroup(chat: Chat) {
        val actor = me.value ?: return
        viewModelScope.launch {
            c.repo.adminDeleteChat(actor, chat.id)
                .onSuccess { _status.value = "Группа «${chat.name}» удалена" }
                .onFailure { _status.value = friendly(it.message) }
        }
    }
}
