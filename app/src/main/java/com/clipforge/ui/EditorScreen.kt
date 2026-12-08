@file:OptIn(UnstableApi::class, ExperimentalMaterial3Api::class, FlowPreview::class)

package com.clipforge.ui

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.LayoutInflater
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.clipforge.R
import com.clipforge.data.Aspect
import com.clipforge.data.AudioItem
import com.clipforge.data.Clip
import com.clipforge.data.EditorViewModel
import com.clipforge.data.FilterType
import com.clipforge.data.Look
import com.clipforge.data.TextItem
import com.clipforge.data.fmt
import com.clipforge.data.locate
import com.clipforge.data.startOf
import com.clipforge.engine.LookMath
import com.clipforge.engine.Thumbs
import com.clipforge.engine.loadBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private val DP_STEPS = listOf(6f, 12f, 24f, 48f, 96f)
private val SPEEDS = listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 3f, 4f)
private val TEXT_COLORS = listOf(Color.White, Color(0xFFFFEB3B), Color(0xFFFF5252), Color(0xFF22D3EE))
private val STICKER_EMOJI = listOf("😀", "😂", "😍", "😎", "🔥", "⭐", "❤️", "👍", "🎉", "✨", "💯", "👀", "🙏", "😢", "🤯", "➡️")
private val CYAN = Color(0xFF22D3EE)

private enum class Tool { NONE, SPEED, RATIO, TEXT, MUSIC, STICKERS, OVERLAY, LOOK }

// ------------------------------------------------------------------------------------------
// helpers
// ------------------------------------------------------------------------------------------

private fun inflatePlayer(ctx: Context, player: Player): PlayerView =
    (LayoutInflater.from(ctx).inflate(R.layout.player_view, null) as PlayerView).also { it.player = player }

/** Colour look on the live preview: the video is a TextureView, so a layer paint can tint it. */
private fun applyLookPaint(pv: PlayerView, m: FloatArray?) {
    if (pv.tag === m) return
    pv.tag = m
    val tv = pv.videoSurfaceView as? TextureView ?: return
    if (m == null) tv.setLayerPaint(null)
    else tv.setLayerPaint(Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(m)) })
}

private fun isMedia(t: TextItem) = t.imageUri != null || t.videoUri != null

private fun clampSize(t: TextItem, s: Float) = if (isMedia(t)) s.coerceIn(0.05f, 1.2f) else s.coerceIn(0.02f, 0.6f)

/** Where a layer sits inside the preview (pixels). */
private fun layerRect(t: TextItem, boxW: Float, boxH: Float, measurer: TextMeasurer, density: Density): Rect {
    val w: Float
    val h: Float
    if (isMedia(t)) {
        w = t.size * boxW
        h = w * t.aspect
    } else {
        val fs = with(density) { (t.size * boxH).toSp() }
        val r = measurer.measure(
            AnnotatedString(t.text.ifEmpty { " " }),
            TextStyle(fontSize = fs, textAlign = TextAlign.Center),
        )
        w = r.size.width.toFloat()
        h = r.size.height.toFloat()
    }
    val cx = t.x * boxW
    val cy = t.y * boxH
    return Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
}

private fun assignLanes(layers: List<TextItem>): Map<Long, Int> {
    val ends = mutableListOf<Long>()
    val out = HashMap<Long, Int>()
    layers.sortedBy { it.startMs }.forEach { t ->
        var lane = ends.indexOfFirst { it <= t.startMs }
        if (lane < 0) { ends.add(t.endMs); lane = ends.lastIndex } else ends[lane] = t.endMs
        out[t.id] = lane
    }
    return out
}

// ------------------------------------------------------------------------------------------
// screen
// ------------------------------------------------------------------------------------------

