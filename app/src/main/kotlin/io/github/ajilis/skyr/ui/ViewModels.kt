package io.github.ajilis.skyr.ui

import android.net.Uri
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ajilis.skyr.AppGraph
import io.github.ajilis.skyr.core.export.ExportLabels
import io.github.ajilis.skyr.core.export.MarkdownExport
import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.model.Notes
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.model.TitleSource
import io.github.ajilis.skyr.recording.RecordingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MeetingsViewModel(private val graph: AppGraph) : ViewModel() {
    /** read again from the files whenever the store says something changed */
    val meetings: StateFlow<List<Meeting>> = graph.store.version
        .map { graph.store.list() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val usingFakeEngines = graph.usingFakeEngines
    val imports = graph.imports

    fun importAudio(uri: Uri) = graph.importAudio(uri)
    fun dismissImportError() = graph.dismissImportError()

    fun newMeeting(onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val meeting = withContext(Dispatchers.IO) { graph.store.create() }
            onCreated(meeting.id)
        }
    }
}

data class MeetingUi(
    val meeting: Meeting? = null,
    val notes: Notes = Notes(),
    val transcript: List<Segment> = emptyList(),
    val hasAudio: Boolean = false,
)

@OptIn(FlowPreview::class)
class MeetingViewModel(private val graph: AppGraph, val id: String) : ViewModel() {
    val state: StateFlow<MeetingUi> = graph.store.version
        .map {
            MeetingUi(
                meeting = graph.store.get(id),
                notes = graph.store.notes(id),
                transcript = graph.store.transcript(id),
                hasAudio = graph.store.audioFile(id).exists(),
            )
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MeetingUi())

    val recorder = graph.recorder.status

    /** what is being typed in "My notes", saved half a second after the last key */
    private val typing = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            typing.filterNotNull().debounce(500).collect { text -> withContext(Dispatchers.IO) { graph.store.setMyNotes(id, text) } }
        }
    }

    fun typed(text: String) { typing.value = text }

    /** "Keep recording" after the long-silence question */
    fun keepRecording(context: Context) = RecordingService.keepGoing(context)

    fun rename(title: String) {
        viewModelScope.launch(Dispatchers.IO) {
            graph.store.update(id) { it.copy(title = title.trim(), titleSource = if (title.isBlank()) TitleSource.GENERIC else TitleSource.USER) }
        }
    }

    /** transcribes again if needed, then writes the notes again */
    fun process() = graph.process(id)

    fun markdown(date: String, labels: ExportLabels): String {
        val ui = state.value
        val meeting = ui.meeting ?: return ""
        return MarkdownExport.render(meeting, ui.notes, ui.transcript, date, labels)
    }

    override fun onCleared() {
        // what was typed in the last half second
        typing.value?.let { graph.store.setMyNotes(id, it) }
    }
}
