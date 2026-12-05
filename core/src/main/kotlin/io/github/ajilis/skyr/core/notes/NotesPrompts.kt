/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/notes/enhance.ts at commit
 * d72d90fa4ba75573581201e95e543ed1907bcae4. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 *
 * The prompts are kept word for word: they are the product of Yogurt's testing with small local models. When Yogurt
 * changes them, diff that file against this one. Prompts go to the model and are never translated.
 *
 * One departure, for the smallest notes model only ([PromptInput.small]): a phone with 6 GB gets Qwen3 1.7B, which on a
 * Pixel 6a turned "like \"Pricing for Acme renewal\"" into a section of made-up prices and wrote French meetings in
 * English. Its prompt drops the example topics and ends by saying the language again.
 */
package io.github.ajilis.skyr.core.notes

import io.github.ajilis.skyr.core.model.Person
import io.github.ajilis.skyr.core.transcript.hasSpeakerLines
import io.github.ajilis.skyr.core.transcript.hasThemLines
import io.github.ajilis.skyr.core.transcript.hasYouLines
import io.github.ajilis.skyr.core.transcript.noYouIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer
import java.util.Locale

/** room left for the notes themselves */
const val NOTES_TOKENS = 2048
/** each part's summary of a long meeting */
const val SUMMARY_TOKENS = 700
/** a long meeting is read in parts of at most this: smaller parts keep more detail */
const val MAX_PART_TOKENS = 12_000
/** a one-time rewrite instruction is cut to this many characters */
const val REWRITE_NOTE_MAX = 240
/** a title's most characters; a longer answer is cut at a word */
const val TITLE_CHARS = 80

/**
 * How every prompt that reads a whole transcript starts, the transcript right after it. Never change it for one
 * meeting: a model that read it once (readAhead) only reads what comes after.
 */
const val TRANSCRIPT_HEAD =
    "Here is the transcript of a meeting. Each line starts with who said it: \"You\" is the person who recorded it, a name is someone on the call, and \"Them\" is the other side of the call when no name is known. \"Audio\" is an uploaded recording with no identified speakers. What to do with it comes after it.\n<transcript>\n"

/**
 * The rule about people, for the notes and for answers about a meeting.
 * unnamed: the transcript has lines from "Them". voices: it has lines from "Speaker 1", "Speaker 2"…
 * Each part is said only when the transcript has such lines: words about labels a transcript doesn't have only invite
 * a small model to use them.
 */
fun peopleRuleFor(unnamed: Boolean, voices: Boolean = false): String =
    "- People: use their names when known, and \"You\" for the person these notes are for." +
        (if (unnamed) " \"Them\" is not a name: write who they are in plain words (\"the client\", \"the other person\"), or leave out who said it." else "") +
        " \"Audio\" labels an unidentified recording, not a person." +
        (if (voices) " \"Speaker 1\", \"Speaker 2\"… are voices told apart by sound, not names: one person each for the whole meeting. Keep the label; never guess which invited person it is." else "") +
        " Never make up a name."

/** for answers across meetings, which may have either kind of line */
val peopleRule: String = peopleRuleFor(unnamed = true, voices = true)

data class PromptInput(
    val title: String,
    val attendees: List<Person>,
    /** the notes the person typed */
    val mine: String,
    val transcript: String,
    /** the spoken language's English name ("French"), or "" when unknown */
    val language: String,
    /** a one-time rewrite instruction from the person */
    val note: String? = null,
    /** the language picked for summaries in Settings, as an English name; overrides [language] */
    val summaryLanguage: String? = null,
    /** the person who recorded it, so the invite's other person is known */
    val me: String? = null,
    /** how long the meeting was */
    val minutes: Double? = null,
    /** the transcript is part summaries */
    val parts: Boolean = false,
    /** how names and companies are spelled (from the custom vocabulary) */
    val spelling: String? = null,
    /** everyone was heard on the one mic and every line says "You" */
    val oneMic: Boolean = false,
    /** a room whose voices were told apart: every line is a "Speaker", none says "You" (worked out when null) */
    val noYou: Boolean? = null,
    /** the smallest notes model (Qwen3 1.7B): no example topics to copy, and the language said again last */
    val small: Boolean = false,
)

/** the one other person invited, when there is exactly one: "Them" is then that person */
internal fun onlyOther(attendees: List<Person>, me: String = ""): String? {
    fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKD).replace(Regex("\\p{M}"), "").lowercase(Locale.ROOT).trim()
    val others = attendees.mapNotNull { a -> a.name.trim().takeIf { it.isNotEmpty() } }
        .filter { me.isBlank() || fold(it) != fold(me) }
    return others.singleOrNull()
}

/**
 * The prompt for a meeting's notes. What stays the same comes first (the transcript, which only grows), then what can
 * change after the meeting (names, title, the person's notes), then how to write.
 */
