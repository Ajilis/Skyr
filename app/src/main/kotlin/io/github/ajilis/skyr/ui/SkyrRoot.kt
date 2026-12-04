package io.github.ajilis.skyr.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.ajilis.skyr.ImportStatus
import io.github.ajilis.skyr.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Two screens, so no navigation library: the list, or one meeting.
 * [newRecording]: the Quick Settings tile asked for a new note that starts recording at once.
 */
@Composable
fun SkyrRoot(newRecording: Boolean = false, onNewRecordingHandled: () -> Unit = {}) {
    val graph = LocalContext.current.graph
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    /** the meeting that should start recording as soon as it opens */
    var autoRecordId by rememberSaveable { mutableStateOf<String?>(null) }
    /** the settings are shown over the list or the meeting they were opened from */
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val imports by graph.imports.collectAsStateWithLifecycle()

    LaunchedEffect(newRecording) {
        if (!newRecording) return@LaunchedEffect
        val meeting = withContext(Dispatchers.IO) { graph.store.create() }
        autoRecordId = meeting.id
        openId = meeting.id
        settingsOpen = false
        onNewRecordingHandled()
    }
    // a file shared from another app is imported from the list, where its progress shows
    LaunchedEffect(imports is ImportStatus.Running) {
        if (imports is ImportStatus.Running) { openId = null; settingsOpen = false }
    }

    val id = openId
    if (settingsOpen) {
        BackHandler { settingsOpen = false }
        SettingsScreen(viewModel { SettingsViewModel(graph) }, onBack = { settingsOpen = false })
    } else if (id == null) {
        MeetingsScreen(viewModel { MeetingsViewModel(graph) }, onOpen = { openId = it }, onSettings = { settingsOpen = true })
    } else {
        BackHandler { openId = null }
        MeetingScreen(
            viewModel(key = id) { MeetingViewModel(graph, id) },
            onBack = { openId = null },
            autoRecord = autoRecordId == id,
            onAutoRecordHandled = { autoRecordId = null },
            onSettings = { settingsOpen = true },
        )
    }
}
