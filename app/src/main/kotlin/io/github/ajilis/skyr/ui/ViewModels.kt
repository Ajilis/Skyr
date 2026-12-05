package io.github.ajilis.skyr.ui

import android.net.Uri
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ajilis.skyr.AppGraph
import io.github.ajilis.skyr.DownloadRefusal
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.catalog.ModelPicker
import io.github.ajilis.skyr.core.catalog.Role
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MeetingsViewModel(private val graph: AppGraph) : ViewModel() {
    /** read again from the files whenever the store says something changed */
    val meetings: StateFlow<List<Meeting>> = graph.store.version
        .map { graph.store.list() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val imports = graph.imports
    /** the models meetings need right now that aren't on the phone yet: speech, then notes */
    val missingModels: StateFlow<List<ModelEntry>> =
        combine(graph.settings.language, graph.settings.notesModel, graph.installed) { language, _, installed ->
            listOfNotNull(
                graph.speechModel(language).takeIf { it.id !in installed },
                graph.notesModel().takeIf { graph.notesAvailable && it.id !in installed },
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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

    /** throws the transcript away and transcribes the audio again */
    fun retranscribe() = graph.retranscribe(id)

    /** the notes as the model writes them, until they are saved */
    val liveNotes: StateFlow<String?> = graph.liveNotes.map { it[id] }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** "Qwen3 1.7B" for "qwen3-1.7b", for the missing-model message */
    fun modelName(modelId: String) = graph.catalog.byId(modelId)?.name ?: modelId

    /** how far this meeting's transcription is, 0..1, while it runs */
    val progress: StateFlow<Float?> = graph.work.map { it[id] }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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

class SettingsViewModel(private val graph: AppGraph) : ViewModel() {
    val language = graph.settings.language
    val wifiOnly = graph.settings.wifiOnly
    val downloads = graph.downloads
    val installed = graph.installed
    val speechAvailable = graph.speechAvailable
    val speechBuild = graph.speechBuild
    val speechModels: List<ModelEntry> = ModelPicker.speechModels(graph.catalog)

    val notesAvailable = graph.notesAvailable
    val ramGB = graph.ramGB
    /** the notes models, smallest first */
    val notesModels: List<ModelEntry> = graph.catalog.role(Role.NOTES).sortedBy { it.sizeGB }
    val recommendedNotesModel = graph.recommendedNotesModel
    /** the notes model in use, as the choice in Settings changes */
    val notesModel: StateFlow<ModelEntry> = graph.settings.notesModel
        .map { graph.notesModel() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), graph.notesModel())

    /** more than the phone's memory advises for this model (ModelPicker's tiers) */
    fun tooBig(model: ModelEntry): Boolean = ModelPicker.NOTES_TIERS.firstOrNull { it.second == model.id }?.let { it.first > ramGB } ?: false

    /** picking the recommended model goes back to the automatic choice */
    fun useNotesModel(model: ModelEntry) = graph.settings.setNotesModel(model.id.takeIf { it != recommendedNotesModel.id })

    /** Parakeet's languages, then languages Whisper knows well, by name in the phone's language */
    val languages: List<String> = run {
        val parakeet = speechModels.first().languages
        val here = Locale.getDefault()
        (parakeet + WHISPER_LANGUAGES.filter { it !in parakeet })
            .sortedBy { Locale.forLanguageTag(it).getDisplayLanguage(here).lowercase(here) }
    }

    fun neededModel(language: String?) = graph.speechModel(language)
    fun model(id: String) = graph.catalog.byId(id)
    fun setLanguage(code: String?) = graph.settings.setLanguage(code)
    fun setWifiOnly(only: Boolean) = graph.settings.setWifiOnly(only)
    fun download(model: ModelEntry): DownloadRefusal? = graph.download(model)
    fun delete(model: ModelEntry) = graph.deleteModel(model)

    private companion object {
        /** a choice of the languages Whisper transcribes well that Parakeet doesn't cover */
        val WHISPER_LANGUAGES = listOf("ar", "ca", "zh", "ko", "he", "hi", "id", "ja", "ms", "no", "fa", "th", "tr", "vi")
    }
}
