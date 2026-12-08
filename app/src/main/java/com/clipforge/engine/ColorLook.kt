@file:OptIn(UnstableApi::class)

package com.clipforge.engine

import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix
import com.clipforge.data.FilterType
import com.clipforge.data.Look

/**
 * Colour maths shared by the preview and the export.
 * The preview works on normal (gamma) colours, the export on linear light, so a few
 * constants differ ([linear]) to make both look about the same.
 */
object LookMath {
    // 4x5 row-major matrices: rows R,G,B,A; columns r,g,b,a,offset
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

    private fun contrast(c: Float, pivot: Float): FloatArray {
        val s = 1f + c
        val o = pivot * (1f - s)
        return floatArrayOf(
            s, 0f, 0f, 0f, o,
            0f, s, 0f, 0f, o,
            0f, 0f, s, 0f, o,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    private fun brightness(b: Float, scale: Float): FloatArray {
        val o = b * scale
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

    fun matrix(look: Look, linear: Boolean): FloatArray {
        val pivot = if (linear) 0.2f else 0.45f
        val bScale = if (linear) 0.1f else 0.2f

        fun filter(f: FilterType): FloatArray = when (f) {
            FilterType.NONE -> identity()
            FilterType.BW -> saturation(0f)
            FilterType.SEPIA -> sepia
            FilterType.WARM -> tint(1.12f, 1.0f, 0.88f)
            FilterType.COOL -> tint(0.88f, 1.0f, 1.12f)
            FilterType.VINTAGE -> concat(concat(lerp(identity(), sepia, 0.6f), contrast(-0.12f, pivot)), brightness(0.15f, bScale))
            FilterType.VIVID -> concat(saturation(1.4f), contrast(0.15f, pivot))
            FilterType.FADE -> concat(contrast(-0.2f, pivot), brightness(0.4f, bScale))
        }

        var m = lerp(identity(), filter(look.filter), look.intensity.coerceIn(0f, 1f))
        if (look.saturation != 0f) m = concat(m, saturation(1f + look.saturation))
        if (look.contrast != 0f) m = concat(m, contrast(look.contrast, pivot))
        if (look.warmth != 0f) m = concat(m, tint(1f + 0.2f * look.warmth, 1f, 1f - 0.2f * look.warmth))
        if (look.brightness != 0f) m = concat(m, brightness(look.brightness, bScale))
        return m
    }

    /** Same matrix in the format of android.graphics.ColorMatrix (offsets 0..255). */
    fun androidMatrix(look: Look): FloatArray {
        val m = matrix(look, linear = false)
        for (r in 0 until 4) m[r * 5 + 4] *= 255f
        return m
    }
}

/** Export-side GPU effect: filter + adjust (+ optional fade in/out) in one pass. */
class ColorLookEffect(private val look: Look, private val totalMs: Long) : RgbMatrix {

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        var m = LookMath.matrix(look, linear = true)
        val f = fadeFactor(presentationTimeUs / 1000)
        if (f < 1f) {
            m = m.copyOf()
            for (row in 0 until 3) for (col in 0 until 5) m[row * 5 + col] *= f
        }
        return toGl(m)
    }

    private fun fadeFactor(tMs: Long): Float {
        var f = 1f
        if (look.fadeInMs > 0) f = minOf(f, tMs.toFloat() / look.fadeInMs)
        if (look.fadeOutMs > 0 && totalMs > 0) f = minOf(f, (totalMs - tMs).toFloat() / look.fadeOutMs)
        return f.coerceIn(0f, 1f)
    }

    /** 4x5 row-major -> 4x4 column-major; the offset rides on the (always 1) w component. */
    private fun toGl(m: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0 until 3) for (row in 0 until 4) out[col * 4 + row] = m[row * 5 + col]
        for (row in 0 until 4) out[12 + row] = m[row * 5 + 3] + m[row * 5 + 4]
        return out
    }
}
