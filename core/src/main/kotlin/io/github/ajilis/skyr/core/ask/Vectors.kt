/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/library/vectors.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 */
package io.github.ajilis.skyr.core.ask

import kotlin.math.sqrt

/**
 * Meaning search: the embedding model's vectors, cut to the length kept and made unit length, so closeness is a dot
 * product. All of them are held in memory, a packed array per meeting, and searched by brute force: a thousand hours of
 * meetings is about 30,000 pieces, a few milliseconds.
 */

/** EmbeddingGemma's prompt for a question */
fun queryText(q: String) = "task: search result | query: $q"

/** and for a piece of a meeting */
fun docText(title: String, text: String) = "title: ${title.trim().ifEmpty { "none" }} | text: $text"

/** the first [dims] (a smaller embedding of their own, by how EmbeddingGemma was trained), at unit length */
fun toVector(raw: FloatArray, dims: Int): FloatArray {
    val v = raw.copyOf(minOf(dims, raw.size))
    var n = 0.0
    for (x in v) n += x * x
    val norm = sqrt(n).toFloat().takeIf { it > 0f } ?: 1f
    for (i in v.indices) v[i] /= norm
    return v
}

/** one piece of a meeting: its place in the meeting's list of pieces */
data class ChunkKey(val meetingId: String, val n: Int)

class VectorIndex {
    private class Packed(val ids: IntArray, val data: FloatArray, val dims: Int)
    private val meetings = HashMap<String, Packed>()

    @Synchronized fun has(meetingId: String) = meetingId in meetings

    /** a meeting's vectors, all of them (replacing what was there): (piece number, vector) */
    @Synchronized fun set(meetingId: String, rows: List<Pair<Int, FloatArray>>) {
        if (rows.isEmpty()) { meetings.remove(meetingId); return }
        val dims = rows[0].second.size
        val data = FloatArray(rows.size * dims)
        rows.forEachIndexed { i, (_, v) -> v.copyInto(data, i * dims, 0, minOf(dims, v.size)) }
        meetings[meetingId] = Packed(IntArray(rows.size) { rows[it].first }, data, dims)
    }

    @Synchronized fun drop(meetingId: String) { meetings.remove(meetingId) }
    @Synchronized fun clear() = meetings.clear()

    /** the [k] pieces closest to [q], closest first; [within]: only those meetings */
    @Synchronized fun top(q: FloatArray, k: Int, within: Set<String>? = null): List<ChunkKey> {
        val best = ArrayList<Pair<ChunkKey, Float>>(k + 1)
        for ((meetingId, p) in meetings) {
            if (within != null && meetingId !in within) continue
            val d = minOf(p.dims, q.size)
            for (i in p.ids.indices) {
                var s = 0f
                val o = i * p.dims
                for (j in 0 until d) s += p.data[o + j] * q[j]
                if (best.size < k || s > best.last().second) {
                    // keep the list sorted: put this one in its place, drop the worst past k
                    var at = best.size
                    while (at > 0 && best[at - 1].second < s) at--
                    best.add(at, ChunkKey(meetingId, p.ids[i]) to s)
                    if (best.size > k) best.removeAt(best.size - 1)
                }
            }
        }
        return best.map { it.first }
    }
}

/** reciprocal rank fusion: each list adds 1 / (60 + rank); ties keep the order first seen */
fun <T> fuse(lists: List<List<T>>, k: Int = 60): List<T> {
    val score = LinkedHashMap<T, Double>()
    for (list in lists) list.forEachIndexed { rank, id -> score[id] = (score[id] ?: 0.0) + 1.0 / (k + rank + 1) }
    return score.entries.sortedByDescending { it.value }.map { it.key }
}
