/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/library/prompt.ts, library/chunks.ts and
 * askAbout.ts at commit d72d90fa4ba75573581201e95e543ed1907bcae4. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 *
 * Ask (milestone M5): questions across meetings, answered from the parts of them a search found, with [n] citations.
 * Only "About you" changes from Yogurt: it says where Skyr runs.
 */
package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.notes.peopleRule
import io.github.ajilis.skyr.core.transcript.Speakers
import io.github.ajilis.skyr.core.transcript.clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Who Ask is. Kept short, since every question reads it. Never translated. */
const val ABOUT_ASK =
    "About you: you are Ask, in Skyr, a private meeting notes app that runs entirely on this phone. You answer questions about the person's meetings (transcripts, notes, summaries) and cite them. You can't join calls, browse the web or change settings. Asked about yourself or what you can do, answer briefly from this, not from the meetings."

/**
 * The same instructions every time, byte for byte, so the model keeps them read from one question to the next and
 * only reads the sources and question that follow.
 */
val LIBRARY_HEAD: String = listOf(
    ABOUT_ASK,
    "",
    "You answer questions about the person's own meetings. After these instructions come parts of their meetings that were found for the question, grouped by meeting, each part numbered like [1]: pieces of transcripts, or the notes written after a meeting. In a transcript each line starts with who said it: \"You\" is the person asking, a name is someone on the call, and \"Them\" is the other side of the call when no name is known.",
    "",
    "How to answer:",
    "- Answer in the language the question is written in.",
    "- Use only what is in these parts of their meetings. Never make anything up.",
    "- Talk about them the way a colleague would: \"your notes\", or a meeting by its name. Never \"the provided\" anything.",
    "- Asked how something went or what someone thought, give your judgement from what was said: the tone, the outcome, what was agreed, any concerns, the next steps. Cite what it rests on.",
    "- Only when nothing in them is about the question, say so in one sentence that names what you looked for, with no numbers, like \"I couldn't find anything about the venue booking in your meetings.\"",
    "- After each fact, put the number of the part it came from in square brackets, like [2]. Use only the numbers given.",
    "- Be brief and direct: a sentence or two, or short \"- \" bullets for a list. **Bold** only the key facts. No headings, no introduction, no closing line.",
    peopleRule.replace("the person these notes are for", "the person asking"),
    "- When asked to write something (an email, a message, a summary), write it in full, ready to use.",
    "",
    "<meetings>",
    "",
).joinToString("\n")

/**
 * one part of a meeting found for a question: a piece of transcript ([atMs] into the meeting: the line its words were
 * found on, else where it starts; [startMs]..[endMs] the whole piece) or its notes ([atMs] null)
 */
data class Item(
    val meetingId: String,
    val title: String,
    val startedAt: Long,
    val atMs: Long?,
    val text: String,
    val startMs: Long? = null,
    val endMs: Long? = null,
)

data class Turn(val question: String, val answer: String)

private val DAY = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.US)
private fun day(t: Long, zone: ZoneId) = DAY.format(Instant.ofEpochMilli(t).atZone(zone))

/** one [1] or [1, 2] */
val CITE = Regex("\\[(\\d+(?:\\s*,\\s*\\d+)*)\\]")

private fun uncited(answer: String) = answer.replace(CITE, "").replace(Regex(" +([.,;:!?])"), "$1").replace(Regex(" {2,}"), " ").trim()

/** meeting by meeting (best meeting first, its parts in the order they were said): five parts of one call are one call */
fun byMeeting(items: List<Item>): List<Item> =
    items.groupBy { it.meetingId }.values.flatMap { g -> g.sortedBy { it.atMs ?: -1 } }

fun libraryPrompt(items: List<Item>, question: String, history: List<Turn>, now: Long, spelling: String = "", zone: ZoneId = ZoneId.systemDefault()): String {
    val sources = if (items.isEmpty()) "No meetings matched this question." else {
        val meetings = items.map { it.meetingId }.toSet().size
        val parts = items.mapIndexed { k, it ->
            val heading = if (k == 0 || items[k - 1].meetingId != it.meetingId) "Meeting: ${it.title.ifEmpty { "Untitled" }} · ${day(it.startedAt, zone)}\n" else ""
            val label = "[${k + 1}] " + (if (it.atMs == null) "the meeting notes" else "${clock(it.atMs)} into the meeting")
            "$heading$label\n${it.text}"
        }
        "These come from $meetings ${if (meetings == 1) "meeting" else "meetings"}.\n\n${parts.joinToString("\n\n")}"
    }
    return buildList {
        add(LIBRARY_HEAD + sources)
        add("</meetings>")
        add("")
        add("Today is ${day(now, zone)}.")
        if (spelling.isNotEmpty()) add(spelling)
        add("Answer the question below from these meetings, with the numbers of the parts like [1].")
        if (history.isNotEmpty()) {
            add(""); add("Earlier in this chat:")
            history.forEach { h -> add("<asked>"); add(h.question); add("</asked>"); add("<answered>"); add(uncited(h.answer)); add("</answered>") }
        }
        add(""); add("<question>"); add(question); add("</question>")
    }.joinToString("\n")
}

/**
 * A transcript cut into pieces of about 300 words, for search across meetings: big enough to hold a point with what
 * led to it, small enough that the top dozen fit in one answer. Cuts fall where the speaker changes, so a piece reads
 * like the transcript the notes model knows (Yogurt: library/chunks.ts).
 */
const val CHUNK_WORDS = 300

private fun words(s: String) = s.split(Regex("\\s+")).count { it.isNotEmpty() }

fun chunkTranscript(segments: List<Segment>): List<Piece> {
    // turns, and a turn too long for one chunk as runs of its lines
    val units = mutableListOf<MutableList<Segment>>()
    for (s in segments) {
        val last = units.lastOrNull()
        val n = last?.sumOf { words(it.text) } ?: 0
        if (last != null && Speakers.label(last[0]) == Speakers.label(s) && n + words(s.text) <= CHUNK_WORDS) last += s else units += mutableListOf(s)
    }
    val chunks = mutableListOf<MutableList<Segment>>()
    var size = 0
    for (u in units) {
        val n = u.sumOf { words(it.text) }
        val last = chunks.lastOrNull()
        if (last != null && size + n <= CHUNK_WORDS) { last += u; size += n } else { chunks += u.toMutableList(); size = n }
    }
    return chunks.map { c ->
        Piece(
            startMs = c.first().startMs,
            endMs = c.maxOf { it.endMs },
            speakers = c.filter { it.speaker != null }.map { Speakers.label(it) }.distinct(),
            lines = c.toList(),
        )
    }
}