@Composable
fun EditorScreen(vm: EditorViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val exo = remember { ExoPlayer.Builder(context).build() }
    val music = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(Unit) { onDispose { exo.release(); music.release() } }

    var playheadMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf(Tool.NONE) }
    var boxW by remember { mutableFloatStateOf(1f) }
    var boxH by remember { mutableFloatStateOf(1f) }
    var zoomIdx by remember { mutableIntStateOf(2) }
    val dpPerSec = DP_STEPS[zoomIdx]

    val snapshot = vm.clips.toList()
    val total = snapshot.sumOf { it.lengthMs }
    val latest by rememberUpdatedState(snapshot)
    val latestAudio by rememberUpdatedState(vm.audio)
    val playheadState = rememberUpdatedState(playheadMs)

    fun seekGlobal(ms: Long) {
        playheadMs = ms.coerceIn(0, total)
        locate(latest, playheadMs)?.let {
            exo.seekTo(it.index, (it.offsetMs * latest[it.index].speed).toLong())
        }
    }

    DisposableEffect(exo) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlayerError(error: PlaybackException) {
                vm.error = "Preview problem: ${error.errorCodeName}"
            }
        }
        exo.addListener(l)
        onDispose { exo.removeListener(l) }
    }

    // Rebuild the player playlist whenever the clips change.
    LaunchedEffect(snapshot) {
        if (snapshot.isEmpty()) {
            exo.clearMediaItems()
            playheadMs = 0
        } else {
            val pos = playheadMs
            exo.setMediaItems(snapshot.map { it.toMediaItem() })
            exo.prepare()
            seekGlobal(pos)
        }
    }

    LaunchedEffect(vm.audio?.uri) {
        val a = vm.audio
        if (a == null) music.clearMediaItems() else {
            music.setMediaItem(MediaItem.fromUri(a.uri))
            music.prepare()
        }
    }

    // Playhead follows playback; speed, mute and music are synced here.
    LaunchedEffect(Unit) {
        while (true) {
            val l = latest
            val idx = exo.currentMediaItemIndex
            val clip = l.getOrNull(idx)
            if (clip != null) {
                exo.setPlaybackSpeed(clip.speed)
                exo.volume = if (clip.muted) 0f else 1f
                if (exo.isPlaying) {
                    playheadMs = startOf(l, idx) + (exo.currentPosition / clip.speed).toLong()
                }
            }
            val a = latestAudio
            if (a != null) {
                val inRange = playheadMs >= a.startMs && playheadMs < a.startMs + a.durationMs
                music.volume = a.volume
                if (exo.isPlaying && inRange) {
                    if (!music.isPlaying) {
                        music.seekTo(playheadMs - a.startMs)
                        music.play()
                    }
                } else if (music.isPlaying) music.pause()
            } else if (music.isPlaying) music.pause()
            delay(33)
        }
    }

    BackHandler { vm.record(); onClose() }

    // Undo history + auto-save: watch the whole project, settle for 300 ms, then record.
    LaunchedEffect(Unit) {
        snapshotFlow { vm.snapshot() }.debounce(300).collect { vm.record() }
    }

    val addPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris -> if (uris.isNotEmpty()) vm.addUris(uris) }
    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.setAudio(uri) }
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) vm.addImageOverlay(uri, playheadMs, total) }
    val videoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) vm.addVideoOverlay(uri, playheadMs, total) }

    val sel = snapshot.firstOrNull { it.id == vm.selectedId }
    val selLayer = vm.texts.firstOrNull { it.id == vm.selectedTextId }
    val srcRatio = snapshot.firstOrNull()?.let { it.width.toFloat() / it.height } ?: (16f / 9f)
    val ratio = vm.aspect.ratio ?: srcRatio
    val previewLook = vm.look.copy(fadeInMs = 0, fadeOutMs = 0)
    val lookArr: FloatArray? = remember(vm.look) {
        if (previewLook.isNeutral) null else LookMath.androidMatrix(previewLook)
    }
    val cropPreview = vm.aspect != Aspect.ORIGINAL && vm.fill

    Column(Modifier.fillMaxSize().background(Color(0xFF101114))) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { vm.record(); onClose() }) { Text("Close") }
            TextButton(onClick = { vm.undo() }, enabled = vm.canUndo) { Text("Undo") }
            TextButton(onClick = { vm.redo() }, enabled = vm.canRedo) { Text("Redo") }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = { exo.pause(); showExport = true },
                enabled = snapshot.isNotEmpty(),
            ) { Text("Export") }
        }

        // ---------------- preview ----------------
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .aspectRatio(ratio)
                    .background(Color.Black)
                    .onSizeChanged {
                        boxW = it.width.toFloat().coerceAtLeast(1f)
                        boxH = it.height.toFloat().coerceAtLeast(1f)
                    }
            ) {
                AndroidView(
                    factory = { inflatePlayer(it, exo) },
                    update = {
                        it.resizeMode = if (cropPreview) AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        else AspectRatioFrameLayout.RESIZE_MODE_FIT
                        applyLookPaint(it, lookArr)
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                // Freeze frames are drawn here (ExoPlayer's own picture output can stay black).
                val curClip = locate(snapshot, playheadMs)?.let { snapshot.getOrNull(it.index) }
                if (curClip != null && curClip.isImage) FreezeFrame(curClip, cropPreview, lookArr)

                // picture-in-picture videos
                vm.texts.filter { it.videoUri != null }.forEach { t ->
                    key(t.id) {
                        OverlayVideoPreview(t, layerRect(t, boxW, boxH, measurer, density), playheadMs, isPlaying, lookArr)
                    }
                }
                // text, emoji, pictures
                vm.texts.filter { it.videoUri == null && playheadMs >= it.startMs && playheadMs < it.endMs }.forEach { t ->
                    key(t.id) { LayerPreview(t, layerRect(t, boxW, boxH, measurer, density), boxH) }
                }

                // selection frame + touch handling: tap = select, drag = move, pinch or corner dot = resize
                Canvas(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val ph = playheadState.value
                            val bw = size.width.toFloat()
                            val bh = size.height.toFloat()
                            fun active(t: TextItem) = ph >= t.startMs && ph < t.endMs
                            val sel0 = vm.texts.firstOrNull { it.id == vm.selectedTextId && active(it) }
                            var mode = 0 // 0 = nothing, 1 = move, 2 = corner resize
                            var startDist = 1f
                            val startSize = sel0?.size ?: 0.1f
                            if (sel0 != null) {
                                val r = layerRect(sel0, bw, bh, measurer, this)
                                val handle = Offset(r.right, r.bottom)
                                if ((down.position - handle).getDistance() < 28.dp.toPx()) {
                                    mode = 2
                                    startDist = maxOf(1f, (handle - r.center).getDistance())
                                } else if (r.inflate(12.dp.toPx()).contains(down.position)) {
                                    mode = 1
                                }
                            }
                            var moved = false
                            var totalPan = Offset.Zero
                            do {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.count { it.pressed }
                                val pan = ev.calculatePan()
                                val zoom = ev.calculateZoom()
                                totalPan += pan
                                if (!moved) {
                                    if (totalPan.getDistance() > viewConfiguration.touchSlop ||
                                        (pressed >= 2 && abs(zoom - 1f) > 0.02f)
                                    ) moved = true
                                }
                                if (moved && sel0 != null) {
                                    if (pressed >= 2) {
                                        vm.updateText(sel0.id) {
                                            it.copy(
                                                size = clampSize(it, it.size * zoom),
                                                x = (it.x + pan.x / bw).coerceIn(0f, 1f),
                                                y = (it.y + pan.y / bh).coerceIn(0f, 1f),
                                            )
                                        }
                                        ev.changes.forEach { it.consume() }
                                    } else if (mode == 2) {
                                        val c = layerRect(sel0, bw, bh, measurer, this).center
                                        val nd = (ev.changes.first().position - c).getDistance()
                                        vm.updateText(sel0.id) { it.copy(size = clampSize(it, startSize * nd / startDist)) }
                                        ev.changes.forEach { it.consume() }
                                    } else if (mode == 1) {
                                        vm.updateText(sel0.id) {
                                            it.copy(
                                                x = (it.x + pan.x / bw).coerceIn(0f, 1f),
                                                y = (it.y + pan.y / bh).coerceIn(0f, 1f),
                                            )
                                        }
                                        ev.changes.forEach { it.consume() }
                                    }
                                }
                            } while (ev.changes.any { it.pressed })

                            if (!moved) {
                                val hit = vm.texts.lastOrNull {
                                    active(it) && layerRect(it, bw, bh, measurer, this).inflate(10.dp.toPx())
                                        .contains(down.position)
                                }
                                vm.selectedTextId = hit?.id
                                if (hit != null) {
                                    vm.selectedId = null
                                    tool = Tool.TEXT
                                }
                            }
                        }
                    }
                ) {
                    val s = vm.texts.firstOrNull { it.id == vm.selectedTextId }
                    if (s != null && playheadMs >= s.startMs && playheadMs < s.endMs) {
                        val r = layerRect(s, size.width, size.height, measurer, this)
                        drawRect(Color.White, topLeft = r.topLeft, size = r.size, style = Stroke(1.5.dp.toPx()))
                        drawCircle(Color.White, 10.dp.toPx(), Offset(r.right, r.bottom))
                        drawCircle(CYAN, 6.dp.toPx(), Offset(r.right, r.bottom))
                    }
                }
            }
        }

        // ---------------- play row ----------------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = {
                if (exo.isPlaying) exo.pause() else {
                    if (playheadMs >= total - 50) seekGlobal(0)
                    exo.play()
                }
            }) { Text(if (isPlaying) "Pause" else "Play") }
            Text("${fmt(playheadMs)} / ${fmt(total)}", color = Color.White)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { if (zoomIdx > 0) zoomIdx-- }) { Text("−") }
            TextButton(onClick = { if (zoomIdx < DP_STEPS.lastIndex) zoomIdx++ }) { Text("+") }
        }

        // ---------------- timeline ----------------
        Timeline(
            clips = snapshot,
            layers = vm.texts.toList(),
            audio = vm.audio,
            selectedId = vm.selectedId,
            selectedLayerId = vm.selectedTextId,
            playheadMs = playheadMs,
            totalMs = total,
            dpPerSec = dpPerSec,
            onScrub = { ms ->
                if (exo.isPlaying) exo.pause()
                seekGlobal(ms)
            },
            onTapClip = { id -> vm.selectedId = id; vm.selectedTextId = null },
            onTapLayer = { id -> vm.selectedTextId = id; vm.selectedId = null; tool = Tool.TEXT },
            onAddClip = {
                addPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            },
        )

        // ---------------- panels + toolbar ----------------
        Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
            if (sel != null && sel.isImage && tool == Tool.NONE) FreezeLength(vm, sel)
            if (sel != null && !sel.isImage && tool == Tool.NONE) {
                var range by remember(sel.id, sel.startMs, sel.endMs) {
                    mutableStateOf(sel.startMs.toFloat()..sel.endMs.toFloat())
                }
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        "Trim: ${fmt(range.start.toLong())} – ${fmt(range.endInclusive.toLong())}",
                        color = Color.White,
                    )
                    RangeSlider(
                        value = range,
                        onValueChange = { range = it },
                        valueRange = 0f..sel.sourceDurationMs.toFloat(),
                        onValueChangeFinished = {
                            vm.trim(sel.id, range.start.toLong(), range.endInclusive.toLong())
                        },
                    )
                }
            }

            when (tool) {
                Tool.SPEED -> Column(Modifier.padding(horizontal = 16.dp)) {
                    if (sel == null) Text("Tap a clip on the timeline first", color = Color.White)
                    else if (sel.isImage) Text("Not available for freeze frames", color = Color.White)
                    else Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SPEEDS.forEach { sp ->
                            FilterChip(
                                selected = sel.speed == sp,
                                onClick = { vm.setSpeed(sel.id, sp) },
                                label = { Text("${sp}x") },
                            )
                        }
                    }
                }

                Tool.RATIO -> Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Aspect.entries.forEach { a ->
                            FilterChip(
                                selected = vm.aspect == a,
                                onClick = { vm.aspect = a },
                                label = { Text(a.label) },
                            )
                        }
                    }
                    if (vm.aspect != Aspect.ORIGINAL) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = vm.fill, onClick = { vm.fill = true }, label = { Text("Fill (crop)") })
                            FilterChip(selected = !vm.fill, onClick = { vm.fill = false }, label = { Text("Fit (black bars)") })
                        }
                    }
                }

                Tool.TEXT -> Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(onClick = { vm.addText(playheadMs, total) }, enabled = total > 0) { Text("+ Add text") }
                    if (selLayer != null) LayerEditor(vm, selLayer, total)
                    else Text("Add text, or tap an object in the preview or a bar on the timeline", color = Color.White)
                }

                Tool.MUSIC -> Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { audioPicker.launch(arrayOf("audio/*")) }) {
                            Text(if (vm.audio == null) "Add music" else "Change music")
                        }
                        if (vm.audio != null) TextButton(onClick = { vm.audio = null }) { Text("Remove") }
                    }
                    vm.audio?.let { a ->
                        Text("Volume ${(a.volume * 100).toInt()}%", color = Color.White)
                        Slider(
                            value = a.volume,
                            onValueChange = { v -> vm.audio = a.copy(volume = v) },
                            valueRange = 0f..1f,
                        )
                        if (total > 1000) {
                            Text("Starts at ${fmt(a.startMs)}", color = Color.White)
                            Slider(
                                value = a.startMs.toFloat().coerceIn(0f, total.toFloat()),
                                onValueChange = { v -> vm.audio = a.copy(startMs = v.toLong()) },
                                valueRange = 0f..total.toFloat(),
                            )
                        }
                    }
                }

                Tool.LOOK -> LookPanel(vm)

                Tool.STICKERS -> Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    STICKER_EMOJI.forEach { e ->
                        TextButton(
                            onClick = { vm.addText(playheadMs, total, e, 0.18f) },
                            enabled = total > 0,
                        ) { Text(e, fontSize = 28.sp) }
                    }
                }

                Tool.OVERLAY -> Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                            enabled = total > 0,
                        ) { Text("+ Video") }
                        Button(
                            onClick = {
                                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            enabled = total > 0,
                        ) { Text("+ Picture") }
                    }
                    if (selLayer != null) LayerEditor(vm, selLayer, total)
                    else Text("Add a video or picture, then drag it in the preview. Pinch or drag the corner dot to resize.", color = Color.White)
                }

                Tool.NONE -> {}
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(onClick = { vm.split(playheadMs) }, enabled = snapshot.isNotEmpty()) { Text("Split") }
                FilledTonalButton(
                    onClick = { if (selLayer != null) vm.deleteText(selLayer.id) else sel?.let { vm.delete(it.id) } },
                    enabled = sel != null || selLayer != null,
                ) { Text("Delete") }
                FilledTonalButton(onClick = { sel?.let { vm.toggleMute(it.id) } }, enabled = sel != null) {
                    Text(if (sel?.muted == true) "Unmute" else "Mute")
                }
                FilledTonalButton(onClick = {
                    addPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }) { Text("Add clip") }
                FilledTonalButton(onClick = { vm.freeze(playheadMs) }, enabled = snapshot.isNotEmpty()) { Text("Freeze") }
                FilledTonalButton(
                    onClick = { sel?.let { vm.reverse(it.id) } },
                    enabled = sel != null && !sel.isImage,
                ) { Text("Reverse") }
                ToolButton("Speed", tool == Tool.SPEED) { tool = if (tool == Tool.SPEED) Tool.NONE else Tool.SPEED }
                ToolButton("Ratio", tool == Tool.RATIO) { tool = if (tool == Tool.RATIO) Tool.NONE else Tool.RATIO }
                ToolButton("Text", tool == Tool.TEXT) { tool = if (tool == Tool.TEXT) Tool.NONE else Tool.TEXT }
                ToolButton("Music", tool == Tool.MUSIC) { tool = if (tool == Tool.MUSIC) Tool.NONE else Tool.MUSIC }
                ToolButton("Look", tool == Tool.LOOK) { tool = if (tool == Tool.LOOK) Tool.NONE else Tool.LOOK }
                ToolButton("Stickers", tool == Tool.STICKERS) { tool = if (tool == Tool.STICKERS) Tool.NONE else Tool.STICKERS }
                ToolButton("Overlay", tool == Tool.OVERLAY) { tool = if (tool == Tool.OVERLAY) Tool.NONE else Tool.OVERLAY }
            }
        }
    }

    vm.busy?.let { msg ->
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text(msg) },
            text = { LinearProgressIndicator(progress = { vm.busyProgress }, modifier = Modifier.fillMaxWidth()) },
        )
    }
    vm.error?.let { msg ->
        AlertDialog(
            onDismissRequest = { vm.error = null },
            confirmButton = { TextButton(onClick = { vm.error = null }) { Text("OK") } },
            text = { Text(msg) },
        )
    }

    if (showExport) {
        ExportSheet(
            clips = snapshot,
            texts = vm.texts.toList(),
            audio = vm.audio,
            aspect = vm.aspect,
            fill = vm.fill,
            look = vm.look,
            onDismiss = { showExport = false },
        )
    }
}