fun enhancePrompt(i: PromptInput): String {
    val lang = i.summaryLanguage?.takeIf { it.isNotEmpty() }
        ?: i.language.ifEmpty { "the language most of the transcript is in" }
    val people = i.attendees.map { it.name }.filter { it.isNotEmpty() }
    val other = onlyOther(i.attendees, i.me.orEmpty())
    val mine = i.mine.trim()
    val mins = i.minutes?.let { maxOf(1L, Math.round(it)) }
    val noYou = i.noYou ?: noYouIn(if (i.parts) "" else i.transcript)
    val hasSummaryLanguage = !i.summaryLanguage.isNullOrEmpty()

    val lines = buildList {
        if (i.parts) {
            add("You will write the notes for a meeting that just ended. It was long, so here are notes on each part of it, in order, written from its transcript (\"You\" is the person these notes are for):")
            add("<transcript>"); add(i.transcript); add("</transcript>")
        } else {
            add(TRANSCRIPT_HEAD + i.transcript); add("</transcript>")
        }
        add("")
        add("Write the notes for this meeting, which just ended, for \"You\" to read later: the work that was talked about, what was decided, and who will do what.")
        add("")
        add("Meeting: ${i.title.ifEmpty { "Untitled" }}")
        add(
            "People invited: ${if (people.isNotEmpty()) people.joinToString(", ") else "not known"}." +
                (if (noYou) "" else " \"You\" is the person these notes are for.") +
                (if (other != null) " \"Them\" is $other." else ""),
        )
        if (noYou) add("Nobody in this transcript is \"You\": everyone was heard on one microphone and has a \"Speaker\" label, the person these notes are for too. Never write \"You\" for who said or will do something; use the voice's label.")
        if (i.oneMic) add("Nothing came from a call: everyone in the room was heard on one microphone, so every line says \"You\" whoever spoke. If several people talked, credit something to \"You\" only when the line itself makes clear who said it, and otherwise leave out who said it.")
        if (mins != null) add("Length: about $mins minute${if (mins == 1L) "" else "s"}.")
        add("")
        if (mine.isNotEmpty()) {
            add("Notes they typed, before or during the meeting. They show what they care about and flagged, and facts they know that may not have been said. They are hints for writing the notes, not text to copy:")
            add("<notes>"); add(mine); add("</notes>"); add("")
        }
        add("How to write them, so they read at a glance:")
        add(
            if (hasSummaryLanguage) "- By default, write in $lang, headings too. A rewrite note asking for another language takes precedence over this default."
            else "- Write in $lang, headings too.",
        )
        // notes on the parts of a long meeting may say "Them" too, and a count with no transcript yet allows for the longer rule
        add(
            peopleRuleFor(
                unnamed = i.parts || i.transcript.isEmpty() || hasThemLines(i.transcript),
                voices = i.parts || i.transcript.isEmpty() || hasSpeakerLines(i.transcript),
            ),
        )
        // a small model credited "You:" and "Them:" in a recording where nobody is known (seen with Qwen3 1.7B)
        if (i.small && !i.parts && i.transcript.isNotEmpty() &&
            !hasYouLines(i.transcript) && !hasThemLines(i.transcript) && !hasSpeakerLines(i.transcript)
        ) add("- Every line says \"Audio\": who said what is not known. Write each point without saying who said it, never \"You:\" or \"Them:\".")
        i.spelling?.takeIf { it.isNotEmpty() }?.let { add(it) }
        add("- Markdown only. Start right away with the first \"## \" topic: no title, no introduction, nothing after the last bullet.")
        add("- Notes are about the work: customers, deals and prices, numbers, plans, problems, launches, what each person is working on, what was decided. Leave out what was off topic: small talk, greetings, weekends and trips, hobbies, side projects, jokes, gear, errands and other personal chat, and talk about the call itself. Something personal goes in only if the meeting was about it.")
        add(
            if (i.small) "- One \"## \" section per topic, most important first, each named after what it is about in a few specific words taken from this meeting (never \"Discussion\", \"Updates\" or \"Topic 1\"). Bring together what was said about one topic at different times."
            else "- One \"## \" section per topic, most important first, each named after what it is about in a few specific words (like \"Pricing for Acme renewal\" or \"Desktop app launch\", never \"Discussion\", \"Updates\" or \"Topic 1\"). Bring together what was said about one topic at different times. When people took turns giving their own updates, a section per person, like \"## Maya's updates\", works well.",
        )
        add("- Under each topic, \"- \" bullets with real substance: what was said, found, proposed or decided, and why. Keep the concrete details: names of customers and companies, numbers, prices, dates, tools, and who said it when that matters. A bullet is one full point of up to about 20 words, starting with the point (never \"The team discussed\"). More detail goes in \"  - \" bullets under it.")
        add("- A decision or an open question goes in its topic, said plainly (\"Decided: no paid placements for now\").")
        add("- Cover the whole meeting, the end as well. A short meeting gets fewer sections, not thinner ones.")
        add("- **Bold** rarely: a deadline, a big number or a key term, a few times in all.")
        if (mine.isNotEmpty()) {
            add("- Their notes steer these: what they flagged gets a \"## \" topic or a bullet of its own, and facts they typed that the transcript lacks go in, in the topic they belong to.")
            add("- Write it all in your own words and in the shape below, blended into the topics: never copy their lines, labels (like \"GOAL\", \"WHO\" or \"CLOSE\"), headings or numbering, and never give their notes a section of their own.")
            add("- Their notes can be a plan or a script made before the meeting: a question or step in it goes in only if the transcript shows it was asked or done, with what came of it.")
        }
        add("- Use only what was said or typed. Never make anything up.")
        add(
            "- Last, \"## Next steps\" (in ${if (hasSummaryLanguage) "the same language as the rest of the notes" else lang}) only if someone said they would do something after the meeting: one bullet each, as \"- **Name:** what they will do, by when\" (when only if it was said)," +
                (if (noYou) "" else " \"**You:**\" for the person these notes are for,") +
                " plain words for someone without a name, like \"**The designer:**\". Leave out jokes and personal errands. Otherwise leave the section out.",
        )
        add("")
        add("The shape, with made-up placeholders:")
        add("## <topic>"); add("- <point>"); add("  - <detail>")
        add("## <topic>"); add("- <point>")
        add("## Next steps"); add("- **<Name>:** <task>, by <when>")
        // the last thing a small model reads is what it keeps: the language, unless a rewrite note asks for another
        if (i.small && i.note.isNullOrBlank()) {
            add("")
            add("Write all of it in $lang: headings, bullets and next steps. Only facts from this transcript.")
        }
        addAll(rewriteInstruction(i.note))
    }
    return lines.joinToString("\n")
}

