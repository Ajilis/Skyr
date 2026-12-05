package io.github.ajilis.skyr.core.transcript

import io.github.ajilis.skyr.core.model.Segment
import java.util.Locale

/**
 * How transcript lines are named for the models. Labels stay in English: they go into prompts, which are never
 * translated (the screen shows its own words for them).
 */
object Speakers {
    /** a line from the phone's one microphone, no voice told apart: Yogurt labels phone recordings the same way */
    const val AUDIO = "Audio"

    fun label(s: Segment): String = s.speaker?.trim()?.takeIf { it.isNotEmpty() } ?: AUDIO
}

private val THEM_LINE = Regex("^Them: ", RegexOption.MULTILINE)
private val SPEAKER_LINE = Regex("^Speaker \\d+: ", RegexOption.MULTILINE)
private val YOU_LINE = Regex("^You: ", RegexOption.MULTILINE)

/** "Name: …" a turn, a voice's consecutive lines merged into one (Yogurt: notes/enhance.ts transcriptText) */
fun transcriptText(segments: List<Segment>): String {
    val turns = mutableListOf<Pair<String, StringBuilder>>()
    for (s in segments) {
        val who = Speakers.label(s)
        val last = turns.lastOrNull()
        if (last != null && last.first == who) last.second.append(' ').append(s.text)
        else turns += who to StringBuilder(s.text)
    }
    return turns.joinToString("\n") { (who, text) -> "$who: $text" }
}

/** voices told apart and none of them is "You" (Yogurt: noYouIn) */
fun noYouIn(transcript: String): Boolean = SPEAKER_LINE.containsMatchIn(transcript) && !YOU_LINE.containsMatchIn(transcript)

internal fun hasThemLines(transcript: String) = THEM_LINE.containsMatchIn(transcript)
internal fun hasSpeakerLines(transcript: String) = SPEAKER_LINE.containsMatchIn(transcript)
internal fun hasYouLines(transcript: String) = YOU_LINE.containsMatchIn(transcript)

/** "4:05" or "1:02:03", for a time into a meeting */
fun clock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}
