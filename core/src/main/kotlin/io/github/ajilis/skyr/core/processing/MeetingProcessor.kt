package io.github.ajilis.skyr.core.processing

import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.details.DetailsPrompt
import io.github.ajilis.skyr.core.details.DetailsRules
import io.github.ajilis.skyr.core.details.Found
import io.github.ajilis.skyr.core.details.detailsLine
import io.github.ajilis.skyr.core.details.withFound
import io.github.ajilis.skyr.core.documents.DocumentInput
import io.github.ajilis.skyr.core.documents.DocumentWriter
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.core.documents.Templates
import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.engine.Transcriber
import io.github.ajilis.skyr.core.model.DocumentInfo
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.NotesRun
import io.github.ajilis.skyr.core.model.Source
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.model.TranscriptionRun
import io.github.ajilis.skyr.core.model.VoicesRun
import io.github.ajilis.skyr.core.model.TitleSource
import io.github.ajilis.skyr.core.notes.EnhanceInput
import io.github.ajilis.skyr.core.notes.NotesWriter
import io.github.ajilis.skyr.core.store.MeetingStore
import io.github.ajilis.skyr.core.voices.VoiceSeparator
import kotlinx.coroutines.CancellationException
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * What happens after a recording stops: transcribe the audio, then write the documents picked to come by themselves
 * (Settings; the notes by default) from the transcript and the person's own notes. Each step saves its result before
 * the next starts, so work cut short resumes from there. More documents are written on demand ([write]).
 */
