@file:OptIn(UnstableApi::class)

package com.clipforge.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.clipforge.data.Clip
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Reverse = pull every frame out of the clip, then re-encode the frames in opposite order.
 * Limits (on purpose, to keep it safe on phones): up to 10 s, 25 fps, max 1920 px, no audio.
 * Call from the main thread (Transformer needs a Looper).
 */
object ReverseEngine {
    const val MAX_MS = 10_000L
    private const val FPS = 25
    private const val FRAME_MS = 1000 / FPS // 40

    suspend fun reverse(context: Context, clip: Clip, newId: Long, onProgress: (Float) -> Unit): Clip {
        val spanMs = clip.endMs - clip.startMs
        require(spanMs <= MAX_MS) { "Reverse works on clips up to 10 seconds. Trim the clip first." }
        val n = (spanMs / FRAME_MS).toInt().coerceAtLeast(2)

        val dir = File(context.cacheDir, "rev_$newId").apply { deleteRecursively(); mkdirs() }
        var w = 0
        var h = 0
        withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, clip.uri)
                for (i in 0 until n) {
                    val srcMs = clip.startMs + i.toLong() * FRAME_MS
                    val raw = r.getFrameAtTime(srcMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: continue
                    val longSide = maxOf(raw.width, raw.height)
                    val k = if (longSide > 1920) 1920f / longSide else 1f
                    val fw = ((raw.width * k).toInt() / 2 * 2).coerceAtLeast(2)
                    val fh = ((raw.height * k).toInt() / 2 * 2).coerceAtLeast(2)
                    val bmp = if (fw == raw.width && fh == raw.height) raw
                    else Bitmap.createScaledBitmap(raw, fw, fh, true)
                    w = fw
                    h = fh
                    val j = n - 1 - i // reversed order
                    FileOutputStream(File(dir, "f%04d.jpg".format(j))).use {
                        bmp.compress(Bitmap.CompressFormat.JPEG, 92, it)
                    }
                    if (bmp !== raw) raw.recycle()
                    bmp.recycle()
                    onProgress(i.toFloat() / n * 0.6f)
                }
            } finally {
                r.release()
            }
        }

        val files = dir.listFiles { f -> f.name.endsWith(".jpg") }?.sortedBy { it.name }.orEmpty()
        require(files.isNotEmpty()) { "Could not read frames from this clip." }

        val items = files.map { f ->
            EditedMediaItem.Builder(
                MediaItem.Builder().setUri(Uri.fromFile(f)).setImageDurationMs(FRAME_MS.toLong()).build()
            )
                .setDurationUs(FRAME_MS * 1000L)
                .setFrameRate(FPS)
                .build()
        }
        val composition = Composition.Builder(EditedMediaItemSequence.Builder(*items.toTypedArray()).build()).build()

        val out = File(File(context.filesDir, "media").apply { mkdirs() }, "rev_${System.currentTimeMillis()}.mp4")
        if (out.exists()) out.delete()

        val done = CompletableDeferred<Unit>()
        val t = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setEncoderFactory(
                DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder().setBitrate(16_000_000).build()
                    )
                    .build()
            )
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    done.complete(Unit)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    done.completeExceptionally(exportException)
                }
            })
            .build()
        t.start(composition, out.absolutePath)
        try {
            val holder = ProgressHolder()
            while (!done.isCompleted) {
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(0.6f + holder.progress / 100f * 0.4f)
                }
                delay(250)
            }
            done.await()
        } finally {
            if (!done.isCompleted) t.cancel()
            withContext(Dispatchers.IO) { dir.deleteRecursively() }
        }
        onProgress(1f)

        val lenMs = files.size.toLong() * FRAME_MS
        return Clip(
            id = newId,
            uri = Uri.fromFile(out),
            sourceDurationMs = lenMs,
            startMs = 0,
            endMs = lenMs,
            muted = true,
            speed = clip.speed,
            width = w,
            height = h,
        )
    }
}
