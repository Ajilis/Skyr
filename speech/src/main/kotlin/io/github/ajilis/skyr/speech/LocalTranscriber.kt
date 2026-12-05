package io.github.ajilis.skyr.speech

import io.github.ajilis.skyr.core.audio.WavReader
import io.github.ajilis.skyr.core.catalog.Catalog
import io.github.ajilis.skyr.core.catalog.ModelDownloader
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.catalog.ModelPicker
import io.github.ajilis.skyr.core.engine.MissingModelException
import io.github.ajilis.skyr.core.engine.Transcriber
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.transcript.ChunkPlanner
import io.github.ajilis.skyr.core.transcript.PieceLines
import io.github.ajilis.skyr.core.transcript.TimedText
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * Transcription on the phone with whisper.cpp: Parakeet TDT 0.6B v3 for the 25 languages it covers (and for Auto),
 * Whisper small for the others, as Yogurt does on computers fast enough for Parakeet.
 *
 * The audio is read 30 seconds at a time (ChunkPlanner), so an hour-long meeting never sits whole in memory, chunks
 * of silence are skipped, and the work can stop between two chunks or, through the abort flag, inside one.
 */
class LocalTranscriber(
    private val catalog: Catalog,
    private val models: ModelDownloader,
    /** the language picked in Settings, used when a meeting has none of its own; null for Auto */
    private val defaultLanguage: () -> String?,
    private val threads: Int = defaultThreads(),
) : Transcriber {

    override suspend fun transcribe(wav: File, language: String?, onProgress: (Float) -> Unit): List<Segment> =
        withContext(Dispatchers.IO) {
            val lang = language ?: defaultLanguage()
            val model = ModelPicker.speechModel(catalog, lang)
            if (!models.isReady(model)) throw MissingModelException(model.id)
            check(NativeSpeech.available) { UNAVAILABLE }

            WavReader(wav).use { reader ->
                val plan = ChunkPlanner.plan(reader.frameLoudness())
                val speech = plan.filter { !it.silent }
                val total = speech.sumOf { it.frames }.coerceAtLeast(1)
                var done = 0
                onProgress(0f)
                engineFor(model, lang).use { engine ->
                    val lines = mutableListOf<Segment>()
                    for (chunk in speech) {
                        currentCoroutineContext().ensureActive()
                        val start = chunk.startFrame.toLong() * WavReader.FRAME_SAMPLES
                        val count = (minOf(chunk.endFrame.toLong() * WavReader.FRAME_SAMPLES, reader.samples) - start).toInt()
                        val offsetMs = chunk.startFrame * ChunkPlanner.FRAME_MS
                        lines += stoppable { abort -> engine.transcribe(reader.read(start, count), abort) }
                            .map { it.copy(startMs = it.startMs + offsetMs, endMs = it.endMs + offsetMs) }
                        done += chunk.frames
                        onProgress(done.toFloat() / total)
                    }
                    lines
                }
            }
        }

    /** the model and the native build, so timings from two builds can be told apart */
    override fun modelName(language: String?) =
        ModelPicker.speechModel(catalog, language ?: defaultLanguage()).name + (NativeSpeech.build?.let { ", $it" } ?: "")

    private fun engineFor(model: ModelEntry, language: String?): SpeechEngine {
        val path = models.fileFor(model).absolutePath
        return if (model.id.startsWith("parakeet")) ParakeetEngine(path, threads) else WhisperEngine(path, language, threads)
    }

    /**
     * Runs one blocking native call; if the coroutine is cancelled meanwhile, the abort flag stops the engine at its
     * next check. The flag is freed only once the native call has returned.
     */
    private suspend fun <T> stoppable(block: (abort: Long) -> T): T {
        val abort = NativeSpeech.newAbort()
        try {
            return coroutineScope {
                // runs on another thread of the IO pool while this one is inside native code
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { NativeSpeech.raiseAbort(abort) }
                }
                try {
                    block(abort)
                } catch (e: Exception) {
                    // stopped on purpose: a cancellation, not a failure of the model
                    currentCoroutineContext().ensureActive()
                    throw e
                } finally {
                    watcher.cancel()
                }
            }
        } finally {
            NativeSpeech.freeAbort(abort)
        }
    }

    companion object {
        /** the error a meeting gets on a phone the speech library wasn't built for */
        const val UNAVAILABLE = "speech-unavailable"

        /** the big cores of a typical phone; more threads than that only fight over the little ones */
        fun defaultThreads() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    }
}

internal interface SpeechEngine : Closeable {
    /** lines with times from the start of [samples] */
    fun transcribe(samples: FloatArray, abort: Long): List<Segment>
}

internal class WhisperEngine(modelPath: String, private val language: String?, private val threads: Int) : SpeechEngine {
    private val context = NativeSpeech.whisperInit(modelPath).also { check(it != 0L) { "could not load $modelPath" } }

    override fun transcribe(samples: FloatArray, abort: Long): List<Segment> {
        val lines = NativeSpeech.whisperTranscribe(context, abort, samples, language, threads)
            ?: error("the speech model failed on part of the audio")
        return lines.mapNotNull { t -> t.string().trim().takeIf { it.isNotEmpty() }?.let { Segment(t.startMs, t.endMs, it) } }
    }

    override fun close() = NativeSpeech.whisperFree(context)
}

internal class ParakeetEngine(modelPath: String, private val threads: Int) : SpeechEngine {
    private val context = NativeSpeech.parakeetInit(modelPath).also { check(it != 0L) { "could not load $modelPath" } }

    override fun transcribe(samples: FloatArray, abort: Long): List<Segment> {
        val pieces = NativeSpeech.parakeetTranscribe(context, abort, samples, threads)
            ?: error("the speech model failed on part of the audio")
        return PieceLines.build(pieces.map { TimedText(it.startMs, it.endMs, it.string()) })
    }

    override fun close() = NativeSpeech.parakeetFree(context)
}
