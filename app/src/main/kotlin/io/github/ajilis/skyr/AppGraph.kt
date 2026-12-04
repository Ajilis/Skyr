package io.github.ajilis.skyr

import android.content.Context
import io.github.ajilis.skyr.core.catalog.Catalog
import io.github.ajilis.skyr.core.catalog.ModelDownloader
import io.github.ajilis.skyr.core.engine.FakeEngines
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.engine.Transcriber
import io.github.ajilis.skyr.core.processing.MeetingProcessor
import io.github.ajilis.skyr.core.store.MeetingStore
import io.github.ajilis.skyr.recording.RecorderState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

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

    private val processing = mutableMapOf<String, Job>()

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

    /** after the app was killed: repairs a recording left open and resumes work cut short */
    fun recoverInterrupted() {
        scope.launch(Dispatchers.IO) { processor.recoverInterrupted().forEach(::process) }
    }
}
