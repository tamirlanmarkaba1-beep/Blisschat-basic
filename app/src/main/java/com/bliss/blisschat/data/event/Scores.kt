package com.bliss.blisschat.data.event

import com.bliss.blisschat.data.UserProfile
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

data class Score(val uid: String, val name: String, val username: String, val avatar: String, val points: Long, val wordlyDay: Long)

/** Points of the mini-games («гонка за первое место»): one document per player in `scores`. */
class ScoreRepository {
    private val col get() = FirebaseFirestore.getInstance().collection("scores")

    fun observeLeaders(limit: Long = 30): Flow<List<Score>> = callbackFlow {
        val reg = col.orderBy("points", Query.Direction.DESCENDING).limit(limit).addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(snap?.documents.orEmpty().map {
                Score(
                    uid = it.id, name = it.getString("name").orEmpty(), username = it.getString("username").orEmpty(),
                    avatar = it.getString("avatar").orEmpty(), points = it.getLong("points") ?: 0L, wordlyDay = it.getLong("wordlyDay") ?: 0L
                )
            })
        }
        awaitClose { reg.remove() }
    }

    suspend fun my(uid: String): Score? = runCatching {
        val d = col.document(uid).get().await()
        if (!d.exists()) null else Score(uid, d.getString("name").orEmpty(), d.getString("username").orEmpty(), d.getString("avatar").orEmpty(), d.getLong("points") ?: 0L, d.getLong("wordlyDay") ?: 0L)
    }.getOrNull()

    /** The player adds points to himself (at most 10 at a time, the rules check it). */
    suspend fun addOwn(me: UserProfile, points: Long, wordlyDay: Long? = null): Result<Unit> = runCatching {
        val data = mutableMapOf<String, Any>(
            "uid" to me.uid, "name" to me.title, "username" to me.username, "avatar" to me.avatarUrl, "points" to FieldValue.increment(points)
        )
        if (wordlyDay != null) data["wordlyDay"] = wordlyDay
        col.document(me.uid).set(data, com.google.firebase.firestore.SetOptions.merge()).await()
        Unit
    }

    /** Admin: gives (or takes back, a negative number) points to any player. */
    suspend fun adminAdd(uid: String, name: String, username: String, avatar: String, points: Long): Result<Unit> = runCatching {
        col.document(uid).set(
            mapOf("uid" to uid, "name" to name, "username" to username, "avatar" to avatar, "points" to FieldValue.increment(points)),
            com.google.firebase.firestore.SetOptions.merge()
        ).await()
        Unit
    }
}
