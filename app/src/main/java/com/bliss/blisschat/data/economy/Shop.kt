package com.bliss.blisschat.data.economy

import androidx.compose.ui.graphics.Color
import com.bliss.blisschat.data.UserProfile
import com.bliss.blisschat.data.toUserProfile
import org.json.JSONArray
import org.json.JSONObject
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

enum class ShopKind { NICK, BANNER, PREMIUM }

/** One thing that can be bought for Bliss coins. The prices are duplicated in supabase/economy.sql (function w_price) - keep them in sync. */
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

/** Balance, rewards, shop purchases. The logic is in the database (supabase/economy.sql), see [WalletStore]. */
class EconomyRepository {
    /**
     * Pays a reward once per (kind, video, person) - the database refuses a second payment and caps the coins a day.
     * [kind] is "like" / "comment" / "mycomment"; [target] gets the coins.
     */
    suspend fun reward(kind: String, videoId: String, target: String, me: String) {
        if (kind != "mycomment" && target == me) return
        runCatching { WalletStore.rpc("w_reward", JSONObject().put("p_kind", kind).put("p_ref", videoId).put("p_target", target)) }
    }

    suspend fun buy(me: UserProfile, item: ShopItem): Result<Unit> = runCatching {
        require(item.id !in me.owned) { "Уже куплено" }
        require(me.coins >= item.price) { "Не хватает коинов: нужно ${item.price}, у вас ${me.coins}" }
        WalletStore.rpc("w_buy", JSONObject().put("p_item", item.id)); Unit
    }

    suspend fun equip(me: UserProfile, item: ShopItem?): Result<Unit> = runCatching {
        WalletStore.rpc("w_equip_nick", JSONObject().put("p_color", item?.id.orEmpty())); Unit
    }

    /** Admin only: adds [amount] coins (may be negative) to a user. */
    suspend fun adminGrantCoins(targetUid: String, amount: Long): Result<Unit> = runCatching {
        WalletStore.rpc("w_admin_coins", JSONObject().put("p_uid", targetUid).put("p_amount", amount)); Unit
    }

    suspend fun adminGrantItem(targetUid: String, itemId: String, give: Boolean): Result<Unit> = runCatching {
        WalletStore.rpc("w_admin_item", JSONObject().put("p_uid", targetUid).put("p_item", itemId).put("p_give", give)); Unit
    }

    /** Admin only, once: copies the old balances, items and cases of every account from Firestore into Supabase. Returns how many rows were added. */
    suspend fun adminImportFromFirestore(): Result<Int> = runCatching {
        val docs = FirebaseFirestore.getInstance().collection("users").get().await().documents
        var added = 0
        docs.mapNotNull { it.toUserProfile() }.filter { it.coins > 0 || it.owned.isNotEmpty() || it.cases > 0 || it.nickColor.isNotEmpty() || it.bannerUrl.isNotEmpty() }
            .chunked(100).forEach { part ->
                val rows = JSONArray()
                part.forEach { u ->
                    rows.put(JSONObject().put("uid", u.uid).put("coins", u.coins).put("owned", JSONArray(u.owned)).put("nick", u.nickColor)
                        .put("bannerUrl", u.bannerUrl).put("bannerType", u.bannerType).put("bannerThumb", u.bannerThumb).put("cases", u.cases)
                        .put("evFrame", u.evFrame).put("garland", u.garlandTarget).put("evBubble", u.evBubble))
                }
                added += WalletStore.rpc("w_admin_import", JSONObject().put("p_rows", rows)).trim().toIntOrNull() ?: 0
            }
        added
    }
}