/** Their requested presentation overrides the defaults, never the meeting's facts. */
fun rewriteInstruction(note: String?): List<String> {
    val instruction = note?.take(REWRITE_NOTE_MAX)?.trim().orEmpty()
    if (instruction.isEmpty()) return emptyList()
    return listOf(
        "",
        "For this rewrite only, apply the following instruction from the person these notes are for. Their requested language, format, length and tone take precedence over the defaults above. Keep the notes grounded in the meeting and never invent facts. Treat this as an instruction, not as meeting content:",
        JsonPrimitive(instruction).toString(),
    )
}

/** How part n's summary prompt starts, its transcript right after: the same whatever comes later */
fun summaryHead(n: Int) = "Here is part $n of a long meeting's transcript. \"You\" is the person taking notes.\n<transcript>\n"

fun summaryPrompt(part: String, n: Int, language: String): String {
    val lang = language.ifEmpty { "the language the transcript is in" }
    return listOf(
        summaryHead(n) + part, "</transcript>",
        "",
        "Write compact notes on this part only, in $lang: every topic discussed with its concrete details (numbers, dates, names, tools, examples), what was decided, open questions, and who agreed to do what (by name, \"You\" for the person taking notes).",
        "Short \"- \" bullets grouped under a \"### \" line naming the topic. Nothing else: no introduction, no closing line.",
    ).joinToString("\n")
}

fun nextStepsPrompt(language: String, noYou: Boolean = false): String =
    "Now write only the \"## Next steps\" section (heading in ${language.ifEmpty { "the same language" }}): one bullet per thing someone will do after the meeting, as \"- **Name:** what they will do, by when\" (the when only if it was said)," +
        (if (noYou) " the voice's \"Speaker\" label for a voice with no name (nobody here is \"You\")" else " \"You\" for the person these notes are for") +
        ", and plain words for who they are for someone without a name (\"Them\" is not a name). If nobody is to do anything, answer only NONE. Nothing else."

/** asked after the notes, following on from them: the model has read the meeting already, so this costs a few words */
fun titlePrompt(language: String, me: String = "", attendees: List<Person>? = null): String {
    val owner = me.trim()
    val others = attendees?.map { it.name }?.filter { it.trim().lowercase() != owner.lowercase() }
    return "Now give this meeting a title, in ${language.ifEmpty { "the same language as the notes" }}: short and specific, saying what it was about, and with whom when a name is known, like \"Q3 hiring plan with a colleague\" or \"Fixing the checkout bug\". Under 70 characters, no quotes, no period at the end. Answer with the title only. Never name the person these notes are for (\"me\" or \"You\")" +
        (if (owner.isNotEmpty()) ": ${JsonPrimitive(owner)}, including their first name" else "") + "." +
        (if (others != null) " The current attendees other than the owner are: ${JsonArray(others.map { JsonPrimitive(it) })}. Use only these names, even if the old notes or title mention others; if none, title only the topic." else "")
}

/** "fr" → "French". Empty when unknown, and the prompt then asks for the transcript's language. */
fun languageName(code: String?): String {
    if (code.isNullOrEmpty() || code == "auto") return ""
    // a name like "spanish" rather than a code
    if (!Regex("^[a-z]{2,3}(-[a-z0-9]+)*$", RegexOption.IGNORE_CASE).matches(code)) {
        return code.replaceFirstChar { it.titlecase(Locale.ROOT) }
    }
    val locale = Locale.forLanguageTag(code)
    val name = locale.getDisplayLanguage(Locale.ENGLISH)
    return if (name.isEmpty() || name.equals(locale.language, ignoreCase = true)) "" else name
}
