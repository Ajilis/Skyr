package io.github.ajilis.skyr.core.documents

import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.model.MeetingKind
import io.github.ajilis.skyr.core.model.Person
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.notes.MAX_PART_TOKENS
import io.github.ajilis.skyr.core.notes.SUMMARY_TOKENS
import io.github.ajilis.skyr.core.notes.cleanTitle
import io.github.ajilis.skyr.core.notes.languageName
import io.github.ajilis.skyr.core.notes.roughTokens
import io.github.ajilis.skyr.core.notes.splitForContext
import io.github.ajilis.skyr.core.notes.summaryPrompt
import io.github.ajilis.skyr.core.notes.tidyNotes
import io.github.ajilis.skyr.core.notes.titlePrompt
import io.github.ajilis.skyr.core.transcript.transcriptText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.ceil
import kotlin.math.min

private val STRUCTURE = Regex("^\\s*(#{1,6}\\s|[-*+]\\s|\\d+[.)]\\s|\\|)")
private val INDENTED = Regex("^\\s{2,}\\S")
private val FENCE = Regex("^\\s*```")

data class DocumentInput(
    val title: String,
    val kind: MeetingKind? = null,
    val attendees: List<Person> = emptyList(),
    val mine: String = "",
    val segments: List<Segment>,
    /** ISO code of the meeting's language, or null when unknown */
    val language: String?,
    /** the person's own instruction for this document */
    val instruction: String? = null,
    /** the person who recorded it, never named in a title */
    val me: String? = null,
    /** "Client: Dupont SA. Place: Lyon…" (Meeting.detailsLine): a site report knows its site */
    val details: String = "",
)

data class DocumentResult(
    val markdown: String,
    /** a title, when one was asked for and the model gave one */
    val title: String?,
)

/**
 * One document from a template (DocumentPrompts), the transcript read whole when it fits the model's context.
 * A longer meeting is read in parts, each summarised first; [parts] keeps those summaries between documents of the
 * same meeting, so asking for three documents doesn't summarise it three times.
 */
class DocumentWriter(private val llm: Llm, private val parts: MutableMap<String, List<String>> = mutableMapOf()) {

    suspend fun write(
        t: Template,
        input: DocumentInput,
        onToken: (String) -> Unit = {},
        wantTitle: Boolean = false,
        /** part [part] (from 1) of a long meeting's [of] is being summarised */
        onPart: (part: Int, of: Int) -> Unit = { _, _ -> },
    ): DocumentResult {
        currentCoroutineContext().ensureActive()
        val language = languageName(input.language)
        val minutes = if (input.segments.isEmpty()) null
        else (input.segments.maxOf { it.endMs } - input.segments.minOf { it.startMs }) / 60_000.0
        val base = DocumentPromptInput(
            title = input.title, kind = input.kind, attendees = input.attendees, mine = input.mine, transcript = "",
            language = language, languageCode = input.language, minutes = minutes, instruction = input.instruction,
            small = llm.isSmall(), details = input.details,
        )
        var transcript = transcriptText(input.segments)
        var inParts = false

        // twice at most: the summaries of a very long meeting may need summarising again
        for (round in 0 until 2) {
            val lines = transcript.split("\n")
            val counted = llm.count(listOf(DocumentPrompts.prompt(t, base.copy(parts = inParts))) + lines)
            currentCoroutineContext().ensureActive()
            val overhead = counted.first()
            val lineTokens = counted.drop(1)
            val total = lineTokens.sumOf { it + 1 }
            if (overhead + total + DOCUMENT_TOKENS <= llm.contextSize) break
            val key = "${transcript.hashCode()}:${transcript.length}:${llm.contextSize}"
            val summaries = parts[key] ?: run {
                val max = partBudget(language)
                val target = min(max, ceil(total / ceil(total.toDouble() / max)).toInt() + 256)
                val known = lines.zip(lineTokens).toMap()
                val pieces = splitForContext(transcript, target) { known[it] ?: roughTokens(it) }
                pieces.mapIndexed { n, piece ->
                    currentCoroutineContext().ensureActive()
                    onPart(n + 1, pieces.size)
                    tidyNotes(llm.chat(summaryPrompt(piece, n + 1, language), {}, ChatOptions(summary = true, maxTokens = SUMMARY_TOKENS)))
                }.also { parts[key] = it }
            }
            transcript = summaries.mapIndexed { n, s -> "Part ${n + 1}:\n$s" }.joinToString("\n")
            inParts = true
        }

        val prompt = DocumentPrompts.prompt(t, base.copy(transcript = transcript, parts = inParts))
        val md = tidyDocument(llm.chat(prompt, onToken, ChatOptions(maxTokens = DOCUMENT_TOKENS)), prose = t.id == Templates.FOLLOW_UP)
        currentCoroutineContext().ensureActive()

        // a title is nice to have, asked after the document as after the notes: a failure leaves the meeting's as it is
        val title = if (!wantTitle || md.isEmpty()) "" else runCatching {
            cleanTitle(
                llm.chat(titlePrompt(language, input.me.orEmpty(), input.attendees), {}, ChatOptions(maxTokens = 40, before = listOf(prompt, md), temperature = 0.3f)),
                input.me.orEmpty(),
            )
        }.getOrElse { e -> if (e is CancellationException) throw e else "" }

        // a draft to check says so first (minutes of record, audit, procedure)
        val doc = if (t.toValidate && md.isNotEmpty()) DocumentPrompts.draftLine(input.language) + "\n\n" + md else md
        return DocumentResult(doc, title.ifEmpty { null })
    }

    /**
     * What the model wrote, from its first heading, bullet or table row to its last: a lead-in ("Voici le document :")
     * or a closing remark goes, in any language. An email ([prose]) only loses the usual wrapper phrases.
     */
    private fun tidyDocument(text: String, prose: Boolean): String {
        if (prose) return tidyNotes(text, keepProse = true)
        val lines = text.replace("\r", "").split("\n").filter { it.isNotBlank() && !FENCE.containsMatchIn(it) }
        val first = lines.indexOfFirst { STRUCTURE.containsMatchIn(it) }
        if (first == -1) return tidyNotes(text, keepProse = true)
        val last = lines.indexOfLast { STRUCTURE.containsMatchIn(it) || INDENTED.containsMatchIn(it) }
        return lines.subList(first, last + 1).joinToString("\n").trim()
    }

    /** the biggest part of a long meeting, in tokens */
    private suspend fun partBudget(language: String): Int {
        val overhead = llm.count(listOf(summaryPrompt("", 1, language))).first()
        return maxOf(500, min(MAX_PART_TOKENS, llm.contextSize - overhead - SUMMARY_TOKENS - 64))
    }
}
