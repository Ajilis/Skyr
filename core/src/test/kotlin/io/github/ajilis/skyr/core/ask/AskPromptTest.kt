package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class AskPromptTest {

    @Test fun `sources are grouped by meeting and numbered`() {
        val items = listOf(
            Item("m1", "Budget", 0, 65_000, "Speaker 1: On garde 12 000 euros."),
            Item("m1", "Budget", 0, null, "## Budget\n- Validé"),
            Item("m2", "", 86_400_000, 5_000, "Audio: Rien à signaler."),
        )
        val prompt = libraryPrompt(byMeeting(items), "Qu'a-t-on décidé ?", emptyList(), now = 0, zone = ZoneOffset.UTC)
        assertTrue(prompt.startsWith(LIBRARY_HEAD))
        assertTrue(prompt.contains("These come from 2 meetings."))
        assertTrue(prompt.contains("Meeting: Budget · Thursday, January 1, 1970\n[1] the meeting notes"))
        assertTrue(prompt.contains("[2] 1:05 into the meeting"))
        assertTrue(prompt.contains("Meeting: Untitled · Friday, January 2, 1970\n[3] 0:05 into the meeting"))
        assertTrue(prompt.endsWith("<question>\nQu'a-t-on décidé ?\n</question>"))
    }

    @Test fun `earlier answers are read without their citations`() {
        val prompt = libraryPrompt(emptyList(), "Et ensuite ?", listOf(Turn("Le budget ?", "Il est validé [1, 2].")), now = 0, zone = ZoneOffset.UTC)
        assertTrue(prompt.contains("No meetings matched this question."))
        assertTrue(prompt.contains("<answered>\nIl est validé.\n</answered>"))
    }

    @Test fun `transcripts are cut into chunks of about 300 words at speaker changes`() {
        val words = (1..200).joinToString(" ") { "mot$it" }
        val segments = listOf(
            Segment(0, 10_000, words, "Speaker 1"),
            Segment(10_000, 20_000, words, "Speaker 2"),
            Segment(20_000, 30_000, "fin", "Speaker 1"),
        )
        val chunks = chunkTranscript(segments)
        assertEquals(2, chunks.size)
        assertEquals(listOf("Speaker 1"), chunks[0].speakers)
        assertEquals(listOf("Speaker 2", "Speaker 1"), chunks[1].speakers)
        assertEquals(30_000L, chunks[1].endMs)
    }
}
