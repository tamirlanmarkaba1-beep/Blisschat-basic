package com.bliss.blisschat.data.economy

import androidx.compose.ui.graphics.Color
import com.bliss.blisschat.data.UserProfile
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

enum class ShopKind { NICK, BANNER, PREMIUM }

/** One thing that can be bought for Bliss coins. The prices are duplicated in firestore.rules (function price) — keep them in sync. */
data class ShopItem(val id: String, val kind: ShopKind, val title: String, val desc: String, val price: Long, val color: Color = Color.Unspecified)

object Shop {
    const val PREMIUM = "premium"
    const val RAINBOW = "nick_rainbow"
    const val BANNER_PHOTO = "banner_photo"
    const val BANNER_VIDEO = "banner_video"

    val items: List<ShopItem> = listOf(
        ShopItem("nick_red", ShopKind.NICK, "Алый ник", "Имя красным цветом", 600, Color(0xFFFF4D5E)),
        ShopItem("nick_orange", ShopKind.NICK, "Оранжевый ник", "Имя оранжевым цветом", 600, Color(0xFFFF9A2E)),
        ShopItem("nick_green", ShopKind.NICK, "Зелёный ник", "Имя зелёным цветом", 900, Color(0xFF3DDC84)),
        ShopItem("nick_cyan", ShopKind.NICK, "Бирюзовый ник", "Имя бирюзовым цветом", 900, Color(0xFF22D3EE)),
        ShopItem("nick_violet", ShopKind.NICK, "Фиолетовый ник", "Имя фиолетовым цветом", 1_200, Color(0xFFA77BFF)),
        ShopItem("nick_pink", ShopKind.NICK, "Розовый ник", "Имя розовым цветом", 1_200, Color(0xFFFF6FB5)),
        ShopItem("nick_gold", ShopKind.NICK, "Золотой ник", "Имя цвета золота", 2_500, Color(0xFFFFC83D)),
        ShopItem(RAINBOW, ShopKind.NICK, "Радужный ник", "Имя переливается всеми цветами", 6_000),
        ShopItem(BANNER_PHOTO, ShopKind.BANNER, "Свой баннер: фото", "Загрузите своё фото на баннер профиля или канала", 3_000),
        ShopItem(BANNER_VIDEO, ShopKind.BANNER, "Свой баннер: видео", "Баннер-анимация: своё видео до 10 секунд (фото тоже можно)", 8_000),
        ShopItem(PREMIUM, ShopKind.PREMIUM, "Премиум «Видодел»", "Значок «видодел» рядом с ником во всём приложении", 50_000)
    )

    fun item(id: String): ShopItem? = items.firstOrNull { it.id == id }

    /** Static colour of a nickname style, null for the default / animated one. */
    fun nickColor(id: String): Color? = item(id)?.takeIf { it.kind == ShopKind.NICK && it.id != RAINBOW }?.color

    // Bliss coins given for activity
    const val COINS_LIKE = 1      // the author gets it for every like from another person
    const val COINS_COMMENT = 2   // the author gets it for the first comment of another person under a video
    const val COINS_MY_COMMENT = 1 // the commenter gets it for his first comment under a video
}

/** Balance, rewards, shop purchases. All rules (who can add how many coins) are enforced by firestore.rules. */
class EconomyRepository {
    private val db get() = FirebaseFirestore.getInstance()
    private val users get() = db.collection("users")

    /**
     * Pays a reward once per (kind, video, person): the id of the log record is deterministic, so a second attempt fails
     * (and is silently ignored). [kind] is "like" / "comment" / "mycomment"; [target] gets the coins.
     */
    suspend fun reward(kind: String, videoId: String, target: String, me: String) {
        val amount = when (kind) { "like" -> Shop.COINS_LIKE; "comment" -> Shop.COINS_COMMENT; "mycomment" -> Shop.COINS_MY_COMMENT; else -> return }
        if (kind != "mycomment" && target == me) return
        val key = "${kind}_${videoId}_$me"
        val b = db.batch()
        b.set(users.document(target).collection("coinLog").document(key),
            mapOf("from" to me, "kind" to kind, "ref" to videoId, "amount" to amount, "ts" to System.currentTimeMillis()))
        b.update(users.document(target), mapOf("coins" to FieldValue.increment(amount.toLong()), "coinKey" to key))
        runCatching { b.commit().await() }
    }

    suspend fun buy(me: UserProfile, item: ShopItem): Result<Unit> = runCatching {
        require(item.id !in me.owned) { "Уже куплено" }
        require(me.coins >= item.price) { "Не хватает коинов: нужно ${item.price}, у вас ${me.coins}" }
        users.document(me.uid).update(
            mapOf("coins" to FieldValue.increment(-item.price), "owned" to FieldValue.arrayUnion(item.id), "lastBuy" to item.id)
        ).await()
        Unit
    }

    suspend fun equip(me: UserProfile, item: ShopItem?): Result<Unit> = runCatching {
        users.document(me.uid).update("nickColor", item?.id.orEmpty()).await()
        Unit
    }

    /** Admin only: adds [amount] coins (may be negative) to a user. */
    suspend fun adminGrantCoins(targetUid: String, amount: Long): Result<Unit> = runCatching {
        users.document(targetUid).update("coins", FieldValue.increment(amount)).await(); Unit
    }

    suspend fun adminGrantItem(targetUid: String, itemId: String, give: Boolean): Result<Unit> = runCatching {
        users.document(targetUid).update("owned", if (give) FieldValue.arrayUnion(itemId) else FieldValue.arrayRemove(itemId)).await(); Unit
    }
}
