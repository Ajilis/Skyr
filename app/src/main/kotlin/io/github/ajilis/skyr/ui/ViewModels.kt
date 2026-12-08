package io.github.ajilis.skyr.ui

import android.net.Uri
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ajilis.skyr.AppGraph
import io.github.ajilis.skyr.core.details.Tags
import io.github.ajilis.skyr.DetailsEdit
import io.github.ajilis.skyr.LiveDocument
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.core.documents.Templates
import io.github.ajilis.skyr.core.export.ExportSection
import io.github.ajilis.skyr.core.model.MeetingKind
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
import io.github.ajilis.skyr.LiveAsk
import io.github.ajilis.skyr.calendar.CalendarEvent
import io.github.ajilis.skyr.core.ask.Conversation
import io.github.ajilis.skyr.core.ask.SearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class MeetingsViewModel(private val graph: AppGraph) : ViewModel() {
    /** read again from the files whenever the store says something changed */
    val meetings: StateFlow<List<Meeting>> = graph.store.version
        .map { graph.store.list() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** what is typed in the search box, kept while a meeting is opened from the results */
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query
    fun search(text: String) { _query.value = text }

    /** the meetings the search box finds, a moment after the last key; null with nothing typed */
    val results: StateFlow<List<SearchHit>?> = combine(_query, graph.store.version) { q, _ -> q }
        .debounce { if (it.isBlank()) 0L else 250L }
        .mapLatest { q -> if (q.isBlank()) null else graph.searchMeetings(q) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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

    /** the meetings being transcribed or written: they can't be deleted meanwhile */
    val working: StateFlow<Set<String>> = graph.work.map { it.keys }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _deleted = MutableStateFlow<Meeting?>(null)
    /** the meeting just put in the trash, while its "Undo" shows */
    val deleted: StateFlow<Meeting?> = _deleted

    /** Puts [meeting] in the trash; the one deleted before is then deleted for good (one "Undo" at a time). */
    fun delete(meeting: Meeting) {
        commitDelete()
        _deleted.value = meeting
        graph.trashMeeting(meeting.id, onRefused = { _deleted.compareAndSet(meeting, null) })
    }

    /** "Undo": the meeting comes back to the list */
    fun undoDelete() {
        val meeting = _deleted.value ?: return
        _deleted.value = null
        graph.restoreMeeting(meeting.id)
    }

    /** "Undo" is over (it timed out, or the person left the list): the meeting is deleted for good */
    fun commitDelete() {
        val meeting = _deleted.value ?: return
        _deleted.value = null
        graph.purgeTrashed(meeting.id)
    }

    override fun onCleared() = commitDelete()
}

data class MeetingUi(
    val meeting: Meeting? = null,
    val notes: Notes = Notes(),
    val transcript: List<Segment> = emptyList(),
    val hasAudio: Boolean = false,
    /** the documents' texts, by template; the notes are in [notes] */
    val documents: Map<String, String> = emptyMap(),
)

@OptIn(FlowPreview::class)
class MeetingViewModel(private val graph: AppGraph, val id: String) : ViewModel() {
    val state: StateFlow<MeetingUi> = graph.store.version
        .map {
            val meeting = graph.store.get(id)
            MeetingUi(
                meeting = meeting,
                notes = graph.store.notes(id),
                transcript = graph.store.transcript(id),
                hasAudio = graph.store.audioFile(id).exists(),
                documents = meeting?.documents.orEmpty().associate { it.template to graph.store.document(id, it.template).orEmpty() },
            )
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MeetingUi())

    val recorder = graph.recorder.status

    /** what is being typed in "My notes", saved half a second after the last key */
    private val typing = MutableStateFlow<String?>(null)

    /** the participants as they are typed, saved half a second after the last key */
    private val typingAttendees = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            typing.filterNotNull().debounce(500).collect { text -> withContext(Dispatchers.IO) { graph.store.setMyNotes(id, text) } }
        }
        viewModelScope.launch {
            typingAttendees.filterNotNull().debounce(500).collect { names -> graph.setAttendees(id, names) }
        }
    }

    fun typedAttendees(names: String) { typingAttendees.value = names }

    fun typed(text: String) { typing.value = text }

    /** "Keep recording" after the long-silence question */
    fun keepRecording(context: Context) = RecordingService.keepGoing(context)

    fun rename(title: String) {
        viewModelScope.launch(Dispatchers.IO) {
            graph.store.update(id) { it.copy(title = title.trim(), titleSource = if (title.isBlank()) TitleSource.GENERIC else TitleSource.USER) }
        }
    }

    /** transcribes again if needed, then writes the automatic documents */
    fun process() = graph.process(id)

    /** every template, built-in and the person's own */
    val templates = graph.templates
    /** the whole library: a meeting's title can suggest one the person hasn't turned on */
    val templateLibrary = graph.templateLibrary

    /** the tags to offer in the details: the suggested ones, then those on the meetings */
    val vocabulary: StateFlow<List<String>> = graph.store.version.map { graph.detailsVocabulary() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Tags.SUGGESTED)
    fun setDetails(details: DetailsEdit) = graph.setDetails(id, details)

    /** whether its details are being looked for, and looking for them (what the person typed is saved first) */
    val discovering: StateFlow<Boolean> = graph.discovering.map { id in it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    fun discover(typed: DetailsEdit) = graph.discoverDetails(id, typed)
    /** the line at the top of a shared PDF, kept from one share to the next */
    val pdfHeader = graph.settings.pdfHeader
    fun setPdfHeader(text: String) = graph.settings.setPdfHeader(text)
    /** the logo picked in Settings, for the PDF; read on a background thread */
    fun pdfLogo() = graph.loadPdfLogo()

    fun write(templateIds: List<String>, instruction: String?) = graph.writeDocuments(id, templateIds, instruction)
    fun saveDocument(template: String, text: String) = graph.saveDocument(id, template, text)
    fun deleteDocument(template: String) = graph.deleteDocument(id, template)
    fun setKind(kind: MeetingKind?) = graph.setKind(id, kind)
    fun setAttendees(names: String) = graph.setAttendees(id, names)
    fun setTimes(start: Long, end: Long) = graph.setTimes(id, start, end)

    /** throws the transcript away and transcribes the audio again */
    fun retranscribe() = graph.retranscribe(id)

    /** the voice model is on the phone and runs on it: voices can be told apart */
    val canSeparateVoices: StateFlow<Boolean> = graph.installed
        .map { ids -> graph.voicesAvailable && graph.voicesModel?.id in ids }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    fun separateVoices() = graph.separateVoices(id)

    /** the calendar event this meeting was held in, to offer its title and people */
    suspend fun event(meeting: Meeting) = graph.eventFor(meeting)
    fun linkEvent(event: CalendarEvent?) = graph.linkEvent(id, event)
    fun renameSpeaker(from: String, to: String) = graph.renameSpeaker(id, from, to)

    /** the document being written, as the model writes it */
    val live: StateFlow<LiveDocument?> = graph.live.map { it[id] }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** "Qwen3 1.7B" for "qwen3-1.7b", for the missing-model message */
    /** how far this meeting's transcription is, 0..1, while it runs */
    val progress: StateFlow<Float?> = graph.work.map { it[id] }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** how far its documents are written, 0..1, while they are */
    val writing: StateFlow<Float?> = graph.writing.map { it[id] }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** a recording being read to be added to this meeting: how far (0..1) */
    val adding: StateFlow<Float?> = graph.adding.map { it[id] }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val addError: StateFlow<String?> = graph.addErrors.map { it[id] }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    suspend fun peekAudio(uri: android.net.Uri) = graph.peekAudio(uri)
    fun addRecording(uri: android.net.Uri, first: Boolean) = graph.addRecording(id, uri, first)
    fun dismissAddError() = graph.dismissAddError(id)

    /** the parts the person chose to share, each under its heading; the transcript, if chosen, last */
    fun sections(chosen: Set<String>, names: Map<String, String>, labels: ExportLabels): List<ExportSection> {
        val ui = state.value
        return buildList {
            if (Templates.NOTES in chosen) ui.notes.enhanced?.let { add(ExportSection(names[Templates.NOTES] ?: labels.notes, it)) }
            ui.meeting?.documents.orEmpty().filter { it.template in chosen }.forEach { d ->
                add(ExportSection(names[d.template] ?: d.name, ui.documents[d.template].orEmpty()))
            }
            if (MY_NOTES in chosen && ui.notes.mine.isNotBlank()) add(ExportSection(labels.myNotes, ui.notes.mine))
            if (TRANSCRIPT in chosen && ui.transcript.isNotEmpty()) add(ExportSection(labels.transcript, MarkdownExport.transcriptMarkdown(ui.transcript, labels)))
        }.filter { it.markdown.isNotBlank() }
    }

    companion object {
        /** share choices that aren't documents */
        const val MY_NOTES = "#mine"
        const val TRANSCRIPT = "#transcript"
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

    /** every template, and those written by themselves after each transcription */
    val templates = graph.templates
    val autoTemplates = graph.settings.autoTemplates
    fun setAuto(template: String, auto: Boolean) = graph.settings.setAuto(template, auto)

    /** whether Skyr looks for a meeting's tags, client, project and place after its notes */
    val detailsOn = graph.settings.detailsOn
    fun setDetailsOn(on: Boolean) = graph.settings.setDetailsOn(on)

    /** the library, and the templates of it the person always wants offered */
    val templateLibrary = graph.templateLibrary
    val libraryOn = graph.settings.libraryOn
    fun setLibraryOn(template: String, on: Boolean) {
        graph.settings.setLibraryOn(template, on)
        // turned off, it no longer writes itself either
        if (!on) graph.settings.setAuto(template, false)
    }

    /** templates from a file (JSON, or a ZIP of them): how many were added */
    suspend fun importTemplates(uri: Uri): Int = graph.importTemplates(uri)

    fun saveTemplate(template: Template) {
        viewModelScope.launch(Dispatchers.IO) { graph.templateStore.save(template) }
    }

    /** the logo at the top right of shared PDFs */
    val logoVersion = graph.logoVersion
    fun loadLogo() = graph.loadPdfLogo()
    fun logoChoice() = graph.logoChoice()
    fun defaultLogo() = graph.defaultPdfLogo()
    suspend fun setLogo(uri: Uri) = graph.setPdfLogo(uri)
    fun removeLogo() = graph.removePdfLogo()

    fun deleteTemplate(id: String) {
        graph.settings.setAuto(id, false)
        viewModelScope.launch(Dispatchers.IO) { graph.templateStore.delete(id) }
    }

    /** EmbeddingGemma, for search by meaning, and how far it has read the meetings */
    val embeddingModel = graph.embeddingModel
    val indexing = graph.indexing

    /** a backup of the meetings, templates and chats, and its restore */
    val backupStatus = graph.backupStatus
    suspend fun backupSize(withAudio: Boolean) = graph.backupSize(withAudio)
    fun exportBackup(uri: Uri, withAudio: Boolean) = graph.exportBackup(uri, withAudio)
    fun restoreBackup(uri: Uri) = graph.restoreBackup(uri)
    fun dismissBackupStatus() = graph.dismissBackupStatus()

    /** when the last backup was saved, for its line in Settings */
    val lastBackup = graph.settings.lastBackup

    /** the room the models on this phone take, in GB */
    fun installedGB(installed: Set<String>): Double =
        graph.catalog.models.filter { it.id in installed }.sumOf { m -> m.bytes?.let { it / 1e9 } ?: m.sizeGB }

    /** the phone's colours, or Skyr by C-Cure's */
    val brandColors = graph.settings.brandColors
    fun setBrandColors(on: Boolean) = graph.settings.setBrandColors(on)

    /** every model Skyr can download, for the About screen's licenses */
    val allModels = graph.catalog.models

    /** the phone's calendar, offered for each meeting */
    val calendarOn = graph.settings.calendarOn
    fun setCalendarOn(on: Boolean) = graph.settings.setCalendarOn(on)
    fun calendarAllowed() = graph.calendar.allowed()

    /** TitaNet, to tell voices apart after each transcription */
    val voicesModel = graph.voicesModel
    val voicesAvailable get() = graph.voicesAvailable
    val voicesOn = graph.settings.voicesOn
    fun setVoicesOn(on: Boolean) = graph.settings.setVoicesOn(on)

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

/**
 * A chat with Ask: about every meeting ([meetingId] null) or about one. Opens on the latest conversation (for a
 * meeting, its own); a question starts one when there is none.
 */
class AskViewModel(private val graph: AppGraph, private val meetingId: String?) : ViewModel() {
    private val conversations = graph.conversations
    private val _id = MutableStateFlow(
        if (meetingId != null) conversations.forMeeting(meetingId)?.id
        else conversations.library().firstOrNull()?.takeIf { System.currentTimeMillis() - it.updatedAt < FRESH_MS }?.id,
    )
    /** the conversation shown; null for a new one, not started yet */
    val conversationId: StateFlow<String?> = _id

    val conversation: StateFlow<Conversation?> = combine(_id, conversations.version) { id, _ -> id?.let(conversations::get) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), _id.value?.let(conversations::get))

    /** the question being answered here, as it goes */
    val live: StateFlow<LiveAsk?> = combine(_id, graph.asking) { id, asking -> id?.let { asking[it] } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val error: StateFlow<String?> = combine(_id, graph.askErrors) { id, errors -> id?.let { errors[it] } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** the past chats across meetings, newest first */
    val history: StateFlow<List<Conversation>> = conversations.version
        .map { conversations.library() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** search by meaning is on: the embedding model is on the phone */
    val semantic: StateFlow<Boolean> = graph.installed
        .map { ids -> graph.embeddingModel?.id in ids && graph.notesAvailable }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** a meeting being transcribed or written: the notes model answers after it */
    val waiting: StateFlow<Boolean> = graph.work.map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val embeddingModel = graph.embeddingModel

    fun ask(question: String) {
        if (question.isBlank()) return
        viewModelScope.launch {
            val id = _id.value ?: withContext(Dispatchers.IO) { conversations.create(meetingId).id }.also { _id.value = it }
            graph.ask(id, question)
        }
    }

    fun stop() { _id.value?.let(graph::stopAsking) }
    fun dismissError() { _id.value?.let(graph::dismissAskError) }

    /** a fresh conversation: the next question starts it */
    fun startOver() { _id.value = null }
    fun open(id: String) { _id.value = id }
    fun delete(id: String) {
        if (_id.value == id) _id.value = null
        viewModelScope.launch(Dispatchers.IO) { conversations.delete(id) }
    }

    private companion object {
        /** the latest chat across meetings opens again if it is this recent; otherwise a new one */
        const val FRESH_MS = 6 * 60 * 60 * 1000L
    }
}
