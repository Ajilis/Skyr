package io.github.ajilis.skyr.core.documents

import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.model.MeetingKind
import io.github.ajilis.skyr.core.model.Person
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.notes.TRANSCRIPT_HEAD
import io.github.ajilis.skyr.core.notes.roughTokens
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentsTest {
    /** answers by what the prompt asks, and keeps every prompt */
    private class ScriptedLlm(override val contextSize: Int = 8192, private val small: Boolean = false) : Llm {
        val prompts = mutableListOf<Pair<String, ChatOptions>>()
        override suspend fun count(texts: List<String>) = texts.map { roughTokens(it) }
        override suspend fun chat(prompt: String, onToken: (String) -> Unit, options: ChatOptions): String {
            prompts += prompt to options
            val answer = when {
                prompt.startsWith("Now give this meeting a title") -> "« Calendrier du projet »"
                options.summary -> "### Partie\n- Résumé"
                else -> "Voici le document :\n## Décisions\n- **Livraison en mars**: le budget le permet\n\n## Actions\n| Qui | Quoi | Pour quand |\n|---|---|---|\n| Claire | Devis | non précisé |"
            }
            onToken(answer)
            return answer
        }
        override fun isSmall() = small
    }

    private val segments = listOf(
        Segment(0, 4_000, "On livre en mars, le budget le permet.", "Speaker 1"),
        Segment(4_000, 9_000, "Claire, tu fais le devis.", "Speaker 2"),
    )
    private val input = DocumentInput(title = "Point projet", kind = MeetingKind.VIDEO, attendees = listOf(Person("Claire")), segments = segments, language = "fr")

    private fun prompt(id: String, small: Boolean = false, instruction: String? = null, code: String? = "fr", lang: String = "French") =
        DocumentPrompts.prompt(
            Template(id, id),
            DocumentPromptInput("Point projet", MeetingKind.VIDEO, listOf(Person("Claire")), "", "Speaker 1: On livre en mars.", lang, code, 9.0, instruction = instruction, small = small),
        )

    @Test fun `a document starts like the notes, so the transcript read for them is reused`() {
        val p = prompt(Templates.MINUTES)
        assertTrue(p.startsWith(TRANSCRIPT_HEAD + "Speaker 1: On livre en mars.\n</transcript>\n\n"))
        assertTrue(p.contains("It was a video call."))
        assertTrue(p.contains("People who took part: Claire."))
        assertTrue(p.contains("- Write in French, headings too."))
    }

    @Test fun `the headings come in the meeting's language`() {
        assertTrue(prompt(Templates.MINUTES).contains("\"Participants\", \"Points abordés\", \"Décisions\", \"Actions\", \"Questions ouvertes\""))
        assertTrue(prompt(Templates.ACTIONS).contains("\"Qui\", \"Quoi\", \"Pour quand\""))
        assertTrue(prompt(Templates.INTERVIEW, code = "en", lang = "English").contains("\"Context\", \"Key points\""))
        // another language: English headings, written in that language by the model
        assertTrue(prompt(Templates.DECISIONS, code = "es", lang = "Spanish").contains("in this order (written in Spanish): \"Decisions\""))
    }

    @Test fun `the follow-up email is plain text, and a person's template uses their words`() {
        val mail = prompt(Templates.FOLLOW_UP)
        assertTrue(mail.contains("First line \"Subject: …\""))
        assertFalse(mail.contains("Markdown only"))
        val own = DocumentPrompts.prompt(
            Template("custom-1a2b3c4d", "Entretien de recrutement", "Évaluer le candidat", listOf("Profil", "Points forts")),
            DocumentPromptInput("Entretien", MeetingKind.INTERVIEW, emptyList(), "", "Audio: Bonjour.", "French", "fr"),
        )
        assertTrue(own.contains("Write the document \"Entretien de recrutement\" from this meeting. What the person who recorded it wants in it: \"Évaluer le candidat\""))
        assertTrue(own.contains("Exactly these \"## \" headings, in this order: \"Profil\", \"Points forts\"."))
        assertTrue(own.contains("It was an interview, face to face."))
    }

    @Test fun `an instruction is the person's and comes last, else a small model hears the language last`() {
        val asked = prompt(Templates.DECISIONS, instruction = "en trois lignes")
        assertTrue(asked.trimEnd().endsWith("\"en trois lignes\""))
        assertTrue(prompt(Templates.DECISIONS, small = true).trimEnd().endsWith("Write all of it in French. Only facts from this transcript."))
    }

    @Test fun `the writer cleans the answer and asks a title only when told`() = runTest {
        val llm = ScriptedLlm()
        val result = DocumentWriter(llm).write(Template(Templates.ACTIONS, "Actions"), input, wantTitle = true)
        // the lead-in goes, the table stays
        assertTrue(result.markdown.startsWith("## Décisions"))
        assertTrue(result.markdown.endsWith("| Claire | Devis | non précisé |"))
        assertEquals("Calendrier du projet", result.title)
        val titleAsk = llm.prompts.last()
        assertEquals(2, titleAsk.second.before.size)

        val quiet = ScriptedLlm()
        assertNull(DocumentWriter(quiet).write(Template(Templates.ACTIONS, "Actions"), input).title)
        assertEquals(1, quiet.prompts.size)
    }

    @Test fun `a draft to check opens with a line saying so, whatever the model wrote first`() = runTest {
        val pv = Template("proces-verbal", "Procès-verbal", toValidate = true, parts = listOf(TemplateSection("Décisions", SectionKind.LIST)))
        val result = DocumentWriter(ScriptedLlm()).write(pv, input)
        assertTrue(result.markdown.startsWith("*Projet à valider*\n\n## Décisions"))
        assertTrue(DocumentWriter(ScriptedLlm()).write(Template(Templates.ACTIONS, "Actions"), input).markdown.startsWith("## Décisions"))
    }

    @Test fun `a meeting too long for the context is summarised once for all its documents`() = runTest {
        val long = (0 until 400).map { Segment(it * 10_000L, it * 10_000L + 9_000, "Phrase numéro $it sur le calendrier, le budget et les devis à venir.", "Speaker ${it % 2 + 1}") }
        val llm = ScriptedLlm(contextSize = 3000)
        val parts = mutableMapOf<String, List<String>>()
        DocumentWriter(llm, parts).write(Template(Templates.DECISIONS, "Décisions"), input.copy(segments = long))
        val summarised = llm.prompts.count { it.second.summary }
        assertTrue(summarised >= 2)
        assertTrue(llm.prompts.last().first.startsWith("Here are notes on each part of a long meeting"))
        DocumentWriter(llm, parts).write(Template(Templates.ACTIONS, "Actions"), input.copy(segments = long))
        assertEquals(summarised, llm.prompts.count { it.second.summary })
    }

    @Test fun `kinds suggest their templates`() {
        assertEquals(listOf(Templates.INTERVIEW), Templates.suggested(MeetingKind.CALL))
        assertEquals(listOf(Templates.NOTES, Templates.MINUTES), Templates.suggested(MeetingKind.VIDEO))
        assertTrue(Templates.ID.matches(Templates.newCustomId()))
        assertFalse(Template(Templates.newCustomId(), "x").builtIn)
    }
}