class MeetingProcessor(
    private val store: MeetingStore,
    private val transcriber: Transcriber,
    private val llm: Llm,
    /** milliseconds from any fixed point, to time the transcription and the documents */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** the language picked in Settings, for the documents of a meeting that has none of its own; null for Auto */
    private val defaultLanguage: () -> String? = { null },
    /** the templates written by themselves after each transcription */
    private val autoTemplates: () -> List<Template> = { listOf(Template(Templates.NOTES, "Notes")) },
    private val now: () -> Long = System::currentTimeMillis,
    /** tells the voices apart after the transcription, when its model is on the phone and the person wants it */
    private val voices: () -> VoiceSeparator? = { null },
    /**
     * the tags Skyr may add to a meeting it writes for (the suggested ones and the person's), to find its details by
     * rules and from the notes (MeetingDetails); null when the person turned that off
     */
    private val details: () -> List<String>? = { null },
) {
    /** a long meeting's part summaries, kept between its documents */
    private val parts = mutableMapOf<String, List<String>>()

    /**
     * Transcribes if needed, tells the voices apart, then writes the automatic documents. [onProgress]: how far the
     * transcription is, then the voices, 0..1; [onDocument]: the template now being written, whose words then come
     * through [onToken].
     */
    suspend fun process(
        id: String,
        onToken: (String) -> Unit = {},
        onProgress: (Float) -> Unit = {},
        onDocument: (String) -> Unit = {},
        /** how far the documents are written, 0..1 ([WritingProgress]) */
        onWriting: (Float) -> Unit = {},
    ) {
        val meeting = store.get(id) ?: return
        try {
            var segments = store.transcript(id)
            var fresh = false
            // transcribed again when the audio changed since (a stopped or resumed recording) or the last run was cut short
            if (segments.isEmpty() || meeting.state == MeetingState.STOPPED || meeting.state == MeetingState.TRANSCRIBING) {
                fresh = true
                store.setState(id, MeetingState.TRANSCRIBING)
                val audio = store.audioFile(id)
                val started = clock()
                segments = transcriber.transcribe(audio, meeting.language, onProgress)
                val run = TranscriptionRun(WavWriter.durationMs(audio), clock() - started, transcriber.modelName(meeting.language))
                store.setTranscript(id, segments)
                store.update(id) { it.copy(transcription = run) }
            }
            // a new transcript, or a pass cut short: who said what, before the notes (they use the labels)
            if (fresh || meeting.state == MeetingState.VOICES) segments = tellVoices(id, segments, onProgress)
            // the transcript is done (or was already there): what is left is the documents
            onProgress(1f)
            writeDocuments(id, segments, autoTemplates(), null, onToken, onDocument, onWriting)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            store.setState(id, MeetingState.FAILED, e.message ?: e.toString())
        }
    }

    /**
     * Adds a second recording of the same meeting, [part] (16 kHz mono WAV), after its audio or, [first], before it.
     * The two are joined into the meeting's audio with [GAP_MS] of silence between, then only [part] is transcribed:
     * its lines go after the meeting's (or before them, which move later), the voices are told apart again over the
     * whole (a name the person gave stays, and goes to the same voice in the new part), then the documents are written
     * again: the automatic ones and [rewrite] (those the meeting had). The meeting's hours stretch to match: it ends
     * later, or began earlier. Cut short once the audio is joined, it is transcribed again whole when it resumes.
     */
    suspend fun addRecording(
        id: String,
        part: File,
        first: Boolean,
        rewrite: List<Template> = emptyList(),
        onToken: (String) -> Unit = {},
        onProgress: (Float) -> Unit = {},
        onDocument: (String) -> Unit = {},
        onWriting: (Float) -> Unit = {},
    ) {
        val meeting = store.get(id) ?: return
        try {
            val audio = store.audioFile(id)
            val before = store.transcript(id)
            val oldMs = WavWriter.durationMs(audio)
            val partMs = WavWriter.durationMs(part)
            require(partMs > 0) { "the added file holds no audio" }
            // the joined audio first, written beside the old and then put in its place
            val joined = File(audio.parentFile, JOINED)
            if (!audio.exists() || oldMs == 0L) {
                part.copyTo(joined, overwrite = true)
            } else if (first) {
                WavWriter.join(part, audio, GAP_MS, joined)
            } else {
                WavWriter.join(audio, part, GAP_MS, joined)
            }
            // from here, a meeting cut short is transcribed again whole when it resumes, whatever its audio holds
            store.update(id) { it.copy(state = MeetingState.TRANSCRIBING, error = null) }
            Files.move(joined.toPath(), audio.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            val added = if (oldMs == 0L) partMs else partMs + GAP_MS
            store.update(id) { m ->
                val start = m.startedAt
                val end = m.endedAt ?: start?.plus(oldMs)
                m.copy(
                    startedAt = if (first && start != null) start - added else start,
                    endedAt = if (!first && end != null) end + added else end,
                )
            }
            // nothing transcribed before (a first try that failed): all of it is, now
            if (before.isEmpty()) return process(id, onToken, onProgress, onDocument, onWriting)

            val started = clock()
            val heard = transcriber.transcribe(part, meeting.language, onProgress)
            val took = clock() - started
            fun List<Segment>.later(ms: Long) = map { it.copy(startMs = it.startMs + ms, endMs = it.endMs + ms) }
            var segments = if (first) heard + before.later(added) else before + heard.later(oldMs + GAP_MS)
            store.setTranscript(id, segments)
            store.update(id) { m ->
                val was = m.transcription
                m.copy(transcription = TranscriptionRun((was?.audioMs ?: oldMs) + partMs, (was?.tookMs ?: 0) + took, transcriber.modelName(meeting.language)))
            }
            segments = tellVoices(id, segments, onProgress)
            onProgress(1f)
            writeDocuments(id, segments, (autoTemplates() + rewrite).distinctBy { it.id }, null, onToken, onDocument, onWriting)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            store.setState(id, MeetingState.FAILED, e.message ?: e.toString())
        }
    }

    /**
     * Tells the voices of a transcribed meeting apart again (asked for from its transcript): lines with a name the
     * person gave keep it, the rest get new numbers. The documents stay as they are until written again.
     */
    suspend fun separateVoices(id: String, onProgress: (Float) -> Unit = {}) {
        val meeting = store.get(id) ?: return
        val before = meeting.state
        try {
            tellVoices(id, store.transcript(id), onProgress)
            store.update(id) { it.copy(state = if (before == MeetingState.VOICES) MeetingState.READY else before) }
        } catch (e: CancellationException) {
            store.update(id) { it.copy(state = before) }
            throw e
        } catch (e: Exception) {
            store.setState(id, MeetingState.FAILED, e.message ?: e.toString())
        }
    }

    /** the transcript with its voices told apart and saved; as it was when there is no voice model or no audio */
    private suspend fun tellVoices(id: String, segments: List<Segment>, onProgress: (Float) -> Unit): List<Segment> {
        val separator = voices() ?: return segments
        val audio = store.audioFile(id)
        if (!separator.ready() || segments.isEmpty() || !audio.exists()) return segments
        store.setState(id, MeetingState.VOICES)
        onProgress(0f)
        val started = clock()
        val result = separator.separate(audio, segments, onProgress)
        if (result != null) store.setTranscript(id, result.segments)
        store.update(id) { it.copy(voicesRun = VoicesRun(result?.voices ?: 0, clock() - started, separator.modelName())) }
        return result?.segments ?: segments
    }

    /** Writes (or writes again) [templates] for a transcribed meeting, with the person's [instruction] if any. */
    suspend fun write(
        id: String,
        templates: List<Template>,
        instruction: String? = null,
        onToken: (String) -> Unit = {},
        onDocument: (String) -> Unit = {},
        onWriting: (Float) -> Unit = {},
    ) {
        store.get(id) ?: return
        try {
            writeDocuments(id, store.transcript(id), templates, instruction?.trim()?.ifEmpty { null }, onToken, onDocument, onWriting)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            store.setState(id, MeetingState.FAILED, e.message ?: e.toString())
        }
    }

    private suspend fun writeDocuments(
        id: String,
        segments: List<Segment>,
        templates: List<Template>,
        instruction: String?,
        onToken: (String) -> Unit,
        onDocument: (String) -> Unit,
        onWriting: (Float) -> Unit = {},
    ) {
        val mine = store.notes(id).mine
        if (templates.isEmpty() || (segments.isEmpty() && mine.isBlank())) {
            store.update(id) { it.copy(state = MeetingState.READY, error = null) }
            return
        }
        store.setState(id, MeetingState.WRITING_NOTES)
        val progress = WritingProgress(templates.size, onWriting)
        val llm = progress.wrap(llm)
        val vocabulary = details()
        // the title comes with the notes; without them, with the first other document, unless the person typed one
        val titled = templates.firstOrNull { it.id != Templates.NOTES }?.id?.takeIf { templates.none { t -> t.id == Templates.NOTES } }
        for ((i, t) in templates.withIndex()) {
            currentCoroutineContext().ensureActive()
            val meeting = store.get(id) ?: return
            val language = meeting.language ?: defaultLanguage()
            progress.document(i)
            onDocument(t.id)
            val started = clock()
            if (t.id == Templates.NOTES) {
                val result = NotesWriter(llm).write(
                    EnhanceInput(title = meeting.title, attendees = meeting.attendees, mine = mine, segments = segments, language = language, note = instruction),
                    onToken = onToken,
                    onPart = progress::part,
                    // its details are asked after the title, while the model has the transcript in mind
                    vocabulary = vocabulary,
                )
                val run = NotesRun(clock() - started, llm.modelName())
                store.setEnhancedNotes(id, result.markdown)
                store.update(id) { current ->
                    // a title the person typed is theirs; a generic or model-written one gives way to the new one
                    val retitle = current.titleSource != TitleSource.USER && result.title != null
                    current.copy(
                        notesRun = run,
                        title = if (retitle) result.title!! else current.title,
                        titleSource = if (retitle) TitleSource.AUTO else current.titleSource,
                    ).withFound(result.found ?: Found())
                }
            } else {
                val result = DocumentWriter(llm, parts).write(
                    t,
                    DocumentInput(
                        title = meeting.title, kind = meeting.kind, attendees = meeting.attendees, mine = mine,
                        segments = segments, language = language, instruction = instruction, details = meeting.detailsLine(),
                    ),
                    onToken = onToken,
                    wantTitle = t.id == titled && meeting.titleSource == TitleSource.GENERIC,
                    onPart = progress::part,
                )
                store.setDocument(id, DocumentInfo(t.id, t.name, now(), clock() - started, llm.modelName(), instruction), result.markdown)
                result.title?.let { title ->
                    store.update(id) { c -> if (c.titleSource == TitleSource.GENERIC) c.copy(title = title, titleSource = TitleSource.AUTO) else c }
                }
            }
            progress.documentDone()
        }
        // the tags a title's words and the library templates written give, found without the model
        val rules = DetailsRules.fromTemplates(templates)
        store.update(id) { m -> (if (vocabulary == null) m else m.withFound(DetailsRules.fromTitle(m.title) + rules)).copy(state = MeetingState.READY, error = null) }
    }

    /**
     * Finds the details of a meeting written before (the "Discover" button): by the rules (its title, the library
     * templates of its documents, [written]), then by asking the model about its notes, or its first document, or the
     * person's own notes. Adds them as [withFound] does and returns what was found.
     */
    suspend fun discover(id: String, vocabulary: List<String>, written: List<Template> = emptyList()): Found {
        val meeting = store.get(id) ?: return Found()
        val notes = store.notes(id)
        val text = notes.enhanced?.takeIf { it.isNotBlank() }
            ?: meeting.documents.firstNotNullOfOrNull { store.document(id, it.template)?.takeIf { d -> d.isNotBlank() } }
            ?: notes.mine.takeIf { it.isNotBlank() }
        val asked = text?.let {
            runCatching {
                DetailsPrompt.parse(
                    llm.chat(DetailsPrompt.standalone(meeting.title, it, vocabulary), {}, ChatOptions(maxTokens = DetailsPrompt.MAX_TOKENS, temperature = 0.2f)),
                    vocabulary,
                )
            }.getOrElse { e -> if (e is CancellationException) throw e else null }
        } ?: Found()
        val found = asked + DetailsRules.fromTitle(meeting.title) + DetailsRules.fromTemplates(written)
        store.update(id) { it.withFound(found) }
        return found
    }

    /**
     * After the app was killed: a recording left open is closed and its file repaired (the audio up to the last header
     * flush is kept), and the ids of meetings whose processing was cut short are returned to run again. A file import
     * cut short is removed: Android took back the right to read the file with the app, so it has to be picked again.
     */
    fun recoverInterrupted(now: Long = System.currentTimeMillis()): List<String> {
        val again = mutableListOf<String>()
        for (m in store.list(includeTrashed = true)) {
            // a recording being added when the app died: the meeting's own audio is still whole
            File(store.audioFile(m.id).parentFile, JOINED).delete()
            when (m.state) {
                MeetingState.RECORDING -> {
                    val audio = store.audioFile(m.id)
                    WavWriter.repair(audio)
                    store.update(m.id) { it.copy(state = MeetingState.STOPPED, endedAt = it.endedAt ?: (it.startedAt?.plus(WavWriter.durationMs(audio)) ?: now)) }
                    if (m.trashedAt == null) again += m.id
                }
                MeetingState.STOPPED, MeetingState.TRANSCRIBING, MeetingState.VOICES, MeetingState.WRITING_NOTES -> if (m.trashedAt == null) again += m.id
                // an import is a draft only until its file is decoded (AudioImporter)
                MeetingState.DRAFT -> if (m.source == Source.AUDIO_FILE) store.deleteForever(m.id)
                else -> Unit
            }
        }
        return again
    }

    companion object {
        /** the silence put between two recordings joined into one meeting: a word never runs across the join */
        const val GAP_MS = 1_000L
        private const val JOINED = "audio.joined.wav"
    }
}
