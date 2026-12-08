package com.clipforge.data

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clipforge.engine.ReverseEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class Meta(val durationMs: Long, val width: Int, val height: Int)

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ProjectStore(app)

    val clips = mutableStateListOf<Clip>()
    val texts = mutableStateListOf<TextItem>()
    var selectedId by mutableStateOf<Long?>(null)
    var selectedTextId by mutableStateOf<Long?>(null)
    var audio by mutableStateOf<AudioItem?>(null)
    var aspect by mutableStateOf(Aspect.ORIGINAL)
    /** true = fill the frame (crop), false = fit inside (black bars). Only matters when aspect != ORIGINAL. */
    var fill by mutableStateOf(true)
    var look by mutableStateOf(Look())

    var busy by mutableStateOf<String?>(null)
    var busyProgress by mutableFloatStateOf(0f)
    var error by mutableStateOf<String?>(null)

    var projectId by mutableStateOf<String?>(null)
    var projectName by mutableStateOf("")
    val projects = mutableStateListOf<ProjectInfo>()

    private var nextId = 1L

    // ---------- undo / redo ----------
    private val undoStack = ArrayDeque<ProjectSnapshot>()
    private val redoStack = ArrayDeque<ProjectSnapshot>()
    private var current: ProjectSnapshot? = null
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)

    fun snapshot() = ProjectSnapshot(clips.toList(), texts.toList(), audio, aspect, fill, look)

    /** Call (debounced) whenever the project may have changed. Pushes history and auto-saves. */
    fun record() {
        val s = snapshot()
        val cur = current
        if (cur == null) {
            current = s
            persist(s)
            return
        }
        if (s == cur) return
        undoStack.addLast(cur)
        while (undoStack.size > 50) undoStack.removeFirst()
        redoStack.clear()
        current = s
        canUndo = true
        canRedo = false
        persist(s)
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        current?.let { redoStack.addLast(it) }
        applySnapshot(prev)
        current = prev
        canUndo = undoStack.isNotEmpty()
        canRedo = true
        persist(prev)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        current?.let { undoStack.addLast(it) }
        applySnapshot(next)
        current = next
        canUndo = true
        canRedo = redoStack.isNotEmpty()
        persist(next)
    }

    private fun applySnapshot(s: ProjectSnapshot) {
        clips.clear(); clips.addAll(s.clips)
        texts.clear(); texts.addAll(s.texts)
        audio = s.audio
        aspect = s.aspect
        fill = s.fill
        look = s.look
        selectedId = null
        selectedTextId = null
    }

    // ---------- projects ----------
    private fun persist(s: ProjectSnapshot) {
        val id = projectId ?: return
        if (s.clips.isEmpty()) return
        val name = projectName
        viewModelScope.launch(Dispatchers.IO) {
            try {
                store.save(id, name, s)
            } catch (_: Exception) {
            }
        }
    }

    fun refreshProjects() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { store.list() }
            projects.clear()
            projects.addAll(list)
        }
    }

    fun newProject() {
        reset()
        projectId = System.currentTimeMillis().toString()
        projectName = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())
    }

    fun deleteProject(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.delete(id) }
            if (projectId == id) {
                reset()
                projectId = null
            }
            refreshProjects()
        }
    }

    fun openProject(id: String, onOpened: () -> Unit) {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                store.load(id)?.let { (name, snap) ->
                    // Drop media that is no longer readable (deleted, or permission lost).
                    val okClips = snap.clips.filter { canRead(it.uri) }
                    val okTexts = snap.texts.filter {
                        (it.imageUri == null || canRead(it.imageUri)) && (it.videoUri == null || canRead(it.videoUri))
                    }
                    val okAudio = snap.audio?.takeIf { canRead(it.uri) }
                    val missing = (snap.clips.size - okClips.size) + (snap.texts.size - okTexts.size) +
                        (if (snap.audio != null && okAudio == null) 1 else 0)
                    Triple(name, snap.copy(clips = okClips, texts = okTexts, audio = okAudio), missing)
                }
            }
            if (loaded == null) {
                error = "Could not open this project."
                return@launch
            }
            val (name, snap, missing) = loaded
            reset()
            applySnapshot(snap)
            projectId = id
            projectName = name
            nextId = (snap.clips.map { it.id } + snap.texts.map { it.id }).maxOrNull()?.plus(1) ?: 1L
            current = snap
            if (missing > 0) error = "$missing media file(s) could not be found and were removed."
            onOpened()
        }
    }

    private fun canRead(u: Uri): Boolean = try {
        getApplication<Application>().contentResolver.openAssetFileDescriptor(u, "r")?.use { true } ?: false
    } catch (e: Exception) {
        false
    }

    private fun keepAccess(u: Uri) {
        try {
            getApplication<Application>().contentResolver
                .takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
    }

    private fun mediaDir() = File(getApplication<Application>().filesDir, "media").apply { mkdirs() }

    // ---------- clips ----------
    fun addUris(uris: List<Uri>, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            for (u in uris) {
                keepAccess(u)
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

    fun setImageDuration(id: Long, ms: Long) {
        val i = clips.indexOfFirst { it.id == id }
        if (i >= 0) clips[i] = clips[i].copy(startMs = 0, endMs = ms, sourceDurationMs = ms)
    }

    // ---------- text / stickers / picture layers ----------
    fun addImageOverlay(uri: Uri, atMs: Long, totalMs: Long) {
        keepAccess(uri)
        viewModelScope.launch {
            val aspect = withContext(Dispatchers.IO) { imageAspect(uri) }
            addText(atMs, totalMs, text = "", size = 0.3f, imageUri = uri, aspect = aspect)
        }
    }

    private fun imageAspect(uri: Uri): Float = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        getApplication<Application>().contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth > 0 && o.outHeight > 0) o.outHeight.toFloat() / o.outWidth else 1f
    } catch (e: Exception) {
        1f
    }

    /** A second video shown on top of the main video (picture-in-picture). */
    fun addVideoOverlay(uri: Uri, atMs: Long, totalMs: Long) {
        keepAccess(uri)
        viewModelScope.launch {
            val m = withContext(Dispatchers.IO) { meta(uri) }
            if (m.durationMs <= 0) {
                error = "Could not read this video."
                return@launch
            }
            val s = atMs.coerceIn(0, maxOf(0L, totalMs - 500))
            val e = minOf(s + m.durationMs, totalMs).coerceAtLeast(s + 500)
            val t = TextItem(
                nextId++, "", s, e, x = 0.72f, y = 0.28f, size = 0.4f,
                videoUri = uri, aspect = m.height.toFloat() / m.width, sourceDurationMs = m.durationMs,
            )
            texts.add(t)
            selectedTextId = t.id
            selectedId = null
        }
    }

    fun addText(
        atMs: Long,
        totalMs: Long,
        text: String = "Text",
        size: Float = 0.07f,
        imageUri: Uri? = null,
        aspect: Float = 0.5625f,
    ) {
        val s = atMs.coerceIn(0, maxOf(0L, totalMs - 500))
        val e = minOf(totalMs, s + 3000).coerceAtLeast(s + 500)
        val t = TextItem(nextId++, text, s, e, size = size, imageUri = imageUri, aspect = aspect)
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
        keepAccess(uri)
        viewModelScope.launch {
            val m = withContext(Dispatchers.IO) { meta(uri) }
            if (m.durationMs > 0) audio = AudioItem(uri, m.durationMs)
        }
    }

    // ---------- freeze frame ----------
    fun freeze(globalMs: Long, durationMs: Long = 2000) {
        val loc = locate(clips, globalMs) ?: return
        val c = clips[loc.index]
        if (c.isImage) return
        val srcMs = c.startMs + (loc.offsetMs * c.speed).toLong()
        val id = nextId++
        viewModelScope.launch {
            val file = File(mediaDir(), "freeze_${System.currentTimeMillis()}.jpg")
            val dims = withContext(Dispatchers.IO) {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(getApplication(), c.uri)
                    val b = r.getFrameAtTime(srcMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (b == null) null else {
                        val w = b.width / 2 * 2
                        val h = b.height / 2 * 2
                        val e = if (w == b.width && h == b.height) b else Bitmap.createBitmap(b, 0, 0, w, h)
                        FileOutputStream(file).use { e.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                        w to h
                    }
                } catch (ex: Exception) {
                    null
                } finally {
                    r.release()
                }
            }
            if (dims == null) {
                error = "Could not read a frame at this position."
                return@launch
            }
            val img = Clip(
                id, Uri.fromFile(file), durationMs, 0, durationMs,
                width = dims.first, height = dims.second, isImage = true,
            )
            val i = clips.indexOfFirst { it.id == c.id }
            if (i < 0) return@launch
            val cur = clips[i]
            when {
                loc.offsetMs < 300 -> clips.add(i, img)
                loc.offsetMs > cur.lengthMs - 300 -> clips.add(i + 1, img)
                else -> {
                    clips[i] = cur.copy(endMs = srcMs)
                    clips.add(i + 1, img)
                    clips.add(i + 2, cur.copy(id = nextId++, startMs = srcMs))
                }
            }
            selectedId = img.id
        }
    }

    // ---------- reverse ----------
    fun reverse(id: Long) {
        val c = clips.firstOrNull { it.id == id } ?: return
        if (c.isImage) return
        viewModelScope.launch {
            busy = "Reversing clip..."
            busyProgress = 0f
            try {
                val nc = ReverseEngine.reverse(getApplication(), c, nextId++) { busyProgress = it }
                val j = clips.indexOfFirst { it.id == id }
                if (j >= 0) {
                    clips[j] = nc
                    selectedId = nc.id
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Reverse failed"
            } finally {
                busy = null
            }
        }
    }

    fun reset() {
        clips.clear()
        texts.clear()
        audio = null
        aspect = Aspect.ORIGINAL
        fill = true
        look = Look()
        selectedId = null
        selectedTextId = null
        undoStack.clear()
        redoStack.clear()
        current = null
        canUndo = false
        canRedo = false
    }
}
