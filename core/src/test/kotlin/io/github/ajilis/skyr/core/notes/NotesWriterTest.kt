package io.github.ajilis.skyr.core.notes

import io.github.ajilis.skyr.core.engine.FakeEngines.FakeLlm
import io.github.ajilis.skyr.core.model.Segment
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesWriterTest {

    @Test fun `a short meeting is read whole, then the next steps and a title are asked for`() = runTest {
        val llm = FakeLlm()
        val segments = listOf(
            Segment(0, 4_000, "Bonjour à tous."),
            Segment(4_000, 9_000, "On valide le budget de 12 000 euros."),
        )
        val result = NotesWriter(llm).write(EnhanceInput(title = "", mine = "", segments = segments, language = "fr"))

        assertEquals(3, llm.prompts.size)
        val (notesPrompt, notesOptions) = llm.prompts[0]
        assertEquals(NOTES_TOKENS, notesOptions.maxTokens)
        assertTrue(notesPrompt.contains("Audio: Bonjour à tous. On valide le budget de 12 000 euros."))
        assertTrue(notesPrompt.contains("Write in French"))
        assertTrue(llm.prompts[1].first.startsWith("Now write only the \"## Next steps\""))
        // "NONE" is not a next-steps list, so nothing is added
        assertTrue(result.markdown.startsWith("## Notes factices"))
        assertTrue(!result.markdown.contains("NONE"))
        // the title is asked for last; the stand-in answers NONE, which means no title
        assertTrue(llm.prompts[2].first.startsWith("Now give this meeting a title"))
        assertNull(result.title)
    }

    @Test fun `a meeting too long for the model is summarised part by part first`() = runTest {
        val llm = FakeLlm(contextSize = 4096)
        val segments = (0 until 300).map { i ->
            Segment(i * 5_000L, i * 5_000L + 4_000, "Phrase numéro $i, avec assez de mots pour remplir une ligne.", speaker = "Speaker ${i % 2 + 1}")
        }
        val parts = mutableListOf<Pair<Int, Int>>()
        NotesWriter(llm).write(EnhanceInput(title = "Long", mine = "", segments = segments, language = "fr"), onPart = { n, of -> parts += n to of })

        val summaries = llm.prompts.filter { it.second.summary }
        assertTrue("expected several parts, got ${summaries.size}", summaries.size >= 2)
        assertEquals(summaries.size, parts.size)
        val notesPrompt = llm.prompts.first { it.second.maxTokens == NOTES_TOKENS }.first
        assertTrue(notesPrompt.contains("It was long, so here are notes on each part of it"))
        assertTrue(notesPrompt.contains("Part 1:\n### Partie résumée"))
        // worked out from the lines before they became summaries
        assertTrue(notesPrompt.contains("Nobody in this transcript is \"You\""))
    }
}