@Composable
private fun ToolButton(label: String, active: Boolean, onClick: () -> Unit) {
    if (active) Button(onClick = onClick) { Text(label) }
    else FilledTonalButton(onClick = onClick) { Text(label) }
}

// ------------------------------------------------------------------------------------------
// preview pieces
// ------------------------------------------------------------------------------------------

@Composable
private fun FreezeFrame(c: Clip, crop: Boolean, lookArr: FloatArray?) {
    val context = LocalContext.current
    val bmp by produceState<ImageBitmap?>(null, c.uri) {
        value = withContext(Dispatchers.IO) { loadBitmap(context, c.uri, 1280)?.asImageBitmap() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        bmp?.let {
            Image(
                it, contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = if (crop) ContentScale.Crop else ContentScale.Fit,
                colorFilter = lookArr?.let { m -> ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(m)) },
            )
        }
    }
}

@Composable
private fun LayerPreview(t: TextItem, rect: Rect, boxH: Float) {
    val density = LocalDensity.current
    val uri = t.imageUri
    val place = Modifier.offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
    if (uri == null) {
        BasicText(
            t.text,
            style = TextStyle(
                color = Color(t.color),
                fontSize = with(density) { (t.size * boxH).toSp() },
                textAlign = TextAlign.Center,
            ),
            modifier = place,
        )
    } else {
        val context = LocalContext.current
        val bmp by produceState<ImageBitmap?>(null, uri) {
            value = withContext(Dispatchers.IO) { loadBitmap(context, uri, 1024)?.asImageBitmap() }
        }
        bmp?.let {
            Image(
                it, contentDescription = null,
                modifier = place.size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }),
                contentScale = ContentScale.FillBounds,
            )
        }
    }
}

