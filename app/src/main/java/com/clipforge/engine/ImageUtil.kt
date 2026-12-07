package com.clipforge.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri

/** Decodes a picture, scaled down so its width is at most [maxWidth]. */
fun loadBitmap(context: Context, uri: Uri, maxWidth: Int): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        if (bmp.width > maxWidth) {
            Bitmap.createScaledBitmap(
                bmp, maxWidth, (bmp.height * maxWidth.toFloat() / bmp.width).toInt().coerceAtLeast(1), true
            )
        } else bmp
    } catch (e: Exception) {
        null
    }
}
