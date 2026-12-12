package com.bliss.blisschat.data.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodecInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlin.math.roundToInt

/** Where videos are stored. Supabase Storage, bucket "videos" (public, see supabase/setup.sql). The publishable key is meant to be public. */
object SupabaseConfig {
    const val URL = "https://ptaturvktkkhiyhdmoyi.supabase.co"
    const val KEY = "sb_publishable_AENPQw4S8-6qHc-wkz4kGQ_YKnWWTPP"
    const val BUCKET = "videos"
    fun publicUrl(path: String) = "$URL/storage/v1/object/public/$BUCKET/$path"
}

data class VideoInfo(val width: Int, val height: Int, val durationSec: Int)

class PreparedVideo(val file: File, val thumb: File, val info: VideoInfo)

/**
 * Compresses with the phone's hardware HEVC encoder at a high bitrate (visually the same picture at roughly a third of the size),
 * downscales only above 1080p, and uploads the result to Supabase.
 */
class VideoStore(private val context: Context) {

    fun probe(uri: Uri): VideoInfo {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            return VideoInfo(w, h, ((ms + 500) / 1000).toInt())
        } finally { runCatching { r.release() } }
    }

    private fun thumbnail(uri: Uri): File {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val frame = r.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: r.getFrameAtTime(0) ?: error("Не удалось взять кадр из видео")
            val scale = min(1f, 720f / maxOf(frame.width, frame.height))
            val bmp = if (scale < 1f) Bitmap.createScaledBitmap(frame, (frame.width * scale).roundToInt(), (frame.height * scale).roundToInt(), true) else frame
            val f = File(context.cacheDir, "thumb_${System.nanoTime()}.jpg")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            return f
        } finally { runCatching { r.release() } }
    }

    /** Re-encodes the video; returns a copy of the original when the result would not be smaller. */
    private suspend fun compress(uri: Uri, info: VideoInfo): File {
        val out = File(context.cacheDir, "vid_${System.nanoTime()}.mp4")
        val short = min(info.width, info.height).coerceAtLeast(1)
        val outW = if (short > 1080) info.width * 1080f / short else info.width.toFloat()
        val outH = if (short > 1080) info.height * 1080f / short else info.height.toFloat()
        // ~0.08 bit per pixel per frame in HEVC is visually transparent for phone footage
        val bitrate = (outW * outH * 30 * 0.08f).toInt().coerceIn(1_500_000, 10_000_000)
        val effects = if (short > 1080) listOf<Effect>(Presentation.createForWidthAndHeight((outW.roundToInt() / 2) * 2, (outH.roundToInt() / 2) * 2, Presentation.LAYOUT_SCALE_TO_FIT)) else emptyList()
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri)).setEffects(Effects(emptyList(), effects)).build()
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val encoders = DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
                    .build()
                val t = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H265)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoders)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(Unit) }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()
                cont.invokeOnCancellation { runCatching { t.cancel() } }
                t.start(edited, out.absolutePath)
            }
        }
        val originalSize = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: Long.MAX_VALUE
        if (out.length() in 1 until originalSize) return out
        out.delete()
        return copyOriginal(uri)
    }

    private fun copyOriginal(uri: Uri): File =
        File(context.cacheDir, "src_${System.nanoTime()}.mp4").also { f ->
            context.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } } ?: error("Не удалось прочитать видео")
        }

    suspend fun prepare(uri: Uri, info: VideoInfo): PreparedVideo = withContext(Dispatchers.Default) {
        val thumb = thumbnail(uri)
        // if the encoder refuses (rare), the original file is sent as it is
        val file = runCatching { compress(uri, info) }.getOrElse { copyOriginal(uri) }
        PreparedVideo(file, thumb, info)
    }

    /** Uploads a file to the public bucket and returns its public URL. */
    suspend fun upload(file: File, folder: String, ext: String, mime: String): String = withContext(Dispatchers.IO) {
        val path = "$folder/${UUID.randomUUID()}.$ext"
        val c = URL("${SupabaseConfig.URL}/storage/v1/object/${SupabaseConfig.BUCKET}/$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("apikey", SupabaseConfig.KEY)
            c.setRequestProperty("Authorization", "Bearer ${SupabaseConfig.KEY}")
            c.setRequestProperty("Content-Type", mime)
            c.setRequestProperty("x-upsert", "false")
            c.setFixedLengthStreamingMode(file.length())
            c.connectTimeout = 20_000; c.readTimeout = 120_000
            file.inputStream().use { i -> c.outputStream.use { o -> i.copyTo(o, 64 * 1024) } }
            val code = c.responseCode
            if (code !in 200..299) {
                val body = runCatching { c.errorStream?.bufferedReader()?.readText().orEmpty() }.getOrDefault("")
                error(
                    when {
                        code == 400 && body.contains("Bucket not found", true) -> "В Supabase нет хранилища «videos»: выполните supabase/setup.sql"
                        code == 401 || code == 403 -> "Supabase не разрешает загрузку: выполните supabase/setup.sql (политики хранилища)"
                        code == 413 -> "Видео слишком большое для хранилища"
                        else -> "Supabase: ошибка $code ${body.take(80)}"
                    }
                )
            }
            SupabaseConfig.publicUrl(path)
        } finally { c.disconnect() }
    }
}