/** A second video playing on top of the main one; stays in sync with the playhead. */
@Composable
private fun OverlayVideoPreview(t: TextItem, rect: Rect, playheadMs: Long, playing: Boolean, lookArr: FloatArray?) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val player = remember(t.id) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            setMediaItem(MediaItem.fromUri(t.videoUri!!))
            prepare()
        }
    }
    DisposableEffect(t.id) { onDispose { player.release() } }
    val inRange = playheadMs >= t.startMs && playheadMs < t.endMs
    val target = (playheadMs - t.startMs).coerceAtLeast(0)
    LaunchedEffect(playing, inRange) {
        if (inRange) player.seekTo(target)
        if (playing && inRange) player.play() else player.pause()
    }
    LaunchedEffect(playheadMs) {
        if (inRange && (!playing || abs(player.currentPosition - target) > 500)) player.seekTo(target)
    }
    AndroidView(
        factory = { inflatePlayer(it, player) },
        update = { applyLookPaint(it, lookArr) },
        modifier = Modifier
            .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
            .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() })
            .alpha(if (inRange) 1f else 0f),
    )
}

// ------------------------------------------------------------------------------------------
// timeline (CapCut style: playhead stays in the middle, the tracks scroll under it)
// ------------------------------------------------------------------------------------------

@Composable
private fun Timeline(
    clips: List<Clip>,
    layers: List<TextItem>,
    audio: AudioItem?,
    selectedId: Long?,
    selectedLayerId: Long?,
    playheadMs: Long,
    totalMs: Long,
    dpPerSec: Float,
    onScrub: (Long) -> Unit,
    onTapClip: (Long) -> Unit,
    onTapLayer: (Long) -> Unit,
    onAddClip: () -> Unit,
) {
    val density = LocalDensity.current.density
    val scroll = rememberScrollState()
    var vpPx by remember { mutableIntStateOf(0) }
    var programmatic by remember { mutableStateOf(false) }
    val vpDp = vpPx / density
    val padDp = vpDp / 2f
    val totalDp = totalMs / 1000f * dpPerSec

    val lanes = remember(layers) { assignLanes(layers) }
    val laneCount = (lanes.values.maxOrNull() ?: -1) + 1
    val audioY = 60 + laneCount * 28
    val heightDp = audioY + 30

    // keep the scroll position in step with the playhead
    LaunchedEffect(playheadMs, dpPerSec, vpPx) {
        if (vpPx > 0 && (!scroll.isScrollInProgress || programmatic)) {
            programmatic = true
            scroll.scrollTo((playheadMs / 1000f * dpPerSec * density).toInt())
            programmatic = false
        }
    }
    // and the other way round: dragging the timeline moves the playhead
    LaunchedEffect(dpPerSec) {
        snapshotFlow { scroll.value }.collect { v ->
            if (!programmatic && scroll.isScrollInProgress) {
                onScrub((v / density / dpPerSec * 1000f).toLong())
            }
        }
    }

    Box(Modifier.fillMaxWidth().height(heightDp.dp).onSizeChanged { vpPx = it.width }) {
        Box(Modifier.fillMaxSize().horizontalScroll(scroll)) {
            Box(
                Modifier
                    .width((totalDp + vpDp + 64f).dp)
                    .fillMaxHeight()
                    .pointerInput(clips, layers, dpPerSec, vpPx, laneCount) {
                        detectTapGestures { off ->
                            val xDp = off.x / density - padDp
                            val yDp = off.y / density
                            val ms = (xDp / dpPerSec * 1000f).toLong()
                            when {
                                yDp < 58 -> {
                                    if (xDp > totalDp) {
                                        onAddClip()
                                    } else {
                                        var acc = 0L
                                        for (c in clips) {
                                            if (ms < acc + c.lengthMs) { onTapClip(c.id); break }
                                            acc += c.lengthMs
                                        }
                                    }
                                }
                                else -> {
                                    val lane = ((yDp - 60) / 28).toInt()
                                    if (lane in 0 until laneCount) {
                                        layers.lastOrNull { lanes[it.id] == lane && ms >= it.startMs && ms < it.endMs }
                                            ?.let { onTapLayer(it.id) }
                                    }
                                }
                            }
                        }
                    }
            ) {
                Box(Modifier.padding(start = padDp.dp)) {
                    // ---- video row with thumbnails ----
                    var startMs = 0L
                    clips.forEach { c ->
                        val widthDp = c.lengthMs / 1000f * dpPerSec
                        val startDp = startMs / 1000f * dpPerSec
                        ClipStrip(c, startDp, widthDp, dpPerSec, scroll.value / density - padDp, vpDp, c.id == selectedId)
                        startMs += c.lengthMs
                    }
                    // "+" at the end of the video row
                    Box(
                        Modifier.offset(x = (totalDp + 8f).dp).size(44.dp, 56.dp)
                            .clip(RoundedCornerShape(6.dp)).background(Color(0xFF2A2D35)),
                        contentAlignment = Alignment.Center,
                    ) { Text("+", color = Color.White, fontSize = 24.sp) }

                    // ---- layers (text, stickers, pictures, videos) ----
                    layers.forEach { t ->
                        val lane = lanes[t.id] ?: 0
                        val bg = when {
                            t.videoUri != null -> Color(0xFF6A4C93)
                            t.imageUri != null -> Color(0xFF2E7D6B)
                            else -> Color(0xFF8D6E63)
                        }
                        Box(
                            Modifier
                                .offset(x = (t.startMs / 1000f * dpPerSec).dp, y = (60 + lane * 28).dp)
                                .width(((t.endMs - t.startMs) / 1000f * dpPerSec).dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(bg)
                                .then(if (t.id == selectedLayerId) Modifier.border(2.dp, Color.White, RoundedCornerShape(5.dp)) else Modifier),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                when {
                                    t.videoUri != null -> "Video"
                                    t.imageUri != null -> "Picture"
                                    else -> t.text
                                },
                                color = Color.White, maxLines = 1, fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 6.dp),
                            )
                        }
                    }

                    // ---- music ----
                    if (audio != null) {
                        val len = minOf(audio.durationMs, (totalMs - audio.startMs).coerceAtLeast(0))
                        Box(
                            Modifier
                                .offset(x = (audio.startMs / 1000f * dpPerSec).dp, y = audioY.dp)
                                .width((len / 1000f * dpPerSec).dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color(0xFF2E7D32)),
                            contentAlignment = Alignment.CenterStart,
                        ) { Text("♪ Music", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp)) }
                    }
                }
            }
        }
        // the fixed playhead
        Box(Modifier.align(Alignment.Center).width(2.dp).fillMaxHeight().background(Color.White))
    }
}

