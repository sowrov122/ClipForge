@file:OptIn(UnstableApi::class, ExperimentalMaterial3Api::class, FlowPreview::class)

package com.clipforge.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.Effect
import com.clipforge.data.FilterType
import com.clipforge.engine.ColorLookEffect
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.sp
import com.clipforge.engine.loadBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.clipforge.data.Aspect
import com.clipforge.data.AudioItem
import com.clipforge.data.Clip
import com.clipforge.data.EditorViewModel
import com.clipforge.data.TextItem
import com.clipforge.data.fmt
import com.clipforge.data.locate
import com.clipforge.data.startOf
import kotlinx.coroutines.delay

private const val DP_PER_SEC = 40f
private val SPEEDS = listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 3f, 4f)
private val TEXT_COLORS = listOf(Color.White, Color(0xFFFFEB3B), Color(0xFFFF5252), Color(0xFF22D3EE))

private val STICKER_EMOJI = listOf("😀", "😂", "😍", "😎", "🔥", "⭐", "❤️", "👍", "🎉", "✨", "💯", "👀", "🙏", "😢", "🤯", "➡️")

private enum class Tool { NONE, SPEED, RATIO, TEXT, MUSIC, STICKERS, OVERLAY, LOOK }

@Composable
fun EditorScreen(vm: EditorViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val exo = remember { ExoPlayer.Builder(context).build() }
    val music = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(Unit) { onDispose { exo.release(); music.release() } }

    var playheadMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf(Tool.NONE) }
    var boxW by remember { mutableFloatStateOf(1f) }
    var boxH by remember { mutableFloatStateOf(1f) }

    val snapshot = vm.clips.toList()
    val total = snapshot.sumOf { it.lengthMs }
    val latest by rememberUpdatedState(snapshot)
    val latestAudio by rememberUpdatedState(vm.audio)

    fun seekGlobal(ms: Long) {
        playheadMs = ms.coerceIn(0, total)
        locate(latest, playheadMs)?.let {
            exo.seekTo(it.index, (it.offsetMs * latest[it.index].speed).toLong())
        }
    }

    DisposableEffect(exo) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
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

    // Music preview player follows the chosen file.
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

    // Live preview of filter + adjust (fades are export-only).
    LaunchedEffect(vm.look) {
        val l = vm.look.copy(fadeInMs = 0, fadeOutMs = 0)
        exo.setVideoEffects(if (l.isNeutral) emptyList<Effect>() else listOf<Effect>(ColorLookEffect(l, 0)))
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

    val sel = snapshot.firstOrNull { it.id == vm.selectedId }
    val selText = vm.texts.firstOrNull { it.id == vm.selectedTextId }
    val srcRatio = snapshot.firstOrNull()?.let { it.width.toFloat() / it.height } ?: (16f / 9f)
    val ratio = vm.aspect.ratio ?: srcRatio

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

        // ---------- preview ----------
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .aspectRatio(ratio)
                    .onSizeChanged { boxW = it.width.toFloat().coerceAtLeast(1f); boxH = it.height.toFloat().coerceAtLeast(1f) }
                    .pointerInput(vm.selectedTextId) {
                        if (vm.selectedTextId != null) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                vm.selectedTextId?.let { id ->
                                    vm.updateText(id) {
                                        it.copy(
                                            x = (it.x + drag.x / boxW).coerceIn(0f, 1f),
                                            y = (it.y + drag.y / boxH).coerceIn(0f, 1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
            ) {
                AndroidView(
                    factory = { PlayerView(it).apply { useController = false; player = exo } },
                    update = {
                        it.resizeMode = if (vm.aspect == Aspect.ORIGINAL || !vm.fill)
                            AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                vm.texts.filter { playheadMs >= it.startMs && playheadMs < it.endMs }.forEach { t ->
                    key(t.id) { LayerPreview(t, boxW, boxH) }
                }
            }
        }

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
        }

        Timeline(
            clips = snapshot,
            texts = vm.texts.toList(),
            audio = vm.audio,
            selectedId = vm.selectedId,
            selectedTextId = vm.selectedTextId,
            playheadMs = playheadMs,
            totalMs = total,
        ) { ms, row ->
            seekGlobal(ms)
            when (row) {
                0 -> {
                    vm.selectedId = locate(snapshot, ms)?.let { snapshot[it.index].id }
                    vm.selectedTextId = null
                }
                1 -> {
                    vm.selectedTextId = vm.texts.firstOrNull { ms >= it.startMs && ms < it.endMs }?.id
                    if (vm.selectedTextId != null) { vm.selectedId = null; tool = Tool.TEXT }
                }
            }
        }

        // ---------- panels + toolbar (scrollable if it gets tall) ----------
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
                            FilterChip(
                                selected = vm.fill,
                                onClick = { vm.fill = true },
                                label = { Text("Fill (crop)") },
                            )
                            FilterChip(
                                selected = !vm.fill,
                                onClick = { vm.fill = false },
                                label = { Text("Fit (black bars)") },
                            )
                        }
                    }
                }

                Tool.TEXT -> Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.addText(playheadMs, total) }, enabled = total > 0) {
                            Text("+ Add text")
                        }
                        if (selText != null) {
                            TextButton(onClick = { vm.deleteText(selText.id) }) { Text("Delete text") }
                        }
                    }
                    if (selText != null) TextEditor(vm, selText, total)
                    else Text("Add text, or tap a text bar on the timeline", color = Color.White)
                }

                Tool.MUSIC -> Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { audioPicker.launch(arrayOf("audio/*")) }) {
                            Text(if (vm.audio == null) "Add music" else "Change music")
                        }
                        if (vm.audio != null) {
                            TextButton(onClick = { vm.audio = null }) { Text("Remove") }
                        }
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

                Tool.LOOK -> Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterType.entries.forEach { f ->
                            FilterChip(
                                selected = vm.look.filter == f,
                                onClick = { vm.look = vm.look.copy(filter = f) },
                                label = { Text(f.label) },
                            )
                        }
                    }
                    if (vm.look.filter != FilterType.NONE) {
                        LookSlider("Filter strength", vm.look.intensity, 0f..1f) { vm.look = vm.look.copy(intensity = it) }
                    }
                    LookSlider("Brightness", vm.look.brightness, -1f..1f) { vm.look = vm.look.copy(brightness = it) }
                    LookSlider("Contrast", vm.look.contrast, -1f..1f) { vm.look = vm.look.copy(contrast = it) }
                    LookSlider("Saturation", vm.look.saturation, -1f..1f) { vm.look = vm.look.copy(saturation = it) }
                    LookSlider("Warmth", vm.look.warmth, -1f..1f) { vm.look = vm.look.copy(warmth = it) }
                    Text("Fade in ${"%.1f".format(vm.look.fadeInMs / 1000f)}s (export)", color = Color.White)
                    Slider(
                        value = vm.look.fadeInMs / 1000f,
                        onValueChange = { vm.look = vm.look.copy(fadeInMs = (it * 1000).toLong()) },
                        valueRange = 0f..3f,
                    )
                    Text("Fade out ${"%.1f".format(vm.look.fadeOutMs / 1000f)}s (export)", color = Color.White)
                    Slider(
                        value = vm.look.fadeOutMs / 1000f,
                        onValueChange = { vm.look = vm.look.copy(fadeOutMs = (it * 1000).toLong()) },
                        valueRange = 0f..3f,
                    )
                    TextButton(onClick = { vm.look = com.clipforge.data.Look() }) { Text("Reset look") }
                }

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
                    Button(
                        onClick = {
                            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        enabled = total > 0,
                    ) { Text("+ Add picture") }
                    if (selText != null) TextEditor(vm, selText, total)
                    else Text("Pick a picture, drag it on the preview, resize with the slider", color = Color.White)
                }

                Tool.NONE -> {}
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(onClick = { vm.split(playheadMs) }, enabled = snapshot.isNotEmpty()) { Text("Split") }
                FilledTonalButton(onClick = { sel?.let { vm.delete(it.id) } }, enabled = sel != null) { Text("Delete") }
                FilledTonalButton(onClick = { sel?.let { vm.toggleMute(it.id) } }, enabled = sel != null) {
                    Text(if (sel?.muted == true) "Unmute" else "Mute")
                }
                FilledTonalButton(onClick = {
                    addPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }) { Text("Add clip") }
                FilledTonalButton(
                    onClick = { vm.freeze(playheadMs) },
                    enabled = snapshot.isNotEmpty(),
                ) { Text("Freeze") }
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

