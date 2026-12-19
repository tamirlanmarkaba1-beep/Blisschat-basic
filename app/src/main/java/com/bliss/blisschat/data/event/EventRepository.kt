package com.bliss.blisschat.data.event

import com.bliss.blisschat.data.UserProfile
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await

/** Items of the New Year case. Chances and refunds are duplicated in firestore.rules (dropOf / refund): keep them in sync. */
enum class EventItem(val id: String, val title: String, val desc: String, val chance: Int, val refund: Long) {
    SNOW("ev_snow", "Снегопад", "Снег падает поверх всего приложения. Включается и выключается в этом разделе.", 45, 100),
    GARLAND("ev_garland", "Гирлянда", "Весит в верхней панели на вашем профиле или на канале. Её видят все.", 30, 250),
    FRAME("ev_frame", "Рамка аватарки", "Снежная рамка с шапкой Деда Мороза вокруг вашей аватарки.", 18, 500),
    THEME("ev_theme", "Зимняя тема", "Ледяное оформление всего приложения.", 5, 2_500),
    BUBBLE("ev_bubble", "Премиум-пузырь", "Снежный пузырь сообщений с леденцами. Его видят все собеседники.", 2, 6_000);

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
    private val users get() = FirebaseFirestore.getInstance().collection("users")

    /**
     * Opens one case: step 1 spends the case and stores the server time of the roll, step 2 takes the item that this time gives.
     * If step 2 fails (no network) the roll stays pending and is finished by [finishPending] the next time.
     */
    suspend fun open(uid: String, forced: EventItem? = null): Result<Pair<EventItem, Boolean>> = runCatching {
        val ref = users.document(uid)
        ref.update(mapOf("cases" to FieldValue.increment(-1), "pendingRoll" to true, "rollAt" to FieldValue.serverTimestamp())).await()
        claim(uid, forced)!!
    }

    /** Takes a roll that was started but not collected. Returns the item and whether it was a duplicate (coins back). */
    suspend fun claim(uid: String, forced: EventItem? = null): Pair<EventItem, Boolean>? {
        val ref = users.document(uid)
        val snap = ref.get(Source.SERVER).await()
        if (snap.getBoolean("pendingRoll") != true) return null
        val nanos = snap.getTimestamp("rollAt")?.nanoseconds?.toLong() ?: return null
        val item = forced ?: EventItem.drop(nanos)   // [forced] only works for the admin: the rules accept any item from him
        val owned = (snap.get("owned") as? List<*>)?.filterIsInstance<String>().orEmpty()
        val dup = item.id in owned
        val upd = mutableMapOf<String, Any>("pendingRoll" to false, "lastDrop" to item.id)
        if (dup) upd["coins"] = (snap.getLong("coins") ?: 0L) + item.refund else upd["owned"] = owned + item.id
        ref.update(upd).await()
        return item to dup
    }

    suspend fun finishPending(me: UserProfile) { if (me.pendingRoll) runCatching { claim(me.uid) } }

    suspend fun setFrame(uid: String, on: Boolean) = runCatching { users.document(uid).update("evFrame", on).await() }
    suspend fun setBubble(uid: String, on: Boolean) = runCatching { users.document(uid).update("evBubble", on).await() }

    /** [target]: "" (not worn), "account" (own profile) or the id of an own channel. */
    suspend fun setGarland(uid: String, target: String) = runCatching { users.document(uid).update("garlandTarget", target).await() }

    /** Admin: gives [count] cases to one user. */
    suspend fun adminGiveCase(uid: String, count: Long): Result<Unit> = runCatching {
        users.document(uid).update("cases", FieldValue.increment(count)).await(); Unit
    }

    /** Admin: gives [count] cases to every account. Returns how many accounts got them. */
    suspend fun adminGiveCaseToAll(count: Long): Result<Int> = runCatching {
        val all = users.get().await().documents
        var n = 0
        all.chunked(400).forEach { part ->
            val b = FirebaseFirestore.getInstance().batch()
            part.forEach { b.update(it.reference, "cases", FieldValue.increment(count)) }
            b.commit().await(); n += part.size
        }
        n
    }
}
