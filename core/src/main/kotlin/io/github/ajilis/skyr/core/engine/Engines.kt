package io.github.ajilis.skyr.core.engine

import io.github.ajilis.skyr.core.model.Segment
import java.io.File

/**
 * The three on-device engines, as the rest of the app sees them. Each has a stand-in in [FakeEngines] so the app runs
 * end to end before the native engines exist (Yogurt does the same with its fake.ts files), and tests use them too.
 *
 *  - [Transcriber]: whisper.cpp through the NDK, running Parakeet TDT 0.6B v3 or Whisper (milestone M2)
 *  - [Llm]: llama.cpp through the NDK, running Gemma 4 E2B / E4B or Qwen3 1.7B (milestone M3)
 *  - [Embedder]: llama.cpp with EmbeddingGemma 300M, for search and Ask (milestone M5)
 */
interface Transcriber {
    /**
     * The lines of a 16 kHz mono 16-bit WAV file, in order. [language] is an ISO 639-1 code, or null to detect it.
     * [onProgress] gets 0..1 as the file is read.
     */
    suspend fun transcribe(wav: File, language: String?, onProgress: (Float) -> Unit = {}): List<Segment>

    /** the name of the model [transcribe] uses for [language], for the record; null for a stand-in */
    fun modelName(language: String?): String? = null
}

/** Mirrors the `Llm` type of Yogurt's notes/enhance.ts, so the ported notes code reads the same. */
interface Llm {
    /** tokens the loaded model can read at once */
    val contextSize: Int

    /** tokens in each text, by the loaded model's own tokenizer */
    suspend fun count(texts: List<String>): List<Int>

    /** one answer; [onToken] gets the text as it is written */
    suspend fun chat(prompt: String, onToken: (String) -> Unit = {}, options: ChatOptions = ChatOptions()): String

    /** the name of the model that writes, for the record; null for a stand-in */
    fun modelName(): String? = null

    /** a model small enough to copy the prompt's examples and drift into English (NotesPrompts: [PromptInput.small]) */
    fun isSmall(): Boolean = false
}

data class ChatOptions(
    /** a part of a long meeting, not shown */
    val summary: Boolean = false,
    val maxTokens: Int? = null,
    /** an earlier prompt and its answer, in that order, that this one follows on from */
    val before: List<String> = emptyList(),
    /** colder sampling for an answer that must come out the same each time */
    val temperature: Float? = null,
    /** how far the reading of the prompt is: [done] of [total] tokens (a long transcript takes minutes on a phone) */
    val onRead: ((done: Int, total: Int) -> Unit)? = null,
)

/** The embedding model: pieces of meetings and questions as vectors, for search by meaning. */
interface Embedder {
    /** the length each vector is cut to (EmbeddingGemma was trained so that its first 512 make a vector of their own) */
    val dims: Int
    /** the model is on the phone and can run on it */
    fun ready(): Boolean
    /** what made a vector (the model and the length kept): vectors made otherwise are made again */
    fun model(): String
    /** the model's vectors, one per text, as it gives them (search cuts and normalizes them) */
    suspend fun embed(texts: List<String>): List<FloatArray>
    /** lets the model go now: the notes model needs the memory next */
    suspend fun release() {}
}

/**
 * A model the work needs isn't on the phone yet. The message is a code ("model-missing:<id>") that the screens turn
 * into words and a way to download it.
 */
class MissingModelException(val modelId: String) : Exception("$MISSING_MODEL$modelId") {
    companion object {
        const val MISSING_MODEL = "model-missing:"
    }
}