@Composable
private fun LookSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Text("$label ${(value * 100).toInt()}", color = Color.White)
    Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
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

@Composable
private fun LayerPreview(t: TextItem, boxW: Float, boxH: Float) {
    val density = LocalDensity.current
    val place = Modifier.layout { m, c ->
        val p = m.measure(Constraints())
        layout(c.maxWidth, c.maxHeight) {
            p.place(
                (t.x * c.maxWidth - p.width / 2f).toInt(),
                (t.y * c.maxHeight - p.height / 2f).toInt(),
            )
        }
    }
    val uri = t.imageUri
    if (uri == null) {
        Text(
            t.text,
            color = Color(t.color),
            fontSize = with(density) { (t.size * boxH).toSp() },
            textAlign = TextAlign.Center,
            modifier = place,
        )
    } else {
        val context = LocalContext.current
        val bmp by produceState<ImageBitmap?>(null, uri) {
            value = withContext(Dispatchers.IO) { loadBitmap(context, uri, 1024)?.asImageBitmap() }
        }
        bmp?.let {
            Image(it, contentDescription = null, modifier = place.width(with(density) { (t.size * boxW).toDp() }))
        }
    }
}

@Composable
private fun TextEditor(vm: EditorViewModel, t: TextItem, total: Long) {
    val isImage = t.imageUri != null
    if (!isImage) {
        OutlinedTextField(
            value = t.text,
            onValueChange = { v -> vm.updateText(t.id) { it.copy(text = v) } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Text") },
        )
    }
    Text(if (isImage) "Picture size" else "Size", color = Color.White)
    Slider(
        value = t.size.coerceIn(if (isImage) 0.05f else 0.03f, if (isImage) 0.95f else 0.3f),
        onValueChange = { v -> vm.updateText(t.id) { it.copy(size = v) } },
        valueRange = if (isImage) 0.05f..0.95f else 0.03f..0.3f,
    )
    if (!isImage) {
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
                val e = maxOf(r.endInclusive.toLong(), s + 300)
                vm.updateText(t.id) { it.copy(startMs = s, endMs = e) }
            },
            valueRange = 0f..total.toFloat(),
        )
    }
    TextButton(onClick = { vm.deleteText(t.id) }) { Text("Delete") }
    Text("Drag on the preview to move it", color = Color.White)
}

