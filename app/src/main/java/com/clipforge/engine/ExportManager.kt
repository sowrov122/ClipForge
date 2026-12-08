@file:OptIn(UnstableApi::class)

package com.clipforge.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedChangingAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.effect.VideoCompositorSettings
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
import com.clipforge.data.Aspect
import com.clipforge.data.AudioItem
import com.clipforge.data.Clip
import com.clipforge.data.Look
import com.clipforge.data.TextItem
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class ExportSettings(
    val height: Int,   // short side of the output (480 = 480p ... 2160 = 4K)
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

private class ConstSpeed(private val s: Float) : SpeedProvider {
    override fun getSpeed(timeUs: Long): Float = s
    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
}

/** Draws text, emoji and picture layers that are active at the given time onto a full-frame bitmap. */
private class TextBitmapOverlay(
    private val texts: List<TextItem>,
    private val w: Int,
    private val h: Int,
    private val images: Map<Long, Bitmap>,
) : BitmapOverlay() {
    private var cacheKey: List<Long>? = null
    private var cache: Bitmap? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val ms = presentationTimeUs / 1000
        val active = texts.filter { ms >= it.startMs && ms < it.endMs }
        val key = active.map { it.id }
        val cached = cache
        if (cached != null && key == cacheKey) return cached

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        for (t in active) {
            if (t.imageUri != null) {
                val b = images[t.id]
                if (b != null) canvas.drawBitmap(b, t.x * w - b.width / 2f, t.y * h - b.height / 2f, null)
                continue
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = t.color
                textSize = t.size * h
                textAlign = Paint.Align.CENTER
                setShadowLayer(t.size * h * 0.08f, 0f, 0f, 0xCC000000.toInt())
            }
            val lines = t.text.split("\n")
            val lineH = paint.fontSpacing
            val top = t.y * h - lineH * lines.size / 2f - paint.fontMetrics.ascent
            lines.forEachIndexed { i, line -> canvas.drawText(line, t.x * w, top + i * lineH, paint) }
        }
        cache = bmp
        cacheKey = key
        return bmp
    }
}

/** Output width/height for a given aspect and short side. Always even numbers. */
fun outputSize(aspect: Aspect, clips: List<Clip>, shortSide: Int): Pair<Int, Int> {
    val first = clips.firstOrNull()
    val ratio = aspect.ratio ?: (first?.let { it.width.toFloat() / it.height } ?: (16f / 9f))
    val (w, h) = if (ratio >= 1f) (shortSide * ratio) to shortSide.toFloat()
    else shortSide.toFloat() to (shortSide / ratio)
    return ((w.toInt() / 2) * 2) to ((h.toInt() / 2) * 2)
}

class ExportCancelledException : Exception("Export cancelled")

/** Must be called from the main thread (Transformer needs a Looper). */
class ExportManager(private val context: Context) {
    private var transformer: Transformer? = null
    private var activeDone: CompletableDeferred<Unit>? = null

    /**
     * Transformer.cancel() calls NEITHER onCompleted NOR onError, so we must finish the
     * waiting coroutine ourselves, otherwise the export screen waits forever.
     */
    fun cancel() {
        transformer?.cancel()
        activeDone?.completeExceptionally(ExportCancelledException())
    }

