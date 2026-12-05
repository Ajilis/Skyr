package io.github.ajilis.skyr

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.IntentCompat
import io.github.ajilis.skyr.ui.SkyrRoot
import io.github.ajilis.skyr.ui.theme.SkyrTheme

class MainActivity : ComponentActivity() {
    /** "new note and record" from the Quick Settings tile, waiting for the screens to act on it */
    private val newRecording = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // only a fresh start: after a rotation the intent was already handled
        if (savedInstanceState == null) handle(intent)
        setContent {
            val brand by graph.settings.brandColors.collectAsStateWithLifecycle()
            SkyrTheme(brand = brand) {
                SkyrRoot(
                    newRecording = newRecording.value,
                    onNewRecordingHandled = { newRecording.value = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            ACTION_NEW_RECORDING -> newRecording.value = true
            // an audio file shared from another app (a voice recorder, a messaging app)
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { graph.importAudio(it) }
        }
    }

    companion object {
        const val ACTION_NEW_RECORDING = "io.github.ajilis.skyr.action.NEW_RECORDING"
    }
}
