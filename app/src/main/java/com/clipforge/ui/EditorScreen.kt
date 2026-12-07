@file:OptIn(UnstableApi::class, ExperimentalMaterial3Api::class)

package com.clipforge.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.clipforge.data.Clip
import com.clipforge.data.EditorViewModel
import com.clipforge.data.fmt
import com.clipforge.data.locate
import com.clipforge.data.startOf
import kotlinx.coroutines.delay

private const val DP_PER_SEC = 40f

@Composable
fun EditorScreen(vm: EditorViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val exo = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(Unit) { onDispose { exo.release() } }

    var playheadMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }

    val snapshot = vm.clips.toList()
    val total = snapshot.sumOf { it.lengthMs }
    val latest by rememberUpdatedState(snapshot)

    fun seekGlobal(ms: Long) {
        playheadMs = ms.coerceIn(0, total)
        locate(latest, playheadMs)?.let { exo.seekTo(it.index, it.offsetMs) }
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

    // Playhead follows playback.
    LaunchedEffect(Unit) {
        while (true) {
            if (exo.isPlaying) {
                val l = latest
                val idx = exo.currentMediaItemIndex
                playheadMs = startOf(l, idx) + exo.currentPosition
                exo.volume = if (l.getOrNull(idx)?.muted == true) 0f else 1f
            }
            delay(33)
        }
    }

    val addPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris -> if (uris.isNotEmpty()) vm.addUris(uris) }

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

        AndroidView(
            factory = { PlayerView(it).apply { useController = false; player = exo } },
            modifier = Modifier.fillMaxWidth().weight(1f),
        )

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
            selectedId = vm.selectedId,
            playheadMs = playheadMs,
            totalMs = total,
        ) { ms ->
            seekGlobal(ms)
            vm.selectedId = locate(snapshot, ms)?.let { snapshot[it.index].id }
        }

        val sel = snapshot.firstOrNull { it.id == vm.selectedId }
        if (sel != null) {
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

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(onClick = { vm.split(playheadMs) }, enabled = snapshot.isNotEmpty()) {
                Text("Split")
            }
            FilledTonalButton(
                onClick = { sel?.let { vm.delete(it.id) } },
                enabled = sel != null,
            ) { Text("Delete") }
            FilledTonalButton(
                onClick = { sel?.let { vm.toggleMute(it.id) } },
                enabled = sel != null,
            ) { Text(if (sel?.muted == true) "Unmute" else "Mute") }
            FilledTonalButton(onClick = {
                addPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            }) { Text("Add clip") }
        }
    }

    if (showExport) ExportSheet(clips = snapshot, onDismiss = { showExport = false })
}

@Composable
private fun Timeline(
    clips: List<Clip>,
    selectedId: Long?,
    playheadMs: Long,
    totalMs: Long,
    onSeek: (Long) -> Unit,
) {
    val density = LocalDensity.current.density
    val totalDp = totalMs / 1000f * DP_PER_SEC
    Box(
        Modifier.fillMaxWidth().height(72.dp).horizontalScroll(rememberScrollState())
    ) {
        Box(
            Modifier
                .width(totalDp.dp + 40.dp)
                .fillMaxHeight()
                .pointerInput(totalMs) {
                    detectTapGestures { off ->
                        val ms = (off.x / density / DP_PER_SEC * 1000).toLong()
                        onSeek(ms.coerceIn(0, totalMs))
                    }
                }
        ) {
            Row {
                clips.forEachIndexed { i, c ->
                    Box(
                        Modifier
                            .width((c.lengthMs / 1000f * DP_PER_SEC).dp)
                            .fillMaxHeight()
                            .padding(1.dp)
                            .background(if (c.id == selectedId) Color(0xFF0E7490) else Color(0xFF37474F)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            "${i + 1}${if (c.muted) " (muted)" else ""}\n${fmt(c.lengthMs)}",
                            color = Color.White,
                            modifier = Modifier.padding(4.dp),
                        )
                    }
                }
            }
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
