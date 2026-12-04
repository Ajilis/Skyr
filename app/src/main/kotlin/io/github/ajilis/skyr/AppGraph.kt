package io.github.ajilis.skyr

import android.content.Context
import android.net.Uri
import io.github.ajilis.skyr.core.catalog.Catalog
import io.github.ajilis.skyr.core.catalog.ModelDownloader
import io.github.ajilis.skyr.core.engine.FakeEngines
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.engine.Transcriber
import io.github.ajilis.skyr.core.processing.MeetingProcessor
import io.github.ajilis.skyr.core.store.MeetingStore
import io.github.ajilis.skyr.importing.AudioImporter
import io.github.ajilis.skyr.recording.RecorderState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Where an audio file import stands, for the meetings screen. */
sealed interface ImportStatus {
    data object Idle : ImportStatus
    data class Running(val progress: Float) : ImportStatus
    data class Failed(val reason: String) : ImportStatus
}

/**
 * Every long-lived object, built once by hand. Small on purpose: no dependency-injection framework to learn.
 */
class AppGraph(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** meetings live in the app's private storage, excluded from cloud backup (see the manifest) */
    val store = MeetingStore(File(context.filesDir, "meetings"))
    val catalog: Catalog by lazy { Catalog.bundled() }
    val models = ModelDownloader(File(context.filesDir, "models"))

    // Stand-ins until the on-device engines land: whisper.cpp in milestone M2, llama.cpp in M3.
    val transcriber: Transcriber = FakeEngines.FakeTranscriber()
    val llm: Llm = FakeEngines.FakeLlm()
    /** true while the engines above are the stand-ins, so the screens can say so */
    val usingFakeEngines = transcriber is FakeEngines.FakeTranscriber || llm is FakeEngines.FakeLlm

    val processor = MeetingProcessor(store, transcriber, llm)
    val recorder = RecorderState()
    private val importer = AudioImporter(context.applicationContext, store)

    private val processing = mutableMapOf<String, Job>()
    private val _imports = MutableStateFlow<ImportStatus>(ImportStatus.Idle)
    val imports: StateFlow<ImportStatus> = _imports.asStateFlow()

    /**
     * Transcribes a meeting and writes its notes, once at a time per meeting.
     * TODO(M2): run this in a foreground service too, so Android doesn't stop a long transcription in the background.
     */
    fun process(id: String) {
        synchronized(processing) {
            if (processing[id]?.isActive == true) return
            processing[id] = scope.launch { processor.process(id) }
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

    /** after the app was killed: repairs a recording left open and resumes work cut short */
    fun recoverInterrupted() {
        scope.launch(Dispatchers.IO) { processor.recoverInterrupted().forEach(::process) }
    }
}
