package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.store.MeetingStore

/** where in a meeting a search found its words */
/** where a search found its words: [DETAILS] is the client, project, place and tags */
enum class Where { TITLE, DETAILS, DOCUMENT, NOTES, TRANSCRIPT }

/**
 * A meeting a search found: [snippet] is the line it was found on (shortened around the words), [atMs] where in the
 * transcript, [template] which document.
 */
data class SearchHit(
    val meeting: Meeting,
    val where: Where,
    val snippet: String,
    val atMs: Long? = null,
    val template: String? = null,
    /** the words searched, folded, for the screen to mark them */
    val words: List<String>,
)

/**
 * The search box over the meetings list: every word typed must be found somewhere in a meeting (its title, its
 * documents, the person's notes, its transcript), accents and plurals aside, the last word as the start of a word while
 * it is being typed. Meetings with the words in their title come first, then in their documents, then in what was said;
 * newer first among equals. Words only: meaning is for Ask.
 */
class MeetingSearch(private val store: MeetingStore, private val library: Library) {

    fun search(query: String, limit: Int = 50): List<SearchHit> {
        val typed = tokensOf(query)
        if (typed.isEmpty()) return emptyList()
        val typing = !query.last().isWhitespace() && query.last().isLetterOrDigit()
        // the common words go, unless the search is only them
        val meaningful = typed.filter { it !in STOP && it.length > 1 }
        val words = (meaningful.ifEmpty { typed }).distinct()
        val prefix = if (typing) words.lastOrNull()?.takeIf { it == typed.last() } else null
        val wanted = words.map { if (it == prefix) it else stem(it) }

        fun matches(text: String): Set<String> {
            val tokens = tokensOf(text)
            if (tokens.isEmpty()) return emptySet()
            val stems = tokens.mapTo(HashSet(), ::stem)
            return wanted.filterTo(HashSet()) { w -> if (w == prefix) stem(w) in stems || tokens.any { it.startsWith(w) } else w in stems }
        }

        library.refresh(store)
        val hits = mutableListOf<Pair<SearchHit, Int>>()
        for (m in store.list()) {
            val found = HashSet<String>()
            var best: SearchHit? = null
            var bestRank = Int.MAX_VALUE
            var bestCount = 0
            fun consider(where: Where, line: String, rank: Int, atMs: Long? = null, template: String? = null) {
                val got = matches(line)
                if (got.isEmpty()) return
                found += got
                if (got.size > bestCount || (got.size == bestCount && rank < bestRank)) {
                    best = SearchHit(m, where, snippet(line, got), atMs, template, wanted)
                    bestRank = rank; bestCount = got.size
                }
            }
            consider(Where.TITLE, m.title, 0)
            // "Dupont" finds the meetings with the client Dupont SA, "terrain" those tagged Terrain
            consider(Where.DETAILS, (listOfNotNull(m.client, m.project, m.place) + m.tags).filter { it.isNotBlank() }.joinToString(" · "), 0)
            for (d in m.documents) store.document(m.id, d.template)?.lines()?.forEach { consider(Where.DOCUMENT, it, 1, template = d.template) }
            store.notes(m.id).enhanced?.lines()?.forEach { consider(Where.DOCUMENT, it, 1, template = NOTES_TEMPLATE) }
            store.notes(m.id).mine.lines().forEach { consider(Where.NOTES, it, 2) }
            val lines = library.chunksOf(m.id).flatMap { it.lines }.ifEmpty { if (Library.searchable(m)) emptyList() else store.transcript(m.id) }
            for (l in lines) consider(Where.TRANSCRIPT, l.text, 3, atMs = l.startMs)
            if (found.size == wanted.size) best?.let { hits += it to bestRank }
        }
        return hits.sortedWith(compareBy<Pair<SearchHit, Int>> { it.second }.thenByDescending { it.first.meeting.startedAt ?: it.first.meeting.createdAt })
            .take(limit).map { it.first }
    }

    companion object {
        /** the notes document's template id (Templates.NOTES) */
        const val NOTES_TEMPLATE = "notes"
        private const val SNIPPET = 140

        /** the line, shortened around its first word found, Markdown marks aside */
        fun snippet(line: String, words: Set<String>): String {
            val clean = line.replace(Regex("^\\s*(?:#+|[-*]|\\d+\\.|\\|)\\s*"), "").replace("**", "").replace("|", " ").trim()
            if (clean.length <= SNIPPET) return clean
            val folded = fold(clean)
            val at = words.mapNotNull { w -> Regex("(?<![\\p{L}\\p{N}])${Regex.escape(w)}").find(folded)?.range?.first }.minOrNull() ?: 0
            val start = (at - SNIPPET / 3).coerceAtLeast(0).let { s -> if (s == 0) 0 else clean.indexOf(' ', s).takeIf { it in s until at } ?.plus(1) ?: s }
            val end = (start + SNIPPET).coerceAtMost(clean.length).let { e -> if (e == clean.length) e else clean.lastIndexOf(' ', e).takeIf { it > at } ?: e }
            return (if (start > 0) "…" else "") + clean.substring(start, end).trim() + (if (end < clean.length) "…" else "")
        }
    }
}
