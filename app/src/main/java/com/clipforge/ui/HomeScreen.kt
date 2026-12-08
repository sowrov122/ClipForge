package com.clipforge.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.clipforge.data.EditorViewModel
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(vm: EditorViewModel, onOpenEditor: () -> Unit) {
    LaunchedEffect(Unit) { vm.refreshProjects() }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris ->
        if (uris.isNotEmpty()) {
            vm.newProject()
            vm.addUris(uris) { onOpenEditor() }
        }
    }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("ClipForge", style = MaterialTheme.typography.displaySmall)
        Text("Free video editor. Max export. No watermark.", Modifier.padding(top = 8.dp, bottom = 20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            }) { Text("New video") }
            if (vm.clips.isNotEmpty()) {
                Button(onClick = onOpenEditor) { Text("Continue editing") }
            }
        }
        Text("Projects", Modifier.padding(top = 28.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium)
        if (vm.projects.isEmpty()) {
            Text("Your saved projects will appear here.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vm.projects, key = { it.id }) { p ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${p.clipCount} clip(s) · " +
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                        .format(Date(p.updatedAt)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Button(onClick = { vm.openProject(p.id, onOpenEditor) }) { Text("Open") }
                        TextButton(onClick = { vm.deleteProject(p.id) }) { Text("Delete") }
                    }
                }
            }
        }
    }
}