@Composable
private fun ClipStrip(
    c: Clip,
    startDp: Float,
    widthDp: Float,
    dpPerSec: Float,
    scrollDp: Float,
    vpDp: Float,
    selected: Boolean,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .offset(x = startDp.dp)
            .width(widthDp.dp)
            .height(56.dp)
            .clip(shape)
            .background(Color(0xFF37474F))
            .then(if (selected) Modifier.border(2.dp, Color.White, shape) else Modifier)
    ) {
        val cellDp = 56f
        val visStart = scrollDp - startDp - cellDp
        val visEnd = scrollDp + vpDp - startDp
        val j0 = maxOf(0, floor(visStart / cellDp).toInt())
        val j1 = minOf(ceil(widthDp / cellDp).toInt() - 1, floor(visEnd / cellDp).toInt())
        for (j in j0..j1) {
            key(j) { ThumbCell(c, j, cellDp, dpPerSec) }
        }
        val label = buildString {
            if (c.isImage) append("freeze ")
            if (c.muted) append("muted ")
            if (c.speed != 1f) append("${c.speed}x ")
            append(fmt(c.lengthMs))
        }
        Text(
            label, color = Color.White, fontSize = 11.sp,
            modifier = Modifier.padding(2.dp).background(Color(0x99000000), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun ThumbCell(c: Clip, j: Int, cellDp: Float, dpPerSec: Float) {
    val context = LocalContext.current
    val timeMs = c.startMs + ((j * cellDp + cellDp / 2) / dpPerSec * 1000f * c.speed).toLong()
    val th = (160f * c.height / c.width).toInt().coerceIn(16, 320)
    val bmp by produceState<ImageBitmap?>(null, c.uri, timeMs / 500) {
        value = Thumbs.get(context, c.uri, c.isImage, timeMs, 160, th)?.asImageBitmap()
    }
    Box(Modifier.offset(x = (j * cellDp).dp).width(cellDp.dp).fillMaxHeight()) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

// ------------------------------------------------------------------------------------------
// panels
// ------------------------------------------------------------------------------------------

private enum class Adj(val label: String, val icon: String) {
    BRIGHT("Brightness", "☀"), CONTRAST("Contrast", "◐"), SAT("Saturation", "💧"),
    WARM("Warmth", "🌡"), FADE_IN("Fade in", "◢"), FADE_OUT("Fade out", "◣"),
}

private fun filterColor(f: FilterType) = when (f) {
    FilterType.NONE -> Color(0xFF455A64)
    FilterType.BW -> Color(0xFF9E9E9E)
    FilterType.SEPIA -> Color(0xFF8D6E63)
    FilterType.WARM -> Color(0xFFFF9800)
    FilterType.COOL -> Color(0xFF42A5F5)
    FilterType.VINTAGE -> Color(0xFFBCAAA4)
    FilterType.VIVID -> Color(0xFFE91E63)
    FilterType.FADE -> Color(0xFFCFD8DC)
}

@Composable
private fun LookPanel(vm: EditorViewModel) {
    var tab by remember { mutableIntStateOf(1) }
    var adj by remember { mutableStateOf(Adj.BRIGHT) }
    val look = vm.look
    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
            listOf("Filters", "Adjust").forEachIndexed { i, label ->
                Text(
                    label,
                    color = if (tab == i) Color.White else Color(0xFF8A8F98),
                    fontSize = 17.sp,
                    modifier = Modifier.clickable { tab = i }.padding(vertical = 4.dp),
                )
            }
        }
        if (tab == 0) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterType.entries.forEach { f ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable {
                        vm.look = look.copy(filter = f)
                    }) {
                        Box(
                            Modifier.size(62.dp).clip(RoundedCornerShape(8.dp)).background(filterColor(f))
                                .then(if (look.filter == f) Modifier.border(2.dp, CYAN, RoundedCornerShape(8.dp)) else Modifier)
                        )
                        Text(f.label, color = if (look.filter == f) CYAN else Color.White, fontSize = 12.sp)
                    }
                }
            }
            if (look.filter != FilterType.NONE) {
                Text("Strength ${(look.intensity * 100).toInt()}", color = Color.White, fontSize = 13.sp)
                Slider(value = look.intensity, onValueChange = { vm.look = look.copy(intensity = it) }, valueRange = 0f..1f)
            }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Adj.entries.forEach { a ->
                    val changed = when (a) {
                        Adj.BRIGHT -> look.brightness != 0f
                        Adj.CONTRAST -> look.contrast != 0f
                        Adj.SAT -> look.saturation != 0f
                        Adj.WARM -> look.warmth != 0f
                        Adj.FADE_IN -> look.fadeInMs != 0L
                        Adj.FADE_OUT -> look.fadeOutMs != 0L
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { adj = a }) {
                        Box(
                            Modifier.size(52.dp).clip(RoundedCornerShape(26.dp))
                                .background(Color(0xFF2A2D35))
                                .then(if (adj == a) Modifier.border(2.dp, CYAN, RoundedCornerShape(26.dp)) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) { Text(a.icon, fontSize = 22.sp, color = if (changed) CYAN else Color.White) }
                        Text(a.label, color = if (adj == a) CYAN else Color.White, fontSize = 12.sp)
                    }
                }
            }
            val fade = adj == Adj.FADE_IN || adj == Adj.FADE_OUT
            val value = when (adj) {
                Adj.BRIGHT -> look.brightness
                Adj.CONTRAST -> look.contrast
                Adj.SAT -> look.saturation
                Adj.WARM -> look.warmth
                Adj.FADE_IN -> look.fadeInMs / 3000f
                Adj.FADE_OUT -> look.fadeOutMs / 3000f
            }
            Text(
                if (fade) "${adj.label}: ${"%.1f".format(value * 3f)} s (export only)" else "${adj.label}: ${(value * 100).toInt()}",
                color = Color.White, fontSize = 13.sp,
            )
            Slider(
                value = value,
                valueRange = if (fade) 0f..1f else -1f..1f,
                onValueChange = { v ->
                    vm.look = when (adj) {
                        Adj.BRIGHT -> look.copy(brightness = v)
                        Adj.CONTRAST -> look.copy(contrast = v)
                        Adj.SAT -> look.copy(saturation = v)
                        Adj.WARM -> look.copy(warmth = v)
                        Adj.FADE_IN -> look.copy(fadeInMs = (v * 3000).toLong())
                        Adj.FADE_OUT -> look.copy(fadeOutMs = (v * 3000).toLong())
                    }
                },
            )
        }
        TextButton(onClick = { vm.look = Look() }) { Text("Reset") }
    }
}

