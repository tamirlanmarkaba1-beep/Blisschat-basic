package com.bliss.blisschat.data.event

import com.bliss.blisschat.data.UserProfile
import com.bliss.blisschat.data.economy.WalletStore
import org.json.JSONArray
import org.json.JSONObject
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/** Items of the New Year case. The refunds are duplicated in supabase/economy.sql (w_refund): keep them in sync. */
enum class EventItem(val id: String, val title: String, val desc: String, val chance: Int, val refund: Long) {
    SNOW("ev_snow", "Снегопад", "Снег падает поверх всего приложения. Включается и выключается в этом разделе.", 20, 100),
    GARLAND("ev_garland", "Гирлянда", "Весит в верхней панели на вашем профиле или на канале. Её видят все.", 20, 250),
    FRAME("ev_frame", "Рамка аватарки", "Снежная рамка с шапкой Деда Мороза вокруг вашей аватарки.", 20, 500),
    THEME("ev_theme", "Зимняя тема", "Ледяное оформление всего приложения.", 20, 2_500),
    BUBBLE("ev_bubble", "Премиум-пузырь", "Снежный пузырь сообщений с леденцами. Его видят все собеседники.", 20, 6_000);

    companion object {
        fun of(id: String) = values().firstOrNull { it.id == id }

        /** Same thresholds as in the rules: microseconds of the server time of the roll, 0..999999. */
        /** The admin's rigged roll: [weights] in the order of [values] (a weight of 0 never drops). Null when nothing is set. */
        fun rigged(weights: String): EventItem? {
            val w = weights.split(',').mapNotNull { it.trim().toIntOrNull() }
            if (w.size != values().size || w.sum() <= 0) return null
            var r = (0 until w.sum()).random()
            values().forEachIndexed { i, item -> if (r < w[i]) return item else r -= w[i] }
            return null
        }

        fun drop(nanos: Long): EventItem {
            val r = nanos % 5_000_000   // the millisecond of the server time, mod 5: every item has the same chance
            return when {
                r < 1_000_000 -> SNOW
                r < 2_000_000 -> GARLAND
                r < 3_000_000 -> FRAME
                r < 4_000_000 -> THEME
                else -> BUBBLE
            }
        }
    }
}

class EventRepository {
    /** Opens one case in the database (every item has the same chance; only the admin may force the result with [forced]). */
    suspend fun open(uid: String, forced: EventItem? = null): Result<Pair<EventItem, Boolean>> = runCatching {
        val args = JSONObject()
        if (forced != null) args.put("p_forced", forced.id)
        val o = JSONObject(WalletStore.rpc("w_open_case", args))
        val item = EventItem.of(o.getString("item")) ?: error("Неизвестный предмет")
        item to o.optBoolean("dup")
    }

    /** Rolls are finished in one step now, so there is never anything to collect. */
    suspend fun claim(uid: String, forced: EventItem? = null): Pair<EventItem, Boolean>? = null

    suspend fun finishPending(me: UserProfile) {}

    suspend fun setFrame(uid: String, on: Boolean) = runCatching { WalletStore.rpc("w_equip_event", JSONObject().put("p_frame", on)) }
    suspend fun setBubble(uid: String, on: Boolean) = runCatching { WalletStore.rpc("w_equip_event", JSONObject().put("p_bubble", on)) }

    /** [target]: "" (not worn), "account" (own profile) or the id of an own channel. */
    suspend fun setGarland(uid: String, target: String) = runCatching { WalletStore.rpc("w_equip_event", JSONObject().put("p_garland", target)) }

    /** Admin: gives [count] cases to one user. */
    suspend fun adminGiveCase(uid: String, count: Long): Result<Unit> = runCatching {
        WalletStore.rpc("w_admin_cases", JSONObject().put("p_uids", JSONArray(listOf(uid))).put("p_count", count)); Unit
    }

    /** Admin: gives [count] cases to every account. Returns how many accounts got them. */
    suspend fun adminGiveCaseToAll(count: Long): Result<Int> = runCatching {
        val ids = FirebaseFirestore.getInstance().collection("users").get().await().documents.map { it.id }
        var n = 0
        ids.chunked(200).forEach { part ->
            WalletStore.rpc("w_admin_cases", JSONObject().put("p_uids", JSONArray(part)).put("p_count", count)); n += part.size
        }
        n
    }
}
