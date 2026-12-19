package com.bliss.blisschat.data.event

import com.bliss.blisschat.data.UserProfile
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlin.math.roundToInt

/** A stroke of a drawing. [tool]: 0 brush (the eraser is a brush with the white colour), 1 line, 2 rectangle, 3 oval, 4 fill of the whole picture. */
data class PaintStroke(val tool: Int, val color: Int, val width: Float, val pts: List<Pair<Float, Float>>)

object PaintTool { const val BRUSH = 0; const val LINE = 1; const val RECT = 2; const val OVAL = 3; const val FILL = 4 }

/** Compact text form of a drawing: "tool,color,width,x,y,x,y...;tool,..." with all numbers whole (coordinates 0..1000 of the picture). */
object PaintCodec {
    fun encode(strokes: List<PaintStroke>): String = strokes.joinToString(";") { s ->
        buildString {
            append(s.tool).append(',').append(s.color).append(',').append((s.width * 1000).roundToInt())
            s.pts.forEach { append(',').append((it.first * 1000).roundToInt()).append(',').append((it.second * 1000).roundToInt()) }
        }
    }

    fun decode(text: String): List<PaintStroke> = if (text.isBlank()) emptyList() else text.split(';').mapNotNull { part ->
        runCatching {
            val n = part.split(',').map { it.trim().toInt() }
            val pts = (3 until n.size - 1 step 2).map { n[it] / 1000f to n[it + 1] / 1000f }
            PaintStroke(n[0], n[1], n[2] / 1000f, pts)
        }.getOrNull()
    }
}

data class PaintState(
    val roundId: String = "", val phase: String = "lobby", val topic: String = "", val startedAtMs: Long = 0L,
    val durationSec: Int = 300, val reviewUid: String = "", val order: List<String> = emptyList()
)

data class PaintDrawing(val uid: String, val name: String, val username: String, val avatar: String, val strokes: String, val stars: Int)
data class PaintReaction(val id: String, val to: String, val uid: String, val emoji: String, val ts: Long)

/**
 * The «Paint» mini-game. State of the game: document `paint/current`; drawings and reactions of a round:
 * `paintRounds/{roundId}/drawings/{uid}` and `.../reactions/{id}`. Only the admin changes the state and gives stars.
 */
class PaintRepository(private val scores: ScoreRepository) {
    private val db get() = FirebaseFirestore.getInstance()
    private val current get() = db.collection("paint").document("current")
    private fun drawings(round: String) = db.collection("paintRounds").document(round).collection("drawings")
    private fun reactions(round: String) = db.collection("paintRounds").document(round).collection("reactions")

    fun observeState(): Flow<PaintState> = callbackFlow {
        val reg = current.addSnapshotListener { d, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            if (d == null || !d.exists()) { trySend(PaintState()); return@addSnapshotListener }
            trySend(
                PaintState(
                    roundId = d.getString("roundId").orEmpty(), phase = d.getString("phase") ?: "lobby", topic = d.getString("topic").orEmpty(),
                    startedAtMs = d.getTimestamp("startedAt", ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L,
                    durationSec = (d.getLong("duration") ?: 300L).toInt(), reviewUid = d.getString("reviewUid").orEmpty(),
                    order = (d.get("order") as? List<*>)?.filterIsInstance<String>().orEmpty()
                )
            )
        }
        awaitClose { reg.remove() }
    }

    private fun DocumentSnapshot.toDrawing() = PaintDrawing(
        uid = id, name = getString("name").orEmpty(), username = getString("username").orEmpty(), avatar = getString("avatar").orEmpty(),
        strokes = getString("strokes").orEmpty(), stars = (getLong("stars") ?: 0L).toInt()
    )

    fun observeDrawing(round: String, uid: String): Flow<PaintDrawing?> = callbackFlow {
        val reg = drawings(round).document(uid).addSnapshotListener { d, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(if (d != null && d.exists()) d.toDrawing() else null)
        }
        awaitClose { reg.remove() }
    }

    fun observeAll(round: String): Flow<List<PaintDrawing>> = callbackFlow {
        val reg = drawings(round).addSnapshotListener { s, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(s?.documents.orEmpty().map { it.toDrawing() })
        }
        awaitClose { reg.remove() }
    }

    fun observeReactions(round: String, to: String): Flow<List<PaintReaction>> = callbackFlow {
        val reg = reactions(round).whereEqualTo("to", to).addSnapshotListener { s, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(s?.documents.orEmpty().map { PaintReaction(it.id, it.getString("to").orEmpty(), it.getString("uid").orEmpty(), it.getString("emoji").orEmpty(), it.getLong("ts") ?: 0L) })
        }
        awaitClose { reg.remove() }
    }

    /* ------------------------------------------------------------------ admin */

    suspend fun startRound(topic: String): Result<Unit> = runCatching {
        val id = System.currentTimeMillis().toString()
        current.set(
            mapOf("roundId" to id, "phase" to "draw", "topic" to topic.trim(), "startedAt" to FieldValue.serverTimestamp(), "duration" to 300, "reviewUid" to "", "order" to emptyList<String>())
        ).await()
        Unit
    }

    /** Ends the drawing and starts the review: every drawing in turn, the best-known order (by name). */
    suspend fun beginReview(roundId: String): Result<Unit> = runCatching {
        val all = drawings(roundId).get().await().documents.filter { !it.getString("strokes").isNullOrBlank() }
        val order = all.sortedBy { it.getString("name").orEmpty().lowercase() }.map { it.id }
        if (order.isEmpty()) current.update("phase", "done").await()
        else current.update(mapOf("phase" to "review", "order" to order, "reviewUid" to order.first())).await()
        Unit
    }

    suspend fun showDrawing(uid: String): Result<Unit> = runCatching { current.update("reviewUid", uid).await(); Unit }
    suspend fun finish(): Result<Unit> = runCatching { current.update("phase", "done").await(); Unit }
    suspend fun reset(): Result<Unit> = runCatching { current.update(mapOf("phase" to "lobby", "topic" to "", "reviewUid" to "")).await(); Unit }

    /** Gives 1..10 stars; the stars are also the points of the player (a changed mark only moves the difference). */
    suspend fun rate(roundId: String, d: PaintDrawing, stars: Int): Result<Unit> = runCatching {
        val diff = stars - d.stars
        drawings(roundId).document(d.uid).update("stars", stars).await()
        if (diff != 0) scores.adminAdd(d.uid, d.name, d.username, d.avatar, diff.toLong())
        Unit
    }

    /* ------------------------------------------------------------------ players */

    suspend fun submit(roundId: String, me: UserProfile, strokes: List<PaintStroke>): Result<Unit> = runCatching {
        val data = mapOf(
            "uid" to me.uid, "name" to me.title, "username" to me.username, "avatar" to me.avatarUrl,
            "strokes" to PaintCodec.encode(strokes), "ts" to System.currentTimeMillis()
        )
        val ref = drawings(roundId).document(me.uid)
        // a document that exists keeps its stars: only the listed fields are written
        ref.set(data, com.google.firebase.firestore.SetOptions.merge()).await()
        Unit
    }

    suspend fun react(roundId: String, me: String, to: String, emoji: String): Result<Unit> = runCatching {
        reactions(roundId).add(mapOf("uid" to me, "to" to to, "emoji" to emoji, "ts" to System.currentTimeMillis())).await()
        Unit
    }
}
