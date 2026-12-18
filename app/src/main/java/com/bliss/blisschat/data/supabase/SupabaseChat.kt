package com.bliss.blisschat.data.supabase

import com.bliss.blisschat.data.Envelope
import com.bliss.blisschat.data.Message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Messages of the chats (table public.messages). New messages arrive by polling the open chat every ~1 s. */
object SupabaseChat {
    private val bumped = ConcurrentHashMap.newKeySet<String>()

    /** Make the open chat refresh right now (after sending, reacting, deleting, reading). */
    fun bump(chatId: String) { bumped.add(chatId) }

    private fun parse(chatId: String, o: JSONObject): Message {
        val rb = o.optJSONArray("read_by") ?: JSONArray()
        val rx = o.optJSONObject("reactions") ?: JSONObject()
        return Message(
            id = o.getString("id"),
            chatId = chatId,
            senderId = o.optString("sender_id"),
            env = Envelope(o.optString("ct"), o.optString("a"), o.optString("b")),
            ts = o.optLong("ts"),
            readBy = List(rb.length()) { rb.getString(it) },
            reactions = rx.keys().asSequence().associateWith { rx.optString(it) },
            deleted = o.optBoolean("deleted", false),
            acl = true
        )
    }

    private fun list(chatId: String, a: JSONArray) = List(a.length()) { parse(chatId, a.getJSONObject(it)) }

    suspend fun latest(chatId: String, limit: Int = 300): List<Message> =
        list(chatId, SupabaseApi.getArray("/rest/v1/messages?chat_id=eq.${SupabaseApi.enc(chatId)}&order=id.desc&limit=$limit")).reversed()

    suspend fun after(chatId: String, lastId: String): List<Message> =
        list(chatId, SupabaseApi.getArray("/rest/v1/messages?chat_id=eq.${SupabaseApi.enc(chatId)}&id=gt.${SupabaseApi.enc(lastId)}&order=id.asc&limit=200"))

    /** The newest posts of a public channel (readable by everybody who is signed in). */
    suspend fun publicPosts(chatId: String, limit: Int): List<Message> =
        list(chatId, SupabaseApi.getArray("/rest/v1/messages?chat_id=eq.${SupabaseApi.enc(chatId)}&pub=is.true&order=id.desc&limit=$limit"))

    suspend fun send(chatId: String, id: String, senderId: String, env: Envelope, ts: Long, pub: Boolean) {
        SupabaseApi.insert(
            "messages",
            JSONObject().put("id", id).put("chat_id", chatId).put("sender_id", senderId)
                .put("ct", env.ct).put("a", env.a).put("b", env.b).put("ts", ts)
                .put("read_by", JSONArray().put(senderId)).put("pub", pub)
        )
        bump(chatId)
    }

    suspend fun markRead(chatId: String, ids: List<String>) {
        if (ids.isEmpty()) return
        SupabaseApi.rpc("mark_read", JSONObject().put("p_chat", chatId).put("p_ids", JSONArray(ids)))
        bump(chatId)
    }

    suspend fun react(chatId: String, id: String, emoji: String?) {
        SupabaseApi.rpc("react", JSONObject().put("p_chat", chatId).put("p_id", id).put("p_emoji", emoji ?: JSONObject.NULL))
        bump(chatId)
    }

    suspend fun delete(chatId: String, id: String) {
        SupabaseApi.rpc("delete_message", JSONObject().put("p_chat", chatId).put("p_id", id))
        bump(chatId)
    }

    suspend fun purge(chatId: String) = SupabaseApi.rpc("purge_chat", JSONObject().put("p_chat", chatId))

    /**
     * The messages of one chat as a live list: the first load takes the last 300, then new ones are fetched about once a
     * second and the whole list is refreshed every few seconds (read marks, reactions, deletions of other people).
     */
    fun observe(chatId: String): Flow<List<Message>> = flow {
        var current: List<Message> = emptyList()
        var loaded = false
        var lastFull = 0L
        var failures = 0
        runCatching { SupabaseApi.ensureChat(chatId) }
        while (true) {
            val now = System.currentTimeMillis()
            val force = bumped.remove(chatId)
            var toEmit: List<Message>? = null
            try {
                if (!loaded || force || now - lastFull > 6_000) {
                    val fresh = latest(chatId)
                    if (fresh.isEmpty()) SupabaseApi.ensureChat(chatId)
                    lastFull = now
                    if (!loaded || fresh != current) { current = fresh; toEmit = current }
                    loaded = true
                } else {
                    val more = after(chatId, current.lastOrNull()?.id ?: "")
                    if (more.isNotEmpty()) { current = (current + more).distinctBy { it.id }.takeLast(300); toEmit = current }
                }
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                // before the first successful load the error is shown; afterwards a short network gap is ignored
                if (!loaded && failures >= 2) throw e
            }
            toEmit?.let { emit(it) }   // outside the try: an error of the collector must not be taken for a network error
            var waited = 0
            while (waited < 1_000 && !bumped.contains(chatId)) { delay(200); waited += 200 }
        }
    }.flowOn(Dispatchers.IO)
}
