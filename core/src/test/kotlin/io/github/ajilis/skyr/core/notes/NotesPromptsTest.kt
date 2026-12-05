package io.github.ajilis.skyr.core.notes

import io.github.ajilis.skyr.core.model.Person
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesPromptsTest {
    private val base = PromptInput(title = "Point budget", attendees = emptyList(), mine = "", transcript = "Audio: Bonjour à tous.", language = "French")

    @Test fun `the transcript comes first, so a model that read it once only reads the rest`() {
        val prompt = enhancePrompt(base)
        assertTrue(prompt.startsWith(TRANSCRIPT_HEAD + "Audio: Bonjour à tous.\n</transcript>"))
        assertTrue(prompt.contains("- Write in French, headings too."))
        assertTrue(prompt.contains("Meeting: Point budget"))
        assertFalse("no Them lines, so no rule about Them", prompt.contains("\"Them\" is not a name"))
    }

    @Test fun `voices told apart and nobody is You`() {
        val prompt = enhancePrompt(base.copy(transcript = "Speaker 1: On garde le prix.\nSpeaker 2: D'accord."))
        assertTrue(prompt.contains("Nobody in this transcript is \"You\""))
        assertTrue(prompt.contains("\"Speaker 1\", \"Speaker 2\"… are voices told apart by sound"))
        assertFalse(prompt.contains("\"**You:**\" for the person these notes are for"))
    }

    @Test fun `the person's own notes steer the notes without being copied`() {
        val prompt = enhancePrompt(base.copy(mine = "  GOAL: valider le budget  "))
        assertTrue(prompt.contains("<notes>\nGOAL: valider le budget\n</notes>"))
        assertTrue(prompt.contains("never copy their lines"))
    }

    @Test fun `a single other attendee is who Them is`() {
        val prompt = enhancePrompt(base.copy(attendees = listOf(Person("Moi"), Person("Claire Dubois")), me = "moi"))
        assertTrue(prompt.contains("People invited: Moi, Claire Dubois. \"You\" is the person these notes are for. \"Them\" is Claire Dubois."))
    }

    @Test fun `a rewrite instruction is quoted as data and cut to its maximum`() {
        val lines = rewriteInstruction("En anglais \"s'il te plaît\"" + "x".repeat(500))
        assertEquals(3, lines.size)
        assertTrue(lines[2].startsWith("\"En anglais \\\"s'il te plaît\\\""))
        assertTrue(lines[2].length <= REWRITE_NOTE_MAX + 10)
        assertTrue(rewriteInstruction("   ").isEmpty())
    }

    @Test fun `the title prompt names the owner so the model leaves them out`() {
        val prompt = titlePrompt("French", me = "Julien", attendees = listOf(Person("Julien"), Person("Claire")))
        assertTrue(prompt.contains(": \"Julien\", including their first name."))
        assertTrue(prompt.contains("are: [\"Claire\"]."))
    }

    @Test fun `languageName turns codes into English names`() {
        assertEquals("French", languageName("fr"))
        assertEquals("", languageName(null))
        assertEquals("", languageName("auto"))
        assertEquals("Spanish", languageName("spanish"))
    }

    @Test fun `the smallest model gets no example topics and the language again, last`() {
        val big = enhancePrompt(base.copy(transcript = "Audio: On vote le budget.", language = "French"))
        val small = enhancePrompt(base.copy(transcript = "Audio: On vote le budget.", language = "French", small = true))
        assertTrue(big.contains("Acme"))
        assertFalse(small.contains("Acme") || small.contains("Maya"))
        assertTrue(small.contains("never \"You:\" or \"Them:\""))
        assertFalse(big.contains("never \"You:\" or \"Them:\""))
        assertTrue(small.trimEnd().endsWith("Write all of it in French: headings, bullets and next steps. Only facts from this transcript."))
        // a rewrite note keeps the last word
        val rewrite = enhancePrompt(base.copy(transcript = "Audio: x", language = "French", small = true, note = "in English"))
        assertFalse(rewrite.contains("Write all of it in French"))
    }
}
