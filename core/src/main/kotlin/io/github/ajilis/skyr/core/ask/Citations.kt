/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/shared/citations.ts and answerPreamble.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 * Skyr adds the French openings small models write.
 */
package io.github.ajilis.skyr.core.ask

/**
 * Citations in an answer across meetings: [1], [2, 3] point at the numbered sources it was given. Tidied the same way
 * on screen as it is written and in what is saved, so a mark never shows that would later go.
 */

/** citations side by side ("[1][2] [3]"), or listed ("[1], [2] and [3]"): read as one */
private val RUN = Regex("\\[\\d+(?:\\s*,\\s*\\d+)*\\](?:\\s*(?:,|;|&|and|et)?\\s*\\[\\d+(?:\\s*,\\s*\\d+)*\\])*")
/** with this many meetings or more found, a citation naming most of them is a pile, not a source */
private const val PILE_FROM = 4

private fun numbers(run: String): List<Int> = CITE.findAll(run).flatMap { m -> m.groupValues[1].split(',').mapNotNull { it.trim().toIntOrNull() } }.toList()

/** the source numbers an answer cites, in order, each once */
fun citedIn(answer: String): List<Int> = numbers(answer).distinct()

/**
 * The answer with each run of citations as one: numbers that were never given out (a small model sometimes makes one
 * up), a meeting cited once however many of its parts were (its first part wins), and a pile naming most of the
 * meetings dropped (a small model cites everything it was given, even when it says nothing there answers).
 */
fun tidyCitations(answer: String, sources: List<Source>): String {
    val meetingOf = sources.associate { it.n to it.meetingId }
    val meetings = meetingOf.values.toSet().size
    return RUN.replace(answer) { run ->
        val seen = mutableSetOf<String>()
        val kept = numbers(run.value).filter { n ->
            val m = meetingOf[n] ?: return@filter false
            seen.add(m)
        }
        if (meetings >= PILE_FROM && seen.size > meetings / 2.0) "" else if (kept.isEmpty()) "" else "[${kept.joinToString(", ")}]"
    }.replace(Regex(" +([.,;:!?])"), "$1").replace(Regex(" +$", RegexOption.MULTILINE), "").replace(Regex(" {2,}"), " ")
}

/** an answer while it is written: a citation still being typed ("[1, ") waits */
fun liveCitations(answer: String, sources: List<Source>): String = tidyCitations(answer.replace(Regex("\\[[\\d,\\s]*$"), ""), sources)

/**
 * Small models open an answer with where it came from ("Based on the provided transcript:", "D'après la
 * transcription,") even when told not to. The person sees their own meetings, not a "provided transcript", so that
 * opening goes. Only an opening that names the sources themselves goes: "Based on what Dana said, …" stays.
 */
private val LEAD_EN = Regex(
    "^\\s*(?:based on|according to|going by)\\s+(?:the\\s+)?(?:provided\\s+|given\\s+|available\\s+|above\\s+)?(?:meeting\\s+)?(?:transcripts?|sources?|notes|meetings?|context|excerpts?|information|records?)(?:\\s+(?:provided|given|above|available))?(?:,?\\s+here(?:'s| is| are)\\b[^:\\n]{0,80})?\\s*([:,])[ \\t]*",
    RegexOption.IGNORE_CASE,
)
private val LEAD_FR = Regex(
    "^\\s*(?:d['’]apr[eè]s|selon|en (?:me|se|nous) basant sur|sur la base d(?:es|u|e la|e l['’])|au vu d(?:es|u|e la|e l['’]))\\s+(?:l[ae]\\s+|l['’]\\s*|les\\s+|ces\\s+|vos\\s+|votre\\s+)?(?:extraits?|transcriptions?|notes|r[ée]unions?|sources?|informations?|[ée]l[ée]ments?|passages?|documents?|comptes?[ -]rendus?|contexte)(?:\\s+(?:fourni(?:e|s|es)?|disponibles?|ci-dessus|donn[ée](?:e|s|es)?))?\\s*([:,])[ \\t]*",
    RegexOption.IGNORE_CASE,
)
private val OPENERS = listOf("based on ", "according to ", "going by ", "d'après ", "d’après ", "selon ", "en me basant ", "en se basant ", "sur la base ", "au vu ")
/** past this many characters without a colon or comma, the start is no such opening */
private const val DECIDED_AT = 120

/** The answer without that opening. While it streams, the first words wait until it is clear they aren't one. */
fun withoutPreamble(text: String, streaming: Boolean = false): String {
    val m = LEAD_EN.find(text) ?: LEAD_FR.find(text)
    if (m != null) {
        val rest = text.substring(m.range.last + 1).trimStart()
        return if (m.groupValues[1] == "," && rest.isNotEmpty()) rest.replaceFirstChar { it.uppercaseChar() } else rest
    }
    if (streaming) {
        val start = text.trimStart().lowercase()
        val mayBe = OPENERS.any { it.startsWith(start) || start.startsWith(it) }
        if (mayBe && start.length < DECIDED_AT && !Regex("[:,.\\n]").containsMatchIn(start)) return ""
    }
    return text
}
