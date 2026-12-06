/*
 * The search index of Yogurt's library (app/src/main/library/store.ts and indexer.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55, Copyright (c) 2026 Frigade, MIT License, see NOTICE.md), kept in plain
 * files instead of SQLite, with the word search done here instead of by SQLite's full-text index.
 */
package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.store.MeetingStore
import io.github.ajilis.skyr.core.transcript.Speakers
import io.github.ajilis.skyr.core.transcript.transcriptText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.ln

/** a meeting as search knows it: its pieces of transcript, and who was in it */
@Serializable
data class IndexedMeeting(
    val meetingId: String,
    /** what the pieces were made from (the transcript, title and people): when it changes they are made again */
    val signature: String,
    val title: String,
    val startedAt: Long,
    /** the invited and every name heard speaking */
    val people: List<String>,
    val pieces: List<Piece>,
)

/** about 300 words of transcript (chunkTranscript), kept as its lines so a word found says where it was said */
@Serializable
data class Piece(val startMs: Long, val endMs: Long, val speakers: List<String>, val lines: List<Segment>)

/** a piece of a meeting, ready to search and read */
class Chunk(val key: ChunkKey, val startMs: Long, val endMs: Long, val speakers: List<String>, val lines: List<Segment>) {
    val meetingId: String get() = key.meetingId
    /** "Name: …" lines, as the models read a transcript */
    val text: String by lazy { transcriptText(lines) }
}

/**
 * The search index: every finished meeting's transcript cut into pieces (instant, plain code), and each piece's vector
 * once the embedding model has read it. A cache of the meetings' own files, made again from them whenever they change:
 *
 * ```
 * search/<meeting id>.json   the pieces (IndexedMeeting)
 * search/<meeting id>.vec    their vectors, in order, as far as the model got
 * ```
 */
