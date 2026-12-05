package io.github.ajilis.skyr.llm

import android.util.Log
import io.github.ajilis.skyr.core.catalog.ModelDownloader
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.engine.ChatFormat
import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.ControlText
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.engine.MissingModelException
import io.github.ajilis.skyr.core.engine.Sampling
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The notes model on the phone, with llama.cpp: the model the phone's memory allows (ModelPicker, or the one picked in
 * Settings), loaded when the notes need it and let go [IDLE_MS] after the last use, so the memory goes back to the
 * phone between meetings. One call at a time: the context keeps what it last read, and the next prompt that starts
 * the same way (the title after the notes) only reads what is new.
 */
class LocalLlm(
    private val models: ModelDownloader,
    /** the notes model to use now */
    private val model: () -> ModelEntry,
    /** the context to give it, in tokens, before the model's own limit */
    private val contextFor: (ModelEntry) -> Int,
    private val threads: Int = defaultThreads(),
) : Llm {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loaded: Loaded? = null
    private var idle: Job? = null

    private class Loaded(val model: ModelEntry, val handle: Long, val architecture: String, val contextSize: Int)

    /** what the notes code plans with, before the model is loaded: the context it will get */
    override val contextSize: Int
        get() = loaded?.contextSize ?: model().let { m -> m.contextMax?.let { minOf(it, contextFor(m)) } ?: contextFor(m) }

    override fun modelName(): String = model().name

    /** Qwen3 1.7B (chat score 3 in Yogurt's catalog): its notes prompt leaves out what it would copy */
    override fun isSmall(): Boolean = (model().chatScore ?: Int.MAX_VALUE) <= 3

    override suspend fun count(texts: List<String>): List<Int> = use { m ->
        texts.map { NativeLlm.count(m.handle, it.toByteArray(Charsets.UTF_8)) }
    }

    override suspend fun chat(prompt: String, onToken: (String) -> Unit, options: ChatOptions): String = use { m ->
        val parts = ChatFormat.parts(m.architecture, options.before + prompt)
        val sampling = Sampling.forArchitecture(m.architecture).let { s -> options.temperature?.let { s.copy(temperature = it) } ?: s }
        val stream = ControlText.Stream()
        val sink = TokenSink { bytes ->
            val shown = stream.push(String(bytes, Charsets.UTF_8))
            if (shown.isNotEmpty()) onToken(shown)
        }
        val answer = stoppable { abort ->
            NativeLlm.generate(
                m.handle, abort,
                parts.map { it.text.toByteArray(Charsets.UTF_8) }.toTypedArray(),
                parts.map { it.special }.toBooleanArray(),
                options.maxTokens ?: m.contextSize,
                sampling.temperature, sampling.topP, sampling.topK, sampling.minP,
                sampling.repeatLastN, sampling.repeatPenalty, sampling.presencePenalty,
                sink,
            )
        }
        // null: stopped through the abort flag, which only a cancellation raises
        currentCoroutineContext().ensureActive()
        val rest = stream.end()
        if (rest.isNotEmpty()) onToken(rest)
        ControlText.cleanAnswer(String(answer ?: ByteArray(0), Charsets.UTF_8))
    }

    /** Lets the model go now (the memory goes back to the phone). */
    suspend fun release() = lock.withLock { unload() }

    /** Runs [block] with the right model loaded, alone; the model stays [IDLE_MS] after. */
    private suspend fun <T> use(block: suspend (Loaded) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            idle?.cancel()
            try {
                block(ensureLoaded())
            } finally {
                idle = scope.launch {
                    delay(IDLE_MS)
                    lock.withLock { unload() }
                }
            }
        }
    }

    private fun ensureLoaded(): Loaded {
        val wanted = model()
        loaded?.let { if (it.model.id == wanted.id) return it }
        unload()
        // first: on a phone that can't run it, downloading the model wouldn't help
        check(NativeLlm.available) { UNAVAILABLE }
        if (!models.isReady(wanted)) throw MissingModelException(wanted.id)
        val context = wanted.contextMax?.let { minOf(it, contextFor(wanted)) } ?: contextFor(wanted)
        val started = System.nanoTime()
        val handle = NativeLlm.load(models.fileFor(wanted).absolutePath, context, threads)
        check(handle != 0L) { "the notes model ${wanted.name} could not be loaded" }
        return Loaded(wanted, handle, NativeLlm.architecture(handle), NativeLlm.contextSize(handle)).also {
            Log.i(TAG, "loaded ${wanted.id} (${it.architecture}), context ${it.contextSize}, ${threads} threads, in ${(System.nanoTime() - started) / 1_000_000} ms")
            loaded = it
        }
    }

    private fun unload() {
        loaded?.let {
            NativeLlm.free(it.handle)
            Log.i(TAG, "let go of ${it.model.id}")
        }
        loaded = null
    }

    /**
     * Runs one blocking native call; if the coroutine is cancelled meanwhile, the abort flag stops the engine at its
     * next step. The flag is freed only once the native call has returned.
     */
    private suspend fun <T> stoppable(block: (abort: Long) -> T): T {
        val abort = NativeLlm.newAbort()
        try {
            return coroutineScope {
                // runs on another thread of the IO pool while this one is inside native code
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { NativeLlm.raiseAbort(abort) }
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
            NativeLlm.freeAbort(abort)
        }
    }

    companion object {
        /** the error a meeting gets on a phone the notes library can't run on (before ARMv8.2) */
        const val UNAVAILABLE = "notes-unavailable"
        private const val TAG = "SkyrLlm"
        /** a minute and a half: long enough for the title and the next steps after the notes */
        const val IDLE_MS = 90_000L

        /** the big cores of a typical phone; more threads than that only fight over the little ones */
        fun defaultThreads() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    }
}
