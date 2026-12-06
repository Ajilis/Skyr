/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/notes/enhance.ts (`enhance`) at commit
 * d72d90fa4ba75573581201e95e543ed1907bcae4. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 *
 * Not ported yet (milestone M3): respelling the transcript with the custom vocabulary (vocab.ts), and markMine /
 * withoutCopies, which mark the person's own points in the notes and drop lines a small model copied from them.
 */
package io.github.ajilis.skyr.core.notes

import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.model.Person
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.transcript.noYouIn
import io.github.ajilis.skyr.core.transcript.transcriptText
import io.github.ajilis.skyr.core.details.DetailsPrompt
import io.github.ajilis.skyr.core.details.Found
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.ceil
import kotlin.math.min

data class EnhanceInput(
    val title: String,
    val attendees: List<Person> = emptyList(),
    /** what the person typed */
    val mine: String,
    val segments: List<Segment>,
    /** ISO code of the spoken language, or null when unknown */
    val language: String?,
    /** a one-time rewrite instruction */
    val note: String? = null,
    /** ISO code of the language picked for summaries in Settings; a rewrite note may override it */
    val summaryLanguage: String? = null,
    /** the person who recorded it */
    val me: String? = null,
    /** "- Spelling: …" line from the custom vocabulary */
    val spelling: String? = null,
)

data class NotesResult(
    val markdown: String,
    /** a title from the notes, or null when the model gave nothing usable */
    val title: String?,
    /** the tags, client, project and place the model found, when asked (null when not asked or it failed) */
    val found: Found? = null,
)

/** a "- **Name:** task" bullet */
private val OWNER = Regex("^\\s*[-*]\\s+\\*\\*[^*\\n]+:\\*\\*", RegexOption.MULTILINE)
private val SECTION = Regex("^## ", RegexOption.MULTILINE)

/**
 * The notes for one meeting. When the transcript fits the model's context it is read whole; otherwise each part is
 * summarised first and the notes are written from the summaries (in order) plus the person's own notes.
 */
class NotesWriter(private val llm: Llm) {

