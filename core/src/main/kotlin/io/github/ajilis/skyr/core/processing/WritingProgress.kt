package io.github.ajilis.skyr.core.processing

import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.Llm
import kotlin.math.exp

/**
 * How far the documents of a meeting are written, 0..1, for the progress bar. Each call to the model first reads its
 * prompt, then writes. The reading is counted exactly: the engine says how much of the prompt it has read (a long
 * transcript takes minutes on a phone). The writing is counted against the length such an answer usually has, which
 * can't be known before: past most of it the bar slows down rather than stops, and it never reaches the end before
 * the document does. The documents share the bar equally; within one, a long meeting's parts come first, then the
 * document itself, then the short questions that follow on from it (a title, the details).
 *
 * [report] gets the new value each time it moves by half a percent or more, never a smaller one than before.
 */
class WritingProgress(private val documents: Int, private val report: (Float) -> Unit) {
    private var index = 0
    /** how far the current document is, 0..1 */
    private var inDocument = 0f
    /** the parts of a long meeting summarised before the document (0: read whole), and the one being summarised */
    private var parts = 0
    private var part = 0
    private var mainDone = false
    private var shown = -1

    /** the [i]th of the documents (from 0) starts */
    fun document(i: Int) {
        index = i
        inDocument = 0f
        parts = 0
        part = 0
        mainDone = false
        push()
    }

    /** part [n] (from 1) of a long meeting's [of] is being summarised */
    fun part(n: Int, of: Int) {
        parts = of
        part = n
    }

    /** the current document is written */
    fun documentDone() {
        inDocument = 1f
        push()
    }

    /** [llm], with each of its calls counted here */
    fun wrap(llm: Llm): Llm = object : Llm by llm {
        override suspend fun chat(prompt: String, onToken: (String) -> Unit, options: ChatOptions): String {
            val call = Call(options)
            val (from, to) = span(options)
            fun move() {
                inDocument = maxOf(inDocument, from + (to - from) * call.progress())
                push()
            }
            val answer = llm.chat(
                prompt,
                { text -> call.wrote(text); move(); onToken(text) },
                options.copy(onRead = { done, total -> call.read(done, total); move(); options.onRead?.invoke(done, total) }),
            )
            call.end()
            move()
            if (!options.summary && options.before.isEmpty()) mainDone = true
            return answer
        }
    }

    /** the slice of the current document a call with [options] fills */
    private fun span(options: ChatOptions): Pair<Float, Float> {
        val partsEnd = if (parts > 0) MAIN_END * parts / (parts + 1f) else 0f
        return when {
            options.summary && parts > 0 -> {
                val each = partsEnd / parts
                val n = part.coerceIn(1, parts)
                each * (n - 1) to each * n
            }
            // a question following on from the document (its title, its details): half of what is left
            options.before.isNotEmpty() || mainDone -> inDocument to inDocument + (1f - inDocument) / 2
            else -> partsEnd to MAIN_END
        }
    }

    private fun push() {
        val overall = ((index + inDocument) / documents.coerceAtLeast(1)).coerceIn(0f, 1f)
        val step = (overall * 200).toInt()
        if (step > shown) {
            shown = step
            report(overall)
        }
    }

    /** one call: its reading, then its writing, each weighed by the time it takes */
    private class Call(options: ChatOptions) {
        /** the tokens such an answer usually has: a share of what it may write */
        private val expected = ((options.maxTokens ?: DEFAULT_MAX_TOKENS) * when {
            options.summary -> 0.5f
            options.before.isNotEmpty() -> 0.3f
            else -> 0.4f
        }).coerceAtLeast(8f)
        private var readCost = 0f
        private var read = 0f
        private var chars = 0
        private var ended = false

        fun read(done: Int, total: Int) {
            // a token is read many times faster than one is written
            if (readCost == 0f) readCost = total / READ_SPEEDUP
            read = (done.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
        }

        fun wrote(text: String) {
            read = 1f
            chars += text.length
        }

        fun end() {
            ended = true
        }

        fun progress(): Float {
            if (ended) return 1f
            val written = slowing(chars / CHARS_PER_TOKEN / expected)
            return (readCost * read + expected * written) / (readCost + expected)
        }
    }

    companion object {
        /** the document itself ends here; the questions after it fill the rest */
        private const val MAIN_END = 0.9f
        private const val READ_SPEEDUP = 8f
        private const val CHARS_PER_TOKEN = 3.5f
        private const val DEFAULT_MAX_TOKENS = 1500

        /** [x] as it is up to 0.8, then closer and closer to 1 without reaching it */
        fun slowing(x: Float): Float = if (x <= 0.8f) x.coerceAtLeast(0f) else 1f - 0.2f * exp(-(x - 0.8f) / 0.2f)
    }
}
