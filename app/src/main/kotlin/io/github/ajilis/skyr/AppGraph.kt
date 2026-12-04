package io.github.ajilis.skyr

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import io.github.ajilis.skyr.core.catalog.Catalog
import io.github.ajilis.skyr.core.catalog.ModelDownloader
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.catalog.ModelPicker
import io.github.ajilis.skyr.core.engine.FakeEngines
import io.github.ajilis.skyr.core.engine.MissingModelException
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.engine.Transcriber
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.processing.MeetingProcessor
import io.github.ajilis.skyr.core.store.MeetingStore
import io.github.ajilis.skyr.importing.AudioImporter
import io.github.ajilis.skyr.processing.ProcessingService
import io.github.ajilis.skyr.recording.RecorderState
import io.github.ajilis.skyr.speech.LocalTranscriber
import io.github.ajilis.skyr.speech.NativeSpeech
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** Where an audio file import stands, for the meetings screen. */
sealed interface ImportStatus {
    data object Idle : ImportStatus
    data class Running(val progress: Float) : ImportStatus
    data class Failed(val reason: String) : ImportStatus
}

/** Where a model download stands. */
sealed interface DownloadStatus {
    data class Running(val done: Long, val total: Long?) : DownloadStatus
    data class Failed(val reason: String) : DownloadStatus
}

/** Why a download didn't start: the person decides what to do about it. */
enum class DownloadRefusal { OFFLINE, METERED, NO_SPACE }

/**
 * Every long-lived object, built once by hand. Small on purpose: no dependency-injection framework to learn.
 */
class AppGraph(context: Context) {
    private val app = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** meetings live in the app's private storage, excluded from cloud backup (see the manifest) */
    val store = MeetingStore(File(app.filesDir, "meetings"))
    val catalog: Catalog = Catalog.bundled()
    val models = ModelDownloader(File(app.filesDir, "models"))
    val settings = Settings(app, catalog)

    /** whisper.cpp on the phone (milestone M2); the meeting's own language, or else the one in Settings */
    val transcriber: Transcriber = LocalTranscriber(catalog, models, defaultLanguage = { settings.language.value })
    // The notes are still a stand-in until llama.cpp arrives in milestone M3.
    val llm: Llm = FakeEngines.FakeLlm()
    /** true while the notes engine is the stand-in, so the screens can say so */
    val notesAreStandIn = llm is FakeEngines.FakeLlm
    /** false on a phone (or emulator) the speech library wasn't built for */
    val speechAvailable: Boolean get() = NativeSpeech.available

    val processor = MeetingProcessor(store, transcriber, llm)
    val recorder = RecorderState()
    private val importer = AudioImporter(app, store)

    private val processing = mutableMapOf<String, Job>()
    private val _work = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** meetings being processed, with how far their transcription is (0..1; 1 while the notes are written) */
    val work: StateFlow<Map<String, Float>> = _work.asStateFlow()

    private val _imports = MutableStateFlow<ImportStatus>(ImportStatus.Idle)
    val imports: StateFlow<ImportStatus> = _imports.asStateFlow()

    private val _downloads = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
    /** downloads in progress or failed, by model id; a finished one leaves the map for [installed] */
    val downloads: StateFlow<Map<String, DownloadStatus>> = _downloads.asStateFlow()

    private val _installed = MutableStateFlow(catalog.models.filter(models::isReady).map { it.id }.toSet())
    /** ids of the models on the phone, checked against their SHA-256 when they were downloaded */
    val installed: StateFlow<Set<String>> = _installed.asStateFlow()

    /** the speech model meetings in this language need */
    fun speechModel(language: String? = settings.language.value): ModelEntry = ModelPicker.speechModel(catalog, language)