    private fun transparentPng(): File {
        val f = File(context.cacheDir, "clear2x2.png")
        if (!f.exists()) {
            FileOutputStream(f).use {
                Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        return f
    }

    suspend fun run(
        clips: List<Clip>,
        texts: List<TextItem>,
        audio: AudioItem?,
        aspect: Aspect,
        fill: Boolean,
        look: Look,
        s: ExportSettings,
        onProgress: (Float) -> Unit,
    ): Uri {
        val (w, h) = outputSize(aspect, clips, s.height)
        val totalMs = clips.sumOf { it.lengthMs }
        val layout = if (aspect != Aspect.ORIGINAL && fill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
        else Presentation.LAYOUT_SCALE_TO_FIT

        // Picture-in-picture videos (latest added = on top) and flat layers (text, emoji, pictures).
        val videoLayers = texts.filter { it.videoUri != null }.sortedByDescending { it.id }
        val flatLayers = texts.filter { it.videoUri == null }
        val composite = videoLayers.isNotEmpty()

        fun clipItem(c: Clip, keepAudio: Boolean): EditedMediaItem {
            if (c.isImage) {
                val b = EditedMediaItem.Builder(c.toMediaItem()).setDurationUs(c.lengthMs * 1000).setFrameRate(30)
                if (composite) b.setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(w, h, layout))))
                return b.build()
            }
            val b = EditedMediaItem.Builder(c.toMediaItem()).setRemoveAudio(c.muted || !keepAudio)
            val audioProcs = mutableListOf<AudioProcessor>()
            val videoFx = mutableListOf<Effect>()
            if (c.speed != 1f) {
                audioProcs += SpeedChangingAudioProcessor(ConstSpeed(c.speed))
                videoFx += SpeedChangeEffect(c.speed)
            }
            if (composite) videoFx += Presentation.createForWidthAndHeight(w, h, layout)
            if (audioProcs.isNotEmpty() || videoFx.isNotEmpty()) b.setEffects(Effects(audioProcs, videoFx))
            return b.build()
        }

        // ----- video tracks -----
        // Media3 draws the FIRST sequence on top and follows its timing. To get the PiP videos above
        // the main video we use: [main (invisible, drives timing)] + [PiP videos] + [main copy (visible, bottom)].
        val sequences = mutableListOf<EditedMediaItemSequence>()
        sequences += EditedMediaItemSequence.Builder(*clips.map { clipItem(it, true) }.toTypedArray()).build()
        if (composite) {
            for (o in videoLayers) {
                val pw = ((o.size * w).toInt() / 2 * 2).coerceAtLeast(16)
                val ph = ((pw * o.aspect).toInt() / 2 * 2).coerceAtLeast(16)
                val items = mutableListOf<EditedMediaItem>()
                if (o.startMs > 0) {
                    items += EditedMediaItem.Builder(
                        MediaItem.Builder().setUri(Uri.fromFile(transparentPng())).setImageDurationMs(o.startMs).build()
                    ).setDurationUs(o.startMs * 1000).setFrameRate(30).build()
                }
                val mi = MediaItem.Builder()
                    .setUri(o.videoUri!!)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(0)
                            .setEndPositionMs(o.endMs - o.startMs)
                            .build()
                    )
                    .build()
                items += EditedMediaItem.Builder(mi)
                    .setRemoveAudio(true)
                    .setEffects(
                        Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(pw, ph, Presentation.LAYOUT_SCALE_TO_FIT)))
                    )
                    .build()
                sequences += EditedMediaItemSequence.Builder(*items.toTypedArray()).build()
            }
            sequences += EditedMediaItemSequence.Builder(*clips.map { clipItem(it, false) }.toTypedArray()).build()
        }

        // ----- music track (audio only, always last) -----
        if (audio != null && totalMs > 200) {
            val startMs = audio.startMs.coerceIn(0, totalMs - 100)
            val avail = minOf(audio.durationMs, totalMs - startMs)
            val mixer = ChannelMixingAudioProcessor().apply {
                for (ch in 1..2) {
                    putChannelMixingMatrix(ChannelMixingMatrix.create(ch, ch).scaleBy(audio.volume))
                }
            }
            val mi = MediaItem.Builder()
                .setUri(audio.uri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setEndPositionMs(avail).build()
                )
                .build()
            val ai = EditedMediaItem.Builder(mi)
                .setRemoveVideo(true)
                .setEffects(Effects(listOf(mixer), emptyList()))
                .build()
            val ab = EditedMediaItemSequence.Builder()
            if (startMs > 0) ab.addGap(startMs * 1000)
            ab.addItem(ai)
            sequences += ab.build()
        }

        // ----- project-wide video effects -----
        val videoEffects = mutableListOf<Effect>(
            Presentation.createForWidthAndHeight(w, h, layout),
            FrameDropEffect.createDefaultFrameDropEffect(s.fps.toFloat()),
        )
        if (!look.isNeutral) videoEffects += ColorLookEffect(look, totalMs)
        if (flatLayers.isNotEmpty()) {
            val layerImages = withContext(Dispatchers.IO) {
                flatLayers.filter { it.imageUri != null }.mapNotNull { t ->
                    loadBitmap(context, t.imageUri!!, (t.size * w).toInt().coerceAtLeast(16))?.let { t.id to it }
                }.toMap()
            }
            videoEffects += OverlayEffect(
                ImmutableList.of<TextureOverlay>(TextBitmapOverlay(flatLayers, w, h, layerImages))
            )
        }

        val builder = Composition.Builder(sequences).setEffects(Effects(emptyList(), videoEffects))
        if (composite) {
            builder.setVideoCompositorSettings(object : VideoCompositorSettings {
                override fun getOutputSize(inputSizes: List<Size>): Size = Size(w, h)

                override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
                    // input 0 = invisible timing copy, 1..n = PiP videos, last = visible main video
                    if (inputId == 0) return OverlaySettings.Builder().setAlphaScale(0f).build()
                    val o = videoLayers.getOrNull(inputId - 1) ?: return OverlaySettings.Builder().build()
                    val tMs = presentationTimeUs / 1000
                    val visible = tMs >= o.startMs && tMs < o.endMs
                    return OverlaySettings.Builder()
                        .setAlphaScale(if (visible) 1f else 0f)
                        .setBackgroundFrameAnchor(o.x * 2f - 1f, 1f - o.y * 2f)
                        .setOverlayFrameAnchor(0f, 0f)
                        .build()
                }
            })
        }
        val composition = builder.build()

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(s.bitrateMbps * 1_000_000).build()
            )
            .build()

        val out = File(context.cacheDir, "export_tmp.mp4")
        if (out.exists()) out.delete()

        val done = CompletableDeferred<Unit>()
        activeDone = done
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
        } catch (e: Exception) {
            out.delete()
            throw e
        } finally {
            if (!done.isCompleted) t.cancel()
            transformer = null
            activeDone = null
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
