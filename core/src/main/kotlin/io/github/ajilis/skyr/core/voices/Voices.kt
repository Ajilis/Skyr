/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/voices/run.ts, assign.ts and index.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 * On a phone every recording is a room heard on one microphone: every line with no name is told apart.
 */
package io.github.ajilis.skyr.core.voices

import io.github.ajilis.skyr.core.audio.WavReader
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.transcript.Speakers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** what a stretch of speech sounds like, as a vector (TitaNet); null when the stretch is too short to hear a voice in */
fun interface Embed {
    fun embed(samples: FloatArray): FloatArray?
}

/** The voice model (NVIDIA TitaNet through sherpa-onnx), loaded for one recording at a time. */
interface VoiceEmbedder {
    /** the model is on the phone and its library runs here */
    fun ready(): Boolean
    fun modelName(): String? = null
    /** runs [block] with the model loaded; let go after */
    suspend fun <T> open(block: suspend (Embed) -> T): T
}

const val RATE = 16000
private const val WIN_S = 1.5
private const val HOP_S = 0.75
/** a line shorter than this is not used to work out the voices: it is given to one of them afterwards */
private const val MIN_SPAN_S = 0.5
/** what is listened to for such a line: up to this much around its middle (its saved times are tighter than the speech) */
const val SHORT_WIN_S = 1.2
/** with less audio than this there is no voice to hear: the line goes with the line next to it in time */
private const val SHORT_MIN_S = 0.3
/** lines this long or longer carry a clear enough voice to build the groups from */
private const val ANCHOR_S = 2.0

data class Span(val startMs: Long, val endMs: Long)
data class VoiceTurn(val startMs: Long, val endMs: Long, val voice: Int)

/** where the windows of a stretch start, in seconds */
internal fun windowsOf(a: Double, b: Double): List<Double> {
    if (b - a <= WIN_S) return listOf(a)
    val starts = mutableListOf<Double>()
    var t = a
    while (t + WIN_S <= b + 1e-6) { starts += t; t += HOP_S }
    if (b - (starts.last() + WIN_S) > 0.25) starts += b - WIN_S
    return starts
}

/** the audio to listen to for a line too short to work the voices out from: around its middle, never into its neighbours */
internal fun shortWindow(lines: List<Span>, i: Int): Pair<Double, Double> {
    val l = lines[i]
    val mid = (l.startMs + l.endMs) / 2000.0
    val before = if (i > 0) min(lines[i - 1].endMs, l.startMs) / 1000.0 else 0.0
    val after = if (i + 1 < lines.size) max(lines[i + 1].startMs, l.endMs) / 1000.0 else Double.MAX_VALUE
    return max(before, mid - SHORT_WIN_S / 2) to min(after, mid + SHORT_WIN_S / 2)
}

private fun unit(v: DoubleArray): DoubleArray { var n = 0.0; for (x in v) n += x * x; n = sqrt(n).takeIf { it > 0 } ?: 1.0; return DoubleArray(v.size) { v[it] / n } }
private fun cos(a: FloatArray, b: DoubleArray): Double { var d = 0.0; var x = 0.0; var y = 0.0; for (i in a.indices) { d += a[i] * b[i]; x += a[i] * a[i]; y += b[i] * b[i] }; return d / (sqrt(x * y).takeIf { it > 0 } ?: 1.0) }

/** The voices of a recording: each line's voice, how many voices, and how many windows were listened to. */
class Told(val turns: List<VoiceTurn>, val voices: Int, val windows: Int)

/**
 * A voice for each line of [spans], from the recording [wav]: 1.5 s windows over each line long enough (what TitaNet
 * hears in them), grouped (clusterVoices), each line given the voice most of its windows have, voices with too little
 * speech folded into the nearest (foldSmall), then each short line given the voice it sounds nearest to.
 * [onProgress]: windows listened to, 0..1.
 */