@Composable
private fun Timeline(
    clips: List<Clip>,
    texts: List<TextItem>,
    audio: AudioItem?,
    selectedId: Long?,
    selectedTextId: Long?,
    playheadMs: Long,
    totalMs: Long,
    onTap: (ms: Long, row: Int) -> Unit,
) {
    val density = LocalDensity.current.density
    val totalDp = totalMs / 1000f * DP_PER_SEC
    Box(Modifier.fillMaxWidth().height(116.dp).horizontalScroll(rememberScrollState())) {
        Box(
            Modifier
                .width(totalDp.dp + 40.dp)
                .fillMaxHeight()
                .pointerInput(totalMs) {
                    detectTapGestures { off ->
                        val ms = (off.x / density / DP_PER_SEC * 1000).toLong().coerceIn(0, totalMs)
                        val yDp = off.y / density
                        val row = when {
                            yDp < 64 -> 0
                            yDp < 90 -> 1
                            else -> 2
                        }
                        onTap(ms, row)
                    }
                }
        ) {
            // row 0: video clips
            Row {
                clips.forEachIndexed { i, c ->
                    Box(
                        Modifier
                            .width((c.lengthMs / 1000f * DP_PER_SEC).dp)
                            .height(64.dp)
                            .padding(1.dp)
                            .background(if (c.id == selectedId) Color(0xFF0E7490) else Color(0xFF37474F)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            "${i + 1}${if (c.isImage) " freeze" else ""}${if (c.muted) " muted" else ""}${if (c.speed != 1f) " ${c.speed}x" else ""}\n${fmt(c.lengthMs)}",
                            color = Color.White,
                            modifier = Modifier.padding(4.dp),
                        )
                    }
                }
            }
            // row 1: text bars
            texts.forEach { t ->
                Box(
                    Modifier
                        .offset(x = (t.startMs / 1000f * DP_PER_SEC).dp, y = 66.dp)
                        .width(((t.endMs - t.startMs) / 1000f * DP_PER_SEC).dp)
                        .height(22.dp)
                        .background(if (t.id == selectedTextId) Color(0xFFFFB300) else Color(0xFF8D6E63)),
                ) { Text(if (t.imageUri != null) "Image" else t.text, color = Color.White, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp)) }
            }
            // row 2: music bar
            if (audio != null) {
                val len = minOf(audio.durationMs, (totalMs - audio.startMs).coerceAtLeast(0))
                Box(
                    Modifier
                        .offset(x = (audio.startMs / 1000f * DP_PER_SEC).dp, y = 92.dp)
                        .width((len / 1000f * DP_PER_SEC).dp)
                        .height(22.dp)
                        .background(Color(0xFF2E7D32)),
                ) { Text("Music", color = Color.White, modifier = Modifier.padding(horizontal = 4.dp)) }
            }
            // playhead
            Box(
                Modifier
                    .offset(x = (playheadMs / 1000f * DP_PER_SEC).dp)
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(Color.White)
            )
        }
    }
}
