package io.github.ajilis.skyr.llm

import android.util.Log
import io.github.ajilis.skyr.core.engine.CpuFeatures

/** Follows a call to the model: its reading of the prompt, then the answer as it is written. */
interface TokenSink {
    /** [done] of the prompt's [total] tokens to read are read (the part already in the context isn't counted) */
    fun onRead(done: Int, total: Int)

    /** the answer as it is written: whole UTF-8 characters, possibly control tags (ControlText removes them) */
    fun onText(text: ByteArray)
}

/**
 * The functions of libskyr_llm.so (src/main/cpp/llm.cpp): llama.cpp running the notes model. Built for ARMv8.2
 * processors only (CMakeLists.txt): elsewhere [available] is false and meetings get their transcript without notes.
 * The JNI names are derived from this object's package, name and functions: rename one side, rename the other.
 */
object NativeLlm {
    val available: Boolean = CpuFeatures.armv82 && try {
        System.loadLibrary("skyr_llm")
        setUpLogging()
        true
    } catch (e: UnsatisfiedLinkError) {
        Log.w("SkyrLlm", "no notes library for this processor", e)
        false
    }

    external fun setUpLogging()
    external fun systemInfo(): String

    /** a flag the engine reads while it runs: raise it to stop it */
    external fun newAbort(): Long
    external fun raiseAbort(abort: Long)
    external fun freeAbort(abort: Long)

    /** 0 when the model can't be loaded, or its context doesn't fit in memory */
    external fun load(modelPath: String, contextSize: Int, threads: Int): Long
    external fun free(handle: Long)
    /** the model file's general.architecture: "gemma4", "qwen3"… */
    external fun architecture(handle: Long): String
    /** the context the model was given, in tokens */
    external fun contextSize(handle: Long): Int
    /** tokens in a UTF-8 text, as words */
    external fun count(handle: Long, text: ByteArray): Int

    /**
     * The answer to a prompt made of [parts] (UTF-8; [special]: the format's markers), as UTF-8; null when stopped
     * through [abort]. Throws IllegalStateException when the model fails or the prompt doesn't fit.
     */
    external fun generate(
        handle: Long,
        abort: Long,
        parts: Array<ByteArray>,
        special: BooleanArray,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        minP: Float,
        repeatLastN: Int,
        repeatPenalty: Float,
        presencePenalty: Float,
        sink: TokenSink,
    ): ByteArray?

    /** the embedding model (EmbeddingGemma); 0 when it can't be loaded */
    external fun loadEmbedder(modelPath: String, contextSize: Int, threads: Int): Long
    external fun freeEmbedder(handle: Long)
    /** the length of each vector it gives */
    external fun embedderDims(handle: Long): Int
    /**
     * The vectors of [texts] (UTF-8), one after the other ([embedderDims] floats each), as the model gives them; null
     * when stopped through [abort]. Throws IllegalStateException when the model fails.
     */
    external fun embed(handle: Long, abort: Long, texts: Array<ByteArray>): FloatArray?
}