suspend fun tellApart(
    wav: File,
    spans: List<Span>,
    embed: Embed,
    onProgress: (Float) -> Unit = {},
    levels: (Array<DoubleArray>, DoubleArray) -> List<Level> = ::spectralLevels,
): Told {
    val all = spans.sortedBy { it.startMs }
    val sorted = all.filter { it.endMs - it.startMs >= MIN_SPAN_S * 1000 }
    class Brief(val span: Span, val at: Pair<Double, Double>, var emb: FloatArray? = null)
    val brief = all.mapIndexedNotNull { i, s -> if (s.endMs - s.startMs >= MIN_SPAN_S * 1000) null else Brief(s, shortWindow(all, i)) }
    class Window(val span: Int, val a: Double, val b: Double, var emb: FloatArray? = null)
    val long = sorted.flatMapIndexed { i, s -> windowsOf(s.startMs / 1000.0, s.endMs / 1000.0).map { a -> Window(i, a, min(s.endMs / 1000.0, a + WIN_S)) } }
    val shortOnes = brief.filter { it.at.second - it.at.first >= SHORT_MIN_S }

    WavReader(wav).use { reader ->
        val total = long.size + shortOnes.size
        var done = 0
        fun samples(a: Double, b: Double): FloatArray? {
            val from = (a * RATE).toLong().coerceIn(0, reader.samples)
            val to = (b * RATE).toLong().coerceIn(from, reader.samples)
            return if (to - from < SHORT_MIN_S * RATE) null else reader.read(from, (to - from).toInt())
        }
        for (w in long) {
            currentCoroutineContext().ensureActive()
            w.emb = samples(w.a, w.b)?.let(embed::embed)
            if (++done % 20 == 0) onProgress(done.toFloat() / total)
        }
        for (s in shortOnes) {
            currentCoroutineContext().ensureActive()
            s.emb = samples(s.at.first, s.at.second)?.let(embed::embed)
            if (++done % 20 == 0) onProgress(done.toFloat() / total)
        }
        onProgress(1f)
    }
    val windows = long.filter { it.emb != null }
    if (windows.isEmpty()) return Told(emptyList(), 0, 0)

    // each line's own average of its windows
    fun lineOf(span: Int): Pair<Long, DoubleArray> {
        val mine = windows.filter { it.span == span }
        val emb = DoubleArray(mine[0].emb!!.size)
        for (w in mine) { val e = w.emb!!; var n = 0.0; for (x in e) n += x * x; n = sqrt(n).takeIf { it > 0 } ?: 1.0; for (i in emb.indices) emb[i] += e[i] / n }
        return (sorted[span].endMs - sorted[span].startMs) to emb
    }
    val heard = windows.map { it.span }.distinct()
    val anchors = windows.indices.filter { i -> sorted[windows[i].span].let { it.endMs - it.startMs } >= ANCHOR_S * 1000 }
    val (count, labels) = clusterVoices(windows.map { it.emb!! }, anchors, levels)
    val votes = HashMap<Int, IntArray>()
    windows.forEachIndexed { i, w -> votes.getOrPut(w.span) { IntArray(count) }[labels[i]]++ }
    val lineEmb = heard.associateWith { lineOf(it) }
    val (folded, voices) = foldSmall(heard.map { span ->
        val v = votes.getValue(span)
        val (ms, emb) = lineEmb.getValue(span)
        FloorLine(v.indices.maxBy { v[it] }, ms, emb)
    })
    val turns = heard.mapIndexed { i, span -> VoiceTurn(sorted[span].startMs, sorted[span].endMs, folded[i]) }
    // the lines too short to go by get the voice they sound nearest to, so none is left over as nobody's
    val centres = List(voices) { v ->
        val sum = DoubleArray(windows[0].emb!!.size)
        heard.forEachIndexed { i, span -> if (folded[i] == v) { val e = unit(lineEmb.getValue(span).second); for (k in sum.indices) sum[k] += e[k] } }
        sum
    }
    val placed = if (voices < 2 || turns.isEmpty()) emptyList() else brief.map { s ->
        val e = s.emb
        if (e != null) {
            var best = 0
            centres.forEachIndexed { v, c -> if (cos(e, c) > cos(e, centres[best])) best = v }
            VoiceTurn(s.span.startMs, s.span.endMs, best)
        } else {
            fun gap(t: VoiceTurn) = maxOf(0L, s.span.startMs - t.endMs, t.startMs - s.span.endMs)
            VoiceTurn(s.span.startMs, s.span.endMs, turns.minBy(::gap).voice)
        }
    }
    return Told((turns + placed).sortedBy { it.startMs }, voices, windows.size + shortOnes.count { it.emb != null })
}

