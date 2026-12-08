package io.github.ajilis.skyr

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import io.github.ajilis.skyr.core.backup.Backup
import android.util.Log
import io.github.ajilis.skyr.core.ask.AskProgress
import io.github.ajilis.skyr.core.ask.AskStep
import io.github.ajilis.skyr.core.ask.Asker
import io.github.ajilis.skyr.core.ask.Conversations
import io.github.ajilis.skyr.core.ask.Indexer
import io.github.ajilis.skyr.core.ask.Library
import io.github.ajilis.skyr.core.ask.MeetingSearch
import io.github.ajilis.skyr.core.ask.Retriever
import io.github.ajilis.skyr.core.catalog.Catalog
import io.github.ajilis.skyr.core.catalog.Role
import io.github.ajilis.skyr.core.catalog.ModelDownloader
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.catalog.ModelPicker
import io.github.ajilis.skyr.core.engine.MissingModelException
import io.github.ajilis.skyr.core.engine.Transcriber
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.core.details.Tags
import io.github.ajilis.skyr.core.documents.TemplateFormat
import io.github.ajilis.skyr.core.documents.TemplateStore
import io.github.ajilis.skyr.core.documents.Templates
import io.github.ajilis.skyr.core.model.MeetingKind
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Person
import io.github.ajilis.skyr.core.processing.MeetingProcessor
import io.github.ajilis.skyr.core.store.MeetingStore
import io.github.ajilis.skyr.importing.AudioImporter
import io.github.ajilis.skyr.llm.LocalEmbedder
import io.github.ajilis.skyr.llm.LocalLlm
import io.github.ajilis.skyr.llm.NativeLlm
import io.github.ajilis.skyr.processing.ProcessingService
import io.github.ajilis.skyr.recording.RecorderState
import io.github.ajilis.skyr.speech.LocalTranscriber
import io.github.ajilis.skyr.speech.NativeSpeech
import io.github.ajilis.skyr.voices.LocalVoices
import io.github.ajilis.skyr.calendar.CalendarEvent
import io.github.ajilis.skyr.calendar.CalendarLookup
import io.github.ajilis.skyr.core.model.FollowUp
import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.model.TitleSource
import io.github.ajilis.skyr.core.voices.VoiceSeparator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.ceil

/** Where an audio file import stands, for the meetings screen. */
sealed interface ImportStatus {
    data object Idle : ImportStatus
    data class Running(val progress: Float) : ImportStatus
    data class Failed(val reason: String) : ImportStatus
}

/** Where a model download stands. */
sealed interface DownloadStatus {
    /** [retrying]: the network dropped, the download waits a little and resumes where it stopped */
    data class Running(val done: Long, val total: Long?, val retrying: Boolean = false) : DownloadStatus
    data class Failed(val reason: String) : DownloadStatus
}

/** What the app is doing that must go on with the screen locked: ProcessingService keeps the app alive meanwhile. */
data class Busy(
    val work: Map<String, Float>,
    val importing: ImportStatus,
    val downloads: Map<String, DownloadStatus>,
    /** questions to Ask being answered */
    val asking: Int = 0,
    /** a backup being written or restored */
    val backup: BackupStatus = BackupStatus.Idle,
    /** how far the documents are written, by meeting, once its transcript is done (work at 1) */
    val writing: Map<String, Float> = emptyMap(),
) {
    val running: List<DownloadStatus.Running> get() = downloads.values.filterIsInstance<DownloadStatus.Running>()
    val any: Boolean get() = work.isNotEmpty() || importing is ImportStatus.Running || running.isNotEmpty() || asking > 0 || backup is BackupStatus.Running
}

/** a question to Ask being answered, as it goes */
data class LiveAsk(val question: String, val progress: AskProgress)

/** Where a backup (or a restore) stands, for Settings. */
sealed interface BackupStatus {
    data object Idle : BackupStatus
    data class Running(val restoring: Boolean, val progress: Float) : BackupStatus
    data class Done(val restoring: Boolean, val counts: Backup.Counts) : BackupStatus
    data class Failed(val restoring: Boolean, val reason: String) : BackupStatus
}

