package io.github.ajilis.skyr.llm

import android.util.Log
import io.github.ajilis.skyr.core.catalog.ModelDownloader
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.engine.Embedder
import io.github.ajilis.skyr.core.engine.MissingModelException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The embedding model on the phone (EmbeddingGemma 300M, a third of a GB): reads pieces of meetings and questions as
 * vectors, for search by meaning. Loaded when search needs it, let go [IDLE_MS] after. Optional: without it, search
 * and Ask go by words alone.
 */
class LocalEmbedder(
    private val models: ModelDownloader,
    private val entry: ModelEntry,
    private val threads: Int = defaultThreads(),
) : Embedder {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var handle = 0L
    private var nativeDims = 0
    private var idle: Job? = null

    override val dims: Int = entry.dims ?: DEFAULT_DIMS

    override fun ready(): Boolean = NativeLlm.available && models.isReady(entry)

    override fun model(): String = "${entry.id}@$dims"

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        if (texts.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            lock.withLock {
                idle?.cancel()
                try {
                    ensureLoaded()
                    val raw = stoppable { abort -> NativeLlm.embed(handle, abort, texts.map { it.toByteArray(Charsets.UTF_8) }.toTypedArray()) }
                    currentCoroutineContext().ensureActive()
                    checkNotNull(raw) { "the embedding model stopped" }
                    List(texts.size) { k -> raw.copyOfRange(k * nativeDims, (k + 1) * nativeDims) }
                } finally {
                    idle = scope.launch {
                        delay(IDLE_MS)
                        lock.withLock { unload() }
                    }
                }
            }
        }
    }

    /** Lets the model go now. */
    override suspend fun release() = lock.withLock { unload() }

    private fun ensureLoaded() {
        if (handle != 0L) return
        check(NativeLlm.available) { LocalLlm.UNAVAILABLE }
        if (!models.isReady(entry)) throw MissingModelException(entry.id)
        val started = System.nanoTime()
        handle = NativeLlm.loadEmbedder(models.fileFor(entry).absolutePath, CONTEXT, threads)
        check(handle != 0L) { "the embedding model ${entry.name} could not be loaded" }
        nativeDims = NativeLlm.embedderDims(handle)
        Log.i(TAG, "loaded ${entry.id}, $nativeDims dims, in ${(System.nanoTime() - started) / 1_000_000} ms")
    }

    private fun unload() {
        if (handle == 0L) return
        NativeLlm.freeEmbedder(handle)
        handle = 0L
        Log.i(TAG, "let go of ${entry.id}")
    }

    companion object {
        private const val TAG = "SkyrEmbed"
        /** EmbeddingGemma's own limit: a piece of meeting (about 300 words) fits with room to spare */
        const val CONTEXT = 2048
        const val DEFAULT_DIMS = 768
        /** a minute: a search, then the questions that follow it */
        const val IDLE_MS = 60_000L
    }
}
