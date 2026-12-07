package com.clipforge

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clipforge.data.EditorViewModel
import com.clipforge.ui.ClipForgeTheme
import com.clipforge.ui.EditorScreen
import com.clipforge.ui.HomeScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ClipForgeTheme { App() } }
    }
}

enum class Screen { HOME, EDITOR }

@Composable
fun App() {
    val vm: EditorViewModel = viewModel()
    var screen by remember { mutableStateOf(Screen.HOME) }
    Surface(Modifier.fillMaxSize().systemBarsPadding()) {
        when (screen) {
            Screen.HOME -> HomeScreen(vm) { screen = Screen.EDITOR }
            Screen.EDITOR -> {
                BackHandler { screen = Screen.HOME }
                EditorScreen(vm) { screen = Screen.HOME }
            }
        }
    }
}
