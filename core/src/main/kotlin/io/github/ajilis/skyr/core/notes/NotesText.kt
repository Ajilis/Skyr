/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/notes/enhance.ts at commit
 * d72d90fa4ba75573581201e95e543ed1907bcae4. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 *
 * Plain text in, plain text out: cutting a long transcript to fit the model, and cleaning what the model wrote.
 */
package io.github.ajilis.skyr.core.notes

import java.text.Normalizer
import kotlin.math.ceil

private val STRUCTURE = Regex("^\\s*(#{1,6}\\s|[-*+]\\s|\\d+[.)]\\s)")
private val INDENTED = Regex("^\\s{2,}\\S")
private val FENCE = Regex("^\\s*```")
private val LEAD_IN = Regex(
    "^\\s*(?:(?:sure|certainly|of course)[!.,:]?\\s*)?(?:here(?: is| are|['’]s)\\b.*\\b(?:notes|summary|version)\\b.*|(?:sure|certainly|of course)[!.:]?)\\s*$",
    RegexOption.IGNORE_CASE,
)
private val CLOSING = Regex(
    "^\\s*(?:let me know if you (?:need|want|would like)\\b|let me know if you['’]d like\\b|(?:i )?hope (?:this helps|these notes help)\\b|feel free to ask\\b)",
    RegexOption.IGNORE_CASE,
)

/**
 * What the model wrote, without a "Here are your notes" first line, code fences, a closing remark after the last
 * bullet, or blank lines. [keepProse]: a rewrite asked for free-form text, so only the wrapper phrases go.
 */
fun tidyNotes(md: String, keepProse: Boolean = false): String {
    val lines = md.replace(Regex("\r\n?"), "\n").split("\n")
        .filter { it.isNotBlank() && !FENCE.containsMatchIn(it) }
        .toMutableList()
    if (keepProse) {
        while (lines.isNotEmpty() && LEAD_IN.containsMatchIn(lines.first())) lines.removeAt(0)
        while (lines.isNotEmpty() && CLOSING.containsMatchIn(lines.last())) lines.removeAt(lines.lastIndex)
        return lines.joinToString("\n").trim()
    }
    val first = lines.indexOfFirst { STRUCTURE.containsMatchIn(it) }
    if (first == -1) return lines.joinToString("\n").trim()
    var last = lines.lastIndex
    while (last > first && !STRUCTURE.containsMatchIn(lines[last]) && !INDENTED.containsMatchIn(lines[last])) last--
    return lines.subList(first, last + 1).joinToString("\n").trim()
}

