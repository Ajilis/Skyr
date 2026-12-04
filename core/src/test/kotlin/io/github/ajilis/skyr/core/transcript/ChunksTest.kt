package io.github.ajilis.skyr.core.transcript

import io.github.ajilis.skyr.core.audio.WavReader
import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ChunksTest {

    @Test fun `long audio is cut at its quietest moments, at most 30 seconds a chunk`() {
        // 75 s of speech-loud frames, with a pause at 24 s and another at 49 s
        val loudness = FloatArray(750) { 0.2f }.also { it[240] = 0.01f; it[490] = 0.02f }
        val chunks = ChunkPlanner.plan(loudness)
        assertEquals(listOf(0 to 240, 240 to 490, 490 to 750), chunks.map { it.startFrame to it.endFrame })
        chunks.forEach { assertTrue(it.frames <= 300) }
        chunks.forEach { assertFalse(it.silent) }
    }

    @Test fun `a chunk with no sound is marked silent`() {
        val loudness = FloatArray(500) { if (it < 250) 0.001f else 0.2f }
        val chunks = ChunkPlanner.plan(loudness)
        assertTrue(chunks.first().silent)
        assertFalse(chunks.last().silent)
        assertEquals(500, chunks.last().endFrame)
    }

    @Test fun `subwords become lines at sentence ends and pauses`() {
        val pieces = listOf(
            TimedText(0, 300, "▁Bon"), TimedText(300, 500, "jour"), TimedText(500, 600, "."),
            TimedText(700, 900, "▁On"), TimedText(900, 1_100, "▁commence"),
            // a long pause, no punctuation
            TimedText(4_000, 4_300, "▁Ensuite"),
        )
        assertEquals(
            listOf(Segment(0, 600, "Bonjour."), Segment(700, 1_100, "On commence"), Segment(4_000, 4_300, "Ensuite")),
            PieceLines.build(pieces),
        )
    }

    @Test fun `the model's markers are not words`() {
        val pieces = listOf(TimedText(0, 10, "<unk>"), TimedText(10, 300, "▁Oui"), TimedText(300, 310, "</s>"))
        assertEquals(listOf(Segment(10, 300, "Oui")), PieceLines.build(pieces))
    }

    @Test fun `the reader gives back what was written, and loudness per 100 ms`() {
        val file = Files.createTempFile("skyr", ".wav").toFile()
        WavWriter(file).use { w -> w.write(ShortArray(3_200) { if (it < 1_600) 0 else 16_384 }) }
        WavReader(file).use { r ->
            assertEquals(3_200L, r.samples)
            assertEquals(0.5f, r.read(1_600, 2)[0], 1e-6f)
            val loudness = r.frameLoudness()
            assertEquals(2, loudness.size)
            assertEquals(0f, loudness[0], 1e-6f)
            assertEquals(0.5f, loudness[1], 0.001f)
        }
    }
}