class Library(private val root: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private class Entry(val info: IndexedMeeting, var model: String?, var vectors: List<FloatArray>) {
        val chunks: List<Chunk> = info.pieces.mapIndexed { n, p -> Chunk(ChunkKey(info.meetingId, n), p.startMs, p.endMs, p.speakers, p.lines) }
        /** each line's words, folded and stemmed, made at the first word search */
        val words: List<List<Set<String>>> by lazy { chunks.map { c -> c.lines.map { l -> tokensOf(l.text).mapTo(HashSet(), ::stem) } } }
    }

    private val entries = HashMap<String, Entry>()
    private val vectorIndex = VectorIndex()
    /** the model whose vectors are in [vectorIndex] */
    private var indexModel: String? = null
    private var loaded = false

    init { root.mkdirs() }

    /**
     * Brings the pieces up to date with the meetings: those new or changed are cut again (their vectors go), those
     * deleted or in the trash are forgotten. Returns the meetings cut again. Cheap when nothing changed: one look at
     * each meeting's transcript file.
     */
    @Synchronized
    fun refresh(store: MeetingStore): List<String> {
        load()
        val meetings = store.list().filter(::searchable)
        val live = meetings.map { it.id }.toSet()
        for (gone in entries.keys - live) forget(gone)
        val changed = mutableListOf<String>()
        for (m in meetings) {
            val stamp = store.transcriptStamp(m.id) ?: continue
            val signature = signatureOf(m, stamp)
            if (entries[m.id]?.info?.signature == signature) continue
            val segments = store.transcript(m.id)
            if (segments.isEmpty()) { forget(m.id); continue }
            val pieces = chunkTranscript(segments)
            // the client and the project count as names: "what did Dupont ask for?" narrows to the client Dupont SA's meetings
            val people = (m.attendees.map { it.name.trim() } + listOfNotNull(m.client, m.project).map { it.trim() } + pieces.flatMap { it.speakers }.filter(::isName))
                .filter { it.isNotEmpty() }.distinct()
            val info = IndexedMeeting(m.id, signature, m.title, m.startedAt ?: m.createdAt, people, pieces)
            write(File(root, "${m.id}.json"), json.encodeToString(IndexedMeeting.serializer(), info).toByteArray())
            File(root, "${m.id}.vec").delete()
            entries[m.id] = Entry(info, null, emptyList())
            vectorIndex.drop(m.id)
            changed += m.id
        }
        return changed
    }

    /** a meeting deleted or put in the trash */
    @Synchronized
    fun forget(meetingId: String) {
        entries.remove(meetingId)
        vectorIndex.drop(meetingId)
        File(root, "$meetingId.json").delete()
        File(root, "$meetingId.vec").delete()
    }

    /** the meetings search covers, newest first */
    @Synchronized
    fun meetings(): List<IndexedMeeting> { load(); return entries.values.map { it.info }.sortedByDescending { it.startedAt } }

    @Synchronized
    fun has(meetingId: String): Boolean { load(); return meetingId in entries }

    @Synchronized
    fun chunk(key: ChunkKey): Chunk? { load(); return entries[key.meetingId]?.chunks?.getOrNull(key.n) }

    /** a meeting's pieces, in order */
    @Synchronized
    fun chunksOf(meetingId: String): List<Chunk> { load(); return entries[meetingId]?.chunks.orEmpty() }

    /** pieces [model] hasn't read yet, newest meetings first, in order within each: (piece, its meeting's title) */
    @Synchronized
    fun unembedded(model: String, limit: Int): List<Pair<Chunk, String>> {
        load()
        val out = mutableListOf<Pair<Chunk, String>>()
        for (e in entries.values.sortedByDescending { it.info.startedAt }) {
            val have = if (e.model == model) e.vectors.size else 0
            for (c in e.chunks.drop(have)) {
                if (out.size == limit) return out
                out += c to e.info.title
            }
        }
        return out
    }

    /**
     * Vectors for pieces of a meeting, from piece [from] on, as [model] made them (cut and normalized). Dropped when the
     * meeting was cut again meanwhile (its pieces are not the ones read).
     */
    @Synchronized
    fun addVectors(meetingId: String, signature: String, model: String, from: Int, vectors: List<FloatArray>) {
        val e = entries[meetingId] ?: return
        if (e.info.signature != signature) return
        val have = if (e.model == model) e.vectors else emptyList()
        if (have.size != from) return
        e.model = model
        e.vectors = have + vectors
        writeVectors(File(root, "$meetingId.vec"), model, e.vectors)
        if (indexModel == model) vectorIndex.set(meetingId, e.vectors.mapIndexed { n, v -> n to v })
    }

    /** the signature a meeting's pieces were made from, to hand back with their vectors */
    @Synchronized
    fun signature(meetingId: String): String? = entries[meetingId]?.info?.signature

    /** how far the vectors are: (pieces read by [model], all pieces) */
    @Synchronized
    fun progress(model: String): Pair<Int, Int> {
        load()
        return entries.values.sumOf { if (it.model == model) it.vectors.size else 0 } to entries.values.sumOf { it.chunks.size }
    }

    /** the [k] pieces closest in meaning to [q] (a question's vector, from [model]) */
    @Synchronized
    fun near(q: FloatArray, model: String, k: Int, within: Set<String>? = null): List<ChunkKey> {
        load()
        if (indexModel != model) {
            vectorIndex.clear()
            for (e in entries.values) if (e.model == model) vectorIndex.set(e.info.meetingId, e.vectors.mapIndexed { n, v -> n to v })
            indexModel = model
        }
        return vectorIndex.top(q, k, within)
    }

    /**
     * Pieces holding any of [words] (wordsOf: folded and stemmed), best match first; one entry a piece. [within]
     * narrows it to those meetings; [lineAt] gets where in each piece its best line starts. Lines are ranked like a
     * full-text index would: the rarer a word, the more it counts.
     */
    @Synchronized
    fun wordHits(words: List<String>, within: Set<String>? = null, limit: Int = 300, lineAt: MutableMap<ChunkKey, Long>? = null): List<ChunkKey> {
        load()
        if (words.isEmpty() || within?.isEmpty() == true) return emptyList()
        val scope = entries.values.filter { within == null || it.info.meetingId in within }
        val df = HashMap<String, Int>()
        var lines = 0
        for (e in scope) for (chunk in e.words) for (line in chunk) {
            lines++
            for (w in words) if (w in line) df[w] = (df[w] ?: 0) + 1
        }
        if (df.isEmpty()) return emptyList()
        val weight = df.mapValues { (_, n) -> ln(1.0 + lines.toDouble() / n) }
        class Hit(val key: ChunkKey, val at: Long, val score: Double, val startedAt: Long)
        val hits = mutableListOf<Hit>()
        for (e in scope) e.words.forEachIndexed { n, chunk ->
            chunk.forEachIndexed { i, line ->
                var s = 0.0
                for ((w, wt) in weight) if (w in line) s += wt
                if (s > 0) hits += Hit(ChunkKey(e.info.meetingId, n), e.chunks[n].lines[i].startMs, s, e.info.startedAt)
            }
        }
        val out = LinkedHashSet<ChunkKey>()
        for (h in hits.sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.startedAt }.thenBy { it.at }).take(limit)) {
            if (out.add(h.key)) lineAt?.set(h.key, h.at)
        }
        return out.toList()
    }

    private fun load() {
        if (loaded) return
        loaded = true
        for (f in root.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()) {
            val info = runCatching { json.decodeFromString(IndexedMeeting.serializer(), f.readText()) }.getOrNull()
            if (info == null) { f.delete(); continue }
            val (model, vectors) = readVectors(File(root, "${info.meetingId}.vec")) ?: (null to emptyList())
            entries[info.meetingId] = Entry(info, model, vectors.take(info.pieces.size))
        }
    }

    private fun write(file: File, bytes: ByteArray) {
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun writeVectors(file: File, model: String, vectors: List<FloatArray>) {
        val dims = vectors.firstOrNull()?.size ?: 0
        val out = ByteArrayOutputStream(16 + model.length + vectors.size * dims * 4)
        DataOutputStream(out).use { d ->
            d.writeInt(MAGIC)
            d.writeUTF(model)
            d.writeInt(dims)
            d.writeInt(vectors.size)
            for (v in vectors) for (x in v) d.writeFloat(x)
        }
        write(file, out.toByteArray())
    }

    private fun readVectors(file: File): Pair<String, List<FloatArray>>? = runCatching {
        if (!file.exists()) return null
        DataInputStream(file.inputStream().buffered()).use { d ->
            check(d.readInt() == MAGIC)
            val model = d.readUTF()
            val dims = d.readInt()
            val count = d.readInt()
            model to List(count) { FloatArray(dims) { d.readFloat() } }
        }
    }.getOrNull()

    companion object {
        private const val MAGIC = 0x534B5631 // "SKV1"

        /** meetings search reads: a transcript that won't change any more, not in the trash */
        fun searchable(m: Meeting) = m.trashedAt == null && m.state != MeetingState.RECORDING && m.state != MeetingState.TRANSCRIBING &&
            m.state != MeetingState.VOICES && m.state != MeetingState.DRAFT

        /** a label that is a person's name: not "Audio", "You", "Them" or "Speaker 2" */
        fun isName(label: String) = label != Speakers.AUDIO && label != "You" && label != "Them" && !label.matches(Regex("Speaker \\d+"))

        fun signatureOf(m: Meeting, transcriptStamp: String): String {
            val text = "$transcriptStamp:${m.title}:${m.startedAt ?: m.createdAt}:${m.attendees.joinToString("|") { it.name }}:${m.client.orEmpty()}|${m.project.orEmpty()}"
            return MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }
}
