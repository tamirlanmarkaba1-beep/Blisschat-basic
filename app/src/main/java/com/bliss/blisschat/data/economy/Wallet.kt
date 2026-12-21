package com.bliss.blisschat.data.economy

import com.bliss.blisschat.data.UserProfile
import com.bliss.blisschat.data.supabase.SupabaseApi
import com.bliss.blisschat.data.video.Banner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Everything that is bought, earned or won lives in Supabase (supabase/economy.sql): coins, owned items, nick style,
 * profile banner, New Year cases and worn event items. Firestore keeps only the plain profile.
 */
data class Wallet(
    val uid: String, val coins: Long, val owned: List<String>, val nickColor: String,
    val bannerUrl: String, val bannerType: String, val bannerThumb: String,
    val cases: Long, val evFrame: Boolean, val garlandTarget: String, val evBubble: Boolean
)

/** The profile with the wallet laid over it. Without a wallet row the (old) Firestore values stay. */
fun UserProfile.withWallet(w: Wallet?): UserProfile = if (w == null) this else copy(
    coins = w.coins, owned = w.owned, nickColor = w.nickColor,
    bannerUrl = w.bannerUrl, bannerType = w.bannerType, bannerThumb = w.bannerThumb,
    cases = w.cases, pendingRoll = false, evFrame = w.evFrame, garlandTarget = w.garlandTarget, evBubble = w.evBubble
)

object WalletStore {
    private val bump = MutableStateFlow(0)

    /** Makes every watching screen load the wallets again right now (after a purchase, a roll, a grant…). */
    fun refresh() { bump.value = bump.value + 1 }

    private fun parse(o: JSONObject): Wallet {
        val a = o.optJSONArray("owned") ?: JSONArray()
        return Wallet(
            uid = o.optString("uid"), coins = o.optLong("coins"), owned = List(a.length()) { a.getString(it) },
            nickColor = o.optString("nick_color"), bannerUrl = o.optString("banner_url"), bannerType = o.optString("banner_type"),
            bannerThumb = o.optString("banner_thumb"), cases = o.optLong("cases"), evFrame = o.optBoolean("ev_frame"),
            garlandTarget = o.optString("garland_target"), evBubble = o.optBoolean("ev_bubble")
        )
    }

    suspend fun fetch(uids: Collection<String>): Map<String, Wallet> {
        val ids = uids.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<String, Wallet>()
        for (part in ids.chunked(100)) {
            val list = part.joinToString(",") { "\"$it\"" }
            val arr = SupabaseApi.getArray("/rest/v1/wallets?select=*&uid=in.(" + SupabaseApi.enc(list) + ")")
            for (i in 0 until arr.length()) { val w = parse(arr.getJSONObject(i)); out[w.uid] = w }
        }
        return out
    }

    /** Wallets of [uids], reloaded every 12 seconds and right after [refresh]. A failed load keeps the last result. */
    fun flow(uids: Set<String>): Flow<Map<String, Wallet>> = flow {
        var last: Map<String, Wallet> = emptyMap()
        while (true) {
            last = runCatching { fetch(uids) }.getOrDefault(last)
            emit(last)
            val seen = bump.value
            withTimeoutOrNull(12_000) { bump.first { it != seen } }
        }
    }

    suspend fun channelBanner(owner: String, chatId: String): Banner? {
        val arr = SupabaseApi.getArray("/rest/v1/channel_banners?select=*&owner=eq.${SupabaseApi.enc(owner)}&chat_id=eq.${SupabaseApi.enc(chatId)}&limit=1")
        if (arr.length() == 0) return null
        val o = arr.getJSONObject(0)
        val url = o.optString("url")
        return if (url.isEmpty()) null else Banner(url, o.optString("type"), o.optString("thumb"))
    }

    /** Calls a function of supabase/economy.sql. Returns the answer text; throws with the database's own message in Russian. */
    suspend fun rpc(name: String, args: JSONObject = JSONObject()): String {
        val r = SupabaseApi.call("POST", "/rest/v1/rpc/$name", args.toString())
        if (r.code in 200..299) { refresh(); return r.text }
        val msg = runCatching { JSONObject(r.text).optString("message") }.getOrDefault("")
        throw IOException(
            when {
                r.code == 404 || r.text.contains("PGRST202") -> "В Supabase нет функций магазина: выполните supabase/economy.sql"
                r.code == 401 -> "Supabase не принял вход: проверьте секрет SUPABASE_JWT_SECRET в Cloudflare Worker"
                msg.isNotBlank() -> msg
                else -> "Supabase: код ${r.code}"
            }
        )
    }
}
