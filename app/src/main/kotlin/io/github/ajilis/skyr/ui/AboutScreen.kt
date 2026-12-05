package io.github.ajilis.skyr.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.ui.theme.readingWidth
import io.github.ajilis.skyr.core.catalog.ModelEntry

/** the free software Skyr is made with: name, license, where it comes from */
private val LIBRARIES = listOf(
    Triple("whisper.cpp", "MIT", "https://github.com/ggml-org/whisper.cpp"),
    Triple("llama.cpp", "MIT", "https://github.com/ggml-org/llama.cpp"),
    Triple("sherpa-onnx", "Apache 2.0", "https://github.com/k2-fsa/sherpa-onnx"),
    Triple("ONNX Runtime", "MIT", "https://github.com/microsoft/onnxruntime"),
    Triple("Kotlin, kotlinx.coroutines, kotlinx.serialization", "Apache 2.0", "https://github.com/Kotlin"),
    Triple("Jetpack Compose, AndroidX", "Apache 2.0", "https://developer.android.com/jetpack"),
)

private const val SOURCE = "https://github.com/Ajilis/Skyr"
private const val YOGURT = "https://github.com/FrigadeHQ/yogurt"

/** Who made Skyr, what it promises, and the free software and models it is made with, with their licenses. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(models: List<ModelEntry>, onBack: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    fun open(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            // no browser on the phone: the address stays on screen, it can be copied
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SkyrIcons.Back, contentDescription = stringResource(R.string.back)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).readingWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // on white, as on the page: the dark logo stays visible in the dark theme
                Box(Modifier.background(Color.White, RoundedCornerShape(8.dp)).padding(8.dp)) {
                    Image(painterResource(R.drawable.pdf_logo_default), contentDescription = null, modifier = Modifier.height(56.dp))
                }
                Column {
                    Text(stringResource(R.string.about_name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.about_version, version), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.about_promise_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.about_promise), style = MaterialTheme.typography.bodyMedium)
                }
            }

            Section(stringResource(R.string.about_source_title), stringResource(R.string.about_source))
            TextButton(onClick = { open(SOURCE) }) { Text(SOURCE) }

            Section(stringResource(R.string.about_yogurt_title), stringResource(R.string.about_yogurt))
            TextButton(onClick = { open(YOGURT) }) { Text(YOGURT) }

            Text(stringResource(R.string.about_libraries_title), style = MaterialTheme.typography.titleMedium)
            LIBRARIES.forEach { (name, license, url) ->
                Column {
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    Text(license, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { open(url) }, modifier = Modifier.padding(0.dp)) { Text(url, style = MaterialTheme.typography.bodySmall) }
                }
            }

            Section(stringResource(R.string.about_models_title), stringResource(R.string.about_models_help))
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    models.forEach { m ->
                        Column {
                            Text(m.name, style = MaterialTheme.typography.titleSmall)
                            Text(m.license, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            m.attribution?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }

            Text(stringResource(R.string.about_logo), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Section(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium)
    }
}
