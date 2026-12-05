package io.github.ajilis.skyr.core.voices

import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.model.Segment
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class VoicesTest {
    @Test fun `the eigen decomposition of a symmetric matrix holds`() {
        val rnd = Random(3)
        val n = 30
        val a = Array(n) { DoubleArray(n) }
        for (i in 0 until n) for (j in 0..i) { val x = rnd.nextGaussian(); a[i][j] = x; a[j][i] = x }
        val eig = SymmetricEigen(a)
        for (c in 0 until n) {
            for (r in 0 until n) {
                val av = (0 until n).sumOf { a[r][it] * eig.vectors[it][c] }
                assertEquals(eig.values[c] * eig.vectors[r][c], av, 1e-8)
            }
            if (c > 0) assertTrue(eig.values[c] >= eig.values[c - 1])
        }
    }

    /** [n] noisy vectors around each of [voices] made-up voices */
    private fun voices(voices: Int, n: Int, dim: Int = 64, noise: Double = 0.35, seed: Long = 7): Pair<List<FloatArray>, List<Int>> {
        val rnd = Random(seed)
        val centres = List(voices) { DoubleArray(dim) { rnd.nextGaussian() } }
        val truth = (0 until voices * n).map { it % voices }
        return truth.map { v -> FloatArray(dim) { (centres[v][it] + noise * rnd.nextGaussian()).toFloat() } } to truth
    }

    @Test fun `three voices come out as three, the same windows together`() {
        val (emb, truth) = voices(3, 50)
        val (count, labels) = clusterVoices(emb)
        assertEquals(3, count)
        // the labels are a renaming of the truth
        val map = truth.zip(labels.toList()).toSet()
        assertEquals(3, map.size)
    }

    @Test fun `one voice stays one`() {
        val (emb, _) = voices(1, 80)
        assertEquals(1, clusterVoices(emb).first)
    }

    @Test fun `a voice with a few seconds of speech joins the nearest`() {
        val e = { x: Double -> doubleArrayOf(x, 1 - x) }
        val (voices, count) = foldSmall(listOf(FloorLine(0, 6000, e(1.0)), FloorLine(0, 6000, e(0.9)), FloorLine(1, 9000, e(0.0)), FloorLine(1, 9000, e(0.1)), FloorLine(2, 1000, e(0.95))))
        assertEquals(2, count)
        // the biggest voice first: voice 1 had 18 s
        assertArrayEquals(intArrayOf(1, 1, 0, 0, 1), voices)
    }

    @Test fun `numbers go to unnamed lines, the one heard most first, names stay`() {
        val lines = listOf(
            Segment(0, 1000, "a"), Segment(1000, 2000, "b"), Segment(2000, 3000, "c", "Claire"),
            Segment(3000, 4000, "d"), Segment(4000, 5000, "e", "Audio"),
        )
        val turns = listOf(VoiceTurn(0, 1000, 0), VoiceTurn(1000, 2000, 1), VoiceTurn(2000, 3000, 1), VoiceTurn(3000, 4000, 0), VoiceTurn(4000, 5000, 1))
        assertEquals(listOf("Speaker 1", "Speaker 2", "Claire", "Speaker 1", "Speaker 2"), nameVoices(lines, turns, 2))
        // one voice, nothing named: nothing to tell apart
        assertEquals(lines.map { it.speaker }, nameVoices(lines, turns.map { it.copy(voice = 0) }, 1))
    }

    @Test fun `a voice whose named lines are one person gives that name to its other lines`() {
        val lines = (0 until 8).map { i -> Segment(i * 1000L, i * 1000L + 900, "l$i", if (i < 4) "Marc" else null) }
        val turns = lines.mapIndexed { i, l -> VoiceTurn(l.startMs, l.endMs, if (i % 2 == 0 || i < 4) 0 else 1) }
        val names = nameVoices(lines, turns, 2)
        assertEquals("Marc", names[4])
        assertEquals("Speaker 1", names[5])
    }

    @Test fun `a recording with two voices taking turns is told apart`() = runTest {
        // two "voices": a low tone and a high one, four seconds a line, taking turns; the stand-in model hears the pitch
        val wav = Files.createTempFile("skyr-voices", ".wav").toFile()
        val lines = (0 until 8).map { i -> Segment(i * 4000L, i * 4000L + 3800, "ligne $i") }
        WavWriter(wav).use { w ->
            for (i in lines.indices) {
                val hz = if (i % 2 == 0) 180.0 else 900.0
                w.write(ShortArray(4 * RATE) { t -> (8000 * sin(2 * PI * hz * t / RATE)).toInt().toShort() })
            }
        }
        val rnd = Random(1)
        val pitch = object : VoiceEmbedder {
            override fun ready() = true
            override suspend fun <T> open(block: suspend (Embed) -> T): T = block(Embed { s ->
                val crossings = (1 until s.size).count { (s[it - 1] < 0) != (s[it] < 0) }.toDouble() / s.size
                val high = crossings > 0.05
                FloatArray(32) { k -> ((if (high) k % 2 else (k + 1) % 2) + 0.2 * rnd.nextGaussian()).toFloat() }
            })
        }
        val result = VoiceSeparator(pitch).separate(wav, lines)!!
        assertEquals(2, result.voices)
        val names = result.segments.map { it.speaker }
        assertEquals(setOf("Speaker 1", "Speaker 2"), names.toSet())
        assertTrue(names.indices.all { i -> names[i] == names[i % 2] })
        assertTrue(abs(names.count { it == "Speaker 1" } - 4) == 0)
    }
}
