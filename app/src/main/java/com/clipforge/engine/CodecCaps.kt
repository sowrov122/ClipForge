package com.clipforge.engine

import android.media.MediaCodecList

data class Caps(val maxHeight: Int, val maxBitrateMbps: Int, val hevc: Boolean)

object CodecCaps {
    /** Asks the phone's hardware/software encoders what they can really do. */
    fun query(): Caps {
        var h = 0
        var br = 0
        var hevc = false
        try {
            for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (!info.isEncoder) continue
                for (type in info.supportedTypes) {
                    if (type.equals("video/avc", true)) {
                        val v = info.getCapabilitiesForType(type).videoCapabilities
                        h = maxOf(h, v.supportedHeights.upper)
                        br = maxOf(br, v.bitrateRange.upper / 1_000_000)
                    }
                    if (type.equals("video/hevc", true)) hevc = true
                }
            }
        } catch (_: Exception) {
        }
        return Caps(if (h > 0) h else 1080, if (br > 0) br else 20, hevc)
    }
}