/** the title as the model wrote it, without quotes, a "Title:" label, heading or bold marks, or a closing period */
fun cleanTitle(raw: String, me: String = ""): String {
    var s = raw.replace("\r", "").split("\n").map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
    s = s.replace(Regex("^#+\\s*"), "")
        .replace(Regex("^(?:\\*\\*)?title(?:\\*\\*)?\\s*:\\s*", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\*\\*|__"), "")
        .trim()
    s = s.replace(Regex("^[\"'“”‘’«»「」『』]+|[\"'“”‘’«»「」『』]+$"), "").trim()
        .replace(Regex("[.。]+$"), "").trim()
    if (Regex("^none$", RegexOption.IGNORE_CASE).matches(s)) return ""
    // never the owner's name, even when the model ignores the prompt; checked before shortening can hide a match
    val owner = Normalizer.normalize(me.trim(), Normalizer.Form.NFKC).split(Regex("\\s+")).filter { it.isNotEmpty() }
    val normalized = Normalizer.normalize(s, Normalizer.Form.NFKC)
    if (owner.any { name -> Regex("(?<![\\p{L}\\p{N}])${Regex.escape(name)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE).containsMatchIn(normalized) }) return ""
    if (s.length > TITLE_CHARS) {
        s = s.take(TITLE_CHARS + 1).replace(Regex("\\s+\\S*$"), "").replace(Regex("[,;:\\s-]+$"), "")
    }
    return s
}

/**
 * Cuts a transcript ("Name: words" a line) into pieces of at most [maxTokens], only between turns.
 * A single turn longer than that is cut between sentences, each piece starting with who said it.
 */
fun splitForContext(transcript: String, maxTokens: Int, count: (String) -> Int): List<String> {
    if (count(transcript) <= maxTokens) return listOf(transcript)
    val turns = transcript.split("\n").flatMap { t -> if (count(t) <= maxTokens) listOf(t) else cutTurn(t, maxTokens, count) }
    val pieces = mutableListOf<String>()
    var cur = mutableListOf<String>()
    var size = 0
    for (t in turns) {
        val n = count(t) + 1 // +1 for the line break between turns
        if (cur.isNotEmpty() && size + n > maxTokens) { pieces += cur.joinToString("\n"); cur = mutableListOf(); size = 0 }
        cur += t; size += n
    }
    if (cur.isNotEmpty()) pieces += cur.joinToString("\n")
    return pieces
}

private val TURN = Regex("([^:]{1,60}: )([\\s\\S]*)")
private val SENTENCE = Regex("[^.!?。！？]+[.!?。！？]*\\s*")

fun cutTurn(turn: String, maxTokens: Int, count: (String) -> Int): List<String> {
    val m = TURN.matchEntire(turn)
    val who = m?.groupValues?.get(1) ?: ""
    val words = m?.groupValues?.get(2) ?: turn
    val sentences = SENTENCE.findAll(words).map { it.value }.toList().ifEmpty { listOf(words) }
    val out = mutableListOf<String>()
    var cur = ""
    for (s in sentences) {
        val next = cur + s
        if (cur.isNotEmpty() && count(who + next.trim()) > maxTokens) { out += who + cur.trim(); cur = s } else cur = next
    }
    if (cur.isNotBlank()) out += who + cur.trim()
    return out
}

/** A long meeting's part summarised while it was recorded: its transcript lines and the summary */
data class PartSummary(val lines: List<String>, val summary: String)

/** the earlier parts that cover the transcript's first lines, as long as they match it line for line */
fun reusable(lines: List<String>, earlier: List<PartSummary>): List<PartSummary> {
    val out = mutableListOf<PartSummary>()
    var at = 0
    for (p in earlier) {
        if (p.lines.isEmpty() || p.lines.withIndex().any { (k, l) -> lines.getOrNull(at + k) != l }) break
        out += p; at += p.lines.size
    }
    return out
}

/** the little words each language uses most, for telling a question's language without a model */
private val COMMON: Map<String, List<String>> = mapOf(
    "English" to listOf("the", "a", "an", "and", "is", "was", "of", "to", "what", "we", "it", "about", "did", "who"),
    "Spanish" to listOf("el", "la", "los", "las", "que", "qué", "de", "y", "en", "por", "para", "se", "una", "es", "sobre", "cuándo"),
    "French" to listOf("le", "les", "des", "et", "est", "que", "pour", "une", "dans", "sur", "qui", "pas", "du", "quand"),
    "German" to listOf("der", "die", "das", "und", "ist", "nicht", "wir", "ein", "eine", "über", "den", "zu", "mit", "wurde", "was"),
    "Portuguese" to listOf("o", "os", "as", "que", "de", "e", "não", "uma", "com", "você", "sobre", "foi"),
    "Italian" to listOf("il", "gli", "che", "di", "e", "non", "una", "per", "con", "sono", "è", "sul"),
    "Dutch" to listOf("het", "een", "en", "is", "niet", "van", "wat", "we", "zijn", "over", "werd"),
)

/** The language a text is in, by its script or its commonest little words; [fallback] when it can't tell */
fun guessLanguage(text: String, fallback: String): String {
    if (Regex("[\\p{IsHiragana}\\p{IsKatakana}]").containsMatchIn(text)) return "Japanese"
    if (Regex("\\p{IsHangul}").containsMatchIn(text)) return "Korean"
    if (Regex("\\p{IsHan}").containsMatchIn(text)) return "Chinese"
    val said = Regex("\\p{L}+").findAll(text.lowercase()).map { it.value }.toList()
    val scores = COMMON.map { (lang, list) -> lang to said.count { it in list } }.sortedByDescending { it.second }
    return if (scores[0].second > 0 && scores[0].second > scores[1].second) scores[0].first else fallback
}

/** rough token count when the model's tokenizer isn't at hand: about three characters a token, as Yogurt assumes */
fun roughTokens(text: String): Int = ceil(text.length / 3.0).toInt()