/** A document as the model writes it, until it is saved. */
data class LiveDocument(val template: String, val text: String = "")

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

    /**
     * The phone's memory in GB as sold (6, 8, 12): Android reports a little less than what is fitted, the rest being
     * kept by the system, so the total is rounded up to whole GiB.
     */
    val ramGB: Int = run {
        val info = ActivityManager.MemoryInfo()
        app.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        ceil(info.totalMem / (1024.0 * 1024 * 1024)).toInt()
    }
    /** the notes model this phone's memory allows, as Yogurt picks by memory */
    val recommendedNotesModel: ModelEntry = ModelPicker.notesModel(catalog, ramGB.toDouble())
    /** the notes model in use: the one picked in Settings, or else the recommended one */
    fun notesModel(): ModelEntry = settings.notesModel.value?.let(catalog::byId) ?: recommendedNotesModel

    /** llama.cpp on the phone (milestone M3): 8k tokens of context, 16k from 12 GB of memory */
    val llm = LocalLlm(models, model = ::notesModel, contextFor = { if (ramGB >= 12) 16_384 else 8_192 })
    /** false on a phone the notes library can't run on (before ARMv8.2): meetings get their transcript only */
    val notesAvailable: Boolean get() = NativeLlm.available
    /** false on a phone (or emulator) the speech library wasn't built for */
    val speechAvailable: Boolean get() = NativeSpeech.available
    /** which build of the speech library runs on this phone ("ARMv8.2 dotprod fp16"), for the record */
    val speechBuild: String? get() = NativeSpeech.build

    /** the person's own templates; the built-in ones take their names from the app's strings ([templates]) */
    val templateStore = TemplateStore(File(app.filesDir, "templates.json"))

    /** Skyr's library: templates for meetings, projects, sales and work on site, in French (TemplateFormat) */
    val templateLibrary: List<Template> = TemplateFormat.library

    /**
     * the templates offered when choosing what to write: the built-in ones first, in the person's language, then the
     * library's that the person turned on, then their own
     */
    val templates: StateFlow<List<Template>> = combine(templateStore.custom, settings.libraryOn) { custom, on -> offered(custom, on) }
        .stateIn(scope, SharingStarted.Eagerly, offered(templateStore.custom.value, settings.libraryOn.value))

    private fun offered(custom: List<Template>, on: Set<String>) = builtInTemplates() + templateLibrary.filter { it.id in on } + custom

    /**
     * Adds the templates in the file at [uri] to the person's own: a JSON file (one template or a list) or a ZIP such
     * as the Professional Document Generator package. An id already taken gets a number. Returns how many were added.
     */
    suspend fun importTemplates(uri: Uri): Int = withContext(Dispatchers.IO) {
        val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext 0
        // a ZIP starts with "PK"
        val found = if (bytes.size > 1 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) TemplateFormat.parseZip(bytes.inputStream())
        else runCatching { TemplateFormat.parse(bytes.decodeToString()) }.getOrDefault(emptyList())
        val taken = (Templates.BUILT_IN + templateLibrary.map { it.id } + templateStore.custom.value.map { it.id }).toMutableSet()
        found.forEach { t ->
            val id = generateSequence(1) { it + 1 }.map { n -> if (n == 1) t.id else "${t.id.take(44)}-$n" }.first { it !in taken }
            taken += id
            templateStore.save(t.copy(id = id))
        }
        found.size
    }

    private fun builtInTemplates(): List<Template> = Templates.BUILT_IN.map { id ->
        Template(
            id,
            app.getString(
                when (id) {
                    Templates.NOTES -> R.string.template_notes
                    Templates.MINUTES -> R.string.template_minutes
                    Templates.INTERVIEW -> R.string.template_interview
                    Templates.DECISIONS -> R.string.template_decisions
                    Templates.ACTIONS -> R.string.template_actions
                    else -> R.string.template_follow_up
                },
            ),
        )
    }

    /** TitaNet through sherpa-onnx (milestone M6), optional: tells voices apart after the transcription */
    val voicesModel: ModelEntry? = catalog.role(Role.VOICES).firstOrNull()
    private val voiceSeparator: VoiceSeparator? = voicesModel?.let { VoiceSeparator(LocalVoices(models, it)) }
    /** false on a phone sherpa-onnx's library wasn't built for */
    val voicesAvailable: Boolean get() = LocalVoices.available

    val processor = MeetingProcessor(
        store, transcriber, llm,
        defaultLanguage = { settings.language.value },
        autoTemplates = { templates.value.filter { it.id in settings.autoTemplates.value } },
        voices = { voiceSeparator?.takeIf { settings.voicesOn.value } },
        details = { detailsVocabulary().takeIf { settings.detailsOn.value } },
    )
    val recorder = RecorderState()

    /** the tags to offer and to let the model choose from: the suggested ones, then those on the meetings */
    fun detailsVocabulary(): List<String> = Tags.vocabulary(store.list().flatMap { it.tags })

    /** The details the person set for a meeting: what they typed replaces what was there; search reads them again. */
    fun setDetails(id: String, details: DetailsEdit) {
        scope.launch(Dispatchers.IO) {
            store.update(id, details::applyTo)
            reindex()
        }
    }

    private val _discovering = MutableStateFlow<Set<String>>(emptySet())
    /** the meetings whose details are being looked for ("Discover") */
    val discovering: StateFlow<Set<String>> = _discovering.asStateFlow()

    /**
     * Looks for a meeting's details as after its notes ("Discover", for a meeting written before): rules, then the
     * notes model on its notes. Not while it is processed: the model writes one thing at a time.
     */
    fun discoverDetails(id: String, typed: DetailsEdit? = null) {
        if (id in _discovering.value || work.value.containsKey(id)) return
        _discovering.update { it + id }
        scope.launch(Dispatchers.Default) {
            try {
                // what the person typed in the sheet first: it is theirs, and what is found only fills the rest
                typed?.let { store.update(id, it::applyTo) }
                val meeting = store.get(id) ?: return@launch
                val written = (templates.value + templateLibrary).filter { t -> meeting.documents.any { it.template == t.id } }
                processor.discover(id, detailsVocabulary(), written)
                reindex()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "looking for the details failed", e)
            } finally {
                _discovering.update { it - id }
            }
        }
    }
    private val importer = AudioImporter(app, store)

    // Search and Ask (milestone M5)

    /** EmbeddingGemma, optional: without it search and Ask go by words alone */
    val embeddingModel: ModelEntry? = catalog.role(Role.EMBEDDING).firstOrNull()
    val embedder: LocalEmbedder? = embeddingModel?.let { LocalEmbedder(models, it) }
    /** each meeting's transcript in pieces, and their vectors: a cache of the meetings, in search/ */
    val library = Library(File(app.filesDir, "search"))
    val search = MeetingSearch(store, library)
    private val retriever = Retriever(store, library, embedder)
    val conversations = Conversations(File(app.filesDir, "ask"))
    private val asker = Asker(store, retriever, llm, conversations)
    private val indexer = Indexer(store, library, embedder)

    private var indexJob: Job? = null
    @Volatile private var indexAgain = false
    private val _indexing = MutableStateFlow<Pair<Int, Int>?>(null)
    /** while the embedding model reads meetings: (pieces read, all pieces) */
    val indexing: StateFlow<Pair<Int, Int>?> = _indexing.asStateFlow()

    private val askJobs = mutableMapOf<String, Job>()
    private val _asking = MutableStateFlow<Map<String, LiveAsk>>(emptyMap())
    /** the questions being answered, by conversation */
    val asking: StateFlow<Map<String, LiveAsk>> = _asking.asStateFlow()
    private val _askErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    /** why the last question of a conversation got no answer (a code like "model-missing:…", or the engine's words) */
    val askErrors: StateFlow<Map<String, String>> = _askErrors.asStateFlow()

    private val processing = mutableMapOf<String, Job>()
    private val oneAtATime = Mutex()
    private val _work = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** meetings being processed, with how far their transcription is (0..1; 1 while the notes are written) */
    val work: StateFlow<Map<String, Float>> = _work.asStateFlow()
    private val _writing = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** how far the documents of a meeting are written, 0..1, while they are (WritingProgress) */
    val writing: StateFlow<Map<String, Float>> = _writing.asStateFlow()
    private fun writingAt(id: String, p: Float) = _writing.update { it + (id to p) }

    private val _live = MutableStateFlow<Map<String, LiveDocument>>(emptyMap())
    /** the document being written, by meeting, as the model writes it */
    val live: StateFlow<Map<String, LiveDocument>> = _live.asStateFlow()
    private fun liveStart(id: String, template: String) = _live.update { it + (id to LiveDocument(template)) }
    private fun liveAdd(id: String, text: String) = _live.update { m -> m[id]?.let { m + (id to it.copy(text = it.text + text)) } ?: m }

    private val _adding = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** recordings being read to be added to a meeting, by meeting: how far (0..1) */
    val adding: StateFlow<Map<String, Float>> = _adding.asStateFlow()
    private val _addErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    /** why the last recording added to a meeting couldn't be, by meeting */
    val addErrors: StateFlow<Map<String, String>> = _addErrors.asStateFlow()

    private val _imports = MutableStateFlow<ImportStatus>(ImportStatus.Idle)
    val imports: StateFlow<ImportStatus> = _imports.asStateFlow()

    private val _downloads = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
    /** downloads in progress or failed, by model id; a finished one leaves the map for [installed] */
    val downloads: StateFlow<Map<String, DownloadStatus>> = _downloads.asStateFlow()

    private val _installed = MutableStateFlow(catalog.models.filter(models::isReady).map { it.id }.toSet())
    /** ids of the models on the phone, checked against their SHA-256 when they were downloaded */
    val installed: StateFlow<Set<String>> = _installed.asStateFlow()

    private val backups = Backup(File(app.filesDir, "meetings"), templateStore, File(app.filesDir, "ask"))
    private val _backup = MutableStateFlow<BackupStatus>(BackupStatus.Idle)
    val backupStatus: StateFlow<BackupStatus> = _backup.asStateFlow()

    /** transcriptions, the import, the downloads, the questions and a backup under way, together */
    val busy: Flow<Busy> = combine(combine(work, writing) { w, wr -> w to wr }, imports, downloads, asking, backupStatus) { (w, wr), i, d, a, b -> Busy(w, i, d, a.size, b, wr) }
    fun busyNow() = Busy(work.value, imports.value, downloads.value, asking.value.size, backupStatus.value, writing.value)

    /** what a backup would weigh, with or without the audio */
    suspend fun backupSize(withAudio: Boolean): Long = withContext(Dispatchers.IO) { backups.size(withAudio) }

    /** Writes a backup of the meetings, templates and chats to [uri] (a file the person picked). */
    fun exportBackup(uri: Uri, withAudio: Boolean) {
        if (_backup.value is BackupStatus.Running) return
        _backup.value = BackupStatus.Running(restoring = false, progress = 0f)
        ProcessingService.keepAlive(app)
        scope.launch(Dispatchers.IO) {
            _backup.value = try {
                val counts = checkNotNull(app.contentResolver.openOutputStream(uri, "wt")) { "the file can't be written" }.use { out ->
                    backups.export(out, withAudio, app.getString(R.string.backup_readme)) { p -> _backup.value = BackupStatus.Running(false, p) }
                }
                settings.setLastBackup(System.currentTimeMillis())
                BackupStatus.Done(restoring = false, counts = counts)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupStatus.Failed(restoring = false, reason = e.message ?: e.toString())
            }
        }
    }

    /** Adds the meetings, templates and chats of the backup at [uri] that the phone doesn't have. */
    fun restoreBackup(uri: Uri) {
        if (_backup.value is BackupStatus.Running) return
        _backup.value = BackupStatus.Running(restoring = true, progress = 0f)
        ProcessingService.keepAlive(app)
        scope.launch(Dispatchers.IO) {
            _backup.value = try {
                val size = app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
                }
                val counts = checkNotNull(app.contentResolver.openInputStream(uri)) { "the file can't be read" }.use { input ->
                    backups.restore(input, size) { p -> _backup.value = BackupStatus.Running(true, p) }
                }
                store.reload()
                conversations.reload()
                reindex()
                BackupStatus.Done(restoring = true, counts = counts)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupStatus.Failed(restoring = true, reason = e.message ?: e.toString())
            }
        }
    }

    fun dismissBackupStatus() { if (_backup.value !is BackupStatus.Running) _backup.value = BackupStatus.Idle }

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
            // the search index waits: the meeting comes first
            pauseIndex()
            processing[id] = scope.launch {
                try {
                    // one meeting at a time: two models side by side don't fit in a phone's memory
                    oneAtATime.withLock {
                        processor.process(
                            id,
                            onToken = { text -> liveAdd(id, text) },
                            onProgress = { p -> _work.update { it + (id to p) } },
                            onDocument = { t -> liveStart(id, t) },
                            onWriting = { p -> writingAt(id, p) },
                        )
                    }
                } finally {
                    _live.update { it - id }
                    _writing.update { it - id }
                    _work.update { it - id }
                    reindex()
                }
            }
        }
        ProcessingService.keepAlive(app)
    }

    /** a file to add to a meeting, read without decoding it: its name, date and length */
    suspend fun peekAudio(uri: Uri): AudioImporter.Peek = withContext(Dispatchers.IO) { importer.peek(uri) }

    /**
     * Adds the recording at [uri] to a meeting, after its audio or [first]: decoded as an import is, then joined to the
     * meeting's audio; only it is transcribed, then the voices and the documents the meeting had are done again over
     * the whole (MeetingProcessor.addRecording). A file that can't be read leaves the meeting as it was.
     */
    fun addRecording(id: String, uri: Uri, first: Boolean) {
        synchronized(processing) {
            if (processing[id]?.isActive == true) return
            _addErrors.update { it - id }
            _adding.update { it + (id to 0f) }
            _work.update { it + (id to 0f) }
            pauseIndex()
            processing[id] = scope.launch {
                val part = File(app.cacheDir, "added-$id.wav")
                try {
                    importer.decodeTo(uri, part) { p -> _adding.update { it + (id to p) } }
                    _adding.update { it - id }
                    val meeting = store.get(id) ?: return@launch
                    // the documents it had, written again over the whole: the notes too, if it has them
                    val had = meeting.documents.map { it.template } + listOfNotNull(Templates.NOTES.takeIf { store.notes(id).enhanced != null })
                    val rewrite = had.mapNotNull { t -> (templates.value + templateLibrary).firstOrNull { it.id == t } }
                    oneAtATime.withLock {
                        processor.addRecording(
                            id, part, first, rewrite,
                            onToken = { text -> liveAdd(id, text) },
                            onProgress = { p -> _work.update { it + (id to p) } },
                            onDocument = { t -> liveStart(id, t) },
                            onWriting = { p -> writingAt(id, p) },
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _addErrors.update { it + (id to (e.message ?: e.toString())) }
                } finally {
                    part.delete()
                    _adding.update { it - id }
                    _writing.update { it - id }
                    _live.update { it - id }
                    _work.update { it - id }
                    reindex()
                }
            }
        }
        ProcessingService.keepAlive(app)
    }

    fun dismissAddError(id: String) = _addErrors.update { it - id }

    /**
     * Writes [templateIds] for a transcribed meeting, after whatever it is doing now; with the person's [instruction]
     * for each of them, if any.
     */
    fun writeDocuments(id: String, templateIds: List<String>, instruction: String? = null) {
        // the library's too: a title can tick one the person hasn't turned on
        val chosen = templateIds.mapNotNull { t -> (templates.value + templateLibrary).firstOrNull { it.id == t } }
        if (chosen.isEmpty()) return
        synchronized(processing) {
            val before = processing[id]
            _work.update { it + (id to 1f) }
            processing[id] = scope.launch {
                try {
                    before?.join()
                    _work.update { it + (id to 1f) }
                    pauseIndex()
                    oneAtATime.withLock {
                        processor.write(
                            id, chosen, instruction,
                            onToken = { text -> liveAdd(id, text) },
                            onDocument = { t -> liveStart(id, t) },
                            onWriting = { p -> writingAt(id, p) },
                        )
                    }
                } finally {
                    _live.update { it - id }
                    _writing.update { it - id }
                    _work.update { it - id }
                    reindex()
                }
            }
        }
        ProcessingService.keepAlive(app)
    }

    /** the logo at the top right of shared PDFs: C-Cure Systems' by default, or one picked in Settings,
     *  kept as a small PNG in the app's own files */
    private val pdfLogo = File(app.filesDir, "pdf-logo.png")
    private val _logoVersion = MutableStateFlow(0L)
    /** changes each time the logo does, so screens show the new one */
    val logoVersion: StateFlow<Long> = _logoVersion.asStateFlow()

    fun logoChoice(): LogoChoice = when {
        settings.pdfLogoHidden -> LogoChoice.NONE
        pdfLogo.exists() -> LogoChoice.CUSTOM
        else -> LogoChoice.DEFAULT
    }

    fun loadPdfLogo(): Bitmap? = when (logoChoice()) {
        LogoChoice.NONE -> null
        LogoChoice.CUSTOM -> BitmapFactory.decodeFile(pdfLogo.path)
        LogoChoice.DEFAULT -> BitmapFactory.decodeResource(app.resources, R.drawable.pdf_logo_default)
    }

    /** keeps the picked image, at most [LOGO_PX] wide or high; false when it isn't an image Android can read */
    suspend fun setPdfLogo(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching false
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= LOGO_PX) sample *= 2
            val decoded = app.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching false
            val scale = minOf(1f, LOGO_PX.toFloat() / maxOf(decoded.width, decoded.height))
            val logo = if (scale < 1f) Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true) else decoded
            val tmp = File(app.filesDir, ".pdf-logo.png.tmp")
            tmp.outputStream().use { logo.compress(Bitmap.CompressFormat.PNG, 100, it) }
            check(tmp.renameTo(pdfLogo)) { "could not keep the logo" }
            settings.pdfLogoHidden = false
            _logoVersion.value++
            true
        }.getOrDefault(false)
    }

    /** no logo at all on the PDFs */
    fun removePdfLogo() {
        pdfLogo.delete()
        settings.pdfLogoHidden = true
        _logoVersion.value++
    }

    /** back to C-Cure Systems' logo */
    fun defaultPdfLogo() {
        pdfLogo.delete()
        settings.pdfLogoHidden = false
        _logoVersion.value++
    }

    /** a document the person edited by hand: the notes in notes.md, the others in their own file */
    fun saveDocument(id: String, template: String, text: String) {
        scope.launch(Dispatchers.IO) {
            if (template == Templates.NOTES) store.setEnhancedNotes(id, text)
            else store.get(id)?.documents?.firstOrNull { it.template == template }?.let { store.setDocument(id, it, text) }
        }
    }

    fun deleteDocument(id: String, template: String) {
        scope.launch(Dispatchers.IO) { if (template != Templates.NOTES) store.deleteDocument(id, template) }
    }

    fun setKind(id: String, kind: MeetingKind?) {
        scope.launch(Dispatchers.IO) { store.update(id) { it.copy(kind = kind) } }
    }

    /** "Claire, Marc" → the people who took part, for the documents */
    fun setAttendees(id: String, names: String) {
        val people = names.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { Person(it) }
        scope.launch(Dispatchers.IO) { store.update(id) { it.copy(attendees = people) } }
    }

    /**
     * The day and hours of a meeting, set by the person: they replace a guess (an imported file that didn't say), the
     * calendar is asked again when the start moved, and search reads the new date.
     */
    fun setTimes(id: String, start: Long, end: Long) {
        scope.launch(Dispatchers.IO) {
            store.update(id) { m ->
                m.copy(
                    startedAt = start,
                    endedAt = maxOf(end, start),
                    timesGuessed = false,
                    calendarEvent = if (m.startedAt == start) m.calendarEvent else null,
                )
            }
            reindex()
        }
    }

    /** the phone's calendar, read only when the person turned it on */
    val calendar = CalendarLookup(app)

    /** the calendar event a meeting was held in, when the person asked for the calendar and no answer was given yet */
    suspend fun eventFor(meeting: Meeting): CalendarEvent? = withContext(Dispatchers.IO) {
        val start = meeting.startedAt ?: return@withContext null
        if (!settings.calendarOn.value || meeting.calendarEvent != null || meeting.timesGuessed) return@withContext null
        calendar.eventFor(start, meeting.endedAt ?: System.currentTimeMillis())
    }

    /** The meeting takes the event's title (unless the person typed one) and its people; or, [event] null, the offer goes. */
    fun linkEvent(id: String, event: CalendarEvent?) {
        scope.launch(Dispatchers.IO) {
            store.update(id) { m ->
                if (event == null) return@update m.copy(calendarEvent = Meeting.NO_EVENT)
                val named = m.titleSource == TitleSource.USER && m.title.isNotBlank()
                val people = m.attendees + event.people.filter { p -> m.attendees.none { it.name.equals(p.name, ignoreCase = true) } }
                m.copy(
                    calendarEvent = event.id,
                    title = if (named) m.title else event.title,
                    titleSource = if (named) m.titleSource else TitleSource.USER,
                    attendees = people,
                    // the event's location is the meeting's place, unless the person typed one; a video link isn't a place
                    place = m.place?.takeIf { it.isNotBlank() } ?: event.location?.takeIf { !it.startsWith("http", ignoreCase = true) },
                )
            }
        }
    }

    /** Tells the voices of a transcribed meeting apart (again), after whatever it is doing now. */
    fun separateVoices(id: String) {
        val separator = voiceSeparator ?: return
        if (!separator.ready()) return
        synchronized(processing) {
            val before = processing[id]
            _work.update { it + (id to 0f) }
            processing[id] = scope.launch {
                try {
                    before?.join()
                    pauseIndex()
                    oneAtATime.withLock {
                        // the notes model's memory goes to the voice model
                        llm.release()
                        processor.separateVoices(id) { p -> _work.update { it + (id to p) } }
                    }
                } finally {
                    _work.update { it - id }
                    reindex()
                }
            }
        }
        ProcessingService.keepAlive(app)
    }

    /**
     * Gives a voice a name ("Speaker 1" → "Claire") on every line it said, or puts two voices together (the name of
     * another). The name joins the people who took part. The documents keep the old label until written again.
     */
    fun renameSpeaker(id: String, from: String, to: String) {
        val name = to.trim().take(SPEAKER_CHARS)
        if (name.isEmpty() || name == from) return
        scope.launch(Dispatchers.IO) {
            store.setTranscript(id, store.transcript(id).map { if (it.speaker == from) it.copy(speaker = name) else it })
            if (!io.github.ajilis.skyr.core.voices.unnamed(name)) store.update(id) { m ->
                if (m.attendees.any { it.name.equals(name, ignoreCase = true) }) m else m.copy(attendees = m.attendees + Person(name))
            }
        }
    }

    /** Throws the transcript away and transcribes the audio again (another model, another language), then the notes. */
    fun retranscribe(id: String) {
        if (synchronized(processing) { processing[id]?.isActive == true }) return
        scope.launch(Dispatchers.IO) {
            store.setState(id, MeetingState.STOPPED)
            process(id)
        }
    }

    /** putting in the trash, taking out, deleting for good: one at a time and in the order asked */
    private val bin = Dispatchers.IO.limitedParallelism(1)

    /**
     * Puts a meeting in the trash: it leaves the list, search and Ask at once, and [restoreMeeting] brings it back
     * while its "Undo" shows. Refused ([onRefused], on the main thread) while it is recorded or processed.
     */
    fun trashMeeting(id: String, onRefused: () -> Unit = {}) {
        scope.launch(bin) {
            val meeting = store.get(id)
            val working = synchronized(processing) { processing[id]?.isActive == true }
            if (meeting == null || working || !canDelete(meeting, work.value.keys)) {
                withContext(Dispatchers.Main) { onRefused() }
                return@launch
            }
            store.trash(id)
            library.forget(id)
        }
    }

    /** Takes a meeting out of the trash ("Undo"); search reads it again. */
    fun restoreMeeting(id: String) {
        scope.launch(bin) {
            if (store.get(id)?.trashedAt == null) return@launch
            store.restore(id)
            reindex()
        }
    }

    /** Deletes for good the meeting [id] if it is in the trash ("Undo" is over): its folder, audio included, and its questions. */
    fun purgeTrashed(id: String) {
        scope.launch(bin) { purge { it.id == id } }
    }

    private fun purge(which: (Meeting) -> Boolean) {
        for (m in store.list(includeTrashed = true)) {
            if (m.trashedAt == null || !which(m)) continue
            library.forget(m.id)
            conversations.deleteForMeeting(m.id)
            store.deleteForever(m.id)
        }
    }

    /** Imports an audio file as a new meeting, then transcribes it and writes its notes. One import at a time. */
    fun importAudio(uri: Uri) {
        if (_imports.value is ImportStatus.Running) return
        _imports.value = ImportStatus.Running(0f)
        // started while the person is in the app: Android allows it then, and it lets the import go on screen locked
        ProcessingService.keepAlive(app)
        scope.launch {
            try {
                val meeting = importer.import(uri) { _imports.value = ImportStatus.Running(it) }
                // the transcription is queued before the import ends, so the app is never left without a reason to live
                process(meeting.id)
                _imports.value = ImportStatus.Idle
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
     * It goes on with the screen locked (ProcessingService), resumes by itself after a network cut, and resumes where
     * it stopped when asked again after the app was closed.
     */
    fun download(model: ModelEntry): DownloadRefusal? {
        if (_downloads.value[model.id] is DownloadStatus.Running || models.isReady(model)) return null
        val network = app.getSystemService(ConnectivityManager::class.java)
        if (network.activeNetwork == null) return DownloadRefusal.OFFLINE
        if (settings.wifiOnly.value && network.isActiveNetworkMetered) return DownloadRefusal.METERED
        val needed = (model.bytes ?: (model.sizeGB * 1e9).toLong()) + SPACE_MARGIN
        if (app.filesDir.usableSpace < needed) return DownloadRefusal.NO_SPACE
        _downloads.update { it + (model.id to DownloadStatus.Running(0, model.bytes)) }
        ProcessingService.keepAlive(app)
        scope.launch {
            try {
                var shown = -1L
                var lastDone = 0L
                for (attempt in 0..RETRY_DELAYS_S.size) {
                    try {
                        models.download(model) { done, total ->
                            lastDone = done
                            // a few hundred updates for the whole file, not one per 64 KB read
                            val step = done / PROGRESS_STEP
                            if (step != shown) {
                                shown = step
                                _downloads.update { it + (model.id to DownloadStatus.Running(done, total)) }
                            }
                        }
                        break
                    } catch (e: IOException) {
                        // the network dropped (Wi-Fi lost, a server hiccup): wait, then resume from the .part file
                        if (attempt == RETRY_DELAYS_S.size) throw e
                        Log.w(TAG, "download of ${model.id} cut, try ${attempt + 2} soon", e)
                        _downloads.update { it + (model.id to DownloadStatus.Running(lastDone, model.bytes, retrying = true)) }
                        shown = -1L
                        delay(RETRY_DELAYS_S[attempt] * 1000L)
                    }
                }
                _installed.update { it + model.id }
                // the embedding model landed: it reads the meetings already there
                if (model.role == Role.EMBEDDING) reindex()
                // the meetings that were waiting for this model, queued before the download leaves the busy list
                store.list()
                    .filter { it.state == MeetingState.FAILED && it.error == MissingModelException.MISSING_MODEL + model.id }
                    .forEach { process(it.id) }
                _downloads.update { it - model.id }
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
        if (model.role == Role.EMBEDDING) pauseIndex()
        models.remove(model)
        _installed.update { it - model.id }
        _downloads.update { it - model.id }
    }

    /**
     * after the app was killed: deletes the meetings left in the trash (their "Undo" went with the app), repairs a
     * recording left open and resumes work cut short, then brings search up to date
     */
    fun recoverInterrupted() {
        scope.launch(Dispatchers.IO) {
            withContext(bin) { purge { true } }
            processor.recoverInterrupted().forEach(::process)
            reindex()
        }
    }

    /**
     * Brings the search index up to date, after whatever the meetings need (never beside a transcription or the notes:
     * one model at a time). Asked for again while it runs, it runs once more after.
     */
    fun reindex() {
        synchronized(this) {
            if (indexJob?.isActive == true) { indexAgain = true; return }
            indexAgain = false
            indexJob = scope.launch(Dispatchers.IO) {
                try {
                    do {
                        indexAgain = false
                        oneAtATime.withLock {
                            library.refresh(store)
                            val e = embedder
                            if (e != null && e.ready() && library.unembedded(e.model(), 1).isNotEmpty()) {
                                // the embedding model beside the notes model would crowd a 6 GB phone
                                llm.release()
                                _indexing.value = library.progress(e.model())
                                indexer.pass { done, all -> _indexing.value = done to all }
                            }
                        }
                    } while (indexAgain)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "indexing meetings failed", e)
                } finally {
                    _indexing.value = null
                }
            }
        }
    }

    /** stops the index between two batches: a meeting or a question needs the processor (reindex() resumes it) */
    private fun pauseIndex() {
        synchronized(this) { indexJob?.cancel(); indexJob = null }
    }

    /** the meetings a search box query finds */
    suspend fun searchMeetings(query: String) = withContext(Dispatchers.IO) { search.search(query) }

    /** Asks [question] in a conversation; the answer streams into [asking] and is saved with the conversation. */
    fun ask(conversationId: String, question: String) {
        synchronized(askJobs) {
            if (askJobs[conversationId]?.isActive == true) return
            _askErrors.update { it - conversationId }
            _asking.update { it + (conversationId to LiveAsk(question, AskProgress(AskStep.SEARCHING))) }
            pauseIndex()
            askJobs[conversationId] = scope.launch(Dispatchers.IO) {
                try {
                    asker.ask(conversationId, question) { p -> _asking.update { it + (conversationId to LiveAsk(question, p)) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "answering a question failed", e)
                    _askErrors.update { it + (conversationId to (e.message ?: e.toString())) }
                } finally {
                    _asking.update { it - conversationId }
                    reindex()
                }
            }
        }
        ProcessingService.keepAlive(app)
    }

    /** stops the answer being written; what was written is kept */
    fun stopAsking(conversationId: String) {
        synchronized(askJobs) { askJobs[conversationId]?.cancel() }
    }

    fun dismissAskError(conversationId: String) = _askErrors.update { it - conversationId }

    private companion object {
        /** room left on the phone after a download */
        const val SPACE_MARGIN = 500L * 1024 * 1024
        const val PROGRESS_STEP = 2L * 1024 * 1024
        /** a logo sharp in print at its size on the page, and light in the PDF */
        const val LOGO_PX = 800
        /** a speaker's name, at most */
        const val SPEAKER_CHARS = 60
        /** waits before each new try after a network cut: about four minutes in all */
        val RETRY_DELAYS_S = longArrayOf(5, 15, 30, 60, 120)
        const val TAG = "Skyr"
    }
}

/** which logo shared PDFs carry */
enum class LogoChoice { DEFAULT, CUSTOM, NONE }

/** the states a meeting can be deleted in: not while it records, waits to be transcribed or is transcribed or written */
private val DELETABLE = setOf(MeetingState.DRAFT, MeetingState.READY, MeetingState.FAILED)

/** whether the person can delete [meeting] now; [working] are the meetings being processed ([AppGraph.work]) */
fun canDelete(meeting: Meeting, working: Set<String>) = meeting.id !in working && meeting.state in DELETABLE

/** the details as the person set them in the sheet (DetailsSheet): they replace the meeting's */
data class DetailsEdit(val client: String, val project: String, val place: String, val tags: List<String>, val followUp: FollowUp?) {
    fun applyTo(m: Meeting): Meeting = m.copy(
        client = client.trim().ifEmpty { null },
        project = project.trim().ifEmpty { null },
        place = place.trim().ifEmpty { null },
        tags = Tags.merge(emptyList(), tags),
        followUp = followUp,
    )
}
