package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.Embedder
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Person
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.notes.roughTokens
import io.github.ajilis.skyr.core.store.MeetingStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

/** the search index, search, and Ask, over meetings saved as files (needs JSON: runs on CI) */
class AskLibraryTest {
    private val dir = Files.createTempDirectory("skyr-ask").toFile()
    private val store = MeetingStore(dir.resolve("meetings"))
    private val library = Library(dir.resolve("search"))
    private val conversations = Conversations(dir.resolve("ask"))
    private val zone = ZoneId.of("Europe/Paris")
    private fun day(m: Int, d: Int) = LocalDate.of(2026, m, d).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
    private val now = day(12, 5)

    private fun meeting(title: String, at: Long, vararg lines: String, people: List<String> = emptyList(), notes: String? = null): String {
        val m = store.create(title)
        store.update(m.id) { it.copy(startedAt = at, endedAt = at + 600_000, state = MeetingState.READY, attendees = people.map { Person(it) }) }
        store.setTranscript(m.id, lines.mapIndexed { i, t -> Segment(i * 10_000L, i * 10_000L + 9_000, t) })
        notes?.let { store.setEnhancedNotes(m.id, it) }
        return m.id
    }

    /** words hashed into a few dimensions: texts sharing words are close */
    private class WordsEmbedder : Embedder {
        val calls = mutableListOf<List<String>>()
        override val dims = 32
        override fun ready() = true
        override fun model() = "words@32"
        override suspend fun embed(texts: List<String>): List<FloatArray> {
            calls += texts
            return texts.map { t -> FloatArray(64).also { v -> wordsOf(t.substringAfter("text: ").substringAfter("query: ")).forEach { w -> v[Math.floorMod(w.hashCode(), 32)] += 1f } } }
        }
    }

    /** answers citing the first source, word by word, and remembers its prompts */
    private class CitingLlm : Llm {
        val prompts = mutableListOf<String>()
        override val contextSize = 8192
        override suspend fun count(texts: List<String>) = texts.map { roughTokens(it) }
        override suspend fun chat(prompt: String, onToken: (String) -> Unit, options: ChatOptions): String {
            prompts += prompt
            val answer = "D'après les extraits, le devis de la toiture est **validé** [1][1]."
            answer.split(" ").forEachIndexed { i, w -> onToken(if (i == 0) w else " $w") }
            return answer
        }
    }

    @Test fun `meetings are cut into pieces once, again when they change, forgotten when trashed`() {
        val a = meeting("Toiture", day(12, 1), "Le devis de la toiture est validé.", "On passe au budget.")
        assertEquals(listOf(a), library.refresh(store))
        assertEquals(emptyList<String>(), library.refresh(store))
        assertEquals(1, library.chunksOf(a).size)
        assertTrue(library.chunksOf(a)[0].text.startsWith("Audio: Le devis"))
        Thread.sleep(20)
        store.setTranscript(a, listOf(Segment(0, 1000, "Autre chose entièrement.")))
        // the file's time may not have moved within the same millisecond: the size did
        assertEquals(listOf(a), library.refresh(store))
        store.trash(a)
        library.refresh(store)
        assertFalse(library.has(a))
        // a fresh Library reads the same files
        val b = meeting("Budget", day(12, 2), "Le budget 2027 est voté.")
        library.refresh(store)
        assertTrue(Library(dir.resolve("search")).has(b))
    }

    @Test fun `words are found with accents and plurals aside, and where they were said`() {
        val a = meeting("Toiture", day(12, 1), "Bonjour à tous.", "Les devis de toitures sont arrivés.", "Au revoir.")
        meeting("Budget", day(12, 2), "Le budget 2027 est voté.")
        library.refresh(store)
        val at = HashMap<ChunkKey, Long>()
        val hits = library.wordHits(wordsOf("le devis de la toiture"), lineAt = at)
        assertEquals(listOf(ChunkKey(a, 0)), hits)
        assertEquals(10_000L, at[ChunkKey(a, 0)])
        assertEquals(emptyList<ChunkKey>(), library.wordHits(wordsOf("piscine")))
    }

    @Test fun `the indexer reads every piece once, and search by meaning finds them`() = runTest {
        val a = meeting("Toiture", day(12, 1), "Le devis de la toiture est validé.")
        val b = meeting("Budget", day(12, 2), "Le budget 2027 est voté.")
        val embedder = WordsEmbedder()
        val indexer = Indexer(store, library, embedder)
        indexer.pass()
        assertEquals(2 to 2, library.progress(embedder.model()))
        indexer.pass()
        assertEquals(1, embedder.calls.size)
        assertTrue(embedder.calls[0].all { it.startsWith("title: ") })
        val q = toVector(embedder.embed(listOf(queryText("budget voté"))).single(), embedder.dims)
        assertEquals(ChunkKey(b, 0), library.near(q, embedder.model(), 2).first())
        assertTrue(library.near(q, embedder.model(), 2, setOf(a)).all { it.meetingId == a })
    }

