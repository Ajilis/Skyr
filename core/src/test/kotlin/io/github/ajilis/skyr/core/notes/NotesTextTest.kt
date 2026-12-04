package io.github.ajilis.skyr.core.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesTextTest {

    @Test fun `tidyNotes keeps the notes and drops what the model said around them`() {
        val raw = """
            Here are your notes for the meeting:
            ```markdown
            ## Pricing for Acme renewal

            - Decided: **10%** discount
              - only for a two-year term
            ```
            Let me know if you need anything else!
        """.trimIndent()
        assertEquals("## Pricing for Acme renewal\n- Decided: **10%** discount\n  - only for a two-year term", tidyNotes(raw))
    }

    @Test fun `tidyNotes for a free-form rewrite only strips the wrapper phrases`() {
        val raw = "Sure! Here is the summary:\nWe agreed on the plan.\nHope this helps"
        assertEquals("We agreed on the plan.", tidyNotes(raw, keepProse = true))
    }

    @Test fun `cleanTitle removes labels, quotes, marks and the final period`() {
        assertEquals("Budget 2027 avec Claire", cleanTitle("**Title:** \"Budget 2027 avec Claire.\""))
        assertEquals("Lancement de l'appli", cleanTitle("# « Lancement de l'appli »"))
        assertEquals("", cleanTitle("NONE"))
    }

    @Test fun `cleanTitle refuses a title naming the owner`() {
        assertEquals("", cleanTitle("Point hebdo avec Julien", me = "Julien Martin"))
        // a name inside another word is not the owner
        assertEquals("Point avec Julienne", cleanTitle("Point avec Julienne", me = "Julien"))
    }

    @Test fun `cleanTitle cuts a long title at a word`() {
        val long = "Revue détaillée de la feuille de route produit pour le premier semestre avec toutes les équipes concernées"
        val title = cleanTitle(long)
        assertTrue(title.length <= TITLE_CHARS)
        assertTrue(long.startsWith(title))
        assertTrue(!title.endsWith(" "))
    }

    @Test fun `splitForContext cuts only between turns when it can`() {
        val transcript = (1..10).joinToString("\n") { "Speaker ${it % 2 + 1}: ligne $it" }
        val pieces = splitForContext(transcript, maxTokens = 30) { it.length }
        assertTrue(pieces.size > 1)
        assertEquals(transcript, pieces.joinToString("\n"))
        pieces.forEach { assertTrue(it.length <= 30) }
    }

    @Test fun `a turn too long is cut between sentences, each piece keeping its speaker`() {
        val turn = "Speaker 1: Première phrase. Deuxième phrase ! Troisième phrase ? Quatrième."
        val pieces = cutTurn(turn, maxTokens = 40) { it.length }
        assertTrue(pieces.size > 1)
        pieces.forEach { assertTrue(it.startsWith("Speaker 1: ")) }
    }

    @Test fun `reusable keeps earlier parts only while they match line for line`() {
        val lines = listOf("a", "b", "c", "d")
        val earlier = listOf(PartSummary(listOf("a", "b"), "1"), PartSummary(listOf("x"), "2"))
        assertEquals(listOf(earlier[0]), reusable(lines, earlier))
    }

    @Test fun `guessLanguage reads the little words`() {
        assertEquals("French", guessLanguage("qu'est-ce qui a été décidé pour le budget et quand", "English"))
        assertEquals("English", guessLanguage("what did we decide about the budget", "French"))
        assertEquals("Japanese", guessLanguage("予算について何を決めましたか", "English"))
    }
}
