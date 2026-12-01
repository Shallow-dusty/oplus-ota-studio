package dev.shallowdusty.oplusotastudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import dev.shallowdusty.oplusotastudio.ui.theme.OtaStudioTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OtaStudioTheme {
                Scaffold { padding -> Text("OPlus OTA Studio", Modifier.padding(padding)) }
            }
        }
    }
}
