package io.github.ajilis.skyr.core.processing

import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.engine.Transcriber
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.NotesRun
import io.github.ajilis.skyr.core.model.Source
import io.github.ajilis.skyr.core.model.TranscriptionRun
import io.github.ajilis.skyr.core.model.TitleSource
import io.github.ajilis.skyr.core.notes.EnhanceInput
import io.github.ajilis.skyr.core.notes.NotesWriter
import io.github.ajilis.skyr.core.store.MeetingStore
import kotlinx.coroutines.CancellationException

/**
 * What happens after a recording stops: transcribe the audio, then write the notes from the transcript and the
 * person's own notes. Each step saves its result before the next starts, so work cut short resumes from there.
 */
class MeetingProcessor(
    private val store: MeetingStore,
    private val transcriber: Transcriber,
    private val llm: Llm,
    /** milliseconds from any fixed point, to time the transcription and the notes */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** the language picked in Settings, for the notes of a meeting that has none of its own; null for Auto */
    private val defaultLanguage: () -> String? = { null },
) {
    /** [onProgress]: how far the transcription is, 0..1 (the notes report their words through [onToken]) */
    suspend fun process(id: String, onToken: (String) -> Unit = {}, onProgress: (Float) -> Unit = {}) {
        val meeting = store.get(id) ?: return
        try {
            var segments = store.transcript(id)
            // transcribed again when the audio changed since (a stopped or resumed recording) or the last run was cut short
            if (segments.isEmpty() || meeting.state == MeetingState.STOPPED || meeting.state == MeetingState.TRANSCRIBING) {
                store.setState(id, MeetingState.TRANSCRIBING)
                val audio = store.audioFile(id)
                val started = clock()
                segments = transcriber.transcribe(audio, meeting.language, onProgress)
                val run = TranscriptionRun(WavWriter.durationMs(audio), clock() - started, transcriber.modelName(meeting.language))
                store.setTranscript(id, segments)
                store.update(id) { it.copy(transcription = run) }
            }
            val mine = store.notes(id).mine
            if (segments.isEmpty() && mine.isBlank()) {
                store.setState(id, MeetingState.READY)
                return
            }
            store.setState(id, MeetingState.WRITING_NOTES)
            // the transcript is done (or was already there): what is left is the notes
            onProgress(1f)
            val started = clock()
            val language = meeting.language ?: defaultLanguage()
            val result = NotesWriter(llm).write(
                EnhanceInput(title = meeting.title, attendees = meeting.attendees, mine = mine, segments = segments, language = language),
                onToken = onToken,
            )
            val run = NotesRun(clock() - started, llm.modelName())
            store.setEnhancedNotes(id, result.markdown)
            store.update(id) { current ->
                // a title the person typed is theirs; a generic or model-written one gives way to the new one
                val retitle = current.titleSource != TitleSource.USER && result.title != null
                current.copy(
                    state = MeetingState.READY,
                    error = null,
                    notesRun = run,
                    title = if (retitle) result.title!! else current.title,
                    titleSource = if (retitle) TitleSource.AUTO else current.titleSource,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            store.setState(id, MeetingState.FAILED, e.message ?: e.toString())
        }
    }

    /**
     * After the app was killed: a recording left open is closed and its file repaired (the audio up to the last header
     * flush is kept), and the ids of meetings whose processing was cut short are returned to run again. A file import
     * cut short is removed: Android took back the right to read the file with the app, so it has to be picked again.
     */
    fun recoverInterrupted(now: Long = System.currentTimeMillis()): List<String> {
        val again = mutableListOf<String>()
        for (m in store.list(includeTrashed = true)) {
            when (m.state) {
                MeetingState.RECORDING -> {
                    val audio = store.audioFile(m.id)
                    WavWriter.repair(audio)
                    store.update(m.id) { it.copy(state = MeetingState.STOPPED, endedAt = it.endedAt ?: (it.startedAt?.plus(WavWriter.durationMs(audio)) ?: now)) }
                    if (m.trashedAt == null) again += m.id
                }
                MeetingState.STOPPED, MeetingState.TRANSCRIBING, MeetingState.WRITING_NOTES -> if (m.trashedAt == null) again += m.id
                // an import is a draft only until its file is decoded (AudioImporter)
                MeetingState.DRAFT -> if (m.source == Source.AUDIO_FILE) store.deleteForever(m.id)
                else -> Unit
            }
        }
        return again
    }
}
