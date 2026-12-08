@file:OptIn(UnstableApi::class)

package com.clipforge.engine

import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix
import com.clipforge.data.FilterType
import com.clipforge.data.Look

/** Applies filter + brightness/contrast/saturation/warmth (+ optional fade in/out) in one GPU pass. */
class ColorLookEffect(private val look: Look, private val totalMs: Long) : RgbMatrix {

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        var m = buildMatrix(look)
        val f = fadeFactor(presentationTimeUs / 1000)
        if (f < 1f) m = scaleRgb(m, f)
        return toGl(m)
    }

    private fun fadeFactor(tMs: Long): Float {
        var f = 1f
        if (look.fadeInMs > 0) f = minOf(f, tMs.toFloat() / look.fadeInMs)
        if (look.fadeOutMs > 0 && totalMs > 0) f = minOf(f, (totalMs - tMs).toFloat() / look.fadeOutMs)
        return f.coerceIn(0f, 1f)
    }

    // 4x5 colour matrices, row-major: rows R,G,B,A; columns r,g,b,a,offset (values 0..1)
    private fun identity() = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    /** Result = apply [a] first, then [b]. */
    private fun concat(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(20)
        for (i in 0 until 4) for (j in 0 until 5) {
            var sum = 0f
            for (k in 0 until 4) sum += b[i * 5 + k] * a[k * 5 + j]
            if (j == 4) sum += b[i * 5 + 4]
            r[i * 5 + j] = sum
        }
        return r
    }

    private fun lerp(a: FloatArray, b: FloatArray, t: Float) = FloatArray(20) { a[it] + (b[it] - a[it]) * t }

    private fun saturation(s: Float): FloatArray {
        val lr = 0.2126f; val lg = 0.7152f; val lb = 0.0722f
        val i = 1f - s
        return floatArrayOf(
            lr * i + s, lg * i, lb * i, 0f, 0f,
            lr * i, lg * i + s, lb * i, 0f, 0f,
            lr * i, lg * i, lb * i + s, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    private fun contrast(c: Float): FloatArray {
        val s = 1f + c
        val o = 0.4f * (1f - s)
        return floatArrayOf(
            s, 0f, 0f, 0f, o,
            0f, s, 0f, 0f, o,
            0f, 0f, s, 0f, o,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    private fun brightness(b: Float): FloatArray {
        val o = b * 0.25f
        return floatArrayOf(
            1f, 0f, 0f, 0f, o,
            0f, 1f, 0f, 0f, o,
            0f, 0f, 1f, 0f, o,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    private fun tint(r: Float, g: Float, b: Float) = floatArrayOf(
        r, 0f, 0f, 0f, 0f,
        0f, g, 0f, 0f, 0f,
        0f, 0f, b, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    private val sepia = floatArrayOf(
        0.393f, 0.769f, 0.189f, 0f, 0f,
        0.349f, 0.686f, 0.168f, 0f, 0f,
        0.272f, 0.534f, 0.131f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    private fun filterMatrix(f: FilterType): FloatArray = when (f) {
        FilterType.NONE -> identity()
        FilterType.BW -> saturation(0f)
        FilterType.SEPIA -> sepia
        FilterType.WARM -> tint(1.12f, 1.0f, 0.88f)
        FilterType.COOL -> tint(0.88f, 1.0f, 1.12f)
        FilterType.VINTAGE -> concat(concat(lerp(identity(), sepia, 0.6f), contrast(-0.12f)), brightness(0.12f))
        FilterType.VIVID -> concat(saturation(1.4f), contrast(0.15f))
        FilterType.FADE -> concat(contrast(-0.2f), brightness(0.3f))
    }

    private fun buildMatrix(l: Look): FloatArray {
        var m = lerp(identity(), filterMatrix(l.filter), l.intensity.coerceIn(0f, 1f))
        if (l.saturation != 0f) m = concat(m, saturation(1f + l.saturation))
        if (l.contrast != 0f) m = concat(m, contrast(l.contrast))
        if (l.warmth != 0f) m = concat(m, tint(1f + 0.2f * l.warmth, 1f, 1f - 0.2f * l.warmth))
        if (l.brightness != 0f) m = concat(m, brightness(l.brightness))
        return m
    }

    private fun scaleRgb(m: FloatArray, f: Float): FloatArray {
        val r = m.copyOf()
        for (row in 0 until 3) for (col in 0 until 5) r[row * 5 + col] = m[row * 5 + col] * f
        return r
    }

    /** 4x5 row-major -> 4x4 column-major; the offset rides on the (always 1) w component. */
    private fun toGl(m: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0 until 3) for (row in 0 until 4) out[col * 4 + row] = m[row * 5 + col]
        for (row in 0 until 4) out[12 + row] = m[row * 5 + 3] + m[row * 5 + 4]
        return out
    }
}
