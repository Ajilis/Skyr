/*
 * The flow of Yogurt's Ask (app/src/main/library/conversations.ts and app/src/main/chat.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55, Copyright (c) 2026 Frigade, MIT License, see NOTICE.md), for one question
 * at a time on a phone: no queue of its own (the notes model's lock is the queue), no agent mode.
 */
package io.github.ajilis.skyr.core.ask

import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.store.MeetingStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** what Ask is doing before the first words */
enum class AskStep { SEARCHING, READING, WRITING }

/** a question being answered: what it is doing, the answer so far, and what it can cite */
data class AskProgress(val step: AskStep, val answer: String = "", val sources: List<Source> = emptyList(), val meetings: Int = 0)

class Asker(
    private val store: MeetingStore,
    private val retriever: Retriever,
    private val llm: Llm,
    private val conversations: Conversations,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /**
     * Answers [question] in conversation [conversationId] (about one meeting or all of them), streaming through
     * [onProgress], and saves the turn. Stopped (the coroutine cancelled), what was written is saved as stopped.
     */
    suspend fun ask(conversationId: String, question: String, onProgress: (AskProgress) -> Unit = {}): Conversation {
        val q = question.trim().take(QUESTION_CHARS)
        val c = requireNotNull(conversations.get(conversationId)) { "no such conversation" }
        require(q.isNotEmpty()) { "an empty question" }
        val started = now()
        // only full answers follow on: a stopped one may be cut mid-sentence
        val done = c.turns.filter { !it.stopped && it.answer.isNotBlank() }
        val history = done.map { Turn(it.question, it.answer) }
        var written = ""
        var sources = emptyList<Source>()
        fun save(answer: String, stopped: Boolean): Conversation {
            val cited = citedIn(answer).toSet()
            val turn = AskTurn(q, answer, sources.filter { it.n in cited }, stopped, started, now() - started, llm.modelName())
            val saved = (conversations.get(conversationId) ?: c).let { latest ->
                latest.copy(title = latest.title.ifBlank { titleOf(q) }, updatedAt = now(), turns = latest.turns + turn)
            }
            conversations.save(saved)
            return saved
        }
        try {
            onProgress(AskProgress(AskStep.SEARCHING))
            val answer = if (c.meetingId != null) {
                aboutMeeting(c.meetingId, q, history) { text ->
                    written += text
                    onProgress(AskProgress(AskStep.WRITING, withoutPreamble(written, streaming = true)))
                }
            } else {
                acrossMeetings(q, history, done.lastOrNull(), { sources = it }, onProgress) { text ->
                    written += text
                    onProgress(AskProgress(AskStep.WRITING, liveCitations(withoutPreamble(written, streaming = true), sources), sources))
                }
            }
            val final = withoutPreamble(answer.trim()).let { if (c.meetingId == null) tidyCitations(it, sources) else it }
            return save(final, stopped = false)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val partial = withoutPreamble(written.trim()).let { if (c.meetingId == null) tidyCitations(it, sources) else it }
                save(partial, stopped = true)
            }
            throw e
        }
    }

    /** one meeting: its transcript (whole, or the parts about the question), its notes, then the question */
    private suspend fun aboutMeeting(meetingId: String, question: String, history: List<Turn>, onToken: (String) -> Unit): String {
        val m = requireNotNull(store.get(meetingId)) { "no such meeting" }
        val segments = store.transcript(meetingId)
        val total = llm.contextSize - ANSWER_TOKENS - MARGIN_TOKENS
        // the notes take at most a quarter of the room: long ones are cut at a line
        var notes = retriever.notesOf(meetingId)
        var tail = contextTail(m.title, m.attendees, notes)
        var tailTokens = llm.count(listOf(tail)).single()
        if (tailTokens > total / 4 && notes != null) {
            val keep = (notes.length * (total / 4.0 / tailTokens) * 0.9).toInt()
            notes = notes.take(keep).replace(Regex("\\n[^\\n]*$"), "") + "\n…"
            tail = contextTail(m.title, m.attendees, notes)
            tailTokens = llm.count(listOf(tail)).single()
        }
        // earlier questions go oldest first until at least half the room is left for the transcript
        var recent = history.takeLast(HISTORY_TURNS)
        suspend fun overhead() = llm.count(listOf(chatPrompt("", question, recent))).single()
        var cost = overhead()
        while (recent.isNotEmpty() && cost + tailTokens > total / 2) { recent = recent.drop(1); cost = overhead() }
        // the lines counted by the model's own tokenizer, so a transcript that fits is read whole
        val texts = (listOf(io.github.ajilis.skyr.core.notes.TRANSCRIPT_HEAD, EXCERPT_HEAD, tail) +
            io.github.ajilis.skyr.core.transcript.transcriptText(segments).split('\n')).distinct()
        val known = texts.zip(llm.count(texts)).toMap()
        val context = chatContext(segments, tail, total - cost, lineHits(segments, question)) { s -> known[s] ?: guessTokens(s) }
        return llm.chat(chatPrompt(context, question, recent), onToken, ChatOptions(maxTokens = ANSWER_TOKENS))
    }

    /** every meeting: the parts a search found, numbered for citing, then the question */
    private suspend fun acrossMeetings(
        question: String,
        history: List<Turn>,
        last: AskTurn?,
        onSources: (List<Source>) -> Unit,
        onProgress: (AskProgress) -> Unit,
        onToken: (String) -> Unit,
    ): String {
        val follow = last?.sources?.map { it.meetingId }?.distinct()?.takeIf { it.isNotEmpty() }
        val got = retriever.retrieve(question, now(), context = last?.question, follow = follow)
        val total = llm.contextSize - ANSWER_TOKENS - MARGIN_TOKENS
        val t = now()
        val z = zone()
        suspend fun size(items: List<Item>, h: List<Turn>) = llm.count(listOf(libraryPrompt(items, question, h, t, zone = z))).single()
        // earlier turns go oldest first until they take at most a quarter of the room
        var recent = history.takeLast(HISTORY_TURNS)
        val bare = size(emptyList(), emptyList())
        while (recent.isNotEmpty() && size(emptyList(), recent) - bare > total / 4) recent = recent.drop(1)
        // the sources that fit the room left, best first; a single one too big is cut
        var used = size(emptyList(), recent)
        val each = llm.count(got.items.map { "${it.title} ${it.text}" })
        val kept = mutableListOf<Item>()
        for ((k, it) in got.items.withIndex()) {
            val n = each[k] + 24
            if (used + n <= total) { kept += it; used += n; continue }
            if (kept.isEmpty()) kept += it.copy(text = it.text.take(maxOf(200, (it.text.length.toLong() * (total - used) / n).toInt())) + "\n…")
            break
        }
        val items = byMeeting(kept)
        val sources = items.mapIndexed { k, it -> Source(k + 1, it.meetingId, it.title, it.startedAt, it.atMs, it.text) }
        onSources(sources)
        onProgress(AskProgress(AskStep.READING, sources = sources, meetings = items.map { it.meetingId }.distinct().size))
        return llm.chat(libraryPrompt(items, question, recent, t, zone = z), onToken, ChatOptions(maxTokens = ANSWER_TOKENS))
    }

    companion object {
        /** a question longer than this is cut */
        const val QUESTION_CHARS = 4000
    }
}