    /**
     * Transcribes a meeting and writes its notes, once at a time per meeting. A foreground service keeps the app alive
     * meanwhile, so leaving the app doesn't stop a long transcription.
     */
    fun process(id: String) {
        synchronized(processing) {
            if (processing[id]?.isActive == true) return
            _work.update { it + (id to 0f) }
            processing[id] = scope.launch {
                try {
                    processor.process(id, onProgress = { p -> _work.update { it + (id to p) } })
                } finally {
                    _work.update { it - id }
                }
            }
        }
        ProcessingService.keepAlive(app)
    }

    /** Throws the transcript away and transcribes the audio again (another model, another language), then the notes. */
    fun retranscribe(id: String) {
        if (synchronized(processing) { processing[id]?.isActive == true }) return
        scope.launch(Dispatchers.IO) {
            store.setState(id, MeetingState.STOPPED)
            process(id)
        }
    }

    /** Imports an audio file as a new meeting, then transcribes it and writes its notes. One import at a time. */
    fun importAudio(uri: Uri) {
        if (_imports.value is ImportStatus.Running) return
        _imports.value = ImportStatus.Running(0f)
        scope.launch {
            try {
                val meeting = importer.import(uri) { _imports.value = ImportStatus.Running(it) }
                _imports.value = ImportStatus.Idle
                process(meeting.id)
            } catch (e: CancellationException) {
                _imports.value = ImportStatus.Idle
                throw e
            } catch (e: Exception) {
                _imports.value = ImportStatus.Failed(e.message ?: e.toString())
            }
        }
    }

    fun dismissImportError() {
        if (_imports.value is ImportStatus.Failed) _imports.value = ImportStatus.Idle
    }

    /**
     * Downloads a model the person asked for, unless the network or the storage says no (returned, nothing started).
     * The download resumes where it stopped if the app is closed meanwhile.
     */
    fun download(model: ModelEntry): DownloadRefusal? {
        if (_downloads.value[model.id] is DownloadStatus.Running || models.isReady(model)) return null
        val network = app.getSystemService(ConnectivityManager::class.java)
        if (network.activeNetwork == null) return DownloadRefusal.OFFLINE
        if (settings.wifiOnly.value && network.isActiveNetworkMetered) return DownloadRefusal.METERED
        val needed = (model.bytes ?: (model.sizeGB * 1e9).toLong()) + SPACE_MARGIN
        if (app.filesDir.usableSpace < needed) return DownloadRefusal.NO_SPACE
        _downloads.update { it + (model.id to DownloadStatus.Running(0, model.bytes)) }
        scope.launch {
            try {
                var shown = -1L
                models.download(model) { done, total ->
                    // a few hundred updates for the whole file, not one per 64 KB read
                    val step = done / PROGRESS_STEP
                    if (step != shown) {
                        shown = step
                        _downloads.update { it + (model.id to DownloadStatus.Running(done, total)) }
                    }
                }
                _installed.update { it + model.id }
                _downloads.update { it - model.id }
                // the meetings that were waiting for this model
                store.list()
                    .filter { it.state == MeetingState.FAILED && it.error == MissingModelException.MISSING_MODEL + model.id }
                    .forEach { process(it.id) }
            } catch (e: CancellationException) {
                _downloads.update { it - model.id }
                throw e
            } catch (e: Exception) {
                _downloads.update { it + (model.id to DownloadStatus.Failed(e.message ?: e.toString())) }
            }
        }
        return null
    }

    fun deleteModel(model: ModelEntry) {
        if (_downloads.value[model.id] is DownloadStatus.Running) return
        models.remove(model)
        _installed.update { it - model.id }
        _downloads.update { it - model.id }
    }

    /** after the app was killed: repairs a recording left open and resumes work cut short */
    fun recoverInterrupted() {
        scope.launch(Dispatchers.IO) { processor.recoverInterrupted().forEach(::process) }
    }

    private companion object {
        /** room left on the phone after a download */
        const val SPACE_MARGIN = 500L * 1024 * 1024
        const val PROGRESS_STEP = 2L * 1024 * 1024
    }
}
