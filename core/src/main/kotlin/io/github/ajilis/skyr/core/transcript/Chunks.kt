package io.github.ajilis.skyr.core.transcript

import io.github.ajilis.skyr.core.model.Segment

/**
 * A meeting's audio cut into pieces the speech models read one at a time: at most 30 seconds each (Whisper's window,
 * and short enough for Parakeet to keep its memory small on a phone), cut at the quietest moment of the last third so
 * a word is rarely split. Pieces with no sound at all are marked: they are skipped, and a speech model given silence
 * tends to make something up ("Thanks for watching!").
 */
data class AudioChunk(val startFrame: Int, val endFrame: Int, val silent: Boolean) {
    val frames get() = endFrame - startFrame
}

object ChunkPlanner {
    /** frames are 100 ms (see WavReader.frameLoudness) */
    const val FRAME_MS = 100L

    /**
     * HYPOTHESIS, like the silence detector's threshold: under 0.005 of full scale (about -46 dBFS) for a whole chunk
     * there is no speech to transcribe.
     */
    const val SILENT_RMS = 0.005f

    fun plan(loudness: FloatArray, maxFrames: Int = 300, minFrames: Int = 200): List<AudioChunk> {
        require(minFrames in 1..maxFrames)
        val chunks = mutableListOf<AudioChunk>()
        var start = 0
        while (start < loudness.size) {
            val end = if (loudness.size - start <= maxFrames) loudness.size else {
                // the quietest frame between minFrames and maxFrames from the start; the cut goes before it
                var best = start + minFrames
                for (f in start + minFrames until start + maxFrames) if (loudness[f] < loudness[best]) best = f
                best
            }
            var loudest = 0f
            for (f in start until end) loudest = maxOf(loudest, loudness[f])
            chunks += AudioChunk(start, end, silent = loudest < SILENT_RMS)
            start = end
        }
        return chunks
    }
}

/** A piece of text with its time, as a speech engine gives it: a Whisper line, or one Parakeet subword. */
data class TimedText(val startMs: Long, val endMs: Long, val text: String)

/**
 * Parakeet gives subwords ("▁Bon", "jour", "▁à", "▁tous", "."), each with its time; the transcript wants lines.
 * A new line starts at a word after the end of a sentence, after a pause, or when a line gets long.
 * (Yogurt builds its words and sentences from the same tokens in src/main/asr/parakeet.ts.)
 */
object PieceLines {
    private const val WORD_START = '▁'
    private val SENTENCE_END = Regex("[.?!…。？！]$")
    /** the model's own markers ("<unk>", "</s>"), not words */
    private val SPECIAL = Regex("^<[^<>\\s]+>$")

    fun build(pieces: List<TimedText>, pauseMs: Long = 1_200, maxWords: Int = 40): List<Segment> {
        val lines = mutableListOf<Segment>()
        val text = StringBuilder()
        var start = 0L
        var end = 0L
        var words = 0
        fun flush() {
            val line = text.toString().trim()
            if (line.isNotEmpty()) lines += Segment(start, end, line)
            text.clear()
            words = 0
        }
        for (p in pieces) {
            if (SPECIAL.matches(p.text)) continue
            val wordStart = p.text.startsWith(WORD_START)
            if (text.isNotEmpty() && wordStart &&
                (SENTENCE_END.containsMatchIn(text.trimEnd()) || p.startMs - end > pauseMs || words >= maxWords)
            ) flush()
            if (text.isEmpty()) start = p.startMs
            if (wordStart) words++
            text.append(p.text.replace(WORD_START, ' '))
            end = maxOf(end, p.endMs)
        }
        flush()
        return lines
    }
}