    suspend fun write(
        input: EnhanceInput,
        onToken: (String) -> Unit = {},
        onPart: (part: Int, of: Int) -> Unit = { _, _ -> },
        earlier: List<PartSummary> = emptyList(),
        /** the tags the model may choose from, to find the meeting's details after the title; null: don't ask */
        vocabulary: List<String>? = null,
    ): NotesResult {
        currentCoroutineContext().ensureActive()
        val language = languageName(input.language)
        val summaryLanguage = languageName(input.summaryLanguage).ifEmpty { null }
        val minutes = if (input.segments.isEmpty()) null
        else (input.segments.maxOf { it.endMs } - input.segments.minOf { it.startMs }) / 60_000.0
        // one microphone in a room and no voice told apart: lines say "Audio" (Yogurt's phone recordings), not "You"
        val base = PromptInput(
            title = input.title, attendees = input.attendees, mine = input.mine, transcript = "", language = language,
            note = input.note, summaryLanguage = summaryLanguage, me = input.me, minutes = minutes,
            spelling = input.spelling, oneMic = false, small = llm.isSmall(),
        )
        var transcript = transcriptText(input.segments)
        // worked out here, from the lines themselves: once a long meeting is notes on its parts there are none to tell by
        val noYou = noYouIn(transcript)
        var parts = false

        for (round in 0 until 3) {
            val lines = transcript.split("\n")
            val done = if (round == 0) reusable(lines, earlier) else emptyList()
            val counted = llm.count(listOf(enhancePrompt(base.copy(noYou = noYou, transcript = "", parts = parts))) + lines)
            currentCoroutineContext().ensureActive()
            val overhead = counted.first()
            val lineTokens = counted.drop(1)
            val total = lineTokens.sumOf { it + 1 }
            // parts summarised during the meeting mean it was too long already: those are used even if it fits now
            if (done.isEmpty() && overhead + total + NOTES_TOKENS <= llm.contextSize) break
            val max = partBudget(language)
            val from = done.sumOf { it.lines.size }
            val rest = lineTokens.drop(from).sumOf { it + 1 }
            // even parts read better than one full part and a scrap
            val target = if (rest == 0) max else min(max, ceil(rest / ceil(rest.toDouble() / max)).toInt() + 256)
            val known = lines.zip(lineTokens).toMap()
            val count = { s: String -> known[s] ?: roughTokens(s) }
            val pieces = if (from < lines.size) splitForContext(lines.drop(from).joinToString("\n"), target, count) else emptyList()
            val summaries = done.map { it.summary }.toMutableList()
            for (piece in pieces) {
                currentCoroutineContext().ensureActive()
                val n = summaries.size + 1
                onPart(n, done.size + pieces.size)
                summaries += tidyNotes(llm.chat(summaryPrompt(piece, n, language), {}, ChatOptions(summary = true, maxTokens = SUMMARY_TOKENS)))
            }
            currentCoroutineContext().ensureActive()
            transcript = summaries.mapIndexed { i, s -> "Part ${i + 1}:\n$s" }.joinToString("\n")
            parts = true
        }

        val prompt = enhancePrompt(base.copy(noYou = noYou, transcript = transcript, parts = parts))
        val rewrite = !input.note.isNullOrBlank()
        var md = tidyNotes(llm.chat(prompt, onToken, ChatOptions(maxTokens = NOTES_TOKENS)), keepProse = rewrite)
        currentCoroutineContext().ensureActive()
        val written = md

        // The model sometimes stops before the next steps (it samples): ask for just that part, after what it wrote.
        // Notes with three sections or more and still none had none to give.
        if (md.isNotEmpty() && !OWNER.containsMatchIn(md) && SECTION.findAll(md).count() < 3) {
            // shown as it is written only once it starts like the section, so a chatty answer never flashes up
            val held = StringBuilder()
            var showing = false
            val show: (String) -> Unit = { t ->
                if (showing) onToken(t)
                else {
                    held.append(t)
                    if (held.trimStart().startsWith("#")) { showing = true; onToken("\n" + held.trimStart()) }
                }
            }
            val ask = buildList {
                add(nextStepsPrompt(if (summaryLanguage != null) "the same language as the notes; write the bullets in that language too" else language, noYou))
                addAll(rewriteInstruction(input.note))
                if (rewrite) add("If that instruction excludes next steps, answer only NONE.")
            }.joinToString("\n")
            val more = tidyNotes(llm.chat(ask, show, ChatOptions(maxTokens = 400, before = listOf(prompt, md))))
            currentCoroutineContext().ensureActive()
            // only a real next-steps list is kept; anything else it said is dropped
            if (OWNER.containsMatchIn(more)) md = "$md\n$more"
        }

        // a title is nice to have: one that fails or comes out empty leaves the meeting's as it is
        val title = if (written.isEmpty()) "" else runCatching {
            val ask = buildList {
                add(titlePrompt(if (summaryLanguage != null) "" else language, input.me.orEmpty(), input.attendees))
                if (rewrite) {
                    add("Use the language requested in this rewrite instruction for the title too; its other requests apply only to the notes:")
                    add(JsonPrimitive(input.note!!.take(REWRITE_NOTE_MAX).trim()).toString())
                }
            }.joinToString("\n")
            cleanTitle(llm.chat(ask, {}, ChatOptions(maxTokens = 40, before = listOf(prompt, written), temperature = 0.3f)), input.me.orEmpty())
        }.getOrElse { e -> if (e is CancellationException) throw e else "" }

        // its details, following on from the notes like the title (the model has the transcript in mind): nice to have too
        val found = if (written.isEmpty() || vocabulary == null) null else runCatching {
            DetailsPrompt.parse(
                llm.chat(DetailsPrompt.question(vocabulary), {}, ChatOptions(maxTokens = DetailsPrompt.MAX_TOKENS, before = listOf(prompt, written), temperature = 0.2f)),
                vocabulary,
            )
        }.getOrElse { e -> if (e is CancellationException) throw e else null }

        return NotesResult(markdown = md, title = title.ifEmpty { null }, found = found)
    }

    /** the biggest part of a long meeting, in tokens */
    private suspend fun partBudget(language: String): Int {
        val overhead = llm.count(listOf(summaryPrompt("", 1, language))).first()
        return maxOf(500, min(MAX_PART_TOKENS, llm.contextSize - overhead - SUMMARY_TOKENS - 64))
    }
}
