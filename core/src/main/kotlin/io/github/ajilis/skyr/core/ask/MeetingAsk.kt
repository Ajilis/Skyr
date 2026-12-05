/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/chat.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 * Not ported: respelling with the person's vocabulary, and reading a meeting in ahead of the question.
 */
package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.model.Person
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.notes.TRANSCRIPT_HEAD
import io.github.ajilis.skyr.core.notes.peopleRuleFor
import io.github.ajilis.skyr.core.transcript.Speakers
import io.github.ajilis.skyr.core.transcript.hasSpeakerLines
import io.github.ajilis.skyr.core.transcript.hasThemLines
import io.github.ajilis.skyr.core.transcript.transcriptText
import kotlin.math.ln

/**
 * Questions about one meeting, answered by the notes model from its transcript and notes. The prompt starts exactly
 * like the notes prompt (TRANSCRIPT_HEAD and the transcript), so a question right after the notes only reads what is
 * new: the model already holds the transcript. Anything about the question comes last. Prompts go to the model and are
 * never translated.
 */

/** the longest answer */
const val ANSWER_TOKENS = 1024
/** earlier questions carried along: enough to follow up, not so many that they crowd the transcript */
const val HISTORY_TURNS = 6
/** room kept for the tokenizer guessing low */
const val MARGIN_TOKENS = 256

/** how a transcript cut to the parts that matter starts */
const val EXCERPT_HEAD =
    "Here are parts of the transcript of a meeting, the ones that matter most to the question below (\"…\" is where lines were left out). Each line starts with who said it: \"You\" is the person who recorded it, a name is someone on the call, and \"Them\" is the other side of the call when no name is known. \"Audio\" is an uploaded recording with no identified speakers.\n<transcript>\n"

/**
 * The most transcript a meeting too long to read whole gets for one question: Yogurt measured that filling the whole
 * window made the first word wait minutes, for answers only a little more correct.
 */
const val EXCERPT_TOKENS = 8000
/** the best matches widened around first, so lines that share only a common word don't take all the room */
private const val TOP_HITS = 3
/** matches used at all */
private const val HITS_USED = 8

private val CJK = Regex("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]")
/** a safe guess at tokens where the model's count isn't known */
fun guessTokens(s: String): Int { val n = CJK.findAll(s).count(); return n + (s.length - n + 2) / 3 }

private class Spoken(val text: String, val ids: List<Int>)

/** turns as the notes prompt has them, with the lines under each */
private fun turnsOf(segments: List<Segment>): List<Spoken> {
    val groups = mutableListOf<MutableList<Int>>()
    segments.forEachIndexed { i, s ->
        val last = groups.lastOrNull()
        if (last != null && Speakers.label(segments[last[0]]) == Speakers.label(s)) last += i else groups += mutableListOf(i)
    }
    return groups.map { g -> Spoken(transcriptText(g.map { segments[it] }), g) }
}

/** the lines holding the question's words, best first (the rarer a word, the more it counts) */
fun lineHits(segments: List<Segment>, question: String): List<Int> {
    val words = wordsOf(question)
    if (words.isEmpty()) return emptyList()
    val lines = segments.map { s -> tokensOf(s.text).mapTo(HashSet(), ::stem) }
    val df = words.associateWith { w -> lines.count { w in it } }.filterValues { it > 0 }
    val weight = df.mapValues { (_, n) -> ln(1.0 + lines.size.toDouble() / n) }
    return lines.indices.map { i -> i to weight.entries.sumOf { (w, wt) -> if (w in lines[i]) wt else 0.0 } }
        .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
}

/** What follows the transcript: the meeting, and its notes (or what sums it up) */
fun contextTail(title: String, attendees: List<Person>, notes: String?): String = buildList {
    add("</transcript>")
    add("")
    add("Meeting: ${title.ifBlank { "Untitled" }}")
    val people = attendees.map { it.name }.filter { it.isNotBlank() }
    add("People invited: ${if (people.isEmpty()) "not known" else people.joinToString(", ")}.")
    notes?.trim()?.takeIf { it.isNotEmpty() }?.let { add(""); add("The notes on this meeting:"); add("<notes>"); add(it); add("</notes>") }
}.joinToString("\n")

