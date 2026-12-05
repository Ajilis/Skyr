package io.github.ajilis.skyr.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.ajilis.skyr.ImportStatus
import io.github.ajilis.skyr.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** the tabs of a meeting */
enum class MeetingTab { DOCUMENTS, TRANSCRIPT, ASK, MINE }

/** where a meeting opens: a tab, a document, a moment of the transcript (from a search, or a source Ask cited) */
data class OpenAt(val tab: MeetingTab, val atMs: Long? = null, val template: String? = null)

/**
 * A few screens, so no navigation library: the list, Ask, one meeting, the settings. A meeting opened from Ask goes
 * back to Ask.
 * [newRecording]: the Quick Settings tile asked for a new note that starts recording at once.
 */
@Composable
fun SkyrRoot(newRecording: Boolean = false, onNewRecordingHandled: () -> Unit = {}) {
    val graph = LocalContext.current.graph
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    /** where the meeting opened just now should show, once */
    var openAt by remember { mutableStateOf<OpenAt?>(null) }
    /** the meeting that should start recording as soon as it opens */
    var autoRecordId by rememberSaveable { mutableStateOf<String?>(null) }
    /** the settings are shown over whatever they were opened from */
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var askOpen by rememberSaveable { mutableStateOf(false) }
    val imports by graph.imports.collectAsStateWithLifecycle()

    LaunchedEffect(newRecording) {
        if (!newRecording) return@LaunchedEffect
        val meeting = withContext(Dispatchers.IO) { graph.store.create() }
        autoRecordId = meeting.id
        openId = meeting.id
        settingsOpen = false
        askOpen = false
        onNewRecordingHandled()
    }
    // a file shared from another app is imported from the list, where its progress shows
    LaunchedEffect(imports is ImportStatus.Running) {
        if (imports is ImportStatus.Running) { openId = null; settingsOpen = false; askOpen = false }
    }
    fun open(id: String, at: OpenAt? = null) { openAt = at; openId = id }

    val id = openId
    when {
        settingsOpen -> {
            BackHandler { settingsOpen = false }
            SettingsScreen(viewModel { SettingsViewModel(graph) }, onBack = { settingsOpen = false })
        }
        id != null -> {
            BackHandler { openId = null }
            MeetingScreen(
                viewModel(key = id) { MeetingViewModel(graph, id) },
                onBack = { openId = null },
                autoRecord = autoRecordId == id,
                onAutoRecordHandled = { autoRecordId = null },
                onSettings = { settingsOpen = true },
                openAt = openAt,
                onOpenAtHandled = { openAt = null },
            )
        }
        askOpen -> {
            BackHandler { askOpen = false }
            AskScreen(
                viewModel(key = "ask") { AskViewModel(graph, null) },
                onBack = { askOpen = false },
                onOpenSource = { s -> open(s.meetingId, if (s.atMs != null) OpenAt(MeetingTab.TRANSCRIPT, s.atMs) else OpenAt(MeetingTab.DOCUMENTS)) },
                onSettings = { settingsOpen = true },
            )
        }
        else -> MeetingsScreen(
            viewModel { MeetingsViewModel(graph) },
            onOpen = { meetingId, at -> open(meetingId, at) },
            onSettings = { settingsOpen = true },
            onAsk = { askOpen = true },
        )
    }
}
