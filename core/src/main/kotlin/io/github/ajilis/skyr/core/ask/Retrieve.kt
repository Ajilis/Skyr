/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/library/retrieve.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 * Not ported: respelling with the person's vocabulary (Skyr has none yet).
 */
package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.engine.Embedder
import io.github.ajilis.skyr.core.store.MeetingStore
import kotlinx.coroutines.CancellationException
import java.time.ZoneId

/** pieces given to the model for a "find" question */
const val FIND_CHUNKS = 12
/** meetings whose notes go to the model for an "across" question (newest first when dated, best first otherwise) */
const val ACROSS_MEETINGS = 12
private const val UNDATED_MEETINGS = 8
/** meetings given for an "overview" question (how one went), best first, each with its notes and best pieces */
const val OVERVIEW_MEETINGS = 3
private const val OVERVIEW_CHUNKS = 4
/** each search's list before fusing */
private const val EACH = 50

data class Retrieved(val kind: Kind, val filters: Filters, val items: List<Item>)

/**
 * What to answer from, for a question across meetings: dates and people (and a scope) narrow the meetings; then words
 * (the word search) and meaning (the embedding model, once it is on the phone) each rank pieces, fused by reciprocal
 * rank. A "find" question gets the best pieces; an "across" one each matching meeting's notes; an "overview" one (how a
 * meeting went) the few best meetings, each with its notes and best pieces.
 */
