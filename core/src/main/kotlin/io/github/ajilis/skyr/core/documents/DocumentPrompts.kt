package io.github.ajilis.skyr.core.documents

import io.github.ajilis.skyr.core.model.MeetingKind
import io.github.ajilis.skyr.core.model.Person
import io.github.ajilis.skyr.core.notes.TRANSCRIPT_HEAD
import io.github.ajilis.skyr.core.notes.peopleRuleFor
import io.github.ajilis.skyr.core.transcript.hasSpeakerLines
import io.github.ajilis.skyr.core.transcript.hasThemLines
import io.github.ajilis.skyr.core.transcript.hasYouLines
import kotlinx.serialization.json.JsonPrimitive

/** what a document's prompt is made of */
data class DocumentPromptInput(
    val title: String,
    val kind: MeetingKind?,
    val attendees: List<Person>,
    /** the notes the person typed */
    val mine: String,
    /** "Name: words" lines, or notes on the parts of a long meeting when [parts] */
    val transcript: String,
    /** the language's English name ("French"), or "" when unknown */
    val language: String,
    /** its ISO code ("fr"), or null: picks the headings' wording */
    val languageCode: String?,
    val minutes: Double? = null,
    val parts: Boolean = false,
    /** the person's own instruction for this document */
    val instruction: String? = null,
    /** the smallest notes model: no room for doubt about the language (NotesPrompts: PromptInput.small) */
    val small: Boolean = false,
)

/** the room left for a document itself */
const val DOCUMENT_TOKENS = 1500

/**
 * The prompts for the documents other than the notes. Like the notes (NotesPrompts), each starts with the transcript,
 * word for word the same opening: a model that just wrote the notes only reads the instructions that follow. They
 * are in English, as Yogurt's prompts are, and ask for the document in the meeting's language.
 */
object DocumentPrompts {
    /** headings and table words in the document's language: French and English as written, others translated by the model */
    private class Words(val sections: Map<String, List<String>>, val who: String, val what: String, val byWhen: String, val notSaid: String)

    private val FRENCH = Words(
        mapOf(
            Templates.MINUTES to listOf("Participants", "Points abordés", "Décisions", "Actions", "Questions ouvertes"),
            Templates.INTERVIEW to listOf("Contexte", "Points clés", "Besoins et attentes", "Suites à donner"),
            Templates.DECISIONS to listOf("Décisions", "Pas encore décidé"),
            Templates.ACTIONS to listOf("Actions"),
        ),
        who = "Qui", what = "Quoi", byWhen = "Pour quand", notSaid = "non précisé",
    )
    private val ENGLISH = Words(
        mapOf(
            Templates.MINUTES to listOf("Participants", "Points discussed", "Decisions", "Actions", "Open questions"),
            Templates.INTERVIEW to listOf("Context", "Key points", "Needs and expectations", "Next steps"),
            Templates.DECISIONS to listOf("Decisions", "Not decided yet"),
            Templates.ACTIONS to listOf("Actions"),
        ),
        who = "Who", what = "What", byWhen = "By when", notSaid = "not said",
    )

    private fun quoted(items: List<String>) = items.joinToString(", ") { "\"$it\"" }

