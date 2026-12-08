@file:OptIn(ExperimentalMaterial3Api::class)

package com.clipforge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.clipforge.data.Aspect
import com.clipforge.data.AudioItem
import com.clipforge.data.Clip
import com.clipforge.data.Look
import com.clipforge.data.TextItem
import com.clipforge.engine.CodecCaps
import com.clipforge.engine.ExportCancelledException
import com.clipforge.engine.ExportManager
import com.clipforge.engine.ExportSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ExportSheet(
    clips: List<Clip>,
    texts: List<TextItem>,
    audio: AudioItem?,
    aspect: Aspect,
    fill: Boolean,
    look: Look,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val caps = remember { CodecCaps.query() }
    val manager = remember { ExportManager(context) }
    DisposableEffect(Unit) { onDispose { manager.cancel() } }

    val allowed = remember {
        ExportSettings.HEIGHTS.filter { it.first <= caps.maxHeight }
            .ifEmpty { listOf(1080 to "1080p") }
    }
    var resIdx by remember {
        mutableIntStateOf(allowed.indexOfFirst { it.first == 1080 }.takeIf { it >= 0 } ?: allowed.lastIndex)
    }
    var fpsIdx by remember { mutableIntStateOf(2) }
    val maxBr = caps.maxBitrateMbps.coerceIn(10, 100)
    var bitrate by remember { mutableFloatStateOf(minOf(20f, maxBr.toFloat())) }
    var hevc by remember { mutableStateOf(false) }

    var exporting by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }

    val seconds = clips.sumOf { it.lengthMs } / 1000.0
    val estMb = bitrate * seconds / 8.0

    ModalBottomSheet(onDismissRequest = { if (!exporting) onDismiss() }) {
        Column(
            Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Export", style = MaterialTheme.typography.titleLarge)

            Text("Resolution: ${allowed[resIdx].second}")
            if (allowed.size > 1) {
                Slider(
                    value = resIdx.toFloat(),
                    onValueChange = { resIdx = it.toInt().coerceIn(0, allowed.lastIndex) },
                    valueRange = 0f..allowed.lastIndex.toFloat(),
                    steps = maxOf(0, allowed.size - 2),
                    enabled = !exporting,
                )
            }

            Text("Frame rate: ${ExportSettings.FPS[fpsIdx]} fps")
            Slider(
                value = fpsIdx.toFloat(),
                onValueChange = { fpsIdx = it.toInt().coerceIn(0, ExportSettings.FPS.lastIndex) },
                valueRange = 0f..ExportSettings.FPS.lastIndex.toFloat(),
                steps = ExportSettings.FPS.size - 2,
                enabled = !exporting,
            )

            Text("Bitrate: ${bitrate.toInt()} Mbps (phone max ~$maxBr)")
            Slider(
                value = bitrate,
                onValueChange = { bitrate = it },
                valueRange = 5f..maxBr.toFloat(),
                enabled = !exporting,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !hevc, onClick = { hevc = false }, label = { Text("H.264") }, enabled = !exporting)
                if (caps.hevc) {
                    FilterChip(selected = hevc, onClick = { hevc = true }, label = { Text("H.265 (HEVC)") }, enabled = !exporting)
                }
            }

            Text("Watermark: none")
            Text("Estimated file size: %.0f MB".format(estMb))

            if (exporting) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { manager.cancel() }) { Text("Cancel") }
            } else {
                Button(
                    onClick = {
                        val s = ExportSettings(
                            height = allowed[resIdx].first,
                            fps = ExportSettings.FPS[fpsIdx],
                            bitrateMbps = bitrate.toInt(),
                            hevc = hevc,
                        )
                        scope.launch {
                            exporting = true
                            progress = 0f
                            message = null
                            try {
                                manager.run(clips, texts, audio, aspect, fill, look, s) { progress = it }
                                message = "Saved to Movies/ClipForge"
                            } catch (e: ExportCancelledException) {
                                message = "Export cancelled"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                message = "Failed: ${e.message}"
                            } finally {
                                exporting = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Export") }
            }
            message?.let { Text(it) }
        }
    }
}
