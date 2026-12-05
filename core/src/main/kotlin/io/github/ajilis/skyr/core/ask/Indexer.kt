/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/library/indexer.ts and embedder.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 */
package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.engine.Embedder
import io.github.ajilis.skyr.core.store.MeetingStore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Keeps the search index in step with the meetings: those new or changed are cut into pieces again (plain code,
 * instant), then pieces without a vector are read by the embedding model, newest meetings first. Run after notes are
 * written, at launch, after an import and when the embedding model lands. A stop ends it between batches.
 */
class Indexer(
    private val store: MeetingStore,
    private val library: Library,
    private val embedder: Embedder?,
) {
    /** one pass; [onProgress] gets (pieces read, all pieces) as the vectors come */
    suspend fun pass(onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        library.refresh(store)
        val e = embedder ?: return
        if (!e.ready()) return
        val model = e.model()
        while (true) {
            currentCoroutineContext().ensureActive()
            val todo = library.unembedded(model, BATCH)
            if (todo.isEmpty()) return
            val before = library.progress(model).first
            // each meeting's pieces in the batch, with the signature they were cut from
            val groups = todo.groupBy { it.first.meetingId }.map { (id, pieces) -> Triple(id, library.signature(id), pieces) }
            val vectors = e.embed(todo.map { (chunk, title) -> docText(title, chunk.text.take(MAX_CHARS)) }).map { toVector(it, e.dims) }
            var at = 0
            for ((id, signature, pieces) in groups) {
                val mine = vectors.subList(at, at + pieces.size)
                at += pieces.size
                // pieces cut again meanwhile (a changed meeting) are not the ones read: nothing is kept
                if (signature != null) library.addVectors(id, signature, model, pieces.first().first.key.n, mine)
            }
            val (done, all) = library.progress(model)
            onProgress(done, all)
            // nothing kept (the meetings all changed meanwhile): the next pass starts from their new pieces
            if (done <= before) return
        }
    }

    companion object {
        /** pieces read per step: a stop waits for one batch at most */
        const val BATCH = 8
        /** a piece is about 300 words; anything longer is cut well inside the model's 2,048 tokens */
        const val MAX_CHARS = 6000
    }
}
