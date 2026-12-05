package io.github.ajilis.skyr.core.engine

/**
 * Removes what a model writes that never belongs in an answer: its thinking and its control tags. Ported from
 * Yogurt's engine/control.ts, with its tests (ControlTextTest).
 *
 * Gemma 4 sometimes writes its own control tags as text: the end of its thinking (`<channel|>`), or a made-up tool
 * result (`<tool_response>…`). Qwen3 may open a thought (`<think>`) despite the empty one it is given. Only the exact
 * tags are matched, so `<b>` or `a < b` in an answer stay as written.
 */
object ControlText {
    private val TAGS = listOf(
        "<|channel>", "<|turn>", "<|tool_call>", "<|tool>", "<|think>",
        "<channel|>", "<turn|>", "<tool_call|>", "<tool|>", "<think|>", "</tool_response>",
    )
    private const val RESPONSE_OPEN = "<tool_response>"
    private val RESPONSE_ENDS = listOf("</tool_response>", "<tool_call|>")
    private const val END_OF_THOUGHT = "<channel|>"

    private fun alternation(items: List<String>) = items.joinToString("|") { Regex.escape(it) }
    private val ANY_TAG = Regex(alternation(TAGS))
    // \z, not $: the end of the text, as $ is in JavaScript (in Java $ also matches before a final line break)
    private val MADE_UP_RESULT = Regex("${Regex.escape(RESPONSE_OPEN)}[\\s\\S]*?(${alternation(RESPONSE_ENDS)}|\\z)")
    private val OPEN_THOUGHT = Regex("<\\|channel>(thought\\n?)?[\\s\\S]*?(<channel\\|>|\\z)")

    /**
     * In long chats Gemma sometimes opens its thinking with a made-up tag, as text (`<thought`, `<think>`), and the
     * thought turned into the reply. At the very start of a reply, these mean thinking up to its end (or all of it).
     */
    private val OPENERS = listOf(
        "<|channel>thought", "<|channel|>thought", "<channel>thought", "<channel|>thought",
        "<|thought|>", "<|thought>", "<thought>", "<thought", "<think>", "<think",
    )
    private val CLOSERS = listOf("<channel|>", "</thought>", "</think>", "<|/thought|>")

    private const val MAYBE = -1

    /** JavaScript's \w: ASCII letters, digits and _ */
    private fun word(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'

    /** the opener a reply starts with: its length, [MAYBE] while more text could still make one, or 0 */
    private fun opener(text: String, final: Boolean): Int {
        for (o in OPENERS) {
            if (text.startsWith(o)) {
                val next = text.getOrNull(o.length)
                val endsInWord = word(o.last())
                if (next == null) {
                    if (!final && endsInWord) return MAYBE
                    return o.length
                }
                if (!endsInWord || !(word(next) || next == '-')) return o.length
            } else if (!final && o.startsWith(text)) {
                return MAYBE
            }
        }
        return 0
    }

    /** where the first closing tag is, and its length */
    private fun firstCloser(text: String): Pair<Int, Int>? =
        CLOSERS.map { text.indexOf(it) to it.length }.filter { it.first != -1 }.minByOrNull { it.first }

    /** the reply without control tags; text before the last end-of-thinking tag was thinking, not the answer */
    fun cleanAnswer(text: String): String {
        var t = text
        val start = t.trimStart()
        val open = opener(start, true)
        if (open > 0) {
            val rest = start.substring(open)
            val close = firstCloser(rest)
            t = if (close != null) rest.substring(close.first + close.second) else ""
        }
        t = t.replace(MADE_UP_RESULT, "").replace(OPEN_THOUGHT, END_OF_THOUGHT)
        val i = t.lastIndexOf(END_OF_THOUGHT)
        if (i != -1) {
            val after = t.substring(i + END_OF_THOUGHT.length)
            t = if (after.replace(ANY_TAG, "").trim().isNotEmpty()) after else t.substring(0, i)
        }
        val out = t.replace(ANY_TAG, "").trim()
        // what follows the end of thinking starts like a new reply, and can open with a made-up thinking tag too
        return if (out != text && opener(out, true) > 0) cleanAnswer(out) else out
    }

    /** The same while streaming: a `<` that could start a tag is held back until it's clear; a thought goes to [onThought]. */
    class Stream(private val onThought: (String) -> Unit = {}) {
        private var buf = ""
        private var inResult = false
        private var state = State.START

        private enum class State { START, THOUGHT, ANSWER }

        /** the part of the answer that is now sure, possibly empty */
        fun push(chunk: String): String {
            buf += chunk
            val out = StringBuilder()
            while (true) {
                if (state == State.START) {
                    val s = buf.trimStart()
                    if (s.isEmpty()) return out.toString()
                    val open = opener(s, false)
                    if (open == MAYBE) return out.toString()
                    if (open > 0) {
                        buf = s.substring(open)
                        state = State.THOUGHT
                    } else {
                        buf = s
                        state = State.ANSWER
                    }
                    continue
                }
                if (state == State.THOUGHT) {
                    val close = firstCloser(buf)
                    if (close == null) {
                        // keep a tail that could be the start of a closing tag
                        val keep = minOf(buf.length, 12)
                        if (buf.length > keep) onThought(buf.substring(0, buf.length - keep))
                        buf = buf.substring(buf.length - keep)
                        return out.toString()
                    }
                    if (close.first > 0) onThought(buf.substring(0, close.first))
                    // what follows starts like a new reply (its leading blank lines go)
                    buf = buf.substring(close.first + close.second)
                    state = State.START
                    continue
                }
                if (inResult) {
                    val end = RESPONSE_ENDS.map { buf.indexOf(it) to it.length }.filter { it.first != -1 }.minByOrNull { it.first }
                    if (end == null) {
                        buf = buf.takeLast(16)
                        return out.toString()
                    }
                    buf = buf.substring(end.first + end.second)
                    inResult = false
                    continue
                }
                val i = buf.indexOf('<')
                if (i == -1) {
                    out.append(buf)
                    buf = ""
                    return out.toString()
                }
                out.append(buf, 0, i)
                buf = buf.substring(i)
                val tag = TAGS.firstOrNull { buf.startsWith(it) }
                // after the end of thinking, a new reply starts (it can open with a made-up thinking tag)
                if (tag != null) {
                    buf = buf.substring(tag.length)
                    if (tag == END_OF_THOUGHT) state = State.START
                    continue
                }
                if (buf.startsWith(RESPONSE_OPEN)) {
                    buf = buf.substring(RESPONSE_OPEN.length)
                    inResult = true
                    continue
                }
                if ((TAGS + RESPONSE_OPEN).any { it.startsWith(buf) }) return out.toString()
                out.append('<')
                buf = buf.substring(1)
            }
        }

        /** what was held back, once the answer is complete */
        fun end(): String {
            var rest = if (inResult) "" else buf
            if (state == State.START && opener(rest.trimStart(), true) > 0) {
                onThought(rest.trimStart())
                rest = ""
            }
            if (state == State.THOUGHT) {
                if (rest.isNotEmpty()) onThought(rest)
                rest = ""
            }
            buf = ""
            return rest
        }
    }
}
