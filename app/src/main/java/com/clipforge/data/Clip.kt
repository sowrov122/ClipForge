package com.clipforge.data

import android.net.Uri
import androidx.media3.common.MediaItem

data class Clip(
    val id: Long,
    val uri: Uri,
    val sourceDurationMs: Long,
    val startMs: Long,
    val endMs: Long,
    val muted: Boolean = false,
    val speed: Float = 1f,
    val width: Int = 1920,
    val height: Int = 1080,
    /** A still picture shown for (endMs - startMs), e.g. a freeze frame. */
    val isImage: Boolean = false,
) {
    /** Length on the timeline (after speed change). */
    val lengthMs: Long get() = ((endMs - startMs) / speed).toLong().coerceAtLeast(1)

    fun toMediaItem(): MediaItem =
        if (isImage) {
            MediaItem.Builder().setUri(uri).setImageDurationMs(endMs - startMs).build()
        } else {
            MediaItem.Builder()
                .setUri(uri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                        .setEndPositionMs(endMs)
                        .build()
                )
                .build()
        }
}

data class Loc(val index: Int, val offsetMs: Long)

/** Global timeline position -> (clip index, timeline offset inside that clip). */
fun locate(clips: List<Clip>, ms: Long): Loc? {
    if (clips.isEmpty()) return null
    var acc = 0L
    for ((i, c) in clips.withIndex()) {
        if (ms < acc + c.lengthMs) return Loc(i, (ms - acc).coerceAtLeast(0))
        acc += c.lengthMs
    }
    return Loc(clips.lastIndex, clips.last().lengthMs)
}

fun startOf(clips: List<Clip>, index: Int): Long = clips.take(index).sumOf { it.lengthMs }

fun fmt(ms: Long): String {
    val s = ms / 1000.0
    val m = (s / 60).toInt()
    return "%d:%04.1f".format(m, s - m * 60)
}
