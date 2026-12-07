package com.clipforge.data

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Meta(val durationMs: Long, val width: Int, val height: Int)

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    val clips = mutableStateListOf<Clip>()
    val texts = mutableStateListOf<TextItem>()
    var selectedId by mutableStateOf<Long?>(null)
    var selectedTextId by mutableStateOf<Long?>(null)
    var audio by mutableStateOf<AudioItem?>(null)
    var aspect by mutableStateOf(Aspect.ORIGINAL)
    private var nextId = 1L

    // ---------- clips ----------
    fun addUris(uris: List<Uri>, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            for (u in uris) {
                val m = withContext(Dispatchers.IO) { meta(u) }
                if (m.durationMs > 0) {
                    clips.add(Clip(nextId++, u, m.durationMs, 0, m.durationMs, width = m.width, height = m.height))
                }
            }
            onDone()
        }
    }

    private fun meta(u: Uri): Meta {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(getApplication(), u)
            fun key(k: Int) = r.extractMetadata(k)?.toIntOrNull() ?: 0
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var w = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            var h = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val rot = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            if (w <= 0 || h <= 0) { w = 1920; h = 1080 }
            Meta(d, w, h)
        } catch (e: Exception) {
            Meta(0, 1920, 1080)
        } finally {
            r.release()
        }
    }

    fun split(globalMs: Long) {
        val loc = locate(clips, globalMs) ?: return
        val c = clips[loc.index]
        if (loc.offsetMs < 300 || loc.offsetMs > c.lengthMs - 300) return
        val cut = c.startMs + (loc.offsetMs * c.speed).toLong()
        clips[loc.index] = c.copy(endMs = cut)
        clips.add(loc.index + 1, c.copy(id = nextId++, startMs = cut))
    }

    fun delete(id: Long) {
        clips.removeAll { it.id == id }
        if (selectedId == id) selectedId = null
    }

    fun toggleMute(id: Long) {
        val i = clips.indexOfFirst { it.id == id }
        if (i >= 0) clips[i] = clips[i].copy(muted = !clips[i].muted)
    }

    fun setSpeed(id: Long, speed: Float) {
        val i = clips.indexOfFirst { it.id == id }
        if (i >= 0) clips[i] = clips[i].copy(speed = speed)
    }

    fun trim(id: Long, start: Long, end: Long) {
        val i = clips.indexOfFirst { it.id == id }
        if (i < 0) return
        val c = clips[i]
        val s = start.coerceIn(0, c.sourceDurationMs - 500)
        val e = end.coerceIn(s + 500, c.sourceDurationMs)
        clips[i] = c.copy(startMs = s, endMs = e)
    }

    // ---------- text ----------
    fun addText(atMs: Long, totalMs: Long) {
        val s = atMs.coerceIn(0, maxOf(0L, totalMs - 500))
        val e = minOf(totalMs, s + 3000).coerceAtLeast(s + 500)
        val t = TextItem(nextId++, "Text", s, e)
        texts.add(t)
        selectedTextId = t.id
        selectedId = null
    }

    fun updateText(id: Long, f: (TextItem) -> TextItem) {
        val i = texts.indexOfFirst { it.id == id }
        if (i >= 0) texts[i] = f(texts[i])
    }

    fun deleteText(id: Long) {
        texts.removeAll { it.id == id }
        if (selectedTextId == id) selectedTextId = null
    }

    // ---------- music ----------
    fun setAudio(uri: Uri) {
        viewModelScope.launch {
            val m = withContext(Dispatchers.IO) { meta(uri) }
            if (m.durationMs > 0) audio = AudioItem(uri, m.durationMs)
        }
    }

    fun reset() {
        clips.clear()
        texts.clear()
        audio = null
        aspect = Aspect.ORIGINAL
        selectedId = null
        selectedTextId = null
    }
}