@Composable
private fun FreezeLength(vm: EditorViewModel, c: Clip) {
    var d by remember(c.id, c.endMs) { mutableFloatStateOf(c.endMs.toFloat()) }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text("Freeze length: ${fmt(d.toLong())}", color = Color.White)
        Slider(
            value = d.coerceIn(500f, 10000f),
            onValueChange = { d = it },
            valueRange = 500f..10000f,
            onValueChangeFinished = { vm.setImageDuration(c.id, d.toLong()) },
        )
    }
}

/** Editor for the selected text / sticker / picture / overlay video. */
@Composable
private fun LayerEditor(vm: EditorViewModel, t: TextItem, total: Long) {
    val media = isMedia(t)
    if (!media) {
        OutlinedTextField(
            value = t.text,
            onValueChange = { v -> vm.updateText(t.id) { it.copy(text = v) } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Text") },
        )
    }
    Text(if (media) "Size" else "Text size", color = Color.White)
    Slider(
        value = t.size.coerceIn(if (media) 0.05f else 0.02f, if (media) 1.2f else 0.6f),
        onValueChange = { v -> vm.updateText(t.id) { it.copy(size = clampSize(it, v)) } },
        valueRange = if (media) 0.05f..1.2f else 0.02f..0.6f,
    )
    if (!media) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Color", color = Color.White)
            TEXT_COLORS.forEach { c ->
                Box(
                    Modifier
                        .size(if (t.color == c.toArgb()) 34.dp else 26.dp)
                        .background(c)
                        .clickable { vm.updateText(t.id) { it.copy(color = c.toArgb()) } }
                )
            }
        }
    }
    if (total > 1000) {
        Text("Visible: ${fmt(t.startMs)} – ${fmt(t.endMs)}", color = Color.White)
        RangeSlider(
            value = t.startMs.toFloat().coerceIn(0f, total.toFloat())..t.endMs.toFloat().coerceIn(0f, total.toFloat()),
            onValueChange = { r ->
                val s = r.start.toLong()
                var e = maxOf(r.endInclusive.toLong(), s + 300)
                if (t.videoUri != null && t.sourceDurationMs > 0) e = minOf(e, s + t.sourceDurationMs)
                vm.updateText(t.id) { it.copy(startMs = s, endMs = e) }
            },
            valueRange = 0f..total.toFloat(),
        )
    }
    TextButton(onClick = { vm.deleteText(t.id) }) { Text("Delete") }
    Text("Tap it in the preview, then drag to move. Pinch or drag the corner dot to resize.", color = Color.White)
}
