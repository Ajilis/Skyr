package io.github.ajilis.skyr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.ajilis.skyr.ui.SkyrRoot
import io.github.ajilis.skyr.ui.theme.SkyrTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SkyrTheme {
                SkyrRoot()
            }
        }
    }
}
