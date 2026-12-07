@file:OptIn(UnstableApi::class, ExperimentalMaterial3Api::class)

package com.clipforge.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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

private enum class Tool { NONE, SPEED, RATIO, TEXT, MUSIC }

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

    val addPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris -> if (uris.isNotEmpty()) vm.addUris(uris) }
    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) vm.setAudio(uri) }

    val sel = snapshot.firstOrNull { it.id == vm.selectedId }
    val selText = vm.texts.firstOrNull { it.id == vm.selectedTextId }
    val srcRatio = snapshot.firstOrNull()?.let { it.width.toFloat() / it.height } ?: (16f / 9f)
    val ratio = vm.aspect.ratio ?: srcRatio

    Column(Modifier.fillMaxSize().background(Color(0xFF101114))) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) { Text("Close") }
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
                        it.resizeMode = if (vm.aspect == Aspect.ORIGINAL)
                            AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                vm.texts.filter { playheadMs >= it.startMs && playheadMs < it.endMs }.forEach { t ->
                    Text(
                        t.text,
                        color = Color(t.color),
                        fontSize = with(density) { (t.size * boxH).toSp() },
                        textAlign = TextAlign.Center,
                        modifier = Modifier.layout { m, c ->
                            val p = m.measure(Constraints())
                            layout(c.maxWidth, c.maxHeight) {
                                p.place(
                                    (t.x * c.maxWidth - p.width / 2f).toInt(),
                                    (t.y * c.maxHeight - p.height / 2f).toInt(),
                                )
                            }
                        },
                    )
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
            if (sel != null && tool == Tool.NONE) {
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

                Tool.RATIO -> Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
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
                        Button(onClick = { audioPicker.launch("audio/*") }) {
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
                ToolButton("Speed", tool == Tool.SPEED) { tool = if (tool == Tool.SPEED) Tool.NONE else Tool.SPEED }
                ToolButton("Ratio", tool == Tool.RATIO) { tool = if (tool == Tool.RATIO) Tool.NONE else Tool.RATIO }
                ToolButton("Text", tool == Tool.TEXT) { tool = if (tool == Tool.TEXT) Tool.NONE else Tool.TEXT }
                ToolButton("Music", tool == Tool.MUSIC) { tool = if (tool == Tool.MUSIC) Tool.NONE else Tool.MUSIC }
            }
        }
    }

    if (showExport) {
        ExportSheet(
            clips = snapshot,
            texts = vm.texts.toList(),
            audio = vm.audio,
            aspect = vm.aspect,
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
private fun TextEditor(vm: EditorViewModel, t: TextItem, total: Long) {
    OutlinedTextField(
        value = t.text,
        onValueChange = { v -> vm.updateText(t.id) { it.copy(text = v) } },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Text") },
    )
    Text("Size", color = Color.White)
    Slider(
        value = t.size,
        onValueChange = { v -> vm.updateText(t.id) { it.copy(size = v) } },
        valueRange = 0.03f..0.2f,
    )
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
    Text("Drag on the preview to move the text", color = Color.White)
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
                            "${i + 1}${if (c.muted) " muted" else ""}${if (c.speed != 1f) " ${c.speed}x" else ""}\n${fmt(c.lengthMs)}",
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
                ) { Text(t.text, color = Color.White, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp)) }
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
