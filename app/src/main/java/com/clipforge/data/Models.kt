package com.clipforge.data

import android.net.Uri

enum class Aspect(val label: String, val ratio: Float?) {
    ORIGINAL("Original", null),
    R16_9("16:9", 16f / 9f),
    R9_16("9:16", 9f / 16f),
    R1_1("1:1", 1f),
    R4_5("4:5", 0.8f),
}

/** x, y = centre of the text as a fraction of the frame; size = fraction of frame height. */
data class TextItem(
    val id: Long,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val size: Float = 0.07f,
    val color: Int = 0xFFFFFFFF.toInt(),
    /** If set, this layer is a picture (size = fraction of frame width) instead of text. */
    val imageUri: Uri? = null,
)

data class AudioItem(
    val uri: Uri,
    val durationMs: Long,
    val startMs: Long = 0,
    val volume: Float = 1f,
)
