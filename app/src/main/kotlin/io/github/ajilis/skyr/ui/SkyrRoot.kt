package io.github.ajilis.skyr.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.ajilis.skyr.ImportStatus
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** the tabs of a meeting */
enum class MeetingTab { DOCUMENTS, TRANSCRIPT, ASK, MINE }

/** where a meeting opens: a tab, a document, a moment of the transcript (from a search, or a source Ask cited) */
data class OpenAt(val tab: MeetingTab, val atMs: Long? = null, val template: String? = null)

/** the app's three places, in the bottom bar */
enum class Place(val label: Int, val icon: ImageVector) {
    MEETINGS(R.string.nav_meetings, SkyrIcons.Meetings),
    ASK(R.string.nav_ask, SkyrIcons.Ask),
    SETTINGS(R.string.settings, SkyrIcons.Settings),
}

/**
 * A few screens, so no navigation library: three places in a bottom bar (the meetings, Ask, the settings), a meeting
 * opened over them, and the settings opened over a meeting (to download a model) with a way back. Back goes to the
 * meetings from the other two places, as Android apps do.
 * [newRecording]: the Quick Settings tile asked for a new note that starts recording at once.
 */
@Composable
fun SkyrRoot(newRecording: Boolean = false, onNewRecordingHandled: () -> Unit = {}) {
    val graph = LocalContext.current.graph
    var place by rememberSaveable { mutableStateOf(Place.MEETINGS) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    /** where the meeting opened just now should show, once */
    var openAt by remember { mutableStateOf<OpenAt?>(null) }
    /** the meeting that should start recording as soon as it opens */
    var autoRecordId by rememberSaveable { mutableStateOf<String?>(null) }
    /** the settings opened from a meeting, over it */
    var settingsOver by rememberSaveable { mutableStateOf(false) }
    val imports by graph.imports.collectAsStateWithLifecycle()

    LaunchedEffect(newRecording) {
        if (!newRecording) return@LaunchedEffect
        val meeting = withContext(Dispatchers.IO) { graph.store.create() }
        autoRecordId = meeting.id
        openId = meeting.id
        settingsOver = false
        onNewRecordingHandled()
    }
    // a file shared from another app is imported from the list, where its progress shows
    LaunchedEffect(imports is ImportStatus.Running) {
        if (imports is ImportStatus.Running) { openId = null; settingsOver = false; place = Place.MEETINGS }
    }
    fun open(id: String, at: OpenAt? = null) { openAt = at; openId = id }

    val bottomBar: @Composable () -> Unit = {
        NavigationBar {
            Place.entries.forEach { p ->
                NavigationBarItem(
                    selected = place == p,
                    onClick = { place = p },
                    icon = { Icon(p.icon, contentDescription = null) },
                    label = { Text(stringResource(p.label)) },
                )
            }
        }
    }

    val id = openId
    when {
        settingsOver -> {
            BackHandler { settingsOver = false }
            // opened from a meeting that lacks a model: straight to the models
            SettingsScreen(viewModel { SettingsViewModel(graph) }, onBack = { settingsOver = false }, start = SettingsPage.MODELS)
        }
        id != null -> {
            BackHandler { openId = null }
            // deleted from its own screen: back to the list, where "Undo" shows
            val meetings = viewModel { MeetingsViewModel(graph) }
            MeetingScreen(
                viewModel(key = id) { MeetingViewModel(graph, id) },
                onBack = { openId = null },
                onDelete = { meeting -> meetings.delete(meeting); openId = null; place = Place.MEETINGS },
                autoRecord = autoRecordId == id,
                onAutoRecordHandled = { autoRecordId = null },
                onSettings = { settingsOver = true },
                openAt = openAt,
                onOpenAtHandled = { openAt = null },
            )
        }
        else -> {
            if (place != Place.MEETINGS) BackHandler { place = Place.MEETINGS }
            when (place) {
                Place.MEETINGS -> MeetingsScreen(
                    viewModel { MeetingsViewModel(graph) },
                    onOpen = { meetingId, at -> open(meetingId, at) },
                    onSettings = { place = Place.SETTINGS },
                    onAsk = { place = Place.ASK },
                    bottomBar = bottomBar,
                )
                Place.ASK -> AskScreen(
                    viewModel(key = "ask") { AskViewModel(graph, null) },
                    onOpenSource = { s -> open(s.meetingId, if (s.atMs != null) OpenAt(MeetingTab.TRANSCRIPT, s.atMs) else OpenAt(MeetingTab.DOCUMENTS)) },
                    onSettings = { place = Place.SETTINGS },
                    bottomBar = bottomBar,
                )
                Place.SETTINGS -> SettingsScreen(viewModel { SettingsViewModel(graph) }, onBack = null, bottomBar = bottomBar)
            }
        }
    }
}