/**
 * What the model reads to answer: the transcript, then the meeting and its notes. The whole transcript when it fits
 * [maxTokens]; otherwise the turns around the lines that say the question's words ([hits], best first), or the latest
 * turns when none do.
 */
fun chatContext(segments: List<Segment>, tail: String, maxTokens: Int, hits: List<Int> = emptyList(), count: (String) -> Int = ::guessTokens): String {
    val turns = turnsOf(segments)
    val cost = { s: String -> count(s) + 1 }
    if (count(TRANSCRIPT_HEAD) + turns.sumOf { cost(it.text) } + count(tail) <= maxTokens) {
        return TRANSCRIPT_HEAD + turns.joinToString("\n") { it.text } + "\n" + tail
    }
    val budget = minOf(EXCERPT_TOKENS, maxTokens - count(EXCERPT_HEAD) - count(tail))
    // a turn too big to share the room (a long monologue, or a recording no voice is told apart in) goes line by line
    val units = turns.flatMap { t ->
        if (cost(t.text) <= budget / 4 || t.ids.size < 2) listOf(t)
        else t.ids.map { id -> Spoken(transcriptText(listOf(segments[id])), listOf(id)) }
    }
    val at = HashMap<Int, Int>()
    units.forEachIndexed { i, u -> u.ids.forEach { at[it] = i } }
    val hit = hits.mapNotNull { at[it] }.distinct().take(HITS_USED)
    val chosen = sortedSetOf<Int>()
    var used = 0
    fun take(i: Int) {
        if (i < 0 || i >= units.size || i in chosen) return
        val n = cost(units[i].text)
        if (used + n > budget) return
        chosen += i; used += n
    }
    if (hit.isNotEmpty()) {
        // the best few with the turns around them first, then each hit, widening while there is room
        for (h in hit.take(TOP_HITS)) for (r in 0..2) { take(h - r); if (r > 0) take(h + r) }
        var r = 0
        while (r < units.size && used < budget) { for (h in hit) { take(h - r); if (r > 0) take(h + r) }; r++ }
    } else {
        var i = units.size - 1
        while (i >= 0 && used < budget) { take(i); i-- }
    }
    val kept = chosen.toList()
    val lines = mutableListOf<String>()
    kept.forEachIndexed { k, i ->
        if (i > (if (k > 0) kept[k - 1] + 1 else 0)) lines += "…"
        lines += units[i].text
    }
    if (kept.isNotEmpty() && kept.last() < units.size - 1) lines += "…"
    return EXCERPT_HEAD + lines.joinToString("\n") + "\n" + tail
}

/** the question about this meeting, after its context: nothing before it depends on the question */
fun chatPrompt(context: String, question: String, history: List<Turn>): String = buildList {
    add(context)
    add("")
    add("Answer the question below about this meeting, for the person who recorded it (\"You\" in the transcript).")
    if (history.isNotEmpty()) {
        add(""); add("Earlier in this chat:")
        history.forEach { h -> add("<asked>"); add(h.question); add("</asked>"); add("<answered>"); add(h.answer); add("</answered>") }
    }
    add("")
    // after the transcript, not before it: the start stays the notes prompt's, so the model keeps the meeting read
    add(ABOUT_ASK)
    add("")
    add("How to answer:")
    add("- Answer in the language the question is written in.")
    add("- Use only what was said in the meeting and what is in the notes. If the answer is not there, say so in a sentence. Never make anything up.")
    add("- Be brief and direct: a sentence or two, or short \"- \" bullets for a list. **Bold** only the key facts. No headings, no introduction, no closing line.")
    add(peopleRuleFor(unnamed = hasThemLines(context), voices = hasSpeakerLines(context)).replace("the person these notes are for", "the person asking"))
    add("- When asked to write something (an email, a message, a summary), write it in full, ready to use.")
    add("")
    add("<question>")
    add(question)
    add("</question>")
}.joinToString("\n")
