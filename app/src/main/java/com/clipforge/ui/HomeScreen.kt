package com.clipforge.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.clipforge.data.EditorViewModel

@Composable
fun HomeScreen(vm: EditorViewModel, onOpenEditor: () -> Unit) {
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris ->
        if (uris.isNotEmpty()) {
            vm.reset()
            vm.addUris(uris) { onOpenEditor() }
        }
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("ClipForge", style = MaterialTheme.typography.displaySmall)
        Text("Free video editor. Max export. No watermark.", Modifier.padding(top = 8.dp, bottom = 32.dp))
        Button(onClick = {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }) { Text("New video") }
        if (vm.clips.isNotEmpty()) {
            Button(onClick = onOpenEditor, Modifier.padding(top = 12.dp)) { Text("Continue editing") }
        }
    }
}
