package com.clipforge.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** Timeline thumbnails: loaded on demand on one background thread and cached. */
object Thumbs {
    private val cache = LruCache<String, Bitmap>(200)
    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val retrievers = HashMap<String, MediaMetadataRetriever>() // only touched on [dispatcher]

    suspend fun get(context: Context, uri: Uri, isImage: Boolean, timeMs: Long, w: Int, h: Int): Bitmap? {
        val key = if (isImage) uri.toString() else "$uri@${timeMs / 500}"
        cache.get(key)?.let { return it }
        val bmp = withContext(dispatcher) { load(context, uri, isImage, timeMs, w, h) } ?: return null
        cache.put(key, bmp)
        return bmp
    }

    private fun load(context: Context, uri: Uri, isImage: Boolean, timeMs: Long, w: Int, h: Int): Bitmap? = try {
        if (isImage) {
            loadBitmap(context, uri, w)
        } else {
            val r = retrievers.getOrPut(uri.toString()) {
                MediaMetadataRetriever().also { it.setDataSource(context, uri) }
            }
            r.getScaledFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w, h)
        }
    } catch (e: Exception) {
        null
    }
}
