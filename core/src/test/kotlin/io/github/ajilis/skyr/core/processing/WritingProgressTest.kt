package io.github.ajilis.skyr.core.processing

import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.Llm
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WritingProgressTest {
    /** reads its prompt in four batches, then writes [words] words of five letters and a space */
    private class SteadyLlm(private val total: Int = 2048, private val words: Int = 100) : Llm {
        override val contextSize = 8192
        override suspend fun count(texts: List<String>) = texts.map { it.length / 4 }
        override suspend fun chat(prompt: String, onToken: (String) -> Unit, options: ChatOptions): String {
            for (done in listOf(512, 1024, 1536, 2048)) options.onRead?.invoke(done * total / 2048, total)
            repeat(words) { onToken("mots ") }
            return "mots ".repeat(words)
        }
    }

    @Test fun `the bar reads, then writes, never goes back and ends at the end`() = runTest {
        val seen = mutableListOf<Float>()
        val progress = WritingProgress(documents = 2, report = { seen += it })
        val llm = progress.wrap(SteadyLlm())

        progress.document(0)
        llm.chat("notes", {}, ChatOptions(maxTokens = 2048))
        val afterNotes = seen.last()
        llm.chat("title", {}, ChatOptions(maxTokens = 40, before = listOf("notes", "…")))
        progress.documentDone()
        assertEquals(0.5f, seen.last(), 0.001f)
        assertTrue("the document itself is most of its half: $afterNotes", afterNotes in 0.40f..0.46f)

        progress.document(1)
        llm.chat("decisions", {}, ChatOptions(maxTokens = 1500))
        progress.documentDone()

        assertEquals(1f, seen.last(), 0.001f)
        assertEquals(seen.sorted(), seen)
        // the reading counts: a long prompt moves the bar before a word is written
        assertTrue(seen.any { it in 0.01f..0.2f })
    }

    @Test fun `a long answer slows the bar down without reaching the end before it does`() = runTest {
        val seen = mutableListOf<Float>()
        val progress = WritingProgress(documents = 1, report = { seen += it })
        progress.document(0)
        progress.wrap(SteadyLlm(total = 10, words = 2_000)).chat("notes", {}, ChatOptions(maxTokens = 2048))
        assertTrue(seen.dropLast(1).all { it < 0.9f })
        assertEquals(0.9f, seen.last(), 0.001f)
        assertEquals(1f, WritingProgress.slowing(100f), 0.001f)
        assertEquals(0.5f, WritingProgress.slowing(0.5f), 0.001f)
    }

    @Test fun `a long meeting's parts come first, in order`() = runTest {
        val seen = mutableListOf<Float>()
        val progress = WritingProgress(documents = 1, report = { seen += it })
        val llm = progress.wrap(SteadyLlm())
        progress.document(0)
        for (n in 1..3) {
            progress.part(n, 3)
            llm.chat("part $n", {}, ChatOptions(summary = true, maxTokens = 700))
            assertEquals(0.9f * n / 4, seen.last(), 0.006f)
        }
        llm.chat("notes", {}, ChatOptions(maxTokens = 2048))
        assertEquals(0.9f, seen.last(), 0.006f)
    }
}
