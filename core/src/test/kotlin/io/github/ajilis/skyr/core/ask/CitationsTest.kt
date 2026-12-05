package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CitationsTest {
    private fun src(n: Int, meeting: String) = Source(n, meeting, "Réunion $meeting", 0L, null, "…")

    @Test fun `a run of citations becomes one, a meeting once, made-up numbers dropped`() {
        val sources = listOf(src(1, "a"), src(2, "a"), src(3, "b"))
        assertEquals("Le devis est validé [1, 3].", tidyCitations("Le devis est validé [1][2] [3] [9].", sources))
        assertEquals("Rien.", tidyCitations("Rien [7].", sources))
        assertEquals(listOf(1, 3), citedIn("x [1] y [3, 1]"))
    }

    @Test fun `a pile citing most meetings goes`() {
        val sources = (1..5).map { src(it, "m$it") }
        assertEquals("Je n'ai rien trouvé.", tidyCitations("Je n'ai rien trouvé [1, 2, 3, 4].", sources))
    }

    @Test fun `a citation still being typed waits`() {
        assertEquals("Le budget", liveCitations("Le budget [1, ", listOf(src(1, "a"))))
    }

    @Test fun `openings about the sources go, in English and in French`() {
        assertEquals("The roof is done.", withoutPreamble("Based on the provided transcript: The roof is done."))
        assertEquals("Le toit est refait.", withoutPreamble("D'après la transcription, le toit est refait."))
        assertEquals("Le toit est refait.", withoutPreamble("Selon les notes fournies : Le toit est refait."))
        assertEquals("D'après Claire, le toit est refait.", withoutPreamble("D'après Claire, le toit est refait."))
        // while it streams, an opening that may be one waits
        assertEquals("", withoutPreamble("D'après la", streaming = true))
        assertEquals("Le toit", withoutPreamble("Le toit", streaming = true))
    }

    @Test fun `vectors are cut, unit length, and the closest come first`() {
        val v = toVector(floatArrayOf(3f, 4f, 12f), 2)
        assertEquals(2, v.size)
        assertEquals(1.0, (v[0] * v[0] + v[1] * v[1]).toDouble(), 1e-6)
        val index = VectorIndex()
        index.set("a", listOf(0 to toVector(floatArrayOf(1f, 0f), 2), 1 to toVector(floatArrayOf(0f, 1f), 2)))
        index.set("b", listOf(0 to toVector(floatArrayOf(1f, 1f), 2)))
        assertEquals(listOf(ChunkKey("a", 0), ChunkKey("b", 0)), index.top(toVector(floatArrayOf(1f, 0.1f), 2), 2))
        assertEquals(listOf(ChunkKey("b", 0)), index.top(toVector(floatArrayOf(1f, 0.1f), 2), 2, setOf("b")))
        // x is in both lists; z ranks first in one, y second in the other
        assertEquals(listOf("x", "z", "y"), fuse(listOf(listOf("x", "y"), listOf("z", "x"))))
    }

    @Test fun `a long meeting gives the turns around the words asked about`() {
        val segments = (0 until 400).map { i -> Segment(i * 1000L, i * 1000L + 900, if (i == 250) "Le devis de la toiture est validé." else "On parle d'autre chose numéro $i.") }
        val tail = contextTail("Copro", emptyList(), null)
        val whole = chatContext(segments.take(5), tail, 8000)
        assertTrue(whole.startsWith(io.github.ajilis.skyr.core.notes.TRANSCRIPT_HEAD))
        val cut = chatContext(segments, tail, 600, lineHits(segments, "Et la toiture ?"))
        assertTrue(cut.startsWith(EXCERPT_HEAD))
        assertTrue(cut.contains("toiture est validé"))
        assertTrue(cut.contains("…"))
        assertTrue(cut.length < whole.length * 100)
    }

    @Test fun `conversation titles are cut at a word`() {
        assertEquals("Quelles sont les décisions ?", titleOf("  Quelles sont   les décisions ? "))
        val long = titleOf("Qu'est-ce que Claire a dit sur le devis de la toiture et sur le calendrier des travaux ?")
        assertTrue(long, long.endsWith("…") && long.length <= CONVERSATION_TITLE_CHARS + 1)
    }
}