    @Test fun `retrieve narrows by date and names, and gathers notes for decisions`() = runTest {
        val roof = meeting("Toiture", day(12, 1), "Le devis de la toiture est validé.", people = listOf("Claire Martin"), notes = "## Décisions\n- Devis validé")
        val budget = meeting("Budget", day(11, 3), "Le budget 2027 est voté.", notes = "## Décisions\n- Budget voté")
        library.refresh(store)
        val r = Retriever(store, library, null) { zone }
        val found = r.retrieve("Qu'a dit Claire sur le devis ?", now)
        assertEquals(Kind.FIND, found.kind)
        assertEquals(listOf(roof), found.items.map { it.meetingId }.distinct())
        val lastMonth = r.retrieve("Quelles décisions le mois dernier ?", now)
        assertEquals(Kind.ACROSS, lastMonth.kind)
        assertEquals(listOf(budget), lastMonth.items.map { it.meetingId })
        assertEquals(null, lastMonth.items.single().atMs)
        assertTrue(lastMonth.items.single().text.contains("Budget voté"))
    }

    @Test fun `Ask across meetings cites its sources, tidied, and saves the turn`() = runTest {
        meeting("Toiture", day(12, 1), "Le devis de la toiture est validé.")
        meeting("Budget", day(12, 2), "Le budget 2027 est voté.")
        library.refresh(store)
        val llm = CitingLlm()
        val asker = Asker(store, Retriever(store, library, null) { zone }, llm, conversations, { now }) { zone }
        val c = conversations.create()
        val seen = mutableListOf<AskProgress>()
        val saved = asker.ask(c.id, "Où en est le devis de la toiture ?") { seen += it }
        val turn = saved.turns.single()
        assertEquals("Le devis de la toiture est **validé** [1].", turn.answer)
        assertEquals("Toiture", turn.sources.single().title)
        assertEquals("Où en est le devis de la toiture ?", saved.title)
        assertTrue(llm.prompts.single().contains("[1] 0:00 into the meeting"))
        assertEquals(AskStep.SEARCHING, seen.first().step)
        // the opening waited while it streamed and never showed
        assertTrue(seen.none { it.answer.startsWith("D'après") })
        // a second question carries the first one along
        asker.ask(c.id, "Et le budget ?")
        assertTrue(llm.prompts.last().contains("<asked>\nOù en est le devis de la toiture ?\n</asked>"))
    }

    @Test fun `Ask about one meeting reads its transcript like the notes prompt`() = runTest {
        val a = meeting("Toiture", day(12, 1), "Le devis de la toiture est validé.", notes = "## Résumé\n- Devis validé")
        library.refresh(store)
        val llm = CitingLlm()
        val asker = Asker(store, Retriever(store, library, null) { zone }, llm, conversations, { now }) { zone }
        val c = conversations.create(a)
        asker.ask(c.id, "Le devis est-il validé ?")
        val prompt = llm.prompts.single()
        assertTrue(prompt.startsWith(io.github.ajilis.skyr.core.notes.TRANSCRIPT_HEAD + "Audio: Le devis de la toiture est validé.\n</transcript>"))
        assertTrue(prompt.contains("<notes>\n## Résumé"))
        assertTrue(prompt.endsWith("<question>\nLe devis est-il validé ?\n</question>"))
        assertEquals(a, conversations.forMeeting(a)?.id?.let { conversations.get(it)?.meetingId })
    }

    @Test fun `a stopped answer is saved as stopped with what was written`() = runTest {
        val a = meeting("Toiture", day(12, 1), "Le devis de la toiture est validé.")
        library.refresh(store)
        val writing = CompletableDeferred<Unit>()
        val slow = object : Llm {
            override val contextSize = 8192
            override suspend fun count(texts: List<String>) = texts.map { roughTokens(it) }
            override suspend fun chat(prompt: String, onToken: (String) -> Unit, options: ChatOptions): String {
                onToken("Le devis")
                writing.complete(Unit)
                awaitCancellation()
            }
        }
        val asker = Asker(store, Retriever(store, library, null) { zone }, slow, conversations, { now }) { zone }
        val c = conversations.create(a)
        val job = async { asker.ask(c.id, "Le devis ?") }
        writing.await()
        job.cancel()
        job.join()
        val turn = conversations.get(c.id)!!.turns.single()
        assertTrue(turn.stopped)
        assertEquals("Le devis", turn.answer)
    }

    @Test fun `the search box finds titles, documents and what was said, every word`() {
        val roof = meeting("Toiture du bâtiment B", day(12, 1), "Bonjour.", "Le couvreur passe lundi pour la gouttière.", notes = "## Décisions\n- Devis du couvreur validé")
        meeting("Budget", day(12, 2), "Le budget 2027 est voté.")
        val search = MeetingSearch(store, library)
        assertEquals(listOf(roof), search.search("batiment").map { it.meeting.id })
        assertEquals(Where.TITLE, search.search("toiture").single().where)
        val said = search.search("gouttières ")
        assertEquals(Where.TRANSCRIPT, said.single().where)
        assertEquals(10_000L, said.single().atMs)
        assertEquals(Where.DOCUMENT, search.search("couvreur validé").single().where)
        // the last word as it is being typed
        assertEquals(listOf(roof), search.search("gout").map { it.meeting.id })
        // every word must be there
        assertEquals(emptyList<String>(), search.search("budget gouttière").map { it.meeting.id })
    }
}