class Retriever(
    private val store: MeetingStore,
    private val library: Library,
    private val embedder: Embedder?,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /**
     * A name or title in the question narrows the search only when every other word asked about that the meetings hold
     * is in the narrowed meetings too: read wrongly, it then can't hide the meeting with the answer.
     * [said]: the names that matched, whose own words don't count.
     */
    fun narrows(said: List<String>, rest: String, ids: Set<String>): Boolean {
        val own = said.flatMap(::wordsOf).toSet()
        return wordsOf(rest).filter { it !in own }.all { w -> library.wordHits(listOf(w), null, 1).isEmpty() || library.wordHits(listOf(w), ids, 1).isNotEmpty() }
    }

    /**
     * [context]: the question before, so a follow-up ("and the price?") is searched for what it follows on from.
     * [follow]: the meetings the answer before used, searched instead of all when the question narrows nothing itself.
     * [scope]: only these meetings.
     */
    suspend fun retrieve(question: String, now: Long, scope: List<String>? = null, context: String? = null, follow: List<String>? = null): Retrieved {
        var meetings = library.meetings()
        if (scope != null) { val s = scope.toSet(); meetings = meetings.filter { it.meetingId in s } }
        val attendees = store.list().associate { m -> m.id to m.attendees.map { it.name.trim() }.filter { it.isNotEmpty() } }
        fun whoOf(m: IndexedMeeting) = (attendees[m.meetingId].orEmpty() + m.people).toSet()
        var filters = parseFilters(question, meetings.flatMap(::whoOf).distinct(), now, zone())
        if (filters.from != null) meetings = meetings.filter { it.startedAt >= filters.from!! && it.startedAt < filters.to!! }
        if (filters.people.isNotEmpty()) {
            // all the people named; any of them when no meeting has them all
            val all = meetings.filter { m -> filters.people.all { it in whoOf(m) } }
            val theirs = all.ifEmpty { meetings.filter { m -> filters.people.any { it in whoOf(m) } } }
            if (narrows(filters.people, filters.rest, theirs.map { it.meetingId }.toSet())) meetings = theirs
            else filters = filters.copy(people = emptyList())
        }
        // "how did you think it went?" is about the meeting just discussed, unless its words are found only elsewhere
        var followed = false
        if (scope == null && filters.from == null && filters.people.isEmpty() && !follow.isNullOrEmpty()) {
            val before = follow.toSet()
            val kept = meetings.filter { it.meetingId in before }
            val hits = library.wordHits(wordsOf(filters.rest), null, EACH).map { it.meetingId }
            if (kept.isNotEmpty() && (hits.isEmpty() || hits.any { it in before })) { meetings = kept; followed = true }
        }
        val narrowed = scope != null || filters.from != null || filters.people.isNotEmpty() || followed
        val ids = meetings.map { it.meetingId }
        val byId = meetings.associateBy { it.meetingId }
        var kind = questionKind(question, filters)
        // how "it" went needs to know which meeting: with nothing narrowing them, search like any question
        if (kind == Kind.OVERVIEW && !narrowed) kind = Kind.FIND
        if (meetings.isEmpty()) return Retrieved(kind, filters, emptyList())

        val within = if (narrowed) ids.toSet() else null
        val lineAt = HashMap<ChunkKey, Long>()
        val words = library.wordHits(wordsOf(filters.rest), within, 300, lineAt).take(EACH)
        val near = nearest(if (context != null) "$context\n$question" else question, within)
        var ranked = fuse(listOf(words, near)).mapNotNull(library::chunk).filter { it.meetingId in byId }
        // questions about a speaker: their own words first
        if (filters.people.isNotEmpty()) {
            val (theirs, others) = ranked.partition { c -> c.speakers.any { it in filters.people } }
            ranked = theirs + others
        }
        // narrowed to a few meetings and nothing matched the words: what was said in them
        if (ranked.isEmpty() && narrowed) ranked = ids.take(FIND_CHUNKS).flatMap(library::chunksOf).take(FIND_CHUNKS)

        fun chunkItem(c: Chunk): Item {
            val m = byId.getValue(c.meetingId)
            return Item(c.meetingId, m.title, m.startedAt, lineAt[c.key] ?: c.startMs, c.text, c.startMs, c.endMs)
        }
        fun notesItem(id: String): Item? {
            val m = byId.getValue(id)
            return notesOf(id)?.let { Item(id, m.title, m.startedAt, null, it) }
        }

        when (kind) {
            Kind.OVERVIEW -> {
                // a judgement of the whole meeting: its notes say what it came to, its best pieces how it was said
                val order = (ranked.map { it.meetingId } + ids).distinct().take(OVERVIEW_MEETINGS)
                val items = order.flatMap { id ->
                    val best = ranked.filter { it.meetingId == id }
                    val chunks = (best + library.chunksOf(id).filter { c -> best.none { it.key == c.key } }).take(OVERVIEW_CHUNKS)
                    listOfNotNull(notesItem(id)) + chunks.map(::chunkItem)
                }
                return Retrieved(kind, filters, items)
            }
            Kind.FIND -> {
                val items = ranked.take(FIND_CHUNKS).map(::chunkItem).toMutableList()
                // a meeting asked about by name with nothing found in its transcript: its notes
                if (scope != null) for (id in ids) {
                    if (items.size >= FIND_CHUNKS) break
                    if (items.none { it.meetingId == id }) notesItem(id)?.let { items += it }
                }
                return Retrieved(kind, filters, items.take(FIND_CHUNKS))
            }
            Kind.ACROSS -> {
                // dated or narrowed: every matching meeting newest first; otherwise the best matches, or the latest
                val order = when {
                    narrowed -> ids.take(ACROSS_MEETINGS)
                    words.isEmpty() -> ids.take(UNDATED_MEETINGS)
                    else -> (ranked.map { it.meetingId } + ids).distinct().take(UNDATED_MEETINGS)
                }
                val items = order.mapNotNull { id ->
                    notesItem(id) ?: (ranked.firstOrNull { it.meetingId == id } ?: library.chunksOf(id).firstOrNull())?.let(::chunkItem)
                }.filter { it.text.isNotBlank() }
                return Retrieved(kind, filters, items)
            }
        }
    }

    /** the pieces closest in meaning, when the embedding model is on the phone; none when it isn't or fails */
    private suspend fun nearest(text: String, within: Set<String>?): List<ChunkKey> {
        val e = embedder ?: return emptyList()
        if (!e.ready()) return emptyList()
        return try {
            val q = toVector(e.embed(listOf(queryText(text))).single(), e.dims)
            // the notes model answers next: it needs the memory more than the next question needs a quick start
            e.release()
            library.near(q, e.model(), EACH, within)
        } catch (c: CancellationException) {
            throw c
        } catch (x: Exception) {
            emptyList()
        }
    }

    /** what sums a meeting up: the notes the model wrote, else its first document, else what the person typed */
    fun notesOf(id: String): String? {
        val notes = store.notes(id)
        notes.enhanced?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        store.get(id)?.documents?.firstNotNullOfOrNull { d -> store.document(id, d.template)?.trim()?.takeIf { it.isNotEmpty() } }?.let { return it }
        return notes.mine.trim().takeIf { it.isNotEmpty() }
    }
}
