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
    /** If set, this layer is a video playing on top of the main video (picture-in-picture). */
    val videoUri: Uri? = null,
    /** height / width, for picture and video layers. */
    val aspect: Float = 0.5625f,
    val sourceDurationMs: Long = 0,
)

data class AudioItem(
    val uri: Uri,
    val durationMs: Long,
    val startMs: Long = 0,
    val volume: Float = 1f,
)

enum class FilterType(val label: String) {
    NONE("None"), BW("B&W"), SEPIA("Sepia"), WARM("Warm"),
    COOL("Cool"), VINTAGE("Vintage"), VIVID("Vivid"), FADE("Fade"),
}

/** Project-wide colour look. Adjust values are -1..1, 0 = unchanged. */
data class Look(
    val filter: FilterType = FilterType.NONE,
    val intensity: Float = 1f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
) {
    val isNeutral: Boolean
        get() = filter == FilterType.NONE && brightness == 0f && contrast == 0f &&
            saturation == 0f && warmth == 0f && fadeInMs == 0L && fadeOutMs == 0L
}

data class ProjectSnapshot(
    val clips: List<Clip>,
    val texts: List<TextItem>,
    val audio: AudioItem?,
    val aspect: Aspect,
    val fill: Boolean,
    val look: Look,
)
