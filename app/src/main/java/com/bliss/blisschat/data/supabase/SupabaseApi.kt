package com.bliss.blisschat.data.supabase

import com.bliss.blisschat.data.push.PushRelay
import com.bliss.blisschat.data.video.SupabaseConfig
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Messages and call signals live in Supabase (supabase/chat.sql). Access works through a short-lived token that the
 * Cloudflare Worker (/supabase-token) gives to a signed-in Firebase user; the token lists the user's chats and Supabase
 * row security does the rest. Nothing secret is in the app: the key below is the public one.
 */
object SupabaseApi {
    private val mutex = Mutex()
    @Volatile private var token: String? = null
    @Volatile private var expiresAt = 0L          // epoch seconds
    @Volatile private var tokenUid = ""

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** Forget the token (after sign-out, or when Supabase did not accept it). */
    fun reset() { token = null; expiresAt = 0L; tokenUid = "" }

    private suspend fun accessToken(force: Boolean): String = mutex.withLock {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: throw IOException("Вы не вошли в аккаунт")
        val now = System.currentTimeMillis() / 1000
        val cached = token
        if (!force && cached != null && uid == tokenUid && expiresAt - 300 > now) return@withLock cached
        val idToken = FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token ?: throw IOException("Нет токена входа")
        val (code, text) = withContext(Dispatchers.IO) {
            val c = URL(PushRelay.WORKER_URL.trimEnd('/') + "/supabase-token").openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"; c.connectTimeout = 10_000; c.readTimeout = 15_000; c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer $idToken")
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write("{}".toByteArray()) }
                val code = c.responseCode
                code to ((if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty())
            } finally { c.disconnect() }
        }
        if (code !in 200..299) {
            throw IOException(
                when {
                    code == 404 -> "На сервере (Cloudflare Worker) старая версия без выдачи токенов. Обновите Worker."
                    code == 500 && text.contains("SUPABASE_JWT_SECRET") -> "В Cloudflare Worker не задан секрет SUPABASE_JWT_SECRET"
                    code == 502 -> "Worker не смог получить список ваших чатов (проверьте секрет SERVICE_ACCOUNT_JSON)"
                    else -> "Не удалось получить доступ к чатам: код $code ${text.take(80)}"
                }
            )
        }
        val j = JSONObject(text)
        token = j.getString("token"); expiresAt = j.optLong("exp", now + 3000); tokenUid = uid
        token!!
    }

    @Volatile private var lastEnsure = 0L

    private fun claimList(jwt: String, key: String): Set<String> = runCatching {
        val p = jwt.split(".")[1]
        val json = JSONObject(String(android.util.Base64.decode(p, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)))
        val a = json.optJSONArray(key) ?: JSONArray()
        List(a.length()) { a.getString(it) }.toSet()
    }.getOrDefault(emptySet())

    /**
     * If the token does not know this chat yet (the user joined or created it after the token was issued) a new token
     * is fetched, at most once per 15 seconds.
     */
    suspend fun ensureChat(chatId: String) {
        val t = runCatching { accessToken(false) }.getOrNull() ?: return
        if (chatId in claimList(t, "r")) return
        val now = System.currentTimeMillis()
        if (now - lastEnsure < 15_000) return
        lastEnsure = now
        runCatching { accessToken(true) }
    }

    /** Makes the next request use a token with a fresh list of chats (after joining / creating a chat). */
    fun refreshSoon() { expiresAt = 0L }

    data class Reply(val code: Int, val text: String)

    /** One REST call. A refused call is repeated once with a fresh token (the list of chats may have changed). */
    suspend fun call(method: String, path: String, body: String? = null, prefer: String? = null): Reply {
        var force = false
        repeat(2) { attempt ->
            val t = accessToken(force)
            val r = withContext(Dispatchers.IO) {
                val c = URL(SupabaseConfig.URL + path).openConnection() as HttpURLConnection
                try {
                    c.requestMethod = method; c.connectTimeout = 10_000; c.readTimeout = 20_000
                    c.setRequestProperty("apikey", SupabaseConfig.KEY)
                    c.setRequestProperty("Authorization", "Bearer $t")
                    c.setRequestProperty("Accept", "application/json")
                    if (prefer != null) c.setRequestProperty("Prefer", prefer)
                    if (body != null) {
                        c.doOutput = true
                        c.setRequestProperty("Content-Type", "application/json")
                        c.outputStream.use { it.write(body.toByteArray()) }
                    }
                    val code = c.responseCode
                    Reply(code, (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty())
                } finally { c.disconnect() }
            }
            val denied = r.code == 401 || r.code == 403 || (r.code !in 200..299 && r.text.contains("42501"))
            if (!denied || attempt == 1) return r
            force = true; refreshSoon()
        }
        error("unreachable")
    }

    private fun explain(r: Reply): String = when {
        r.code == 401 -> "Supabase не принял токен: проверьте, что в Cloudflare Worker задан секрет SUPABASE_JWT_SECRET (старый JWT-секрет проекта Supabase)"
        r.code == 403 || r.text.contains("42501") -> "Supabase не разрешил действие (нет прав на этот чат)"
        r.code == 404 || r.text.contains("PGRST205") || r.text.contains("PGRST202") -> "В Supabase нет таблиц чатов: выполните supabase/chat.sql"
        else -> "Supabase: код ${r.code} ${r.text.take(120)}"
    }

    suspend fun getArray(path: String): JSONArray {
        val r = call("GET", path)
        if (r.code !in 200..299) throw IOException(explain(r))
        return JSONArray(r.text.ifBlank { "[]" })
    }

    suspend fun insert(table: String, row: JSONObject) {
        val r = call("POST", "/rest/v1/$table", row.toString(), prefer = "return=minimal")
        if (r.code !in 200..299) throw IOException(explain(r))
    }

    suspend fun rpc(name: String, args: JSONObject) {
        val r = call("POST", "/rest/v1/rpc/$name", args.toString())
        if (r.code !in 200..299) throw IOException(explain(r))
    }

    suspend fun delete(path: String) {
        val r = call("DELETE", path)
        if (r.code !in 200..299) throw IOException(explain(r))
    }
}