/** a voice's number, as this pass gives it */
val LABEL = Regex("^Speaker (\\d+)$")

/** a line nobody is named on yet: no voice told apart ("Audio"), or a number an earlier pass gave */
fun unnamed(speaker: String?): Boolean = speaker == null || speaker == Speakers.AUDIO || LABEL.matches(speaker)

/** a name carries over to a voice's other lines when at least this many of its lines have it, and most of them */
private const val MIN_NAMED = 3
private const val MOST = 0.6
/** and no other name has this much of them: then two people may have been put together as one voice */
private const val OTHER = 0.2

/** the voice heard most over each line, or null when no turn covers it */
fun voiceOfLines(lines: List<Segment>, turns: List<VoiceTurn>): List<Int?> {
    val sorted = turns.sortedBy { it.startMs }
    return lines.map { l ->
        val time = HashMap<Int, Long>()
        for (t in sorted) {
            if (t.startMs >= l.endMs) break
            val o = min(l.endMs, t.endMs) - max(l.startMs, t.startMs)
            if (o > 0) time[t.voice] = (time[t.voice] ?: 0) + o
        }
        time.maxByOrNull { it.value }?.key
    }
}

/**
 * The speaker of each line once the voices are known: lines with a name keep it (one the person typed in); a voice
 * whose named lines are mostly one name gives that name to its other lines; any other voice is "Speaker N", the one
 * heard most first. One voice and nothing named: the lines stay as they are, there is no one to tell apart.
 */
fun nameVoices(lines: List<Segment>, turns: List<VoiceTurn>, voices: Int): List<String?> {
    val voiceOf = voiceOfLines(lines, turns)
    val open = lines.indices.filter { unnamed(lines[it].speaker) && voiceOf[it] != null }
    if (open.isEmpty()) return lines.map { it.speaker }
    // what each voice's named lines say
    val said = HashMap<Int, MutableMap<String, Int>>()
    lines.forEachIndexed { i, l ->
        val v = voiceOf[i] ?: return@forEachIndexed
        if (unnamed(l.speaker)) return@forEachIndexed
        val m = said.getOrPut(v) { mutableMapOf() }
        m[l.speaker!!] = (m[l.speaker] ?: 0) + 1
    }
    val nameOf = HashMap<Int, String>()
    for ((v, m) in said) {
        val total = m.values.sum()
        val ranked = m.entries.sortedByDescending { it.value }
        val (top, n) = ranked[0].key to ranked[0].value
        val second = ranked.getOrNull(1)?.value ?: 0
        if (n >= MIN_NAMED && n.toDouble() / total >= MOST && second.toDouble() / total < OTHER) nameOf[v] = top
    }
    if (voices <= 1 && nameOf.isEmpty()) return lines.map { it.speaker }
    var next = 1
    for (v in open.map { voiceOf[it]!! }.distinct().filter { it !in nameOf }.sorted()) nameOf[v] = "Speaker ${next++}"
    return lines.mapIndexed { i, l -> if (i in open) nameOf[voiceOf[i]!!] ?: l.speaker else l.speaker }
}

/**
 * Who said what, told apart by voice once the transcript is done, before the notes are written (they use the labels).
 * Lines with a name the person gave keep it; the others get "Speaker 1", "Speaker 2"… (or the name most of their voice's
 * lines carry). Nothing about a voice is kept once the pass is done.
 */
class VoiceSeparator(private val embedder: VoiceEmbedder) {
    class Result(val segments: List<Segment>, val voices: Int)

    fun ready() = embedder.ready()
    fun modelName() = embedder.modelName()

    /** the transcript with its speakers told apart; null when there was nothing to listen to */
    suspend fun separate(wav: File, segments: List<Segment>, onProgress: (Float) -> Unit = {}): Result? {
        val spans = segments.filter { unnamed(it.speaker) && it.endMs > it.startMs }.map { Span(it.startMs, it.endMs) }.distinct()
        if (spans.isEmpty()) return null
        val told = embedder.open { embed -> tellApart(wav, spans, embed, onProgress) }
        if (told.turns.isEmpty()) return null
        val names = nameVoices(segments, told.turns, told.voices)
        return Result(segments.mapIndexed { i, s -> if (names[i] == s.speaker) s else s.copy(speaker = names[i]) }, told.voices)
    }
}