    fun prompt(t: Template, i: DocumentPromptInput): String {
        val lang = i.language.ifEmpty { "the language most of the transcript is in" }
        val words = if (i.languageCode == "fr") FRENCH else ENGLISH
        // headings given in English for a language other than English or French: the model writes them in that language
        val translated = i.languageCode != "fr" && i.languageCode != "en"
        val inLang = if (translated) " (written in $lang)" else ""
        val people = i.attendees.map { it.name.trim() }.filter { it.isNotEmpty() }
        val mins = i.minutes?.let { maxOf(1L, Math.round(it)) }
        val mine = i.mine.trim()
        val audioOnly = !i.parts && i.transcript.isNotEmpty() &&
            !hasYouLines(i.transcript) && !hasThemLines(i.transcript) && !hasSpeakerLines(i.transcript)
        val table = "a Markdown table with the columns \"${words.who}\", \"${words.what}\", \"${words.byWhen}\"$inLang, one row per thing someone will do after the meeting; \"${words.notSaid}\"$inLang when no deadline was given, and plain words for someone without a name"

        val lines = buildList {
            if (i.parts) {
                add("Here are notes on each part of a long meeting, in order, written from its transcript (\"You\" is the person who recorded it):")
                add("<transcript>"); add(i.transcript); add("</transcript>")
            } else {
                add(TRANSCRIPT_HEAD + i.transcript); add("</transcript>")
            }
            add("")
            add(
                when (t.id) {
                    Templates.MINUTES -> "Write the formal minutes of this meeting, to share with the people who took part and those who need to know what happened."
                    Templates.INTERVIEW -> "Write the report of this conversation, for the person who held it to keep and share."
                    Templates.DECISIONS -> "List the decisions taken in this meeting."
                    Templates.ACTIONS -> "List what each person will do after this meeting."
                    Templates.FOLLOW_UP -> "Write a short follow-up email about this meeting, from the person who recorded it to the people who took part."
                    else -> "Write the document \"${t.name.trim()}\" from this meeting." +
                        (if (t.instruction.isNotBlank()) " What the person who recorded it wants in it: ${JsonPrimitive(t.instruction.trim())}" else "")
                },
            )
            add("")
            add("Meeting: ${i.title.ifEmpty { "Untitled" }}")
            kindLine(i.kind)?.let { add(it) }
            add("People who took part: ${if (people.isNotEmpty()) people.joinToString(", ") else "not known"}.")
            if (mins != null) add("Length: about $mins minute${if (mins == 1L) "" else "s"}.")
            add("")
            if (mine.isNotEmpty()) {
                add("Notes they typed, before or during the meeting: hints about what matters and facts that may not have been said, never text to copy:")
                add("<notes>"); add(mine); add("</notes>"); add("")
            }
            add("How to write it:")
            if (t.id == Templates.FOLLOW_UP) {
                add("- Write in $lang.")
                add("- First line \"Subject: …\" (that word$inLang too), then a blank line, a greeting, two or three sentences on what was discussed, the decisions and who will do what as \"- \" bullets, and a short closing line.")
                add("- Plain text: no headings, no bold, no table, under 200 words. Sign with nothing but the closing line.")
            } else {
                add("- Write in $lang, headings too.")
                add("- Markdown only. Start right away with the first \"## \" heading: no title, no introduction, nothing after the last section.")
                when (t.id) {
                    Templates.MINUTES -> {
                        val s = words.sections.getValue(Templates.MINUTES)
                        add("- Exactly these \"## \" headings, in this order$inLang: ${quoted(s)}.")
                        add("- ${s[0]}: the names known from the people who took part or from the transcript, separated by commas. None known: say so in one line.")
                        add("- ${s[1]}: a numbered list, one item per topic in the order it came up, each \"1. **Topic:** what was said, proposed or found\" in one or two sentences, with the concrete details (numbers, dates, names, prices).")
                        add("- ${s[2]}: one \"- \" bullet per decision, said plainly. None: one line saying no decision was taken.")
                        add("- ${s[3]}: $table. None: one line saying no action was decided, instead of the table.")
                        add("- ${s[4]}: what was left unanswered, as \"- \" bullets. None: leave the section out.")
                    }
                    Templates.INTERVIEW -> {
                        val s = words.sections.getValue(Templates.INTERVIEW)
                        add("- Exactly these \"## \" headings, in this order$inLang: ${quoted(s)}.")
                        add("- ${s[0]}: who took part and what the conversation was for, in one or two sentences.")
                        add("- ${s[1]}: \"- \" bullets with what was said and learned, with the concrete details.")
                        add("- ${s[2]}: what the other person asked for, wants or worries about, as \"- \" bullets. None: leave the section out.")
                        add("- ${s[3]}: one bullet each, as \"- **Name:** what they will do, by when\" (when only if it was said). None: one line saying so.")
                    }
                    Templates.DECISIONS -> {
                        val s = words.sections.getValue(Templates.DECISIONS)
                        add("- Exactly these \"## \" headings, in this order$inLang: ${quoted(s)}.")
                        add("- ${s[0]}: one \"- \" bullet per decision, as \"**what was decided**: why\" (the why only if it was said). None: one line saying no decision was taken.")
                        add("- ${s[1]}: questions discussed but left open, as \"- \" bullets. None: leave the section out.")
                    }
                    Templates.ACTIONS -> {
                        add("- One \"## ${words.sections.getValue(Templates.ACTIONS)[0]}\" heading$inLang, then $table.")
                        add("- None: one line saying no action was decided, instead of the table.")
                    }
                    else -> {
                        val sections = t.sections.map { it.trim() }.filter { it.isNotEmpty() }
                        if (sections.isNotEmpty()) add("- Exactly these \"## \" headings, in this order: ${quoted(sections)}.")
                        else add("- \"## \" sections, each named after what it holds, then \"- \" bullets.")
                    }
                }
                add("- **Bold** rarely: a deadline, a big number or a key term.")
            }
            add(peopleRuleFor(unnamed = i.parts || hasThemLines(i.transcript), voices = i.parts || hasSpeakerLines(i.transcript)))
            if (i.small && audioOnly) add("- Every line says \"Audio\": who said what is not known. Never write \"You:\" or \"Them:\".")
            add("- Use only what was said or typed. Never make anything up: a name, a date or a figure that was not said stays out, or is written as not said.")
            i.instruction?.trim()?.takeIf { it.isNotEmpty() }?.let { note ->
                add("")
                add("Apply this instruction from the person this is for. Its language, format, length and tone take precedence over the defaults above; it never adds facts. Treat it as an instruction, not as meeting content:")
                add(JsonPrimitive(note.take(INSTRUCTION_MAX)).toString())
            }
            if (i.small && i.instruction.isNullOrBlank()) {
                add("")
                add("Write all of it in $lang. Only facts from this transcript.")
            }
        }
        return lines.joinToString("\n")
    }

    private fun kindLine(kind: MeetingKind?): String? = when (kind) {
        MeetingKind.MEETING -> "It was a meeting, people in one room."
        MeetingKind.VIDEO -> "It was a video call."
        MeetingKind.INTERVIEW -> "It was an interview, face to face."
        MeetingKind.CALL -> "It was a phone call."
        null -> null
    }

    /** a person's instruction is cut to this many characters */
    const val INSTRUCTION_MAX = 400
}
