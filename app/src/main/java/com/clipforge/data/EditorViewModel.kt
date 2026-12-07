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

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    val clips = mutableStateListOf<Clip>()
    var selectedId by mutableStateOf<Long?>(null)
    private var nextId = 1L

    fun addUris(uris: List<Uri>, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            for (u in uris) {
                val d = withContext(Dispatchers.IO) { duration(u) }
                if (d > 0) clips.add(Clip(nextId++, u, d, 0, d))
            }
            onDone()
        }
    }

    private fun duration(u: Uri): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(getApplication(), u)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            r.release()
        }
    }

    fun split(globalMs: Long) {
        val loc = locate(clips, globalMs) ?: return
        val c = clips[loc.index]
        if (loc.offsetMs < 300 || loc.offsetMs > c.lengthMs - 300) return
        val cut = c.startMs + loc.offsetMs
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

    fun trim(id: Long, start: Long, end: Long) {
        val i = clips.indexOfFirst { it.id == id }
        if (i < 0) return
        val c = clips[i]
        val s = start.coerceIn(0, c.sourceDurationMs - 500)
        val e = end.coerceIn(s + 500, c.sourceDurationMs)
        clips[i] = c.copy(startMs = s, endMs = e)
    }

    fun reset() {
        clips.clear()
        selectedId = null
    }
}
