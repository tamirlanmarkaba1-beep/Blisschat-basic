package com.bliss.blisschat.data.stickers

import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.io.File

/**
 * Keeps the sticker packs in the account (Firestore: users/{uid}/stickerPacks and users/{uid}/stickers), so they come back
 * after a reinstall or on a new phone. Local files stay the source for the UI; every change is mirrored to the cloud, and on
 * sign-in the packs that exist on only one side are copied to the other.
 */
class StickerCloud(private val store: StickerStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db get() = FirebaseFirestore.getInstance()
    @Volatile private var uid: String? = null

    init { store.cloud = this }

    private fun packs(u: String) = db.collection("users").document(u).collection("stickerPacks")
    private fun stickers(u: String) = db.collection("users").document(u).collection("stickers")
    private fun sid(packId: String, file: String) = packId + "_" + file.removeSuffix(".png")

    fun attach(user: String) {
        if (uid == user) return
        uid = user
        scope.launch { runCatching { sync(user) } }
    }

    private suspend fun sync(user: String) {
        val remotePacks = packs(user).get().await().documents.associateBy { it.id }
        val localPacks = store.packs.value
        // restore what is only in the cloud
        for ((id, d) in remotePacks) {
            if (localPacks.any { it.id == id }) continue
            store.restorePack(id, d.getString("name").orEmpty(), d.getLong("ts") ?: System.currentTimeMillis())
            val docs = stickers(user).whereEqualTo("packId", id).get().await().documents
            for (s in docs) {
                val bytes = s.getBlob("data")?.toBytes() ?: continue
                store.restoreSticker(id, s.getString("file") ?: (s.id.removePrefix(id + "_") + ".png"), bytes)
            }
            store.reload()
        }
        // upload what is only on this phone (packs made before the cloud copy existed)
        for (p in localPacks) {
            val remote = remotePacks[p.id]
            if (remote == null) savePackNow(user, p.id, p.name)
            val have: Set<String> = if (remote == null) emptySet() else
                stickers(user).whereEqualTo("packId", p.id).get().await().documents.map { it.id }.toSet()
            for (f in p.stickers) if (sid(p.id, f.name) !in have) saveStickerNow(user, p.id, f)
        }
    }

    private suspend fun savePackNow(u: String, id: String, name: String) {
        packs(u).document(id).set(mapOf("name" to name, "ts" to System.currentTimeMillis())).await()
    }

    private suspend fun saveStickerNow(u: String, packId: String, f: File) {
        if (!f.exists() || f.length() > 900_000) return
        stickers(u).document(sid(packId, f.name)).set(
            mapOf("packId" to packId, "file" to f.name, "data" to Blob.fromBytes(f.readBytes()), "ts" to System.currentTimeMillis())
        ).await()
    }

    fun savePack(id: String, name: String) { val u = uid ?: return; scope.launch { runCatching { savePackNow(u, id, name) } } }

    fun saveSticker(packId: String, f: File) { val u = uid ?: return; scope.launch { runCatching { saveStickerNow(u, packId, f) } } }

    fun deleteSticker(packId: String, fileName: String) {
        val u = uid ?: return
        scope.launch { runCatching { stickers(u).document(sid(packId, fileName)).delete().await() } }
    }

    fun deletePack(packId: String) {
        val u = uid ?: return
        scope.launch {
            runCatching {
                val docs = stickers(u).whereEqualTo("packId", packId).get().await().documents
                docs.forEach { stickers(u).document(it.id).delete().await() }
                packs(u).document(packId).delete().await()
            }
        }
    }
}
