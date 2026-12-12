package com.bliss.blisschat.ui.chat

import android.net.Uri
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bliss.blisschat.AppContainer
import com.bliss.blisschat.Session
import com.bliss.blisschat.data.AppSettings
import com.bliss.blisschat.data.Chat
import com.bliss.blisschat.data.MemberStat
import com.bliss.blisschat.data.TagStep
import com.bliss.blisschat.data.ChatType
import com.bliss.blisschat.data.Content
import com.bliss.blisschat.data.Message
import com.bliss.blisschat.data.UiMessage
import com.bliss.blisschat.data.UserProfile
import com.bliss.blisschat.data.OFFICIAL_GROUP
import com.bliss.blisschat.data.ai.AiEngine
import com.bliss.blisschat.data.ai.OFFICIAL_AI_ID
import com.bliss.blisschat.data.ai.OFFICIAL_AI_NAME
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

const val SAVED_PACK = "Из чатов"

data class ChatUiState(
    val chat: Chat? = null,
    val chatLoaded: Boolean = false,
    val messages: List<UiMessage> = emptyList(),
    val messagesLoaded: Boolean = false,
    val users: Map<String, UserProfile> = emptyMap(),
    val me: UserProfile? = null,
    val stats: Map<String, MemberStat> = emptyMap()
) {
    val myId get() = me?.uid.orEmpty()
    val isMember get() = chat?.members?.contains(myId) == true
    val isAdmin get() = me?.isAdmin == true
    val isOwner get() = chat != null && chat.ownerId == myId
    /** Group or channel (anything that is not a direct chat). */
    val isGroup get() = chat != null && chat.type != ChatType.DIRECT
    val isChannel get() = chat?.type == ChatType.CHANNEL
    /** In a channel only the owner publishes. */
    val canPost get() = isMember && (!isChannel || isOwner)
    val other: UserProfile? get() = chat?.peerOf(myId)?.let { users[it] }
    val canDeleteGroup get() = isGroup && (isOwner || isAdmin)
    val canLeave get() = isGroup && isMember && !isOwner
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(private val c: AppContainer, private val chatId: String) : ViewModel() {

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    val repo get() = c.repo

    /** Message the user is replying to (swipe right on a message). */
    private val _replyTo = MutableStateFlow<UiMessage?>(null)
    val replyTo: StateFlow<UiMessage?> = _replyTo.asStateFlow()
    fun setReply(m: UiMessage?) { _replyTo.value = m }

    private val me: StateFlow<UserProfile?> = c.session.map { (it as? Session.Ready)?.user }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private data class ChatBox(val chat: Chat?, val loaded: Boolean)
    private data class MsgBox(val list: List<Message>, val loaded: Boolean)

    private val chatFlow = c.repo.observeChat(chatId).map { ChatBox(it, true) }.catch { emit(ChatBox(null, true)) }
    private val msgFlow = c.repo.observeMessages(chatId).map { MsgBox(it, true) }
        .catch { _events.tryEmit("Сообщения не загрузились: " + (it.message ?: "ошибка")); emit(MsgBox(emptyList(), true)) }

    private val users = combine(chatFlow, msgFlow) { ch, m ->
        buildSet<String> {
            // huge groups (the official one has every user) would need hundreds of profile queries: load only the writers there
            ch.chat?.let { if (it.members.size <= 40) addAll(it.members) }
            m.list.forEach { add(it.senderId) }
        }.filter { it.isNotBlank() }.toSet()
    }.distinctUntilChanged().flatMapLatest { c.repo.observeUsers(it) }.catch { emit(emptyMap()) }

    // Only the decrypted CONTENT is cached. The Message itself (reactions, readBy...) must always be the fresh one,
    // otherwise reactions would never appear after the first render.
    private val decryptCache = HashMap<String, Content>()

    /** Bumped after the group key was re-issued so that the messages are decrypted again. */
    private val keyRefresh = MutableStateFlow(0)

    private val decrypted = combine(chatFlow, msgFlow, me, c.settings.settings.map { it.hidden }.distinctUntilChanged(), keyRefresh) { ch, m, user, hidden, _ ->
        Triple(ch.chat, m.list.filter { "$chatId/${it.id}" !in hidden }, user)
    }.mapLatest { (chat, list, user) ->
        list.map { msg ->
            val key = "${msg.id}:${msg.env.ct.length}:${msg.deleted}"
            if (msg.deleted) UiMessage(msg, null, false)
            else decryptCache[key]?.let { UiMessage(msg, it, false) } ?: run {
                if (chat == null || user == null) UiMessage(msg, null, true)
                else {
                    // null = this phone has no key for it; such results are NOT cached, so a later key restore fixes them
                    val content = c.e2ee.decryptOrNull(chat, user.uid, msg.senderId, msg.env)
                    if (content != null) { decryptCache[key] = content; UiMessage(msg, content, false) } else UiMessage(msg, null, true)
                }
            }
        }
    }

    private val stats = chatFlow.map { it.chat?.type }.distinctUntilChanged().flatMapLatest { t ->
        if (t == null || t == ChatType.DIRECT) flowOf(emptyMap<String, MemberStat>()) else c.repo.observeStats(chatId)
    }.catch { emit(emptyMap()) }

    private val base = combine(chatFlow, msgFlow, decrypted, users, me) { ch, m, d, u, user ->
        ChatUiState(ch.chat, ch.loaded, d, m.loaded, u, user)
    }

    val state: StateFlow<ChatUiState> = combine(base, stats) { b, st -> b.copy(stats = st) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState())

    val settings: StateFlow<AppSettings> = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /* ---- AI: the official Gemini in the official group, and AIs created by me (they answer from this phone) */

    private val myAis: StateFlow<List<UserProfile>> = c.session.flatMapLatest { se ->
        val uid = (se as? Session.Ready)?.user?.uid ?: return@flatMapLatest flowOf(emptyList())
        c.bots.observeMyBots(uid).map { l -> l.filter { it.isAi } }
    }.catch { emit(emptyList()) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _aiTyping = MutableStateFlow<String?>(null)
    /** Name of the AI that is writing an answer right now. */
    val aiTyping: StateFlow<String?> = _aiTyping.asStateFlow()

    private fun historyLines(s: ChatUiState): List<String> =
        s.messages.filter { !it.message.deleted && it.content != null && it.content.kind == Content.KIND_TEXT && it.content.text.isNotBlank() }
            .takeLast(40).map { u ->
                val ct = u.content!!
                val who = if (ct.via.isNotEmpty()) ct.viaName else (s.users[u.message.senderId]?.title ?: "кто-то")
                who + ": " + ct.text.take(300)
            }

    /** Called after my message was sent: an AI that was addressed (by name) answers. Secret chats are never sent to an AI. */
    private fun maybeAiReply(chat: Chat, s: ChatUiState, text: String) {
        if (chat.secret) return
        val asker = s.users[s.myId]?.title ?: "Собеседник"
        val history = historyLines(s)
        if (chat.id == OFFICIAL_GROUP) {
            val q = AiEngine.stripTrigger(text, listOf("гемини", "gemini", "джемини"))
            if (q != null) { answerAs(chat, s.myId, OFFICIAL_AI_ID, OFFICIAL_AI_NAME, "", null, history, asker, q); return }
        }
        for (ai in myAis.value) {
            val direct = chat.type == ChatType.DIRECT && chat.peerOf(s.myId) == ai.uid
            val q = if (direct) text else AiEngine.stripTrigger(text, listOf(ai.displayName, "@" + ai.username))
            if (q != null) { answerAs(chat, s.myId, ai.uid, ai.title, ai.aiPrompt, ai.uid, history, asker, q); return }
        }
    }

    /** @param ownKeyOf uid of my AI whose local key is used; null = the official AI with the key from the admin settings */
    private fun answerAs(
        chat: Chat, myId: String, aiId: String, aiName: String, persona: String, ownKeyOf: String?,
        history: List<String>, asker: String, question: String
    ) {
        viewModelScope.launch {
            _aiTyping.value = aiName
            try {
                val r = if (ownKeyOf == null) c.ai.replyOfficial(history, asker, question)
                else {
                    val key = c.ai.keyOf(ownKeyOf)
                    if (key.isBlank()) {
                        _events.tryEmit("Для «$aiName» не задан API-ключ (Настройки → Боты и ИИ)")
                        return@launch
                    }
                    c.ai.reply(aiName, persona, key, AiEngine.DEFAULT_MODEL, history, asker, question)
                }
                r.onSuccess { answer -> c.repo.send(chat, myId, Content(Content.KIND_TEXT, text = answer, via = aiId, viaName = aiName)) }
                    .onFailure { _events.tryEmit("$aiName: ${it.message}") }
            } catch (e: Exception) {
                _events.tryEmit("$aiName: ${e.message ?: "ошибка"}")
            } finally {
                _aiTyping.value = null
            }
        }
    }

    /** True while the chat screen is on screen; used to count time spent in a group (for rank tags). */
    @Volatile private var active = false
    fun setActive(value: Boolean) { active = value }

    /** Secret chat only: some messages can't be opened on this phone (keys stayed on the old phone). */
    val keyLost: StateFlow<Boolean> = state.map { st ->
        st.chat?.secret == true && st.messages.any { it.content == null && !it.message.deleted }
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init {
        // Plugins: new incoming messages of the open chat are passed to plugins that listen (never from secret chats)
        viewModelScope.launch {
            var seen: Set<String>? = null
            state.collect { st ->
                if (!st.messagesLoaded || st.chat == null) return@collect
                val ids = st.messages.mapTo(HashSet()) { it.message.id }
                val before = seen
                seen = ids
                if (before == null || !active || st.chat.secret) return@collect
                st.messages.filter { it.message.id !in before && it.content != null && !it.message.deleted && it.content.kind == Content.KIND_TEXT }
                    .forEach { u ->
                        c.plugins.runtime.dispatchMessage(
                            chatId, u.content!!.text, st.users[u.message.senderId]?.title.orEmpty(),
                            u.message.senderId == st.myId, st.isGroup, u.message.ts
                        )
                    }
            }
        }
        // Plugins: bliss.chat.send(text) goes to the open chat (rate limited by the runtime)
        viewModelScope.launch {
            c.plugins.runtime.commands.collect { cmd ->
                val s = state.value
                val chat = s.chat ?: return@collect
                if (!active || chat.secret || !s.canPost || (cmd.chatId != null && cmd.chatId != chatId)) return@collect
                c.repo.send(chat, s.myId, Content(Content.KIND_TEXT, text = cmd.text))
            }
        }
        // Time in the group: +1 minute for every minute the chat is open
        viewModelScope.launch {
            while (true) {
                delay(60_000)
                val s = state.value
                if (active && s.isGroup && s.isMember && s.myId.isNotEmpty()) c.repo.touchStats(chatId, s.myId, 1, 0)
            }
        }
        // Read receipts
        viewModelScope.launch {
            state.map { s -> Triple(s.chat, s.myId, s.messages.count { s.myId !in it.message.readBy && !it.message.deleted }) }
                .distinctUntilChanged { a, b -> a.first?.lastMsgId == b.first?.lastMsgId && a.first?.readers == b.first?.readers && a.third == b.third }
                .collectLatest { (chat, myId, _) ->
                    val s = state.value
                    if (chat != null && s.isMember && myId.isNotEmpty()) c.repo.markRead(chat, myId, s.messages.map { it.message })
                }
        }
    }

    fun sendText(text: String, onFailure: (String) -> Unit) {
        val s = state.value
        val chat = s.chat ?: return
        if (text.isBlank()) return
        viewModelScope.launch {
            val body = c.plugins.runtime.transformOutgoing(text.trim()).trim()
            if (body.isEmpty()) return@launch
            c.repo.send(chat, s.myId, Content(Content.KIND_TEXT, text = body, replyToId = _replyTo.value?.message?.id.orEmpty()))
                .onSuccess {
                    _replyTo.value = null
                    if (chat.type != ChatType.DIRECT) c.repo.touchStats(chatId, s.myId, 0, 1)
                    maybeAiReply(chat, state.value, body)
                }
                .onFailure { _events.tryEmit("Не отправлено: ${it.message}"); onFailure(text) }
        }
    }

    fun sendImage(uri: Uri, caption: String = "") {
        val s = state.value
        val chat = s.chat ?: return
        viewModelScope.launch {
            _sending.value = true
            c.repo.sendImage(chat, s.myId, uri, caption.trim(), _replyTo.value?.message?.id.orEmpty())
                .onSuccess { _replyTo.value = null }
                .onFailure { _events.tryEmit("Фото не отправлено: ${it.message}") }
            _sending.value = false
        }
    }

    fun sendVideo(uri: Uri, caption: String = "") {
        val s = state.value
        val chat = s.chat ?: return
        viewModelScope.launch {
            _sending.value = true
            c.repo.sendVideo(chat, s.myId, uri, caption.trim(), _replyTo.value?.message?.id.orEmpty()) { _events.tryEmit(it) }
                .onSuccess { _replyTo.value = null; _events.tryEmit("Видео отправлено") }
                .onFailure { _events.tryEmit("Видео не отправлено: ${it.message}") }
            _sending.value = false
        }
    }

    fun sendSticker(file: java.io.File, pack: com.bliss.blisschat.data.stickers.StickerPack? = null) {
        val s = state.value
        val chat = s.chat ?: return
        viewModelScope.launch {
            _sending.value = true
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = file.readBytes()
                    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    Triple(bytes, o.outWidth, o.outHeight)
                }
            }
            r.onSuccess { (bytes, w, h) ->
                val reply = _replyTo.value?.message?.id.orEmpty()
                c.repo.sendSticker(chat, s.myId, bytes, w, h, pack?.name.orEmpty(), pack?.stickers.orEmpty(), reply).onSuccess { _replyTo.value = null }.onFailure { _events.tryEmit("Стикер не отправлен: ${it.message}") }
            }.onFailure { _events.tryEmit("Не удалось прочитать стикер") }
            _sending.value = false
        }
    }

    /** Mutes / unmutes notifications of this chat (or of the other person in a direct chat). */
    fun toggleMute() {
        val s = state.value
        val chat = s.chat ?: return
        val key = if (chat.type == ChatType.DIRECT) "u:${chat.peerOf(s.myId).orEmpty()}" else "c:${chat.id}"
        val muted = key in settings.value.muted
        viewModelScope.launch { c.settings.setMuted(key, !muted) }
    }

    fun isMuted(chat: Chat?, myId: String, muted: Set<String>): Boolean =
        chat != null && (if (chat.type == ChatType.DIRECT) "u:${chat.peerOf(myId).orEmpty()}" in muted else "c:${chat.id}" in muted)

    fun setSelfTag(tag: String) {
        val s = state.value
        viewModelScope.launch { c.repo.setSelfTag(chatId, s.myId, tag).onFailure { _events.tryEmit(it.message ?: "Не удалось сохранить тег") } }
    }

    fun updateTags(creatorTags: Boolean, selfTags: Boolean, ladder: List<TagStep>) {
        viewModelScope.launch { c.repo.updateTagSettings(chatId, creatorTags, selfTags, ladder).onFailure { _events.tryEmit(it.message ?: "Не удалось сохранить") } }
    }

    fun react(m: UiMessage, emoji: String) {
        val s = state.value
        val mine = m.message.reactions[s.myId]
        viewModelScope.launch {
            c.repo.react(chatId, m.message.id, s.myId, if (mine == emoji) null else emoji)
                .onFailure { _events.tryEmit(it.message ?: "Не удалось поставить реакцию") }
        }
    }

    fun deleteForEveryone(m: UiMessage) {
        val s = state.value
        val chat = s.chat ?: return
        if (m.message.senderId != s.myId) return
        viewModelScope.launch {
            c.repo.deleteForEveryone(chat, m.message, m.content?.path)
                .onFailure { _events.tryEmit(it.message ?: "Не удалось удалить") }
        }
    }

    /** Pins the message under the header; pinning the already pinned message unpins it. */
    fun togglePin(m: UiMessage) {
        val s = state.value
        val chat = s.chat ?: return
        val target = if (chat.pinnedId == m.message.id) null else m.message.id
        viewModelScope.launch { c.repo.pinMessage(chat.id, target).onFailure { _events.tryEmit(it.message ?: "Не удалось закрепить") } }
    }

    fun unpin() {
        val chat = state.value.chat ?: return
        viewModelScope.launch { c.repo.pinMessage(chat.id, null) }
    }

    /** Last resort for a lost group key: issue a new key to every member (old messages stay unreadable). */
    fun resetGroupKey() {
        val s = state.value
        val chat = s.chat ?: return
        viewModelScope.launch {
            runCatching { c.e2ee.resetGroupKey(chat, s.myId) }
                .onSuccess { keyRefresh.value = keyRefresh.value + 1; _events.tryEmit("Создан новый ключ группы") }
                .onFailure { _events.tryEmit("Не удалось создать ключ: ${it.message}") }
        }
    }

    fun deleteLocally(m: UiMessage) { viewModelScope.launch { c.settings.hide(chatId, m.message.id) } }

    /** Saves the WHOLE pack when the message carries a manifest; otherwise only this one sticker (older messages). */
    fun saveStickerPack(m: UiMessage) = saveSticker(m)

    fun saveSticker(m: UiMessage) {
        val ct = m.content ?: return
        if (ct.kind != Content.KIND_STICKER) return
        viewModelScope.launch {
            _events.tryEmit("Сохраняем…")
            runCatching {
                val hasPack = ct.text.startsWith("{")
                if (hasPack) {
                    val name = org.json.JSONObject(ct.text).optString("pn").ifBlank { "Набор из чата" }
                    val all = withContext(Dispatchers.IO) { c.repo.downloadPack(ct.text) }
                    val taken = c.stickers.packs.value.map { it.name }.toSet()
                    var finalName = name; var n = 2
                    while (finalName in taken) { finalName = "$name ($n)"; n++ }
                    val pack = c.stickers.createPack(finalName)
                    all.forEach { c.stickers.addBytes(pack.id, it) }
                    _events.tryEmit("Набор «$finalName» сохранён: ${all.size} стик.")
                } else {
                    val bytes = withContext(Dispatchers.IO) { c.repo.downloadMedia(ct.path, ct.key) }
                    val packId = c.stickers.packs.value.firstOrNull { it.name == SAVED_PACK }?.id ?: c.stickers.createPack(SAVED_PACK).id
                    c.stickers.addBytes(packId, bytes)
                    _events.tryEmit("Стикер сохранён в набор «$SAVED_PACK»")
                }
            }.onFailure { _events.tryEmit("Не удалось сохранить: ${it.message}") }
        }
    }

    /* ---- voice, files, polls */

    private fun sendBlob(kind: String, bytes: ByteArray, text: String, w: Int = 0, label: String, caption: String = "") {
        val s = state.value
        val chat = s.chat ?: return
        if (bytes.size > 600_000) { _events.tryEmit("$label слишком большое (максимум ~600 КБ)"); return }
        viewModelScope.launch {
            _sending.value = true
            c.repo.sendBlob(chat, s.myId, kind, bytes, text, w, 0, caption.trim(), _replyTo.value?.message?.id.orEmpty())
                .onSuccess { _replyTo.value = null; if (chat.type != ChatType.DIRECT) c.repo.touchStats(chatId, s.myId, 0, 1) }
                .onFailure { _events.tryEmit("$label не отправлено: ${it.message}") }
            _sending.value = false
        }
    }

    fun sendVoice(file: File, seconds: Int) {
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes().also { file.delete() } }.getOrNull() }
            if (bytes == null) _events.tryEmit("Не удалось прочитать запись") else sendBlob(Content.KIND_VOICE, bytes, "", seconds, "Голосовое")
        }
    }

    /** Any file or a music track (mime audio/…): text holds {"n":name,"s":size,"m":mime}. */
    fun sendFile(bytes: ByteArray, name: String, mime: String, caption: String = "") {
        val meta = org.json.JSONObject().put("n", name).put("s", bytes.size).put("m", mime).toString()
        sendBlob(Content.KIND_FILE, bytes, meta, 0, "Файл", caption)
    }

    fun sendPoll(question: String, options: List<String>) {
        val s = state.value
        val chat = s.chat ?: return
        val clean = options.map { it.trim() }.filter { it.isNotEmpty() }.take(8)
        if (question.isBlank() || clean.size < 2) return
        val body = org.json.JSONObject().put("q", question.trim()).put("o", org.json.JSONArray(clean)).toString()
        viewModelScope.launch {
            c.repo.send(chat, s.myId, Content(Content.KIND_POLL, text = body))
                .onFailure { _events.tryEmit("Опрос не отправлен: ${it.message}") }
        }
    }

    /** A vote is stored as the member's "reaction" value poll:<index> (reactions are writable by every member). */
    fun vote(m: UiMessage, index: Int) {
        val s = state.value
        val value = "poll:$index"
        viewModelScope.launch {
            c.repo.react(chatId, m.message.id, s.myId, if (m.message.reactions[s.myId] == value) null else value)
                .onFailure { _events.tryEmit(it.message ?: "Не удалось проголосовать") }
        }
    }

    fun call(video: Boolean) {
        val s = state.value
        val peer = s.other ?: return
        c.calls.startCall(chatId, peer, video)
    }

    fun hasCallPermissions(video: Boolean) = c.calls.hasPermissions(video)

    /** People currently in this group's voice call. */
    val groupCall: StateFlow<List<String>> = c.groupCalls.observe(chatId)
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun joinGroupCall() {
        val chat = state.value.chat ?: return
        val me = (c.session.value as? com.bliss.blisschat.Session.Ready)?.user ?: return
        c.groupCalls.join(chatId, chat.name, me)
    }

    fun hasMicPermission() = c.groupCalls.hasPermission()

    /* ---- groups */

    fun saveProfile(name: String, description: String, username: String, onDone: (Result<Unit>) -> Unit) {
        val s = state.value
        val chat = s.chat ?: return
        viewModelScope.launch { onDone(c.repo.updateChatProfile(chat, s.myId, name, description, username)) }
    }

    fun changeAvatar(uri: android.net.Uri) {
        viewModelScope.launch { c.repo.updateChatAvatar(chatId, uri).onFailure { _events.tryEmit(it.message ?: "Не удалось сменить аватарку") } }
    }

    fun addMember(username: String, onDone: (Result<Unit>) -> Unit) {
        val s = state.value
        val chat = s.chat ?: return
        viewModelScope.launch { onDone(c.repo.addMember(chat, s.myId, username)) }
    }

    /** Subscribes / joins a public channel or group by myself (the owner cannot add people to a channel). */
    fun join() {
        val s = state.value
        val chat = s.chat ?: return
        if (s.myId.isEmpty()) return
        viewModelScope.launch { c.repo.joinPublic(chat.id, s.myId).onFailure { _events.tryEmit(it.message ?: "Не удалось подписаться") } }
    }

    fun leave(onDone: () -> Unit) {
        viewModelScope.launch {
            c.repo.leave(chatId, state.value.myId).onSuccess { onDone() }.onFailure { _events.tryEmit(it.message ?: "Не удалось выйти") }
        }
    }

    fun deleteGroup(onDone: () -> Unit) {
        val actor = me.value ?: return
        viewModelScope.launch {
            val r = if (actor.isAdmin) c.repo.adminDeleteChat(actor, chatId) else c.repo.deleteChat(chatId)
            r.onSuccess { onDone() }.onFailure { _events.tryEmit(it.message ?: "Не удалось удалить") }
        }
    }

    fun setGroupVerified(value: Boolean) {
        val actor = me.value?.takeIf { it.isAdmin } ?: return
        viewModelScope.launch {
            c.repo.setGroupVerified(actor, chatId, value).onFailure { _events.tryEmit(it.message ?: "Ошибка") }
        }
    }
}
