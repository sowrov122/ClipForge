@file:OptIn(UnstableApi::class)

package com.clipforge.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.Effect
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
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

data class ExportSettings(
    val height: Int,
    val fps: Int,
    val bitrateMbps: Int,
    val hevc: Boolean,
) {
    companion object {
        val HEIGHTS = listOf(
            480 to "480p", 540 to "540p", 720 to "720p",
            1080 to "1080p", 1440 to "2K", 2160 to "4K",
        )
        val FPS = listOf(24, 25, 30, 50, 60)
    }
}

/** Must be called from the main thread (Transformer needs a Looper). */
class ExportManager(private val context: Context) {
    private var transformer: Transformer? = null

    fun cancel() {
        transformer?.cancel()
    }

    suspend fun run(clips: List<Clip>, s: ExportSettings, onProgress: (Float) -> Unit): Uri {
        val items = clips.map { c ->
            EditedMediaItem.Builder(c.toMediaItem()).setRemoveAudio(c.muted).build()
        }
        val sequence = EditedMediaItemSequence.Builder(*items.toTypedArray()).build()

        val videoEffects = mutableListOf<Effect>(Presentation.createForHeight(s.height))
        videoEffects += FrameDropEffect.createDefaultFrameDropEffect(s.fps.toFloat())
        val composition = Composition.Builder(sequence)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(s.bitrateMbps * 1_000_000).build()
            )
            .build()

        val out = File(context.cacheDir, "export_tmp.mp4")
        if (out.exists()) out.delete()

        val done = CompletableDeferred<Unit>()
        val t = Transformer.Builder(context)
            .setVideoMimeType(if (s.hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactory)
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
        transformer = t
        t.start(composition, out.absolutePath)

        try {
            val holder = ProgressHolder()
            while (!done.isCompleted) {
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress / 100f)
                }
                delay(250)
            }
            done.await()
        } finally {
            if (!done.isCompleted) t.cancel()
            transformer = null
        }
        onProgress(1f)
        return saveToGallery(out)
    }

    private suspend fun saveToGallery(f: File): Uri = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "ClipForge_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ClipForge")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val r = context.contentResolver
        val uri = r.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create gallery entry")
        r.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        r.update(uri, values, null, null)
        f.delete()
        uri
    }
}
