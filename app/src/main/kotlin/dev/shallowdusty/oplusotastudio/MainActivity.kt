package dev.shallowdusty.oplusotastudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.shallowdusty.oplusotastudio.ui.HomeScreen
import dev.shallowdusty.oplusotastudio.ui.theme.OtaStudioTheme

class MainActivity : ComponentActivity() {
    private val container by lazy { OtaAppContainer(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OtaStudioTheme {
                HomeScreen(viewModel(factory = container.homeFactory), container.saver::enqueueDownload)
            }
        }
    }
}
