package dev.shallowdusty.oplusotastudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.shallowdusty.oplusotastudio.ui.HomeScreen
import dev.shallowdusty.oplusotastudio.ui.theme.OtaStudioTheme

class MainActivity : ComponentActivity() {
    private val container by lazy { OtaAppContainer(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appearance = getPreferences(MODE_PRIVATE)
        setContent {
            var dynamicColors by remember { mutableStateOf(appearance.getBoolean("dynamic_colors", false)) }
            OtaStudioTheme(dynamicColor = dynamicColors) {
                HomeScreen(viewModel(factory = container.homeFactory), container.saver::enqueueDownload, dynamicColors) { enabled ->
                    dynamicColors = enabled
                    appearance.edit { putBoolean("dynamic_colors", enabled) }
                }
            }
        }
    }
}
